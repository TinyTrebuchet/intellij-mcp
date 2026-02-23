package com.spr.intellijmcp.core.project;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;

public final class ProjectResolver {
    public @NotNull Project resolve(@Nullable Project preferredProject) {
        return resolve(preferredProject, null, false);
    }

    public @NotNull Project resolve(
        @Nullable Project preferredProject,
        @Nullable String preferredProjectPath,
        boolean requireExplicitWhenAmbiguous
    ) {
        if (preferredProject != null && !preferredProject.isDisposed()) {
            return preferredProject;
        }

        List<Project> openProjects = new ArrayList<>();
        for (Project project : ProjectManager.getInstance().getOpenProjects()) {
            if (!project.isDisposed()) {
                openProjects.add(project);
            }
        }

        String normalizedProjectPath = normalizeProjectPath(preferredProjectPath);
        if (normalizedProjectPath != null) {
            List<Project> matchingProjects = new ArrayList<>();
            for (Project project : openProjects) {
                String openProjectPath = normalizeProjectPath(project.getBasePath());
                if (openProjectPath != null && normalizedProjectPath.equals(openProjectPath)) {
                    matchingProjects.add(project);
                }
            }
            if (matchingProjects.isEmpty()) {
                throw new NoSuchElementException("Open project not found for basePath: " + normalizedProjectPath);
            }
            if (matchingProjects.size() > 1) {
                throw new IllegalStateException(
                    "Multiple open projects match basePath '" + normalizedProjectPath + "'. "
                        + "Close duplicates or use a unique project base path."
                );
            }
            return matchingProjects.get(0);
        }

        if (openProjects.isEmpty()) {
            throw new IllegalStateException("No open project available.");
        }
        if (requireExplicitWhenAmbiguous && openProjects.size() > 1) {
            throw new IllegalStateException(
                "Multiple open projects are available. Specify ?projectPath=<basePath>."
            );
        }
        return openProjects.get(0);
    }

    public @Nullable String normalizeProjectPath(@Nullable String rawPath) {
        if (rawPath == null) {
            return null;
        }
        String normalized = rawPath.trim();
        if (normalized.isEmpty()) {
            return null;
        }
        try {
            return Path.of(normalized).toAbsolutePath().normalize().toString();
        } catch (RuntimeException invalidPath) {
            throw new IllegalArgumentException("Invalid project path: " + rawPath);
        }
    }
}
