package com.spr.intellijmcp.core.commands;

import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public record RunTestCommand(
    @Nullable Project preferredProject,
    @Nullable String preferredProjectPath,
    boolean requireExplicitWhenAmbiguous,
    @NotNull String targetExpression
) implements IdeCommand {
}
