package com.spr.intellijmcp.core.commands;

import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.Nullable;

public record RunTasksCommand(
    @Nullable Project preferredProject,
    @Nullable String preferredProjectPath,
    boolean requireExplicitWhenAmbiguous,
    @Nullable String tasksExpression
) implements IdeCommand {
}
