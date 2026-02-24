package com.spr.intellijmcp.core;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public record UsageLookupResult(
    @NotNull String projectName,
    @NotNull String target,
    @NotNull String symbolType,
    @NotNull List<UsageEntry> usages,
    int limit,
    int offset,
    int returnedCount,
    boolean hasMore,
    @Nullable Integer nextOffset,
    @Nullable String statusMessage
) {
    public @NotNull String toJson() {
        StringBuilder builder = new StringBuilder();
        builder.append("{");
        builder.append("\"project\":\"").append(JsonStrings.escape(projectName)).append("\",");
        builder.append("\"target\":\"").append(JsonStrings.escape(target)).append("\",");
        builder.append("\"symbolType\":\"").append(JsonStrings.escape(symbolType)).append("\",");
        builder.append("\"limit\":").append(limit).append(",");
        builder.append("\"offset\":").append(offset).append(",");
        builder.append("\"returnedCount\":").append(returnedCount).append(",");
        builder.append("\"hasMore\":").append(hasMore).append(",");
        builder.append("\"nextOffset\":").append(nextOffset == null ? "null" : nextOffset).append(",");
        builder.append("\"statusMessage\":").append(JsonStrings.nullableString(statusMessage)).append(",");
        builder.append("\"usages\":[");
        for (int index = 0; index < usages.size(); index++) {
            if (index > 0) {
                builder.append(",");
            }
            UsageEntry entry = usages.get(index);
            builder.append("{")
                .append("\"relativePath\":\"").append(JsonStrings.escape(entry.relativePath())).append("\",")
                .append("\"line\":").append(entry.line()).append(",")
                .append("\"column\":").append(entry.column())
                .append("}");
        }
        builder.append("]");
        builder.append("}");
        return builder.toString();
    }

    public record UsageEntry(
        @NotNull String relativePath,
        int line,
        int column
    ) {
    }
}
