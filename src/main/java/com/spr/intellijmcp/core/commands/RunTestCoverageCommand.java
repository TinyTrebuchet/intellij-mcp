package com.spr.intellijmcp.core.commands;

import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public record RunTestCoverageCommand(
    @Nullable Project preferredProject,
    @Nullable String preferredProjectPath,
    boolean requireExplicitWhenAmbiguous,
    @NotNull List<String> targetExpressions,
    @NotNull List<String> packageFilters
) implements IdeCommand {
}
