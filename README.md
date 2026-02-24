# IntelliJ MCP Command Plugin

## Purpose

This plugin enables external tools to trigger IntelliJ project actions through a local HTTP interface, while also providing a dedicated right-side IDE panel for manual use.

The primary goals are:

- Reliable, machine-friendly command execution.
- Non-blocking behavior for long-running operations.
- Pollable task status with file-based artifacts.

## Architecture Overview

The system is organized into three high-level layers:

1. **UI Layer (IDE Tool Window)**
   - A right-side panel in IntelliJ with separate sections for:
     - **Project Build**
     - **LSP Tools**
     - **JUnit Test Run**
   - Each action creates an asynchronous task and displays task metadata.

2. **Command API Layer (localhost server)**
   - Starts automatically when the IDE project opens.
   - Listens on `127.0.0.1:9998`.
   - Accepts command requests and returns JSON task snapshots.

3. **Task Orchestration Layer**
   - Executes commands asynchronously.
   - Tracks task lifecycle (`QUEUED`, `RUNNING`, `SUCCEEDED`, `FAILED`, `CANCELLED`).
   - Writes status and output artifacts to disk for external consumption.

## Runtime Behavior

- All command endpoints are **asynchronous**.
- Command submission returns quickly with `202 Accepted` and a task snapshot.
- Clients can poll task state until terminal completion.
- Build/rebuild/test/runTasks operations are tracked consistently through the same task model.
- Only one task runs at a time; additional tasks remain in `QUEUED` until picked.

## Endpoint Reference

Base URL: `http://127.0.0.1:9998`

### 1) Trigger Build

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/commands/build`
- **Behavior:** Submits a build task and returns immediately.
- **Optional query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.

### 2) Trigger Rebuild

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/commands/rebuild`
- **Behavior:** Submits a rebuild task and returns immediately. Rebuild implicitly applies configured dependency fixes (`project.<name>.deps`) before invoking IntelliJ rebuild.
- **Optional query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.

### 3) Trigger Gradle Tasks

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/commands/tasks/run`
- **Behavior:** Submits configured Gradle tasks (from config) using IntelliJ-managed Gradle runner.
- **Optional query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.

### 4) Trigger JUnit Test

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/commands/tests/run`
- **Required query params (one of):**
  - `target=<fullyQualifiedClassName>`
  - `target=<fullyQualifiedClassName#methodName>`
  - `class=<fullyQualifiedClassName>&method=<methodName>`
- **Optional query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.

Notes:
- `target` format supports `ClassName#methodName`.
- If using `#` inside URLs, encode it as `%23`.
- If multiple projects are open and `projectPath`/`basePath` is omitted, submit endpoints return `409 Conflict`.

### 5) Trigger JUnit Test With Coverage

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/commands/tests/coverage`
- **Required query params:**
  - `target=<fullyQualifiedClassName>`
  - `target=<fullyQualifiedClassName#methodName>`
  - `class=<fullyQualifiedClassName>&method=<methodName>`
  - `packages=<commaSeparatedPackagePrefixes>`
- **Optional query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.

Behavior:
- Runs the selected test with IntelliJ coverage executor.
- Applies package filters to IntelliJ native coverage patterns and to exported report filtering.
- Excludes boilerplate methods and trivial field getters/setters from exported line coverage stats.

Example:
`/api/v1/commands/tests/coverage?target=com.example.MyTest%23testMethod&packages=com.example.service,com.example.core`

### 6) Query Task Status

- **Method:** `GET`
- **Path:** `/api/v1/tasks/<taskId>`
- **Optional query params:**
  - `waitMs`: long-poll duration in milliseconds.
  - `pollMs`: polling interval in milliseconds while waiting.

Use this endpoint to implement non-blocking orchestration from MCP clients.

### 7) Fetch Coverage Report For Task

- **Method:** `GET`
- **Path:** `/api/v1/tasks/<taskId>/coverage`

Status codes:
- `200`: report exists and task is complete.
- `404`: task not found, or coverage report was not generated.
- `409`: task exists but is still running/queued.

### 8) Lookup Class Paths (Non-Queued)

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/queries/classpaths`
- **Behavior:** Resolves one or more FQCNs to paths relative to project root.
- **Required query params (one of):**
  - `fqcns=<fqcn1,fqcn2,...>` (comma and/or whitespace separated)
  - `fqcn=<singleFqcn>`
- **Optional query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.

Notes:
- This lookup does **not** create queued tasks.
- If multiple projects are open and `projectPath`/`basePath` is omitted, returns `409 Conflict`.

Example:
`/api/v1/queries/classpaths?fqcns=com.spr.intellijmcp.core.facade.IdeApi,com.example.MissingClass`

### 9) Find Implementations (Non-Queued)

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/queries/implementations`
- **Behavior:** Resolves all implementation/subclass paths for a given FQCN within project scope.
- **Required query params (one of):**
  - `fqcn=<fullyQualifiedClassName>`
  - `name=<fullyQualifiedClassName>`
  - `class=<fullyQualifiedClassName>`
- **Optional query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.

Notes:
- Uses IntelliJ symbol indexes (`ClassInheritorsSearch`) and does **not** create queued tasks.
- If multiple projects are open and `projectPath`/`basePath` is omitted, returns `409 Conflict`.

Example:
`/api/v1/queries/implementations?fqcn=com.spr.intellijmcp.core.facade.IdeApi`

### 10) Find Lints (Non-Queued)

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/queries/lints`
- **Behavior:** Returns IntelliJ lint diagnostics for one or more FQCNs.
- **Required query params (one of):**
  - `fqcns=<fqcn1,fqcn2,...>` (comma and/or whitespace separated)
  - `fqcn=<singleFqcn>`
- **Optional query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.
  - `includeWarnings` (`true`/`false`, default `false`)

Response entries contain:
- `fqcn`
- `relativePath`
- `lints[]` with `severity`, `line`, `column`, `message`
- `statusMessage` (for unresolved classes/files)

### 11) Find Usages (Non-Queued, paginated)

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/queries/usages`
- **Behavior:** Returns usages for class/method symbols with location details.
- **Required query params (one of):**
  - `target=<symbolTarget>`
  - `name=<symbolTarget>`
  - `class=<fqcn>` (or `fqcn=<fqcn>`) with optional `method` and optional `params`/`signature`
- **`target` supported formats:**
  - Class: `com.example.MyType`
  - Method (name only): `com.example.MyType#doWork`
  - Method overload: `com.example.MyType#doWork(java.lang.String,int)`
  - Constructor overload: `com.example.MyType(java.lang.String,java.lang.Object[])`
- **Optional query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.
  - `limit` (default `200`)
  - `offset` (default `0`)

Response entries contain:
- `relativePath`
- `line` (1-based)
- `column` (1-based)

Notes:
- If full parameter list is provided, matching is done against method parameter canonical types.
- If only `class#method` is provided, first matching method is used.
- For `class=<fqcn>&method=<name>`, you can optionally pass `params=<type1,type2,...>` for overload selection.

### 12) Cancel Queued Task

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/tasks/<taskId>:cancel`

Rules:
- Only `QUEUED` tasks can be cancelled.
- `RUNNING` tasks cannot be cancelled.
- Terminal tasks (`SUCCEEDED`, `FAILED`, `CANCELLED`) cannot be cancelled again.

Typical status codes:
- `200`: cancellation accepted and task marked `CANCELLED`.
- `404`: task id not found.
- `409`: task is not cancellable (running or already terminal).

## UI-only Build Config

From the **Project Build** section in the tool window, you can:
- click **Build** to trigger project build
- click **Rebuild** to trigger full rebuild (implicitly applies configured dependency fixes first)
- click **Gradle Tasks** to queue and run predefined Gradle tasks asynchronously

Config file path:
- `~/.config/intellij-mcp/intellij-mcp.properties`

Format:
- `project.<projectName>.deps=<moduleA->moduleB,moduleC->moduleD>`
- `project.<projectName>.tasks=<task1,task2,task3>`

Example:

```properties
project.sprinklr.deps=sprinklr.voicebot.test->sprinklr.core.main,sprinklr.voicebot.test->another.module
project.sprinklr.tasks=clean,test,:app:assemble
```

Notes:
- Build-fix/task rule selection is project-name based and shared across forks with the same project name.
- **Rebuild** implicitly applies `project.<name>.deps` rules before rebuild starts.
- **Gradle Tasks** executes through IntelliJ's managed Gradle runner (shows in Run/Build tool windows).
- Use IntelliJ module-name style only (dot-separated), e.g. `sprinklr.voicebot.test`.
- Gradle path style (e.g. `:voicebot:test`) is not accepted.
- Added dependencies always use IntelliJ `COMPILE` scope (no scope/exported config input for now).
- Existing dependencies are skipped.
- Changes are applied in-memory to IntelliJ project model and can be overwritten by future Gradle sync/import.

## Response Format (Machine-Friendly)

Command submission and task status endpoints return JSON payloads with:

- `taskId`
- `taskType` (`BUILD`, `REBUILD`, `RUN_TEST`, `RUN_TEST_COVERAGE`, or `RUN_TASKS`)
- `state` (`QUEUED`, `RUNNING`, `SUCCEEDED`, `FAILED`, `CANCELLED`)
- `done` (boolean)
- `project`
- `projectPath` (nullable absolute project base path)
- `target` (nullable)
- `statusMessage`
- `createdAt`, `startedAt`, `finishedAt`
- `statusFile`
- `outputFile`

Example shape:

```json
{
  "taskId": "uuid",
  "taskType": "RUN_TEST",
  "state": "RUNNING",
  "done": false,
  "project": "my-project",
  "projectPath": "/Users/me/repos/my-project-fork",
  "target": "com.example.MyTest#method",
  "statusMessage": "Test process started.",
  "createdAt": "2026-02-19T12:00:00Z",
  "startedAt": "2026-02-19T12:00:01Z",
  "finishedAt": null,
  "statusFile": "/tmp/intellij-mcp/<projectName>/tasks/<taskId>.status.json",
  "outputFile": "/tmp/intellij-mcp/<projectName>/tasks/<taskId>.output.log"
}
```

## File Artifacts

For each task, artifact files are produced:

- **Status file**: current task snapshot in JSON.
- **Output file**: append-only operation logs (including test run output stream for test tasks).
- **Coverage file** (`RUN_TEST_COVERAGE` only): `<taskId>.coverage.json` with package-filtered line coverage stats.

These artifacts enable external systems to:

- inspect progress,
- recover state after temporary disconnections,
- and archive execution history.

Coverage report shape (`/api/v1/tasks/<taskId>/coverage`):

```json
{
  "taskId": "uuid",
  "target": "com.example.MyTest#method",
  "generatedAt": "2026-02-20T12:00:00Z",
  "packages": ["com.example.service", "com.example.core"],
  "summary": {
    "fileCount": 12,
    "executableLines": 248,
    "coveredLines": 201,
    "missedLines": 47,
    "coveragePct": 81.05
  },
  "files": [
    {
      "relativePath": "src/main/java/com/example/service/UserService.java",
      "executableLines": 42,
      "coveredLines": 34,
      "missedLinesCount": 8,
      "coveragePct": 80.95,
      "missedLineRanges": [[57, 58], [74, 79], [93, 93]]
    }
  ]
}
```

## UI/UX Summary

The right-side IntelliJ panel is split into separate sections to keep workflows clear:

- **Project Build** section for build operations.
- Includes **Build**, **Rebuild**, and **Gradle Tasks** controls backed by `~/.config/intellij-mcp/intellij-mcp.properties`.
- **JUnit Test Runner** section for targeted test execution.
- **LSP Tools** section with single input/output and 4 actions: **Find Class**, **Find Lints**, **Find Usages**, **Find Impls**.
- **Recent / Running / Queued Tasks** live list, with:
  - task id + status for each task row
  - ordering: terminal tasks first, then running, then queued (time-sorted within each group)
  - terminal retention: up to 2 tasks (`SUCCEEDED`, `FAILED`, `CANCELLED`) using LRU eviction
  - cancel action for `QUEUED` items only

Each section returns task-oriented feedback rather than blocking the UI.

## Operational Notes

- Server binding is localhost-only (`127.0.0.1`) for local tooling scenarios.
- API contract is designed for automation clients that can submit, poll, and read artifacts.
