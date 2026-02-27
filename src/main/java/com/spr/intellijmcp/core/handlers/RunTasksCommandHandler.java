package com.spr.intellijmcp.core.handlers;

import com.spr.intellijmcp.core.CommandTaskSnapshot;
import com.spr.intellijmcp.core.TaskType;
import com.spr.intellijmcp.core.build.GradleTasksService;
import com.spr.intellijmcp.core.commands.RunTasksCommand;
import com.spr.intellijmcp.core.dispatch.CommandHandler;
import com.spr.intellijmcp.core.project.ProjectResolver;
import com.spr.intellijmcp.core.tasks.TaskManager;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

public final class RunTasksCommandHandler implements CommandHandler<RunTasksCommand> {
    private final ProjectResolver projectResolver;
    private final TaskManager taskManager;
    private final GradleTasksService gradleTasksService;

    public RunTasksCommandHandler(
        @NotNull ProjectResolver projectResolver,
        @NotNull TaskManager taskManager,
        @NotNull GradleTasksService gradleTasksService
    ) {
        this.projectResolver = projectResolver;
        this.taskManager = taskManager;
        this.gradleTasksService = gradleTasksService;
    }

    @Override
    public @NotNull Class<RunTasksCommand> commandType() {
        return RunTasksCommand.class;
    }

    @Override
    public @NotNull CommandTaskSnapshot handle(@NotNull RunTasksCommand command) {
        String rawTasksExpression = command.tasksExpression();
        String tasksExpression = rawTasksExpression == null ? null : rawTasksExpression.trim();
        final String requestedTasksExpression = (tasksExpression == null || tasksExpression.isEmpty()) ? null : tasksExpression;
        Project project = projectResolver.resolve(
            command.preferredProject(),
            command.preferredProjectPath(),
            command.requireExplicitWhenAmbiguous()
        );
        String target = requestedTasksExpression == null ? "configuredGradleTasks" : requestedTasksExpression;
        return taskManager.submit(
            project,
            TaskType.RUN_TASKS,
            target,
            taskContext -> {
                if (requestedTasksExpression == null) {
                    gradleTasksService.runConfiguredTasks(project, taskContext);
                } else {
                    gradleTasksService.runTasks(project, requestedTasksExpression, taskContext);
                }
            }
        );
    }
}
