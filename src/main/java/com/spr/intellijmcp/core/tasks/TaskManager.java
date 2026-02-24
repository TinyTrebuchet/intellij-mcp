package com.spr.intellijmcp.core.tasks;

import com.spr.intellijmcp.core.CommandTaskSnapshot;
import com.spr.intellijmcp.core.TaskState;
import com.spr.intellijmcp.core.TaskType;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public final class TaskManager {
    private static final long DEFAULT_WAIT_POLL_MS = 200L;

    private final TaskStore taskStore;
    private final Map<String, TaskRecord> taskById = new ConcurrentHashMap<>();
    private final Map<String, Consumer<TaskContext>> taskStarterById = new ConcurrentHashMap<>();
    private final Map<String, ProjectQueue> queuesByProjectKey = new ConcurrentHashMap<>();

    public TaskManager(@NotNull TaskStore taskStore) {
        this.taskStore = taskStore;
    }

    public @NotNull CommandTaskSnapshot submit(
        @NotNull Project project,
        @NotNull TaskType taskType,
        @Nullable String target,
        @NotNull Consumer<TaskContext> starter
    ) {
        TaskRecord task = createTask(project, taskType, target);
        enqueueTask(task, starter);
        return task.snapshot();
    }

    public @Nullable CommandTaskSnapshot getTask(@NotNull String taskId) {
        TaskRecord task = taskById.get(taskId);
        return task == null ? null : task.snapshot();
    }

    public @Nullable CommandTaskSnapshot waitForTask(@NotNull String taskId, long waitMs, long pollMs) {
        long effectiveWaitMs = Math.max(0L, waitMs);
        long effectivePollMs = pollMs <= 0L ? DEFAULT_WAIT_POLL_MS : Math.max(50L, Math.min(5_000L, pollMs));
        long deadline = System.currentTimeMillis() + effectiveWaitMs;

        while (true) {
            CommandTaskSnapshot snapshot = getTask(taskId);
            if (snapshot == null) {
                return null;
            }
            if (snapshot.state().isTerminal()) {
                return snapshot;
            }
            if (System.currentTimeMillis() >= deadline) {
                return snapshot;
            }
            try {
                Thread.sleep(effectivePollMs);
            } catch (InterruptedException interruptedException) {
                Thread.currentThread().interrupt();
                return snapshot;
            }
        }
    }

    public @NotNull List<CommandTaskSnapshot> getInFlightTasks() {
        List<CommandTaskSnapshot> inFlight = new ArrayList<>();
        for (TaskRecord task : taskById.values()) {
            CommandTaskSnapshot snapshot = task.snapshot();
            if (!snapshot.state().isTerminal()) {
                inFlight.add(snapshot);
            }
        }
        inFlight.sort(
            Comparator.comparing(CommandTaskSnapshot::createdAt)
                .thenComparing(CommandTaskSnapshot::taskId)
        );
        return inFlight;
    }

    public @NotNull CommandTaskSnapshot cancelQueuedTask(@NotNull String taskId) {
        TaskRecord task = taskById.get(taskId);
        if (task == null) {
            throw new IllegalArgumentException("Task not found: " + taskId);
        }

        ProjectQueue queue = getOrCreateQueue(task.projectKey);
        synchronized (queue.lock) {
            if (taskId.equals(queue.activeTaskId)) {
                throw new IllegalStateException("Task is already running and cannot be cancelled: " + taskId);
            }

            if (!queue.pendingTaskIds.remove(taskId)) {
                TaskState currentState = task.state;
                if (currentState == TaskState.RUNNING) {
                    throw new IllegalStateException("Task is already running and cannot be cancelled: " + taskId);
                }
                if (currentState.isTerminal()) {
                    throw new IllegalStateException(
                        "Task is already finished (" + currentState + ") and cannot be cancelled: " + taskId
                    );
                }
                throw new IllegalStateException("Task is not queued and cannot be cancelled: " + taskId);
            }

            taskStarterById.remove(taskId);
        }

        markCancelled(taskId, "Task cancelled while queued.");
        appendOutput(taskId, "[END] Task CANCELLED while queued\n");
        return task.snapshot();
    }

    public void markRunning(@NotNull String taskId, @NotNull String message) {
        TaskRecord task = taskById.get(taskId);
        if (task == null) {
            return;
        }
        synchronized (task) {
            if (task.state.isTerminal()) {
                return;
            }
            task.state = TaskState.RUNNING;
            task.statusMessage = message;
            task.startedAt = task.startedAt == null ? Instant.now().toString() : task.startedAt;
            persist(task);
        }
    }

    public void markSucceeded(@NotNull String taskId, @NotNull String message) {
        TaskRecord task = taskById.get(taskId);
        if (task == null) {
            return;
        }
        boolean becameTerminal;
        synchronized (task) {
            if (task.state.isTerminal()) {
                return;
            }
            task.state = TaskState.SUCCEEDED;
            task.statusMessage = message;
            task.finishedAt = Instant.now().toString();
            if (task.startedAt == null) {
                task.startedAt = task.finishedAt;
            }
            persist(task);
            becameTerminal = true;
        }
        if (becameTerminal) {
            onTaskTerminal(taskId);
        }
    }

    public void markFailed(@NotNull String taskId, @NotNull String message) {
        TaskRecord task = taskById.get(taskId);
        if (task == null) {
            return;
        }
        boolean becameTerminal;
        synchronized (task) {
            if (task.state.isTerminal()) {
                return;
            }
            task.state = TaskState.FAILED;
            task.statusMessage = message;
            task.finishedAt = Instant.now().toString();
            if (task.startedAt == null) {
                task.startedAt = task.finishedAt;
            }
            persist(task);
            becameTerminal = true;
        }
        if (becameTerminal) {
            onTaskTerminal(taskId);
        }
    }

    public void markCancelled(@NotNull String taskId, @NotNull String message) {
        TaskRecord task = taskById.get(taskId);
        if (task == null) {
            return;
        }
        boolean becameTerminal;
        synchronized (task) {
            if (task.state.isTerminal()) {
                return;
            }
            task.state = TaskState.CANCELLED;
            task.statusMessage = message;
            task.finishedAt = Instant.now().toString();
            if (task.startedAt == null) {
                task.startedAt = task.finishedAt;
            }
            persist(task);
            becameTerminal = true;
        }
        if (becameTerminal) {
            onTaskTerminal(taskId);
        }
    }

    public void appendOutput(@NotNull String taskId, @NotNull String text) {
        TaskRecord task = taskById.get(taskId);
        if (task == null) {
            return;
        }
        taskStore.appendOutput(task.outputFile, text);
    }

    private @NotNull TaskRecord createTask(
        @NotNull Project project,
        @NotNull TaskType taskType,
        @Nullable String target
    ) {
        String taskId = UUID.randomUUID().toString();
        String projectPath = normalizeProjectPath(project.getBasePath());
        TaskStore.TaskPaths taskPaths = taskStore.resolvePaths(project, taskId);
        TaskRecord task = new TaskRecord(
            taskId,
            taskType,
            project.getName(),
            projectPath,
            deriveProjectKey(projectPath),
            target,
            Instant.now().toString(),
            taskPaths.statusFile(),
            taskPaths.outputFile()
        );
        taskById.put(taskId, task);
        appendOutput(taskId, "[CREATED] Task created.\n");
        persist(task);
        return task;
    }

    private void enqueueTask(@NotNull TaskRecord task, @NotNull Consumer<TaskContext> starter) {
        ProjectQueue queue = getOrCreateQueue(task.projectKey);
        boolean shouldSchedule;
        synchronized (queue.lock) {
            queue.pendingTaskIds.addLast(task.taskId);
            taskStarterById.put(task.taskId, starter);
            shouldSchedule = queue.activeTaskId == null;
            if (!shouldSchedule) {
                synchronized (task) {
                    task.statusMessage = "Queued. Waiting for running task to finish.";
                    persist(task);
                }
            }
        }
        if (shouldSchedule) {
            scheduleNextTask(queue);
        }
    }

    private void scheduleNextTask(@NotNull ProjectQueue queue) {
        String taskIdToStart;
        synchronized (queue.lock) {
            if (queue.activeTaskId != null) {
                return;
            }
            taskIdToStart = queue.pendingTaskIds.pollFirst();
            if (taskIdToStart == null) {
                return;
            }
            queue.activeTaskId = taskIdToStart;
        }

        Consumer<TaskContext> starter = taskStarterById.remove(taskIdToStart);
        if (starter == null) {
            markFailed(taskIdToStart, "Task launcher was not found.");
            return;
        }

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                starter.accept(new BoundTaskContext(taskIdToStart));
            } catch (RuntimeException runtimeException) {
                String message = runtimeException.getMessage() == null
                    ? runtimeException.getClass().getSimpleName()
                    : runtimeException.getMessage();
                markFailed(taskIdToStart, "Task failed to start: " + message);
                appendOutput(taskIdToStart, "[ERROR] Task failed to start: " + message + "\n");
            }
        });
    }

    private void onTaskTerminal(@NotNull String taskId) {
        TaskRecord task = taskById.get(taskId);
        if (task == null) {
            return;
        }
        ProjectQueue queue = getOrCreateQueue(task.projectKey);
        boolean shouldScheduleNext = false;
        synchronized (queue.lock) {
            if (taskId.equals(queue.activeTaskId)) {
                queue.activeTaskId = null;
                shouldScheduleNext = true;
            } else {
                queue.pendingTaskIds.remove(taskId);
            }
        }
        if (shouldScheduleNext) {
            scheduleNextTask(queue);
        }
    }

    private void persist(@NotNull TaskRecord task) {
        taskStore.persistStatus(task.statusFile, task.snapshot());
    }

    private @NotNull ProjectQueue getOrCreateQueue(@NotNull String projectKey) {
        return queuesByProjectKey.computeIfAbsent(projectKey, k -> new ProjectQueue());
    }

    private static @NotNull String deriveProjectKey(@Nullable String projectPath) {
        return projectPath != null ? projectPath : "__unknown__";
    }

    private static @Nullable String normalizeProjectPath(@Nullable String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return null;
        }
        try {
            return Path.of(rawPath).toAbsolutePath().normalize().toString();
        } catch (RuntimeException invalidPath) {
            return null;
        }
    }

    private final class BoundTaskContext implements TaskContext {
        private final String taskId;

        private BoundTaskContext(@NotNull String taskId) {
            this.taskId = taskId;
        }

        @Override
        public @NotNull String taskId() {
            return taskId;
        }

        @Override
        public void markRunning(@NotNull String message) {
            TaskManager.this.markRunning(taskId, message);
        }

        @Override
        public void appendOutput(@NotNull String text) {
            TaskManager.this.appendOutput(taskId, text);
        }

        @Override
        public void succeed(@NotNull String message) {
            TaskManager.this.markSucceeded(taskId, message);
        }

        @Override
        public void fail(@NotNull String message) {
            TaskManager.this.markFailed(taskId, message);
        }
    }

    private static final class ProjectQueue {
        private final Object lock = new Object();
        private final ArrayDeque<String> pendingTaskIds = new ArrayDeque<>();
        private @Nullable String activeTaskId;
    }

    private static final class TaskRecord {
        private final String taskId;
        private final TaskType taskType;
        private final String projectName;
        private final @Nullable String projectPath;
        private final String projectKey;
        private final @Nullable String target;
        private final String createdAt;
        private final Path statusFile;
        private final Path outputFile;

        private TaskState state = TaskState.QUEUED;
        private String statusMessage = "Accepted.";
        private @Nullable String startedAt;
        private @Nullable String finishedAt;

        private TaskRecord(
            @NotNull String taskId,
            @NotNull TaskType taskType,
            @NotNull String projectName,
            @Nullable String projectPath,
            @NotNull String projectKey,
            @Nullable String target,
            @NotNull String createdAt,
            @NotNull Path statusFile,
            @NotNull Path outputFile
        ) {
            this.taskId = taskId;
            this.taskType = taskType;
            this.projectName = projectName;
            this.projectPath = projectPath;
            this.projectKey = projectKey;
            this.target = target;
            this.createdAt = createdAt;
            this.statusFile = statusFile;
            this.outputFile = outputFile;
        }

        private CommandTaskSnapshot snapshot() {
            synchronized (this) {
                return new CommandTaskSnapshot(
                    taskId,
                    taskType,
                    state,
                    projectName,
                    projectPath,
                    target,
                    statusMessage,
                    createdAt,
                    startedAt,
                    finishedAt,
                    statusFile.toAbsolutePath().toString(),
                    outputFile.toAbsolutePath().toString()
                );
            }
        }
    }
}
