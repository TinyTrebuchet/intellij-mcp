package com.spr.intellijmcp.core.handlers;

import com.spr.intellijmcp.core.CommandTaskSnapshot;
import com.spr.intellijmcp.core.TaskType;
import com.spr.intellijmcp.core.commands.RunTestCommand;
import com.spr.intellijmcp.core.dispatch.CommandHandler;
import com.spr.intellijmcp.core.project.ProjectResolver;
import com.spr.intellijmcp.core.tasks.TaskManager;
import com.spr.intellijmcp.core.test.JUnitRunService;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

public final class RunTestCommandHandler implements CommandHandler<RunTestCommand> {
    private final ProjectResolver projectResolver;
    private final TaskManager taskManager;
    private final JUnitRunService jUnitRunService;

    public RunTestCommandHandler(
        @NotNull ProjectResolver projectResolver,
        @NotNull TaskManager taskManager,
        @NotNull JUnitRunService jUnitRunService
    ) {
        this.projectResolver = projectResolver;
        this.taskManager = taskManager;
        this.jUnitRunService = jUnitRunService;
    }

    @Override
    public @NotNull Class<RunTestCommand> commandType() {
        return RunTestCommand.class;
    }

    @Override
    public @NotNull CommandTaskSnapshot handle(@NotNull RunTestCommand command) {
        String normalizedTarget = command.targetExpression().trim();
        if (normalizedTarget.isEmpty()) {
            throw new IllegalArgumentException("Target is required.");
        }

        Project project = projectResolver.resolve(
            command.preferredProject(),
            command.preferredProjectPath(),
            command.requireExplicitWhenAmbiguous()
        );
        return taskManager.submit(
            project,
            TaskType.RUN_TEST,
            normalizedTarget,
            taskContext -> jUnitRunService.run(project, normalizedTarget, taskContext)
        );
    }
}
