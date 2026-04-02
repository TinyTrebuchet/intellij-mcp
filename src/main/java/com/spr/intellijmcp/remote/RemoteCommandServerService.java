package com.spr.intellijmcp.remote;

import com.spr.intellijmcp.core.ClassPathLookupResult;
import com.spr.intellijmcp.core.CommandTaskSnapshot;
import com.spr.intellijmcp.core.DecompiledClassResult;
import com.spr.intellijmcp.core.ImplementationLookupResult;
import com.spr.intellijmcp.core.JsonStrings;
import com.spr.intellijmcp.core.LintLookupResult;
import com.spr.intellijmcp.core.ReformatCodeResult;
import com.spr.intellijmcp.core.UsageLookupResult;
import com.spr.intellijmcp.core.facade.IdeApi;
import com.spr.intellijmcp.core.test.CoverageArtifactPaths;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class RemoteCommandServerService implements Disposable {
    private static final Logger LOG = Logger.getInstance(RemoteCommandServerService.class);
    private static final int PORT = 9998;
    private static final int REQUEST_CORE_THREADS = 2;
    private static final int REQUEST_MAX_THREADS = 16;
    private static final int REQUEST_QUEUE_CAPACITY = 256;

    // New v1 contract.
    private static final String V1_BUILD_PATH = "/api/v1/commands/build";
    private static final String V1_REBUILD_PATH = "/api/v1/commands/rebuild";
    private static final String V1_RUN_TASKS_PATH = "/api/v1/commands/tasks/run";
    private static final String V1_RUN_TEST_PATH = "/api/v1/commands/tests/run";
    private static final String V1_RUN_TEST_COVERAGE_PATH = "/api/v1/commands/tests/coverage";
    private static final String V1_REFORMAT_PATH = "/api/v1/commands/reformat";
    private static final String V1_TASKS_PREFIX = "/api/v1/tasks/";
    private static final String V1_CLASSPATHS_PATH = "/api/v1/queries/classpaths";
    private static final String V1_IMPLEMENTATIONS_PATH = "/api/v1/queries/implementations";
    private static final String V1_LINTS_PATH = "/api/v1/queries/lints";
    private static final String V1_USAGES_PATH = "/api/v1/queries/usages";
    private static final String V1_DECOMPILE_PATH = "/api/v1/queries/decompile";
    private static final String V1_PROJECT_IS_RUNNING_PATH = "/api/v1/projects/is-running";

    private final AtomicBoolean started = new AtomicBoolean(false);

    private volatile @Nullable ServerSocket serverSocket;
    private volatile @Nullable ExecutorService requestExecutor;
    private volatile @Nullable Thread acceptThread;

    public synchronized void start() {
        if (started.get()) {
            return;
        }

        try {
            ServerSocket socket = new ServerSocket();
            socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), PORT));
            serverSocket = socket;

            requestExecutor = new ThreadPoolExecutor(
                REQUEST_CORE_THREADS,
                REQUEST_MAX_THREADS,
                60L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(REQUEST_QUEUE_CAPACITY),
                runnable -> {
                    Thread thread = new Thread(runnable, "intellij-mcp-http-request");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.CallerRunsPolicy()
            );

            started.set(true);
            acceptThread = new Thread(this::acceptLoop, "intellij-mcp-http-accept");
            acceptThread.setDaemon(true);
            acceptThread.start();

            LOG.info("Started local command server on http://127.0.0.1:" + PORT);
        } catch (IOException ioException) {
            started.set(false);
            LOG.warn("Unable to start local command server on port " + PORT, ioException);
        }
    }

    @Override
    public synchronized void dispose() {
        started.set(false);

        Thread runningAcceptThread = acceptThread;
        if (runningAcceptThread != null) {
            runningAcceptThread.interrupt();
        }

        ServerSocket socket = serverSocket;
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException closeException) {
                LOG.debug("Failed closing command server socket.", closeException);
            }
        }

        ExecutorService executor = requestExecutor;
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    private void acceptLoop() {
        while (started.get()) {
            ServerSocket socket = serverSocket;
            ExecutorService executor = requestExecutor;
            if (socket == null || executor == null) {
                return;
            }

            try {
                Socket client = socket.accept();
                executor.submit(() -> handleClient(client));
            } catch (IOException ioException) {
                if (!started.get() || socket.isClosed()) {
                    return;
                }
                LOG.warn("Command server accept failed; continuing.", ioException);
            } catch (RuntimeException runtimeException) {
                if (!started.get()) {
                    return;
                }
                LOG.warn("Command server dispatch failed; continuing.", runtimeException);
            }
        }
    }

    private void handleClient(@NotNull Socket socket) {
        try (socket;
             BufferedReader reader = new BufferedReader(
                 new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8)
             );
             OutputStream outputStream = socket.getOutputStream()) {

            String requestLine = reader.readLine();
            if (requestLine == null || requestLine.isBlank()) {
                writeResponse(
                    outputStream,
                    400,
                    "application/json; charset=UTF-8",
                    "{\"error\":\"Malformed request.\"}"
                );
                return;
            }

            HttpRequest request = parseRequestLine(requestLine);
            if (request == null) {
                writeResponse(
                    outputStream,
                    400,
                    "application/json; charset=UTF-8",
                    "{\"error\":\"Malformed request line.\"}"
                );
                return;
            }

            String headerLine;
            while ((headerLine = reader.readLine()) != null && !headerLine.isEmpty()) {
                // Headers are currently ignored for this local control protocol.
            }

            HttpResponse response = dispatch(request);
            writeResponse(outputStream, response.statusCode(), response.contentType(), response.body());
        } catch (IOException ioException) {
            LOG.debug("Request handling failed.", ioException);
        } catch (RuntimeException runtimeException) {
            LOG.warn("Unexpected failure while handling request.", runtimeException);
        }
    }

    private @NotNull HttpResponse dispatch(@NotNull HttpRequest request) {
        URI uri;
        try {
            uri = URI.create("http://localhost" + request.target());
        } catch (IllegalArgumentException badUri) {
            return jsonError(400, "Invalid request target.");
        }

        String rawPath = uri.getRawPath();
        if (rawPath == null || rawPath.isBlank()) {
            return jsonError(404, "Path not found.");
        }

        QueryParams queryParams = parseQuery(uri.getRawQuery());

        if (V1_BUILD_PATH.equals(rawPath)) {
            if (!isMethod(request, "POST", "GET")) {
                return jsonError(405, "Only GET or POST are supported.");
            }
            return handleBuild(queryParams);
        }

        if (V1_REBUILD_PATH.equals(rawPath)) {
            if (!isMethod(request, "POST", "GET")) {
                return jsonError(405, "Only GET or POST are supported.");
            }
            return handleRebuild(queryParams);
        }

        if (V1_RUN_TASKS_PATH.equals(rawPath)) {
            if (!isMethod(request, "POST", "GET")) {
                return jsonError(405, "Only GET or POST are supported.");
            }
            return handleRunTasks(queryParams);
        }

        if (V1_RUN_TEST_PATH.equals(rawPath)) {
            if (!isMethod(request, "POST", "GET")) {
                return jsonError(405, "Only GET or POST are supported.");
            }
            return handleRunTest(queryParams);
        }

        if (V1_RUN_TEST_COVERAGE_PATH.equals(rawPath)) {
            if (!isMethod(request, "POST", "GET")) {
                return jsonError(405, "Only GET or POST are supported.");
            }
            return handleRunTestCoverage(queryParams);
        }

        if (V1_REFORMAT_PATH.equals(rawPath)) {
            if (!isMethod(request, "POST", "GET")) {
                return jsonError(405, "Only GET or POST are supported.");
            }
            return handleReformat(queryParams);
        }

        if (V1_CLASSPATHS_PATH.equals(rawPath)) {
            if (!isMethod(request, "GET", "POST")) {
                return jsonError(405, "Only GET or POST are supported.");
            }
            return handleClassPathLookup(queryParams);
        }

        if (V1_IMPLEMENTATIONS_PATH.equals(rawPath)) {
            if (!isMethod(request, "GET", "POST")) {
                return jsonError(405, "Only GET or POST are supported.");
            }
            return handleImplementationLookup(queryParams);
        }

        if (V1_LINTS_PATH.equals(rawPath)) {
            if (!isMethod(request, "GET", "POST")) {
                return jsonError(405, "Only GET or POST are supported.");
            }
            return handleLints(queryParams);
        }

        if (V1_USAGES_PATH.equals(rawPath)) {
            if (!isMethod(request, "GET", "POST")) {
                return jsonError(405, "Only GET or POST are supported.");
            }
            return handleUsages(queryParams);
        }

        if (V1_DECOMPILE_PATH.equals(rawPath)) {
            if (!isMethod(request, "GET", "POST")) {
                return jsonError(405, "Only GET or POST are supported.");
            }
            return handleDecompile(queryParams);
        }

        if (V1_PROJECT_IS_RUNNING_PATH.equals(rawPath)) {
            if (!isMethod(request, "GET", "POST")) {
                return jsonError(405, "Only GET or POST are supported.");
            }
            return handleProjectIsRunning(queryParams);
        }

        if (rawPath.startsWith(V1_TASKS_PREFIX)) {
            if (!isMethod(request, "GET", "POST")) {
                return jsonError(405, "Only GET or POST are supported.");
            }
            return handleTaskOperations(rawPath, queryParams);
        }

        return jsonError(404, "Path not found.");
    }

    private @NotNull HttpResponse handleBuild(@NotNull QueryParams queryParams) {
        String projectPath = extractRequiredProjectPath(queryParams);
        if (projectPath == null) {
            return jsonError(400, "Missing required projectPath. Use ?projectPath=<absoluteProjectPath>.");
        }
        try {
            CommandTaskSnapshot task = ideApi().submitBuildTaskForProjectSelector(projectPath);
            return jsonResponse(202, task.toJson());
        } catch (NoSuchElementException exception) {
            return jsonError(404, exception.getMessage());
        } catch (IllegalArgumentException exception) {
            return jsonError(400, exception.getMessage());
        } catch (IllegalStateException exception) {
            return jsonError(409, exception.getMessage());
        }
    }

    private @NotNull HttpResponse handleRebuild(@NotNull QueryParams queryParams) {
        String projectPath = extractRequiredProjectPath(queryParams);
        if (projectPath == null) {
            return jsonError(400, "Missing required projectPath. Use ?projectPath=<absoluteProjectPath>.");
        }
        try {
            CommandTaskSnapshot task = ideApi().submitRebuildTaskForProjectSelector(projectPath);
            return jsonResponse(202, task.toJson());
        } catch (NoSuchElementException exception) {
            return jsonError(404, exception.getMessage());
        } catch (IllegalArgumentException exception) {
            return jsonError(400, exception.getMessage());
        } catch (IllegalStateException exception) {
            return jsonError(409, exception.getMessage());
        }
    }

    private @NotNull HttpResponse handleRunTasks(@NotNull QueryParams queryParams) {
        String projectPath = extractRequiredProjectPath(queryParams);
        if (projectPath == null) {
            return jsonError(400, "Missing required projectPath. Use ?projectPath=<absoluteProjectPath>.");
        }
        String tasksExpression = extractGradleTasksExpression(queryParams);
        try {
            CommandTaskSnapshot task = ideApi().submitRunTasksTaskForProjectSelector(projectPath, tasksExpression);
            return jsonResponse(202, task.toJson());
        } catch (NoSuchElementException exception) {
            return jsonError(404, exception.getMessage());
        } catch (IllegalArgumentException exception) {
            return jsonError(400, exception.getMessage());
        } catch (IllegalStateException exception) {
            return jsonError(409, exception.getMessage());
        }
    }

    private @NotNull HttpResponse handleRunTest(@NotNull QueryParams queryParams) {
        String projectPath = extractRequiredProjectPath(queryParams);
        if (projectPath == null) {
            return jsonError(400, "Missing required projectPath. Use ?projectPath=<absoluteProjectPath>.");
        }
        List<String> testTargets = extractRunTestTargets(queryParams);
        if (testTargets.isEmpty()) {
            return jsonError(
                400,
                "Missing test targets. Use /api/v1/commands/tests/run?target=<fqcn[#method]> and repeat target as needed."
            );
        }

        try {
            CommandTaskSnapshot task = ideApi().submitRunTestTaskForProjectSelector(projectPath, testTargets);
            return jsonResponse(202, task.toJson());
        } catch (NoSuchElementException exception) {
            return jsonError(404, exception.getMessage());
        } catch (IllegalStateException exception) {
            return jsonError(409, exception.getMessage());
        } catch (IllegalArgumentException exception) {
            return jsonError(400, exception.getMessage());
        }
    }

    private @NotNull HttpResponse handleRunTestCoverage(@NotNull QueryParams queryParams) {
        String projectPath = extractRequiredProjectPath(queryParams);
        if (projectPath == null) {
            return jsonError(400, "Missing required projectPath. Use ?projectPath=<absoluteProjectPath>.");
        }
        List<String> testTargets = extractRunTestTargets(queryParams);
        if (testTargets.isEmpty()) {
            return jsonError(
                400,
                "Missing test targets. Use /api/v1/commands/tests/coverage?target=<fqcn[#method]>&packages=<csv> and repeat target as needed."
            );
        }

        List<String> packageFilters = extractCoveragePackages(queryParams);
        if (packageFilters.isEmpty()) {
            return jsonError(
                400,
                "Missing packages filter. Use ?packages=com.example.service,com.example.core."
            );
        }

        try {
            CommandTaskSnapshot task = ideApi().submitRunTestCoverageTaskForProjectSelector(
                projectPath,
                testTargets,
                packageFilters
            );
            return jsonResponse(202, task.toJson());
        } catch (NoSuchElementException exception) {
            return jsonError(404, exception.getMessage());
        } catch (IllegalStateException exception) {
            return jsonError(409, exception.getMessage());
        } catch (IllegalArgumentException exception) {
            return jsonError(400, exception.getMessage());
        }
    }

    private @NotNull HttpResponse handleReformat(@NotNull QueryParams queryParams) {
        String projectPath = extractRequiredProjectPath(queryParams);
        if (projectPath == null) {
            return jsonError(400, "Missing required projectPath. Use ?projectPath=<absoluteProjectPath>.");
        }
        String filePath = firstNonBlank(queryParams.first("filePath"), queryParams.first("file"));
        if (filePath == null) {
            return jsonError(400, "Missing filePath. Use ?filePath=<absoluteOrProjectRelativePath>.");
        }
        Integer startLine = parseOptionalPositiveInt(queryParams.first("startLine"));
        Integer endLine = parseOptionalPositiveInt(queryParams.first("endLine"));
        try {
            ReformatCodeResult result = ideApi().reformatCodeForProjectSelector(projectPath, filePath, startLine, endLine);
            return jsonResponse(200, result.toJson());
        } catch (NoSuchElementException exception) {
            return jsonError(404, exception.getMessage());
        } catch (IllegalStateException exception) {
            return jsonError(409, exception.getMessage());
        } catch (IllegalArgumentException exception) {
            return jsonError(400, exception.getMessage());
        }
    }

    private @NotNull HttpResponse handleClassPathLookup(@NotNull QueryParams queryParams) {
        String projectPath = extractRequiredProjectPath(queryParams);
        if (projectPath == null) {
            return jsonError(400, "Missing required projectPath. Use ?projectPath=<absoluteProjectPath>.");
        }
        List<String> fqcns = extractLookupFqcns(queryParams);
        if (fqcns.isEmpty()) {
            return jsonError(
                400,
                "Missing class names. Use ?fqcn=<fqcn> (repeatable) or ?fqcns=<fqcn1,fqcn2>."
            );
        }
        try {
            ClassPathLookupResult result = ideApi().lookupClassPathsForProjectSelector(projectPath, fqcns);
            return jsonResponse(200, result.toJson());
        } catch (NoSuchElementException exception) {
            return jsonError(404, exception.getMessage());
        } catch (IllegalStateException exception) {
            return jsonError(409, exception.getMessage());
        } catch (IllegalArgumentException exception) {
            return jsonError(400, exception.getMessage());
        }
    }

    private @NotNull HttpResponse handleImplementationLookup(@NotNull QueryParams queryParams) {
        String projectPath = extractRequiredProjectPath(queryParams);
        if (projectPath == null) {
            return jsonError(400, "Missing required projectPath. Use ?projectPath=<absoluteProjectPath>.");
        }
        String fqcn = firstNonBlank(
            queryParams.first("fqcn"),
            queryParams.first("name"),
            queryParams.first("class")
        );
        if (fqcn == null) {
            return jsonError(400, "Missing class name. Use ?fqcn=<fullyQualifiedClassName>.");
        }
        try {
            ImplementationLookupResult result = ideApi().findImplementationsForProjectSelector(projectPath, fqcn);
            return jsonResponse(200, result.toJson());
        } catch (NoSuchElementException exception) {
            return jsonError(404, exception.getMessage());
        } catch (IllegalStateException exception) {
            return jsonError(409, exception.getMessage());
        } catch (IllegalArgumentException exception) {
            return jsonError(400, exception.getMessage());
        }
    }

    private @NotNull HttpResponse handleUsages(@NotNull QueryParams queryParams) {
        String projectPath = extractRequiredProjectPath(queryParams);
        if (projectPath == null) {
            return jsonError(400, "Missing required projectPath. Use ?projectPath=<absoluteProjectPath>.");
        }
        String target = buildUsageTargetFromQuery(queryParams, false);
        if (target == null) {
            return jsonError(
                400,
                "Missing usage target. Use ?target=<fqcn> or ?target=<fqcn#method> or ?target=<fqcn#method(paramTypes)>."
            );
        }

        int limit = parseLimitParam(queryParams.first("limit"), 200);
        int offset = parseOffsetParam(queryParams.first("offset"));
        try {
            UsageLookupResult result = ideApi().findUsagesForProjectSelector(projectPath, target, limit, offset);
            return jsonResponse(200, result.toJson());
        } catch (NoSuchElementException exception) {
            return jsonError(404, exception.getMessage());
        } catch (IllegalStateException exception) {
            return jsonError(409, exception.getMessage());
        } catch (IllegalArgumentException exception) {
            return jsonError(400, exception.getMessage());
        }
    }

    private @NotNull HttpResponse handleLints(@NotNull QueryParams queryParams) {
        String projectPath = extractRequiredProjectPath(queryParams);
        if (projectPath == null) {
            return jsonError(400, "Missing required projectPath. Use ?projectPath=<absoluteProjectPath>.");
        }
        List<String> fqcns = extractLookupFqcns(queryParams);
        if (fqcns.isEmpty()) {
            return jsonError(
                400,
                "Missing class names. Use ?fqcn=<fqcn> (repeatable) or ?fqcns=<fqcn1,fqcn2>."
            );
        }
        boolean includeWarnings = parseBooleanParam(queryParams.first("includeWarnings"), false);
        try {
            LintLookupResult result = ideApi().findLintsForProjectSelector(projectPath, fqcns, includeWarnings);
            return jsonResponse(200, result.toJson());
        } catch (NoSuchElementException exception) {
            return jsonError(404, exception.getMessage());
        } catch (IllegalStateException exception) {
            return jsonError(409, exception.getMessage());
        } catch (IllegalArgumentException exception) {
            return jsonError(400, exception.getMessage());
        }
    }

    private @NotNull HttpResponse handleDecompile(@NotNull QueryParams queryParams) {
        String projectPath = extractRequiredProjectPath(queryParams);
        if (projectPath == null) {
            return jsonError(400, "Missing required projectPath. Use ?projectPath=<absoluteProjectPath>.");
        }
        String jarPath = firstNonBlank(queryParams.first("jarPath"), queryParams.first("jar"));
        if (jarPath == null) {
            return jsonError(400, "Missing jarPath. Use ?jarPath=<absoluteJarPath>&fqcn=<fullyQualifiedClassName>.");
        }
        String fqcn = firstNonBlank(queryParams.first("fqcn"), queryParams.first("class"), queryParams.first("name"));
        if (fqcn == null) {
            return jsonError(400, "Missing fqcn. Use ?jarPath=<absoluteJarPath>&fqcn=<fullyQualifiedClassName>.");
        }

        try {
            DecompiledClassResult result = ideApi().decompileJarClassForProjectSelector(projectPath, jarPath, fqcn);
            return jsonResponse(200, result.toJson());
        } catch (NoSuchElementException exception) {
            return jsonError(404, exception.getMessage());
        } catch (IllegalStateException exception) {
            return jsonError(409, exception.getMessage());
        } catch (IllegalArgumentException exception) {
            return jsonError(400, exception.getMessage());
        }
    }

    private @NotNull HttpResponse handleProjectIsRunning(@NotNull QueryParams queryParams) {
        String projectPath = extractRequiredProjectPath(queryParams);
        if (projectPath == null) {
            return jsonError(400, "Missing required projectPath. Use ?projectPath=<absoluteProjectPath>.");
        }

        boolean isRunning = ideApi().isProjectOperableForProjectSelector(projectPath);
        String responseBody =
            "{"
                + "\"projectPath\":" + JsonStrings.nullableString(projectPath) + ","
                + "\"isRunning\":" + isRunning
                + "}";
        return jsonResponse(200, responseBody);
    }

    private @NotNull HttpResponse handleTaskOperations(@NotNull String rawPath, @NotNull QueryParams queryParams) {
        if (rawPath.startsWith(V1_TASKS_PREFIX)) {
            if (rawPath.endsWith("/coverage")) {
                String taskId = decode(rawPath.substring(
                    V1_TASKS_PREFIX.length(),
                    rawPath.length() - "/coverage".length()
                ).trim());
                if (taskId.isEmpty()) {
                    return jsonError(400, "Task id is required.");
                }
                return handleTaskCoverageGet(taskId);
            }
            if (rawPath.endsWith(":cancel")) {
                String taskId = rawPath.substring(V1_TASKS_PREFIX.length(), rawPath.length() - ":cancel".length()).trim();
                if (taskId.isEmpty()) {
                    return jsonError(400, "Task id is required.");
                }
                return handleTaskCancel(taskId);
            }
            String taskId = decode(rawPath.substring(V1_TASKS_PREFIX.length()).trim());
            if (taskId.isEmpty()) {
                return jsonError(400, "Task id is required.");
            }
            return handleTaskGet(taskId, queryParams);
        }
        return jsonError(404, "Path not found.");
    }

    private @NotNull HttpResponse handleTaskCoverageGet(@NotNull String taskId) {
        CommandTaskSnapshot task = ideApi().getTask(taskId);
        if (task == null) {
            return jsonError(404, "Task not found: " + taskId);
        }
        if (!task.state().isTerminal()) {
            return jsonError(409, "Task is not complete yet: " + taskId);
        }

        Path coverageFile = CoverageArtifactPaths.resolveCoverageReportPath(task);
        if (coverageFile == null || !Files.exists(coverageFile)) {
            return jsonError(404, "Coverage report not found for task: " + taskId);
        }

        try {
            String coverageJson = Files.readString(coverageFile, StandardCharsets.UTF_8);
            return jsonResponse(200, coverageJson);
        } catch (IOException ioException) {
            return jsonError(500, "Failed to read coverage report for task: " + taskId);
        }
    }

    private @NotNull HttpResponse handleTaskGet(@NotNull String taskId, @NotNull QueryParams queryParams) {
        long waitMs = parseLongParam(queryParams.first("waitMs"), 0L);
        long pollMs = parseLongParam(queryParams.first("pollMs"), 200L);
        CommandTaskSnapshot task = waitMs > 0L
            ? ideApi().waitForTask(taskId, waitMs, pollMs)
            : ideApi().getTask(taskId);
        if (task == null) {
            return jsonError(404, "Task not found: " + taskId);
        }
        return jsonResponse(200, task.toJson());
    }

    private @NotNull HttpResponse handleTaskCancel(@NotNull String taskId) {
        try {
            CommandTaskSnapshot cancelledTask = ideApi().cancelQueuedTask(taskId);
            return jsonResponse(200, cancelledTask.toJson());
        } catch (IllegalArgumentException notFound) {
            return jsonError(404, notFound.getMessage());
        } catch (IllegalStateException conflict) {
            return jsonError(409, conflict.getMessage());
        }
    }

    private static @NotNull List<String> extractRunTestTargets(@NotNull QueryParams queryParams) {
        LinkedHashSet<String> targets = new LinkedHashSet<>();
        for (String value : queryParams.values("target")) {
            addExplicitTargetValues(targets, value);
        }
        for (String value : queryParams.values("targets")) {
            addExplicitTargetValues(targets, value);
        }
        for (String value : queryParams.values("name")) {
            addExplicitTargetValues(targets, value);
        }

        if (!targets.isEmpty()) {
            return new ArrayList<>(targets);
        }

        LinkedHashSet<String> classNames = new LinkedHashSet<>();
        for (String value : queryParams.values("class")) {
            addLookupValues(classNames, value);
        }
        for (String value : queryParams.values("classes")) {
            addLookupValues(classNames, value);
        }
        if (classNames.isEmpty()) {
            return List.of();
        }

        LinkedHashSet<String> methodNames = new LinkedHashSet<>();
        for (String value : queryParams.values("method")) {
            addLookupValues(methodNames, value);
        }
        for (String value : queryParams.values("methods")) {
            addLookupValues(methodNames, value);
        }

        if (methodNames.isEmpty()) {
            return new ArrayList<>(classNames);
        }

        List<String> combinedTargets = new ArrayList<>();
        for (String className : classNames) {
            if (methodNames.size() == 1) {
                combinedTargets.add(className + "#" + methodNames.iterator().next());
                continue;
            }
            combinedTargets.add(className + "," + String.join(",", methodNames));
        }
        return combinedTargets;
    }

    private static @Nullable String extractGradleTasksExpression(@NotNull QueryParams queryParams) {
        LinkedHashSet<String> tasks = new LinkedHashSet<>();
        for (String value : queryParams.values("task")) {
            addLookupValues(tasks, value);
        }
        for (String value : queryParams.values("tasks")) {
            addLookupValues(tasks, value);
        }
        if (tasks.isEmpty()) {
            return null;
        }
        return String.join(",", tasks);
    }

    private static @Nullable String buildUsageTargetFromQuery(
        @NotNull QueryParams queryParams,
        boolean requireMethodTarget
    ) {
        String target = firstNonBlank(queryParams.first("target"), queryParams.first("name"));
        if (target != null) {
            return target;
        }

        String className = firstNonBlank(queryParams.first("class"), queryParams.first("fqcn"));
        String methodName = firstNonBlank(queryParams.first("method"));
        String params = firstNonBlank(queryParams.first("params"), queryParams.first("signature"));

        if (className == null) {
            return null;
        }
        if (methodName == null) {
            return requireMethodTarget ? null : className;
        }
        if (params == null) {
            return className + "#" + methodName;
        }
        return className + "#" + methodName + "(" + params + ")";
    }

    private static @NotNull List<String> extractLookupFqcns(@NotNull QueryParams queryParams) {
        LinkedHashSet<String> values = new LinkedHashSet<>();
        for (String value : queryParams.values("fqcn")) {
            addLookupValues(values, value);
        }
        for (String value : queryParams.values("fqcns")) {
            addLookupValues(values, value);
        }
        for (String value : queryParams.values("names")) {
            addLookupValues(values, value);
        }
        return new ArrayList<>(values);
    }

    private static @NotNull List<String> extractCoveragePackages(@NotNull QueryParams queryParams) {
        LinkedHashSet<String> values = new LinkedHashSet<>();
        for (String value : queryParams.values("packages")) {
            addCoveragePackageValues(values, value);
        }
        return new ArrayList<>(values);
    }

    private static void addLookupValues(@NotNull LinkedHashSet<String> values, @Nullable String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return;
        }
        String[] parts = rawValue.split("[,\\s]+");
        for (String part : parts) {
            String normalized = part.trim();
            if (!normalized.isEmpty()) {
                values.add(normalized);
            }
        }
    }

    private static void addExplicitTargetValues(@NotNull LinkedHashSet<String> values, @Nullable String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return;
        }
        String normalized = rawValue.trim();
        if (!normalized.isEmpty()) {
            values.add(normalized);
        }
    }

    private static void addCoveragePackageValues(@NotNull LinkedHashSet<String> values, @Nullable String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return;
        }
        String[] parts = rawValue.split("[,\\s]+");
        for (String part : parts) {
            String normalized = part.trim();
            if (normalized.isEmpty()) {
                continue;
            }
            if (normalized.endsWith(".*")) {
                normalized = normalized.substring(0, normalized.length() - 2);
            }
            if (normalized.endsWith(".")) {
                normalized = normalized.substring(0, normalized.length() - 1);
            }
            if (!normalized.isEmpty()) {
                values.add(normalized);
            }
        }
    }

    private static boolean isMethod(@NotNull HttpRequest request, @NotNull String... methods) {
        for (String method : methods) {
            if (method.equals(request.method())) {
                return true;
            }
        }
        return false;
    }

    private static long parseLongParam(@Nullable String rawValue, long defaultValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return defaultValue;
        }
        try {
            return Long.parseLong(rawValue.trim());
        } catch (NumberFormatException ignored) {
            return defaultValue;
        }
    }

    private static int parseLimitParam(@Nullable String rawValue, int defaultValue) {
        long parsed = parseLongParam(rawValue, defaultValue);
        if (parsed <= 0L) {
            return defaultValue;
        }
        if (parsed > Integer.MAX_VALUE) {
            return Integer.MAX_VALUE;
        }
        return (int) parsed;
    }

    private static int parseOffsetParam(@Nullable String rawValue) {
        long parsed = parseLongParam(rawValue, 0L);
        if (parsed <= 0L) {
            return 0;
        }
        if (parsed > Integer.MAX_VALUE) {
            return Integer.MAX_VALUE;
        }
        return (int) parsed;
    }

    private static @Nullable Integer parseOptionalPositiveInt(@Nullable String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return null;
        }
        long parsed = parseLongParam(rawValue, -1L);
        if (parsed <= 0L || parsed > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Line values must be positive integers.");
        }
        return (int) parsed;
    }

    private static boolean parseBooleanParam(@Nullable String rawValue, boolean defaultValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return defaultValue;
        }
        String normalized = rawValue.trim();
        if ("true".equalsIgnoreCase(normalized) || "1".equals(normalized) || "yes".equalsIgnoreCase(normalized)) {
            return true;
        }
        if ("false".equalsIgnoreCase(normalized) || "0".equals(normalized) || "no".equalsIgnoreCase(normalized)) {
            return false;
        }
        return defaultValue;
    }

    private static @Nullable HttpRequest parseRequestLine(@NotNull String requestLine) {
        String[] parts = requestLine.trim().split("\\s+");
        if (parts.length < 2) {
            return null;
        }
        return new HttpRequest(parts[0], parts[1]);
    }

    private static @NotNull HttpResponse jsonResponse(int statusCode, @NotNull String body) {
        return new HttpResponse(statusCode, "application/json; charset=UTF-8", body);
    }

    private static @NotNull HttpResponse jsonError(int statusCode, @NotNull String message) {
        return new HttpResponse(
            statusCode,
            "application/json; charset=UTF-8",
            "{\"error\":\"" + JsonStrings.escape(message) + "\"}"
        );
    }

    private static void writeResponse(
        @NotNull OutputStream outputStream,
        int statusCode,
        @NotNull String contentType,
        @NotNull String body
    ) throws IOException {
        byte[] bodyBytes = body.getBytes(StandardCharsets.UTF_8);
        String responseHeaders =
            "HTTP/1.1 " + statusCode + " " + reasonPhrase(statusCode) + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + bodyBytes.length + "\r\n"
                + "Connection: close\r\n"
                + "\r\n";
        outputStream.write(responseHeaders.getBytes(StandardCharsets.UTF_8));
        outputStream.write(bodyBytes);
        outputStream.flush();
    }

    private static @NotNull String reasonPhrase(int statusCode) {
        return switch (statusCode) {
            case 200 -> "OK";
            case 202 -> "Accepted";
            case 400 -> "Bad Request";
            case 404 -> "Not Found";
            case 405 -> "Method Not Allowed";
            case 409 -> "Conflict";
            case 500 -> "Internal Server Error";
            default -> "Internal Server Error";
        };
    }

    private static @Nullable String firstNonBlank(@Nullable String... values) {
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

    private static @Nullable String extractRequiredProjectPath(@NotNull QueryParams queryParams) {
        return firstNonBlank(queryParams.first("projectPath"), queryParams.first("basePath"));
    }

    private static @NotNull QueryParams parseQuery(@Nullable String rawQuery) {
        QueryParams params = new QueryParams();
        if (rawQuery == null || rawQuery.isBlank()) {
            return params;
        }

        String[] pairs = rawQuery.split("&");
        for (String pair : pairs) {
            if (pair.isBlank()) {
                continue;
            }
            int separator = pair.indexOf('=');
            String rawKey = separator < 0 ? pair : pair.substring(0, separator);
            String rawValue = separator < 0 ? "" : pair.substring(separator + 1);
            params.add(decode(rawKey), decode(rawValue));
        }
        return params;
    }

    private static @NotNull String decode(@NotNull String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    private @NotNull IdeApi ideApi() {
        return ApplicationManager.getApplication().getService(IdeApi.class);
    }

    private record HttpRequest(@NotNull String method, @NotNull String target) {
    }

    private record HttpResponse(int statusCode, @NotNull String contentType, @NotNull String body) {
    }

    private static final class QueryParams {
        private final Map<String, List<String>> valuesByKey = new HashMap<>();

        void add(@NotNull String key, @NotNull String value) {
            valuesByKey.computeIfAbsent(key, unused -> new ArrayList<>()).add(value);
        }

        @Nullable String first(@NotNull String key) {
            List<String> values = valuesByKey.get(key);
            if (values == null || values.isEmpty()) {
                return null;
            }
            return values.get(0);
        }

        @NotNull List<String> values(@NotNull String key) {
            List<String> values = valuesByKey.get(key);
            return values == null ? List.of() : values;
        }
    }
}
