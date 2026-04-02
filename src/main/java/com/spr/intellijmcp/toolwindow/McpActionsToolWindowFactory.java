package com.spr.intellijmcp.toolwindow;

import com.spr.intellijmcp.core.ClassPathLookupResult;
import com.spr.intellijmcp.core.CommandTaskSnapshot;
import com.spr.intellijmcp.core.ImplementationLookupResult;
import com.spr.intellijmcp.core.LintLookupResult;
import com.spr.intellijmcp.core.TaskState;
import com.spr.intellijmcp.core.UsageLookupResult;
import com.spr.intellijmcp.core.facade.IdeApi;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextField;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentFactory;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.border.MatteBorder;
import javax.swing.border.TitledBorder;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class McpActionsToolWindowFactory implements ToolWindowFactory, DumbAware {
    @Override
    public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
        JComponent panel = createPanel(project);
        Content content = ContentFactory.getInstance().createContent(panel, "", false);
        toolWindow.getContentManager().addContent(content);
    }

    private static @NotNull JComponent createPanel(@NotNull Project project) {
        IdeApi ideApi = ApplicationManager.getApplication().getService(IdeApi.class);
        TaskQueueListController queueController = new TaskQueueListController(project, ideApi);
        Disposer.register(project, queueController::dispose);

        JBPanel<?> root = new JBPanel<>(new BorderLayout());
        root.setBorder(new EmptyBorder(10, 10, 10, 10));

        JPanel contentPanel = new JPanel(new GridBagLayout());
        GridBagConstraints controlsConstraints = new GridBagConstraints();
        controlsConstraints.gridx = 0;
        controlsConstraints.weightx = 1.0;
        controlsConstraints.fill = GridBagConstraints.HORIZONTAL;
        controlsConstraints.anchor = GridBagConstraints.NORTHWEST;

        controlsConstraints.gridy = 0;
        controlsConstraints.insets = new Insets(0, 0, 10, 0);
        contentPanel.add(createBuildSection(project, ideApi, queueController), controlsConstraints);

        controlsConstraints.gridy = 1;
        controlsConstraints.insets = new Insets(0, 0, 10, 0);
        contentPanel.add(createTestSection(project, ideApi, queueController), controlsConstraints);

        controlsConstraints.gridy = 2;
        controlsConstraints.insets = new Insets(0, 0, 10, 0);
        contentPanel.add(createLspToolsSection(project, ideApi), controlsConstraints);

        controlsConstraints.gridy = 3;
        controlsConstraints.insets = new Insets(0, 0, 0, 0);
        controlsConstraints.weighty = 1.0;
        controlsConstraints.fill = GridBagConstraints.BOTH;
        contentPanel.add(queueController.getComponent(), controlsConstraints);

        JBScrollPane scrollPane = new JBScrollPane(contentPanel);
        scrollPane.setBorder(new EmptyBorder(0, 0, 0, 0));
        scrollPane.setHorizontalScrollBarPolicy(JBScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        root.add(scrollPane, BorderLayout.CENTER);
        return root;
    }

    private static @NotNull JComponent createBuildSection(
        @NotNull Project project,
        @NotNull IdeApi ideApi,
        @NotNull TaskQueueListController queueController
    ) {
        JPanel section = new JPanel(new BorderLayout());
        section.setBorder(new TitledBorder("Project Build"));

        JButton buildButton = new JButton("Build");
        JButton rebuildButton = new JButton("Rebuild");
        JButton runTasksButton = new JButton("Gradle Tasks");

        buildButton.addActionListener(actionEvent -> {
            try {
                CommandTaskSnapshot task = ideApi.submitBuildTask(project);
                queueController.track(task);
            } catch (RuntimeException exception) {
                showUiTaskError(project, "Build", exception);
            }
        });

        rebuildButton.addActionListener(actionEvent -> {
            try {
                CommandTaskSnapshot task = ideApi.submitRebuildTask(project);
                queueController.track(task);
            } catch (RuntimeException exception) {
                showUiTaskError(project, "Rebuild", exception);
            }
        });
        runTasksButton.addActionListener(actionEvent -> {
            try {
                CommandTaskSnapshot task = ideApi.submitRunTasksTask(project);
                queueController.track(task);
            } catch (RuntimeException exception) {
                showUiTaskError(project, "Gradle Tasks", exception);
            }
        });

        JPanel content = new JPanel(new BorderLayout(0, 6));
        content.setBorder(new EmptyBorder(8, 8, 8, 8));

        JPanel buttonRow = new JPanel(new GridBagLayout());
        GridBagConstraints buttonConstraints = new GridBagConstraints();
        buttonConstraints.gridx = 0;
        buttonConstraints.gridy = 0;
        buttonConstraints.anchor = GridBagConstraints.WEST;
        buttonConstraints.insets = new Insets(0, 0, 0, 6);
        buttonRow.add(buildButton, buttonConstraints);

        buttonConstraints.gridx = 1;
        buttonConstraints.insets = new Insets(0, 0, 0, 6);
        buttonRow.add(rebuildButton, buttonConstraints);

        buttonConstraints.gridx = 2;
        buttonConstraints.insets = new Insets(0, 0, 0, 0);
        buttonRow.add(runTasksButton, buttonConstraints);

        content.add(buttonRow, BorderLayout.NORTH);

        section.add(content, BorderLayout.CENTER);
        return section;
    }

    private static @NotNull JComponent createTestSection(
        @NotNull Project project,
        @NotNull IdeApi ideApi,
        @NotNull TaskQueueListController queueController
    ) {
        JPanel section = new JPanel(new BorderLayout());
        section.setBorder(new TitledBorder("JUnit Test Runner"));

        JBTextField testTargetField = new JBTextField();
        testTargetField.getEmptyText().setText("com.example.MyTest#testMethod");
        JBTextField coveragePackagesField = new JBTextField();
        coveragePackagesField.getEmptyText().setText("com.example.service,com.example.core");

        JButton runTestButton = new JButton("Run Test");
        JButton runTestWithCoverageButton = new JButton("Run Test With Coverage");

        Runnable submitAction = () -> {
            try {
                CommandTaskSnapshot task = ideApi.submitRunTestTask(project, List.of(testTargetField.getText()));
                queueController.track(task);
            } catch (RuntimeException exception) {
                showUiTaskError(project, "Run Test", exception);
            }
        };
        Runnable submitCoverageAction = () -> {
            List<String> packageFilters = parsePackageInputs(coveragePackagesField.getText());
            if (packageFilters.isEmpty()) {
                Messages.showErrorDialog(
                    project,
                    "Enter at least one package prefix (comma-separated) for coverage.",
                    "IntelliJ MCP"
                );
                return;
            }
            try {
                CommandTaskSnapshot task = ideApi.submitRunTestCoverageTask(
                    project,
                    List.of(testTargetField.getText()),
                    packageFilters
                );
                queueController.track(task);
            } catch (RuntimeException exception) {
                showUiTaskError(project, "Run Test With Coverage", exception);
            }
        };

        runTestButton.addActionListener(actionEvent -> submitAction.run());
        runTestWithCoverageButton.addActionListener(actionEvent -> submitCoverageAction.run());
        testTargetField.addActionListener(actionEvent -> submitAction.run());
        coveragePackagesField.addActionListener(actionEvent -> submitCoverageAction.run());

        JPanel content = new JPanel(new BorderLayout(0, 6));
        content.setBorder(new EmptyBorder(8, 8, 8, 8));
        JPanel inputPanel = new JPanel(new BorderLayout(0, 6));
        inputPanel.add(testTargetField, BorderLayout.NORTH);
        inputPanel.add(coveragePackagesField, BorderLayout.CENTER);
        content.add(inputPanel, BorderLayout.NORTH);

        JPanel runButtonRow = new JPanel(new GridBagLayout());
        GridBagConstraints runButtonConstraints = new GridBagConstraints();
        runButtonConstraints.gridx = 0;
        runButtonConstraints.gridy = 0;
        runButtonConstraints.anchor = GridBagConstraints.WEST;
        runButtonConstraints.insets = new Insets(0, 0, 0, 6);
        runButtonRow.add(runTestButton, runButtonConstraints);

        runButtonConstraints.gridx = 1;
        runButtonConstraints.insets = new Insets(0, 0, 0, 0);
        runButtonRow.add(runTestWithCoverageButton, runButtonConstraints);

        content.add(runButtonRow, BorderLayout.CENTER);

        section.add(content, BorderLayout.CENTER);
        return section;
    }

    private static @NotNull JComponent createLspToolsSection(
        @NotNull Project project,
        @NotNull IdeApi ideApi
    ) {
        JPanel section = new JPanel(new BorderLayout());
        section.setBorder(new TitledBorder("LSP Tools"));

        JBTextField inputField = new JBTextField();
        inputField.getEmptyText().setText("com.example.MyType OR com.example.MyType#method(java.lang.String)");

        JTextArea resultArea = createMultilineOutputArea(5);
        JBScrollPane resultScroll = createOutputScrollPane(resultArea, 5);

        JButton findClassButton = new JButton("Find Class");
        JButton findLintsButton = new JButton("Lint Errors");
        JButton findUsagesButton = new JButton("Find Usages");
        JButton findImplsButton = new JButton("Find Impls");

        Runnable findClassAction = () -> {
            String query = inputField.getText().trim();
            if (query.isEmpty()) {
                resultArea.setText("Enter a fully-qualified class name.");
                return;
            }
            resultArea.setText("Resolving class path...");
            ApplicationManager.getApplication().executeOnPooledThread(() -> {
                String outputText;
                try {
                    ClassPathLookupResult result = ideApi.lookupClassPaths(project, parseFqcnInputs(query));
                    outputText = result.toPrettyText();
                } catch (RuntimeException exception) {
                    String message = exception.getMessage() == null
                        ? exception.getClass().getSimpleName()
                        : exception.getMessage();
                    outputText = "Class lookup failed: " + message;
                }
                String finalOutputText = outputText;
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (!project.isDisposed()) {
                        resultArea.setText(finalOutputText);
                    }
                });
            });
        };

        Runnable findLintsAction = () -> {
            String query = inputField.getText().trim();
            if (query.isEmpty()) {
                resultArea.setText("Enter one or more fully-qualified class names.");
                return;
            }
            resultArea.setText("Resolving lint errors...");
            ApplicationManager.getApplication().executeOnPooledThread(() -> {
                String outputText;
                try {
                    LintLookupResult result = ideApi.findLints(project, parseFqcnInputs(query), false);
                    outputText = result.toPrettyText();
                } catch (RuntimeException exception) {
                    String message = exception.getMessage() == null
                        ? exception.getClass().getSimpleName()
                        : exception.getMessage();
                    outputText = "Lint lookup failed: " + message;
                }
                String finalOutputText = outputText;
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (!project.isDisposed()) {
                        resultArea.setText(finalOutputText);
                    }
                });
            });
        };

        Runnable findUsagesAction = () -> {
            String query = inputField.getText().trim();
            if (query.isEmpty()) {
                resultArea.setText("Enter class FQCN or method target (<fqcn>#<methodName>).");
                return;
            }
            resultArea.setText("Resolving usages...");
            ApplicationManager.getApplication().executeOnPooledThread(() -> {
                String outputText;
                try {
                    UsageLookupResult result = ideApi.findUsages(project, query, 200, 0);
                    outputText = toUsagePrettyText(result);
                } catch (RuntimeException exception) {
                    String message = exception.getMessage() == null
                        ? exception.getClass().getSimpleName()
                        : exception.getMessage();
                    outputText = "Usage lookup failed: " + message;
                }
                String finalOutputText = outputText;
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (!project.isDisposed()) {
                        resultArea.setText(finalOutputText);
                    }
                });
            });
        };

        Runnable findImplsAction = () -> {
            String query = inputField.getText().trim();
            if (query.isEmpty()) {
                resultArea.setText("Enter a fully-qualified class or interface name.");
                return;
            }
            resultArea.setText("Resolving implementations...");
            ApplicationManager.getApplication().executeOnPooledThread(() -> {
                String outputText;
                try {
                    ImplementationLookupResult result = ideApi.findImplementations(project, query);
                    outputText = result.toPrettyText();
                } catch (RuntimeException exception) {
                    String message = exception.getMessage() == null
                        ? exception.getClass().getSimpleName()
                        : exception.getMessage();
                    outputText = "Implementation lookup failed: " + message;
                }
                String finalOutputText = outputText;
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (!project.isDisposed()) {
                        resultArea.setText(finalOutputText);
                    }
                });
            });
        };

        findClassButton.addActionListener(actionEvent -> findClassAction.run());
        findLintsButton.addActionListener(actionEvent -> findLintsAction.run());
        findUsagesButton.addActionListener(actionEvent -> findUsagesAction.run());
        findImplsButton.addActionListener(actionEvent -> findImplsAction.run());
        inputField.addActionListener(actionEvent -> findUsagesAction.run());

        JPanel content = new JPanel(new BorderLayout(0, 6));
        content.setBorder(new EmptyBorder(8, 8, 8, 8));
        content.add(inputField, BorderLayout.NORTH);

        JPanel center = new JPanel(new BorderLayout(0, 6));
        center.add(resultScroll, BorderLayout.CENTER);
        content.add(center, BorderLayout.CENTER);

        JPanel buttonRow = new JPanel(new GridBagLayout());
        GridBagConstraints buttonConstraints = new GridBagConstraints();
        buttonConstraints.gridx = 0;
        buttonConstraints.gridy = 0;
        buttonConstraints.anchor = GridBagConstraints.WEST;
        buttonConstraints.insets = new Insets(0, 0, 0, 6);
        buttonRow.add(findClassButton, buttonConstraints);

        buttonConstraints.gridx = 1;
        buttonConstraints.insets = new Insets(0, 0, 0, 6);
        buttonRow.add(findLintsButton, buttonConstraints);

        buttonConstraints.gridx = 2;
        buttonConstraints.insets = new Insets(0, 0, 0, 6);
        buttonRow.add(findUsagesButton, buttonConstraints);

        buttonConstraints.gridx = 3;
        buttonConstraints.insets = new Insets(0, 0, 0, 0);
        buttonRow.add(findImplsButton, buttonConstraints);

        content.add(buttonRow, BorderLayout.SOUTH);
        section.add(content, BorderLayout.CENTER);
        return section;
    }

    private static @NotNull String toUsagePrettyText(@NotNull UsageLookupResult result) {
        if (result.statusMessage() != null && !result.statusMessage().isBlank()) {
            return result.statusMessage();
        }
        StringBuilder builder = new StringBuilder();
        builder.append("Target: ").append(result.target()).append("\n");
        if (result.usages().isEmpty()) {
            builder.append("No usages found.");
            return builder.toString();
        }
        for (UsageLookupResult.UsageEntry usage : result.usages()) {
            builder.append("- ")
                .append(usage.relativePath())
                .append(":")
                .append(usage.line())
                .append(":")
                .append(usage.column())
                .append("\n");
        }
        if (result.hasMore()) {
            builder.append("More results available. nextOffset=").append(result.nextOffset());
        }
        return builder.toString();
    }

    private static @NotNull List<String> parseFqcnInputs(@NotNull String rawInput) {
        LinkedHashSet<String> values = new LinkedHashSet<>();
        String[] parts = rawInput.trim().split("[,\\s]+");
        for (String part : parts) {
            String normalized = part.trim();
            if (!normalized.isEmpty()) {
                values.add(normalized);
            }
        }
        return new ArrayList<>(values);
    }

    private static @NotNull List<String> parsePackageInputs(@NotNull String rawInput) {
        return parseFqcnInputs(rawInput);
    }

    private static @NotNull JTextArea createMultilineOutputArea(int rows) {
        JTextArea area = new JTextArea(rows, 40);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        return area;
    }

    private static @NotNull JBScrollPane createOutputScrollPane(@NotNull JTextArea textArea, int rows) {
        JBScrollPane scrollPane = new JBScrollPane(textArea);
        int lineHeight = Math.max(textArea.getFontMetrics(textArea.getFont()).getHeight(), 16);
        int preferredHeight = (lineHeight * rows) + 12;
        Dimension preferred = scrollPane.getPreferredSize();
        scrollPane.setPreferredSize(new Dimension(preferred.width, preferredHeight));
        scrollPane.setMinimumSize(new Dimension(120, preferredHeight));
        return scrollPane;
    }

    private static @NotNull JBTextField createReadOnlyField(@NotNull String value) {
        JBTextField field = new JBTextField(value);
        field.setEditable(false);
        field.setFocusable(true);
        return field;
    }

    private static void showUiTaskError(
        @NotNull Project project,
        @NotNull String actionName,
        @NotNull RuntimeException exception
    ) {
        String message = exception.getMessage() == null
            ? exception.getClass().getSimpleName()
            : exception.getMessage();
        Messages.showErrorDialog(project, actionName + " failed: " + message, "IntelliJ MCP");
    }

    private static final class TaskQueueListController {
        private static final int MAX_TERMINAL_ROWS = 2;

        private final Project project;
        private final @Nullable String projectBasePath;
        private final IdeApi ideApi;
        private final JPanel rootPanel;
        private final JPanel rowsPanel;
        private final JLabel emptyLabel;
        private final Map<String, TaskRow> rowsByTaskId = new LinkedHashMap<>();
        private final LinkedHashMap<String, Boolean> terminalTaskLru = new LinkedHashMap<>(16, 0.75f, true);
        private final Timer refreshTimer;

        private TaskQueueListController(@NotNull Project project, @NotNull IdeApi ideApi) {
            this.project = project;
            this.projectBasePath = normalizeProjectPath(project.getBasePath());
            this.ideApi = ideApi;
            this.rootPanel = new JPanel(new BorderLayout());
            this.rootPanel.setBorder(new TitledBorder("Recent / Running / Queued Tasks"));
            this.rowsPanel = new JPanel();
            this.rowsPanel.setLayout(new GridBagLayout());
            this.rowsPanel.setBorder(new EmptyBorder(8, 8, 8, 8));
            this.emptyLabel = new JLabel("No tasks.");

            JBScrollPane scrollPane = new JBScrollPane(rowsPanel);
            scrollPane.setBorder(new EmptyBorder(0, 0, 0, 0));
            scrollPane.setVerticalScrollBarPolicy(JBScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
            scrollPane.setHorizontalScrollBarPolicy(JBScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
            this.rootPanel.add(scrollPane, BorderLayout.CENTER);

            this.refreshTimer = new Timer(2_000, event -> refresh());
            this.refreshTimer.setRepeats(true);
            this.refreshTimer.start();
            renderRows();
            refresh();
        }

        private @NotNull JComponent getComponent() {
            return rootPanel;
        }

        private void track(@NotNull CommandTaskSnapshot snapshot) {
            if (!matchesCurrentProject(snapshot)) {
                return;
            }
            TaskRow row = rowsByTaskId.computeIfAbsent(snapshot.taskId(), taskId -> new TaskRow(taskId, this));
            row.updateFromSnapshot(snapshot);
            if (snapshot.state().isTerminal()) {
                touchTerminalTask(snapshot.taskId());
            } else {
                terminalTaskLru.remove(snapshot.taskId());
            }
            enforceTerminalTaskLimit();
            renderRows();
        }

        private void refresh() {
            List<CommandTaskSnapshot> inFlightTasks = new ArrayList<>();
            for (CommandTaskSnapshot snapshot : ideApi.getInFlightTasks()) {
                if (matchesCurrentProject(snapshot)) {
                    inFlightTasks.add(snapshot);
                }
            }
            Set<String> activeTaskIds = new HashSet<>();
            for (CommandTaskSnapshot snapshot : inFlightTasks) {
                activeTaskIds.add(snapshot.taskId());
            }

            for (String taskId : new ArrayList<>(rowsByTaskId.keySet())) {
                if (activeTaskIds.contains(taskId)) {
                    continue;
                }
                CommandTaskSnapshot snapshot = ideApi.getTask(taskId);
                if (snapshot == null) {
                    rowsByTaskId.remove(taskId);
                    terminalTaskLru.remove(taskId);
                    continue;
                }
                if (!matchesCurrentProject(snapshot)) {
                    rowsByTaskId.remove(taskId);
                    terminalTaskLru.remove(taskId);
                    continue;
                }
                TaskRow row = rowsByTaskId.computeIfAbsent(snapshot.taskId(), ignored -> new TaskRow(snapshot.taskId(), this));
                row.updateFromSnapshot(snapshot);
                if (snapshot.state().isTerminal()) {
                    touchTerminalTask(snapshot.taskId());
                } else {
                    terminalTaskLru.remove(snapshot.taskId());
                }
            }

            for (CommandTaskSnapshot snapshot : inFlightTasks) {
                TaskRow row = rowsByTaskId.computeIfAbsent(snapshot.taskId(), taskId -> new TaskRow(taskId, this));
                row.updateFromSnapshot(snapshot);
                terminalTaskLru.remove(snapshot.taskId());
            }

            enforceTerminalTaskLimit();
            renderRows();
        }

        private void cancelTask(@NotNull String taskId, @NotNull JBTextField statusField) {
            try {
                CommandTaskSnapshot cancelledTask = ideApi.cancelQueuedTask(taskId);
                track(cancelledTask);
            } catch (RuntimeException exception) {
                statusField.setText("CANCEL_REJECTED");
                showUiTaskError(project, "Cancel Task", exception);
                refresh();
            }
        }

        private void renderRows() {
            rowsPanel.removeAll();

            if (rowsByTaskId.isEmpty()) {
                GridBagConstraints emptyConstraints = new GridBagConstraints();
                emptyConstraints.gridx = 0;
                emptyConstraints.gridy = 0;
                emptyConstraints.weightx = 1.0;
                emptyConstraints.weighty = 0.0;
                emptyConstraints.anchor = GridBagConstraints.WEST;
                emptyConstraints.fill = GridBagConstraints.HORIZONTAL;
                rowsPanel.add(emptyLabel, emptyConstraints);
            } else {
                int rowIndex = 0;
                for (TaskRow taskRow : sortedRows()) {
                    GridBagConstraints rowConstraints = new GridBagConstraints();
                    rowConstraints.gridx = 0;
                    rowConstraints.gridy = rowIndex++;
                    rowConstraints.weightx = 1.0;
                    rowConstraints.weighty = 0.0;
                    rowConstraints.fill = GridBagConstraints.HORIZONTAL;
                    rowConstraints.anchor = GridBagConstraints.NORTHWEST;
                    rowConstraints.insets = new Insets(0, 0, 6, 0);
                    rowsPanel.add(taskRow.rowPanel, rowConstraints);
                }
            }

            GridBagConstraints fillerConstraints = new GridBagConstraints();
            fillerConstraints.gridx = 0;
            fillerConstraints.gridy = rowsByTaskId.isEmpty() ? 1 : rowsByTaskId.size();
            fillerConstraints.weightx = 1.0;
            fillerConstraints.weighty = 1.0;
            fillerConstraints.fill = GridBagConstraints.BOTH;
            fillerConstraints.anchor = GridBagConstraints.NORTHWEST;
            rowsPanel.add(new JPanel(), fillerConstraints);

            rowsPanel.revalidate();
            rowsPanel.repaint();
        }

        private void dispose() {
            refreshTimer.stop();
        }

        private @NotNull List<TaskRow> sortedRows() {
            List<TaskRow> rows = new ArrayList<>(rowsByTaskId.values());
            rows.sort((left, right) -> {
                int stateCompare = Integer.compare(priorityOf(left.state()), priorityOf(right.state()));
                if (stateCompare != 0) {
                    return stateCompare;
                }
                int timeCompare = Long.compare(right.sortEpochMillis(), left.sortEpochMillis());
                if (timeCompare != 0) {
                    return timeCompare;
                }
                return left.taskId().compareTo(right.taskId());
            });
            return rows;
        }

        private static int priorityOf(@NotNull TaskState state) {
            if (state.isTerminal()) {
                return 0;
            }
            if (state == TaskState.RUNNING) {
                return 1;
            }
            if (state == TaskState.QUEUED) {
                return 2;
            }
            return 3;
        }

        private void touchTerminalTask(@NotNull String taskId) {
            terminalTaskLru.put(taskId, Boolean.TRUE);
        }

        private void enforceTerminalTaskLimit() {
            while (terminalTaskLru.size() > MAX_TERMINAL_ROWS) {
                String evictedTaskId = terminalTaskLru.keySet().iterator().next();
                terminalTaskLru.remove(evictedTaskId);
                rowsByTaskId.remove(evictedTaskId);
            }
        }

        private static long parseIsoTimestamp(@NotNull String timestamp) {
            if (timestamp.isBlank()) {
                return Long.MIN_VALUE;
            }
            try {
                return Instant.parse(timestamp).toEpochMilli();
            } catch (RuntimeException invalidTimestamp) {
                return Long.MIN_VALUE;
            }
        }

        private static long firstKnownTimestamp(long... candidates) {
            for (long candidate : candidates) {
                if (candidate != Long.MIN_VALUE) {
                    return candidate;
                }
            }
            return Long.MIN_VALUE;
        }

        private static long resolveSortEpochMillis(@NotNull CommandTaskSnapshot snapshot) {
            long created = parseIsoTimestamp(snapshot.createdAt());
            long started = snapshot.startedAt() == null ? Long.MIN_VALUE : parseIsoTimestamp(snapshot.startedAt());
            long finished = snapshot.finishedAt() == null ? Long.MIN_VALUE : parseIsoTimestamp(snapshot.finishedAt());

            if (snapshot.state().isTerminal()) {
                return firstKnownTimestamp(finished, started, created);
            }
            if (snapshot.state() == TaskState.RUNNING) {
                return firstKnownTimestamp(started, created);
            }
            return created;
        }

        private boolean matchesCurrentProject(@NotNull CommandTaskSnapshot snapshot) {
            String taskProjectPath = normalizeProjectPath(snapshot.projectPath());
            if (projectBasePath != null && taskProjectPath != null) {
                return projectBasePath.equals(taskProjectPath);
            }
            if (projectBasePath == null && taskProjectPath == null) {
                return project.getName().equals(snapshot.projectName());
            }
            return false;
        }

        private static @Nullable String normalizeProjectPath(@Nullable String rawPath) {
            if (rawPath == null || rawPath.isBlank()) {
                return null;
            }
            try {
                return Path.of(rawPath).toAbsolutePath().normalize().toString();
            } catch (RuntimeException invalidPath) {
                return null;
            }
        }

        private static final class TaskRow {
            private final String taskId;
            private final JPanel rowPanel;
            private final JBTextField taskTypeField;
            private final JBTextField statusField;
            private final JButton cancelButton;
            private TaskState state;
            private long sortEpochMillis;

            private TaskRow(@NotNull String taskId, @NotNull TaskQueueListController controller) {
                this.taskId = taskId;
                this.rowPanel = new JPanel(new GridBagLayout());

                Color separatorColor = UIManager.getColor("Component.borderColor");
                if (separatorColor == null) {
                    separatorColor = UIManager.getColor("Borders.ContrastBorderColor");
                }
                if (separatorColor == null) {
                    separatorColor = UIManager.getColor("Label.disabledForeground");
                }
                if (separatorColor == null) {
                    separatorColor = Color.GRAY;
                }
                this.rowPanel.setBorder(
                    new CompoundBorder(
                        new MatteBorder(0, 0, 1, 0, separatorColor),
                        new EmptyBorder(0, 0, 6, 0)
                    )
                );

                JBTextField taskIdField = createReadOnlyField(taskId);
                this.taskTypeField = createReadOnlyField("UNKNOWN");
                this.statusField = createReadOnlyField("QUEUED");
                this.cancelButton = new JButton("Cancel");
                this.state = TaskState.QUEUED;
                this.sortEpochMillis = Long.MIN_VALUE;
                this.cancelButton.addActionListener(event -> controller.cancelTask(this.taskId, this.statusField));

                GridBagConstraints labelConstraints = new GridBagConstraints();
                labelConstraints.gridx = 0;
                labelConstraints.anchor = GridBagConstraints.WEST;
                labelConstraints.insets = new Insets(0, 0, 4, 6);

                GridBagConstraints valueConstraints = new GridBagConstraints();
                valueConstraints.gridx = 1;
                valueConstraints.weightx = 1.0;
                valueConstraints.fill = GridBagConstraints.HORIZONTAL;
                valueConstraints.anchor = GridBagConstraints.WEST;
                valueConstraints.insets = new Insets(0, 0, 4, 0);

                labelConstraints.gridy = 0;
                valueConstraints.gridy = 0;
                rowPanel.add(new JLabel("taskId:"), labelConstraints);
                rowPanel.add(taskIdField, valueConstraints);

                labelConstraints.gridy = 1;
                labelConstraints.insets = new Insets(0, 0, 4, 6);
                valueConstraints.gridy = 1;
                valueConstraints.insets = new Insets(0, 0, 4, 0);
                rowPanel.add(new JLabel("taskType:"), labelConstraints);
                rowPanel.add(taskTypeField, valueConstraints);

                labelConstraints.gridy = 2;
                labelConstraints.insets = new Insets(0, 0, 0, 6);
                valueConstraints.gridy = 2;
                valueConstraints.insets = new Insets(0, 0, 0, 0);
                rowPanel.add(new JLabel("status:"), labelConstraints);
                rowPanel.add(statusField, valueConstraints);

                GridBagConstraints cancelConstraints = new GridBagConstraints();
                cancelConstraints.gridx = 1;
                cancelConstraints.gridy = 3;
                cancelConstraints.anchor = GridBagConstraints.WEST;
                cancelConstraints.insets = new Insets(6, 0, 0, 0);
                rowPanel.add(cancelButton, cancelConstraints);
            }

            private void updateFromSnapshot(@NotNull CommandTaskSnapshot snapshot) {
                this.state = snapshot.state();
                this.sortEpochMillis = resolveSortEpochMillis(snapshot);
                this.taskTypeField.setText(snapshot.taskType().name());
                updateForState(snapshot.state());
            }

            private @NotNull TaskState state() {
                return state;
            }

            private long sortEpochMillis() {
                return sortEpochMillis;
            }

            private @NotNull String taskId() {
                return taskId;
            }

            private void updateForState(@NotNull TaskState state) {
                statusField.setText(state.name());
                cancelButton.setEnabled(state == TaskState.QUEUED);
            }
        }
    }
}
