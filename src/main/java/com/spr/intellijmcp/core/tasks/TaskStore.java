package com.spr.intellijmcp.core.tasks;

import com.spr.intellijmcp.core.CommandTaskSnapshot;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;

public interface TaskStore {
    @NotNull TaskPaths resolvePaths(@NotNull Project project, @NotNull String taskId);

    void appendOutput(@NotNull Path outputFile, @NotNull String text);

    void persistStatus(@NotNull Path statusFile, @NotNull CommandTaskSnapshot snapshot);

    record TaskPaths(@NotNull Path statusFile, @NotNull Path outputFile) {
    }
}
