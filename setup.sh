#!/usr/bin/env bash
set -euo pipefail

RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
BOLD='\033[1m'
NC='\033[0m'

SCRIPT_NAME="$(basename "$0")"
INSTALL_DIR="$HOME/.local/share/intellij-mcp"
CONFIG_DIR="$HOME/.config/intellij-mcp"
CURSOR_MCP_JSON="$HOME/.cursor/mcp.json"
NEXUS_URL="https://nqa-nexus.sprinklr.com/nexus/repository/spr-internal-files/intellij-mcp/intellij-mcp-artifacts.zip"
ARTIFACT_ZIP="intellij-mcp-artifacts.zip"
ARTIFACT_DIR="intellij-mcp-artifacts"
VENV_NAME="intellijmcp"
JETBRAINS_SUPPORT_DIR="$HOME/Library/Application Support/JetBrains"
PYTHON_CMD=""
PYTHON_BIN=""
SERVER_SCRIPT=""
PLUGIN_ZIP=""

info()  { printf "${BLUE}[INFO]${NC}  %s\n" "$*"; }
ok()    { printf "${GREEN}  ✔${NC}   %s\n" "$*"; }
warn()  { printf "${YELLOW}[WARN]${NC}  %s\n" "$*"; }
err()   { printf "${RED}[ERR]${NC}   %s\n" "$*"; }
step()  { printf "\n${BOLD}── %s ──${NC}\n" "$*"; }

print_banner() {
    echo ""
    echo -e "${BOLD}IntelliJ MCP Tool${NC}"
    echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
    echo "This tool can:"
    echo "  1) Install/Update IntelliJ MCP plugin (steps 1, 2, 5)"
    echo "  2) Install MCPs"
    echo "  3) Reinstall MCPs"
    echo "  4) Setup glab"
    echo "  5) Setup cursor cli"
    echo "  6) Rerun entire setup (all)"
    echo "  7) Create Cursor command/rule + symlinks"
    echo "  8) Link CLAUDE.md -> AGENTS.md in a directory"
    echo ""
}

usage() {
    cat <<EOF
Usage:
  $SCRIPT_NAME                         # interactive menu
  $SCRIPT_NAME menu
  $SCRIPT_NAME plugin
  $SCRIPT_NAME mcps [--reinstall]
  $SCRIPT_NAME cursor-cli
  $SCRIPT_NAME glab
  $SCRIPT_NAME all
  $SCRIPT_NAME link-cursor --kind command|rule --name <filename> [--base-dir <dir>]
  $SCRIPT_NAME link-claude --agents-file <filename> --dir <directory>
  $SCRIPT_NAME help
EOF
}

require_cmd() {
    local cmd="$1"
    local hint="${2:-}"
    if ! command -v "$cmd" >/dev/null 2>&1; then
        err "$cmd is required but not found."
        [[ -n "$hint" ]] && echo "  $hint"
        exit 1
    fi
}

confirm_prompt() {
    local prompt="$1"
    local reply
    read -r -p "$prompt [y/N]: " reply
    [[ "$reply" =~ ^[Yy]$ ]]
}

ensure_common_prereqs() {
    require_cmd curl "Install via: brew install curl"
    require_cmd unzip "Install via: brew install unzip"
    require_cmd jq "Install via: brew install jq"
}

ensure_brew() {
    require_cmd brew "Install Homebrew first: https://brew.sh"
}

resolve_python() {
    local min_minor=10
    local candidate=""
    local py_minor=0

    for candidate in python3 python3.13 python3.12 python3.11 python3.10; do
        if command -v "$candidate" >/dev/null 2>&1; then
            py_minor=$("$candidate" -c 'import sys; print(sys.version_info.minor)' 2>/dev/null || echo 0)
            if [[ "$py_minor" -ge "$min_minor" ]]; then
                PYTHON_CMD="$candidate"
                break
            fi
        fi
    done

    if [[ -z "$PYTHON_CMD" ]]; then
        warn "Python 3.10+ is required but no suitable version was found."
        if confirm_prompt "Install Python 3.10 via Homebrew?"; then
            ensure_brew
            info "Running: brew install python@3.10"
            brew install python@3.10
            PYTHON_CMD="$(brew --prefix python@3.10)/bin/python3.10"
        else
            err "Cannot proceed without Python 3.10+."
            exit 1
        fi
    fi

    if ! "$PYTHON_CMD" --version >/dev/null 2>&1; then
        err "Resolved Python command is not executable: $PYTHON_CMD"
        exit 1
    fi
    ok "Using $("$PYTHON_CMD" --version 2>&1) ($PYTHON_CMD)"
}

prepare_install_dir() {
    mkdir -p "$INSTALL_DIR"
    cd "$INSTALL_DIR"
    info "Install directory: $INSTALL_DIR"
}

download_artifacts() {
    local nexus_user="${NEXUS_USER:-repouser}"
    local nexus_pass="${NEXUS_PASS:-5fPtTY7OAaUd}"
    local http_code

    step "Download artifacts from Nexus"
    rm -rf "$ARTIFACT_DIR" "$ARTIFACT_ZIP"

    info "Downloading $ARTIFACT_ZIP ..."
    http_code=$(curl -s -w "%{http_code}" \
        -u "${nexus_user}:${nexus_pass}" \
        -o "$ARTIFACT_ZIP" \
        "$NEXUS_URL")

    if [[ "$http_code" == "401" ]]; then
        rm -f "$ARTIFACT_ZIP"
        err "Authentication failed (HTTP 401). Set NEXUS_USER/NEXUS_PASS if needed."
        exit 1
    fi
    if [[ "$http_code" -lt 200 || "$http_code" -ge 300 ]]; then
        rm -f "$ARTIFACT_ZIP"
        err "Download failed (HTTP $http_code)."
        exit 1
    fi
    ok "Downloaded successfully."
}

extract_artifacts_and_copy_config() {
    step "Extract artifacts and copy configuration"
    rm -rf "$ARTIFACT_DIR"
    unzip -qo "$ARTIFACT_ZIP"
    ok "Extracted -> $INSTALL_DIR/$ARTIFACT_DIR/"

    mkdir -p "$CONFIG_DIR"
    if [[ ! -f "$ARTIFACT_DIR/intellij-mcp.properties" ]]; then
        err "Missing file: $ARTIFACT_DIR/intellij-mcp.properties"
        exit 1
    fi
    cp "$ARTIFACT_DIR/intellij-mcp.properties" "$CONFIG_DIR/"
    ok "intellij-mcp.properties -> $CONFIG_DIR/"
}

ensure_artifacts_for_mcps() {
    prepare_install_dir
    if [[ ! -f "$INSTALL_DIR/$ARTIFACT_DIR/intellij_mcp_server.py" ]]; then
        info "Artifacts are not available locally. Downloading fresh copy."
        download_artifacts
        extract_artifacts_and_copy_config
    else
        info "Using existing artifacts at $INSTALL_DIR/$ARTIFACT_DIR"
    fi
}

find_plugin_zip() {
    local f=""
    PLUGIN_ZIP=""
    for f in "$INSTALL_DIR/$ARTIFACT_DIR"/intellij-mcp-*.zip; do
        if [[ -f "$f" ]]; then
            PLUGIN_ZIP="$f"
            break
        fi
    done

    if [[ -z "$PLUGIN_ZIP" ]]; then
        err "No plugin zip (intellij-mcp-*.zip) found in $ARTIFACT_DIR."
        exit 1
    fi
}

show_plugin_instructions() {
    local plugin_dir=""
    local existing_paths=()
    local ide_versions=()
    local ide_versions_csv=""

    for plugin_dir in "$JETBRAINS_SUPPORT_DIR"/*/plugins/intellij-mcp; do
        if [[ -d "$plugin_dir" ]]; then
            existing_paths+=("$plugin_dir")
            ide_versions+=("$(basename "$(dirname "$(dirname "$plugin_dir")")")")
        fi
    done

    if [[ ${#existing_paths[@]} -gt 0 ]]; then
        ide_versions_csv=$(
            printf '%s\n' "${ide_versions[@]}" \
                | sort -u \
                | tr '\n' ',' \
                | sed 's/,$//' \
                | sed 's/,/, /g'
        )
        warn "Existing IntelliJ MCP plugin installation detected: $ide_versions_csv"
        echo "To apply updates, reinstall the plugin from IntelliJ settings."
    fi

    echo ""
    echo "Install plugin from disk:"
    echo "  IntelliJ -> Settings -> Plugins -> ⚙ -> Install Plugin from Disk..."
    echo "  Press Shift+Cmd+G and paste:"
    printf "  ${BLUE}%s${NC}\n" "$PLUGIN_ZIP"
}

task_plugin_install() {
    step "Task: Install/Update IntelliJ MCP plugin"
    ensure_common_prereqs
    prepare_install_dir
    download_artifacts
    extract_artifacts_and_copy_config
    find_plugin_zip
    show_plugin_instructions
}

create_or_update_venv() {
    local reinstall="${1:-0}"

    resolve_python
    prepare_install_dir

    if [[ "$reinstall" -eq 1 && -d "$VENV_NAME" ]]; then
        warn "Reinstall requested. Removing existing venv: $INSTALL_DIR/$VENV_NAME"
        rm -rf "$VENV_NAME"
    fi

    if [[ ! -x "$VENV_NAME/bin/python3" ]]; then
        step "Create Python virtual environment"
        "$PYTHON_CMD" -m venv "$VENV_NAME"
        ok "Venv created at $INSTALL_DIR/$VENV_NAME"
    else
        info "Using existing venv at $INSTALL_DIR/$VENV_NAME"
    fi

    step "Install/update Python dependencies"
    "$VENV_NAME/bin/pip" install --upgrade pip >/dev/null
    "$VENV_NAME/bin/pip" install --upgrade mcp >/dev/null
    ok "mcp package is ready."

    PYTHON_BIN="$INSTALL_DIR/$VENV_NAME/bin/python3"
}

install_cursor_mcp_json() {
    local new_entry=""
    local atlassian_entry=""
    local atlassian_url="https://mcp.atlassian.com/v1/mcp"

    step "Configure Cursor MCP entries"

    mkdir -p "$(dirname "$CURSOR_MCP_JSON")"
    if [[ ! -f "$CURSOR_MCP_JSON" ]]; then
        echo '{}' > "$CURSOR_MCP_JSON"
    fi

    new_entry=$(jq -n \
        --arg cmd "$PYTHON_BIN" \
        --arg script "$SERVER_SCRIPT" \
        '{command: $cmd, args: [$script]}')

    atlassian_entry=$(jq -n --arg url "$atlassian_url" '{url: $url, headers: {}}')

    jq --argjson entry "$new_entry" \
        --argjson atlassian "$atlassian_entry" \
        '.mcpServers = (.mcpServers // {})
         | .mcpServers.IntelliJMCP = $entry
         | .mcpServers.Atlassian = $atlassian' \
        "$CURSOR_MCP_JSON" > "${CURSOR_MCP_JSON}.tmp"
    mv "${CURSOR_MCP_JSON}.tmp" "$CURSOR_MCP_JSON"

    ok "Cursor MCP updated: IntelliJMCP + Atlassian"
}

append_codex_rule_discovery() {
    local codex_agents_file="$HOME/.codex/AGENTS.md"
    local marker="## Rule Discovery"
    local block

    if [[ ! -d "$HOME/.codex" ]]; then
        return
    fi

    block=$(cat <<'EOF'
## Rule Discovery

For every task, check if the current repository contains a `.cursor/rules/` directory.
If it exists, read all `.md` and `.mdc` files in that directory before proceeding.

Apply each rule file as follows:

- If the file has `alwaysApply: true` in its frontmatter, apply it unconditionally for the duration of the task
- If the file has a `globs` field, apply it only when working on files matching that pattern
- If the file has `alwaysApply: false` or no `alwaysApply` field, apply it when the task description or context matches the rule's `description` field

## Invocation

If the user's request matches a rule's `description`, follow that rule's instructions as the procedure for the task.
Rules may contain step-by-step workflows; execute them fully unless told otherwise.
EOF
)

    if [[ ! -f "$codex_agents_file" ]]; then
        printf "%s\n" "# Agent Rules" > "$codex_agents_file"
    fi

    if ! grep -q "$marker" "$codex_agents_file"; then
        printf "\n%s\n" "$block" >> "$codex_agents_file"
        ok "Configured Rule Discovery for codex in $codex_agents_file"
    fi
}

configure_codex_mcp() {
    local atlassian_url="https://mcp.atlassian.com/v1/mcp"

    if ! command -v codex >/dev/null 2>&1; then
        warn "codex CLI not found. Skipping codex MCP setup."
        return
    fi

    step "Configure codex MCP entries"

    if codex mcp get IntelliJMCP >/dev/null 2>&1; then
        info "codex MCP already has IntelliJMCP configured."
    else
        if codex mcp add IntelliJMCP -- "$PYTHON_BIN" "$SERVER_SCRIPT" >/dev/null 2>&1; then
            ok "codex MCP configured: IntelliJMCP"
        else
            warn "Failed to add IntelliJMCP to codex MCP."
        fi
    fi

    if codex mcp get Atlassian >/dev/null 2>&1; then
        info "codex MCP already has Atlassian configured."
    else
        if codex mcp add Atlassian --url "$atlassian_url" >/dev/null 2>&1; then
            ok "codex MCP configured: Atlassian"
        else
            warn "Failed to add Atlassian to codex MCP."
        fi
    fi
}

configure_claude_mcp() {
    local atlassian_url="https://mcp.atlassian.com/v1/mcp"

    if ! command -v claude >/dev/null 2>&1; then
        warn "claude CLI not found. Skipping claude MCP setup."
        return
    fi

    step "Configure claude MCP entries"

    if claude mcp get IntelliJMCP >/dev/null 2>&1; then
        info "claude MCP already has IntelliJMCP configured."
    else
        if claude mcp add --transport stdio IntelliJMCP -- "$PYTHON_BIN" "$SERVER_SCRIPT" >/dev/null 2>&1; then
            ok "claude MCP configured: IntelliJMCP"
        else
            warn "Failed to add IntelliJMCP to claude MCP."
        fi
    fi

    if claude mcp get Atlassian >/dev/null 2>&1; then
        info "claude MCP already has Atlassian configured."
    else
        if claude mcp add --transport http Atlassian "$atlassian_url" >/dev/null 2>&1; then
            ok "claude MCP configured: Atlassian"
        else
            warn "Failed to add Atlassian to claude MCP."
        fi
    fi
}

task_mcps() {
    local reinstall="${1:-0}"

    step "Task: Install/Reinstall MCPs"
    ensure_common_prereqs
    ensure_artifacts_for_mcps
    create_or_update_venv "$reinstall"

    SERVER_SCRIPT="$INSTALL_DIR/$ARTIFACT_DIR/intellij_mcp_server.py"
    if [[ ! -f "$SERVER_SCRIPT" ]]; then
        err "Server script not found: $SERVER_SCRIPT"
        exit 1
    fi

    install_cursor_mcp_json
    append_codex_rule_discovery
    configure_codex_mcp
    configure_claude_mcp

    echo ""
    echo "MCP summary:"
    echo "  MCP server : $SERVER_SCRIPT"
    echo "  Python     : $PYTHON_BIN"
    echo "  Config     : $CONFIG_DIR/intellij-mcp.properties"
    echo "  Cursor MCP : $CURSOR_MCP_JSON"
}

task_setup_cursor_cli() {
    local rcfile=""
    local path_line='export PATH="$HOME/.local/bin:$PATH"'
    local path_modified=0

    step "Task: Setup cursor cli"
    require_cmd curl "Install via: brew install curl"

    if command -v cursor >/dev/null 2>&1; then
        info "cursor CLI already installed."
        return
    fi

    info "Running Cursor CLI installer..."
    curl https://cursor.com/install -fsS | bash

    for rcfile in "$HOME/.zshrc" "$HOME/.bashrc"; do
        [[ -f "$rcfile" ]] || continue
        if ! grep -qF '.local/bin' "$rcfile"; then
            echo "" >> "$rcfile"
            echo "$path_line" >> "$rcfile"
            ok "Added ~/.local/bin to PATH in $(basename "$rcfile")"
            path_modified=1
        fi
    done

    ok "cursor CLI installed."
    if [[ "$path_modified" -eq 1 ]]; then
        warn "Open a new terminal session for PATH changes to take effect."
    fi
}

task_setup_glab() {
    local glab_token=""

    step "Task: Setup glab"

    if ! command -v glab >/dev/null 2>&1; then
        ensure_brew
        info "Running: brew install glab"
        brew install glab
    else
        info "glab is already installed."
    fi

    echo ""
    echo "Create a GitLab token with scopes: api + write_repository"
    read -r -s -p "Paste GitLab token (leave blank to skip auth): " glab_token
    echo ""

    if [[ -z "$glab_token" ]]; then
        warn "No token provided; skipping glab authentication."
        return
    fi

    glab config set client_id "$(hostname)" -g --host prod-gitlab.sprinklr.com
    if printf '%s\n' "$glab_token" | glab auth login --hostname prod-gitlab.sprinklr.com --token; then
        ok "glab authentication complete."
    else
        warn "glab authentication failed. Check VPN and token scopes."
    fi
}

ensure_symlink() {
    local source_path="$1"
    local target_path="$2"

    mkdir -p "$(dirname "$target_path")"

    if [[ -L "$target_path" ]]; then
        local current_target=""
        current_target="$(readlink "$target_path" || true)"
        if [[ "$current_target" == "$source_path" ]]; then
            ok "Symlink already present: $target_path -> $source_path"
            return
        fi
        warn "Symlink exists with different target: $target_path -> $current_target"
        if ! confirm_prompt "Replace it"; then
            warn "Skipped: $target_path"
            return
        fi
        rm -f "$target_path"
    elif [[ -e "$target_path" ]]; then
        warn "Path exists and is not a symlink: $target_path"
        if ! confirm_prompt "Replace it with a symlink"; then
            warn "Skipped: $target_path"
            return
        fi
        rm -rf "$target_path"
    fi

    ln -s "$source_path" "$target_path"
    ok "Linked: $target_path -> $source_path"
}

build_cursor_template() {
    local kind="$1"
    local title="$2"

    if [[ "$kind" == "command" ]]; then
        cat <<EOF
# $title

Describe what this command should do.
EOF
        return
    fi

    cat <<EOF
---
description: Add a clear rule description.
alwaysApply: false
---

# $title

Describe how and when this rule should be applied.
EOF
}

resolve_agents_dir() {
    local base_dir="$1"
    if [[ -d "$base_dir/.agents/skill" && ! -d "$base_dir/.agents/skills" ]]; then
        echo "$base_dir/.agents/skill"
    else
        echo "$base_dir/.agents/skills"
    fi
}

task_link_cursor_artifact() {
    local kind="$1"
    local filename="$2"
    local base_dir="${3:-$PWD}"
    local ext=""
    local source_dir=""
    local source_path=""
    local claude_path=""
    local agents_dir=""
    local agents_path=""
    local title=""

    if [[ "$kind" != "command" && "$kind" != "rule" ]]; then
        err "Invalid kind: $kind (expected command|rule)"
        exit 1
    fi

    base_dir="$(cd "$base_dir" && pwd)"
    filename="$(basename "$filename")"
    if [[ "$filename" != *.* ]]; then
        if [[ "$kind" == "command" ]]; then
            ext=".md"
        else
            ext=".mdc"
        fi
        filename="${filename}${ext}"
    fi

    if [[ "$kind" == "command" ]]; then
        source_dir="$base_dir/.cursor/commands"
        claude_path="$base_dir/.claude/commands/$filename"
    else
        source_dir="$base_dir/.cursor/rules"
        claude_path="$base_dir/.claude/rules/$filename"
    fi

    source_path="$source_dir/$filename"
    agents_dir="$(resolve_agents_dir "$base_dir")"
    agents_path="$agents_dir/$filename"
    title="${filename%.*}"

    step "Task: Create single source of truth for Cursor $kind"
    mkdir -p "$source_dir"
    if [[ ! -f "$source_path" ]]; then
        build_cursor_template "$kind" "$title" > "$source_path"
        ok "Created source file: $source_path"
    else
        info "Source file already exists: $source_path"
    fi

    ensure_symlink "$source_path" "$agents_path"
    ensure_symlink "$source_path" "$claude_path"

    echo ""
    echo "Source of truth:"
    echo "  $source_path"
}

task_link_claude_to_agents() {
    local agents_file="$1"
    local target_dir="$2"
    local agents_path=""
    local claude_path=""

    target_dir="$(cd "$target_dir" && pwd)"
    agents_path="$target_dir/$agents_file"
    claude_path="$target_dir/CLAUDE.md"

    step "Task: Link CLAUDE.md to AGENTS.md"
    mkdir -p "$target_dir"

    if [[ ! -f "$agents_path" ]]; then
        printf "# Agent Rules\n" > "$agents_path"
        ok "Created missing agents file: $agents_path"
    fi

    ensure_symlink "$agents_path" "$claude_path"
    echo ""
    echo "Linked:"
    echo "  $claude_path -> $agents_path"
}

task_all() {
    step "Task: Run entire setup"
    task_plugin_install
    task_mcps 0
    task_setup_cursor_cli
    task_setup_glab
}

interactive_menu() {
    local choice=""
    local kind=""
    local filename=""
    local base_dir=""
    local agents_file=""
    local target_dir=""

    print_banner
    echo "Choose a task:"
    echo "  1) Install/Update IntelliJ MCP plugin"
    echo "  2) Install MCPs"
    echo "  3) Reinstall MCPs"
    echo "  4) Setup glab"
    echo "  5) Setup cursor cli"
    echo "  6) Rerun entire setup (all)"
    echo "  7) Create Cursor command/rule + symlinks"
    echo "  8) Link CLAUDE.md -> AGENTS.md"
    echo "  9) Exit"
    echo ""
    read -r -p "Select option [1-9]: " choice

    case "$choice" in
        1) task_plugin_install ;;
        2) task_mcps 0 ;;
        3) task_mcps 1 ;;
        4) task_setup_glab ;;
        5) task_setup_cursor_cli ;;
        6) task_all ;;
        7)
            read -r -p "Type (command/rule): " kind
            read -r -p "Filename (example: my-task.md): " filename
            read -r -p "Base directory [${PWD}]: " base_dir
            base_dir="${base_dir:-$PWD}"
            task_link_cursor_artifact "$kind" "$filename" "$base_dir"
            ;;
        8)
            read -r -p "Directory [${PWD}]: " target_dir
            target_dir="${target_dir:-$PWD}"
            read -r -p "AGENTS file name [AGENTS.md]: " agents_file
            agents_file="${agents_file:-AGENTS.md}"
            task_link_claude_to_agents "$agents_file" "$target_dir"
            ;;
        9)
            info "No changes made."
            exit 0
            ;;
        *)
            err "Invalid selection: $choice"
            exit 1
            ;;
    esac
}

parse_link_cursor_args() {
    local kind=""
    local name=""
    local base_dir="$PWD"

    shift
    while [[ $# -gt 0 ]]; do
        case "$1" in
            --kind) kind="${2:-}"; shift 2 ;;
            --name) name="${2:-}"; shift 2 ;;
            --base-dir) base_dir="${2:-}"; shift 2 ;;
            *)
                err "Unknown argument for link-cursor: $1"
                usage
                exit 1
                ;;
        esac
    done

    if [[ -z "$kind" || -z "$name" ]]; then
        err "link-cursor requires --kind and --name"
        usage
        exit 1
    fi

    task_link_cursor_artifact "$kind" "$name" "$base_dir"
}

parse_link_claude_args() {
    local agents_file=""
    local target_dir=""

    shift
    while [[ $# -gt 0 ]]; do
        case "$1" in
            --agents-file) agents_file="${2:-}"; shift 2 ;;
            --dir) target_dir="${2:-}"; shift 2 ;;
            *)
                err "Unknown argument for link-claude: $1"
                usage
                exit 1
                ;;
        esac
    done

    if [[ -z "$agents_file" || -z "$target_dir" ]]; then
        err "link-claude requires --agents-file and --dir"
        usage
        exit 1
    fi

    task_link_claude_to_agents "$agents_file" "$target_dir"
}

main() {
    local cmd="${1:-menu}"

    case "$cmd" in
        menu) interactive_menu ;;
        plugin) task_plugin_install ;;
        mcps)
            if [[ "${2:-}" == "--reinstall" ]]; then
                task_mcps 1
            else
                task_mcps 0
            fi
            ;;
        cursor-cli) task_setup_cursor_cli ;;
        glab) task_setup_glab ;;
        all) task_all ;;
        link-cursor) parse_link_cursor_args "$@" ;;
        link-claude) parse_link_claude_args "$@" ;;
        help|-h|--help) usage ;;
        *)
            err "Unknown command: $cmd"
            usage
            exit 1
            ;;
    esac
}

main "$@"
