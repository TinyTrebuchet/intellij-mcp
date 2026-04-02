package com.spr.intellijmcp.core;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public record ReformatCodeResult(
    @NotNull String projectName,
    @NotNull String filePath,
    @Nullable String relativePath,
    @Nullable Integer startLine,
    @Nullable Integer endLine,
    boolean reformatted,
    @Nullable String statusMessage
) {
    public @NotNull String toJson() {
        return "{"
            + "\"project\":\"" + JsonStrings.escape(projectName) + "\","
            + "\"filePath\":\"" + JsonStrings.escape(filePath) + "\","
            + "\"relativePath\":" + JsonStrings.nullableString(relativePath) + ","
            + "\"startLine\":" + (startLine == null ? "null" : startLine) + ","
            + "\"endLine\":" + (endLine == null ? "null" : endLine) + ","
            + "\"reformatted\":" + reformatted + ","
            + "\"statusMessage\":" + JsonStrings.nullableString(statusMessage)
            + "}";
    }
}
