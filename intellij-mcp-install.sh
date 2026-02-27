#!/usr/bin/env bash
set -euo pipefail

RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
BOLD='\033[1m'
NC='\033[0m'

INSTALL_DIR="$HOME/.local/share/intellij-mcp"
CONFIG_DIR="$HOME/.config/intellij-mcp"
CURSOR_MCP_JSON="$HOME/.cursor/mcp.json"
NEXUS_URL="https://nqa-nexus.sprinklr.com/nexus/repository/spr-internal-files/intellij-mcp/intellij-mcp-artifacts.zip"
ARTIFACT_ZIP="intellij-mcp-artifacts.zip"
ARTIFACT_DIR="intellij-mcp-artifacts"
VENV_NAME="intellijmcp"
JETBRAINS_SUPPORT_DIR="$HOME/Library/Application Support/JetBrains"

info()  { printf "${BLUE}[INFO]${NC}  %s\n" "$*"; }
ok()    { printf "${GREEN}  ✔${NC}   %s\n" "$*"; }
warn()  { printf "${YELLOW}[WARN]${NC}  %s\n" "$*"; }
err()   { printf "${RED}[ERR]${NC}   %s\n" "$*"; }
step()  { printf "\n${BOLD}── Step %s ──${NC}\n" "$*"; }

# ── Prerequisites ────────────────────────────────────────────────────
for cmd in jq unzip curl; do
    if ! command -v "$cmd" &>/dev/null; then
        err "$cmd is required but not found."
        [[ "$cmd" == "jq" ]] && echo "  Install via: brew install jq"
        exit 1
    fi
done

MIN_PYTHON_MINOR=10
PYTHON_CMD=""

# Check python3 on PATH first, then fall back to python3.1x binaries.
for candidate in python3 python3.13 python3.12 python3.11 python3.10; do
    if command -v "$candidate" &>/dev/null; then
        PY_MINOR=$("$candidate" -c 'import sys; print(sys.version_info.minor)' 2>/dev/null || echo 0)
        if [[ "$PY_MINOR" -ge "$MIN_PYTHON_MINOR" ]]; then
            PYTHON_CMD="$candidate"
            break
        fi
    fi
done

if [[ -z "$PYTHON_CMD" ]]; then
    warn "Python 3.10+ is required but no suitable version was found."
    read -rp "Install Python 3.10 via Homebrew? [y/N]: " INSTALL_PY
    if [[ "$INSTALL_PY" =~ ^[Yy]$ ]]; then
        info "Running: brew install python@3.10"
        brew install python@3.10
        PYTHON_CMD="$(brew --prefix python@3.10)/bin/python3.10"
        if ! "$PYTHON_CMD" --version &>/dev/null; then
            err "brew install succeeded but python3.10 binary not found."
            exit 1
        fi
    else
        err "Cannot proceed without Python 3.10+."
        exit 1
    fi
fi

PY_VERSION=$("$PYTHON_CMD" --version 2>&1)
ok "Using $PY_VERSION ($PYTHON_CMD)"

echo ""
echo -e "${BOLD}IntelliJ MCP – Setup${NC}"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"

rm -rf "$INSTALL_DIR"
mkdir -p "$INSTALL_DIR"
cd "$INSTALL_DIR"
info "Install directory: $INSTALL_DIR"

# ── Step 1: Download from Nexus ──────────────────────────────────────
step "1/8  Download artifacts from Nexus"

NEXUS_USER=repouser
NEXUS_PASS=5fPtTY7OAaUd

info "Downloading $ARTIFACT_ZIP ..."
HTTP_CODE=$(curl -s -w "%{http_code}" \
    -u "${NEXUS_USER}:${NEXUS_PASS}" \
    -o "$ARTIFACT_ZIP" \
    "$NEXUS_URL")

if [[ "$HTTP_CODE" == "401" ]]; then
    rm -f "$ARTIFACT_ZIP"
    err "Authentication failed (HTTP 401). Please verify your Nexus credentials."
    exit 1
elif [[ "$HTTP_CODE" -lt 200 || "$HTTP_CODE" -ge 300 ]]; then
    rm -f "$ARTIFACT_ZIP"
    err "Download failed (HTTP $HTTP_CODE)."
    exit 1
fi
ok "Downloaded successfully."

# ── Step 2: Extract & copy config ────────────────────────────────────
step "2/8  Extract artifacts & copy configuration"

rm -rf "$ARTIFACT_DIR"
unzip -qo "$ARTIFACT_ZIP"
ok "Extracted → $INSTALL_DIR/$ARTIFACT_DIR/"

mkdir -p "$CONFIG_DIR"
cp "$ARTIFACT_DIR/intellij-mcp.properties" "$CONFIG_DIR/"
ok "intellij-mcp.properties → $CONFIG_DIR/"

# ── Step 3: Python venv ─────────────────────────────────────────────
step "3/8  Create Python virtual environment"

if [[ -d "$VENV_NAME" ]]; then
    warn "Existing venv '$VENV_NAME' found – removing."
    rm -rf "$VENV_NAME"
fi

"$PYTHON_CMD" -m venv "$VENV_NAME"
"$VENV_NAME/bin/pip" install --upgrade pip -q 2>/dev/null
"$VENV_NAME/bin/pip" install mcp -q 2>/dev/null
ok "Venv created at $INSTALL_DIR/$VENV_NAME"
ok "mcp package installed."

# ── Step 4: Install MCPs (Cursor + Codex + Claude) ───────────────────
step "4/7  Install MCPs"

PYTHON_BIN="$INSTALL_DIR/$VENV_NAME/bin/python3"
SERVER_SCRIPT="$INSTALL_DIR/$ARTIFACT_DIR/intellij_mcp_server.py"

mkdir -p "$(dirname "$CURSOR_MCP_JSON")"
if [[ ! -f "$CURSOR_MCP_JSON" ]]; then
    echo '{}' > "$CURSOR_MCP_JSON"
fi

NEW_ENTRY=$(jq -n \
    --arg cmd "$PYTHON_BIN" \
    --arg script "$SERVER_SCRIPT" \
    '{
        command: $cmd,
        args: [$script]
    }')

ATLASSIAN_URL="https://mcp.atlassian.com/v1/mcp"
ATLASSIAN_ENTRY=$(jq -n --arg url "$ATLASSIAN_URL" '{url: $url, headers: {}}')

jq --argjson entry "$NEW_ENTRY" \
   --argjson atlassian "$ATLASSIAN_ENTRY" \
    '.mcpServers = (.mcpServers // {})
     | .mcpServers.IntelliJMCP = $entry
     | .mcpServers.Atlassian = $atlassian' \
    "$CURSOR_MCP_JSON" > "${CURSOR_MCP_JSON}.tmp"
mv "${CURSOR_MCP_JSON}.tmp" "$CURSOR_MCP_JSON"
ok "IntelliJMCP server added to $CURSOR_MCP_JSON"
ok "Atlassian server added to $CURSOR_MCP_JSON"

if command -v codex &>/dev/null; then

    if ! codex mcp get IntelliJMCP >/dev/null 2>&1 && codex mcp add IntelliJMCP -- "$PYTHON_BIN" "$SERVER_SCRIPT" >/dev/null 2>&1; then
        ok "Codex MCP configured: IntelliJMCP"
    fi

    if ! codex mcp get Atlassian >/dev/null 2>&1 && codex mcp add Atlassian --url "$ATLASSIAN_URL" >/dev/null 2>&1; then
        ok "Codex MCP configured: Atlassian"
    fi
fi

if command -v claude &>/dev/null; then
    if ! claude mcp get IntelliJMCP >/dev/null 2>&1 && claude mcp add --transport stdio IntelliJMCP -- "$PYTHON_BIN" "$SERVER_SCRIPT" >/dev/null 2>&1; then
        ok "Claude MCP configured: IntelliJMCP"
    fi

    if ! claude mcp get Atlassian >/dev/null 2>&1 && claude mcp add --transport http Atlassian "$ATLASSIAN_URL" >/dev/null 2>&1; then
        ok "Claude MCP configured: Atlassian"
    fi
fi

# ── Step 5: IntelliJ plugin installation ─────────────────────────────

PLUGIN_ZIP=""
for f in "$INSTALL_DIR/$ARTIFACT_DIR"/intellij-mcp-*.zip; do
    [[ -f "$f" ]] && PLUGIN_ZIP="$f" && break
done

if [[ -z "$PLUGIN_ZIP" ]]; then
    err "No plugin zip (intellij-mcp-*.zip) found in $ARTIFACT_DIR."
    exit 1
fi

INSTALLED=0

echo ""
printf "${YELLOW}The plugin can be installed automatically, but this requires IntellIJ restart + full rebuild. ${NC}\n"
read -rp "Auto-install the IntelliJ plugin? [y/N]: " AUTO_INSTALL_PLUGIN

if [[ "$AUTO_INSTALL_PLUGIN" =~ ^[Yy]$ ]]; then
    step "5/7  Install IntelliJ plugin"

    IDEA_PIDS=$(pgrep -f 'IntelliJ IDEA.*Contents/MacOS/idea' 2>/dev/null || true)
    if [[ -n "$IDEA_PIDS" ]]; then
        warn "Killing IntelliJ IDEA (PIDs: $(echo "$IDEA_PIDS" | tr '\n' ' '))..."
        echo "$IDEA_PIDS" | xargs kill 2>/dev/null || true
        sleep 4

        REMAINING=$(pgrep -f 'IntelliJ IDEA.*Contents/MacOS/idea' 2>/dev/null || true)
        if [[ -n "$REMAINING" ]]; then
            echo "$REMAINING" | xargs kill -9 2>/dev/null || true
            sleep 2
        fi
        ok "IntelliJ IDEA terminated."
    else
        info "No running IntelliJ IDEA instances found."
    fi

    if [[ -d "$JETBRAINS_SUPPORT_DIR" ]]; then
        for dir in "$JETBRAINS_SUPPORT_DIR"/IdeaIC20* "$JETBRAINS_SUPPORT_DIR"/IntelliJIdea20*; do
            [[ -d "$dir" ]] || continue
            PLUGINS_DIR="$dir/plugins"
            if [[ -d "$PLUGINS_DIR" ]]; then
                info "Installing to: $PLUGINS_DIR"
                rm -rf "$PLUGINS_DIR/intellij-mcp"
                unzip -qo "$PLUGIN_ZIP" -d "$PLUGINS_DIR"
                ok "Plugin installed → $PLUGINS_DIR/intellij-mcp/"
                INSTALLED=$((INSTALLED + 1))
            fi
        done
    fi
else
    info "Skipping automatic plugin installation."
    echo "  Install manually: IntelliJ → Settings → Plugins → ⚙ → Install Plugin from Disk..."
    printf "  Plugin zip: ${BLUE}%s${NC}\n" "$PLUGIN_ZIP"
fi

# ── Step 6 (optional): Install Cursor CLI ────────────────────────────
echo ""
read -rp "Install the Cursor CLI (cursor command)? [y/N]: " INSTALL_CURSOR_CLI
if [[ "$INSTALL_CURSOR_CLI" =~ ^[Yy]$ ]]; then
    step "6/7  Install Cursor CLI"
    info "Running Cursor CLI installer..."
    curl https://cursor.com/install -fsS | bash

    PATH_LINE='export PATH="$HOME/.local/bin:$PATH"'
    PATH_MODIFIED=0
    for rcfile in "$HOME/.zshrc" "$HOME/.bashrc"; do
        [[ -f "$rcfile" ]] || continue
        if ! grep -qF '.local/bin' "$rcfile"; then
            echo "" >> "$rcfile"
            echo "$PATH_LINE" >> "$rcfile"
            ok "Added ~/.local/bin to PATH in $(basename "$rcfile")"
            PATH_MODIFIED=1
        fi
    done

    ok "Cursor CLI installed."
    if [[ "$PATH_MODIFIED" -eq 1 ]]; then
        warn "Please open a new terminal session for PATH changes to take effect."
    fi
else
    info "Skipping Cursor CLI installation."
fi

# ── Step 7 (optional): Install glab CLI + auth ───────────────────────
echo ""
read -rp "Install gitlab CLI? [y/N]: " INSTALL_GLAB_CLI
if [[ "$INSTALL_GLAB_CLI" =~ ^[Yy]$ ]]; then
    step "7/7  Install gitlab CLI"
    info "Running: brew install glab"
    if ! brew install glab; then
        err "Failed to install glab via Homebrew."
    else
        echo ""
        echo "Create a GitLab token:"
        echo "  Profile -> Edit Profile -> Access Tokens -> Add new token"
        echo "  Select scopes: api + write_repository"
        echo ""
        read -rsp "Paste GitLab token: " GLAB_TOKEN
        echo ""

        if [[ -z "$GLAB_TOKEN" ]]; then
            warn "No token provided; skipping glab authentication."
        else
            glab config set client_id "$(hostname)" -g --host prod-gitlab.sprinklr.com
            if printf '%s\n' "$GLAB_TOKEN" | glab auth login --hostname prod-gitlab.sprinklr.com --token; then
                ok "glab authentication complete."
            else
                warn "glab authentication failed. Check VPN & try again."
            fi
        fi
    fi
else
    info "Skipping gitlab CLI installation."
fi

# ── Summary ──────────────────────────────────────────────────────────
echo ""
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
if [[ $INSTALLED -gt 0 ]]; then
    printf "${GREEN}${BOLD}Setup complete!${NC} Plugin installed to %d IDE configuration(s).\n" "$INSTALLED"
    echo "Restart IntelliJ IDEA to activate the plugin."
elif [[ "$AUTO_INSTALL_PLUGIN" =~ ^[Yy]$ ]]; then
    printf "${GREEN}${BOLD}Configuration complete.${NC}\n"
    printf "${YELLOW}No JetBrains IDE plugin directories found for automatic installation.${NC}\n"
    echo "Please install the plugin manually:"
    echo "  IntelliJ → Settings → Plugins → ⚙ → Install Plugin from Disk..."
    printf "  Path: ${BLUE}%s${NC}\n" "$PLUGIN_ZIP"
else
    printf "${GREEN}${BOLD}Setup complete!${NC}\n"
fi
echo ""
echo "  MCP server : $SERVER_SCRIPT"
echo "  Python     : $PYTHON_BIN"
echo "  Config     : $CONFIG_DIR/intellij-mcp.properties"
echo "  Cursor MCP : $CURSOR_MCP_JSON"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
echo ""
echo "Happy coding! 🚀🚀"
