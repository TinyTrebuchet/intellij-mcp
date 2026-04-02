#!/usr/bin/env bash
set -euo pipefail

# ===== Visual Formatting =====
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
BOLD='\033[1m'
NC='\033[0m'

info()  { printf "${BLUE}[INFO]${NC}  %s\n" "$*"; }
ok()    { printf "${GREEN}  ✔${NC}   %s\n" "$*"; }
warn()  { printf "${YELLOW}[WARN]${NC}  %s\n" "$*"; }
err()   { printf "${RED}[ERR]${NC}   %s\n" "$*"; }
step()  { printf "\n${BOLD}── %s ──${NC}\n" "$*"; }

# ===== Global Configuration =====
SCRIPT_NAME="$(basename "$0")"
INSTALL_DIR="$HOME/.local/share/intellij-mcp"
CONFIG_DIR="$HOME/.config/intellij-mcp"
NEXUS_URL="https://nqa-nexus.sprinklr.com/nexus/repository/spr-internal-files/intellij-mcp/intellij-mcp-artifacts.zip"
ARTIFACT_ZIP="intellij-mcp-artifacts.zip"
ARTIFACT_DIR="intellij-mcp-artifacts"
JETBRAINS_SUPPORT_DIR="$HOME/Library/Application Support/JetBrains"
PLUGIN_ZIP=""
STAGE_PATHS=()

# Resolved cursor artifact paths (set by resolve_cursor_artifact_paths).
RESOLVED_BASE_NAME=""
RESOLVED_SOURCE_PATH=""
RESOLVED_ALT_SOURCE_PATH=""
RESOLVED_DELETE_ALT_SOURCE=0
RESOLVED_AGENTS_PATH=""
RESOLVED_CLAUDE_PATH=""
RESOLVED_LEGACY_AGENTS_PATH=""
RESOLVED_LEGACY_CLAUDE_PATH=""

# ===== CLI Surface =====
print_banner() {
    echo ""
    echo -e "${BOLD}IntelliJ MCP Tool${NC}"
    echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
    echo "Choose a task:"
}

usage() {
    cat <<EOF_USAGE
Usage:
  $SCRIPT_NAME                         # interactive menu
  $SCRIPT_NAME menu
  $SCRIPT_NAME link-artifact [--action create|delete] --kind command|rule --name <filename> [--base-dir <dir>]
  $SCRIPT_NAME link-artifact [--action create|delete] --kind agents --dir <directory> [--agents-file <filename>]
  $SCRIPT_NAME plugin
  $SCRIPT_NAME cursor-cli
  $SCRIPT_NAME glab
  $SCRIPT_NAME all
  $SCRIPT_NAME help
EOF_USAGE
}

# ===== Generic Helpers =====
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

# Track modified paths so artifact operations can auto-stage changes.
register_stage_path() {
    local path="$1"
    STAGE_PATHS+=("$path")
}

# Stage tracked artifact paths when they belong to the target git repo.
stage_registered_paths() {
    local context_dir="$1"
    local repo_root=""
    local repo_root_canonical=""
    local p=""
    local p_parent=""
    local p_canonical=""
    local p_relative=""
    local staged_any=0

    if [[ ${#STAGE_PATHS[@]} -eq 0 ]]; then
        return
    fi
    if ! command -v git >/dev/null 2>&1; then
        info "git not found; skipping auto-stage."
        STAGE_PATHS=()
        return
    fi
    if ! repo_root="$(git -C "$context_dir" rev-parse --show-toplevel 2>/dev/null)"; then
        info "No git repository at $context_dir; skipping auto-stage."
        STAGE_PATHS=()
        return
    fi

    repo_root_canonical="$(cd "$repo_root" && pwd -P)"

    for p in "${STAGE_PATHS[@]}"; do
        p_parent="$(dirname "$p")"
        if [[ -d "$p_parent" ]]; then
            p_canonical="$(cd "$p_parent" && pwd -P)/$(basename "$p")"
        else
            p_canonical="$p"
        fi

        if [[ "$p_canonical" == "$repo_root_canonical" || "$p_canonical" == "$repo_root_canonical/"* ]]; then
            p_relative="${p_canonical#"$repo_root_canonical"/}"
            if [[ "$p_relative" == "$p_canonical" ]]; then
                p_relative="."
            fi
            if git -C "$repo_root" add -A -- "$p_relative" >/dev/null 2>&1; then
                staged_any=1
            else
                warn "Failed to stage path: $p"
            fi
        fi
    done

    if [[ "$staged_any" -eq 1 ]]; then
        ok "Staged artifact changes in git."
    else
        info "No artifact paths were staged."
    fi

    STAGE_PATHS=()
}

# Create or replace a symlink safely.
ensure_symlink() {
    local source_path="$1"
    local target_path="$2"
    local current_target=""

    mkdir -p "$(dirname "$target_path")"

    if [[ -L "$target_path" ]]; then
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
    register_stage_path "$target_path"
}

# Remove a symlink; optionally enforce expected target.
remove_symlink_path() {
    local target_path="$1"
    local expected_target="${2:-}"
    local current_target=""

    if [[ ! -L "$target_path" ]]; then
        if [[ -e "$target_path" ]]; then
            warn "Not a symlink, skipping delete: $target_path"
        else
            info "Symlink not found, skipping: $target_path"
        fi
        return
    fi

    current_target="$(readlink "$target_path" || true)"
    if [[ -n "$expected_target" && "$current_target" != "$expected_target" ]]; then
        warn "Symlink target mismatch, skipping: $target_path -> $current_target"
        return
    fi

    rm -f "$target_path"
    ok "Removed symlink: $target_path"
    register_stage_path "$target_path"
}

# ===== Installer Artifact Helpers =====
prepare_install_dir() {
    mkdir -p "$INSTALL_DIR"
    cd "$INSTALL_DIR"
    info "Install directory: $INSTALL_DIR"
}

# Download the latest zipped artifacts from internal Nexus.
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

# Extract artifacts and refresh local intellij-mcp.properties.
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

# ===== User Tasks: Setup =====
task_plugin_install() {
    step "Task: Install/Update IntelliJ MCP plugin"
    ensure_common_prereqs
    prepare_install_dir
    download_artifacts
    extract_artifacts_and_copy_config
    find_plugin_zip
    show_plugin_instructions
}

# Install cursor CLI and ensure ~/.local/bin is in shell PATH.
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

# Install glab and optionally authenticate against internal GitLab.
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

# ===== User Tasks: Single Source of Truth =====
build_cursor_template() {
    local kind="$1"
    local title="$2"

    if [[ "$kind" == "command" ]]; then
        cat <<EOF_COMMAND
# $title

Describe what this command should do.
EOF_COMMAND
        return
    fi

    cat <<EOF_RULE
---
description: Add a clear rule description.
alwaysApply: false
---

# $title

Describe how and when this rule should be applied.
EOF_RULE
}

resolve_agents_dir() {
    local base_dir="$1"
    if [[ -d "$base_dir/.agents/skill" && ! -d "$base_dir/.agents/skills" ]]; then
        echo "$base_dir/.agents/skill"
    else
        echo "$base_dir/.agents/skills"
    fi
}

# Resolve source and symlink paths for command/rule artifacts.
# Rules support .md and .mdc source files, while symlink filenames remain .md.
resolve_cursor_artifact_paths() {
    local kind="$1"
    local filename="$2"
    local base_dir="$3"
    local agents_dir=""
    local base_name=""
    local source_filename=""
    local link_filename=""

    filename="$(basename "$filename")"
    agents_dir="$(resolve_agents_dir "$base_dir")"

    RESOLVED_ALT_SOURCE_PATH=""
    RESOLVED_DELETE_ALT_SOURCE=0
    RESOLVED_LEGACY_AGENTS_PATH=""
    RESOLVED_LEGACY_CLAUDE_PATH=""

    if [[ "$kind" == "command" ]]; then
        if [[ "$filename" == *.md ]]; then
            base_name="${filename%.md}"
        elif [[ "$filename" == *.* ]]; then
            base_name="${filename%.*}"
        else
            base_name="$filename"
        fi

        source_filename="${base_name}.md"
        link_filename="$source_filename"
        RESOLVED_SOURCE_PATH="$base_dir/.cursor/commands/$source_filename"
        RESOLVED_AGENTS_PATH="$agents_dir/$link_filename"
        RESOLVED_CLAUDE_PATH="$base_dir/.claude/commands/$link_filename"
    else
        if [[ "$filename" == *.mdc ]]; then
            base_name="${filename%.mdc}"
            source_filename="${base_name}.mdc"
            RESOLVED_ALT_SOURCE_PATH="$base_dir/.cursor/rules/${base_name}.md"
        elif [[ "$filename" == *.md ]]; then
            base_name="${filename%.md}"
            source_filename="${base_name}.md"
            RESOLVED_ALT_SOURCE_PATH="$base_dir/.cursor/rules/${base_name}.mdc"
        elif [[ "$filename" == *.* ]]; then
            base_name="${filename%.*}"
            source_filename="${base_name}.mdc"
            RESOLVED_ALT_SOURCE_PATH="$base_dir/.cursor/rules/${base_name}.md"
        else
            base_name="$filename"
            source_filename="${base_name}.mdc"
            RESOLVED_ALT_SOURCE_PATH="$base_dir/.cursor/rules/${base_name}.md"
            RESOLVED_DELETE_ALT_SOURCE=1
        fi

        link_filename="${base_name}.md"
        RESOLVED_SOURCE_PATH="$base_dir/.cursor/rules/$source_filename"
        RESOLVED_AGENTS_PATH="$agents_dir/$link_filename"
        RESOLVED_CLAUDE_PATH="$base_dir/.claude/rules/$link_filename"
        RESOLVED_LEGACY_AGENTS_PATH="$agents_dir/${base_name}.mdc"
        RESOLVED_LEGACY_CLAUDE_PATH="$base_dir/.claude/rules/${base_name}.mdc"
    fi

    RESOLVED_BASE_NAME="$base_name"
}

# Create or delete command/rule source + symlink targets.
task_link_cursor_artifact() {
    local kind="$1"
    local filename="$2"
    local base_dir="${3:-$PWD}"
    local action="${4:-create}"

    if [[ "$kind" != "command" && "$kind" != "rule" ]]; then
        err "Invalid kind: $kind (expected command|rule)"
        exit 1
    fi
    if [[ "$action" != "create" && "$action" != "delete" ]]; then
        err "Invalid action: $action (expected create|delete)"
        exit 1
    fi

    base_dir="$(cd "$base_dir" && pwd)"
    resolve_cursor_artifact_paths "$kind" "$filename" "$base_dir"

    if [[ "$action" == "create" ]]; then
        step "Task: Create single source of truth for Cursor $kind"
        mkdir -p "$(dirname "$RESOLVED_SOURCE_PATH")"

        if [[ ! -f "$RESOLVED_SOURCE_PATH" ]]; then
            build_cursor_template "$kind" "$RESOLVED_BASE_NAME" > "$RESOLVED_SOURCE_PATH"
            ok "Created source file: $RESOLVED_SOURCE_PATH"
            register_stage_path "$RESOLVED_SOURCE_PATH"
        else
            info "Source file already exists: $RESOLVED_SOURCE_PATH"
        fi

        if [[ -n "$RESOLVED_LEGACY_AGENTS_PATH" && "$RESOLVED_LEGACY_AGENTS_PATH" != "$RESOLVED_AGENTS_PATH" ]]; then
            remove_symlink_path "$RESOLVED_LEGACY_AGENTS_PATH"
        fi
        if [[ -n "$RESOLVED_LEGACY_CLAUDE_PATH" && "$RESOLVED_LEGACY_CLAUDE_PATH" != "$RESOLVED_CLAUDE_PATH" ]]; then
            remove_symlink_path "$RESOLVED_LEGACY_CLAUDE_PATH"
        fi

        ensure_symlink "$RESOLVED_SOURCE_PATH" "$RESOLVED_AGENTS_PATH"
        ensure_symlink "$RESOLVED_SOURCE_PATH" "$RESOLVED_CLAUDE_PATH"
    else
        step "Task: Delete Cursor $kind + corresponding symlinks"

        remove_symlink_path "$RESOLVED_AGENTS_PATH"
        remove_symlink_path "$RESOLVED_CLAUDE_PATH"
        if [[ -n "$RESOLVED_LEGACY_AGENTS_PATH" && "$RESOLVED_LEGACY_AGENTS_PATH" != "$RESOLVED_AGENTS_PATH" ]]; then
            remove_symlink_path "$RESOLVED_LEGACY_AGENTS_PATH"
        fi
        if [[ -n "$RESOLVED_LEGACY_CLAUDE_PATH" && "$RESOLVED_LEGACY_CLAUDE_PATH" != "$RESOLVED_CLAUDE_PATH" ]]; then
            remove_symlink_path "$RESOLVED_LEGACY_CLAUDE_PATH"
        fi

        if [[ -e "$RESOLVED_SOURCE_PATH" || -L "$RESOLVED_SOURCE_PATH" ]]; then
            rm -f "$RESOLVED_SOURCE_PATH"
            ok "Removed source file: $RESOLVED_SOURCE_PATH"
            register_stage_path "$RESOLVED_SOURCE_PATH"
        else
            info "Source file not found, skipping: $RESOLVED_SOURCE_PATH"
        fi

        if [[ "$RESOLVED_DELETE_ALT_SOURCE" -eq 1 && -n "$RESOLVED_ALT_SOURCE_PATH" && -e "$RESOLVED_ALT_SOURCE_PATH" ]]; then
            rm -f "$RESOLVED_ALT_SOURCE_PATH"
            ok "Removed alternate rule source file: $RESOLVED_ALT_SOURCE_PATH"
            register_stage_path "$RESOLVED_ALT_SOURCE_PATH"
        fi
    fi

    stage_registered_paths "$base_dir"

    echo ""
    if [[ "$action" == "create" ]]; then
        echo "Source of truth:"
        echo "  $RESOLVED_SOURCE_PATH"
    else
        echo "Deleted artifact paths (if present):"
        echo "  $RESOLVED_SOURCE_PATH"
        echo "  $RESOLVED_AGENTS_PATH"
        echo "  $RESOLVED_CLAUDE_PATH"
    fi
}

# Create or delete AGENTS.md and the CLAUDE.md symlink to it.
task_link_claude_to_agents() {
    local agents_file="$1"
    local target_dir="$2"
    local action="${3:-create}"
    local action_label=""
    local agents_path=""
    local claude_path=""

    if [[ "$action" != "create" && "$action" != "delete" ]]; then
        err "Invalid action: $action (expected create|delete)"
        exit 1
    fi

    target_dir="$(cd "$target_dir" && pwd)"
    agents_path="$target_dir/$agents_file"
    claude_path="$target_dir/CLAUDE.md"

    if [[ "$action" == "create" ]]; then
        action_label="Create"
    else
        action_label="Delete"
    fi

    step "Task: ${action_label} AGENTS.md + CLAUDE.md symlink"
    mkdir -p "$target_dir"

    if [[ "$action" == "create" ]]; then
        if [[ ! -f "$agents_path" ]]; then
            printf "# Agent Rules\n" > "$agents_path"
            ok "Created missing agents file: $agents_path"
            register_stage_path "$agents_path"
        fi
        ensure_symlink "$agents_path" "$claude_path"
    else
        remove_symlink_path "$claude_path" "$agents_path"
        if [[ -e "$agents_path" || -L "$agents_path" ]]; then
            rm -f "$agents_path"
            ok "Removed AGENTS file: $agents_path"
            register_stage_path "$agents_path"
        else
            info "AGENTS file not found, skipping: $agents_path"
        fi
    fi

    stage_registered_paths "$target_dir"

    echo ""
    if [[ "$action" == "create" ]]; then
        echo "Linked:"
        echo "  $claude_path -> $agents_path"
    else
        echo "Deleted artifact paths (if present):"
        echo "  $claude_path"
        echo "  $agents_path"
    fi
}

# ===== Orchestration =====
task_all() {
    step "Task: Run entire setup"
    task_plugin_install
    task_setup_cursor_cli
    task_setup_glab
}

interactive_menu() {
    local choice=""
    local artifact_kind=""
    local artifact_action=""
    local filename=""
    local base_dir=""
    local agents_file=""
    local target_dir=""

    print_banner
    echo ""
    echo "  1) Create/Delete Cursor command/rule/AGENTS.md + symlinks"
    echo "  2) Install/Update IntelliJ MCP plugin"
    echo "  3) Setup glab"
    echo "  4) Setup cursor cli"
    echo "  5) Rerun entire setup (all)"
    echo "  6) Exit"
    echo ""
    read -r -p "Select option [1-6]: " choice

    case "$choice" in
        1)
            read -r -p "Action (create/delete) [create]: " artifact_action
            read -r -p "Type (command/rule/agents): " artifact_kind
            case "$artifact_kind" in
                command|rule)
                    read -r -p "Filename (example: my-task.md): " filename
                    read -r -p "Base directory [${PWD}]: " base_dir
                    base_dir="${base_dir:-$PWD}"
                    task_link_cursor_artifact "$artifact_kind" "$filename" "$base_dir" "${artifact_action:-create}"
                    ;;
                agents)
                    read -r -p "Directory [${PWD}]: " target_dir
                    target_dir="${target_dir:-$PWD}"
                    read -r -p "AGENTS file name [AGENTS.md]: " agents_file
                    agents_file="${agents_file:-AGENTS.md}"
                    task_link_claude_to_agents "$agents_file" "$target_dir" "${artifact_action:-create}"
                    ;;
                *)
                    err "Invalid type: $artifact_kind (expected command|rule|agents)"
                    exit 1
                    ;;
            esac
            ;;
        2) task_plugin_install ;;
        3) task_setup_glab ;;
        4) task_setup_cursor_cli ;;
        5) task_all ;;
        6)
            info "No changes made."
            exit 0
            ;;
        *)
            err "Invalid selection: $choice"
            exit 1
            ;;
    esac
}

parse_link_artifact_args() {
    local kind=""
    local action="create"
    local name=""
    local base_dir="$PWD"
    local agents_file="AGENTS.md"
    local target_dir=""

    shift
    while [[ $# -gt 0 ]]; do
        case "$1" in
            --kind) kind="${2:-}"; shift 2 ;;
            --action) action="${2:-}"; shift 2 ;;
            --name) name="${2:-}"; shift 2 ;;
            --base-dir) base_dir="${2:-}"; shift 2 ;;
            --agents-file) agents_file="${2:-}"; shift 2 ;;
            --dir) target_dir="${2:-}"; shift 2 ;;
            *)
                err "Unknown argument for link-artifact: $1"
                usage
                exit 1
                ;;
        esac
    done

    case "$kind" in
        command|rule)
            if [[ -z "$name" ]]; then
                err "link-artifact with kind=$kind requires --name"
                usage
                exit 1
            fi
            task_link_cursor_artifact "$kind" "$name" "$base_dir" "$action"
            ;;
        agents)
            if [[ -z "$target_dir" ]]; then
                err "link-artifact with kind=agents requires --dir"
                usage
                exit 1
            fi
            task_link_claude_to_agents "$agents_file" "$target_dir" "$action"
            ;;
        *)
            err "link-artifact requires --kind command|rule|agents"
            usage
            exit 1
            ;;
    esac
}

main() {
    local cmd="${1:-menu}"

    case "$cmd" in
        menu) interactive_menu ;;
        link-artifact) parse_link_artifact_args "$@" ;;
        plugin) task_plugin_install ;;
        cursor-cli) task_setup_cursor_cli ;;
        glab) task_setup_glab ;;
        all) task_all ;;
        help|-h|--help) usage ;;
        *)
            err "Unknown command: $cmd"
            usage
            exit 1
            ;;
    esac
}

main "$@"
