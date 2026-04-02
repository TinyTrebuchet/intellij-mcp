package com.spr.intellijmcp.core.psi;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;

final class ClassPathSupport {
    private ClassPathSupport() {
    }

    static @Nullable String resolveRelativeClassPath(@NotNull Project project, @NotNull PsiClass psiClass) {
        PsiFile containingFile = psiClass.getContainingFile();
        if (containingFile == null) {
            return null;
        }
        VirtualFile virtualFile = containingFile.getVirtualFile();
        return resolveRelativeVirtualPath(project, virtualFile);
    }

    static @Nullable String resolveRelativeVirtualPath(@NotNull Project project, @Nullable VirtualFile virtualFile) {
        if (virtualFile == null) {
            return null;
        }
        String basePath = project.getBasePath();
        if (basePath == null || basePath.isBlank()) {
            return virtualFile.getPath();
        }

        if (!"file".equals(virtualFile.getFileSystem().getProtocol())) {
            return virtualFile.getPath();
        }

        Path rootPath = Path.of(basePath).toAbsolutePath().normalize();
        Path classFilePath = Path.of(virtualFile.getPath()).toAbsolutePath().normalize();
        try {
            Path relativePath = rootPath.relativize(classFilePath);
            String normalized = relativePath.toString().replace('\\', '/');
            return normalized.startsWith("..") ? virtualFile.getPath() : normalized;
        } catch (IllegalArgumentException invalidPathRoots) {
            return virtualFile.getPath();
        }
    }
}
