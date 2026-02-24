package com.spr.intellijmcp.core;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class JsonStrings {
    private JsonStrings() {
    }

    public static @NotNull String escape(@NotNull String value) {
        String escaped = value.replace("\\", "\\\\").replace("\"", "\\\"");
        escaped = escaped.replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
        return escaped;
    }

    public static @NotNull String nullableString(@Nullable String value) {
        return value == null ? "null" : "\"" + escape(value) + "\"";
    }
}
