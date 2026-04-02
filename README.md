# IntelliJ MCP Plugin

An IntelliJ plugin that exposes IDE capabilities (build, test, code intelligence) over a local HTTP API, enabling AI coding agents and external tools to programmatically interact with your IDE.

## Features

- **Project Build & Rebuild** -- trigger incremental builds or full rebuilds, with optional dependency fix-up before rebuild.
- **Gradle Task Runner** -- run configured Gradle tasks through IntelliJ's managed Gradle runner.
- **JUnit Test Execution** -- run individual test classes or methods, with optional code coverage reporting.
- **Code Intelligence Queries** -- resolve class paths, find implementations, find usages, retrieve lint diagnostics, and decompile classes from jar files using IntelliJ's indexes and decompiler.
- **Async Task Model** -- all operations are non-blocking; submit a command, get a task ID, poll for completion.
- **IDE Tool Window** -- a right-side panel with dedicated sections for build, test, and LSP actions, plus a live task list.

## Setup

Run the installer tool:

```bash
bash ai-agent-setup.sh
```

The tool can run end-to-end setup or individual tasks (plugin update, glab setup, Cursor CLI setup, and symlink utilities).

## Usage

Interactive mode (recommended):

```bash
./ai-agent-setup.sh
```

Direct commands:

```bash
./ai-agent-setup.sh plugin
./ai-agent-setup.sh glab
./ai-agent-setup.sh cursor-cli
./ai-agent-setup.sh all
```

Single source of truth helpers:

```bash
# Create Cursor command file + symlink into .agents and .claude
./ai-agent-setup.sh link-artifact --action create --kind command --name my-workflow.md --base-dir /path/to/repo

# Create Cursor rule file (.mdc source) + .md symlink into .agents and .claude
./ai-agent-setup.sh link-artifact --action create --kind rule --name enforce-style.mdc --base-dir /path/to/repo

# Create Cursor rule file (.md source) + .md symlink into .agents and .claude
./ai-agent-setup.sh link-artifact --action create --kind rule --name enforce-style.md --base-dir /path/to/repo

# Create/link AGENTS.md and symlink CLAUDE.md -> AGENTS.md
./ai-agent-setup.sh link-artifact --action create --kind agents --agents-file AGENTS.md --dir /path/to/repo

# Delete command/rule/AGENTS.md and corresponding symlinks
./ai-agent-setup.sh link-artifact --action delete --kind command --name my-workflow.md --base-dir /path/to/repo
./ai-agent-setup.sh link-artifact --action delete --kind rule --name enforce-style.mdc --base-dir /path/to/repo
./ai-agent-setup.sh link-artifact --action delete --kind agents --agents-file AGENTS.md --dir /path/to/repo
```

Rule note: `.cursor/rules` supports both `.md` and `.mdc` source files. `.claude` and `.agents` symlink names are always `.md`.

Note: artifact create/delete operations auto-stage touched files in git when run inside a git repository.

See full CLI help:

```bash
./ai-agent-setup.sh help
```

### Plugin installation without restarting IntelliJ

When prompted, you can skip automatic plugin installation to avoid restarting IntelliJ & needing a full rebuild. Instead, install manually from within the IDE:

**Settings → Plugins → ⚙ → Install Plugin from Disk...** and select the plugin zip path shown by the script.

### Using Cursor with IntelliJ

When prompted during setup, say **yes** to install the Cursor CLI. You can then run `agent` directly from IntelliJ's built-in terminal to get the full Cursor AI agent experience alongside your IDE. For the best workflow, move the IntelliJ terminal panel to the top-right so it sits side-by-side with the editor.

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
