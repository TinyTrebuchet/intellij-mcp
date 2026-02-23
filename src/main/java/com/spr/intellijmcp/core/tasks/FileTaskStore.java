package com.spr.intellijmcp.core.tasks;

import com.spr.intellijmcp.core.CommandTaskSnapshot;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

public final class FileTaskStore implements TaskStore {
    private static final Logger LOG = Logger.getInstance(FileTaskStore.class);

    @Override
    public @NotNull TaskPaths resolvePaths(@NotNull Project project, @NotNull String taskId) {
        Path taskDirectory = resolveTaskDirectory(project);
        try {
            Files.createDirectories(taskDirectory);
        } catch (IOException ioException) {
            throw new IllegalStateException("Cannot create task directory: " + taskDirectory, ioException);
        }
        return new TaskPaths(
            taskDirectory.resolve(taskId + ".status.json"),
            taskDirectory.resolve(taskId + ".output.log")
        );
    }

    @Override
    public void appendOutput(@NotNull Path outputFile, @NotNull String text) {
        try {
            Files.createDirectories(outputFile.getParent());
            Files.writeString(
                outputFile,
                text,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND
            );
        } catch (IOException ioException) {
            LOG.warn("Failed writing task output: " + outputFile, ioException);
        }
    }

    @Override
    public void persistStatus(@NotNull Path statusFile, @NotNull CommandTaskSnapshot snapshot) {
        try {
            Files.createDirectories(statusFile.getParent());
            Files.writeString(
                statusFile,
                snapshot.toJson(),
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING
            );
        } catch (IOException ioException) {
            LOG.warn("Failed persisting task status: " + statusFile, ioException);
        }
    }

    private static @NotNull Path resolveTaskDirectory(@NotNull Project project) {
        String projectName = project.getName();
        String safeProjectName = (projectName == null || projectName.isBlank())
            ? "unknown-project"
            : projectName.replaceAll("[^a-zA-Z0-9._-]", "_");
        return Path.of("/tmp", "intellij-mcp", safeProjectName, "tasks");
    }
}
