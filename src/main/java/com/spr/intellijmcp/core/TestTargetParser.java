package com.spr.intellijmcp.core;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class TestTargetParser {
    private TestTargetParser() {
    }

    public static @Nullable TestTarget parse(@NotNull String input) {
        String normalized = input.trim();
        if (normalized.isEmpty()) {
            return null;
        }

        int hashSeparator = normalized.indexOf('#');
        int doubleColonSeparator = normalized.indexOf("::");
        int separatorIndex;
        int separatorLength;
        if (hashSeparator >= 0) {
            separatorIndex = hashSeparator;
            separatorLength = 1;
        } else if (doubleColonSeparator >= 0) {
            separatorIndex = doubleColonSeparator;
            separatorLength = 2;
        } else {
            separatorIndex = -1;
            separatorLength = 0;
        }

        if (separatorIndex < 0) {
            return normalized.contains(" ")
                ? null
                : new TestTarget(normalized, null);
        }

        String className = normalized.substring(0, separatorIndex).trim();
        String methodName = normalized.substring(separatorIndex + separatorLength).trim();
        if (className.isEmpty() || methodName.isEmpty() || methodName.contains(" ")) {
            return null;
        }

        return new TestTarget(className, methodName);
    }

    public record TestTarget(@NotNull String className, @Nullable String methodName) {
    }
}
