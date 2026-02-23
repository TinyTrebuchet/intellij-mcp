package com.spr.intellijmcp.core;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public record ClassPathLookupResult(
    @NotNull String projectName,
    @NotNull List<ClassPathLookupEntry> entries
) {
    public @NotNull String toJson() {
        StringBuilder builder = new StringBuilder();
        builder.append("{");
        builder.append("\"project\":\"").append(JsonStrings.escape(projectName)).append("\",");
        builder.append("\"entries\":[");
        for (int index = 0; index < entries.size(); index++) {
            if (index > 0) {
                builder.append(",");
            }
            ClassPathLookupEntry entry = entries.get(index);
            builder.append("{")
                .append("\"fqcn\":\"").append(JsonStrings.escape(entry.fqcn())).append("\",")
                .append("\"found\":").append(entry.relativePath() != null).append(",")
                .append("\"relativePath\":").append(JsonStrings.nullableString(entry.relativePath())).append(",")
                .append("\"statusMessage\":").append(JsonStrings.nullableString(entry.statusMessage()))
                .append("}");
        }
        builder.append("]");
        builder.append("}");
        return builder.toString();
    }

    public @NotNull String toPrettyText() {
        if (entries.isEmpty()) {
            return "No class names were provided.";
        }
        StringBuilder builder = new StringBuilder();
        for (ClassPathLookupEntry entry : entries) {
            builder.append(entry.fqcn()).append(" -> ");
            if (entry.relativePath() != null) {
                builder.append(entry.relativePath());
            } else {
                builder.append("NOT_FOUND");
                if (entry.statusMessage() != null && !entry.statusMessage().isBlank()) {
                    builder.append(" (").append(entry.statusMessage()).append(")");
                }
            }
            builder.append("\n");
        }
        return builder.toString();
    }

    public record ClassPathLookupEntry(
        @NotNull String fqcn,
        @Nullable String relativePath,
        @Nullable String statusMessage
    ) {
    }
}
