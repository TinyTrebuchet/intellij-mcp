package com.spr.intellijmcp.core.commands;

import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.Nullable;

public sealed interface IdeCommand permits
    BuildCommand,
    RebuildCommand,
    RunTestCommand,
    RunTestCoverageCommand,
    RunTasksCommand {
    @Nullable Project preferredProject();

    @Nullable String preferredProjectPath();

    boolean requireExplicitWhenAmbiguous();
}
