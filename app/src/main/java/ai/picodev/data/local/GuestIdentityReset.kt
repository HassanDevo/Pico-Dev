package ai.picodev.data.local

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import ai.picodev.data.adb.DeviceAccess
import ai.picodev.data.local.chroot.ChrootInstall
import ai.picodev.data.local.chroot.ChrootManager
import ai.picodev.data.local.chroot.ChrootSetup
import ai.picodev.data.pc.PcConnect
import ai.picodev.data.preferences.AuthPreferences
import ai.picodev.data.remote.AdbTunnel
import ai.picodev.data.remote.AgyBridgeService
import ai.picodev.data.remote.LocalServerAuth
import ai.picodev.data.remote.RemoteServerManager
import ai.picodev.data.remote.core.AgyCsrfManager
import ai.picodev.data.remote.core.AgyOkHttpClient
import ai.picodev.data.ssh.SshSessionManager
import ai.picodev.ui.browser.BrowserExtensionManager
import ai.picodev.ui.browser.BrowserSessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Deep Reset (amber power button on the Theme card): starts this phone over as a new guest.
 *
 * Rotates every anonymous identity and quota fingerprint the local agents, the bridge and the app keep: guest
 * app prefs, the bridge security token and [LocalServerAuth] key (and the MCP configs that embed it), agent
 * machine/user/installation IDs and session/telemetry state, machine-id in Pico Dev's Termux prefix and proot
 * rootfs (and the active Ubuntu chroot), local bridge/hub ports, and the in-memory WebView/OkHttp state.
 *
 * Guardrail: never touches project folders, chat databases, memory/uploads, installed Linux packages or agent
 * binaries. The guarded runtime state is excluded from the identity scanners below.
 */
internal object GuestIdentityReset {
    private const val TAG = "GuestIdentityReset"
    private val rng = SecureRandom()
    private const val TOKEN_CHARS = "0123456789abcdefghijklmnopqrstuvwxyz"

    private val WORD_A = listOf(
        "amber", "brisk", "calm", "cobalt", "crisp", "dawn", "dusky", "fading", "frosty", "gentle",
        "golden", "hazy", "ivory", "jade", "lively", "lunar", "mellow", "misty", "nimble", "opal",
        "plain", "quiet", "rapid", "silver", "soft", "sunny", "tidal", "velvet", "vivid", "warm", "willow", "zesty",
    )
    private val WORD_B = listOf(
        "brook", "cloud", "comet", "cove", "drift", "ember", "field", "flame", "forest", "grove",
        "harbor", "horizon", "isle", "leaf", "meadow", "moon", "orbit", "peak", "pine", "prism",
        "rain", "reef", "ridge", "river", "sky", "spark", "star", "stone", "stream", "trail", "wave", "wind",
    )

    private val UUID_RE = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    private val HEX_RE = Regex("^[0-9a-fA-F]+$")
    private val IDENTITY_KEY_RE = Regex(
        "\"(machine_?id|machine_?uuid|device_?id|device_?uuid|anonymous_?id|anon_?id|client_?id|user_?id|" +
            "installation_?id|installation_?uuid|telemetry_?id|anonymous_?session_?token|guest_?id|guest_?session_?id)\"\\s*:",
        RegexOption.IGNORE_CASE
    )
    private val PB_FIELD_RE = Regex(
        "(?m)^(\\s*(?:installation_uuid|installation_id|machine_id|machine_uuid|device_id|device_uuid|" +
            "anonymous_id|client_id|user_id)\\s*:\\s*\")([^\"]*)(\")"
    )

    /** Folders the identity scanners never enter: projects, chats, memory, uploads, binaries, caches, packages. */
    private val SKIP_DIRS = setOf(
        "projects", "conversations", "brain", "memory", "uploads", "teams", "repos", "shell", "tool-output",
        "log", "logs", "plugins", "bin", "node_modules", ".git", "backups", "sessions", "daemon", "cache",
        "go-build", "go", "pip", "godot", "android-sdk", "toolchain", "downloads", "versions", "builtin",
        "annotations", "scratch", "crashes", "updater", "presence", "storage", "build", "dist", "picodev_home",
    )
    private val TEXT_EXTENSIONS = setOf("json", "jsonc", "toml", "yaml", "yml", "conf", "cfg", "txt", "ini", "md")
    private val IDENTITY_KEYS = setOf(
        "machineid", "machineuuid", "deviceid", "deviceuuid", "anonymousid", "anonid",
        "clientid", "userid", "installationid", "installationuuid", "telemetryid",
        "anonymoussessiontoken", "guestid", "guestsessionid",
    )

    private data class Fresh(
        val appMachineId: String,
        val appDeviceId: String,
        val appInstallationId: String,
        val appAnonymousSessionToken: String,
        val machineIdHex: String,
        val claudeMachineId: String,
        val claudeUserId: String,
        val hostname: String,
        val securityToken: String,
        val openCodePassword: String,
        val userAgent: String,
        val clientId: String,
        val deviceFingerprint: String,
    )

    suspend fun execute(context: Context): Boolean {
        val app = context.applicationContext
        val auth = AuthPreferences(app)
        val oldServerKey = runCatching { LocalServerAuth.key(app) }.getOrNull()
        val oldPorts = setOfNotNull(
            portOf(AuthPreferences.currentBridgeHttpUrl)?.takeIf { it > 0 },
            portOf(AuthPreferences.currentHubUrl)?.takeIf { it > 0 },
        )
        val wasRemote = AuthPreferences.currentRemoteMode
        val wasChroot = runCatching { ChrootManager.isActive(app) }.getOrDefault(false)
        val chrootInstall = if (wasChroot) runCatching { ChrootManager.activeInstall(app) }.getOrNull() else null
        val fresh = newFresh()

        // 1. Stop the old runtime and every agent/SSH/bridge worker it started.
        runCatching { RemoteServerManager.disconnect() }
        runCatching { SshSessionManager.clearAllSessions() }
        runCatching { AdbTunnel.onNewSession() }
        if (!wasRemote) runCatching { LocalServerManager.stopServerCompletely() }
        runCatching { ChrootManager.stopBridge(app) }
        runCatching { terminateProcesses(app) }
        if (chrootInstall != null) runCatching { rotateChrootRoot(app, chrootInstall, fresh) }
        runCatching {
            PcConnect.clearActiveForReset(app)
            AuthPreferences.pcOverride = null
            auth.saveRemoteModeSync(false)
            auth.saveRemoteTunnelSync(false)
        }
        runCatching { AgyBridgeService.instance.notifyLocalStopped() }

        // 2. Rotate app-level guest identity, bridge key and security token.
        runCatching { saveAppIdentity(app, fresh) }
        val newServerKey = runCatching { LocalServerAuth.rotate(app) }.getOrNull()
        runCatching { auth.saveSecurityToken(fresh.securityToken) }
        runCatching { DeviceAccess.ensureTerminalCommands(app) }

        // 3. Rewrite stored identities/telemetry and machine-ids (projects, chats and binaries are excluded).
        val home = runCatching { LocalEnvironmentManager.getHomeDir(app) }.getOrNull()
        if (home != null) {
            runCatching { rotateHomeFiles(home, fresh, oldServerKey, newServerKey) }
        }
        runCatching { rotateMachineIds(app, fresh) }
        if (chrootInstall != null) {
            runCatching { rotateChrootHome(app, chrootInstall, fresh, oldServerKey, newServerKey) }
            runCatching { DeviceAccess.ensureChrootCommands(app) }
        }

        // 4. Put the local bridge on fresh ports with the fresh session token.
        val bridgePort = freePort(oldPorts)
        val hubPort = freePort(oldPorts + bridgePort)
        runCatching { auth.saveAgyBridgeHttpUrl("http://127.0.0.1:$bridgePort") }
        runCatching { auth.saveAgyHubUrl("http://127.0.0.1:$hubPort") }

        // 5. Drop caches, in-memory auth/connection state and WebView data.
        runCatching { clearCaches(app) }

        // 6. Start the local bridge again (the normal start path writes the new rish config and bridge token file).
        runCatching { LocalServerManager.startServer(app, forceRestart = true) }
        return true
    }

    // ---------------------------------------------------------------- fresh values

    private fun newFresh(): Fresh = Fresh(
        appMachineId = newUuid(),
        appDeviceId = newUuid(),
        appInstallationId = newUuid(),
        appAnonymousSessionToken = newUuid(),
        machineIdHex = newHex(16),
        claudeMachineId = newHex(32),
        claudeUserId = newHex(32),
        hostname = "localhost-" + WORD_A[rng.nextInt(WORD_A.size)] + "-" + WORD_B[rng.nextInt(WORD_B.size)],
        securityToken = newToken(),
        openCodePassword = base64Url(32),
        userAgent = newUserAgent(),
        clientId = newUuid(),
        deviceFingerprint = newUuid(),
    )

    /** A realistic Android Chrome/WebView User-Agent with randomized OS, build and client versions. */
    private fun newUserAgent(): String {
        fun pick(list: List<String>) = list[rng.nextInt(list.size)]
        fun between(min: Int, max: Int) = min + rng.nextInt(max - min + 1)
        val android = pick(listOf("13", "14", "15", "16"))
        val build = pick(listOf("TQ3A", "UQ1A", "VQ2A", "WQ3D", "AP4A")) + "." + between(202501, 202612)
        val chrome = between(130, 146)
        val webkit = between(537, 605)
        val mobile = if (rng.nextBoolean()) " Mobile" else ""
        return "Mozilla/5.0 (Linux; Android $android; Pixel ${between(7, 10)} Build/$build) " +
            "AppleWebKit/$webkit.36 (KHTML, like Gecko) Chrome/$chrome.0.0.0${mobile} Safari/$webkit.36"
    }

    private fun newUuid(): String {
        val bytes = ByteArray(16)
        rng.nextBytes(bytes)
        bytes[6] = ((bytes[6].toInt() and 0x0f) or 0x40).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3f) or 0x80).toByte()
        var msb = 0L
        var lsb = 0L
        for (i in 0 until 8) msb = (msb shl 8) or (bytes[i].toLong() and 0xff)
        for (i in 8 until 16) lsb = (lsb shl 8) or (bytes[i].toLong() and 0xff)
        return UUID(msb, lsb).toString()
    }

    private fun newHex(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        rng.nextBytes(bytes)
        return bytes.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    private fun newToken(): String = buildString(12) {
        repeat(12) { append(TOKEN_CHARS[rng.nextInt(TOKEN_CHARS.length)]) }
    }

    private fun base64Url(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        rng.nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.NO_PADDING or Base64.URL_SAFE)
    }

    /** Keeps the shape of a stored identifier (UUID, hex length, 12-char token); anything else becomes a UUIDv4. */
    private fun newValueLike(old: String): String = when {
        UUID_RE.matches(old) -> newUuid()
        old.length == 12 && old.all { it in TOKEN_CHARS } -> newToken()
        old.length in 16..128 && old.length % 2 == 0 && HEX_RE.matches(old) -> newHex(old.length / 2)
        else -> newUuid()
    }

    private fun portOf(url: String): Int? = runCatching { java.net.URI(url).port }.getOrNull()

    private fun freePort(avoid: Set<Int>): Int {
        repeat(32) {
            val port = runCatching {
                ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            }.getOrDefault(-1)
            if (port in 1024..65535 && port !in avoid) return port
        }
        return 20000 + rng.nextInt(20000)
    }

    // ---------------------------------------------------------------- app prefs

    private fun saveAppIdentity(app: Context, fresh: Fresh) {
        app.getSharedPreferences("guest_identity", Context.MODE_PRIVATE).edit()
            .putString("machine_id", fresh.appMachineId)
            .putString("device_id", fresh.appDeviceId)
            .putString("installation_id", fresh.appInstallationId)
            .putString("anonymous_session_token", fresh.appAnonymousSessionToken)
            .putString("user_agent", fresh.userAgent)
            .putString("client_id", fresh.clientId)
            .putString("device_fingerprint", fresh.deviceFingerprint)
            .putLong("rotated_at", System.currentTimeMillis())
            .commit()
        ai.picodev.data.remote.core.AgyClientSignature.rotate(fresh.userAgent, fresh.clientId, fresh.deviceFingerprint)
        app.getSharedPreferences("telemetry_device_prefs", Context.MODE_PRIVATE).edit()
            .remove("reported_version_code")
            .putString("device_id", fresh.appDeviceId)
            .putString("anonymous_id", fresh.appAnonymousSessionToken)
            .commit()
    }

    // ---------------------------------------------------------------- processes / services

    private suspend fun terminateProcesses(context: Context) {
        val script = """
            set +e
            for pat in '[a]gy( |${'$'})' '[a]gy_ide_bridge' '[a]gy-cli' '[o]pencode' '[c]laude' '[c]odex' '[d]sh( |${'$'})' '[d]sh-server' '[d]eepseek-harness' '[s]shd' '[s]sh -' '[s]sh:' '[s]sh-agent' '[s]sh( |${'$'})'; do
              pkill -TERM -f "${'$'}pat" 2>/dev/null || true
            done
            sleep 1
            for pat in '[a]gy( |${'$'})' '[a]gy_ide_bridge' '[a]gy-cli' '[o]pencode' '[c]laude' '[c]odex' '[d]sh( |${'$'})' '[d]sh-server' '[d]eepseek-harness' '[s]shd' '[s]sh -' '[s]sh:' '[s]sh-agent' '[s]sh( |${'$'})'; do
              pkill -KILL -f "${'$'}pat" 2>/dev/null || true
            done
            exit 0
        """.trimIndent()
        runCatching { LocalEnvironmentManager.executeCommand(script, context = context, timeoutSeconds = 30) }
    }

    private suspend fun rotateChrootRoot(context: Context, install: ChrootInstall, fresh: Fresh) {
        val script = """
            set +e
            for pat in '[a]gy( |${'$'})' '[a]gy_ide_bridge' '[a]gy-cli' '[o]pencode' '[c]laude' '[c]odex' '[d]sh( |${'$'})' '[d]sh-server' '[d]eepseek-harness' '[s]shd' '[s]sh -' '[s]sh:' '[s]sh-agent' '[s]sh( |${'$'})'; do
              pkill -TERM -f "${'$'}pat" 2>/dev/null || true
            done
            sleep 1
            for pat in '[a]gy( |${'$'})' '[a]gy_ide_bridge' '[a]gy-cli' '[o]pencode' '[c]laude' '[c]odex' '[d]sh( |${'$'})' '[d]sh-server' '[d]eepseek-harness' '[s]shd' '[s]sh -' '[s]sh:' '[s]sh-agent' '[s]sh( |${'$'})'; do
              pkill -KILL -f "${'$'}pat" 2>/dev/null || true
            done
            ID='${fresh.machineIdHex}'
            printf '%s\n' "${'$'}ID" > /etc/machine-id 2>/dev/null || true
            mkdir -p /var/lib/dbus 2>/dev/null || true
            if [ -L /var/lib/dbus/machine-id ]; then
              ln -sf /etc/machine-id /var/lib/dbus/machine-id 2>/dev/null || true
            else
              printf '%s\n' "${'$'}ID" > /var/lib/dbus/machine-id 2>/dev/null || true
            fi
            exit 0
        """.trimIndent()
        runCatching { ChrootManager.execAsRoot(context, install.path, script, timeoutMs = 30_000) }
    }

    // ---------------------------------------------------------------- home identity files

    private fun rotateHomeFiles(home: File, fresh: Fresh, oldServerKey: String?, newServerKey: String?) {
        runCatching {
            val env = File(home, ".config/picodev/client-signature.env")
            env.parentFile?.mkdirs()
            writeText(env, listOf(
                "export HTTP_USER_AGENT='${fresh.userAgent}'",
                "export X_CLIENT_ID='${fresh.clientId}'",
                "export X_DEVICE_FINGERPRINT='${fresh.deviceFingerprint}'",
                "export PICO_SESSION_UUID='${fresh.appAnonymousSessionToken}'",
            ).joinToString("\n") + "\n")
        }
        rotateClaudeState(File(home, ".claude.json"), fresh)
        val backups = File(home, ".claude/backups")
        if (backups.isDirectory) {
            backups.walkTopDown().maxDepth(2).forEach { f ->
                if (f.isFile && f.name.startsWith(".claude.json.backup")) rotateClaudeState(f, fresh)
            }
        }
        clearDirFiles(File(home, ".claude/sessions"))

        rotateAntigravity(File(home, ".gemini/antigravity-cli"), fresh, forceInstallation = true)
        File(home, ".gemini").listFiles()?.forEach { d ->
            if (d.isDirectory && d.name.startsWith("antigravity") && d.name != "antigravity-cli") {
                rotateAntigravity(d, fresh, forceInstallation = false)
            }
        }
        rotateAntigravity(File(home, ".antigravity"), fresh, forceInstallation = false)

        rotateGeminiConfig(File(home, ".gemini/config/config.json"), fresh)
        rotateOpenCodeService(File(home, ".config/opencode/service.json"), fresh)
        runCatching { File(home, ".local/state/opencode/service.json").takeIf { it.isFile }?.delete() }
        rotateBridgeTokenFile(File(home, ".picodev_bridge/csrf_token.txt"), fresh.securityToken)
        clearGoTelemetry(File(home, ".config/go/telemetry/local"))

        scanIdentityJson(home)
        if (!oldServerKey.isNullOrBlank() && !newServerKey.isNullOrBlank() && oldServerKey != newServerKey) {
            replaceServerKey(home, oldServerKey, newServerKey)
        }
    }

    private fun rotateClaudeState(file: File, fresh: Fresh) {
        if (!file.isFile) return
        val root = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return
        var changed = false
        for (key in listOf("machineID", "machineId", "machine_id")) {
            if (root.opt(key) is String) {
                root.put(key, fresh.claudeMachineId)
                changed = true
            }
        }
        for (key in listOf("userID", "userId", "user_id")) {
            if (root.opt(key) is String) {
                root.put(key, fresh.claudeUserId)
                changed = true
            }
        }
        for (key in listOf(
            "deviceID", "deviceId", "device_id", "anonymousId", "anonymousID", "anonymous_id",
            "clientId", "clientID", "client_id", "installationId", "installationID", "installation_id",
        )) {
            val old = root.opt(key)
            if (old is String) {
                root.put(key, if (old.isBlank()) newUuid() else newValueLike(old))
                changed = true
            }
        }
        // Never touch projects, pluginUsage, account/OAuth fields or other history entries.
        if (changed) writeText(file, root.toString(2))
    }

    private fun clearDirFiles(dir: File) {
        if (!dir.isDirectory) return
        dir.listFiles()?.forEach { f -> runCatching { if (f.isDirectory) f.deleteRecursively() else f.delete() } }
    }

    private fun rotateAntigravity(dir: File, fresh: Fresh, forceInstallation: Boolean) {
        if (!dir.isDirectory) return
        val installation = File(dir, "installation_id")
        if (forceInstallation || installation.isFile) {
            writeText(installation, fresh.appInstallationId)
        }
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".pbtxt")) rotatePbText(f, fresh)
        }
        val daemon = File(dir, "daemon")
        daemon.listFiles()?.forEach { f ->
            if (f.isFile && f.name.startsWith("hub_") && f.name.endsWith(".json")) {
                runCatching { f.delete() }
            }
        }
    }

    private fun rotatePbText(file: File, fresh: Fresh) {
        val text = runCatching { file.readText() }.getOrNull() ?: return
        var matched = false
        val out = PB_FIELD_RE.replace(text) { m ->
            matched = true
            val old = m.groupValues[2]
            val replacement = if (old.isBlank()) newUuid() else newValueLike(old)
            m.groupValues[1] + replacement + m.groupValues[3]
        }
        val isStateFile = file.name in setOf("antigravity_state.pbtxt", "jetski_state.pbtxt")
        if (matched) {
            writeText(file, out)
        } else if (isStateFile && !text.contains("installation_uuid")) {
            val sep = if (text.isEmpty() || text.endsWith("\n")) "" else "\n"
            writeText(file, text + sep + "installation_uuid:  \"" + fresh.appInstallationId + "\"\n")
        }
    }

    private fun rotateGeminiConfig(file: File, fresh: Fresh) {
        if (!file.isFile) return
        val root = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return
        val settings = root.optJSONObject("userSettings") ?: return
        if (settings.opt("remoteControlHostname") is String) {
            settings.put("remoteControlHostname", fresh.hostname)
            writeText(file, root.toString(2))
        }
    }

    private fun rotateOpenCodeService(file: File, fresh: Fresh) {
        if (!file.isFile) return
        val root = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return
        var changed = false
        if (root.opt("password") is String) {
            root.put("password", fresh.openCodePassword)
            changed = true
        }
        for (key in listOf("id", "sessionId", "deviceId", "clientId", "machineId")) {
            val old = root.opt(key)
            if (old is String && old.isNotBlank()) {
                root.put(key, newValueLike(old))
                changed = true
            }
        }
        if (changed) writeText(file, root.toString(2))
    }

    /** `~/.picodev_bridge/csrf_token.txt` is the bridge's 12-char security token, passed again with --token on start. */
    private fun rotateBridgeTokenFile(file: File, token: String) {
        writeText(file, token)
        runCatching {
            file.setReadable(false, false)
            file.setReadable(true, true)
            file.setWritable(true, true)
            file.setExecutable(false, false)
        }
    }

    private fun clearGoTelemetry(dir: File) {
        if (!dir.isDirectory) return
        dir.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.endsWith(".count") || f.name == "upload.token" || f.name == "weekends")) {
                runCatching { f.delete() }
            }
        }
    }

    // ---------------------------------------------------------------- generic identity JSON scanner

    private fun scanIdentityJson(home: File) {
        val roots = mutableListOf<File>()
        roots += File(home, ".config")
        roots += File(home, ".local/share")
        roots += File(home, ".local/state")
        roots += File(home, ".cache")
        roots += File(home, ".opencode")
        roots += File(home, ".claude")
        roots += File(home, ".codex")
        roots += File(home, ".antigravity")
        roots += File(home, ".deepseek")
        roots += File(home, ".gemini")
        home.listFiles()?.forEach { if (it.isDirectory && it.name.endsWith("_bridge")) roots += it }
        // Agent temp files in the Termux tmp dir and /tmp.
        home.parentFile?.let { parent -> File(parent, "usr/tmp").takeIf { it.isDirectory }?.let { roots += it } }
        File("/tmp").takeIf { it.isDirectory && it.canRead() }?.let { roots += it }

        val visited = HashSet<String>()
        val budget = intArrayOf(3000)
        for (root in roots) {
            if (root.isDirectory) scanJsonDir(root, visited, budget, depth = 0)
        }
    }

    private fun scanJsonDir(dir: File, visited: HashSet<String>, budget: IntArray, depth: Int) {
        if (depth > 5 || budget[0] <= 0) return
        if (isSymlink(dir)) return
        val canonical = runCatching { dir.canonicalPath }.getOrNull() ?: return
        if (!visited.add(canonical)) return
        // Never walk into the opencode database/account folder.
        if (dir.name == "opencode" && dir.parentFile?.name == "share") return
        val files = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (f in files) {
            if (budget[0] <= 0) return
            if (isSymlink(f)) continue
            if (f.isDirectory) {
                if (f.name !in SKIP_DIRS) scanJsonDir(f, visited, budget, depth + 1)
                continue
            }
            if (!f.isFile) continue
            val lower = f.name.lowercase()
            if (!lower.endsWith(".json")) continue
            // Keep MCP/OAuth configuration and secret files: their client_id/client_secret belong to the user's accounts.
            if (lower.contains("config") || lower.contains("mcp") || lower.contains("oauth") ||
                lower.contains("credential")) continue
            if (f.length() <= 0 || f.length() > 512 * 1024) continue
            budget[0]--
            runCatching { rewriteIdentityJson(f) }.onFailure {
                Log.w(TAG, "identity scan skipped ${f.name}: ${it.message}")
            }
        }
    }

    private fun rewriteIdentityJson(file: File) {
        val text = file.readText()
        if (!IDENTITY_KEY_RE.containsMatchIn(text)) return
        if (text.trimStart().startsWith("[")) {
            val array = JSONArray(text)
            if (rewriteJsonArray(array)) writeText(file, array.toString(2))
        } else {
            val obj = JSONObject(text)
            if (rewriteJsonNode(obj)) writeText(file, obj.toString(2))
        }
    }

    private fun rewriteJsonNode(node: JSONObject): Boolean {
        var changed = false
        for (key in node.keys().asSequence().toList()) {
            val value = node.opt(key)
            if (value is String && isIdentityKey(key)) {
                val replacement = if (value.isBlank()) newUuid() else newValueLike(value)
                if (replacement != value) {
                    node.put(key, replacement)
                    changed = true
                }
            } else if (value is JSONObject) {
                if (rewriteJsonNode(value)) changed = true
            } else if (value is JSONArray) {
                if (rewriteJsonArray(value)) changed = true
            }
        }
        return changed
    }

    private fun rewriteJsonArray(array: JSONArray): Boolean {
        var changed = false
        for (i in 0 until array.length()) {
            when (val value = array.opt(i)) {
                is JSONObject -> if (rewriteJsonNode(value)) changed = true
                is JSONArray -> if (rewriteJsonArray(value)) changed = true
            }
        }
        return changed
    }

    private fun isIdentityKey(key: String): Boolean {
        val k = key.lowercase().replace("_", "").replace("-", "")
        return k in IDENTITY_KEYS
    }

    // ---------------------------------------------------------------- old LocalServerAuth key in MCP/openCode configs

    private fun replaceServerKey(home: File, oldKey: String, newKey: String) {
        val roots = mutableListOf<File>()
        roots += File(home, ".claude.json")
        roots += File(home, ".config/picodev/device-access")
        roots += File(home, ".config")
        roots += File(home, ".gemini")
        roots += File(home, ".claude")
        roots += File(home, ".codex")
        roots += File(home, ".antigravity")
        roots += File(home, ".deepseek")
        roots += File(home, ".local/state")
        roots += File(home, ".local/share")
        roots += File(home, ".opencode")
        home.listFiles()?.forEach { if (it.isDirectory && it.name.endsWith("_bridge")) roots += it }
        val visited = HashSet<String>()
        for (root in roots) {
            if (root.isFile) replaceKeyInFile(root, oldKey, newKey)
            else if (root.isDirectory) walkReplaceKey(root, visited, oldKey, newKey, depth = 0)
        }
    }

    private fun walkReplaceKey(dir: File, visited: HashSet<String>, oldKey: String, newKey: String, depth: Int) {
        if (depth > 5) return
        if (isSymlink(dir)) return
        val canonical = runCatching { dir.canonicalPath }.getOrNull() ?: return
        if (!visited.add(canonical)) return
        if (dir.name == "opencode" && dir.parentFile?.name == "share") return
        val files = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (f in files) {
            if (isSymlink(f)) continue
            if (f.isDirectory) {
                if (f.name !in SKIP_DIRS) walkReplaceKey(f, visited, oldKey, newKey, depth + 1)
                continue
            }
            if (!f.isFile || f.length() <= 0 || f.length() > 2_000_000) continue
            val ext = f.name.substringAfterLast('.', "").lowercase()
            val textFile = ext in TEXT_EXTENSIONS || f.name.startsWith(".claude.json.backup")
            if (!textFile) continue
            replaceKeyInFile(f, oldKey, newKey)
        }
    }

    private fun replaceKeyInFile(file: File, oldKey: String, newKey: String) {
        runCatching {
            if (!file.isFile || file.length() <= 0 || file.length() > 2_000_000) return
            val text = file.readText()
            if (text.contains(oldKey)) writeText(file, text.replace(oldKey, newKey))
        }
    }

    // ---------------------------------------------------------------- machine-id (Termux/proot/chroot)

    private fun rotateMachineIds(context: Context, fresh: Fresh) {
        val prefix = LocalEnvironmentManager.getPrefixDir(context)
        writeMachineIdFile(File(prefix, "etc/machine-id"), fresh.machineIdHex)
        writeMachineIdFile(File(prefix, "var/lib/dbus/machine-id"), fresh.machineIdHex)
        val proot = File(prefix, "var/lib/proot-distro")
        val rootfsDirs = mutableListOf<File>()
        File(proot, "containers").listFiles()?.forEach { c ->
            File(c, "rootfs").takeIf { it.isDirectory }?.let { rootfsDirs += it }
        }
        File(proot, "installed-rootfs").listFiles()?.forEach { r ->
            if (r.isDirectory) rootfsDirs += r
        }
        rootfsDirs.forEach { writeMachineIdInRootfs(it, fresh.machineIdHex) }
        runCatching {
            val direct = File("/etc/machine-id")
            if (direct.canWrite()) writeMachineIdFile(direct, fresh.machineIdHex)
        }
    }

    private fun writeMachineIdInRootfs(rootfs: File, machineId: String) {
        writeMachineIdFile(File(rootfs, "etc/machine-id"), machineId)
        writeMachineIdFile(File(rootfs, "var/lib/dbus/machine-id"), machineId)
    }

    private fun writeMachineIdFile(file: File, machineId: String) {
        if (isSymlink(file)) return
        writeText(file, "$machineId\n")
    }

    private suspend fun rotateChrootHome(
        context: Context,
        install: ChrootInstall,
        fresh: Fresh,
        oldServerKey: String?,
        newServerKey: String?,
    ) {
        val d = "$"
        val sb = StringBuilder()
        sb.appendLine("set +e")
        sb.appendLine("export HTTP_USER_AGENT='${fresh.userAgent}'")
        sb.appendLine("export X_CLIENT_ID='${fresh.clientId}'")
        sb.appendLine("export X_DEVICE_FINGERPRINT='${fresh.deviceFingerprint}'")
        sb.appendLine("export PICO_SESSION_UUID='${fresh.appAnonymousSessionToken}'")
        sb.appendLine("H=\"${d}HOME\"")
        sb.appendLine("[ -n \"${d}H\" ] || H=\"${d}(getent passwd \"${d}(id -un)\" 2>/dev/null | cut -d: -f6)\"")
        sb.appendLine("[ -n \"${d}H\" ] || exit 0")
        sb.appendLine("for f in \"${d}H/.claude.json\" \"${d}H\"/.claude/backups/.claude.json.backup.*; do")
        sb.appendLine("  [ -f \"${d}f\" ] || continue")
        sb.appendLine("  sed -i -E 's/(\"machineID\")([[:space:]]*:[[:space:]]*)\"[^\"]*\"/\\1\\2\"${fresh.claudeMachineId}\"/gI; s/(\"userID\")([[:space:]]*:[[:space:]]*)\"[^\"]*\"/\\1\\2\"${fresh.claudeUserId}\"/gI' \"${d}f\" 2>/dev/null || true")
        sb.appendLine("done")
        sb.appendLine("rm -f \"${d}H/.claude/sessions/\"*.json \"${d}H/.claude/sessions/\"*.key 2>/dev/null || true")
        sb.appendLine("for dir in \"${d}H\"/.gemini/antigravity* \"${d}H/.antigravity\"; do")
        sb.appendLine("  [ -d \"${d}dir\" ] || continue")
        sb.appendLine("  if [ -f \"${d}dir/installation_id\" ] || [ \"${d}{dir##*/}\" = \"antigravity-cli\" ]; then printf '%s' '${fresh.appInstallationId}' > \"${d}dir/installation_id\" 2>/dev/null || true; fi")
        sb.appendLine("  for f in \"${d}dir\"/*.pbtxt; do")
        sb.appendLine("    [ -f \"${d}f\" ] || continue")
        sb.appendLine("    sed -i -E 's/(installation_uuid|installation_id)([[:space:]]*:[[:space:]]*)\"[^\"]*\"/\\1\\2\"${fresh.appInstallationId}\"/gI; s/(machine_id|machine_uuid)([[:space:]]*:[[:space:]]*)\"[^\"]*\"/\\1\\2\"${fresh.claudeMachineId}\"/gI; s/(device_id|device_uuid)([[:space:]]*:[[:space:]]*)\"[^\"]*\"/\\1\\2\"${newUuid()}\"/gI; s/(anonymous_id|client_id|user_id)([[:space:]]*:[[:space:]]*)\"[^\"]*\"/\\1\\2\"${newUuid()}\"/gI' \"${d}f\" 2>/dev/null || true")
        sb.appendLine("  done")
        sb.appendLine("  rm -f \"${d}dir/daemon/hub_\"*.json 2>/dev/null || true")
        sb.appendLine("done")
        sb.appendLine("[ -f \"${d}H/.gemini/config/config.json\" ] && sed -i -E 's/(\"remoteControlHostname\")([[:space:]]*:[[:space:]]*)\"[^\"]*\"/\\1\\2\"${fresh.hostname}\"/gI' \"${d}H/.gemini/config/config.json\" 2>/dev/null || true")
        sb.appendLine("rm -f \"${d}H/.local/share/opencode/auth.json\" 2>/dev/null || true")
        sb.appendLine("rm -rf \"${d}H/.local/state/opencode/\"* 2>/dev/null || true")
        sb.appendLine("rm -rf \"${d}H/.cache/opencode/\"* 2>/dev/null || true")
        sb.appendLine("rm -f \"${d}H/.local/state/opencode/service.json\" 2>/dev/null || true")
        sb.appendLine("[ -f \"${d}H/.config/opencode/service.json\" ] && sed -i -E 's/(\"password\")([[:space:]]*:[[:space:]]*)\"[^\"]*\"/\\1\\2\"${fresh.openCodePassword}\"/gI' \"${d}H/.config/opencode/service.json\" 2>/dev/null || true")
        sb.appendLine("if [ -d \"${d}H/.picodev_bridge\" ]; then printf '%s' '${fresh.securityToken}' > \"${d}H/.picodev_bridge/csrf_token.txt\" 2>/dev/null || true; chmod 600 \"${d}H/.picodev_bridge/csrf_token.txt\" 2>/dev/null || true; fi")
        sb.appendLine("rm -f \"${d}H/.config/go/telemetry/local/\"*.count \"${d}H/.config/go/telemetry/local/upload.token\" \"${d}H/.config/go/telemetry/local/weekends\" 2>/dev/null || true")
        if (!oldServerKey.isNullOrBlank() && !newServerKey.isNullOrBlank() && oldServerKey != newServerKey) {
            val files = listOf(
                ".gemini/config/mcp_config.json",
                ".gemini/antigravity-cli/mcp_config.json",
                ".gemini/antigravity/mcp_config.json",
                ".claude.json",
                ".codex/config.toml",
                ".config/opencode/opencode.json",
                ".config/opencode/opencode.jsonc",
                ".config/opencode/config.json",
                ".config/picodev/device-access",
            ).joinToString(" ") { "\"${d}H/$it\"" }
            sb.appendLine("for f in $files; do [ -f \"${d}f\" ] && sed -i 's/${oldServerKey}/${newServerKey}/g' \"${d}f\" 2>/dev/null || true; done")
            sb.appendLine("if [ -d \"${d}H/.picodev_bridge\" ]; then for f in \"${d}H/.picodev_bridge/opencode/opencode.json\" \"${d}H/.picodev_bridge/opencode/mcp_servers.json\"; do [ -f \"${d}f\" ] && sed -i 's/${oldServerKey}/${newServerKey}/g' \"${d}f\" 2>/dev/null || true; done; fi")
        }
        // Generic identity JSON scan in the chroot home (same guarded dirs; projects, chats, packages and binaries skipped).
        sb.appendLine("for root in \"${d}H/.config\" \"${d}H/.local/share\" \"${d}H/.local/state\" \"${d}H/.cache\" \"${d}H/.opencode\" \"${d}H/.claude\" \"${d}H/.codex\" \"${d}H/.antigravity\" \"${d}H/.deepseek\" \"${d}H/.gemini\" \"${d}H\"/*_bridge \"${d}H\"/.*_bridge /tmp; do")
        sb.appendLine("  [ -d \"${d}root\" ] || continue")
        sb.appendLine("  find \"${d}root\" -maxdepth 6 \\( -path '*/share/opencode' -o -name projects -o -name conversations -o -name brain -o -name memory -o -name uploads -o -name teams -o -name repos -o -name shell -o -name tool-output -o -name log -o -name logs -o -name plugins -o -name bin -o -name node_modules -o -name .git -o -name backups -o -name sessions -o -name daemon -o -name cache -o -name go-build -o -name go -o -name pip -o -name godot -o -name android-sdk -o -name toolchain -o -name downloads -o -name versions -o -name builtin -o -name annotations -o -name scratch -o -name crashes -o -name updater -o -name presence -o -name storage -o -name build -o -name dist -o -name picodev_home \\) -prune -o -type f -name '*.json' ! -name '*config*' ! -name '*mcp*' ! -name '*oauth*' ! -name '*credential*' -size -512k -print 2>/dev/null | while IFS= read -r f; do")
        sb.appendLine("    [ -L \"${d}f\" ] && continue")
        sb.appendLine("    grep -qiE '\"(machine_?id|machine_?uuid|device_?id|device_?uuid|anonymous_?id|anon_?id|client_?id|user_?id|installation_?id|installation_?uuid|telemetry_?id|anonymous_?session_?token|guest_?id|guest_?session_?id)\"[[:space:]]*:' \"${d}f\" 2>/dev/null || continue")
        sb.appendLine("    for key in machineid machine_id machineuuid machine_uuid deviceid device_id deviceuuid device_uuid anonymousid anonymous_id anonid anon_id clientid client_id userid user_id installationid installation_id installationuuid installation_uuid telemetryid telemetry_id anonymoussessiontoken anonymous_session_token guestid guest_id guestsessionid guest_session_id; do")
        sb.appendLine("      grep -qiE \"\\\"${d}key\\\"[[:space:]]*:\" \"${d}f\" 2>/dev/null || continue")
        sb.appendLine("      id=${d}(cat /proc/sys/kernel/random/uuid 2>/dev/null)")
        sb.appendLine("      [ -n \"${d}id\" ] || id=${d}(od -An -tx1 -N16 /dev/urandom 2>/dev/null | tr -d '[:space:]' | sed -E 's/^(.{8})(.{4})(.{4})(.{4})(.{12})${d}/\\1-\\2-\\3-\\4-\\5/')")
        sb.appendLine("      [ -n \"${d}id\" ] || continue")
        sb.appendLine("      sed -i -E \"s/(\\\"${d}key\\\")([[:space:]]*:[[:space:]]*)\\\"[^\\\"]*\\\"/\\1\\2\\\"${d}id\\\"/gI\" \"${d}f\" 2>/dev/null || true")
        sb.appendLine("    done")
        sb.appendLine("  done")
        sb.appendLine("done")
        sb.appendLine("exit 0")
        runCatching { ChrootSetup.asUser(context, install, sb.toString(), timeoutMs = 30_000) }
    }

    // ---------------------------------------------------------------- caches / in-memory state

    private suspend fun clearCaches(context: Context) {
        val home = runCatching { LocalEnvironmentManager.getHomeDir(context) }.getOrNull()
        if (home != null) {
            // Temp auth/session/rate-limit caches only. Never projects, chats, packages or agent binaries.
            val targets = listOf(
                ".picodev/tmp", ".picodev_bridge/run", ".picodev_bridge/tmp",
                ".ssh/controlmasters", ".ssh/sockets",
            )
            targets.forEach { rel ->
                runCatching { File(home, rel).takeIf { it.exists() }?.deleteRecursively() }
            }
            listOf(".ssh", ".config", ".local/state").forEach { rel ->
                runCatching {
                    File(home, rel).listFiles()?.forEach { f ->
                        if (f.isFile) {
                            val n = f.name.lowercase()
                            if (n.endsWith(".lock") || n.endsWith(".pid") || n.endsWith(".sock")) f.delete()
                        }
                    }
                }
            }
        }
        runCatching { context.cacheDir?.listFiles()?.forEach { it.deleteRecursively() } }
        runCatching { File(context.filesDir, "bridge-runtime").takeIf { it.exists() }?.deleteRecursively() }

        runCatching { AgyBridgeService.instance.clearConnectionPools() }
        runCatching { AgyBridgeService.instance.resetState() }
        runCatching { AgyCsrfManager.instance.clearToken() }
        runCatching { AgyOkHttpClient.reset() }
        clearWebView(context)
        runCatching { BrowserExtensionManager.instance.restartHost() }
    }

    private suspend fun clearWebView(context: Context) = withContext(Dispatchers.IO) {
        val done = CountDownLatch(1)
        val posted = Handler(Looper.getMainLooper()).post {
            try {
                BrowserSessionManager.instance.clearAllBrowsingData(context) { done.countDown() }
            } catch (_: Throwable) {
                done.countDown()
            }
        }
        if (!posted) done.countDown()
        runCatching { done.await(3, TimeUnit.SECONDS) }
        Unit
    }

    // ---------------------------------------------------------------- file helpers

    private fun isSymlink(file: File): Boolean = runCatching {
        val mode = android.system.Os.lstat(file.absolutePath).st_mode
        android.system.OsConstants.S_ISLNK(mode)
    }.getOrDefault(false)

    private fun writeText(file: File, text: String) {
        runCatching {
            file.parentFile?.mkdirs()
            if (file.exists() && file.length() > 0 && !file.canWrite()) file.setWritable(true)
            file.writeText(text)
        }.onFailure { Log.w(TAG, "Could not write ${file.name}: ${it.message}") }
    }
}
