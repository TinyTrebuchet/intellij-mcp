package com.spr.intellijmcp.core.psi;

import com.spr.intellijmcp.core.ClassPathLookupResult;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class ClassPathLookupService {
    public @NotNull ClassPathLookupResult lookup(
        @NotNull Project project,
        @NotNull List<String> fqcnInputs
    ) {
        List<String> normalizedFqcns = normalizeFqcnInputs(fqcnInputs);
        List<ClassPathLookupResult.ClassPathLookupEntry> entries = ReadAction.compute(() -> {
            List<ClassPathLookupResult.ClassPathLookupEntry> computedEntries = new ArrayList<>();
            GlobalSearchScope scope = GlobalSearchScope.allScope(project);
            JavaPsiFacade psiFacade = JavaPsiFacade.getInstance(project);
            for (String fqcn : normalizedFqcns) {
                PsiClass psiClass = psiFacade.findClass(fqcn, scope);
                if (psiClass == null) {
                    computedEntries.add(new ClassPathLookupResult.ClassPathLookupEntry(
                        fqcn,
                        null,
                        "Class not found."
                    ));
                    continue;
                }
                String relativePath = ClassPathSupport.resolveRelativeClassPath(project, psiClass);
                if (relativePath == null) {
                    computedEntries.add(new ClassPathLookupResult.ClassPathLookupEntry(
                        fqcn,
                        null,
                        "Class resolved, but source path is unavailable."
                    ));
                    continue;
                }
                computedEntries.add(new ClassPathLookupResult.ClassPathLookupEntry(fqcn, relativePath, null));
            }
            return computedEntries;
        });
        return new ClassPathLookupResult(project.getName(), entries);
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
}
