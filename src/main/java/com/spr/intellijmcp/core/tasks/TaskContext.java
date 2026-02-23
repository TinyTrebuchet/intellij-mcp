package com.spr.intellijmcp.core.tasks;

import org.jetbrains.annotations.NotNull;

public interface TaskContext {
    @NotNull String taskId();

    void markRunning(@NotNull String message);

    void appendOutput(@NotNull String text);

    void succeed(@NotNull String message);

    void fail(@NotNull String message);
}
