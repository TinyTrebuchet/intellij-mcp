package com.spr.intellijmcp.core.test;

import com.spr.intellijmcp.core.CommandTaskSnapshot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;

public final class CoverageArtifactPaths {
    private CoverageArtifactPaths() {
    }

    public static @Nullable Path resolveCoverageReportPath(@NotNull CommandTaskSnapshot snapshot) {
        return resolveCoverageReportPath(snapshot.taskId(), snapshot.outputFilePath());
    }

    public static @Nullable Path resolveCoverageReportPath(
        @NotNull String taskId,
        @Nullable String outputFilePath
    ) {
        if (outputFilePath == null || outputFilePath.isBlank()) {
            return null;
        }
        try {
            Path outputPath = Path.of(outputFilePath).toAbsolutePath().normalize();
            Path parent = outputPath.getParent();
            if (parent == null) {
                return null;
            }
            return parent.resolve(taskId + ".coverage.json");
        } catch (RuntimeException invalidPath) {
            return null;
        }
    }
}
