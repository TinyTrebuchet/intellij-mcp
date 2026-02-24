package com.spr.intellijmcp.core;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public record CommandTaskSnapshot(
    @NotNull String taskId,
    @NotNull TaskType taskType,
    @NotNull TaskState state,
    @NotNull String projectName,
    @Nullable String projectPath,
    @Nullable String target,
    @NotNull String statusMessage,
    @NotNull String createdAt,
    @Nullable String startedAt,
    @Nullable String finishedAt,
    @NotNull String statusFilePath,
    @Nullable String outputFilePath
) {
    public @NotNull String toJson() {
        return "{"
            + "\"taskId\":\"" + JsonStrings.escape(taskId) + "\","
            + "\"taskType\":\"" + taskType + "\","
            + "\"state\":\"" + state + "\","
            + "\"done\":" + state.isTerminal() + ","
            + "\"project\":\"" + JsonStrings.escape(projectName) + "\","
            + "\"projectPath\":" + JsonStrings.nullableString(projectPath) + ","
            + "\"target\":" + JsonStrings.nullableString(target) + ","
            + "\"statusMessage\":\"" + JsonStrings.escape(statusMessage) + "\","
            + "\"createdAt\":\"" + JsonStrings.escape(createdAt) + "\","
            + "\"startedAt\":" + JsonStrings.nullableString(startedAt) + ","
            + "\"finishedAt\":" + JsonStrings.nullableString(finishedAt) + ","
            + "\"statusFile\":\"" + JsonStrings.escape(statusFilePath) + "\","
            + "\"outputFile\":" + JsonStrings.nullableString(outputFilePath)
            + "}";
    }

    public @NotNull String toPrettyLine() {
        String outputPart = outputFilePath == null ? "" : " output=" + outputFilePath;
        String projectPathPart = projectPath == null ? "" : " projectPath=" + projectPath;
        return "taskId=" + taskId
            + " type=" + taskType
            + " state=" + state
            + projectPathPart
            + " statusFile=" + statusFilePath
            + outputPart;
    }
}
