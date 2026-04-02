package com.spr.intellijmcp.core.handlers;

import com.spr.intellijmcp.core.CommandTaskSnapshot;
import com.spr.intellijmcp.core.TaskType;
import com.spr.intellijmcp.core.commands.RunTestCoverageCommand;
import com.spr.intellijmcp.core.dispatch.CommandHandler;
import com.spr.intellijmcp.core.project.ProjectResolver;
import com.spr.intellijmcp.core.tasks.TaskManager;
import com.spr.intellijmcp.core.test.JUnitRunService;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

import java.util.List;

public final class RunTestCoverageCommandHandler implements CommandHandler<RunTestCoverageCommand> {
    private final ProjectResolver projectResolver;
    private final TaskManager taskManager;
    private final JUnitRunService jUnitRunService;

    public RunTestCoverageCommandHandler(
        @NotNull ProjectResolver projectResolver,
        @NotNull TaskManager taskManager,
        @NotNull JUnitRunService jUnitRunService
    ) {
        this.projectResolver = projectResolver;
        this.taskManager = taskManager;
        this.jUnitRunService = jUnitRunService;
    }

    @Override
    public @NotNull Class<RunTestCoverageCommand> commandType() {
        return RunTestCoverageCommand.class;
    }

    @Override
    public @NotNull CommandTaskSnapshot handle(@NotNull RunTestCoverageCommand command) {
        List<String> normalizedTargets = command.targetExpressions().stream()
            .map(String::trim)
            .filter(value -> !value.isEmpty())
            .distinct()
            .toList();
        if (normalizedTargets.isEmpty()) {
            throw new IllegalArgumentException("At least one target is required.");
        }
        List<String> packageFilters = normalizePackageFilters(command.packageFilters());
        if (packageFilters.isEmpty()) {
            throw new IllegalArgumentException("At least one package filter is required.");
        }

        Project project = projectResolver.resolve(
            command.preferredProject(),
            command.preferredProjectPath(),
            command.requireExplicitWhenAmbiguous()
        );
        return taskManager.submit(
            project,
            TaskType.RUN_TEST_COVERAGE,
            String.join(" | ", normalizedTargets),
            taskContext -> jUnitRunService.runWithCoverage(project, normalizedTargets, packageFilters, taskContext)
        );
    }

    private static @NotNull List<String> normalizePackageFilters(@NotNull List<String> packageFilters) {
        return packageFilters.stream()
            .map(String::trim)
            .filter(value -> !value.isEmpty())
            .map(value -> value.endsWith(".*") ? value.substring(0, value.length() - 2) : value)
            .map(value -> value.endsWith(".") ? value.substring(0, value.length() - 1) : value)
            .filter(value -> !value.isEmpty())
            .distinct()
            .toList();
    }
}
