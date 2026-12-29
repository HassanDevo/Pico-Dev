package ai.picodev.data.local

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Red quick-action pipeline for OpenCode quota exhaustion.
 *
 * Layer 1: stop OpenCode, wipe its auth/state/cache (never projects, chat DB opencode.db or binaries) and rotate to
 * a fresh public proxy (3 s health check against https://opencode.ai; direct-connection fallback when none works).
 * Layer 2: merge a GitHub Models provider (reads GITHUB_TOKEN) into the user's ~/.config/opencode/opencode.json.
 */
internal object OpenCodeQuotaReset {
    private const val TAG = "OpenCodeQuotaReset"
    private const val GITHUB_MODELS_BASE_URL = "https://models.inference.ai.azure.com"

    // Script names must not contain "opencode": the wipe runs pkill -f '[o]pencode' and a path with that word
    // would make the script match its own command line.
    private const val WIPE_SCRIPT_NAME = "quota_reset_state.sh"
    private const val PROXY_SCRIPT_NAME = "quota_proxy_rotate.sh"

    suspend fun run(context: Context) {
        val app = context.applicationContext
        val home = LocalEnvironmentManager.getHomeDir(app)
        val configDir = File(home, ".config/picodev")
        runCatching { configDir.mkdirs() }

        // Layer 1a: stop OpenCode and wipe only auth/state/cache leftovers.
        runCatching {
            val wipe = File(configDir, WIPE_SCRIPT_NAME)
            wipe.writeText(WIPE_SCRIPT)
            wipe.setExecutable(true, true)
            LocalEnvironmentManager.executeCommand(
                "bash \"${wipe.absolutePath}\"",
                context = app,
                timeoutSeconds = 30,
            )
        }.onFailure { Log.w(TAG, "OpenCode state wipe failed: ${it.message}") }

        // Layer 1b: rotate the proxy; persists ~/.config/picodev/active_proxy.env atomically.
        runCatching {
            val rotate = File(configDir, PROXY_SCRIPT_NAME)
            rotate.writeText(PROXY_ROTATE_SCRIPT)
            rotate.setExecutable(true, true)
            LocalEnvironmentManager.executeCommand(
                "bash \"${rotate.absolutePath}\"",
                context = app,
                timeoutSeconds = 60,
            )
        }.onFailure { Log.w(TAG, "Proxy rotation failed: ${it.message}") }

        // Layer 2: backup provider, merged without touching existing settings.
        runCatching { mergeGitHubModelsProvider(home) }
            .onFailure { Log.w(TAG, "GitHub Models config merge failed: ${it.message}") }
    }

    private fun mergeGitHubModelsProvider(home: File) {
        val dir = File(home, ".config/opencode")
        val file = File(dir, "opencode.json")
        val root = if (file.isFile && file.length() > 0) {
            runCatching { JSONObject(file.readText()) }.getOrElse {
                Log.w(TAG, "Existing opencode.json is not valid JSON; leaving it untouched")
                return
            }
        } else {
            runCatching { dir.mkdirs() }
            JSONObject().put("\$schema", "https://opencode.ai/config.json")
        }
        val providers = root.optJSONObject("providers") ?: JSONObject().also { root.put("providers", it) }
        providers.put("github-models", buildGitHubModelsProvider())

        val tmp = File(dir, "opencode.json.tmp")
        tmp.writeText(root.toString(2))
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun buildGitHubModelsProvider(): JSONObject {
        val models = JSONObject()
        // GitHub Models: DeepSeek models do not support function calling there; GPT-4o and Llama 3.3 do.
        val catalog = listOf(
            "DeepSeek-R1" to false,
            "DeepSeek-V3" to false,
            "gpt-4o" to true,
            "Llama-3.3-70B-Instruct" to true,
        )
        for ((id, tools) in catalog) {
            models.put(
                id,
                JSONObject()
                    .put("name", id)
                    .put(
                        "capabilities",
                        JSONObject()
                            .put("tools", tools)
                            .put("input", JSONArray().put("text"))
                            .put("output", JSONArray().put("text"))
                    )
            )
        }
        return JSONObject()
            .put("name", "GitHub Models")
            .put("package", "@opencode/ai/providers/openai-compatible")
            .put(
                "settings",
                JSONObject()
                    .put("baseURL", GITHUB_MODELS_BASE_URL)
                    .put("apiKey", "{env:GITHUB_TOKEN}")
            )
            .put("models", models)
    }

    private val WIPE_SCRIPT = """
        set +e
        # Stop OpenCode only. The bracket pattern cannot match this script's own command line.
        pkill -f '[o]pencode' 2>/dev/null
        sleep 1
        pkill -KILL -f '[o]pencode' 2>/dev/null
        # Wipe auth/state/cache only: opencode.db (chat history), projects and binaries stay untouched.
        rm -f "${'$'}HOME/.local/share/opencode/auth.json"
        rm -rf "${'$'}HOME/.local/state/opencode"/* "${'$'}HOME/.cache/opencode"/*
        [ -n "${'$'}XDG_DATA_HOME" ] && rm -f "${'$'}XDG_DATA_HOME/opencode/auth.json"
        [ -n "${'$'}XDG_STATE_HOME" ] && rm -rf "${'$'}XDG_STATE_HOME/opencode"/*
        [ -n "${'$'}XDG_CACHE_HOME" ] && rm -rf "${'$'}XDG_CACHE_HOME/opencode"/*
        exit 0
    """.trimIndent()

    private val PROXY_ROTATE_SCRIPT = """
        set +e
        umask 077

        CONFIG_DIR="${'$'}HOME/.config/picodev"
        OUT="${'$'}CONFIG_DIR/active_proxy.env"
        TEST_URL="https://opencode.ai"
        LIMIT_HTTP=24
        LIMIT_SOCKS=16
        PARALLEL=32

        mkdir -p "${'$'}CONFIG_DIR" 2>/dev/null
        WORK=${'$'}(mktemp -d "${'$'}{TMPDIR:-/tmp}/picodev-proxy.XXXXXX" 2>/dev/null) || exit 0
        trap 'rm -rf "${'$'}WORK"' EXIT

        # Fetching the proxy lists itself must not go through a stale proxy.
        unset HTTP_PROXY HTTPS_PROXY ALL_PROXY http_proxy https_proxy all_proxy

        fetch() { # url dest
          curl -fsSL --connect-timeout 4 --max-time 6 -A "PicoDev-ProxyRotator/1.0" -o "${'$'}2" "${'$'}1" 2>/dev/null
        }
        fetch "https://raw.githubusercontent.com/TheSpeedX/PROXY-List/master/http.txt" "${'$'}WORK/http1.txt" &
        fetch "https://raw.githubusercontent.com/TheSpeedX/PROXY-List/master/socks5.txt" "${'$'}WORK/socks1.txt" &
        fetch "https://raw.githubusercontent.com/monosans/proxy-list/main/proxies/http.txt" "${'$'}WORK/http2.txt" &
        fetch "https://raw.githubusercontent.com/monosans/proxy-list/main/proxies/socks5.txt" "${'$'}WORK/socks2.txt" &
        fetch "https://www.proxy-list.download/api/v1/get?type=http" "${'$'}WORK/http3.txt" &
        fetch "https://www.proxy-list.download/api/v1/get?type=socks5" "${'$'}WORK/socks3.txt" &
        wait

        # Normalize ip:port lines, dedupe, then sample evenly across the fetched lists (bounded candidate count).
        collect() { # prefix out limit files...
          local prefix="${'$'}1" out="${'$'}2" limit="${'$'}3"; shift 3
          local all="${'$'}WORK/all.tmp" total step
          cat "${'$'}@" 2>/dev/null | tr -d '\r' \
            | grep -Eo '^[0-9]{1,3}(\.[0-9]{1,3}){3}:[0-9]{1,5}' | awk '!seen[${'$'}0]++' > "${'$'}all"
          total=${'$'}(wc -l < "${'$'}all" 2>/dev/null | tr -d ' ')
          : > "${'$'}out"
          [ -n "${'$'}total" ] && [ "${'$'}total" -gt 0 ] || return 0
          if [ "${'$'}total" -le "${'$'}limit" ]; then
            sed "s|^|${'$'}prefix|" "${'$'}all" > "${'$'}out"
          else
            step=${'$'}(( (total + limit - 1) / limit ))
            awk -v s="${'$'}step" -v n="${'$'}limit" 'NR % s == 1 { print; c++; if (c >= n) exit }' "${'$'}all" \
              | sed "s|^|${'$'}prefix|" > "${'$'}out"
          fi
        }
        collect "http://" "${'$'}WORK/cand_http.txt" "${'$'}LIMIT_HTTP" "${'$'}WORK"/http*.txt
        collect "socks5h://" "${'$'}WORK/cand_socks.txt" "${'$'}LIMIT_SOCKS" "${'$'}WORK"/socks*.txt
        cat "${'$'}WORK/cand_http.txt" "${'$'}WORK/cand_socks.txt" > "${'$'}WORK/candidates.txt"

        write_direct() {
          local tmp="${'$'}OUT.tmp"
          {
            echo "# Pico Dev active proxy: no healthy public proxy, using a direct connection"
            echo "# rotated: ${'$'}(date -u '+%Y-%m-%dT%H:%M:%SZ' 2>/dev/null)"
            echo "unset HTTP_PROXY HTTPS_PROXY ALL_PROXY http_proxy https_proxy all_proxy"
            echo "export NO_PROXY='localhost,127.0.0.1,::1'"
            echo "export no_proxy='localhost,127.0.0.1,::1'"
          } > "${'$'}tmp" && mv -f "${'$'}tmp" "${'$'}OUT"
          chmod 600 "${'$'}OUT" 2>/dev/null
        }

        write_proxy() {
          local url="${'$'}1" tmp="${'$'}OUT.tmp"
          {
            echo "# Pico Dev active proxy: fastest working public proxy for ${'$'}TEST_URL"
            echo "# rotated: ${'$'}(date -u '+%Y-%m-%dT%H:%M:%SZ' 2>/dev/null)"
            echo "export HTTP_PROXY='${'$'}url'"
            echo "export HTTPS_PROXY='${'$'}url'"
            echo "export http_proxy='${'$'}url'"
            echo "export https_proxy='${'$'}url'"
            echo "unset ALL_PROXY all_proxy"
            echo "export NO_PROXY='localhost,127.0.0.1,::1'"
            echo "export no_proxy='localhost,127.0.0.1,::1'"
          } > "${'$'}tmp" && mv -f "${'$'}tmp" "${'$'}OUT"
          chmod 600 "${'$'}OUT" 2>/dev/null
        }

        if [ ! -s "${'$'}WORK/candidates.txt" ]; then
          write_direct
          exit 0
        fi

        mkdir -p "${'$'}WORK/res"
        cat > "${'$'}WORK/worker.sh" <<'EOF'
        #!/usr/bin/env bash
        url="${'$'}1"; dir="${'$'}2"; idx="${'$'}3"
        out=${'$'}(curl -sS -o /dev/null -w '%{http_code} %{time_total}' \
          --connect-timeout 3 --max-time 3 --proxy "${'$'}url" "https://opencode.ai" 2>/dev/null) || exit 0
        code="${'$'}{out%% *}"; t="${'$'}{out##* }"
        case "${'$'}code" in
          2*|3*) printf '%s %s\n' "${'$'}t" "${'$'}url" > "${'$'}dir/${'$'}idx" ;;
        esac
        EOF

        # Check every candidate in parallel; each probe has a 3 s connect/total timeout.
        running=0
        idx=0
        while IFS= read -r url; do
          [ -n "${'$'}url" ] || continue
          idx=${'$'}((idx + 1))
          bash "${'$'}WORK/worker.sh" "${'$'}url" "${'$'}WORK/res" "${'$'}idx" &
          running=${'$'}((running + 1))
          if [ "${'$'}running" -ge "${'$'}PARALLEL" ]; then
            wait -n 2>/dev/null || wait
            running=${'$'}((running - 1))
          fi
        done < "${'$'}WORK/candidates.txt"
        wait

        best=${'$'}(cat "${'$'}WORK/res/"* 2>/dev/null | sort -k1,1n | head -n 1)
        if [ -n "${'$'}best" ]; then
          write_proxy "${'$'}{best#* }"
        else
          write_direct
        fi
        exit 0
    """.trimIndent()
}
