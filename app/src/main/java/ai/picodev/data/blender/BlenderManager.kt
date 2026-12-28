package ai.picodev.data.blender

import android.content.Context
import android.system.Os
import android.system.OsConstants
import android.util.Log
import ai.picodev.BuildConfig
import ai.picodev.data.androiddev.AndroidDevManager
import ai.picodev.data.local.LocalEnvironmentManager
import ai.picodev.data.local.StorageSpace
import ai.picodev.data.local.TermuxRelocation
import ai.picodev.data.local.UbuntuSetup
import ai.picodev.data.local.chroot.ChrootInstall
import ai.picodev.data.local.chroot.ChrootSetup
import ai.picodev.data.rea.ReaManager
import ai.picodev.i18n.L
import ai.picodev.ui.browser.PluginRepositories
import ai.picodev.ui.browser.PluginVersions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * Settings → Blender · 3D Modeling: installs Blender 4.0 with Xvfb, uv / uvx and the mcp-for-blender add-on in the
 * proot-distro Ubuntu container of the terminal, or in Pico Dev's Ubuntu chroot when that is the phone's runtime.
 * It also starts and stops the background Blender server agents talk to through `uvx mcp-for-blender`.
 *
 * Nothing ships in the APK: the setup script lives in the Pico-Dev-RSS repository
 * (blender/skills/blender/scripts) and is downloaded into $PREFIX/share/picodev-blender when needed. Every install
 * step runs `blender-setup.sh <step>`, the same script the Blender skill tells agents to run.
 */
object BlenderManager {
    private const val TAG = "BlenderManager"
    private const val PREFS = "blender_settings"

    /** Where the setup files come from (owner/repo@branch). */
    const val DEFAULT_SOURCE = ReaManager.DEFAULT_SOURCE
    private const val SCRIPTS_PATH = "blender/skills/blender/scripts"
    const val CONTAINER = ReaManager.CONTAINER
    /** The port the mcp-for-blender add-on listens on. */
    const val SERVER_PORT = 9876
    /** Where the setup files go in the Ubuntu chroot. */
    private val CHROOT_SHARE = ChrootSetup.shareDir("picodev-blender")

    /** One part of the setup, installed by `blender-setup.sh <step>`. [needs] are installed first when missing. */
    enum class Component(
        val step: String,
        private val labelText: () -> String,
        private val descriptionText: () -> String,
        val size: String
    ) {
        UV("uv", { L.blender.manager.uvAndUvxRunner }, { L.blender.manager.uvAndUvxRunnerDescription }, "≈60 MB"),
        BLENDER("blender", { L.blender.manager.blenderAndXvfb }, { L.blender.manager.blenderAndXvfbDescription }, "≈350 MB"),
        ADDON("addon", { L.blender.manager.blenderMcpAddon }, { L.blender.manager.blenderMcpAddonDescription }, "<1 MB");

        val label: String get() = labelText()
        val description: String get() = descriptionText()

        val needs: List<Component>
            get() = when (this) {
                UV, BLENDER -> emptyList()
                ADDON -> listOf(UV, BLENDER)
            }
    }

    data class State(
        val ready: Boolean = false,
        val bootstrapInstalled: Boolean = false,
        /** The tools live in the Ubuntu chroot (the phone's runtime), not in the terminal's proot container. */
        val chroot: Boolean = false,
        val source: String = DEFAULT_SOURCE,
        /** Version of the downloaded setup files, null when not downloaded. */
        val filesVersion: String? = null,
        /** Newer setup files seen in the source, or null. */
        val filesUpdate: String? = null,
        val installed: Set<Component> = emptySet(),
        val containerName: String? = null,
        val blenderVersion: String? = null,
        /** What is running (a [Component] step, "files", "batch", "doctor", "uninstall", "server-start", "server-stop", "status"). */
        val task: String? = null,
        val runId: Long = 0,
        val outputHidden: Boolean = false,
        val runtimePath: String? = null,
        val statusKnown: Boolean = true,
        val checkingSource: Boolean = false,
        val previousSource: Boolean = false,
        val stopping: Boolean = false,
        val doctorAt: Long? = null,
        val doctorPassed: Boolean = false,
        val doctorLog: List<String> = emptyList(),
        val installing: Component? = null,
        val batch: List<Component> = emptyList(),
        val batchIndex: Int = 0,
        val progress: String? = null,
        val log: List<String> = emptyList(),
        val logTask: String? = null,
        val message: String? = null,
        val isError: Boolean = false,
        /** The background Blender server is listening (or its process is alive). */
        val serverRunning: Boolean = false,
        val serverPid: Int? = null,
        val serverLog: String = ""
    ) {
        val filesReady: Boolean get() = filesVersion != null
        val requiredDone: Boolean get() = Component.entries.all { it in installed }
        val usable: Boolean get() = requiredDone
        val busy: Boolean get() = task != null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private lateinit var appContext: Context
    @Volatile private var job: Job? = null
    @Volatile private var runInstall: ChrootInstall? = null
    @Volatile private var stopJob: Job? = null
    private val wakeLock = ai.picodev.data.power.CpuLock("picodev:blender-setup")

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }

    private val prefs get() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------------- paths ----------------

    private val prefix get() = LocalEnvironmentManager.getPrefixDir(appContext)
    private val shareDir get() = File(prefix, "share/picodev-blender")
    private val pidFile get() = File(shareDir, ".task.pid")
    private val serverPidFile get() = File(shareDir, "server.pid")
    private val serverLogFile get() = File(shareDir, "server.log")
    private fun rootfs() = File(prefix, "var/lib/proot-distro/containers/$CONTAINER/rootfs")
    val setupScriptPath: String get() = File(shareDir, "blender-setup.sh").absolutePath

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        _state.update { it.copy(source = prefs.getString("source", null) ?: DEFAULT_SOURCE) }
    }

    fun setOutputHidden(run: Long, hidden: Boolean) = _state.update {
        if (it.runId == run) it.copy(outputHidden = hidden) else it
    }

    fun clearMessage() = _state.update { it.copy(message = null, isError = false) }

    private fun report(message: String, isError: Boolean = false) = _state.update { it.copy(message = message, isError = isError) }

    // ---------------- state ----------------

    /**
     * Re-reads what is installed, the setup files and the server state: only local files, cheap enough to poll. In the
     * Ubuntu chroot what is installed comes from the setup script (a root call), at most every [CHROOT_STATUS_MS]
     * unless [force].
     */
    fun refresh(force: Boolean = false) = scope.launch { refreshNow(force) }

    /** No su, copying or server operations from a passive Settings visit. */
    fun refreshPage() = scope.launch { if (!_state.value.busy) refreshNow(passive = true) }

    fun checkEnvironment() = runTask("status") {
        _state.update { it.copy(progress = L.common.checking) }
        refreshNow(force = true)
        if (!_state.value.statusKnown) report(L.settings.setup.unknown, isError = true)
    }

    private const val CHROOT_STATUS_MS = 15_000L
    @Volatile private var chrootStatus: Map<String, String>? = null
    @Volatile private var chrootStatusFor: String? = null
    @Volatile private var chrootStatusAt = 0L

    /** The setup script's `status` in [install] (cached); null when the chroot can't be asked. */
    private suspend fun chrootStatus(install: ChrootInstall, force: Boolean): Map<String, String>? {
        val fresh = chrootStatusFor == install.path && System.currentTimeMillis() - chrootStatusAt < CHROOT_STATUS_MS
        if (!force && fresh) return chrootStatus
        var status = ChrootSetup.status(appContext, install, CHROOT_SHARE, "blender-setup.sh")
        // the setup files were downloaded but never copied into this chroot (e.g. it became the runtime later)
        if (status == null && prefs.getString("files_source", _state.value.source) == _state.value.source &&
            File(shareDir, "blender-setup.sh").exists() && copyFilesToChroot(install)) {
            status = ChrootSetup.status(appContext, install, CHROOT_SHARE, "blender-setup.sh")
        }
        chrootStatus = status
        chrootStatusFor = install.path
        chrootStatusAt = System.currentTimeMillis()
        return status
    }

    private fun filesVersion(): String? = runCatching {
        JSONObject(File(shareDir, "files.json").readText()).optString("version").ifBlank { null }
    }.getOrNull()?.takeIf { File(shareDir, "blender-setup.sh").exists() }

    /** [refreshNow] for the Ubuntu chroot: everything from the setup script's status. */
    private suspend fun refreshChroot(install: ChrootInstall, force: Boolean, passive: Boolean) {
        val snapshot = if (passive) chrootStatus.takeIf { chrootStatusFor == install.path }
            else chrootStatus(install, force)
        val status = snapshot.orEmpty()
        val installed = buildSet {
            Component.entries.filter { status[it.step] == "yes" }.forEach { add(it) }
        }
        val filesVersion = filesVersion()
        val serverPid = status["server_pid"]?.trim()?.toIntOrNull()
        _state.update {
            it.copy(
                ready = true,
                bootstrapInstalled = true,
                chroot = true,
                runtimePath = install.path,
                doctorAt = it.doctorAt.takeIf { _ -> it.runtimePath == install.path },
                statusKnown = snapshot != null,
                filesVersion = filesVersion.takeIf { _ -> prefs.getString("files_source", it.source) == it.source },
                previousSource = filesVersion != null && prefs.getString("files_source", it.source) != it.source,
                filesUpdate = it.filesUpdate?.takeIf { v -> v != filesVersion },
                installed = installed,
                containerName = status["os"]?.ifBlank { null } ?: install.os,
                blenderVersion = status["blender_version"]?.ifBlank { null },
                serverRunning = status["server"] == "yes",
                serverPid = serverPid,
                serverLog = if (status["server"] == "yes") it.serverLog else ""
            )
        }
    }

    /**
     * Whether the downloaded setup files know the Ubuntu chroot (the manifest lists blender-chroot). Older ones only
     * know Termux and would run their Termux steps inside the chroot.
     */
    private fun filesSupportChroot(): Boolean = runCatching {
        val arr = JSONObject(File(shareDir, "files.json").readText()).optJSONArray("files")
        (0 until (arr?.length() ?: 0)).any { arr!!.getString(it) == "blender-chroot" }
    }.getOrDefault(false)

    private fun chrootFilesError(): String {
        val v = runCatching { JSONObject(File(shareDir, "files.json").readText()).optString("version") }.getOrNull()?.ifBlank { null }
        return L.blender.manager.theseSetupFilesVersionAreFrom(v ?: L.blender.manager.unknownVersion)
    }

    /** The downloaded setup files, copied into the chroot's [CHROOT_SHARE] (they run there). */
    private suspend fun copyFilesToChroot(install: ChrootInstall): Boolean {
        if (!filesSupportChroot()) return false
        val names = runCatching {
            val arr = JSONObject(File(shareDir, "files.json").readText()).optJSONArray("files")
            (0 until (arr?.length() ?: 0)).map { arr!!.getString(it) }
        }.getOrDefault(emptyList()).filter { Regex("[A-Za-z0-9._-]+").matches(it) } + "files.json"
        val r = ChrootSetup.copyIn(appContext, install, shareDir, names.distinct(), CHROOT_SHARE) { name -> !name.endsWith(".json") }
        if (!r.ok) Log.w(TAG, "copying the setup files into the chroot: ${r.message()}")
        return r.ok
    }

    private fun hasAddon(root: File): Boolean {
        val base = File(root, "root/.config/blender")
        return base.listFiles().orEmpty().any { ver ->
            File(ver, "scripts/addons/blender_mcp.py").exists() || File(ver, "extensions/user_default/blender_mcp.py").exists()
        }
    }

    private fun blenderConfigVersion(root: File): String? {
        val base = File(root, "root/.config/blender")
        return base.listFiles().orEmpty()
            .firstOrNull { File(it, "scripts/addons/blender_mcp.py").exists() || File(it, "scripts/addons").isDirectory }
            ?.name?.ifBlank { null }
    }

    private fun dpkgVersion(root: File, pkg: String): String? = runCatching {
        val status = File(root, "var/lib/dpkg/status")
        if (!status.exists()) return@runCatching null
        status.readText().split("\n\n").firstOrNull { block ->
            block.lineSequence().any { it.trim() == "Package: $pkg" }
        }?.lineSequence()?.firstOrNull { it.startsWith("Version:") }
            ?.substringAfter(':')?.trim()?.substringAfterLast(':')?.substringBefore('+')?.substringBefore('-')?.substringBefore('~')?.ifBlank { null }
    }.getOrNull()

    private fun isServerProcess(pid: Int): Boolean {
        if (pid <= 0) return false
        if (!File("/proc/$pid").exists()) return false
        val cmd = runCatching { File("/proc/$pid/cmdline").readBytes().toString(Charsets.UTF_8) }.getOrNull() ?: return false
        if (cmd.isBlank()) return false
        return cmd.contains("start_blender_mcp") || cmd.contains("xvfb-run") || cmd.contains("Xvfb")
    }

    private fun readLocalServerLog(): String {
        val file = serverLogFile
        if (!file.isFile) return ""
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val len = raf.length()
                val start = (len - 8192).coerceAtLeast(0)
                raf.seek(start)
                val bytes = ByteArray((len - start).toInt())
                raf.readFully(bytes)
                bytes.toString(Charsets.UTF_8)
            }
        }.getOrDefault("").trim()
    }

    private fun localServerPid(): Int? {
        val pid = runCatching { serverPidFile.readText().trim().toInt() }.getOrNull() ?: return null
        return pid.takeIf { isServerProcess(it) }
    }

    private suspend fun refreshNow(force: Boolean = false, passive: Boolean = false) {
        val ctx = appContext
        ChrootSetup.install()?.let { refreshChroot(it, force, passive); return }
        val root = rootfs()
        val bin = File(prefix, "bin")
        val installed = buildSet {
            if (File(root, "usr/local/bin/uvx").exists() && File(root, "usr/local/bin/uv").exists() &&
                File(bin, "uvx").exists() && File(bin, "uv").exists()) add(Component.UV)
            if (File(root, "usr/bin/blender").exists() && File(root, "usr/bin/xvfb-run").exists()) add(Component.BLENDER)
            if (hasAddon(root)) add(Component.ADDON)
        }
        val filesVersion = filesVersion()
        val pid = localServerPid()
        _state.update {
            it.copy(
                ready = true,
                bootstrapInstalled = LocalEnvironmentManager.isInstalled(ctx),
                chroot = false,
                runtimePath = null,
                doctorAt = it.doctorAt.takeIf { _ -> it.runtimePath == null },
                statusKnown = true,
                filesVersion = filesVersion.takeIf { _ -> prefs.getString("files_source", it.source) == it.source },
                previousSource = filesVersion != null && prefs.getString("files_source", it.source) != it.source,
                filesUpdate = it.filesUpdate?.takeIf { v -> v != filesVersion },
                installed = installed,
                containerName = runCatching {
                    File(root, "etc/os-release").readLines().firstOrNull { l -> l.startsWith(PRETTY_NAME_PREFIX) }
                        ?.substringAfter('=')?.trim('"')
                }.getOrNull(),
                blenderVersion = dpkgVersion(root, "blender") ?: blenderConfigVersion(root),
                serverRunning = pid != null,
                serverPid = pid,
                serverLog = readLocalServerLog()
            )
        }
    }

    // ---------------- setup files (downloaded, never bundled) ----------------

    @Synchronized fun setSource(source: String) {
        check(job?.isCompleted != false) { L.blender.manager.somethingIsAlreadyRunningWaitFor }
        val value = source.trim().ifBlank { DEFAULT_SOURCE }
        val parsed = PluginRepositories.parse(value)
        val label = if (parsed.ref.isBlank()) "${parsed.slug}@main" else parsed.label
        if (label == _state.value.source) return
        // Legacy manifests have no origin. Remember the previous source before switching.
        val origin = prefs.getString("files_source", _state.value.source)
        prefs.edit().putString("source", label).putString("files_source", origin).apply()
        _state.update { it.copy(source = label, filesUpdate = null, filesVersion = null, previousSource = true, doctorAt = null) }
    }

    private fun rawUrl(file: String): String {
        val repo = PluginRepositories.parse(_state.value.source)
        val ref = repo.ref.ifBlank { "main" }
        return "https://raw.githubusercontent.com/${repo.slug}/$ref/$SCRIPTS_PATH/$file"
    }

    fun downloadSetupFiles() = runTask("files") { fetchSetupFiles() }

    private suspend fun fetchSetupFiles() {
        _state.update { it.copy(progress = L.blender.manager.readingTheFileList) }
        val listUrl = rawUrl("files.json")
        appendLog(L.blender.manager.sourceSource(_state.value.source))
        appendLog(listUrl)
        val index = JSONObject(httpGet(listUrl))
        val version = index.optString("version").ifBlank { throw IllegalStateException(L.blender.manager.filesJsonHasNoVersion) }
        val files = index.optJSONArray("files") ?: throw IllegalStateException(L.blender.manager.filesJsonListsNoFiles)
        shareDir.mkdirs()
        // Partial replacements must not validate against a previous manifest.
        prefs.edit().putString("files_source", "").apply()
        runCatching { File(shareDir, "files.json").delete() }
        _state.update { it.copy(filesVersion = null, doctorAt = null) }
        val names = mutableListOf<String>()
        try {
            for (i in 0 until files.length()) {
                currentCoroutineContext().ensureActive()
                val name = files.getString(i)
                require(name !in setOf(".", "..") && Regex("[A-Za-z0-9._-]+").matches(name)) { L.settings.setup.badFile }
                names += name
                _state.update { it.copy(progress = L.blender.manager.downloadingNameIndexTotal(name, i + 1, files.length())) }
                val target = File(shareDir, name)
                val partial = File(shareDir, "$name.part")
                partial.writeText(httpGet(rawUrl(name)))
                currentCoroutineContext().ensureActive()
                if (!partial.renameTo(target)) { partial.copyTo(target, overwrite = true); partial.delete() }
                if (!name.endsWith(".json")) runCatching { Os.chmod(target.absolutePath, 493) }
                appendLog("✓ $name")
            }
            currentCoroutineContext().ensureActive()
            relocateSetupFiles()
            appendLog(L.blender.manager.setupFilesVersionInAbsolutepath(version, shareDir.absolutePath))
            UbuntuSetup.checkTarget(runInstall?.path)
            runInstall?.let { install ->
                if (!filesSupportChroot()) throw IllegalStateException(chrootFilesError())
                if (!copyFilesToChroot(install)) throw IllegalStateException(L.blender.manager.couldNotCopyTheSetupFiles)
                appendLog(L.blender.manager.copiedIntoTheUbuntuChrootChroot(CHROOT_SHARE))
            }
            currentCoroutineContext().ensureActive()
            File(shareDir, "files.json").writeText(index.toString(1))
            prefs.edit().putString("files_source", _state.value.source).apply()
            _state.update { it.copy(filesUpdate = null) }
        } catch (e: Exception) {
            // Prevent a mixed partial download from being treated as ready.
            runCatching { File(shareDir, "files.json").delete() }
            runCatching { names.forEach { File(shareDir, "$it.part").delete() } }
            throw e
        }
    }

    fun checkForUpdate() = scope.launch {
        val requested = _state.value.source
        if (_state.value.checkingSource) return@launch
        _state.update { it.copy(checkingSource = true) }
        runCatching {
            JSONObject(httpGet(rawUrl("files.json"))).optString("version").also { require(it.isNotBlank()) }
        }
            .onSuccess { remote ->
                val local = _state.value.filesVersion
                // only a newer version is an update (a repository behind the downloaded files is no downgrade offer)
                val newer = remote.isNotBlank() && (local == null || (PluginVersions.compare(remote, local) ?: 0) > 0)
                _state.update {
                    if (it.source != requested || it.busy) it
                    else it.copy(filesUpdate = remote.takeIf { newer },
                        message = if (newer) L.settings.shell.version(remote) else L.settings.setup.upToDate, isError = false)
                }
            }
            .onFailure {
                if (_state.value.source == requested && !_state.value.busy) report(L.settings.setup.sourceError, isError = true)
            }
        _state.update { it.copy(checkingSource = false) }
    }

    // ---------------- install ----------------

    /** [wanted] plus whatever they need that is missing, in install order. */
    fun plan(wanted: Collection<Component>, reinstall: Boolean = false): List<Component> {
        val installed = _state.value.installed
        val result = mutableSetOf<Component>()
        for (c in wanted) {
            c.needs.filter { it !in installed }.forEach { result.add(it) }
            if (reinstall || c !in installed) result.add(c)
        }
        return result.sortedBy { it.ordinal }
    }

    /** Installs one component (and what it needs); installs it again when it is already there (repair / update). */
    fun install(component: Component) = installAll(plan(listOf(component), reinstall = true), single = component)

    /** Installs [components] (already planned) one step after another, stopping at the first failure. */
    fun installAll(components: List<Component>, single: Component? = null) {
        if (components.isEmpty()) {
            report(L.blender.manager.everythingSelectedIsAlreadyInstalled)
            return
        }
        runTask(single?.step ?: "batch") {
            // Enough storage for every part (their listed sizes, plus room for apt / downloads while they install)?
            val chroot = ChrootSetup.install()
            val needed = components.sumOf { StorageSpace.parseSize(it.size) }
            StorageSpace.shortage(chroot?.let { File(it.path) } ?: appContext.filesDir, needed + StorageSpace.MARGIN_BYTES,
                if (components.size == 1) components[0].label else L.blender.manager.theseComponentscountParts(components.size))?.let {
                report(it, isError = true)
                return@runTask
            }
            UbuntuSetup.checkTarget(runInstall?.path)
            if (!_state.value.filesReady) {
                fetchSetupFiles()
                if (_state.value.isError) return@runTask
            }
            _state.update { it.copy(batch = components, batchIndex = 0) }
            for ((i, c) in components.withIndex()) {
                currentCoroutineContext().ensureActive()
                UbuntuSetup.checkTarget(runInstall?.path)
                _state.update { it.copy(installing = c, batchIndex = i) }
                val label = if (components.size > 1) L.blender.manager.stepValueOfComponentscountLabel(i + 1, components.size, c.label) else c.label
                if (!shellTask("$label…", c.step, 3600)) return@runTask
                refreshNow(force = true)
            }
            report(if (components.size == 1) L.blender.manager.labelInstalled(components[0].label) else L.blender.manager.installedComponentscountParts(components.size))
            if (Component.UV in components) runCatching { onUvInstalled?.invoke() }
        }
    }

    /** Stops the running step: kills the setup script and everything it started (apt, downloads, server start). */
    @Synchronized fun stop() {
        if (!_state.value.busy || _state.value.stopping) return
        _state.update { it.copy(stopping = true) }
        val chroot = runInstall
        val task = _state.value.task
        if (task !in setOf("status")) {
            if (chroot != null) {
                stopJob = scope.launch {
                    ChrootSetup.stopScript(appContext, chroot, CHROOT_SHARE)
                    if (task == "server-start") {
                        // The detached server can outlive the setup-script session; best-effort stop it too.
                        runCatching { ChrootSetup.runScript(appContext, chroot, CHROOT_SHARE, "blender-setup.sh", listOf("stop"), 30_000L) {} }
                    }
                }
            } else {
                val pid = runCatching { pidFile.readText().trim().toInt() }.getOrNull()
                stopJob = scope.launch {
                    if (pid != null) killTree(pid)
                    if (task == "server-start") {
                        val script = File(shareDir, "blender-setup.sh")
                        if (script.exists()) {
                            runCatching {
                                LocalEnvironmentManager.executeCommand(
                                    "bash '${script.absolutePath}' stop < /dev/null", appContext, timeoutSeconds = 30,
                                    customEnv = mapOf("DEBIAN_FRONTEND" to "noninteractive")
                                )
                            }
                        }
                    }
                }
            }
        }
        job?.cancel()
        report(L.settings.setup.stopResult, isError = true)
    }

    fun runDoctor() = runTask("doctor") {
        _state.update { it.copy(doctorAt = null) }
        val passed = shellTask(L.blender.manager.checkingTheTools, "doctor", 300)
        _state.update { it.copy(doctorAt = System.currentTimeMillis(), doctorPassed = passed, doctorLog = it.log) }
    }

    fun uninstall() = runTask("uninstall") {
        if (shellTask(L.blender.manager.removingTheBlenderTools, "uninstall", 900)) {
            report(L.blender.manager.blenderToolsRemoved)
        }
    }

    // ---------------- background server ----------------

    /** Starts `xvfb-run -a blender --python ~/start_blender_mcp.py` in the background; false when port 9876 never opens. */
    fun startServer() = runTask("server-start") {
        if (!_state.value.filesReady) {
            fetchSetupFiles()
            if (_state.value.isError) return@runTask
        }
        if (!shellTask(L.blender.manager.startingServer, "start", 120)) return@runTask
        if (!waitForPort(SERVER_PORT, 15_000L)) {
            val tail = serverLogTail()
            _state.update { it.copy(serverLog = tail) }
            // Script already launched a detached process; stop it so we don't leak a half-started server.
            runCatching { shellTask(L.blender.manager.stoppingServer, "stop", 30) }
            if (tail.isNotBlank()) {
                tail.lineSequence().forEach { appendLog(it) }
                report(L.blender.manager.serverDidNotOpenPortWithLog(SERVER_PORT, tail.takeLast(1200)), isError = true)
            } else {
                report(L.blender.manager.serverDidNotOpenPort(SERVER_PORT), isError = true)
            }
            return@runTask
        }
        refreshNow(force = true)
        report(L.blender.manager.serverStarted)
    }

    fun stopServer() = runTask("server-stop") {
        if (!shellTask(L.blender.manager.stoppingServer, "stop", 60)) return@runTask
        refreshNow(force = true)
        report(L.blender.manager.serverStopped)
    }

    fun setServerRunning(running: Boolean) {
        if (running) startServer() else stopServer()
    }

    private suspend fun waitForPort(port: Int, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val open = withContext(Dispatchers.IO) {
                runCatching {
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress("127.0.0.1", port), 400)
                        true
                    }
                }.getOrDefault(false)
            }
            if (open) return true
            delay(350)
        }
        return false
    }

    private suspend fun serverLogTail(): String {
        val install = runInstall
        if (install != null) {
            val r = runCatching {
                ChrootSetup.asRoot(appContext, install, "tail -n 40 '$CHROOT_SHARE/server.log' 2>/dev/null", timeoutMs = 20_000L)
            }.getOrNull()
            return if (r?.ok == true) r.out.joinToString("\n").trim() else ""
        }
        return readLocalServerLog().lineSequence().toList().takeLast(40).joinToString("\n")
    }

    // ---------------- helpers ----------------

    @Synchronized private fun runTask(task: String, block: suspend () -> Unit) {
        tryRunTask(task, quiet = false, block = block)
    }

    /** Starts [task]; false when another setup is using the container (quiet: don't report it, the caller retries). */
    @Synchronized private fun tryRunTask(task: String, quiet: Boolean, block: suspend () -> Unit): Boolean {
        if (job?.isCompleted == false) return false
        // REA and Android Development install into the same container: two apt runs at once would wait on each other's lock
        if (ReaManager.state.value.busy) {
            if (!quiet) report(L.blender.manager.reasSetupIsRunningInThe, isError = true)
            return false
        }
        if (AndroidDevManager.state.value.busy) {
            if (!quiet) report(L.blender.manager.androidDevSetupIsRunningInThe, isError = true)
            return false
        }
        val target = ChrootSetup.install()
        if (_state.value.ready && _state.value.runtimePath != target?.path) {
            if (!quiet) {
                report(L.settings.setup.runtimeChanged, isError = true)
                refreshPage()
            }
            return false
        }
        runInstall = target
        stopJob = null
        job = UbuntuSetup.launchOnce(scope, { if (!quiet) report(L.settings.setup.runOther, isError = true) }) {
            _state.update {
                it.copy(task = task, runId = it.runId + 1, outputHidden = false, stopping = false, logTask = task, log = emptyList(), progress = null, message = null, isError = false,
                    installing = null, batch = emptyList(), batchIndex = 0)
            }
            wakeLock.acquire(appContext, 3 * 60 * 60 * 1000L)
            try {
                UbuntuSetup.checkTarget(target?.path)
                if (task in setOf("doctor", "uninstall", "server-start", "server-stop")) {
                    check(!_state.value.previousSource) { L.settings.setup.sourceChanged }
                }
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "$task failed", e)
                appendLog("✗ ${e.message ?: e.javaClass.simpleName}")
                report(e.message ?: L.blender.manager.failed, isError = true)
            } finally {
                wakeLock.release()
                pidFile.delete()
                // also after Stop (the job is cancelled; reading the chroot's status still has to happen)
                withContext(NonCancellable) {
                    stopJob?.join()
                    if (task != "status") runCatching {
                        refreshNow(force = true, passive = target?.path != ChrootSetup.install()?.path)
                    }
                }
                _state.update {
                    it.copy(task = null, stopping = false, progress = null, installing = null,
                        message = if (it.stopping) L.settings.setup.stopResult else it.message,
                        isError = it.stopping || it.isError)
                }
            }
        }
        return job != null
    }

    /**
     * The setup files are written for com.termux (/data/data/com.termux/files/…). In ai.picodev they are rewritten for
     * this app's package, like Termux packages, else the scripts look for the container and their tools in com.termux's
     * folder. Runs before every step too, for files downloaded before.
     */
    private fun relocateSetupFiles() {
        runCatching { TermuxRelocation.relocateIfNeeded(appContext, shareDir) }
            .onFailure { Log.w(TAG, "relocating the setup files: ${it.message}") }
    }

    /** Runs `blender-setup.sh <step>`, streaming its output into the log; false (and an error message) on failure. */
    private suspend fun shellTask(progress: String, step: String, timeoutSeconds: Long): Boolean {
        val script = File(shareDir, "blender-setup.sh")
        if (!script.exists()) throw IllegalStateException(L.blender.manager.theSetupFilesAreMissingTap)
        UbuntuSetup.checkTarget(runInstall?.path)
        runInstall?.let { return chrootTask(it, progress, step, timeoutSeconds) }
        relocateSetupFiles()
        _state.update { it.copy(progress = progress) }
        appendLog("$ bash blender-setup.sh $step")
        // $$ is this shell, and exec keeps its PID for the script: Stop kills that process tree
        val command = "echo \$\$ > '${pidFile.absolutePath}'; exec bash '${script.absolutePath}' $step < /dev/null"
        val result = LocalEnvironmentManager.executeCommand(
            command, appContext, timeoutSeconds = timeoutSeconds,
            customEnv = mapOf("DEBIAN_FRONTEND" to "noninteractive"),
            onOutputLine = { line -> if (line.isNotBlank()) appendLog(line.trimEnd()) }
        )
        if (result.exitCode != 0) {
            val last = if (_state.value.log.takeLast(40).any(StorageSpace::isOutOfSpaceLine)) StorageSpace.outOfSpaceMessage()
                else _state.value.log.lastOrNull { it.startsWith("✗") }?.removePrefix("✗ ")
            report(last ?: L.blender.manager.theStepStepFailedExitExitcode(step, result.exitCode), isError = true)
            return false
        }
        return true
    }

    /** [shellTask] in the Ubuntu chroot: the same `blender-setup.sh <step>`, run inside the chroot as root. */
    private suspend fun chrootTask(install: ChrootInstall, progress: String, step: String, timeoutSeconds: Long): Boolean {
        if (!filesSupportChroot()) throw IllegalStateException(chrootFilesError())
        if (!copyFilesToChroot(install)) throw IllegalStateException(L.blender.manager.couldNotCopyTheSetupFiles2)
        _state.update { it.copy(progress = progress) }
        appendLog("$ bash blender-setup.sh $step   (in the Ubuntu chroot, as root)")
        val r = ChrootSetup.runScript(appContext, install, CHROOT_SHARE, "blender-setup.sh", step.split(' ').filter { it.isNotBlank() },
            timeoutSeconds * 1000) { line -> if (line.isNotBlank()) appendLog(line.trimEnd()) }
        if (!r.ok) {
            val last = if (_state.value.log.takeLast(40).any(StorageSpace::isOutOfSpaceLine)) StorageSpace.outOfSpaceMessage()
                else _state.value.log.lastOrNull { it.startsWith("✗") }?.removePrefix("✗ ") ?: r.message().ifBlank { null }
            report(last ?: L.blender.manager.theStepStepFailedExitExitcode(step, r.exitCode), isError = true)
            return false
        }
        return true
    }

    private fun appendLog(line: String) = _state.update { it.copy(log = (it.log + line).takeLast(600)) }

    /** SIGTERM to [root] and every process under it (read from /proc; all run as this app's UID), SIGKILL to survivors. */
    private suspend fun killTree(root: Int) {
        fun children(): Map<Int, List<Int>> = File("/proc").listFiles().orEmpty().mapNotNull { dir ->
            val pid = dir.name.toIntOrNull() ?: return@mapNotNull null
            val stat = runCatching { File(dir, "stat").readText() }.getOrNull() ?: return@mapNotNull null
            val ppid = stat.substringAfterLast(')').trim().split(' ').getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
            ppid to pid
        }.groupBy({ it.first }, { it.second })

        fun tree(): List<Int> {
            val map = children()
            val out = mutableListOf(root)
            var i = 0
            while (i < out.size) { out.addAll(map[out[i]].orEmpty()); i++ }
            return out
        }
        tree().forEach { runCatching { Os.kill(it, OsConstants.SIGTERM) } }
        delay(1500)
        tree().forEach { pid -> if (File("/proc/$pid").exists()) runCatching { Os.kill(pid, OsConstants.SIGKILL) } }
    }

    private suspend fun httpGet(url: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("User-Agent", "PicoDev/${BuildConfig.VERSION_NAME}").build()
        http.newCall(request).execute().use { response ->
            if (response.code == 404) throw IllegalStateException(L.blender.manager.notFoundUrlIsTheRepository(url))
            if (!response.isSuccessful) throw IllegalStateException(L.blender.manager.downloadFailedHttpCodeUrl(response.code, url))
            response.body?.string() ?: throw IllegalStateException(L.blender.manager.emptyResponseUrl(url))
        }
    }

    /**
     * Whether an MCP server command starts `mcp-for-blender`:
     * `uvx mcp-for-blender`, `uv tool run mcp-for-blender`, or the `mcp-for-blender` command itself.
     */
    fun isBlenderMcpCommand(command: String?, args: List<String>?): Boolean {
        val cmd = command?.trim().orEmpty()
        if (cmd.isEmpty()) return false
        val name = cmd.substringAfterLast('/').substringAfterLast('\\')
        val list = args.orEmpty().map { it.trim() }
        if (name == "mcp-for-blender") return true
        if (name == "uvx") return list.firstOrNull() == "mcp-for-blender"
        if (name == "uv") {
            val tool = list.firstOrNull() == "tool"
            return tool && list.getOrNull(1) == "run" && list.getOrNull(2) == "mcp-for-blender"
        }
        return false
    }

    // ---------------- uv / uvx for MCP servers ----------------

    @Volatile private var uvJob: Job? = null
    /** Called after uv / uvx are installed so agents can retry local MCP servers that failed without them. */
    @Volatile var onUvInstalled: (() -> Unit)? = null

    /** True when an MCP server command runs through `uvx` (or `uv tool run`). */
    fun usesUvx(command: String?, args: List<String>? = null): Boolean {
        val name = command?.trim().orEmpty().substringAfterLast('/').substringAfterLast('\\')
        if (name == "uvx") return true
        return name == "uv" && args.orEmpty().let { it.firstOrNull() == "tool" && it.getOrNull(1) == "run" }
    }

    /**
     * Makes sure uv / uvx are available for MCP servers that run `uvx …` (Blender, Unity, the recommended Python
     * presets). Runs the same `blender-setup.sh uv` step as Settings → Blender: uv / uvx in Ubuntu and the Termux
     * wrapper that runs it inside the container. No-op when they are already installed, when the Ubuntu container is
     * missing, or (with [ifConfigured]) when no saved agent MCP server uses uvx. Works in the background.
     */
    @Synchronized fun ensureUv(context: Context, ifConfigured: Boolean = false) {
        init(context)
        if (uvJob?.isActive == true) return
        uvJob = scope.launch {
            if (ifConfigured && !configuredAgentsUseUvx(LocalEnvironmentManager.getHomeDir(appContext))) return@launch
            if (uvInstalled()) return@launch
            if (ChrootSetup.install() == null && !File(rootfs(), "usr/bin/apt-get").exists()) return@launch
            // another setup (Blender, REA, Android Development) may be using the container: wait for it quietly
            var waited = 0L
            while (true) {
                if (uvInstalled()) return@launch
                val target = ChrootSetup.install()
                if (target == null && !File(rootfs(), "usr/bin/apt-get").exists()) return@launch
                if (_state.value.ready && _state.value.runtimePath != target?.path) return@launch
                if (job?.isActive == true || ReaManager.state.value.busy || AndroidDevManager.state.value.busy) {
                    if (waited >= 5 * 60_000L) return@launch
                    delay(2_000L)
                    waited += 2_000L
                    continue
                }
                val started = tryRunTask("uv", quiet = true) {
                    if (!_state.value.filesReady || (ChrootSetup.install() != null && !filesSupportChroot())) {
                        fetchSetupFiles()
                        if (_state.value.isError) return@tryRunTask
                    }
                    if (shellTask(L.blender.manager.uvAndUvxRunner, "uv", 1800)) {
                        report(L.blender.manager.labelInstalled(Component.UV.label))
                        runCatching { onUvInstalled?.invoke() }
                    }
                }
                if (started || waited >= 5 * 60_000L) return@launch
                delay(2_000L)
                waited += 2_000L
            }
        }
    }

    private suspend fun uvInstalled(): Boolean {
        val install = ChrootSetup.install()
        if (install != null) {
            val status = runCatching { chrootStatus(install, force = false) }.getOrNull() ?: return false
            return status["uv"] == "yes"
        }
        val root = rootfs()
        val bin = File(prefix, "bin")
        return File(root, "usr/local/bin/uvx").exists() && File(root, "usr/local/bin/uv").exists() &&
            File(bin, "uvx").exists() && File(bin, "uv").exists()
    }

    /** Whether any saved agent MCP server runs a uvx command (the files are small and local). */
    private fun configuredAgentsUseUvx(home: File): Boolean {
        val files = listOf(
            ".picodev_bridge/opencode/mcp_servers.json",
            ".picodev_bridge/opencode/crew.json",
            ".picodev_bridge/opencode/opencode.json",
            ".config/opencode/opencode.json",
            ".config/opencode/opencode.jsonc",
            ".claude.json",
            ".codex/config.toml",
            ".dsh/config.json",
            ".gemini/config/mcp_config.json",
            ".gemini/antigravity/mcp_config.json",
            ".gemini/antigravity-cli/mcp_config.json",
        )
        return files.any { rel ->
            val f = File(home, rel)
            runCatching {
                f.isFile && f.length() in 1L..2_000_000L && f.readText().let { text ->
                    text.contains("\"uvx\"") || text.contains("'uvx'") || text.contains("uvx ")
                }
            }.getOrDefault(false)
        }
    }

    private const val PRETTY_NAME_PREFIX = "PRETTY_NAME="
}
