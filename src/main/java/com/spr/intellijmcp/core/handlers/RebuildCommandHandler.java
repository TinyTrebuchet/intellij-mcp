package com.spr.intellijmcp.core.handlers;

import com.spr.intellijmcp.core.CommandTaskSnapshot;
import com.spr.intellijmcp.core.TaskType;
import com.spr.intellijmcp.core.build.RebuildService;
import com.spr.intellijmcp.core.commands.RebuildCommand;
import com.spr.intellijmcp.core.dispatch.CommandHandler;
import com.spr.intellijmcp.core.project.ProjectResolver;
import com.spr.intellijmcp.core.tasks.TaskManager;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

public final class RebuildCommandHandler implements CommandHandler<RebuildCommand> {
    private final ProjectResolver projectResolver;
    private final TaskManager taskManager;
    private final RebuildService rebuildService;

    public RebuildCommandHandler(
        @NotNull ProjectResolver projectResolver,
        @NotNull TaskManager taskManager,
        @NotNull RebuildService rebuildService
    ) {
        this.projectResolver = projectResolver;
        this.taskManager = taskManager;
        this.rebuildService = rebuildService;
    }

    @Override
    public @NotNull Class<RebuildCommand> commandType() {
        return RebuildCommand.class;
    }

    @Override
    public @NotNull CommandTaskSnapshot handle(@NotNull RebuildCommand command) {
        Project project = projectResolver.resolve(
            command.preferredProject(),
            command.preferredProjectPath(),
            command.requireExplicitWhenAmbiguous()
        );
        return taskManager.submit(project, TaskType.REBUILD, null, taskContext -> rebuildService.run(project, taskContext));
    }
}
