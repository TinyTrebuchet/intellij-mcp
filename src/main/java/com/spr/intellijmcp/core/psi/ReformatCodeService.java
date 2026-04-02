package com.spr.intellijmcp.core.psi;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.codeStyle.CodeStyleManager;
import com.spr.intellijmcp.core.ReformatCodeResult;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;

public final class ReformatCodeService {
    public @NotNull ReformatCodeResult reformat(
        @NotNull Project project,
        @NotNull String filePathInput,
        @Nullable Integer startLineInput,
        @Nullable Integer endLineInput
    ) {
        String normalizedFilePath = filePathInput.trim();
        if (normalizedFilePath.isEmpty()) {
            throw new IllegalArgumentException("filePath is required.");
        }

        Integer normalizedStartLine = normalizeLine(startLineInput, "startLine");
        Integer normalizedEndLine = normalizeLine(endLineInput, "endLine");
        if (normalizedStartLine != null && normalizedEndLine != null && normalizedEndLine < normalizedStartLine) {
            throw new IllegalArgumentException("endLine must be greater than or equal to startLine.");
        }

        try {
            ReformatTarget target = ReadAction.compute(() -> resolveTarget(
                project,
                normalizedFilePath,
                normalizedStartLine,
                normalizedEndLine
            ));
            return applyReformat(project, target);
        } catch (IllegalArgumentException exception) {
            return errorResult(
                project,
                normalizedFilePath,
                normalizedStartLine,
                normalizedEndLine,
                exception.getMessage()
            );
        }
    }

    private static @NotNull ReformatCodeResult applyReformat(@NotNull Project project, @NotNull ReformatTarget target) {
        WriteCommandAction.runWriteCommandAction(project, "Reformat Code", null, () -> {
            PsiDocumentManager documentManager = PsiDocumentManager.getInstance(project);
            documentManager.commitDocument(target.document());
            CodeStyleManager.getInstance(project).reformatText(target.psiFile(), List.of(target.range()));
            documentManager.doPostponedOperationsAndUnblockDocument(target.document());
            documentManager.commitDocument(target.document());
            FileDocumentManager.getInstance().saveDocument(target.document());
        }, target.psiFile());

        return new ReformatCodeResult(
            project.getName(),
            target.virtualFile().getPath(),
            ClassPathSupport.resolveRelativeVirtualPath(project, target.virtualFile()),
            target.startLine(),
            target.endLine(),
            true,
            "SUCCESS"
        );
    }

    private static @NotNull ReformatTarget resolveTarget(
        @NotNull Project project,
        @NotNull String filePath,
        @Nullable Integer startLine,
        @Nullable Integer endLine
    ) {
        VirtualFile virtualFile = resolveVirtualFile(project, filePath);
        if (virtualFile == null) {
            throw new IllegalArgumentException("File not found: " + filePath);
        }

        PsiFile psiFile = PsiManager.getInstance(project).findFile(virtualFile);
        if (psiFile == null) {
            throw new IllegalArgumentException("Unable to resolve PSI file: " + filePath);
        }

        Document document = PsiDocumentManager.getInstance(project).getDocument(psiFile);
        if (document == null) {
            throw new IllegalArgumentException("Unable to resolve document for file: " + filePath);
        }

        int lineCount = Math.max(1, document.getLineCount());
        int effectiveStartLine = startLine == null ? 1 : Math.min(startLine, lineCount);
        int effectiveEndLine = endLine == null ? lineCount : Math.min(endLine, lineCount);
        int startOffset = document.getLineStartOffset(effectiveStartLine - 1);
        int endOffset = effectiveEndLine >= lineCount
            ? document.getTextLength()
            : document.getLineEndOffset(effectiveEndLine - 1);
        TextRange range = new TextRange(startOffset, Math.max(startOffset, endOffset));

        return new ReformatTarget(virtualFile, psiFile, document, range, effectiveStartLine, effectiveEndLine);
    }

    private static @Nullable VirtualFile resolveVirtualFile(@NotNull Project project, @NotNull String filePath) {
        String normalized = filePath.replace('\\', '/');
        VirtualFile file = LocalFileSystem.getInstance().refreshAndFindFileByPath(normalized);
        if (file != null) {
            return file;
        }

        String basePath = project.getBasePath();
        if (basePath == null || basePath.isBlank()) {
            return null;
        }
        try {
            Path candidate = Path.of(basePath).resolve(normalized).normalize();
            return LocalFileSystem.getInstance().refreshAndFindFileByPath(candidate.toString());
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static @Nullable Integer normalizeLine(@Nullable Integer value, @NotNull String label) {
        if (value == null) {
            return null;
        }
        if (value <= 0) {
            throw new IllegalArgumentException(label + " must be positive.");
        }
        return value;
    }

    private static @NotNull ReformatCodeResult errorResult(
        @NotNull Project project,
        @NotNull String filePath,
        @Nullable Integer startLine,
        @Nullable Integer endLine,
        @Nullable String message
    ) {
        String statusMessage = message == null || message.isBlank() ? "Reformat failed." : message;
        return new ReformatCodeResult(project.getName(), filePath, null, startLine, endLine, false, statusMessage);
    }

    private record ReformatTarget(
        @NotNull VirtualFile virtualFile,
        @NotNull PsiFile psiFile,
        @NotNull Document document,
        @NotNull TextRange range,
        int startLine,
        int endLine
    ) {
    }
}
