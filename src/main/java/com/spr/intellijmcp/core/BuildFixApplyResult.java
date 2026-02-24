package com.spr.intellijmcp.core;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public record BuildFixApplyResult(
    @NotNull String projectName,
    @NotNull String configPath,
    @NotNull List<BuildFixRuleResult> results,
    @Nullable String statusMessage
) {
    public @NotNull String toPrettyText() {
        if (statusMessage != null && !statusMessage.isBlank()) {
            return statusMessage;
        }

        int applied = 0;
        int skipped = 0;
        int failed = 0;
        for (BuildFixRuleResult result : results) {
            switch (result.status()) {
                case APPLIED -> applied++;
                case SKIPPED -> skipped++;
                case FAILED -> failed++;
            }
        }

        StringBuilder builder = new StringBuilder();
        builder.append("Project: ").append(projectName).append("\n");
        builder.append("Config: ").append(configPath).append("\n");
        builder.append("Applied=").append(applied)
            .append(", Skipped=").append(skipped)
            .append(", Failed=").append(failed)
            .append("\n");
        if (results.isEmpty()) {
            builder.append("No rules were executed.");
            return builder.toString();
        }
        for (BuildFixRuleResult result : results) {
            builder.append("- ").append(result.status()).append(" ")
                .append(result.key()).append(": ")
                .append(result.message()).append("\n");
        }
        return builder.toString();
    }

    public @NotNull String toJson() {
        StringBuilder builder = new StringBuilder();
        builder.append("{");
        builder.append("\"project\":\"").append(JsonStrings.escape(projectName)).append("\",");
        builder.append("\"configPath\":\"").append(JsonStrings.escape(configPath)).append("\",");
        builder.append("\"statusMessage\":").append(JsonStrings.nullableString(statusMessage)).append(",");
        builder.append("\"results\":[");
        for (int index = 0; index < results.size(); index++) {
            if (index > 0) {
                builder.append(",");
            }
            BuildFixRuleResult result = results.get(index);
            builder.append("{")
                .append("\"key\":\"").append(JsonStrings.escape(result.key())).append("\",")
                .append("\"ruleExpression\":\"").append(JsonStrings.escape(result.ruleExpression())).append("\",")
                .append("\"status\":\"").append(result.status()).append("\",")
                .append("\"message\":\"").append(JsonStrings.escape(result.message())).append("\"")
                .append("}");
        }
        builder.append("]");
        builder.append("}");
        return builder.toString();
    }

    public enum RuleStatus {
        APPLIED,
        SKIPPED,
        FAILED
    }

    public record BuildFixRuleResult(
        @NotNull String key,
        @NotNull String ruleExpression,
        @NotNull RuleStatus status,
        @NotNull String message
    ) {
    }
}
