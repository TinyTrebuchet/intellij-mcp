package com.spr.intellijmcp.core.test;

import com.intellij.execution.runners.ExecutionEnvironment;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class TaskRunProfileNames {
    public static final String TASK_NAME_PREFIX = "MCP_TASK:";

    private TaskRunProfileNames() {
    }

    public static @NotNull String forTask(@NotNull String taskId, @NotNull String targetExpression) {
        return TASK_NAME_PREFIX + taskId + " " + targetExpression;
    }

    public static @Nullable String extractTaskId(@NotNull ExecutionEnvironment env) {
        String runProfileName = env.getRunProfile().getName();
        if (!runProfileName.startsWith(TASK_NAME_PREFIX)) {
            return null;
        }

        int idStart = TASK_NAME_PREFIX.length();
        int idEnd = runProfileName.indexOf(' ', idStart);
        if (idEnd < 0) {
            return null;
        }

        String taskId = runProfileName.substring(idStart, idEnd).trim();
        return taskId.isEmpty() ? null : taskId;
    }
}
