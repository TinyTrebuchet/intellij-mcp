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

    public void run(@NotNull Project project, @NotNull String targetExpression, @NotNull TaskContext taskContext) {
        executionListenerRegistrar.ensureRegistered(project);
        taskContext.appendOutput("[START] Preparing JUnit run for " + targetExpression + "\n");
        runInternal(project, targetExpression, taskContext, false, List.of());
    }

    public void runWithCoverage(
        @NotNull Project project,
        @NotNull String targetExpression,
        @NotNull List<String> packageFilters,
        @NotNull TaskContext taskContext
    ) {
        executionListenerRegistrar.ensureRegistered(project);
        taskContext.appendOutput("[START] Preparing JUnit coverage run for " + targetExpression + "\n");
        List<String> normalizedPackageFilters = normalizePackageFilters(packageFilters);
        if (normalizedPackageFilters.isEmpty()) {
            taskContext.fail("At least one package filter is required for coverage.");
            taskContext.appendOutput("[ERROR] Coverage package filters were empty.\n");
            return;
        }
        executionListenerRegistrar.registerCoverageTask(taskContext.taskId(), normalizedPackageFilters);
        runInternal(project, targetExpression, taskContext, true, normalizedPackageFilters);
    }

    private void runInternal(
        @NotNull Project project,
        @NotNull String targetExpression,
        @NotNull TaskContext taskContext,
        boolean withCoverage,
        @NotNull List<String> packageFilters
    ) {
        TestTargetGroup target = TestTargetParser.parseGroup(targetExpression);
        if (target == null) {
            taskContext.fail("Invalid target. Use com.example.MyTest, com.example.MyTest#testMethod, or com.example.MyTest,method1,method2.");
            taskContext.appendOutput("[ERROR] Invalid target expression.\n");
            clearCoverageRegistrationIfNeeded(withCoverage, taskContext);
            return;
        }

        PsiClass psiClass = ReadAction.compute(
            () -> JavaPsiFacade.getInstance(project)
                .findClass(target.className(), GlobalSearchScope.projectScope(project))
        );
        if (psiClass == null) {
            taskContext.fail("Could not find class: " + target.className());
            taskContext.appendOutput("[ERROR] Class not found: " + target.className() + "\n");
            clearCoverageRegistrationIfNeeded(withCoverage, taskContext);
            return;
        }

        RunnerAndConfigurationSettings settings;
        try {
            settings = createJUnitSettings(project, psiClass, target.methodNames(), taskContext.taskId(), targetExpression);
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

    private @Nullable RunnerAndConfigurationSettings createJUnitSettings(
        @NotNull Project project,
        @NotNull PsiClass psiClass,
        @NotNull List<String> methodNames,
        @NotNull String taskId,
        @NotNull String targetExpression
    ) {
        JUnitConfigurationType configurationType =
            ConfigurationTypeUtil.findConfigurationType(JUnitConfigurationType.class);
        ConfigurationFactory[] factories = configurationType.getConfigurationFactories();
        if (factories.length == 0) {
            return null;
        }
        ConfigurationFactory factory = factories[0];

        String className = ReadAction.compute(psiClass::getQualifiedName);
        if (className == null || className.isBlank()) {
            return null;
        }

        String configurationName = TaskRunProfileNames.forTarget(targetExpression);
        RunManager runManager = RunManager.getInstance(project);
        RunnerAndConfigurationSettings settings = runManager.createConfiguration(configurationName, factory);
        JUnitConfiguration configuration = (JUnitConfiguration) settings.getConfiguration();

        JUnitConfiguration.Data data = configuration.getPersistentData();
        data.MAIN_CLASS_NAME = className;

        if (methodNames.isEmpty()) {
            data.TEST_OBJECT = JUnitConfiguration.TEST_CLASS;
            data.METHOD_NAME = "";
        } else if (methodNames.size() == 1) {
            String methodName = methodNames.get(0);
            boolean methodExists = ReadAction.compute(() -> {
                PsiMethod[] methods = psiClass.findMethodsByName(methodName, true);
                return methods.length > 0;
            });
            if (!methodExists) {
                return null;
            }
            data.TEST_OBJECT = JUnitConfiguration.TEST_METHOD;
            data.METHOD_NAME = methodName;
        } else {
            Set<String> missingMethods = ReadAction.compute(() -> {
                Set<String> missing = new LinkedHashSet<>();
                for (String methodName : methodNames) {
                    PsiMethod[] methods = psiClass.findMethodsByName(methodName, true);
                    if (methods.length == 0) {
                        missing.add(methodName);
                    }
                }
                return missing;
            });
            if (!missingMethods.isEmpty()) {
                return null;
            }
            data.TEST_OBJECT = JUnitConfiguration.TEST_PATTERN;
            data.METHOD_NAME = "";
            try {
                Method setPatternsMethod = data.getClass().getMethod("setPatterns", Set.class);
                LinkedHashSet<String> patterns = new LinkedHashSet<>();
                for (String methodName : methodNames) {
                    patterns.add(className + "," + methodName);
                }
                setPatternsMethod.invoke(data, patterns);
            } catch (ReflectiveOperationException reflectionFailure) {
                return null;
            }
        }

        Module module = ReadAction.compute(() -> ModuleUtilCore.findModuleForPsiElement(psiClass));
        if (module != null) {
            configuration.setModule(module);
        }
        executionListenerRegistrar.registerRunProfileTask(configurationName, taskId);

        return settings;
    }
}
