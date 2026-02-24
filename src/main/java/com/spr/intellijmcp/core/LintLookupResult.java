package com.spr.intellijmcp.core;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public record LintLookupResult(
    @NotNull String projectName,
    @NotNull List<FqcnLintResult> entries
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
            FqcnLintResult entry = entries.get(index);
            builder.append("{")
                .append("\"fqcn\":\"").append(JsonStrings.escape(entry.fqcn())).append("\",")
                .append("\"relativePath\":").append(JsonStrings.nullableString(entry.relativePath())).append(",")
                .append("\"statusMessage\":").append(JsonStrings.nullableString(entry.statusMessage())).append(",")
                .append("\"lints\":[");
            for (int lintIndex = 0; lintIndex < entry.lints().size(); lintIndex++) {
                if (lintIndex > 0) {
                    builder.append(",");
                }
                LintEntry lintEntry = entry.lints().get(lintIndex);
                builder.append("{")
                    .append("\"severity\":\"").append(JsonStrings.escape(lintEntry.severity())).append("\",")
                    .append("\"line\":").append(lintEntry.line()).append(",")
                    .append("\"column\":").append(lintEntry.column()).append(",")
                    .append("\"message\":\"").append(JsonStrings.escape(lintEntry.message())).append("\"")
                    .append("}");
            }
            builder.append("]}");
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
        for (FqcnLintResult entry : entries) {
            builder.append(entry.fqcn()).append(" -> ");
            if (entry.statusMessage() != null && !entry.statusMessage().isBlank()) {
                builder.append(entry.statusMessage()).append("\n");
                continue;
            }
            if (entry.lints().isEmpty()) {
                builder.append("No lint errors.\n");
                continue;
            }
            builder.append("\n");
            for (LintEntry lintEntry : entry.lints()) {
                if (entry.relativePath() != null) {
                    builder.append("- ")
                        .append(entry.relativePath())
                        .append(":")
                        .append(lintEntry.line())
                        .append(":")
                        .append(lintEntry.column())
                        .append(" ");
                } else {
                    builder.append("- ");
                }
                builder.append("[").append(lintEntry.severity()).append("] ")
                    .append(lintEntry.message())
                    .append("\n");
            }
        }
        return builder.toString();
    }

    public record FqcnLintResult(
        @NotNull String fqcn,
        @Nullable String relativePath,
        @NotNull List<LintEntry> lints,
        @Nullable String statusMessage
    ) {
    }

    public record LintEntry(
        @NotNull String severity,
        int line,
        int column,
        @NotNull String message
    ) {
    }
}
