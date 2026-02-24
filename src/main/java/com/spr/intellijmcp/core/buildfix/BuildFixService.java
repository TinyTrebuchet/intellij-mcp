package com.spr.intellijmcp.core.buildfix;

import com.spr.intellijmcp.core.BuildFixApplyResult;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.roots.DependencyScope;
import com.intellij.openapi.roots.ModuleOrderEntry;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.roots.OrderEntry;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

public final class BuildFixService {
    private static final Path MCP_CONFIG_PATH = Path.of(
        System.getProperty("user.home"),
        ".config",
        "intellij-mcp",
        "intellij-mcp.properties"
    );

    public @NotNull String getBuildFixConfigPath() {
        return MCP_CONFIG_PATH.toAbsolutePath().toString();
    }

    public @NotNull BuildFixApplyResult apply(@NotNull Project project) {
        if (!Files.exists(MCP_CONFIG_PATH)) {
            return new BuildFixApplyResult(
                project.getName(),
                getBuildFixConfigPath(),
                List.of(),
                "Config file not found. Create " + getBuildFixConfigPath()
            );
        }

        Properties properties = new Properties();
        try (var reader = Files.newBufferedReader(MCP_CONFIG_PATH, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException ioException) {
            return new BuildFixApplyResult(
                project.getName(),
                getBuildFixConfigPath(),
                List.of(),
                "Failed reading config: " + ioException.getMessage()
            );
        }

        String normalizedProjectName = normalizeProjectName(project.getName());
        if (normalizedProjectName == null) {
            return new BuildFixApplyResult(
                project.getName(),
                getBuildFixConfigPath(),
                List.of(),
                "Current project has no usable name."
            );
        }
        String depsKey = "project." + normalizedProjectName + ".deps";
        String depsExpression = properties.getProperty(depsKey, "").trim();
        List<BuildFixParsedRule> rules;
        try {
            rules = parseDepsExpression(depsExpression);
        } catch (IllegalArgumentException parseException) {
            return new BuildFixApplyResult(
                project.getName(),
                getBuildFixConfigPath(),
                List.of(),
                parseException.getMessage()
            );
        }

        if (rules.isEmpty()) {
            return new BuildFixApplyResult(
                project.getName(),
                getBuildFixConfigPath(),
                List.of(),
                "No dependencies configured for project '" + normalizedProjectName
                    + "'. Add key: " + depsKey
            );
        }

        List<BuildFixApplyResult.BuildFixRuleResult> results = new ArrayList<>();
        for (int index = 0; index < rules.size(); index++) {
            BuildFixParsedRule parsedRule = rules.get(index);
            String ruleKey = depsKey + "[" + (index + 1) + "]";
            String ruleExpression = parsedRule.fromModule() + "->" + parsedRule.toModule();
            Module fromModule = ReadAction.compute(() -> resolveModuleByConfigId(project, parsedRule.fromModule()));
            if (fromModule == null) {
                results.add(new BuildFixApplyResult.BuildFixRuleResult(
                    ruleKey,
                    ruleExpression,
                    BuildFixApplyResult.RuleStatus.FAILED,
                    "Source module not found: " + parsedRule.fromModule()
                ));
                continue;
            }
            Module toModule = ReadAction.compute(() -> resolveModuleByConfigId(project, parsedRule.toModule()));
            if (toModule == null) {
                results.add(new BuildFixApplyResult.BuildFixRuleResult(
                    ruleKey,
                    ruleExpression,
                    BuildFixApplyResult.RuleStatus.FAILED,
                    "Dependency module not found: " + parsedRule.toModule()
                ));
                continue;
            }

            boolean alreadyPresent = ReadAction.compute(() -> hasDirectModuleDependency(fromModule, toModule));
            if (alreadyPresent) {
                results.add(new BuildFixApplyResult.BuildFixRuleResult(
                    ruleKey,
                    ruleExpression,
                    BuildFixApplyResult.RuleStatus.SKIPPED,
                    "Dependency already exists."
                ));
                continue;
            }

            try {
                WriteAction.runAndWait(() -> ModuleRootModificationUtil.addDependency(
                    fromModule,
                    toModule,
                    DependencyScope.COMPILE,
                    false
                ));
                results.add(new BuildFixApplyResult.BuildFixRuleResult(
                    ruleKey,
                    ruleExpression,
                    BuildFixApplyResult.RuleStatus.APPLIED,
                    "Added " + parsedRule.toModule() + " to " + parsedRule.fromModule()
                        + " (scope=COMPILE, exported=false)."
                ));
            } catch (RuntimeException runtimeException) {
                results.add(new BuildFixApplyResult.BuildFixRuleResult(
                    ruleKey,
                    ruleExpression,
                    BuildFixApplyResult.RuleStatus.FAILED,
                    runtimeException.getMessage() == null
                        ? runtimeException.getClass().getSimpleName()
                        : runtimeException.getMessage()
                ));
            }
        }

        return new BuildFixApplyResult(project.getName(), getBuildFixConfigPath(), results, null);
    }

    private static @NotNull List<BuildFixParsedRule> parseDepsExpression(@NotNull String depsExpression) {
        if (depsExpression.isBlank()) {
            return List.of();
        }
        String[] entries = depsExpression.split(",");
        List<BuildFixParsedRule> rules = new ArrayList<>();
        for (String rawEntry : entries) {
            String entry = rawEntry.trim();
            if (entry.isEmpty()) {
                continue;
            }
            rules.add(parseDependencyPair(entry));
        }
        return rules;
    }

    private static @NotNull BuildFixParsedRule parseDependencyPair(@NotNull String expression) {
        int arrowIndex = expression.indexOf("->");
        if (arrowIndex <= 0 || arrowIndex >= expression.length() - 2) {
            throw new IllegalArgumentException(
                "Invalid deps format. Use project.<projectName>.deps=moduleA->moduleB,moduleC->moduleD"
            );
        }

        String fromModule = expression.substring(0, arrowIndex).trim();
        String toModule = expression.substring(arrowIndex + 2).trim();
        if (fromModule.isEmpty() || toModule.isEmpty()) {
            throw new IllegalArgumentException("Both fromModule and toModule are required.");
        }
        validateModuleConfigId(fromModule, "fromModule");
        validateModuleConfigId(toModule, "toModule");
        return new BuildFixParsedRule(fromModule, toModule);
    }

    private static @Nullable Module resolveModuleByConfigId(@NotNull Project project, @NotNull String moduleId) {
        String normalizedModuleId = moduleId.trim();
        if (normalizedModuleId.isEmpty()) {
            return null;
        }

        for (Module module : ModuleManager.getInstance(project).getModules()) {
            String moduleName = module.getName();
            if (normalizedModuleId.equals(moduleName)) {
                return module;
            }
        }
        return null;
    }

    private static void validateModuleConfigId(@NotNull String moduleId, @NotNull String fieldName) {
        if (moduleId.indexOf(':') >= 0) {
            throw new IllegalArgumentException(
                "Invalid " + fieldName + " '" + moduleId + "'. "
                    + "Use IntelliJ module name style only, e.g. sprinklr.voicebot.test."
            );
        }
    }

    private static boolean hasDirectModuleDependency(@NotNull Module fromModule, @NotNull Module toModule) {
        for (OrderEntry orderEntry : ModuleRootManager.getInstance(fromModule).getOrderEntries()) {
            if (orderEntry instanceof ModuleOrderEntry moduleOrderEntry) {
                Module dependency = moduleOrderEntry.getModule();
                if (toModule.equals(dependency)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static @Nullable String normalizeProjectName(@Nullable String rawName) {
        if (rawName == null) {
            return null;
        }
        String normalized = rawName.trim();
        if (normalized.isEmpty()) {
            return null;
        }
        return normalized;
    }

    private record BuildFixParsedRule(
        @NotNull String fromModule,
        @NotNull String toModule
    ) {
    }
}
