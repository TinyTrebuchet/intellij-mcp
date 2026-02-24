package com.spr.intellijmcp.core.build;

import com.spr.intellijmcp.core.BuildFixApplyResult;
import com.spr.intellijmcp.core.buildfix.BuildFixService;
import com.spr.intellijmcp.core.tasks.TaskContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.compiler.CompileContext;
import com.intellij.openapi.compiler.CompileStatusNotification;
import com.intellij.openapi.compiler.CompilerManager;
import com.intellij.openapi.compiler.CompilerMessage;
import com.intellij.openapi.compiler.CompilerMessageCategory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;

public final class RebuildService {
    private final BuildFixService buildFixService;

    public RebuildService(@NotNull BuildFixService buildFixService) {
        this.buildFixService = buildFixService;
    }

    public void run(@NotNull Project project, @NotNull TaskContext taskContext) {
        taskContext.markRunning("Applying dependency fixes and starting rebuild.");
        taskContext.appendOutput("[START] Rebuild started for project " + project.getName() + "\n");
        applyDependencyFixes(project, taskContext);

        ApplicationManager.getApplication().invokeLater(() -> {
            if (project.isDisposed()) {
                taskContext.fail("Project is disposed.");
                taskContext.appendOutput("[END] Rebuild FAILED: project disposed\n");
                return;
            }
            CompilerManager.getInstance(project).rebuild(createCompileCallback(taskContext, "Rebuild"));
        });
    }

    private void applyDependencyFixes(@NotNull Project project, @NotNull TaskContext taskContext) {
        BuildFixApplyResult addDepsResult = buildFixService.apply(project);
        int applied = 0;
        int skipped = 0;
        int failed = 0;
        for (BuildFixApplyResult.BuildFixRuleResult result : addDepsResult.results()) {
            switch (result.status()) {
                case APPLIED -> applied++;
                case SKIPPED -> skipped++;
                case FAILED -> failed++;
            }
        }

        taskContext.appendOutput(
            "[INFO] Add Deps (implicit): Applied=" + applied
                + ", Skipped=" + skipped
                + ", Failed=" + failed + "\n"
        );
        if (addDepsResult.statusMessage() != null && !addDepsResult.statusMessage().isBlank()) {
            taskContext.appendOutput("[INFO] Add Deps detail: " + addDepsResult.statusMessage() + "\n");
        }
    }

    private static @NotNull CompileStatusNotification createCompileCallback(
        @NotNull TaskContext taskContext,
        @NotNull String operationName
    ) {
        return (aborted, errors, warnings, compileContext) -> {
            appendCompilerErrorMessages(taskContext, compileContext);

            if (aborted) {
                taskContext.fail(operationName + " was aborted.");
                taskContext.appendOutput("[END] " + operationName + " FAILED (aborted)\n");
                return;
            }
            if (errors > 0) {
                taskContext.fail(operationName + " finished with " + errors + " error(s).");
                taskContext.appendOutput("[END] " + operationName + " FAILED (errors=" + errors + ")\n");
                return;
            }

            taskContext.succeed(operationName + " finished successfully.");
            taskContext.appendOutput("[END] " + operationName + " SUCCEEDED\n");
        };
    }

    private static void appendCompilerErrorMessages(@NotNull TaskContext taskContext, @NotNull CompileContext compileContext) {
        appendMessagesByCategory(taskContext, compileContext, CompilerMessageCategory.ERROR);
    }

    private static void appendMessagesByCategory(
        @NotNull TaskContext taskContext,
        @NotNull CompileContext compileContext,
        @NotNull CompilerMessageCategory category
    ) {
        CompilerMessage[] messages = compileContext.getMessages(category);
        for (CompilerMessage message : messages) {
            String location = formatLocation(message);
            if (!location.isBlank()) {
                taskContext.appendOutput(location + "\n");
            }
            String messageText = message.getMessage();
            if (messageText != null && !messageText.isBlank()) {
                taskContext.appendOutput("java: " + sanitizeMultiline(messageText) + "\n");
            }
        }
    }

    private static @NotNull String formatLocation(@NotNull CompilerMessage message) {
        String exportPrefix = message.getExportTextPrefix();
        if (exportPrefix != null && !exportPrefix.isBlank()) {
            return exportPrefix.trim();
        }
        VirtualFile file = message.getVirtualFile();
        if (file == null) {
            return "";
        }
        return file.getPath();
    }

    private static @NotNull String sanitizeMultiline(@NotNull String raw) {
        String normalized = raw.replace('\r', '\n');
        String[] lines = normalized.split("\n");
        StringBuilder builder = new StringBuilder();
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append(" | ");
            }
            builder.append(trimmed);
        }
        return builder.length() == 0 ? raw.trim() : builder.toString();
    }
}
