package com.spr.intellijmcp.core.test;

import com.intellij.execution.runners.ExecutionEnvironment;
import com.spr.intellijmcp.core.TestTargetParser;
import com.spr.intellijmcp.core.TestTargetParser.TestTargetGroup;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class TaskRunProfileNames {
    public static final String TASK_NAME_PREFIX = "MCP_TASK:";

    private TaskRunProfileNames() {
    }

    public static @NotNull String forTarget(@NotNull String targetExpression) {
        TestTargetGroup target = TestTargetParser.parseGroup(targetExpression);
        if (target == null) {
            return targetExpression;
        }
        String className = simpleClassName(target.className());
        List<String> methods = target.methodNames();
        if (methods.isEmpty()) {
            return className;
        }
        if (methods.size() == 1) {
            return className + "." + methods.get(0);
        }
        return className + "," + String.join(",", methods);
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

    private static @NotNull String simpleClassName(@NotNull String className) {
        int separator = className.lastIndexOf('.');
        return separator < 0 ? className : className.substring(separator + 1);
    }
}
