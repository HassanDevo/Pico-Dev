#!/data/data/ai.picodev/files/usr/bin/bash
# If invoked by a different shell or missing shebang interpreter, auto-detect and switch to bash
if [ -z "${BASH_VERSION:-}" ]; then
    if [ -n "${PREFIX:-}" ] && [ -x "$PREFIX/bin/bash" ]; then
        exec "$PREFIX/bin/bash" "$0" "$@"
    elif [ -x "/data/data/ai.picodev/files/usr/bin/bash" ]; then
        exec "/data/data/ai.picodev/files/usr/bin/bash" "$0" "$@"
    elif command -v bash >/dev/null 2>&1; then
        exec bash "$0" "$@"
    fi
fi

# ==============================================================================
# Agent Chats Backup: Antigravity (AGY), Claude Code, Codex, OpenCode
#
# Usage: backup_chats [--agents agy,claude,codex,opencode,dsh] [--encrypt | --password PASS | --no-encrypt] [output.zip | output-folder]
#   --agents      which agents (default: agy). An agent with nothing on this phone is skipped.
#   --encrypt     ask for the password (hidden input) and encrypt the zip; in a terminal this is the default
#   --password    encrypt the zip with PASS (for the app and old calls: PASS is visible in the process list)
#   --no-encrypt  write a plain zip: only with this flag, because the archive holds the agents' sign-ins
#   output        a .zip file, or a folder to save chats_backup_<time>.zip in (default: Download/PicoDev/backups)
# The old form `backup_chats [output.zip] [password]` (AGY only) still works.
#
# An encrypted zip uses the classic ZipCrypto encryption of Info-ZIP's zip, which takes the password on its
# command line. For stronger or fully hidden encryption, restore with `unzip` and encrypt the result yourself,
# e.g.: gpg -c chats_backup.zip (or age -p chats_backup.zip).
#
# Each agent's own folders in $HOME go in with their paths (restore_chats puts them back in the same place): chats,
# settings, skills, plugins and sign-ins. Programs, caches and logs are left out. The zip is written as
# <output>.partial, checked entry by entry (unzip -t), and only then renamed: a *.zip from here is always complete.
# Keep this list in sync with restore_chats and ChatBackups.kt.
# ==============================================================================
set -euo pipefail

HOME_DIR="${HOME:-/data/data/ai.picodev/files/home}"
BACKUP_DIR="/sdcard/Download/PicoDev/backups"
TIMESTAMP="$(date +"%Y-%m-%d-%H-%M-%S")"

AGENTS=""
ZIP_PASSWORD=""
ENCRYPT=""
NO_ENCRYPT=""
OUTPUT_ZIP=""
POSITIONAL=()
while [ $# -gt 0 ]; do
    case "$1" in
        --agents) AGENTS="${2:-}"; shift; if [ $# -gt 0 ]; then shift; fi ;;
        --agents=*) AGENTS="${1#--agents=}"; shift ;;
        --encrypt) ENCRYPT=1; shift ;;
        --no-encrypt|--plain) NO_ENCRYPT=1; shift ;;
        --password) ZIP_PASSWORD="${2:-}"; shift; if [ $# -gt 0 ]; then shift; fi ;;
        --password=*) ZIP_PASSWORD="${1#--password=}"; shift ;;
        *) POSITIONAL+=("$1"); shift ;;
    esac
done
# old form: [output.zip] [password]
if [ ${#POSITIONAL[@]} -ge 1 ]; then OUTPUT_ZIP="${POSITIONAL[0]}"; fi
if [ ${#POSITIONAL[@]} -ge 2 ] && [ -z "$ZIP_PASSWORD" ]; then ZIP_PASSWORD="${POSITIONAL[1]}"; fi
[ -n "$AGENTS" ] || AGENTS="agy"

if [ -n "$ENCRYPT" ] && [ -n "$ZIP_PASSWORD" ]; then
    echo "❌ Error: use either --encrypt or --password, not both."
    exit 1
fi
if [ -n "$ENCRYPT" ] && [ -n "$NO_ENCRYPT" ]; then
    echo "❌ Error: use either --encrypt or --no-encrypt, not both."
    exit 1
fi
if [ -n "$NO_ENCRYPT" ] && [ -n "$ZIP_PASSWORD" ]; then
    echo "❌ Error: use either --password or --no-encrypt, not both."
    exit 1
fi
# The archive holds the agents' sign-ins, so a plain zip is only written when the user explicitly asks for it.
if [ -z "$ZIP_PASSWORD" ] && [ -z "$ENCRYPT" ] && [ -z "$NO_ENCRYPT" ]; then
    if [ -t 0 ]; then
        ENCRYPT=1
    else
        echo "❌ Error: this backup would hold your agents' sign-ins, so it is not written unencrypted."
        echo "   Use --encrypt (asks for a password), --password PASS, or --no-encrypt (plain zip, not recommended)."
        exit 1
    fi
fi
if [ -n "$ENCRYPT" ]; then
    if [ ! -t 0 ]; then
        echo "❌ Error: --encrypt needs a terminal to ask for the password."
        echo "   Without one, use --password PASS (it can be seen in the process list) or --no-encrypt."
        exit 1
    fi
    read -rsp "Password for the backup: " ZIP_PASSWORD
    echo
    read -rsp "Again: " CONFIRM_PASSWORD
    echo
    if [ "$ZIP_PASSWORD" != "$CONFIRM_PASSWORD" ]; then
        echo "❌ Error: the passwords differ."
        exit 1
    fi
    if [ -z "$ZIP_PASSWORD" ]; then
        echo "❌ Error: the password is empty."
        exit 1
    fi
fi

if [ -z "$OUTPUT_ZIP" ]; then
    OUTPUT_ZIP="${BACKUP_DIR}/chats_backup_${TIMESTAMP}.zip"
elif [ -d "$OUTPUT_ZIP" ] || [ "${OUTPUT_ZIP%/}" != "$OUTPUT_ZIP" ]; then
    OUTPUT_ZIP="${OUTPUT_ZIP%/}/chats_backup_${TIMESTAMP}.zip"
fi
PARTIAL_ZIP="${OUTPUT_ZIP}.partial"
ZIP_LOG="${HOME_DIR}/.backup_chats.$$.log" # in the home, but never one of the archived folders

agent_label() {
    case "$1" in
        agy) echo "Antigravity (AGY)" ;;
        claude) echo "Claude Code" ;;
        codex) echo "Codex" ;;
        opencode) echo "OpenCode" ;;
        dsh) echo "DeepSeek Harness" ;;
        *) echo "$1" ;;
    esac
}

# Folders and files of each agent, relative to $HOME. The first one is the agent's main folder: without it there is
# nothing of that agent to back up.
agent_paths() {
    case "$1" in
        agy) echo ".gemini" ;;
        claude) printf '%s\n' ".claude" ".claude.json" ".picodev/claude-rewinds" ".picodev/claude-attachments" ;;
        codex) echo ".codex" ;;
        opencode) printf '%s\n' ".local/share/opencode" ".config/opencode" ".picodev_bridge/opencode" ;;
        # chats, pictures and the app's dsh profile; its settings and keys (the bridge's config.json) and chat titles
        dsh) printf '%s\n' ".dsh" ".local/share/dsh/config.json" ".local/share/dsh/meta.json" ;;
    esac
}

# Left out (zip -x patterns, `*` also matches `/`): programs the agent downloads again, caches, logs, sockets
agent_excludes() {
    case "$1" in
        agy) printf '%s\n' ".gemini/bin/*" ".gemini/*/bin/*" ".gemini/cache/*" ".gemini/*/cache/*" ".gemini/.cache/*" \
            ".gemini/*/.cache/*" ".gemini/log/*" ".gemini/*/log/*" ".gemini/*.log" ".gemini/crashes/*" \
            ".gemini/*/crashes/*" ".gemini/implicit/*" ".gemini/*/implicit/*" ;;
        claude) printf '%s\n' ".claude/local/*" ".claude/cache/*" ".claude/shell-snapshots/*" ".claude/statsig/*" \
            ".claude/debug/*" ".claude/ide/*" ".claude/session-env/*" ".claude/downloads/*" ".claude/telemetry/*" ;;
        codex) printf '%s\n' ".codex/packages/*" ".codex/cache/*" ".codex/log/*" ".codex/logs_*" \
            ".codex/models_cache.json" ".codex/shell_snapshots/*" ".codex/ipc/*" ".codex/app-server-control/*" \
            ".codex/app-server-daemon/*" ".codex/tmp/*" ".codex/.tmp/*" ;;
        opencode) printf '%s\n' ".local/share/opencode/log/*" ".local/share/opencode/bin/*" \
            ".config/opencode/node_modules/*" ;;
        # dsh itself (~/.local/share/dsh/current, 1.1 GB) is installed again by the app; plugins' packages too
        dsh) printf '%s\n' ".dsh/profiles/*/node_modules/*" ".dsh/cache/*" ".dsh/*/cache/*" ".dsh/logs/*" ;;
    esac
}

echo "================================================"
echo "          Agent Chats Backup Packager           "
echo "================================================"
echo "Home       : $HOME_DIR"
echo "Agents     : $AGENTS"
echo "Output     : $OUTPUT_ZIP"
echo "Timestamp  : $TIMESTAMP"
if [ -n "$ZIP_PASSWORD" ]; then
    echo "Encryption : Password protected"
else
    echo "Encryption : None (plain zip, --no-encrypt)"
fi
echo "================================================"

missing=""
command -v zip >/dev/null 2>&1 || missing="$missing zip"
command -v unzip >/dev/null 2>&1 || missing="$missing unzip"
if [ -n "$missing" ]; then
    echo "❌ Error: needed to make and check the backup:$missing. Install with: pkg install$missing"
    exit 1
fi

cd "$HOME_DIR"

# What goes in: the existing paths of each chosen agent
INCLUDE_PATHS=()
EXCLUDE_PATTERNS=("*.sock")
DONE_AGENTS=""
IFS=',' read -r -a AGENT_LIST <<< "$AGENTS"
echo "[1/4] Collecting agent data..."
for agent in "${AGENT_LIST[@]}"; do
    agent="$(echo "$agent" | tr -d '[:space:]')"
    [ -n "$agent" ] || continue
    paths="$(agent_paths "$agent")"
    if [ -z "$paths" ]; then
        echo "      ⚠️ Unknown agent '$agent': skipped"
        continue
    fi
    main="$(echo "$paths" | head -n 1)"
    if [ ! -e "$main" ]; then
        echo "      ⚠️ $(agent_label "$agent"): nothing on this phone (~/$main is missing), skipped"
        continue
    fi
    while IFS= read -r p; do
        if [ -n "$p" ] && { [ -e "$p" ] || [ -L "$p" ]; }; then
            INCLUDE_PATHS+=("$p")
            size="$(du -sh "$p" 2>/dev/null | cut -f1 || true)"
            echo "      • $(agent_label "$agent"): ~/$p (${size:-?})"
        fi
    done <<< "$paths"
    while IFS= read -r x; do
        [ -n "$x" ] && EXCLUDE_PATTERNS+=("$x")
    done <<< "$(agent_excludes "$agent")"
    DONE_AGENTS="${DONE_AGENTS:+$DONE_AGENTS, }$(agent_label "$agent")"
done

if [ ${#INCLUDE_PATHS[@]} -eq 0 ]; then
    echo "❌ Error: none of the chosen agents has anything to back up on this phone."
    exit 1
fi

# Until the backup is complete and checked, only the .partial file exists; it is removed on any failure
cleanup() {
    rm -f "$PARTIAL_ZIP" "$ZIP_LOG" 2>/dev/null || true
}
trap cleanup EXIT

FIND_EXCLUDES=()
for p in "${EXCLUDE_PATTERNS[@]}"; do FIND_EXCLUDES+=(! -path "$p"); done
TOTAL_FILES=$( { find "${INCLUDE_PATHS[@]}" "${FIND_EXCLUDES[@]}" 2>/dev/null || true; } | wc -l)
TOTAL_FILES=$((TOTAL_FILES + 0))
echo "      Total items to back up: $TOTAL_FILES"

if ! mkdir -p "$(dirname "$OUTPUT_ZIP")" 2>/dev/null || [ ! -w "$(dirname "$OUTPUT_ZIP")" ]; then
    echo "❌ Error: can't write to $(dirname "$OUTPUT_ZIP"). Allow Pico Dev's storage access, or pick another folder."
    exit 1
fi
rm -f "$PARTIAL_ZIP"

echo "[2/4] Creating compressed archive..."
ZIP_CMD=(zip -r -y)
if [ -n "$ZIP_PASSWORD" ]; then
    # Info-ZIP has no safe way to take a password in a script: -P puts it in zip's command line.
    echo "⚠️ The password is passed to zip on its command line: another process can see it for a moment."
    echo "   Safer: encrypt the finished .zip yourself (gpg -c, age -p) instead of relying on zip's password."
    ZIP_CMD+=(-P "$ZIP_PASSWORD")
fi
ZIP_CMD+=("$PARTIAL_ZIP" "${INCLUDE_PATHS[@]}" -x "${EXCLUDE_PATTERNS[@]}")

set +e
"${ZIP_CMD[@]}" 2>"$ZIP_LOG" | awk -v total="$TOTAL_FILES" '
BEGIN {
    cols = 12;
    count = 0;
}
/^  adding: / {
    count++;
    pct = (total > 0) ? int(count * 100 / total) : 0;
    if (pct > 100) pct = 100;
    if (count % 15 == 0 || count == total || pct == 100) {
        filled = int(pct * cols / 100);
        bar = "";
        for (i = 0; i < filled; i++) bar = bar "=";
        if (filled < cols) {
            bar = bar ">";
            for (i = length(bar); i < cols; i++) bar = bar " ";
        }
        printf("\r\033[K [\033[32m%s\033[0m] \033[1;33m%3d%%\033[0m (%d/%d)", bar, pct, count, total);
        fflush();
    }
}
END {
    bar = "";
    for (i = 0; i < cols; i++) bar = bar "=";
    printf("\r\033[K [\033[32m%s\033[0m] \033[1;32m100%%\033[0m (%d/%d)\n", bar, count, count);
}
'
ZIP_STATUS=${PIPESTATUS[0]}
set -e

# 0: done; 18: some files could not be read (the rest is archived): a warning, listed below
if [ "$ZIP_STATUS" != 0 ] && [ "$ZIP_STATUS" != 18 ]; then
    echo "❌ Error: zip failed (exit $ZIP_STATUS), no backup was saved:"
    tail -n 20 "$ZIP_LOG" || true
    exit 1
fi
if [ "$ZIP_STATUS" = 18 ]; then
    echo "⚠️ Some files could not be read and are not in the backup:"
    grep -i "could not open\|not found\|permission" "$ZIP_LOG" | head -n 20 || true
fi

echo "[3/4] Checking the archive (every file is read back and its checksum compared)..."
TEST_CMD=(unzip -tqq)
if [ -n "$ZIP_PASSWORD" ]; then
    TEST_CMD+=(-P "$ZIP_PASSWORD")
fi
if ! "${TEST_CMD[@]}" "$PARTIAL_ZIP" >"$ZIP_LOG" 2>&1 </dev/null; then
    echo "❌ Error: the new archive is damaged, no backup was saved:"
    tail -n 20 "$ZIP_LOG" || true
    exit 1
fi

echo "[4/4] Saving..."
sync "$PARTIAL_ZIP" 2>/dev/null || sync
mv -f "$PARTIAL_ZIP" "$OUTPUT_ZIP"
trap - EXIT
rm -f "$ZIP_LOG"

SIZE="$(du -h "$OUTPUT_ZIP" 2>/dev/null | cut -f1 || true)"
echo ""
echo "🎉 Chats backup complete (${SIZE:-?}): $DONE_AGENTS"
echo "      ✅ Saved to: $OUTPUT_ZIP"
if [ -n "$ZIP_PASSWORD" ]; then
    echo "      ⚠️ It holds your agents' sign-ins: keep it private and remember the password (there is no recovery)."
else
    echo "      ⚠️ It holds your agents' sign-ins in a PLAIN zip (--no-encrypt): keep it private, or encrypt it now."
fi
