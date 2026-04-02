package com.spr.intellijmcp.core;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

public final class TestTargetParser {
    private TestTargetParser() {
    }

    public static @Nullable TestTarget parse(@NotNull String input) {
        TestTargetGroup group = parseGroup(input);
        if (group == null) {
            return null;
        }
        if (group.methodNames().size() > 1) {
            return null;
        }
        return new TestTarget(group.className(), group.methodName());
    }

    public static @NotNull List<TestTargetGroup> parseGroups(@NotNull List<String> inputs) {
        List<TestTargetGroup> groups = new ArrayList<>();
        for (String input : inputs) {
            if (input == null) {
                continue;
            }
            TestTargetGroup group = parseGroup(input);
            if (group == null) {
                return List.of();
            }
            groups.add(group);
        }
        return List.copyOf(groups);
    }

    public static @Nullable TestTargetGroup parseGroup(@NotNull String input) {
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
            if (normalized.contains(",")) {
                String[] parts = normalized.split(",");
                if (parts.length < 2) {
                    return null;
                }
                String className = parts[0].trim();
                if (className.isEmpty() || className.contains(" ")) {
                    return null;
                }
                List<String> methods = new ArrayList<>();
                for (int i = 1; i < parts.length; i++) {
                    String methodName = parts[i].trim();
                    if (methodName.isEmpty() || methodName.contains(" ")) {
                        return null;
                    }
                    if (!methods.contains(methodName)) {
                        methods.add(methodName);
                    }
                }
                if (methods.isEmpty()) {
                    return null;
                }
                return new TestTargetGroup(className, List.copyOf(methods));
            }
            return normalized.contains(" ")
                ? null
                : new TestTargetGroup(normalized, List.of());
        }

        String className = normalized.substring(0, separatorIndex).trim();
        String methodName = normalized.substring(separatorIndex + separatorLength).trim();
        if (className.isEmpty() || methodName.isEmpty() || methodName.contains(" ")) {
            return null;
        }

        return new TestTargetGroup(className, List.of(methodName));
    }

    public record TestTarget(@NotNull String className, @Nullable String methodName) {
    }

    public record TestTargetGroup(@NotNull String className, @NotNull List<String> methodNames) {
        public @Nullable String methodName() {
            return methodNames.isEmpty() ? null : methodNames.get(0);
        }
    }
}
