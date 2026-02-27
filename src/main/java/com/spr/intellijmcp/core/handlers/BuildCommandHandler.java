package com.spr.intellijmcp.core.handlers;

import com.spr.intellijmcp.core.CommandTaskSnapshot;
import com.spr.intellijmcp.core.TaskType;
import com.spr.intellijmcp.core.build.BuildService;
import com.spr.intellijmcp.core.build.RebuildService;
import com.spr.intellijmcp.core.commands.BuildCommand;
import com.spr.intellijmcp.core.dispatch.CommandHandler;
import com.spr.intellijmcp.core.project.ProjectResolver;
import com.spr.intellijmcp.core.tasks.TaskManager;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

public final class BuildCommandHandler implements CommandHandler<BuildCommand> {
    private final ProjectResolver projectResolver;
    private final TaskManager taskManager;
    private final BuildService buildService;
    private final RebuildService rebuildService;

    public BuildCommandHandler(
        @NotNull ProjectResolver projectResolver,
        @NotNull TaskManager taskManager,
        @NotNull BuildService buildService,
        @NotNull RebuildService rebuildService
    ) {
        this.projectResolver = projectResolver;
        this.taskManager = taskManager;
        this.buildService = buildService;
        this.rebuildService = rebuildService;
    }

    @Override
    public @NotNull Class<BuildCommand> commandType() {
        return BuildCommand.class;
    }

    @Override
    public @NotNull CommandTaskSnapshot handle(@NotNull BuildCommand command) {
        Project project = projectResolver.resolve(
            command.preferredProject(),
            command.preferredProjectPath(),
            command.requireExplicitWhenAmbiguous()
        );
        if (command.rebuild()) {
            return taskManager.submit(project, TaskType.REBUILD, null, taskContext -> rebuildService.run(project, taskContext));
        }
        return taskManager.submit(project, TaskType.BUILD, null, taskContext -> buildService.run(project, taskContext));
    }
}
