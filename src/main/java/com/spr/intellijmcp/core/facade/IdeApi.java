package com.spr.intellijmcp.core.facade;

import com.spr.intellijmcp.core.BuildFixApplyResult;
import com.spr.intellijmcp.core.ClassPathLookupResult;
import com.spr.intellijmcp.core.CommandResult;
import com.spr.intellijmcp.core.CommandTaskSnapshot;
import com.spr.intellijmcp.core.DecompiledClassResult;
import com.spr.intellijmcp.core.ImplementationLookupResult;
import com.spr.intellijmcp.core.LintLookupResult;
import com.spr.intellijmcp.core.ReformatCodeResult;
import com.spr.intellijmcp.core.UsageLookupResult;
import com.spr.intellijmcp.core.commands.BuildCommand;
import com.spr.intellijmcp.core.commands.RunTestCoverageCommand;
import com.spr.intellijmcp.core.commands.RunTasksCommand;
import com.spr.intellijmcp.core.commands.RebuildCommand;
import com.spr.intellijmcp.core.commands.RunTestCommand;
import com.spr.intellijmcp.core.build.BuildService;
import com.spr.intellijmcp.core.build.GradleTasksService;
import com.spr.intellijmcp.core.build.RebuildService;
import com.spr.intellijmcp.core.buildfix.BuildFixService;
import com.spr.intellijmcp.core.dispatch.CommandDispatcher;
import com.spr.intellijmcp.core.dispatch.HandlerRegistry;
import com.spr.intellijmcp.core.handlers.BuildCommandHandler;
import com.spr.intellijmcp.core.handlers.RebuildCommandHandler;
import com.spr.intellijmcp.core.handlers.RunTestCoverageCommandHandler;
import com.spr.intellijmcp.core.handlers.RunTasksCommandHandler;
import com.spr.intellijmcp.core.handlers.RunTestCommandHandler;
import com.spr.intellijmcp.core.project.ProjectResolver;
import com.spr.intellijmcp.core.psi.ClassPathLookupService;
import com.spr.intellijmcp.core.psi.ImplementationLookupService;
import com.spr.intellijmcp.core.psi.JarDecompileService;
import com.spr.intellijmcp.core.psi.LintLookupService;
import com.spr.intellijmcp.core.psi.ReformatCodeService;
import com.spr.intellijmcp.core.psi.UsageLookupService;
import com.spr.intellijmcp.core.tasks.FileTaskStore;
import com.spr.intellijmcp.core.tasks.TaskManager;
import com.spr.intellijmcp.core.test.ExecutionListenerRegistrar;
import com.spr.intellijmcp.core.test.JUnitRunService;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.NoSuchElementException;

public final class IdeApi {
    private final ProjectResolver projectResolver;
    private final CommandDispatcher commandDispatcher;
    private final TaskManager taskManager;
    private final ClassPathLookupService classPathLookupService;
    private final ImplementationLookupService implementationLookupService;
    private final UsageLookupService usageLookupService;
    private final LintLookupService lintLookupService;
    private final JarDecompileService jarDecompileService;
    private final ReformatCodeService reformatCodeService;
    private final BuildFixService buildFixService;

    public IdeApi() {
        this.projectResolver = new ProjectResolver();
        this.taskManager = new TaskManager(new FileTaskStore());
        this.classPathLookupService = new ClassPathLookupService();
        this.implementationLookupService = new ImplementationLookupService();
        this.usageLookupService = new UsageLookupService();
        this.lintLookupService = new LintLookupService();
        this.jarDecompileService = new JarDecompileService();
        this.reformatCodeService = new ReformatCodeService();
        this.buildFixService = new BuildFixService();

        BuildService buildService = new BuildService();
        RebuildService rebuildService = new RebuildService(buildFixService);
        GradleTasksService gradleTasksService = new GradleTasksService();
        ExecutionListenerRegistrar listenerRegistrar = new ExecutionListenerRegistrar(taskManager);
        JUnitRunService jUnitRunService = new JUnitRunService(listenerRegistrar);
        this.commandDispatcher = new CommandDispatcher(
            new HandlerRegistry(List.of(
                new BuildCommandHandler(projectResolver, taskManager, buildService),
                new RebuildCommandHandler(projectResolver, taskManager, rebuildService),
                new RunTasksCommandHandler(projectResolver, taskManager, gradleTasksService),
                new RunTestCommandHandler(projectResolver, taskManager, jUnitRunService),
                new RunTestCoverageCommandHandler(projectResolver, taskManager, jUnitRunService)
            ))
        );
    }

    public @NotNull CommandResult triggerRebuild(@Nullable Project preferredProject) {
        try {
            CommandTaskSnapshot task = submitRebuildTask(preferredProject);
            return CommandResult.ok("Rebuild accepted. " + task.toPrettyLine());
        } catch (IllegalStateException exception) {
            return CommandResult.error(exception.getMessage());
        }
    }

    public @NotNull CommandResult triggerRunTest(@Nullable Project preferredProject, @NotNull List<String> targetExpressions) {
        try {
            CommandTaskSnapshot task = submitRunTestTask(preferredProject, targetExpressions);
            return CommandResult.ok("Run test accepted. " + task.toPrettyLine());
        } catch (IllegalStateException | IllegalArgumentException exception) {
            return CommandResult.error(exception.getMessage());
        }
    }

    public @NotNull CommandTaskSnapshot submitRebuildTask(@Nullable Project preferredProject) {
        return commandDispatcher.dispatch(new RebuildCommand(preferredProject, null, false));
    }

    public @NotNull CommandTaskSnapshot submitBuildTask(@Nullable Project preferredProject) {
        return commandDispatcher.dispatch(new BuildCommand(preferredProject, null, false));
    }

    public @NotNull CommandTaskSnapshot submitRunTestTask(
        @Nullable Project preferredProject,
        @NotNull List<String> targetExpressions
    ) {
        return commandDispatcher.dispatch(new RunTestCommand(preferredProject, null, false, targetExpressions));
    }

    public @NotNull CommandTaskSnapshot submitRunTasksTask(@Nullable Project preferredProject) {
        return commandDispatcher.dispatch(new RunTasksCommand(preferredProject, null, false, null));
    }

    public @NotNull CommandTaskSnapshot submitRunTasksTask(
        @Nullable Project preferredProject,
        @Nullable String tasksExpression
    ) {
        return commandDispatcher.dispatch(new RunTasksCommand(preferredProject, null, false, tasksExpression));
    }

    public @NotNull CommandTaskSnapshot submitRunTestCoverageTask(
        @Nullable Project preferredProject,
        @NotNull List<String> targetExpressions,
        @NotNull List<String> packageFilters
    ) {
        return commandDispatcher.dispatch(
            new RunTestCoverageCommand(preferredProject, null, false, targetExpressions, packageFilters)
        );
    }

    public @NotNull CommandTaskSnapshot submitRebuildTaskForProjectSelector(@NotNull String preferredProjectPath) {
        return commandDispatcher.dispatch(new RebuildCommand(null, preferredProjectPath, true));
    }

    public @NotNull CommandTaskSnapshot submitBuildTaskForProjectSelector(@NotNull String preferredProjectPath) {
        return commandDispatcher.dispatch(new BuildCommand(null, preferredProjectPath, true));
    }

    public @NotNull CommandTaskSnapshot submitRunTestTaskForProjectSelector(
        @NotNull String preferredProjectPath,
        @NotNull List<String> targetExpressions
    ) {
        return commandDispatcher.dispatch(new RunTestCommand(null, preferredProjectPath, true, targetExpressions));
    }

    public @NotNull CommandTaskSnapshot submitRunTasksTaskForProjectSelector(@NotNull String preferredProjectPath) {
        return commandDispatcher.dispatch(new RunTasksCommand(null, preferredProjectPath, true, null));
    }

    public @NotNull CommandTaskSnapshot submitRunTasksTaskForProjectSelector(
        @NotNull String preferredProjectPath,
        @Nullable String tasksExpression
    ) {
        return commandDispatcher.dispatch(new RunTasksCommand(null, preferredProjectPath, true, tasksExpression));
    }

    public @NotNull CommandTaskSnapshot submitRunTestCoverageTaskForProjectSelector(
        @NotNull String preferredProjectPath,
        @NotNull List<String> targetExpressions,
        @NotNull List<String> packageFilters
    ) {
        return commandDispatcher.dispatch(
            new RunTestCoverageCommand(null, preferredProjectPath, true, targetExpressions, packageFilters)
        );
    }

    public @NotNull ClassPathLookupResult lookupClassPaths(
        @Nullable Project preferredProject,
        @NotNull List<String> fqcnInputs
    ) {
        Project project = projectResolver.resolve(preferredProject);
        return classPathLookupService.lookup(project, fqcnInputs);
    }

    public @NotNull ClassPathLookupResult lookupClassPathsForProjectSelector(
        @NotNull String preferredProjectPath,
        @NotNull List<String> fqcnInputs
    ) {
        Project project = projectResolver.resolve(null, preferredProjectPath, true);
        return classPathLookupService.lookup(project, fqcnInputs);
    }

    public @NotNull ImplementationLookupResult findImplementations(
        @Nullable Project preferredProject,
        @NotNull String fqcnInput
    ) {
        Project project = projectResolver.resolve(preferredProject);
        return implementationLookupService.findImplementations(project, fqcnInput);
    }

    public @NotNull ImplementationLookupResult findImplementationsForProjectSelector(
        @NotNull String preferredProjectPath,
        @NotNull String fqcnInput
    ) {
        Project project = projectResolver.resolve(null, preferredProjectPath, true);
        return implementationLookupService.findImplementations(project, fqcnInput);
    }

    public @NotNull UsageLookupResult findClassUsages(
        @Nullable Project preferredProject,
        @NotNull String fqcnInput,
        int limit,
        int offset
    ) {
        Project project = projectResolver.resolve(preferredProject);
        return usageLookupService.findClassUsages(project, fqcnInput, limit, offset);
    }

    public @NotNull UsageLookupResult findClassUsagesForProjectSelector(
        @NotNull String preferredProjectPath,
        @NotNull String fqcnInput,
        int limit,
        int offset
    ) {
        Project project = projectResolver.resolve(null, preferredProjectPath, true);
        return usageLookupService.findClassUsages(project, fqcnInput, limit, offset);
    }

    public @NotNull UsageLookupResult findMethodUsages(
        @Nullable Project preferredProject,
        @NotNull String methodTargetInput,
        int limit,
        int offset
    ) {
        Project project = projectResolver.resolve(preferredProject);
        return usageLookupService.findMethodUsages(project, methodTargetInput, limit, offset);
    }

    public @NotNull UsageLookupResult findMethodUsagesForProjectSelector(
        @NotNull String preferredProjectPath,
        @NotNull String methodTargetInput,
        int limit,
        int offset
    ) {
        Project project = projectResolver.resolve(null, preferredProjectPath, true);
        return usageLookupService.findMethodUsages(project, methodTargetInput, limit, offset);
    }

    public @NotNull UsageLookupResult findUsages(
        @Nullable Project preferredProject,
        @NotNull String targetInput,
        int limit,
        int offset
    ) {
        Project project = projectResolver.resolve(preferredProject);
        return usageLookupService.findUsages(project, targetInput, limit, offset);
    }

    public @NotNull UsageLookupResult findUsagesForProjectSelector(
        @NotNull String preferredProjectPath,
        @NotNull String targetInput,
        int limit,
        int offset
    ) {
        Project project = projectResolver.resolve(null, preferredProjectPath, true);
        return usageLookupService.findUsages(project, targetInput, limit, offset);
    }

    public @NotNull LintLookupResult findLints(
        @Nullable Project preferredProject,
        @NotNull List<String> fqcnInputs,
        boolean includeWarnings
    ) {
        Project project = projectResolver.resolve(preferredProject);
        return lintLookupService.lookup(project, fqcnInputs, includeWarnings);
    }

    public @NotNull LintLookupResult findLintsForProjectSelector(
        @NotNull String preferredProjectPath,
        @NotNull List<String> fqcnInputs,
        boolean includeWarnings
    ) {
        Project project = projectResolver.resolve(null, preferredProjectPath, true);
        return lintLookupService.lookup(project, fqcnInputs, includeWarnings);
    }

    public @NotNull DecompiledClassResult decompileJarClass(
        @Nullable Project preferredProject,
        @NotNull String jarPath,
        @NotNull String fqcn
    ) {
        Project project = projectResolver.resolve(preferredProject);
        return jarDecompileService.decompile(project, jarPath, fqcn);
    }

    public @NotNull DecompiledClassResult decompileJarClassForProjectSelector(
        @NotNull String preferredProjectPath,
        @NotNull String jarPath,
        @NotNull String fqcn
    ) {
        Project project = projectResolver.resolve(null, preferredProjectPath, true);
        return jarDecompileService.decompile(project, jarPath, fqcn);
    }

    public @NotNull ReformatCodeResult reformatCode(
        @Nullable Project preferredProject,
        @NotNull String filePath,
        @Nullable Integer startLine,
        @Nullable Integer endLine
    ) {
        Project project = projectResolver.resolve(preferredProject);
        return reformatCodeService.reformat(project, filePath, startLine, endLine);
    }

    public @NotNull ReformatCodeResult reformatCodeForProjectSelector(
        @NotNull String preferredProjectPath,
        @NotNull String filePath,
        @Nullable Integer startLine,
        @Nullable Integer endLine
    ) {
        Project project = projectResolver.resolve(null, preferredProjectPath, true);
        return reformatCodeService.reformat(project, filePath, startLine, endLine);
    }

    public @NotNull String getBuildFixConfigPath() {
        return buildFixService.getBuildFixConfigPath();
    }

    public @NotNull BuildFixApplyResult applyBuildFixesFromConfig(@Nullable Project preferredProject) {
        Project project = projectResolver.resolve(preferredProject);
        return buildFixService.apply(project);
    }

    public @NotNull BuildFixApplyResult applyBuildFixesFromConfigForProjectSelector(@NotNull String preferredProjectPath) {
        Project project = projectResolver.resolve(null, preferredProjectPath, true);
        return buildFixService.apply(project);
    }

    public boolean isProjectOperableForProjectSelector(@NotNull String preferredProjectPath) {
        try {
            projectResolver.resolve(null, preferredProjectPath, true);
            return true;
        } catch (NoSuchElementException | IllegalArgumentException | IllegalStateException ignored) {
            return false;
        }
    }

    public @Nullable CommandTaskSnapshot getTask(@NotNull String taskId) {
        return taskManager.getTask(taskId);
    }

    public @Nullable CommandTaskSnapshot waitForTask(@NotNull String taskId, long waitMs, long pollMs) {
        return taskManager.waitForTask(taskId, waitMs, pollMs);
    }

    public @NotNull List<CommandTaskSnapshot> getInFlightTasks() {
        return taskManager.getInFlightTasks();
    }

    public @NotNull CommandTaskSnapshot cancelQueuedTask(@NotNull String taskId) {
        return taskManager.cancelQueuedTask(taskId);
    }
}
