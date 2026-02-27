package com.spr.intellijmcp.core.build;

import com.spr.intellijmcp.core.tasks.TaskContext;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.externalSystem.model.execution.ExternalSystemTaskExecutionSettings;
import com.intellij.openapi.externalSystem.model.ProjectSystemId;
import com.intellij.openapi.externalSystem.service.execution.ProgressExecutionMode;
import com.intellij.openapi.externalSystem.task.TaskCallback;
import com.intellij.openapi.externalSystem.util.ExternalSystemUtil;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

public final class GradleTasksService {
    private static final ProjectSystemId GRADLE_SYSTEM_ID = new ProjectSystemId("GRADLE");
    private static final Path MCP_CONFIG_PATH = Path.of(
        System.getProperty("user.home"),
        ".config",
        "intellij-mcp",
        "intellij-mcp.properties"
    );

    public void runConfiguredTasks(@NotNull Project project, @NotNull TaskContext taskContext) {
        taskContext.markRunning("Resolving configured Gradle tasks.");
        taskContext.appendOutput("[START] Resolving configured Gradle tasks for project " + project.getName() + "\n");

        String basePath = project.getBasePath();
        if (basePath == null || basePath.isBlank()) {
            taskContext.fail("Current project has no basePath.");
            taskContext.appendOutput("[ERROR] Project basePath is unavailable.\n");
            return;
        }

        if (!Files.exists(MCP_CONFIG_PATH)) {
            taskContext.fail("Config file not found: " + MCP_CONFIG_PATH.toAbsolutePath());
            taskContext.appendOutput("[ERROR] Config file not found.\n");
            return;
        }

        Properties properties = new Properties();
        try (var reader = Files.newBufferedReader(MCP_CONFIG_PATH, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException ioException) {
            taskContext.fail("Failed reading config: " + ioException.getMessage());
            taskContext.appendOutput("[ERROR] Failed reading config: " + ioException.getMessage() + "\n");
            return;
        }

        String normalizedProjectName = normalizeProjectName(project.getName());
        if (normalizedProjectName == null) {
            taskContext.fail("Current project has no usable name.");
            taskContext.appendOutput("[ERROR] Invalid project name for task lookup.\n");
            return;
        }

        String propertyPrefix = "project." + normalizedProjectName + ".";
        String tasksExpression = firstNonBlank(properties.getProperty(propertyPrefix + "tasks"));
        if (tasksExpression == null) {
            taskContext.fail("No configured Gradle tasks found for project '" + normalizedProjectName + "'.");
            taskContext.appendOutput("[ERROR] Missing '" + propertyPrefix + "tasks' in config.\n");
            return;
        }

        List<String> gradleTasks = parseTasks(tasksExpression);
        if (gradleTasks.isEmpty()) {
            taskContext.fail("Configured Gradle task list is empty.");
            taskContext.appendOutput("[ERROR] Parsed Gradle task list is empty.\n");
            return;
        }

        taskContext.appendOutput("[INFO] Executing Gradle tasks: " + String.join(" ", gradleTasks) + "\n");
        submitGradleRun(project, basePath, gradleTasks, taskContext);
    }

    public void runTasks(@NotNull Project project, @NotNull String tasksExpression, @NotNull TaskContext taskContext) {
        taskContext.markRunning("Resolving requested Gradle tasks.");
        taskContext.appendOutput("[START] Resolving requested Gradle tasks for project " + project.getName() + "\n");

        String basePath = project.getBasePath();
        if (basePath == null || basePath.isBlank()) {
            taskContext.fail("Current project has no basePath.");
            taskContext.appendOutput("[ERROR] Project basePath is unavailable.\n");
            return;
        }

        List<String> gradleTasks = parseTasks(tasksExpression);
        if (gradleTasks.isEmpty()) {
            taskContext.fail("Requested Gradle task list is empty.");
            taskContext.appendOutput("[ERROR] Parsed Gradle task list is empty.\n");
            return;
        }

        taskContext.appendOutput("[INFO] Executing Gradle tasks: " + String.join(" ", gradleTasks) + "\n");
        submitGradleRun(project, basePath, gradleTasks, taskContext);
    }

    private static @NotNull List<String> parseTasks(@NotNull String rawExpression) {
        List<String> tasks = new ArrayList<>();
        String[] parts = rawExpression.trim().split("[,\\s]+");
        for (String part : parts) {
            String normalized = part.trim();
            if (!normalized.isEmpty()) {
                tasks.add(normalized);
            }
        }
        return tasks;
    }

    private static void submitGradleRun(
        @NotNull Project project,
        @NotNull String basePath,
        @NotNull List<String> gradleTasks,
        @NotNull TaskContext taskContext
    ) {
        ExternalSystemTaskExecutionSettings settings = new ExternalSystemTaskExecutionSettings();
        settings.setExternalSystemIdString("GRADLE");
        settings.setExternalProjectPath(basePath);
        settings.setTaskNames(gradleTasks);

        taskContext.markRunning("Submitting Gradle run to IntelliJ execution manager.");
        taskContext.appendOutput("[INFO] Submitting tasks to IntelliJ-managed Gradle runner.\n");

        ApplicationManager.getApplication().invokeLater(() -> {
            if (project.isDisposed()) {
                taskContext.fail("Project is disposed.");
                taskContext.appendOutput("[ERROR] Project was disposed before Gradle execution started.\n");
                return;
            }
            try {
                ExternalSystemUtil.runTask(
                    settings,
                    DefaultRunExecutor.EXECUTOR_ID,
                    project,
                    GRADLE_SYSTEM_ID,
                    new TaskCallback() {
                        @Override
                        public void onSuccess() {
                            taskContext.succeed("Configured Gradle tasks completed successfully.");
                            taskContext.appendOutput("[END] Gradle tasks SUCCEEDED\n");
                        }

                        @Override
                        public void onFailure() {
                            taskContext.fail("Configured Gradle tasks failed.");
                            taskContext.appendOutput("[END] Gradle tasks FAILED\n");
                        }
                    },
                    ProgressExecutionMode.IN_BACKGROUND_ASYNC
                );
            } catch (RuntimeException runtimeException) {
                String message = runtimeException.getMessage() == null
                    ? runtimeException.getClass().getSimpleName()
                    : runtimeException.getMessage();
                taskContext.fail("Unable to submit Gradle run: " + message);
                taskContext.appendOutput("[ERROR] Unable to submit Gradle run: " + message + "\n");
            }
        });
    }

    private static @Nullable String normalizeProjectName(@Nullable String rawName) {
        if (rawName == null) {
            return null;
        }
        String normalized = rawName.trim();
        if (normalized.isEmpty()) {
            return null;
        }
        return normalized;
    }

    private static @Nullable String firstNonBlank(@Nullable String... values) {
        for (String value : values) {
            if (value == null) {
                continue;
            }
            String normalized = value.trim();
            if (!normalized.isEmpty()) {
                return normalized;
            }
        }
        return null;
    }
}
