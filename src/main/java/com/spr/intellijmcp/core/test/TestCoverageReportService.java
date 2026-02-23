package com.spr.intellijmcp.core.test;

import com.spr.intellijmcp.core.CommandTaskSnapshot;
import com.spr.intellijmcp.core.JsonStrings;
import com.intellij.ide.highlighter.JavaFileType;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaTokenType;
import com.intellij.psi.PsiAssignmentExpression;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassOwner;
import com.intellij.psi.PsiCodeBlock;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiExpressionStatement;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiFile;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiPackage;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.PsiReturnStatement;
import com.intellij.psi.PsiStatement;
import com.intellij.psi.PsiThisExpression;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiManager;
import com.intellij.psi.search.FileTypeIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class TestCoverageReportService {
    private static final Set<String> GENERIC_METHODS_TO_EXCLUDE = Set.of(
        "toString",
        "hashCode",
        "equals",
        "clone",
        "finalize",
        "getClass",
        "notify",
        "notifyAll",
        "wait",
        "toJson",
        "fromJson"
    );

    public @NotNull CoverageSummary generateAndPersist(
        @NotNull Project project,
        @NotNull CommandTaskSnapshot taskSnapshot,
        @NotNull List<String> packageFilters
    ) {
        List<String> normalizedPackageFilters = normalizePackageFilters(packageFilters);
        if (normalizedPackageFilters.isEmpty()) {
            throw new IllegalArgumentException("At least one package filter is required.");
        }

        Object suitesBundle = resolveCoverageSuitesBundle(project, taskSnapshot.taskId());
        Object projectData = invokeNoArgs(suitesBundle, "getCoverageData");
        if (projectData == null) {
            throw new IllegalStateException("Coverage data is unavailable for the completed run.");
        }

        CoverageDataExtractor extractor = new CoverageDataExtractor(projectData);
        List<CoverageFileStats> files = ReadAction.compute(() ->
            collectCoverageFiles(project, extractor, normalizedPackageFilters)
        );
        files.sort(Comparator.comparing(CoverageFileStats::relativePath));

        CoverageSummary summary = summarize(files);
        String json = toJson(taskSnapshot, normalizedPackageFilters, summary, files);
        Path coverageReportPath = CoverageArtifactPaths.resolveCoverageReportPath(taskSnapshot);
        if (coverageReportPath == null) {
            throw new IllegalStateException("Unable to resolve coverage report path for task: " + taskSnapshot.taskId());
        }

        try {
            Files.createDirectories(coverageReportPath.getParent());
            Files.writeString(coverageReportPath, json, StandardCharsets.UTF_8);
        } catch (IOException ioException) {
            throw new IllegalStateException("Unable to write coverage report: " + coverageReportPath, ioException);
        }
        return summary;
    }

    private static @NotNull List<CoverageFileStats> collectCoverageFiles(
        @NotNull Project project,
        @NotNull CoverageDataExtractor extractor,
        @NotNull List<String> packageFilters
    ) {
        List<CoverageFileStats> results = new ArrayList<>();
        ProjectFileIndex fileIndex = ProjectRootManager.getInstance(project).getFileIndex();
        PsiManager psiManager = PsiManager.getInstance(project);

        List<VirtualFile> javaFiles = collectCandidateJavaFilesByPackage(project, packageFilters, fileIndex);
        if (javaFiles.isEmpty()) {
            javaFiles = new ArrayList<>(FileTypeIndex.getFiles(JavaFileType.INSTANCE, GlobalSearchScope.projectScope(project)));
        }
        for (VirtualFile virtualFile : javaFiles) {
            if (fileIndex.isInTestSourceContent(virtualFile)) {
                continue;
            }
            PsiFile psiFile = psiManager.findFile(virtualFile);
            if (!(psiFile instanceof PsiClassOwner classOwner)) {
                continue;
            }

            Set<Integer> coveredLines = new LinkedHashSet<>();
            Set<Integer> missedLines = new LinkedHashSet<>();
            List<PsiClass> classesWithoutCoverageData = new ArrayList<>();

            Collection<PsiClass> classes = PsiTreeUtil.findChildrenOfType(classOwner, PsiClass.class);
            boolean hasFilteredClass = false;
            for (PsiClass psiClass : classes) {
                String qualifiedName = psiClass.getQualifiedName();
                if (qualifiedName == null || qualifiedName.isBlank()) {
                    continue;
                }
                if (!matchesAnyPackagePrefix(qualifiedName, packageFilters)) {
                    continue;
                }
                hasFilteredClass = true;
                boolean hasCoverageData = false;
                for (String classLookupKey : coverageClassLookupKeys(psiClass)) {
                    hasCoverageData |= extractor.collectExecutableLinesForClass(classLookupKey, coveredLines, missedLines);
                }
                if (!hasCoverageData) {
                    classesWithoutCoverageData.add(psiClass);
                }
            }
            if (!hasFilteredClass) {
                continue;
            }

            Set<Integer> executableLines = new LinkedHashSet<>(coveredLines);
            executableLines.addAll(missedLines);
            if (!classesWithoutCoverageData.isEmpty()) {
                executableLines.addAll(
                    collectFallbackExecutableLines(project, psiFile, classesWithoutCoverageData)
                );
            }
            if (executableLines.isEmpty()) {
                continue;
            }

            Set<Integer> excludedLines = collectExcludedLines(project, psiFile);
            Set<Integer> effectiveExecutable = new LinkedHashSet<>(executableLines);
            effectiveExecutable.removeAll(excludedLines);

            Set<Integer> effectiveCovered = new LinkedHashSet<>(coveredLines);
            effectiveCovered.retainAll(effectiveExecutable);

            Set<Integer> effectiveMissed = new LinkedHashSet<>(effectiveExecutable);
            effectiveMissed.removeAll(effectiveCovered);
            if (effectiveExecutable.isEmpty()) {
                continue;
            }

            List<Integer> sortedMissedLines = new ArrayList<>(effectiveMissed);
            sortedMissedLines.sort(Integer::compareTo);
            List<IntRange> missedLineRanges = collapseRanges(sortedMissedLines);

            int executableCount = effectiveExecutable.size();
            int coveredCount = effectiveCovered.size();
            int missedCount = effectiveMissed.size();
            double coveragePct = percentage(coveredCount, executableCount);
            String relativePath = resolveRelativePath(project, virtualFile);
            results.add(new CoverageFileStats(
                relativePath,
                executableCount,
                coveredCount,
                missedCount,
                coveragePct,
                missedLineRanges
            ));
        }
        return results;
    }

    private static @NotNull List<VirtualFile> collectCandidateJavaFilesByPackage(
        @NotNull Project project,
        @NotNull List<String> packageFilters,
        @NotNull ProjectFileIndex fileIndex
    ) {
        LinkedHashSet<VirtualFile> candidates = new LinkedHashSet<>();
        JavaPsiFacade javaPsiFacade = JavaPsiFacade.getInstance(project);
        GlobalSearchScope scope = GlobalSearchScope.projectScope(project);

        for (String packageFilter : packageFilters) {
            PsiPackage psiPackage = javaPsiFacade.findPackage(packageFilter);
            if (psiPackage == null) {
                continue;
            }
            PsiDirectory[] directories = psiPackage.getDirectories(scope);
            for (PsiDirectory directory : directories) {
                collectJavaFilesRecursively(directory.getVirtualFile(), candidates, fileIndex);
            }
        }
        return new ArrayList<>(candidates);
    }

    private static void collectJavaFilesRecursively(
        @NotNull VirtualFile root,
        @NotNull Set<VirtualFile> out,
        @NotNull ProjectFileIndex fileIndex
    ) {
        ArrayDeque<VirtualFile> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            VirtualFile current = stack.pop();
            if (!current.isValid() || !VfsUtilCore.isAncestor(root, current, false)) {
                continue;
            }
            if (current.isDirectory()) {
                for (VirtualFile child : current.getChildren()) {
                    stack.push(child);
                }
                continue;
            }
            if (!"java".equalsIgnoreCase(current.getExtension())) {
                continue;
            }
            if (!fileIndex.isInSourceContent(current) || fileIndex.isInTestSourceContent(current)) {
                continue;
            }
            out.add(current);
        }
    }

    private static @NotNull List<String> coverageClassLookupKeys(@NotNull PsiClass psiClass) {
        LinkedHashSet<String> keys = new LinkedHashSet<>();

        String qualifiedName = psiClass.getQualifiedName();
        if (qualifiedName != null && !qualifiedName.isBlank()) {
            keys.add(qualifiedName);
        }

        String nestedJvmLikeName = toNestedJvmLikeName(psiClass);
        if (nestedJvmLikeName != null && !nestedJvmLikeName.isBlank()) {
            keys.add(nestedJvmLikeName);
        }

        return new ArrayList<>(keys);
    }

    private static @Nullable String toNestedJvmLikeName(@NotNull PsiClass psiClass) {
        List<String> classNames = new ArrayList<>();
        PsiClass current = psiClass;
        while (current != null) {
            String className = current.getName();
            if (className == null || className.isBlank()) {
                return null;
            }
            classNames.add(0, className);
            current = current.getContainingClass();
        }
        if (classNames.isEmpty()) {
            return null;
        }

        PsiFile containingFile = psiClass.getContainingFile();
        if (!(containingFile instanceof PsiClassOwner classOwner)) {
            return null;
        }
        String packageName = classOwner.getPackageName();
        String classPart = String.join("$", classNames);
        if (packageName == null || packageName.isBlank()) {
            return classPart;
        }
        return packageName + "." + classPart;
    }

    private static @NotNull Set<Integer> collectFallbackExecutableLines(
        @NotNull Project project,
        @NotNull PsiFile psiFile,
        @NotNull List<PsiClass> classes
    ) {
        Document document = PsiDocumentManager.getInstance(project).getDocument(psiFile);
        if (document == null) {
            return Set.of();
        }

        Set<Integer> lines = new LinkedHashSet<>();
        for (PsiClass psiClass : classes) {
            for (PsiMethod constructor : psiClass.getConstructors()) {
                addMethodStatementLines(document, constructor, lines);
            }
            for (PsiMethod method : psiClass.getMethods()) {
                addMethodStatementLines(document, method, lines);
            }
        }
        return lines;
    }

    private static void addMethodStatementLines(
        @NotNull Document document,
        @NotNull PsiMethod method,
        @NotNull Set<Integer> lines
    ) {
        PsiCodeBlock body = method.getBody();
        if (body == null) {
            return;
        }
        Collection<PsiStatement> statements = PsiTreeUtil.findChildrenOfType(body, PsiStatement.class);
        if (statements.isEmpty()) {
            return;
        }
        for (PsiStatement statement : statements) {
            addLineRange(document, statement.getTextRange(), lines);
        }
    }

    private static void addLineRange(
        @NotNull Document document,
        @NotNull TextRange textRange,
        @NotNull Set<Integer> lines
    ) {
        int startOffset = textRange.getStartOffset();
        int endOffsetInclusive = Math.max(startOffset, textRange.getEndOffset() - 1);
        int startLine = document.getLineNumber(startOffset) + 1;
        int endLine = document.getLineNumber(endOffsetInclusive) + 1;
        for (int line = startLine; line <= endLine; line++) {
            lines.add(line);
        }
    }

    private static @NotNull Set<Integer> collectExcludedLines(@NotNull Project project, @NotNull PsiFile psiFile) {
        Document document = PsiDocumentManager.getInstance(project).getDocument(psiFile);
        if (document == null) {
            return Set.of();
        }
        Set<Integer> excludedLines = new LinkedHashSet<>();
        Collection<PsiMethod> methods = PsiTreeUtil.findChildrenOfType(psiFile, PsiMethod.class);
        for (PsiMethod method : methods) {
            if (!shouldExcludeMethod(method)) {
                continue;
            }
            TextRange textRange = method.getTextRange();
            int startOffset = textRange.getStartOffset();
            int endOffsetInclusive = Math.max(startOffset, textRange.getEndOffset() - 1);
            int startLine = document.getLineNumber(startOffset) + 1;
            int endLine = document.getLineNumber(endOffsetInclusive) + 1;
            for (int line = startLine; line <= endLine; line++) {
                excludedLines.add(line);
            }
        }
        return excludedLines;
    }

    private static boolean shouldExcludeMethod(@NotNull PsiMethod method) {
        String methodName = method.getName();
        if (GENERIC_METHODS_TO_EXCLUDE.contains(methodName)) {
            return true;
        }
        return isTrivialGetter(method) || isTrivialSetter(method);
    }

    private static boolean isTrivialGetter(@NotNull PsiMethod method) {
        String methodName = method.getName();
        if ((!methodName.startsWith("get") && !methodName.startsWith("is")) || method.getParameterList().getParametersCount() != 0) {
            return false;
        }
        PsiCodeBlock body = method.getBody();
        if (body == null) {
            return false;
        }
        PsiStatement[] statements = body.getStatements();
        if (statements.length != 1 || !(statements[0] instanceof PsiReturnStatement returnStatement)) {
            return false;
        }
        PsiExpression returnValue = returnStatement.getReturnValue();
        if (!(returnValue instanceof PsiReferenceExpression referenceExpression)) {
            return false;
        }
        PsiElement resolved = referenceExpression.resolve();
        return resolved instanceof PsiField;
    }

    private static boolean isTrivialSetter(@NotNull PsiMethod method) {
        String methodName = method.getName();
        if (!methodName.startsWith("set") || method.getParameterList().getParametersCount() != 1) {
            return false;
        }
        PsiCodeBlock body = method.getBody();
        if (body == null) {
            return false;
        }
        PsiStatement[] statements = body.getStatements();
        if (statements.length != 1 || !(statements[0] instanceof PsiExpressionStatement expressionStatement)) {
            return false;
        }
        PsiExpression expression = expressionStatement.getExpression();
        if (!(expression instanceof PsiAssignmentExpression assignmentExpression)) {
            return false;
        }
        if (assignmentExpression.getOperationTokenType() != JavaTokenType.EQ) {
            return false;
        }
        if (!(assignmentExpression.getLExpression() instanceof PsiReferenceExpression leftRef)) {
            return false;
        }
        if (!(assignmentExpression.getRExpression() instanceof PsiReferenceExpression rightRef)) {
            return false;
        }

        PsiElement resolvedLeft = leftRef.resolve();
        if (!(resolvedLeft instanceof PsiField)) {
            return false;
        }

        PsiParameter parameter = method.getParameterList().getParameters()[0];
        PsiElement resolvedRight = rightRef.resolve();
        if (resolvedRight != parameter) {
            return false;
        }

        PsiExpression qualifier = leftRef.getQualifierExpression();
        return qualifier == null || qualifier instanceof PsiThisExpression;
    }

    private static @NotNull List<IntRange> collapseRanges(@NotNull List<Integer> sortedValues) {
        List<IntRange> ranges = new ArrayList<>();
        if (sortedValues.isEmpty()) {
            return ranges;
        }
        int rangeStart = sortedValues.get(0);
        int previous = rangeStart;
        for (int index = 1; index < sortedValues.size(); index++) {
            int current = sortedValues.get(index);
            if (current == previous + 1) {
                previous = current;
                continue;
            }
            ranges.add(new IntRange(rangeStart, previous));
            rangeStart = current;
            previous = current;
        }
        ranges.add(new IntRange(rangeStart, previous));
        return ranges;
    }

    private static @NotNull String resolveRelativePath(@NotNull Project project, @NotNull VirtualFile virtualFile) {
        String basePath = project.getBasePath();
        if (basePath == null || basePath.isBlank()) {
            return virtualFile.getPath();
        }
        try {
            Path rootPath = Path.of(basePath).toAbsolutePath().normalize();
            Path filePath = Path.of(virtualFile.getPath()).toAbsolutePath().normalize();
            Path relativePath = rootPath.relativize(filePath);
            String normalized = relativePath.toString().replace('\\', '/');
            return normalized.startsWith("..") ? virtualFile.getPath() : normalized;
        } catch (RuntimeException invalidPathRoots) {
            return virtualFile.getPath();
        }
    }

    private static @NotNull CoverageSummary summarize(@NotNull List<CoverageFileStats> files) {
        int executableLines = 0;
        int coveredLines = 0;
        int missedLines = 0;
        for (CoverageFileStats file : files) {
            executableLines += file.executableLines();
            coveredLines += file.coveredLines();
            missedLines += file.missedLinesCount();
        }
        return new CoverageSummary(
            files.size(),
            executableLines,
            coveredLines,
            missedLines,
            percentage(coveredLines, executableLines)
        );
    }

    private static @NotNull String toJson(
        @NotNull CommandTaskSnapshot taskSnapshot,
        @NotNull List<String> packageFilters,
        @NotNull CoverageSummary summary,
        @NotNull List<CoverageFileStats> files
    ) {
        StringBuilder builder = new StringBuilder();
        builder.append("{")
            .append("\"taskId\":\"").append(JsonStrings.escape(taskSnapshot.taskId())).append("\",")
            .append("\"target\":").append(JsonStrings.nullableString(taskSnapshot.target())).append(",")
            .append("\"generatedAt\":\"").append(JsonStrings.escape(Instant.now().toString())).append("\",")
            .append("\"packages\":[");

        for (int index = 0; index < packageFilters.size(); index++) {
            if (index > 0) {
                builder.append(",");
            }
            builder.append("\"").append(JsonStrings.escape(packageFilters.get(index))).append("\"");
        }
        builder.append("],");

        builder.append("\"summary\":{")
            .append("\"fileCount\":").append(summary.fileCount()).append(",")
            .append("\"executableLines\":").append(summary.executableLines()).append(",")
            .append("\"coveredLines\":").append(summary.coveredLines()).append(",")
            .append("\"missedLines\":").append(summary.missedLines()).append(",")
            .append("\"coveragePct\":").append(formatDouble(summary.coveragePct()))
            .append("},");

        builder.append("\"files\":[");
        for (int fileIndex = 0; fileIndex < files.size(); fileIndex++) {
            if (fileIndex > 0) {
                builder.append(",");
            }
            CoverageFileStats file = files.get(fileIndex);
            builder.append("{")
                .append("\"relativePath\":\"").append(JsonStrings.escape(file.relativePath())).append("\",")
                .append("\"executableLines\":").append(file.executableLines()).append(",")
                .append("\"coveredLines\":").append(file.coveredLines()).append(",")
                .append("\"missedLinesCount\":").append(file.missedLinesCount()).append(",")
                .append("\"coveragePct\":").append(formatDouble(file.coveragePct())).append(",")
                .append("\"missedLineRanges\":[");

            List<IntRange> ranges = file.missedLineRanges();
            for (int rangeIndex = 0; rangeIndex < ranges.size(); rangeIndex++) {
                if (rangeIndex > 0) {
                    builder.append(",");
                }
                IntRange range = ranges.get(rangeIndex);
                builder.append("[").append(range.startInclusive()).append(",").append(range.endInclusive()).append("]");
            }
            builder.append("]}");
        }
        builder.append("]}");
        return builder.toString();
    }

    private static double percentage(int coveredLines, int executableLines) {
        if (executableLines <= 0) {
            return 0.0d;
        }
        return (coveredLines * 100.0d) / executableLines;
    }

    private static @NotNull String formatDouble(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private static @NotNull List<String> normalizePackageFilters(@NotNull List<String> packageFilters) {
        LinkedHashSet<String> values = new LinkedHashSet<>();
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
            if (!value.isEmpty()) {
                values.add(value);
            }
        }
        return List.copyOf(values);
    }

    private static boolean matchesAnyPackagePrefix(@NotNull String qualifiedClassName, @NotNull List<String> packageFilters) {
        for (String packagePrefix : packageFilters) {
            if (qualifiedClassName.equals(packagePrefix) || qualifiedClassName.startsWith(packagePrefix + ".")) {
                return true;
            }
        }
        return false;
    }

    private static @NotNull Object resolveCoverageSuitesBundle(@NotNull Project project, @NotNull String taskId) {
        Object manager = invokeStatic("com.intellij.coverage.CoverageDataManager", "getInstance", Project.class, project);
        Object currentBundle = invokeNoArgs(manager, "getCurrentSuitesBundle");
        if (currentBundle == null) {
            throw new IllegalStateException("No active coverage suite bundle was found.");
        }
        if (bundleContainsTaskId(currentBundle, taskId)) {
            return currentBundle;
        }
        return currentBundle;
    }

    private static boolean bundleContainsTaskId(@NotNull Object suitesBundle, @NotNull String taskId) {
        Object suites = invokeNoArgs(suitesBundle, "getSuites");
        if (suites == null || !suites.getClass().isArray()) {
            return false;
        }
        int length = Array.getLength(suites);
        for (int index = 0; index < length; index++) {
            Object suite = Array.get(suites, index);
            if (suite == null) {
                continue;
            }
            String name = readSuiteName(suite);
            if (name != null && name.contains(taskId)) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable String readSuiteName(@NotNull Object suite) {
        Object value = invokeNoArgs(suite, "getPresentableName");
        if (value instanceof String stringValue && !stringValue.isBlank()) {
            return stringValue;
        }
        Object fallback = invokeNoArgs(suite, "getName");
        if (fallback instanceof String stringValue && !stringValue.isBlank()) {
            return stringValue;
        }
        return null;
    }

    private static @NotNull Object invokeStatic(
        @NotNull String className,
        @NotNull String methodName,
        @NotNull Class<?> argType,
        @NotNull Object arg
    ) {
        try {
            Class<?> targetClass = Class.forName(className);
            Method method = targetClass.getMethod(methodName, argType);
            Object result = method.invoke(null, arg);
            if (result == null) {
                throw new IllegalStateException("Expected non-null result from " + className + "#" + methodName);
            }
            return result;
        } catch (ReflectiveOperationException reflectionFailure) {
            throw new IllegalStateException("Coverage API is unavailable: " + className + "#" + methodName, reflectionFailure);
        }
    }

    private static @Nullable Object invokeNoArgs(@NotNull Object target, @NotNull String methodName) {
        try {
            Method method = target.getClass().getMethod(methodName);
            return method.invoke(target);
        } catch (ReflectiveOperationException reflectionFailure) {
            return null;
        }
    }

    private record IntRange(int startInclusive, int endInclusive) {
    }

    private record CoverageFileStats(
        @NotNull String relativePath,
        int executableLines,
        int coveredLines,
        int missedLinesCount,
        double coveragePct,
        @NotNull List<IntRange> missedLineRanges
    ) {
    }

    public record CoverageSummary(
        int fileCount,
        int executableLines,
        int coveredLines,
        int missedLines,
        double coveragePct
    ) {
    }

    private static final class CoverageDataExtractor {
        private final Object projectData;
        private final Method getClassDataMethod;
        private @Nullable Method getLinesMethod;
        private @Nullable Method getHitsMethod;

        private CoverageDataExtractor(@NotNull Object projectData) {
            this.projectData = projectData;
            try {
                this.getClassDataMethod = projectData.getClass().getMethod("getClassData", String.class);
            } catch (NoSuchMethodException noSuchMethodException) {
                throw new IllegalStateException("Coverage class lookup API is unavailable.", noSuchMethodException);
            }
        }

        private boolean collectExecutableLinesForClass(
            @NotNull String qualifiedClassName,
            @NotNull Set<Integer> coveredLines,
            @NotNull Set<Integer> missedLines
        ) {
            Object classData;
            try {
                classData = getClassDataMethod.invoke(projectData, qualifiedClassName);
            } catch (ReflectiveOperationException reflectionFailure) {
                return false;
            }
            if (classData == null) {
                return false;
            }
            if (getLinesMethod == null || !getLinesMethod.getDeclaringClass().isInstance(classData)) {
                try {
                    getLinesMethod = classData.getClass().getMethod("getLines");
                } catch (NoSuchMethodException noSuchMethodException) {
                    return true;
                }
            }
            Object lineArrayObject;
            try {
                lineArrayObject = getLinesMethod.invoke(classData);
            } catch (ReflectiveOperationException reflectionFailure) {
                return true;
            }
            if (lineArrayObject == null || !lineArrayObject.getClass().isArray()) {
                return true;
            }
            int length = Array.getLength(lineArrayObject);
            for (int line = 1; line < length; line++) {
                Object lineData = Array.get(lineArrayObject, line);
                if (lineData == null) {
                    continue;
                }
                if (getHitsMethod == null || !getHitsMethod.getDeclaringClass().isInstance(lineData)) {
                    try {
                        getHitsMethod = lineData.getClass().getMethod("getHits");
                    } catch (NoSuchMethodException noSuchMethodException) {
                        return true;
                    }
                }
                int hits;
                try {
                    Object hitsValue = getHitsMethod.invoke(lineData);
                    if (!(hitsValue instanceof Number numberValue)) {
                        continue;
                    }
                    hits = numberValue.intValue();
                } catch (ReflectiveOperationException reflectionFailure) {
                    continue;
                }
                if (hits > 0) {
                    coveredLines.add(line);
                } else {
                    missedLines.add(line);
                }
            }
            return true;
        }
    }
}
