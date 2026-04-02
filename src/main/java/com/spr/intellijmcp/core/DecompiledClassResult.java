package com.spr.intellijmcp.core;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public record DecompiledClassResult(
    @NotNull String projectName,
    @NotNull String jarPath,
    @NotNull String fqcn,
    @Nullable String entryPath,
    @Nullable String contentOrigin,
    @Nullable String content,
    @Nullable String statusMessage
) {
    public @NotNull String toJson() {
        return "{"
            + "\"project\":\"" + JsonStrings.escape(projectName) + "\","
            + "\"jarPath\":\"" + JsonStrings.escape(jarPath) + "\","
            + "\"fqcn\":\"" + JsonStrings.escape(fqcn) + "\","
            + "\"entryPath\":" + JsonStrings.nullableString(entryPath) + ","
            + "\"contentOrigin\":" + JsonStrings.nullableString(contentOrigin) + ","
            + "\"content\":" + JsonStrings.nullableString(content) + ","
            + "\"statusMessage\":" + JsonStrings.nullableString(statusMessage)
            + "}";
    }

    public @NotNull String toPrettyText() {
        if (statusMessage != null && !statusMessage.isBlank()) {
            return statusMessage;
        }
        return content == null ? "" : content;
    }
}
