package com.spr.intellijmcp.core.psi;

import com.spr.intellijmcp.core.LintLookupResult;
import com.intellij.codeInsight.daemon.impl.DaemonCodeAnalyzerEx;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.util.ProgressIndicatorBase;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiFile;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class LintLookupService {
    public @NotNull LintLookupResult lookup(
        @NotNull Project project,
        @NotNull List<String> fqcnInputs,
        boolean includeWarnings
    ) {
        List<String> normalizedFqcns = normalizeFqcnInputs(fqcnInputs);
        List<LintLookupResult.FqcnLintResult> results = new ArrayList<>();

        for (String fqcn : normalizedFqcns) {
            LintLookupResult.FqcnLintResult fqcnResult = ReadAction.compute(
                () -> resolveFqcnLints(project, fqcn, includeWarnings)
            );
            results.add(fqcnResult);
        }

        return new LintLookupResult(project.getName(), results);
    }

    private static @NotNull LintLookupResult.FqcnLintResult resolveFqcnLints(
        @NotNull Project project,
        @NotNull String fqcn,
        boolean includeWarnings
    ) {
        GlobalSearchScope scope = GlobalSearchScope.projectScope(project);
        PsiClass psiClass = JavaPsiFacade.getInstance(project).findClass(fqcn, scope);
        if (psiClass == null) {
            return new LintLookupResult.FqcnLintResult(fqcn, null, List.of(), "Class not found.");
        }

        PsiFile psiFile = psiClass.getContainingFile();
        if (psiFile == null) {
            return new LintLookupResult.FqcnLintResult(fqcn, null, List.of(), "Class file is unavailable.");
        }

        String relativePath = ClassPathSupport.resolveRelativeVirtualPath(project, psiFile.getVirtualFile());
        if (relativePath == null) {
            return new LintLookupResult.FqcnLintResult(
                fqcn,
                null,
                List.of(),
                "Class resolved outside project content."
            );
        }

        Document document = FileDocumentManager.getInstance().getDocument(psiFile.getVirtualFile());
        if (document == null) {
            return new LintLookupResult.FqcnLintResult(
                fqcn,
                relativePath,
                List.of(),
                "Editor document is unavailable for this class file."
            );
        }

        List<HighlightInfo> highlightInfos = collectHighlights(project, psiFile, document);
        List<LintLookupResult.LintEntry> lintEntries = new ArrayList<>();
        for (HighlightInfo highlightInfo : highlightInfos) {
            HighlightSeverity severity = highlightInfo.getSeverity();
            if (!shouldInclude(severity, includeWarnings)) {
                continue;
            }

            String message = firstNonBlank(highlightInfo.getDescription(), highlightInfo.getToolTip());
            if (message == null) {
                continue;
            }

            int startOffset = highlightInfo.getActualStartOffset();
            int safeOffset = Math.max(0, Math.min(startOffset, document.getTextLength()));
            int line = document.getLineNumber(safeOffset) + 1;
            int lineStartOffset = document.getLineStartOffset(line - 1);
            int column = (safeOffset - lineStartOffset) + 1;

            lintEntries.add(new LintLookupResult.LintEntry(
                severity.getName(),
                line,
                column,
                sanitizeMessage(message)
            ));
        }

        return new LintLookupResult.FqcnLintResult(fqcn, relativePath, lintEntries, null);
    }

    private static @NotNull List<HighlightInfo> collectHighlights(
        @NotNull Project project,
        @NotNull PsiFile psiFile,
        @NotNull Document document
    ) {
        DaemonCodeAnalyzerEx analyzer = DaemonCodeAnalyzerEx.getInstanceEx(project);
        try {
            return analyzer.runMainPasses(psiFile, document, new ProgressIndicatorBase());
        } catch (RuntimeException ignored) {
            List<HighlightInfo> fallback = new ArrayList<>();
            DaemonCodeAnalyzerEx.processHighlights(
                document,
                project,
                HighlightSeverity.INFORMATION,
                0,
                document.getTextLength(),
                info -> {
                    fallback.add(info);
                    return true;
                }
            );
            return fallback;
        }
    }

    private static boolean shouldInclude(@NotNull HighlightSeverity severity, boolean includeWarnings) {
        if (includeWarnings) {
            return severity.compareTo(HighlightSeverity.WARNING) >= 0;
        }
        return severity.compareTo(HighlightSeverity.ERROR) >= 0;
    }

    private static @NotNull String sanitizeMessage(@NotNull String rawMessage) {
        String plain = rawMessage
            .replaceAll("<[^>]+>", " ")
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .replace("\r", "\n");
        String[] parts = plain.split("\n");
        StringBuilder builder = new StringBuilder();
        for (String part : parts) {
            String normalized = part.trim();
            if (normalized.isEmpty()) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append(" | ");
            }
            builder.append(normalized);
        }
        return builder.length() == 0 ? rawMessage.trim() : builder.toString();
    }

    private static @NotNull List<String> normalizeFqcnInputs(@NotNull List<String> fqcnInputs) {
        Set<String> uniqueValues = new LinkedHashSet<>();
        for (String rawValue : fqcnInputs) {
            if (rawValue == null) {
                continue;
            }
            String normalized = rawValue.trim();
            if (!normalized.isEmpty()) {
                uniqueValues.add(normalized);
            }
        }
        return new ArrayList<>(uniqueValues);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value == null) {
                continue;
            }
            String normalized = value.trim();
            if (!normalized.isEmpty()) {
                return normalized;
            }
        }
        return null;
    }
}
