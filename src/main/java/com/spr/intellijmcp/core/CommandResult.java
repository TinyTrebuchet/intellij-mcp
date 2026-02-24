package com.spr.intellijmcp.core;

import org.jetbrains.annotations.NotNull;

public record CommandResult(boolean success, @NotNull String message) {
    public static @NotNull CommandResult ok(@NotNull String message) {
        return new CommandResult(true, message);
    }

    public static @NotNull CommandResult error(@NotNull String message) {
        return new CommandResult(false, message);
    }
}
