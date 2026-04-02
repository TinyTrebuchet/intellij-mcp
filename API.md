# API Reference

Base URL: `http://127.0.0.1:9998`

## Endpoint Reference

### 1) Trigger Build

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/commands/build`
- **Behavior:** Submits a build task and returns immediately.
- **Required query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.

### 2) Trigger Rebuild

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/commands/rebuild`
- **Behavior:** Submits a rebuild task and returns immediately. Rebuild implicitly applies configured dependency fixes (`project.<name>.deps`) before invoking IntelliJ rebuild.
- **Required query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.

### 3) Trigger Gradle Tasks

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/commands/tasks/run`
- **Behavior:** Submits Gradle tasks using IntelliJ-managed Gradle runner.
- **Required query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.
- **Optional query params:**
  - `task=<taskName>` (repeatable) or `tasks=<task1,task2,...>`

Notes:
- If no `task`/`tasks` is provided, tasks are read from `.properties` config as before.

### 4) Trigger JUnit Test

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/commands/tests/run`
- **Required query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.
  - At least one test target, using any of:
  - `target=<fullyQualifiedClassName>`
  - `target=<fullyQualifiedClassName#methodName>`
  - `target=<fullyQualifiedClassName,method1,method2,...>`
  - Repeat `target` to run across multiple classes/method groups
  - `class=<fullyQualifiedClassName>&method=<methodName>`
  - `class=<fullyQualifiedClassName>&methods=<method1,method2,...>`
  - `class=<fullyQualifiedClassName>&method=<method1>&method=<method2>` (repeatable)

Notes:
- `target` format supports `ClassName#methodName`.
- `target` also supports grouped methods from same class: `ClassName,method1,method2`.
- Multiple `target` params can span multiple classes in a single run configuration.
- If using `#` inside URLs, encode it as `%23`.

### 5) Trigger JUnit Test With Coverage

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/commands/tests/coverage`
- **Required query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.
  - `packages=<commaSeparatedPackagePrefixes>`
  - At least one test target, using any of:
  - `target=<fullyQualifiedClassName>`
  - `target=<fullyQualifiedClassName#methodName>`
  - `target=<fullyQualifiedClassName,method1,method2,...>`
  - Repeat `target` to run across multiple classes/method groups
  - `class=<fullyQualifiedClassName>&method=<methodName>`
  - `class=<fullyQualifiedClassName>&methods=<method1,method2,...>`
  - `class=<fullyQualifiedClassName>&method=<method1>&method=<method2>` (repeatable)

Behavior:
- Runs the selected tests with IntelliJ coverage executor.
- Applies package filters to IntelliJ native coverage patterns and to exported report filtering.
- Excludes boilerplate methods and trivial field getters/setters from exported line coverage stats.

Example:
`/api/v1/commands/tests/coverage?target=com.example.FooTest%23testA&target=com.example.BarTest&packages=com.example.service,com.example.core`

### 6) Reformat Code

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/commands/reformat`
- **Behavior:** Runs IntelliJ Reformat Code on a file or a specific 1-based line range.
- **Required query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.
  - `filePath` (or `file`): absolute path or project-relative path to the file.
- **Optional query params:**
  - `startLine`
  - `endLine`

Response fields:
- `filePath`
- `relativePath`
- `startLine`
- `endLine`
- `reformatted`
- `statusMessage`

Example:
`/api/v1/commands/reformat?projectPath=/Users/me/repos/app&filePath=src/main/java/com/example/Foo.java&startLine=10&endLine=40`

### 7) Query Task Status

- **Method:** `GET`
- **Path:** `/api/v1/tasks/<taskId>`
- **Optional query params:**
  - `waitMs`: long-poll duration in milliseconds.
  - `pollMs`: polling interval in milliseconds while waiting.

Use this endpoint to implement non-blocking orchestration from MCP clients.

### 8) Fetch Coverage Report For Task

- **Method:** `GET`
- **Path:** `/api/v1/tasks/<taskId>/coverage`

Status codes:
- `200`: report exists and task is complete.
- `404`: task not found, or coverage report was not generated.
- `409`: task exists but is still running/queued.

### 9) Lookup Class Paths (Non-Queued)

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/queries/classpaths`
- **Behavior:** Resolves one or more FQCNs to paths relative to project root.
- **Required query params (one of):**
  - `fqcns=<fqcn1,fqcn2,...>` (comma and/or whitespace separated)
  - `fqcn=<singleFqcn>`
- **Required query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.

Notes:
- This lookup does **not** create queued tasks.

Example:
`/api/v1/queries/classpaths?fqcns=com.spr.intellijmcp.core.facade.IdeApi,com.example.MissingClass`

### 10) Find Implementations (Non-Queued)

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/queries/implementations`
- **Behavior:** Resolves all implementation/subclass paths for a given FQCN within project scope.
- **Required query params (one of):**
  - `fqcn=<fullyQualifiedClassName>`
  - `name=<fullyQualifiedClassName>`
  - `class=<fullyQualifiedClassName>`
- **Required query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.

Notes:
- Uses IntelliJ symbol indexes (`ClassInheritorsSearch`) and does **not** create queued tasks.

Example:
`/api/v1/queries/implementations?fqcn=com.spr.intellijmcp.core.facade.IdeApi`

### 11) Find Lints (Non-Queued)

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/queries/lints`
- **Behavior:** Returns IntelliJ lint diagnostics for one or more FQCNs.
- **Required query params (one of):**
  - `fqcns=<fqcn1,fqcn2,...>` (comma and/or whitespace separated)
  - `fqcn=<singleFqcn>`
- **Required query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.
- **Optional query params:**
  - `includeWarnings` (`true`/`false`, default `false`)

Response entries contain:
- `fqcn`
- `relativePath`
- `lints[]` with `severity`, `line`, `column`, `message`
- `statusMessage` (for unresolved classes/files)

### 12) Find Usages (Non-Queued, paginated)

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
- **Required query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.
- **Optional query params:**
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

### 13) Check Project Operability (Remote MCPs)

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/projects/is-running`
- **Behavior:** Checks whether the given project path is currently operable by a running IntelliJ instance.
- **Required query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.

Response:
- `projectPath`: normalized input path.
- `isRunning`: `true` when an open, non-disposed IntelliJ project matches the path; otherwise `false`.

Example:
`/api/v1/projects/is-running?projectPath=/Users/me/repos/my-project`

### 14) Decompile Class From Jar

- **Method:** `GET` or `POST`
- **Path:** `/api/v1/queries/decompile`
- **Behavior:** Returns IntelliJ source text or decompiled text for a class located in the given jar.
- **Required query params:**
  - `projectPath` (or `basePath`): absolute IntelliJ project base path.
  - `jarPath` (or `jar`): absolute path to the jar file.
  - `fqcn` (or `class`/`name`): fully-qualified class name.

Response fields:
- `jarPath`
- `fqcn`
- `entryPath`
- `contentOrigin` (`SOURCE` or `DECOMPILED`)
- `content`
- `statusMessage`

Example:
`/api/v1/queries/decompile?projectPath=/Users/me/repos/app&jarPath=/Users/me/.gradle/caches/modules-2/files-2.1/com.google.guava/guava/33.2.1-jre/guava-33.2.1-jre.jar&fqcn=com.google.common.collect.ImmutableList`

### 15) Cancel Queued Task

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

---

## Response Format

Command submission and task status endpoints return JSON payloads with:

- `taskId`
- `taskType` (`BUILD`, `REBUILD`, `RUN_TEST`, `RUN_TEST_COVERAGE`, or `RUN_TASKS`)
- `state` (`QUEUED`, `RUNNING`, `SUCCEEDED`, `FAILED`, `CANCELLED`)
- `done` (boolean)
- `project`
- `projectPath` (absolute project base path)
- `target` (nullable)
- `statusMessage`
- `createdAt`, `startedAt`, `finishedAt`
- `statusFile`
- `outputFile`

Example:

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
