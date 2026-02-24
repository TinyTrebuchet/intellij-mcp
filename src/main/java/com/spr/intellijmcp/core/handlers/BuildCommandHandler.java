package com.spr.intellijmcp.core.handlers;

import com.spr.intellijmcp.core.CommandTaskSnapshot;
import com.spr.intellijmcp.core.TaskType;
import com.spr.intellijmcp.core.build.BuildService;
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

    public BuildCommandHandler(
        @NotNull ProjectResolver projectResolver,
        @NotNull TaskManager taskManager,
        @NotNull BuildService buildService
    ) {
        this.projectResolver = projectResolver;
        this.taskManager = taskManager;
        this.buildService = buildService;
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
        return taskManager.submit(project, TaskType.BUILD, null, taskContext -> buildService.run(project, taskContext));
    }
}
