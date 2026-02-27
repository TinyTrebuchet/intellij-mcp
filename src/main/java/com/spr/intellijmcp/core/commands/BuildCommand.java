package com.spr.intellijmcp.core.commands;

import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.Nullable;

public record BuildCommand(
    @Nullable Project preferredProject,
    @Nullable String preferredProjectPath,
    boolean requireExplicitWhenAmbiguous,
    boolean rebuild
) implements IdeCommand {
}
