package com.spr.intellijmcp.core;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public record ImplementationLookupResult(
    @NotNull String projectName,
    @NotNull String targetFqcn,
    @Nullable String targetRelativePath,
    @NotNull List<ImplementationEntry> implementations,
    @Nullable String statusMessage
) {
    public @NotNull String toJson() {
        StringBuilder builder = new StringBuilder();
        builder.append("{");
        builder.append("\"project\":\"").append(JsonStrings.escape(projectName)).append("\",");
        builder.append("\"targetFqcn\":\"").append(JsonStrings.escape(targetFqcn)).append("\",");
        builder.append("\"targetRelativePath\":").append(JsonStrings.nullableString(targetRelativePath)).append(",");
        builder.append("\"statusMessage\":").append(JsonStrings.nullableString(statusMessage)).append(",");
        builder.append("\"implementations\":[");
        for (int index = 0; index < implementations.size(); index++) {
            if (index > 0) {
                builder.append(",");
            }
            ImplementationEntry entry = implementations.get(index);
            builder.append("{")
                .append("\"fqcn\":\"").append(JsonStrings.escape(entry.fqcn())).append("\",")
                .append("\"relativePath\":\"").append(JsonStrings.escape(entry.relativePath())).append("\"")
                .append("}");
        }
        builder.append("]");
        builder.append("}");
        return builder.toString();
    }

    public @NotNull String toPrettyText() {
        if (statusMessage != null && !statusMessage.isBlank()) {
            return statusMessage;
        }
        StringBuilder builder = new StringBuilder();
        builder.append("Target: ").append(targetFqcn);
        if (targetRelativePath != null) {
            builder.append(" -> ").append(targetRelativePath);
        }
        builder.append("\n");
        if (implementations.isEmpty()) {
            builder.append("No implementations found.");
            return builder.toString();
        }
        builder.append("Implementations:\n");
        for (ImplementationEntry entry : implementations) {
            builder.append("- ").append(entry.fqcn()).append(" -> ").append(entry.relativePath()).append("\n");
        }
        return builder.toString();
    }

    public record ImplementationEntry(
        @NotNull String fqcn,
        @NotNull String relativePath
    ) {
    }
}
