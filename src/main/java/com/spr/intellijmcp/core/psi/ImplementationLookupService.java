package com.spr.intellijmcp.core.psi;

import com.spr.intellijmcp.core.ImplementationLookupResult;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.ClassInheritorsSearch;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class ImplementationLookupService {
    public @NotNull ImplementationLookupResult findImplementations(
        @NotNull Project project,
        @NotNull String fqcnInput
    ) {
        String normalizedFqcn = fqcnInput.trim();
        if (normalizedFqcn.isEmpty()) {
            throw new IllegalArgumentException("FQCN is required.");
        }

        return ReadAction.compute(() -> {
            GlobalSearchScope targetResolutionScope = GlobalSearchScope.allScope(project);
            GlobalSearchScope implementationSearchScope = GlobalSearchScope.projectScope(project);
            JavaPsiFacade psiFacade = JavaPsiFacade.getInstance(project);
            PsiClass targetClass = psiFacade.findClass(normalizedFqcn, targetResolutionScope);
            if (targetClass == null) {
                return new ImplementationLookupResult(
                    project.getName(),
                    normalizedFqcn,
                    null,
                    Collections.emptyList(),
                    "Class not found."
                );
            }

            String targetRelativePath = ClassPathSupport.resolveRelativeClassPath(project, targetClass);
            if (targetRelativePath == null) {
                return new ImplementationLookupResult(
                    project.getName(),
                    normalizedFqcn,
                    null,
                    Collections.emptyList(),
                    "Target class resolved, but source path is unavailable."
                );
            }

            List<ImplementationLookupResult.ImplementationEntry> implementationEntries = new ArrayList<>();
            Set<String> seenEntries = new LinkedHashSet<>();
            ClassInheritorsSearch.search(targetClass, implementationSearchScope, true).forEach(implClass -> {
                String implementationFqcn = implClass.getQualifiedName();
                if (implementationFqcn == null || implementationFqcn.isBlank()) {
                    return true;
                }
                String implementationPath = ClassPathSupport.resolveRelativeClassPath(project, implClass);
                if (implementationPath == null) {
                    return true;
                }
                String uniqueKey = implementationFqcn + "|" + implementationPath;
                if (seenEntries.add(uniqueKey)) {
                    implementationEntries.add(
                        new ImplementationLookupResult.ImplementationEntry(implementationFqcn, implementationPath)
                    );
                }
                return true;
            });
            implementationEntries.sort(Comparator.comparing(ImplementationLookupResult.ImplementationEntry::fqcn));
            return new ImplementationLookupResult(
                project.getName(),
                normalizedFqcn,
                targetRelativePath,
                implementationEntries,
                null
            );
        });
    }
}
