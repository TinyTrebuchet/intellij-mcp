package com.spr.intellijmcp.core.psi;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.JarFileSystem;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiCompiledFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.spr.intellijmcp.core.DecompiledClassResult;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class JarDecompileService {
    public @NotNull DecompiledClassResult decompile(
        @NotNull Project project,
        @NotNull String jarPathInput,
        @NotNull String fqcnInput
    ) {
        String normalizedJarPath = jarPathInput.trim();
        if (normalizedJarPath.isEmpty()) {
            throw new IllegalArgumentException("jarPath is required.");
        }

        String normalizedFqcn = fqcnInput.trim();
        if (normalizedFqcn.isEmpty()) {
            throw new IllegalArgumentException("fqcn is required.");
        }

        return ReadAction.compute(() -> resolveContent(project, normalizedJarPath, normalizedFqcn));
    }

    private static @NotNull DecompiledClassResult resolveContent(
        @NotNull Project project,
        @NotNull String jarPath,
        @NotNull String fqcn
    ) {
        VirtualFile localJarFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(jarPath);
        if (localJarFile == null) {
            return errorResult(project, jarPath, fqcn, "Jar file not found: " + jarPath);
        }

        VirtualFile jarRoot = JarFileSystem.getInstance().getJarRootForLocalFile(localJarFile);
        if (jarRoot == null) {
            return errorResult(project, jarPath, fqcn, "Path is not a readable jar file: " + jarPath);
        }

        PsiManager psiManager = PsiManager.getInstance(project);
        for (String sourceCandidate : buildSourceCandidates(fqcn)) {
            VirtualFile sourceEntry = jarRoot.findFileByRelativePath(sourceCandidate);
            DecompiledClassResult sourceResult = loadPsiText(project, jarPath, fqcn, sourceEntry, psiManager, "SOURCE");
            if (sourceResult != null) {
                return sourceResult;
            }
        }

        for (String classCandidate : buildClassCandidates(fqcn)) {
            VirtualFile classEntry = jarRoot.findFileByRelativePath(classCandidate);
            DecompiledClassResult classResult = loadPsiText(project, jarPath, fqcn, classEntry, psiManager, "DECOMPILED");
            if (classResult != null) {
                return classResult;
            }
        }

        return errorResult(
            project,
            jarPath,
            fqcn,
            "Class entry not found in jar for fqcn: " + fqcn
        );
    }

    private static @Nullable DecompiledClassResult loadPsiText(
        @NotNull Project project,
        @NotNull String jarPath,
        @NotNull String fqcn,
        @Nullable VirtualFile entryFile,
        @NotNull PsiManager psiManager,
        @NotNull String fallbackOrigin
    ) {
        if (entryFile == null) {
            return null;
        }
        PsiFile psiFile = psiManager.findFile(entryFile);
        if (psiFile == null) {
            return null;
        }

        String content = psiFile instanceof PsiCompiledFile compiledFile
            ? compiledFile.getDecompiledPsiFile().getText()
            : psiFile.getText();
        if (content == null || content.isBlank()) {
            return null;
        }

        String origin = psiFile instanceof PsiCompiledFile ? "DECOMPILED" : fallbackOrigin;
        return new DecompiledClassResult(
            project.getName(),
            jarPath,
            fqcn,
            entryFile.getPath(),
            origin,
            content,
            null
        );
    }

    private static @NotNull List<String> buildSourceCandidates(@NotNull String fqcn) {
        List<String> candidates = new ArrayList<>();
        int lastDot = fqcn.lastIndexOf('.');
        if (lastDot > 0) {
            candidates.add(fqcn.substring(0, lastDot).replace('.', '/') + "/" + fqcn.substring(lastDot + 1) + ".java");
        }
        for (String binaryName : buildBinaryNameCandidates(fqcn)) {
            int packageSeparator = binaryName.lastIndexOf('.');
            if (packageSeparator > 0) {
                String outermostClass = binaryName.substring(packageSeparator + 1).split("\\$")[0];
                candidates.add(
                    binaryName.substring(0, packageSeparator).replace('.', '/')
                        + "/"
                        + outermostClass
                        + ".java"
                );
            }
        }
        return dedupe(candidates);
    }

    private static @NotNull List<String> buildClassCandidates(@NotNull String fqcn) {
        List<String> candidates = new ArrayList<>();
        for (String binaryName : buildBinaryNameCandidates(fqcn)) {
            candidates.add(binaryName.replace('.', '/') + ".class");
        }
        return dedupe(candidates);
    }

    private static @NotNull List<String> buildBinaryNameCandidates(@NotNull String fqcn) {
        List<String> candidates = new ArrayList<>();
        candidates.add(fqcn);
        for (int index = fqcn.length() - 1; index >= 0; index--) {
            if (fqcn.charAt(index) != '.') {
                continue;
            }
            candidates.add(fqcn.substring(0, index) + "$" + fqcn.substring(index + 1));
        }
        return dedupe(candidates);
    }

    private static @NotNull List<String> dedupe(@NotNull List<String> rawValues) {
        Set<String> values = new LinkedHashSet<>();
        for (String rawValue : rawValues) {
            if (rawValue != null && !rawValue.isBlank()) {
                values.add(rawValue);
            }
        }
        return new ArrayList<>(values);
    }

    private static @NotNull DecompiledClassResult errorResult(
        @NotNull Project project,
        @NotNull String jarPath,
        @NotNull String fqcn,
        @NotNull String statusMessage
    ) {
        return new DecompiledClassResult(project.getName(), jarPath, fqcn, null, null, null, statusMessage);
    }
}
