# IntelliJ MCP Plugin

An IntelliJ plugin that exposes IDE capabilities (build, test, code intelligence) over a local HTTP API, enabling AI coding agents and external tools to programmatically interact with your IDE.

## Features

- **Project Build & Rebuild** -- trigger incremental builds or full rebuilds, with optional dependency fix-up before rebuild.
- **Gradle Task Runner** -- run configured Gradle tasks through IntelliJ's managed Gradle runner.
- **JUnit Test Execution** -- run individual test classes or methods, with optional code coverage reporting.
- **Code Intelligence Queries** -- resolve class paths, find implementations, find usages, and retrieve lint diagnostics using IntelliJ's indexes.
- **Async Task Model** -- all operations are non-blocking; submit a command, get a task ID, poll for completion.
- **IDE Tool Window** -- a right-side panel with dedicated sections for build, test, and LSP actions, plus a live task list.

## Setup

Download `setup.sh` from this repository and run:

```bash
bash setup.sh
```

The script will walk you through downloading artifacts, setting up the Python MCP bridge, configuring Cursor, and installing the IntelliJ plugin.

### Plugin installation without restarting IntelliJ

When prompted, you can skip automatic plugin installation to avoid killing running IntelliJ instances. Instead, install manually from within the IDE:

**Settings → Plugins → ⚙ → Install Plugin from Disk...** and select the plugin zip path shown by the script.

### Using Cursor with IntelliJ

When prompted during setup, say **yes** to install the Cursor CLI. This gives you `cursor` and `agent` commands in your terminal. You can run `agent` directly from IntelliJ's built-in terminal to get the full Cursor AI agent experience alongside your IDE. For the best workflow, move the IntelliJ terminal panel to the top-right so it sits side-by-side with the editor.

## Development

After cloning, the Gradle wrapper jar must be fetched (it cannot be committed due to GitLab push rules):

```bash
./gradle/wrapper/bootstrap.sh
```

Then build as usual:

```bash
./gradlew buildPlugin
```

## How It Works

The plugin starts a lightweight HTTP server on `127.0.0.1:9998` when a project is opened. All command endpoints are asynchronous -- submission returns `202 Accepted` with a task snapshot, and clients poll task status until completion. Only one task runs at a time; additional tasks remain queued.

Task lifecycle: `QUEUED` -> `RUNNING` -> `SUCCEEDED` | `FAILED` | `CANCELLED`

For full endpoint documentation, request/response schemas, and examples, see [API Reference](API.md).

## Build Configuration

Config file: `~/.config/intellij-mcp/intellij-mcp.properties`

Format:

```properties
project.<projectName>.deps=<moduleA->moduleB,moduleC->moduleD>
project.<projectName>.tasks=<task1 task2 task3>
```

Current example:

```properties
project.sprinklr.deps=sprinklr.voicebot.test->sprinklr.core.main,sprinklr.standalone.standalone-redis-monitor.test->sprinklr.core.main
project.sprinklr.tasks=:tokenizer:tokenizer-client:generateProto :microservice:ms-base:generateProto :microservice:dynamic-image-template-ms:generateProto :voice:generateProto :voice:voice-client:generateProto :intuition:intuition-ms-client:generateProto
```

Notes:
- **Rebuild** implicitly applies `project.<name>.deps` rules before rebuild starts.
- **Gradle Tasks** executes through IntelliJ's managed Gradle runner (shows in Run/Build tool windows).
- Dependency module names use IntelliJ dot-separated style (e.g. `sprinklr.voicebot.test`), not Gradle path style.
- Added dependencies use IntelliJ `COMPILE` scope.
- Changes are applied in-memory and can be overwritten by a future Gradle sync.

## IDE Panel

The right-side tool window has separate sections:

| Section | Controls |
|---|---|
| **Project Build** | Build, Rebuild, Gradle Tasks |
| **JUnit Test Runner** | Run test by FQCN or FQCN#method |
| **LSP Tools** | Find Class, Find Lints, Find Usages, Find Impls |
| **Task List** | Live view of running, queued, and recent tasks with cancel support |
