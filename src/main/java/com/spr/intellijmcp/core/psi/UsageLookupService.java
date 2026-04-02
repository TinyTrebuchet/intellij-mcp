package com.spr.intellijmcp.core.psi;

import com.spr.intellijmcp.core.UsageLookupResult;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiReference;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.PsiShortNamesCache;
import com.intellij.psi.search.searches.ReferencesSearch;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class UsageLookupService {
    private static final int DEFAULT_LIMIT = 200;
    private static final int MAX_LIMIT = 1_000;

    public @NotNull UsageLookupResult findClassUsages(
        @NotNull Project project,
        @NotNull String fqcnInput,
        int limit,
        int offset
    ) {
        String normalizedFqcn = fqcnInput.trim();
        if (normalizedFqcn.isEmpty()) {
            throw new IllegalArgumentException("FQCN is required.");
        }
        return findUsages(project, normalizedFqcn, limit, offset);
    }

    public @NotNull UsageLookupResult findMethodUsages(
        @NotNull Project project,
        @NotNull String methodTargetInput,
        int limit,
        int offset
    ) {
        String normalizedTarget = methodTargetInput.trim();
        if (normalizedTarget.isEmpty()) {
            throw new IllegalArgumentException("Method target is required.");
        }
        return findUsages(project, normalizedTarget, limit, offset);
    }

    public @NotNull UsageLookupResult findUsages(
        @NotNull Project project,
        @NotNull String targetInput,
        int limit,
        int offset
    ) {
        String normalizedTarget = targetInput.trim();
        if (normalizedTarget.isEmpty()) {
            throw new IllegalArgumentException("Usage target is required.");
        }
        int effectiveLimit = normalizeLimit(limit);
        int effectiveOffset = Math.max(0, offset);
        UsageTarget usageTarget = parseUsageTarget(normalizedTarget);

        return ReadAction.compute(() -> {
            GlobalSearchScope targetResolutionScope = GlobalSearchScope.allScope(project);
            GlobalSearchScope usageSearchScope = GlobalSearchScope.projectScope(project);
            JavaPsiFacade psiFacade = JavaPsiFacade.getInstance(project);
            if (usageTarget instanceof ClassUsageTarget classUsageTarget) {
                return resolveClassUsages(
                    project,
                    psiFacade,
                    targetResolutionScope,
                    usageSearchScope,
                    classUsageTarget,
                    effectiveLimit,
                    effectiveOffset
                );
            }
            return resolveMethodUsages(
                project,
                psiFacade,
                targetResolutionScope,
                usageSearchScope,
                (MethodUsageTarget) usageTarget,
                effectiveLimit,
                effectiveOffset
            );
        });
    }

    private static @NotNull UsageLookupResult resolveClassUsages(
        @NotNull Project project,
        @NotNull JavaPsiFacade psiFacade,
        @NotNull GlobalSearchScope targetResolutionScope,
        @NotNull GlobalSearchScope usageSearchScope,
        @NotNull ClassUsageTarget target,
        int limit,
        int offset
    ) {
        PsiClass targetClass = resolvePsiClass(project, psiFacade, target.classRef(), targetResolutionScope);
        if (targetClass == null) {
            return emptyResult(
                project.getName(),
                target.rawInput(),
                "CLASS",
                limit,
                offset,
                "Class not found: " + target.classRef()
            );
        }
        List<UsageLookupResult.UsageEntry> usages = collectUsages(project, targetClass, usageSearchScope);
        return paginatedResult(project.getName(), target.rawInput(), "CLASS", usages, limit, offset, null);
    }

    private static @NotNull UsageLookupResult resolveMethodUsages(
        @NotNull Project project,
        @NotNull JavaPsiFacade psiFacade,
        @NotNull GlobalSearchScope targetResolutionScope,
        @NotNull GlobalSearchScope usageSearchScope,
        @NotNull MethodUsageTarget target,
        int limit,
        int offset
    ) {
        PsiClass psiClass = resolvePsiClass(project, psiFacade, target.classRef(), targetResolutionScope);
        if (psiClass == null) {
            return emptyResult(
                project.getName(),
                target.rawInput(),
                "METHOD",
                limit,
                offset,
                "Class not found: " + target.classRef()
            );
        }

        PsiMethod targetMethod = resolvePsiMethod(psiClass, target);
        if (targetMethod == null) {
            String status = target.parameterTypes() == null
                ? "Method not found: " + target.methodName()
                : "Method overload not found for: " + target.methodName() + "("
                    + String.join(",", target.parameterTypes()) + ")";
            return emptyResult(project.getName(), target.rawInput(), "METHOD", limit, offset, status);
        }

        List<UsageLookupResult.UsageEntry> usages = collectUsages(project, targetMethod, usageSearchScope);
        return paginatedResult(project.getName(), target.rawInput(), "METHOD", usages, limit, offset, null);
    }

    private static @Nullable PsiClass resolvePsiClass(
        @NotNull Project project,
        @NotNull JavaPsiFacade psiFacade,
        @NotNull String classRef,
        @NotNull GlobalSearchScope scope
    ) {
        String normalized = classRef.trim();
        if (normalized.isEmpty()) {
            return null;
        }
        if (normalized.contains(".")) {
            return psiFacade.findClass(normalized, scope);
        }
        PsiClass[] classes = PsiShortNamesCache.getInstance(project).getClassesByName(normalized, scope);
        if (classes.length == 0) {
            return null;
        }
        if (classes.length == 1) {
            return classes[0];
        }
        throw new IllegalArgumentException("Class name '" + normalized + "' is ambiguous. Use fully-qualified class name.");
    }

    private static @Nullable PsiMethod resolvePsiMethod(@NotNull PsiClass psiClass, @NotNull MethodUsageTarget target) {
        PsiMethod[] methods = target.constructor()
            ? psiClass.getConstructors()
            : psiClass.findMethodsByName(target.methodName(), true);
        if (methods.length == 0) {
            return null;
        }

        List<PsiMethod> candidates = new ArrayList<>(Arrays.asList(methods));
        if (target.parameterTypes() != null) {
            List<PsiMethod> signatureMatches = new ArrayList<>();
            for (PsiMethod method : candidates) {
                if (matchesSignature(method, target.parameterTypes())) {
                    signatureMatches.add(method);
                }
            }
            candidates = signatureMatches;
            if (candidates.isEmpty()) {
                return null;
            }
        }

        candidates.sort(Comparator.comparingInt(method -> {
            PsiClass owner = method.getContainingClass();
            return owner != null && owner.equals(psiClass) ? 0 : 1;
        }));
        return candidates.get(0);
    }

    private static boolean matchesSignature(@NotNull PsiMethod method, @NotNull List<String> expectedParams) {
        PsiParameter[] parameters = method.getParameterList().getParameters();
        if (parameters.length != expectedParams.size()) {
            return false;
        }
        for (int index = 0; index < parameters.length; index++) {
            String actualType = normalizeType(parameters[index].getType().getCanonicalText());
            String expectedType = normalizeType(expectedParams.get(index));
            if (!actualType.equals(expectedType)) {
                return false;
            }
        }
        return true;
    }

    private static @NotNull String normalizeType(@NotNull String rawType) {
        return rawType.replace("...", "[]").replace(" ", "");
    }

    private static @NotNull UsageTarget parseUsageTarget(@NotNull String rawTarget) {
        String target = rawTarget.trim();
        int hashIndex = target.indexOf('#');
        if (hashIndex >= 0) {
            String classRef = target.substring(0, hashIndex).trim();
            String callableExpression = target.substring(hashIndex + 1).trim();
            if (classRef.isEmpty() || callableExpression.isEmpty()) {
                throw new IllegalArgumentException(
                    "Invalid method target. Use <fqcn>#<methodName> or <fqcn>#<methodName>(<paramTypes>)."
                );
            }
            CallableSignature signature = parseCallableSignature(callableExpression);
            return new MethodUsageTarget(rawTarget, classRef, signature.name(), signature.parameterTypes(), false);
        }

        if (target.contains("(")) {
            CallableSignature constructorSignature = parseCallableSignature(target);
            String classRef = constructorSignature.name();
            String constructorName = simpleClassName(classRef);
            if (constructorName.isEmpty()) {
                throw new IllegalArgumentException("Invalid constructor target: " + rawTarget);
            }
            return new MethodUsageTarget(
                rawTarget,
                classRef,
                constructorName,
                constructorSignature.parameterTypes(),
                true
            );
        }

        return new ClassUsageTarget(rawTarget, target);
    }

    private static @NotNull CallableSignature parseCallableSignature(@NotNull String expression) {
        String normalized = expression.trim();
        int openParen = normalized.indexOf('(');
        if (openParen < 0) {
            if (normalized.isEmpty()) {
                throw new IllegalArgumentException("Method name is required.");
            }
            return new CallableSignature(normalized, null);
        }
        if (!normalized.endsWith(")")) {
            throw new IllegalArgumentException("Invalid callable signature: " + expression);
        }
        String callableName = normalized.substring(0, openParen).trim();
        if (callableName.isEmpty()) {
            throw new IllegalArgumentException("Callable name is required in: " + expression);
        }

        String paramsExpression = normalized.substring(openParen + 1, normalized.length() - 1).trim();
        List<String> params = parseParameterTypes(paramsExpression);
        return new CallableSignature(callableName, params);
    }

    private static @NotNull List<String> parseParameterTypes(@NotNull String paramsExpression) {
        if (paramsExpression.isBlank()) {
            return List.of();
        }
        List<String> parts = splitTopLevel(paramsExpression);
        List<String> parameterTypes = new ArrayList<>();
        for (String part : parts) {
            String normalized = part.trim();
            if (!normalized.isEmpty()) {
                parameterTypes.add(normalized);
            }
        }
        return parameterTypes;
    }

    private static @NotNull List<String> splitTopLevel(@NotNull String input) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int genericDepth = 0;
        for (int index = 0; index < input.length(); index++) {
            char ch = input.charAt(index);
            if (ch == '<') {
                genericDepth++;
            } else if (ch == '>') {
                genericDepth = Math.max(0, genericDepth - 1);
            }

            if (ch == ',' && genericDepth == 0) {
                parts.add(current.toString());
                current.setLength(0);
                continue;
            }
            current.append(ch);
        }
        parts.add(current.toString());
        return parts;
    }

    private static @NotNull String simpleClassName(@NotNull String classRef) {
        int lastDot = classRef.lastIndexOf('.');
        return lastDot < 0 ? classRef : classRef.substring(lastDot + 1);
    }

    private static @NotNull List<UsageLookupResult.UsageEntry> collectUsages(
        @NotNull Project project,
        @NotNull PsiElement targetSymbol,
        @NotNull GlobalSearchScope scope
    ) {
        List<UsageLookupResult.UsageEntry> entries = new ArrayList<>();
        ReferencesSearch.search(targetSymbol, scope).forEach((PsiReference reference) -> {
            UsageLookupResult.UsageEntry entry = toUsageEntry(project, reference.getElement());
            if (entry != null) {
                entries.add(entry);
            }
            return true;
        });

        entries.sort(
            Comparator.comparing(UsageLookupResult.UsageEntry::relativePath)
                .thenComparingInt(UsageLookupResult.UsageEntry::line)
                .thenComparingInt(UsageLookupResult.UsageEntry::column)
        );

        Set<String> uniqueKeys = new LinkedHashSet<>();
        List<UsageLookupResult.UsageEntry> uniqueEntries = new ArrayList<>();
        for (UsageLookupResult.UsageEntry entry : entries) {
            String key = entry.relativePath() + "|" + entry.line() + "|" + entry.column();
            if (uniqueKeys.add(key)) {
                uniqueEntries.add(entry);
            }
        }
        return uniqueEntries;
    }

    private static @Nullable UsageLookupResult.UsageEntry toUsageEntry(
        @NotNull Project project,
        @NotNull PsiElement element
    ) {
        PsiFile containingFile = element.getContainingFile();
        if (containingFile == null) {
            return null;
        }
        VirtualFile virtualFile = containingFile.getVirtualFile();
        if (virtualFile == null || !"file".equals(virtualFile.getFileSystem().getProtocol())) {
            return null;
        }

        String relativePath = resolveRelativePath(project, virtualFile);
        if (relativePath == null) {
            return null;
        }

        int textOffset = Math.max(0, element.getTextOffset());
        Document document = PsiDocumentManager.getInstance(project).getDocument(containingFile);
        if (document == null) {
            return new UsageLookupResult.UsageEntry(relativePath, 1, 1);
        }

        int clampedOffset = Math.min(textOffset, document.getTextLength());
        int lineIndex = document.getLineNumber(clampedOffset);
        int lineStart = document.getLineStartOffset(lineIndex);
        int line = lineIndex + 1;
        int column = (clampedOffset - lineStart) + 1;
        return new UsageLookupResult.UsageEntry(relativePath, line, column);
    }

    private static @Nullable String resolveRelativePath(@NotNull Project project, @NotNull VirtualFile file) {
        String basePath = project.getBasePath();
        if (basePath == null || basePath.isBlank()) {
            return null;
        }

        Path rootPath = Path.of(basePath).toAbsolutePath().normalize();
        Path filePath = Path.of(file.getPath()).toAbsolutePath().normalize();
        try {
            Path relativePath = rootPath.relativize(filePath);
            String normalized = relativePath.toString().replace('\\', '/');
            return normalized.startsWith("..") ? null : normalized;
        } catch (IllegalArgumentException invalidPathRoots) {
            return null;
        }
    }

    private static int normalizeLimit(int rawLimit) {
        if (rawLimit <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(rawLimit, MAX_LIMIT);
    }

    private static @NotNull UsageLookupResult emptyResult(
        @NotNull String projectName,
        @NotNull String target,
        @NotNull String symbolType,
        int limit,
        int offset,
        @NotNull String statusMessage
    ) {
        return new UsageLookupResult(
            projectName,
            target,
            symbolType,
            List.of(),
            limit,
            offset,
            0,
            false,
            null,
            statusMessage
        );
    }

    private static @NotNull UsageLookupResult paginatedResult(
        @NotNull String projectName,
        @NotNull String target,
        @NotNull String symbolType,
        @NotNull List<UsageLookupResult.UsageEntry> allEntries,
        int limit,
        int offset,
        @Nullable String statusMessage
    ) {
        int safeOffset = Math.min(offset, allEntries.size());
        int endExclusive = Math.min(allEntries.size(), safeOffset + limit);
        List<UsageLookupResult.UsageEntry> pageEntries = new ArrayList<>(allEntries.subList(safeOffset, endExclusive));
        boolean hasMore = endExclusive < allEntries.size();
        Integer nextOffset = hasMore ? endExclusive : null;
        String effectiveStatus = statusMessage;
        if (effectiveStatus == null && allEntries.isEmpty()) {
            effectiveStatus = "No usages found.";
        }
        return new UsageLookupResult(
            projectName,
            target,
            symbolType,
            pageEntries,
            limit,
            offset,
            pageEntries.size(),
            hasMore,
            nextOffset,
            effectiveStatus
        );
    }

    private record CallableSignature(@NotNull String name, @Nullable List<String> parameterTypes) {
    }

    private sealed interface UsageTarget permits ClassUsageTarget, MethodUsageTarget {
        @NotNull String rawInput();
    }

    private record ClassUsageTarget(@NotNull String rawInput, @NotNull String classRef) implements UsageTarget {
    }

    private record MethodUsageTarget(
        @NotNull String rawInput,
        @NotNull String classRef,
        @NotNull String methodName,
        @Nullable List<String> parameterTypes,
        boolean constructor
    ) implements UsageTarget {
    }
}
