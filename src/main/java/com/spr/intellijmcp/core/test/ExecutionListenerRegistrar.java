package com.spr.intellijmcp.core.test;

import com.spr.intellijmcp.core.CommandTaskSnapshot;
import com.spr.intellijmcp.core.TaskType;
import com.spr.intellijmcp.core.tasks.TaskManager;
import com.intellij.execution.ExecutionListener;
import com.intellij.execution.ExecutionManager;
import com.intellij.execution.process.ProcessAdapter;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.Key;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class ExecutionListenerRegistrar {
    private final Set<Project> initializedProjects = ConcurrentHashMap.newKeySet();
    private final Map<String, List<String>> coveragePackagesByTaskId = new ConcurrentHashMap<>();
    private final Map<String, String> taskIdByRunProfileName = new ConcurrentHashMap<>();
    private final TaskManager taskManager;
    private final TestCoverageReportService coverageReportService = new TestCoverageReportService();

    public ExecutionListenerRegistrar(@NotNull TaskManager taskManager) {
        this.taskManager = taskManager;
    }

    public void ensureRegistered(@NotNull Project project) {
        if (!initializedProjects.add(project)) {
            return;
        }
        Disposer.register(project, () -> initializedProjects.remove(project));

        project.getMessageBus().connect(project).subscribe(ExecutionManager.EXECUTION_TOPIC, new ExecutionListener() {
            @Override
            public void processStarted(
                @NotNull String executorId,
                @NotNull ExecutionEnvironment env,
                @NotNull ProcessHandler handler
            ) {
                String taskId = resolveTaskId(env);
                if (taskId == null) {
                    return;
                }

                taskManager.markRunning(taskId, "Test process started.");
                taskManager.appendOutput(taskId, "[INFO] Test process started.\n");

                handler.addProcessListener(new ProcessAdapter() {
                    @Override
                    public void onTextAvailable(@NotNull ProcessEvent event, @NotNull Key outputType) {
                        taskManager.appendOutput(taskId, event.getText());
                    }

                    @Override
                    public void processTerminated(@NotNull ProcessEvent event) {
                        int exitCode = event.getExitCode();
                        CommandTaskSnapshot snapshot = taskManager.getTask(taskId);
                        boolean isCoverageTask = (snapshot != null && snapshot.taskType() == TaskType.RUN_TEST_COVERAGE)
                            || coveragePackagesByTaskId.containsKey(taskId);
                        if (exitCode == 0) {
                            if (isCoverageTask) {
                                taskManager.appendOutput(taskId, "[INFO] Collecting coverage report...\n");
                                ApplicationManager.getApplication().executeOnPooledThread(() ->
                                    completeCoverageTask(project, taskId, snapshot)
                                );
                            } else {
                                taskManager.markSucceeded(taskId, "Test process completed successfully.");
                                taskManager.appendOutput(taskId, "[END] Test process SUCCEEDED (exitCode=0)\n");
                            }
                        } else {
                            taskManager.markFailed(taskId, "Test process failed with exit code " + exitCode + ".");
                            taskManager.appendOutput(taskId, "[END] Test process FAILED (exitCode=" + exitCode + ")\n");
                            coveragePackagesByTaskId.remove(taskId);
                        }
                    }
                });
            }

            @Override
            public void processNotStarted(@NotNull String executorId, @NotNull ExecutionEnvironment env) {
                String taskId = resolveTaskId(env);
                if (taskId == null) {
                    return;
                }
                taskManager.markFailed(taskId, "Execution was not started.");
                taskManager.appendOutput(taskId, "[ERROR] Execution was not started.\n");
                coveragePackagesByTaskId.remove(taskId);
            }
        });
    }

    public void registerCoverageTask(@NotNull String taskId, @NotNull List<String> packageFilters) {
        coveragePackagesByTaskId.put(taskId, List.copyOf(packageFilters));
    }

    public void clearCoverageTask(@NotNull String taskId) {
        coveragePackagesByTaskId.remove(taskId);
    }

    public void registerRunProfileTask(@NotNull String runProfileName, @NotNull String taskId) {
        taskIdByRunProfileName.put(runProfileName, taskId);
    }

    private @Nullable String resolveTaskId(@NotNull ExecutionEnvironment env) {
        String taskId = TaskRunProfileNames.extractTaskId(env);
        if (taskId != null) {
            return taskId;
        }
        return taskIdByRunProfileName.remove(env.getRunProfile().getName());
    }

    private void completeCoverageTask(
        @NotNull Project project,
        @NotNull String taskId,
        @Nullable CommandTaskSnapshot snapshot
    ) {
        CommandTaskSnapshot effectiveSnapshot = snapshot != null ? snapshot : taskManager.getTask(taskId);
        if (effectiveSnapshot == null) {
            taskManager.markFailed(taskId, "Coverage report generation failed: task snapshot is unavailable.");
            taskManager.appendOutput(taskId, "[ERROR] Coverage report generation failed: task snapshot is unavailable.\n");
            coveragePackagesByTaskId.remove(taskId);
            return;
        }
        List<String> packageFilters = coveragePackagesByTaskId.remove(taskId);
        if (packageFilters == null || packageFilters.isEmpty()) {
            taskManager.markFailed(taskId, "Coverage package filters were not captured for this task.");
            taskManager.appendOutput(taskId, "[ERROR] Missing coverage package filters.\n");
            return;
        }

        try {
            TestCoverageReportService.CoverageSummary summary = coverageReportService.generateAndPersist(
                project,
                effectiveSnapshot,
                packageFilters
            );
            String summaryMessage = "Coverage report generated: "
                + formatDouble(summary.coveragePct())
                + "% over "
                + summary.executableLines()
                + " executable lines in "
                + summary.fileCount()
                + " files.";
            taskManager.markSucceeded(taskId, summaryMessage);
            taskManager.appendOutput(taskId, "[END] " + summaryMessage + "\n");
        } catch (RuntimeException exception) {
            String message = exception.getMessage() == null
                ? exception.getClass().getSimpleName()
                : exception.getMessage();
            taskManager.markFailed(taskId, "Coverage report generation failed: " + message);
            taskManager.appendOutput(taskId, "[ERROR] Coverage report generation failed: " + message + "\n");
        }
    }

    private static @NotNull String formatDouble(double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }
}
