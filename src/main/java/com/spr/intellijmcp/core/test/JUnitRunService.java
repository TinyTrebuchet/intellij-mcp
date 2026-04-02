package com.spr.intellijmcp.core.test;

import com.spr.intellijmcp.core.TestTargetParser;
import com.spr.intellijmcp.core.TestTargetParser.TestTargetGroup;
import com.spr.intellijmcp.core.tasks.TaskContext;
import com.intellij.execution.Executor;
import com.intellij.execution.ExecutorRegistry;
import com.intellij.execution.ProgramRunnerUtil;
import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.configurations.ConfigurationFactory;
import com.intellij.execution.configurations.RunConfigurationBase;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.junit.JUnitConfiguration;
import com.intellij.execution.junit.JUnitConfigurationType;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class JUnitRunService {
    private final ExecutionListenerRegistrar executionListenerRegistrar;

    public JUnitRunService(@NotNull ExecutionListenerRegistrar executionListenerRegistrar) {
        this.executionListenerRegistrar = executionListenerRegistrar;
    }

    public void run(@NotNull Project project, @NotNull List<String> targetExpressions, @NotNull TaskContext taskContext) {
        executionListenerRegistrar.ensureRegistered(project);
        taskContext.appendOutput("[START] Preparing JUnit run for " + joinTargets(targetExpressions) + "\n");
        runInternal(project, targetExpressions, taskContext, false, List.of());
    }

    public void runWithCoverage(
        @NotNull Project project,
        @NotNull List<String> targetExpressions,
        @NotNull List<String> packageFilters,
        @NotNull TaskContext taskContext
    ) {
        executionListenerRegistrar.ensureRegistered(project);
        taskContext.appendOutput("[START] Preparing JUnit coverage run for " + joinTargets(targetExpressions) + "\n");
        List<String> normalizedPackageFilters = normalizePackageFilters(packageFilters);
        if (normalizedPackageFilters.isEmpty()) {
            taskContext.fail("At least one package filter is required for coverage.");
            taskContext.appendOutput("[ERROR] Coverage package filters were empty.\n");
            return;
        }
        executionListenerRegistrar.registerCoverageTask(taskContext.taskId(), normalizedPackageFilters);
        runInternal(project, targetExpressions, taskContext, true, normalizedPackageFilters);
    }

    private void runInternal(
        @NotNull Project project,
        @NotNull List<String> targetExpressions,
        @NotNull TaskContext taskContext,
        boolean withCoverage,
        @NotNull List<String> packageFilters
    ) {
        List<String> normalizedTargets = targetExpressions.stream()
            .map(String::trim)
            .filter(value -> !value.isEmpty())
            .distinct()
            .toList();
        List<TestTargetGroup> targets = TestTargetParser.parseGroups(normalizedTargets);
        if (targets.isEmpty()) {
            taskContext.fail(
                "Invalid targets. Use one or more of: com.example.MyTest, com.example.MyTest#testMethod, or com.example.MyTest,method1,method2."
            );
            taskContext.appendOutput("[ERROR] Invalid target expression.\n");
            clearCoverageRegistrationIfNeeded(withCoverage, taskContext);
            return;
        }

        ResolvedTargets resolvedTargets = ReadAction.compute(() -> resolveTargets(project, targets));
        if (!resolvedTargets.missingClasses().isEmpty()) {
            String missingClasses = String.join(", ", resolvedTargets.missingClasses());
            taskContext.fail("Could not find classes: " + missingClasses);
            taskContext.appendOutput("[ERROR] Classes not found: " + missingClasses + "\n");
            clearCoverageRegistrationIfNeeded(withCoverage, taskContext);
            return;
        }
        if (!resolvedTargets.missingMethods().isEmpty()) {
            String missingMethods = String.join(", ", resolvedTargets.missingMethods());
            taskContext.fail("Could not find test methods: " + missingMethods);
            taskContext.appendOutput("[ERROR] Methods not found: " + missingMethods + "\n");
            clearCoverageRegistrationIfNeeded(withCoverage, taskContext);
            return;
        }

        RunnerAndConfigurationSettings settings;
        try {
            settings = createJUnitSettings(project, resolvedTargets.targets(), taskContext.taskId(), normalizedTargets);
        } catch (NoClassDefFoundError classLoadingFailure) {
            taskContext.fail("JUnit runtime classes are unavailable. Ensure the JUnit plugin is enabled in the IDE.");
            taskContext.appendOutput("[ERROR] JUnit runtime classes unavailable.\n");
            clearCoverageRegistrationIfNeeded(withCoverage, taskContext);
            return;
        }
        if (settings == null) {
            taskContext.fail("Could not prepare JUnit run configuration.");
            taskContext.appendOutput("[ERROR] Failed preparing JUnit run configuration.\n");
            clearCoverageRegistrationIfNeeded(withCoverage, taskContext);
            return;
        }
        Executor executor = withCoverage ? coverageExecutor() : DefaultRunExecutor.getRunExecutorInstance();
        if (executor == null) {
            taskContext.fail("Coverage executor is unavailable.");
            taskContext.appendOutput("[ERROR] Coverage executor was not found.\n");
            clearCoverageRegistrationIfNeeded(withCoverage, taskContext);
            return;
        }
        if (withCoverage) {
            configureCoveragePatterns(settings.getConfiguration(), packageFilters, taskContext);
            taskContext.appendOutput("[INFO] Coverage package filters: " + String.join(",", packageFilters) + "\n");
        }
        ApplicationManager.getApplication().invokeLater(() -> {
            if (project.isDisposed()) {
                taskContext.fail("Project is disposed.");
                taskContext.appendOutput("[ERROR] Project was disposed before execution started.\n");
                clearCoverageRegistrationIfNeeded(withCoverage, taskContext);
                return;
            }

            RunManager runManager = RunManager.getInstance(project);
            runManager.setTemporaryConfiguration(settings);

            taskContext.markRunning("Run configuration submitted.");
            taskContext.appendOutput("[INFO] Submitted run configuration to executor.\n");
            try {
                ProgramRunnerUtil.executeConfiguration(settings, executor);
            } catch (RuntimeException runtimeException) {
                taskContext.fail("Unable to launch execution: " + runtimeException.getMessage());
                taskContext.appendOutput("[ERROR] Launch failed: " + runtimeException.getMessage() + "\n");
                clearCoverageRegistrationIfNeeded(withCoverage, taskContext);
            }
        });
    }

    private void clearCoverageRegistrationIfNeeded(boolean withCoverage, @NotNull TaskContext taskContext) {
        if (withCoverage) {
            executionListenerRegistrar.clearCoverageTask(taskContext.taskId());
        }
    }

    private static @Nullable Executor coverageExecutor() {
        return ExecutorRegistry.getInstance().getExecutorById("Coverage");
    }

    private static @NotNull List<String> normalizePackageFilters(@NotNull List<String> packageFilters) {
        List<String> normalized = new ArrayList<>();
        for (String packageFilter : packageFilters) {
            String value = packageFilter.trim();
            if (value.isEmpty()) {
                continue;
            }
            if (value.endsWith(".*")) {
                value = value.substring(0, value.length() - 2);
            }
            if (value.endsWith(".")) {
                value = value.substring(0, value.length() - 1);
            }
            if (!value.isEmpty() && !normalized.contains(value)) {
                normalized.add(value);
            }
        }
        return List.copyOf(normalized);
    }

    private static void configureCoveragePatterns(
        @NotNull com.intellij.execution.configurations.RunConfiguration configuration,
        @NotNull List<String> packageFilters,
        @NotNull TaskContext taskContext
    ) {
        if (!(configuration instanceof RunConfigurationBase<?> runConfigurationBase)) {
            taskContext.appendOutput("[WARN] Coverage filter configuration skipped: unsupported run configuration type.\n");
            return;
        }
        try {
            Class<?> coverageEnabledConfigurationClass = Class.forName(
                "com.intellij.execution.configurations.coverage.CoverageEnabledConfiguration"
            );
            Method getOrCreateMethod = coverageEnabledConfigurationClass.getMethod("getOrCreate", RunConfigurationBase.class);
            Object coverageEnabledConfiguration = getOrCreateMethod.invoke(null, runConfigurationBase);
            if (coverageEnabledConfiguration == null) {
                taskContext.appendOutput("[WARN] Coverage filter configuration skipped: coverage config unavailable.\n");
                return;
            }
            Method setCoverageEnabledMethod = coverageEnabledConfigurationClass.getMethod("setCoverageEnabled", boolean.class);
            setCoverageEnabledMethod.invoke(coverageEnabledConfiguration, true);

            Method setPatternsMethod = coverageEnabledConfigurationClass.getMethod("setPatterns", String[].class);
            String[] patterns = packageFilters.stream()
                .map(JUnitRunService::toCoveragePattern)
                .toArray(String[]::new);
            setPatternsMethod.invoke(coverageEnabledConfiguration, (Object) patterns);
        } catch (ReflectiveOperationException reflectionFailure) {
            taskContext.appendOutput(
                "[WARN] Unable to configure native coverage package filters: "
                    + reflectionFailure.getClass().getSimpleName()
                    + "\n"
            );
        } catch (RuntimeException runtimeException) {
            taskContext.appendOutput(
                "[WARN] Native coverage filter configuration failed: " + runtimeException.getMessage() + "\n"
            );
        }
    }

    private static @NotNull String toCoveragePattern(@NotNull String packageFilter) {
        return packageFilter.trim();
    }

    private static @NotNull String joinTargets(@NotNull List<String> targetExpressions) {
        return String.join(" | ", targetExpressions);
    }

    private @Nullable RunnerAndConfigurationSettings createJUnitSettings(
        @NotNull Project project,
        @NotNull List<ResolvedTarget> resolvedTargets,
        @NotNull String taskId,
        @NotNull List<String> targetExpressions
    ) {
        JUnitConfigurationType configurationType =
            ConfigurationTypeUtil.findConfigurationType(JUnitConfigurationType.class);
        ConfigurationFactory[] factories = configurationType.getConfigurationFactories();
        if (factories.length == 0) {
            return null;
        }
        ConfigurationFactory factory = factories[0];
        if (resolvedTargets.isEmpty()) {
            return null;
        }

        String configurationName = TaskRunProfileNames.forTargets(targetExpressions);
        RunManager runManager = RunManager.getInstance(project);
        RunnerAndConfigurationSettings settings = runManager.createConfiguration(configurationName, factory);
        JUnitConfiguration configuration = (JUnitConfiguration) settings.getConfiguration();

        JUnitConfiguration.Data data = configuration.getPersistentData();
        data.TEST_OBJECT = JUnitConfiguration.TEST_PATTERN;
        data.METHOD_NAME = "";

        ResolvedTarget firstTarget = resolvedTargets.get(0);
        data.MAIN_CLASS_NAME = firstTarget.className();
        try {
            Method setPatternsMethod = data.getClass().getMethod("setPatterns", Set.class);
            LinkedHashSet<String> patterns = new LinkedHashSet<>();
            for (ResolvedTarget resolvedTarget : resolvedTargets) {
                if (resolvedTarget.methodNames().isEmpty()) {
                    patterns.add(resolvedTarget.className());
                    continue;
                }
                for (String methodName : resolvedTarget.methodNames()) {
                    patterns.add(resolvedTarget.className() + "," + methodName);
                }
            }
            setPatternsMethod.invoke(data, patterns);
        } catch (ReflectiveOperationException reflectionFailure) {
            return null;
        }

        Module module = firstTarget.module();
        if (module != null) {
            configuration.setModule(module);
        }
        executionListenerRegistrar.registerRunProfileTask(configurationName, taskId);

        return settings;
    }

    private static @NotNull ResolvedTargets resolveTargets(
        @NotNull Project project,
        @NotNull List<TestTargetGroup> targets
    ) {
        JavaPsiFacade psiFacade = JavaPsiFacade.getInstance(project);
        GlobalSearchScope scope = GlobalSearchScope.projectScope(project);

        List<ResolvedTarget> resolvedTargets = new ArrayList<>();
        List<String> missingClasses = new ArrayList<>();
        List<String> missingMethods = new ArrayList<>();
        for (TestTargetGroup target : targets) {
            PsiClass psiClass = psiFacade.findClass(target.className(), scope);
            if (psiClass == null) {
                missingClasses.add(target.className());
                continue;
            }

            String qualifiedName = psiClass.getQualifiedName();
            if (qualifiedName == null || qualifiedName.isBlank()) {
                missingClasses.add(target.className());
                continue;
            }

            List<String> methodNames = new ArrayList<>();
            for (String methodName : target.methodNames()) {
                PsiMethod[] methods = psiClass.findMethodsByName(methodName, true);
                if (methods.length == 0) {
                    missingMethods.add(qualifiedName + "#" + methodName);
                    continue;
                }
                methodNames.add(methodName);
            }
            if (!target.methodNames().isEmpty() && methodNames.size() != target.methodNames().size()) {
                continue;
            }

            Module module = ModuleUtilCore.findModuleForPsiElement(psiClass);
            resolvedTargets.add(new ResolvedTarget(qualifiedName, List.copyOf(methodNames), module));
        }

        return new ResolvedTargets(List.copyOf(resolvedTargets), List.copyOf(missingClasses), List.copyOf(missingMethods));
    }

    private record ResolvedTargets(
        @NotNull List<ResolvedTarget> targets,
        @NotNull List<String> missingClasses,
        @NotNull List<String> missingMethods
    ) {
    }

    private record ResolvedTarget(
        @NotNull String className,
        @NotNull List<String> methodNames,
        @Nullable Module module
    ) {
    }
}
