package ai.picodev.data.sculta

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
import java.util.concurrent.TimeUnit

/**
 * Settings → Sculta · 3D Modeling: installs `sculta` and `sculta-mcp`, the lightweight native Rust 3D modeling engine
 * and its stdio MCP server, next to the other Device Tools. In Pico Dev's terminal environment they go into
 * `$PREFIX/bin`; in Pico Dev's Ubuntu chroot (when that is the phone's runtime) they go into `/usr/local/bin`.
 *
 * Nothing ships in the APK: the setup script lives in the Pico-Dev-RSS repository (sculta/skills/sculta/scripts) and is
 * downloaded into `$PREFIX/share/picodev-sculta` when needed. The engine runs directly: no container, Xvfb, add-on or
 * background server. The uv / uvx helper stays available for other MCP presets (Unity, Python) that run `uvx`.
 */
object ScultaManager {
    private const val TAG = "ScultaManager"
    private const val PREFS = "sculta_settings"

    /** Where the setup files come from (owner/repo@branch). */
    const val DEFAULT_SOURCE = ReaManager.DEFAULT_SOURCE
    private const val SCRIPTS_PATH = "sculta/skills/sculta/scripts"
    const val CONTAINER = ReaManager.CONTAINER
    /** Where the setup files go in the Ubuntu chroot. */
    private val CHROOT_SHARE = ChrootSetup.shareDir("picodev-sculta")

    /** One part of the setup, installed by `sculta-setup.sh <step>`. */
    enum class Component(
        val step: String,
        private val labelText: () -> String,
        private val descriptionText: () -> String,
        val size: String
    ) {
        SCULTA("install", { L.sculta.manager.scultaEngineAndMcp }, { L.sculta.manager.scultaEngineAndMcpDescription }, "≈12 MB");

        val label: String get() = labelText()
        val description: String get() = descriptionText()

        val needs: List<Component> get() = emptyList()
    }

    data class State(
        val ready: Boolean = false,
        val bootstrapInstalled: Boolean = false,
        /** The tools live in the Ubuntu chroot (the phone's runtime), not in Pico Dev's own environment. */
        val chroot: Boolean = false,
        val source: String = DEFAULT_SOURCE,
        /** Version of the downloaded setup files, null when not downloaded. */
        val filesVersion: String? = null,
        /** Newer setup files seen in the source, or null. */
        val filesUpdate: String? = null,
        val installed: Set<Component> = emptySet(),
        val scultaVersion: String? = null,
        /** What is running (a [Component] step, "files", "batch", "doctor", "uninstall", "status", "uv"). */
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
        val isError: Boolean = false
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
    private val wakeLock = ai.picodev.data.power.CpuLock("picodev:sculta-setup")

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }

    private val prefs get() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------------- paths ----------------

    private val prefix get() = LocalEnvironmentManager.getPrefixDir(appContext)
    private val shareDir get() = File(prefix, "share/picodev-sculta")
    private val pidFile get() = File(shareDir, ".task.pid")
    private fun rootfs() = File(prefix, "var/lib/proot-distro/containers/$CONTAINER/rootfs")
    val setupScriptPath: String get() = File(shareDir, "sculta-setup.sh").absolutePath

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
     * Re-reads what is installed and the setup files: only local files, cheap enough to poll. In the Ubuntu chroot what
     * is installed comes from the setup script (a root call), at most every [CHROOT_STATUS_MS] unless [force].
     */
    fun refresh(force: Boolean = false) = scope.launch { refreshNow(force) }

    /** No su, copying or install operations from a passive Settings visit. */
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
        var status = ChrootSetup.status(appContext, install, CHROOT_SHARE, "sculta-setup.sh")
        // the setup files were downloaded but never copied into this chroot (e.g. it became the runtime later)
        if (status == null && prefs.getString("files_source", _state.value.source) == _state.value.source &&
            File(shareDir, "sculta-setup.sh").exists() && copyFilesToChroot(install)) {
            status = ChrootSetup.status(appContext, install, CHROOT_SHARE, "sculta-setup.sh")
        }
        chrootStatus = status
        chrootStatusFor = install.path
        chrootStatusAt = System.currentTimeMillis()
        return status
    }

    private fun filesVersion(): String? = runCatching {
        JSONObject(File(shareDir, "files.json").readText()).optString("version").ifBlank { null }
    }.getOrNull()?.takeIf { File(shareDir, "sculta-setup.sh").exists() }

    /** [refreshNow] for the Ubuntu chroot: everything from the setup script's status. */
    private suspend fun refreshChroot(install: ChrootInstall, force: Boolean, passive: Boolean) {
        val snapshot = if (passive) chrootStatus.takeIf { chrootStatusFor == install.path }
            else chrootStatus(install, force)
        val status = snapshot.orEmpty()
        val installed = buildSet {
            Component.entries.filter { status[it.step] == "yes" || status["sculta"] == "yes" }.forEach { add(it) }
        }
        val filesVersion = filesVersion()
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
                scultaVersion = status["sculta_version"]?.ifBlank { null }
            )
        }
    }

    /** The downloaded setup files, copied into the chroot's [CHROOT_SHARE] (they run there). */
    private suspend fun copyFilesToChroot(install: ChrootInstall): Boolean {
        val names = runCatching {
            val arr = JSONObject(File(shareDir, "files.json").readText()).optJSONArray("files")
            (0 until (arr?.length() ?: 0)).map { arr!!.getString(it) }
        }.getOrDefault(emptyList()).filter { Regex("[A-Za-z0-9._-]+").matches(it) } + "files.json"
        val r = ChrootSetup.copyIn(appContext, install, shareDir, names.distinct(), CHROOT_SHARE) { name -> !name.endsWith(".json") }
        if (!r.ok) Log.w(TAG, "copying the setup files into the chroot: ${r.message()}")
        return r.ok
    }

    private fun scultaVersion(): String? {
        val cached = runCatching {
            File(shareDir, "sculta.version").readText().lineSequence().firstOrNull()?.trim()
        }.getOrNull()?.ifBlank { null }
        if (cached != null) return cached.replace(Regex("^sculta\\s+"), "").ifBlank { null }
        val bin = File(prefix, "bin/sculta")
        if (!bin.canExecute()) return null
        return runCatching {
            val process = ProcessBuilder(bin.absolutePath, "--version").redirectErrorStream(true).start()
            val out = process.inputStream.bufferedReader().use { it.readText() }.lineSequence().firstOrNull()?.trim().orEmpty()
            if (!process.waitFor(3, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                null
            } else if (process.exitValue() == 0) {
                out.replace(Regex("^sculta\\s+"), "").ifBlank { null }
            } else null
        }.getOrNull()?.also { v ->
            runCatching {
                shareDir.mkdirs()
                File(shareDir, "sculta.version").writeText("sculta $v\n")
            }
        }
    }

    private suspend fun refreshNow(force: Boolean = false, passive: Boolean = false) {
        val ctx = appContext
        ChrootSetup.install()?.let { refreshChroot(it, force, passive); return }
        val bin = File(prefix, "bin")
        val installed = buildSet {
            if (File(bin, "sculta").canExecute() && File(bin, "sculta-mcp").canExecute()) add(Component.SCULTA)
        }
        val filesVersion = filesVersion()
        val version = if (Component.SCULTA in installed) scultaVersion() else null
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
                scultaVersion = version
            )
        }
    }

    // ---------------- setup files (downloaded, never bundled) ----------------

    @Synchronized fun setSource(source: String) {
        check(job?.isCompleted != false) { L.sculta.manager.somethingIsAlreadyRunningWaitFor }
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
        _state.update { it.copy(progress = L.sculta.manager.readingTheFileList) }
        val listUrl = rawUrl("files.json")
        appendLog(L.sculta.manager.sourceSource(_state.value.source))
        appendLog(listUrl)
        val index = JSONObject(httpGet(listUrl))
        val version = index.optString("version").ifBlank { throw IllegalStateException(L.sculta.manager.filesJsonHasNoVersion) }
        val files = index.optJSONArray("files") ?: throw IllegalStateException(L.sculta.manager.filesJsonListsNoFiles)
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
                _state.update { it.copy(progress = L.sculta.manager.downloadingNameIndexTotal(name, i + 1, files.length())) }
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
            appendLog(L.sculta.manager.setupFilesVersionInAbsolutepath(version, shareDir.absolutePath))
            UbuntuSetup.checkTarget(runInstall?.path)
            runInstall?.let { install ->
                if (!copyFilesToChroot(install)) throw IllegalStateException(L.sculta.manager.couldNotCopyTheSetupFiles)
                appendLog(L.sculta.manager.copiedIntoTheUbuntuChrootChroot(CHROOT_SHARE))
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

    /** Installs one component; installs it again when it is already there (repair / update). */
    fun install(component: Component) = installAll(plan(listOf(component), reinstall = true), single = component)

    /** Installs [components] (already planned) one step after another, stopping at the first failure. */
    fun installAll(components: List<Component>, single: Component? = null) {
        if (components.isEmpty()) {
            report(L.sculta.manager.everythingSelectedIsAlreadyInstalled)
            return
        }
        runTask(single?.step ?: "batch") {
            // Enough storage for every part (their listed sizes, plus room for downloads while they install)?
            val chroot = ChrootSetup.install()
            val needed = components.sumOf { StorageSpace.parseSize(it.size) }
            StorageSpace.shortage(chroot?.let { File(it.path) } ?: appContext.filesDir, needed + StorageSpace.MARGIN_BYTES,
                if (components.size == 1) components[0].label else L.sculta.manager.theseComponentscountParts(components.size))?.let {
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
                val label = if (components.size > 1) L.sculta.manager.stepValueOfComponentscountLabel(i + 1, components.size, c.label) else c.label
                if (!shellTask("$label…", c.step, 3600)) return@runTask
                refreshNow(force = true)
            }
            report(if (components.size == 1) L.sculta.manager.labelInstalled(components[0].label) else L.sculta.manager.installedComponentscountParts(components.size))
        }
    }

    /** Stops the running step: kills the setup script and everything it started (download, unpack). */
    @Synchronized fun stop() {
        if (!_state.value.busy || _state.value.stopping) return
        _state.update { it.copy(stopping = true) }
        val chroot = runInstall
        val task = _state.value.task
        if (task != "status") {
            if (chroot != null) {
                stopJob = scope.launch { ChrootSetup.stopScript(appContext, chroot, CHROOT_SHARE) }
            } else {
                val pid = runCatching { pidFile.readText().trim().toInt() }.getOrNull()
                stopJob = scope.launch { if (pid != null) killTree(pid) }
            }
        }
        job?.cancel()
        report(L.settings.setup.stopResult, isError = true)
    }

    fun runDoctor() = runTask("doctor") {
        _state.update { it.copy(doctorAt = null) }
        val passed = shellTask(L.sculta.manager.checkingTheTools, "doctor", 300)
        _state.update { it.copy(doctorAt = System.currentTimeMillis(), doctorPassed = passed, doctorLog = it.log) }
    }

    fun uninstall() = runTask("uninstall") {
        if (shellTask(L.sculta.manager.removingTheScultaTools, "uninstall", 900)) {
            runCatching { File(shareDir, "sculta.version").delete() }
            report(L.sculta.manager.scultaToolsRemoved)
        }
    }

    // ---------------- helpers ----------------

    @Synchronized private fun runTask(task: String, block: suspend () -> Unit) {
        tryRunTask(task, quiet = false, block = block)
    }

    /** Starts [task]; false when another setup is using the terminal or the container (quiet: don't report it). */
    @Synchronized private fun tryRunTask(task: String, quiet: Boolean, block: suspend () -> Unit): Boolean {
        if (job?.isCompleted == false) return false
        // REA and Android Development install into the same Ubuntu container: uv would wait on their apt lock
        if (ReaManager.state.value.busy) {
            if (!quiet) report(L.sculta.manager.reasSetupIsRunning, isError = true)
            return false
        }
        if (AndroidDevManager.state.value.busy) {
            if (!quiet) report(L.sculta.manager.androidDevSetupIsRunning, isError = true)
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
                if (task in setOf("doctor", "uninstall")) {
                    check(!_state.value.previousSource) { L.settings.setup.sourceChanged }
                }
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "$task failed", e)
                appendLog("✗ ${e.message ?: e.javaClass.simpleName}")
                report(e.message ?: L.sculta.manager.failed, isError = true)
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
     * The setup files may carry com.termux paths. In ai.picodev they are rewritten for this app's package, like Termux
     * packages, else the scripts look for their tools in com.termux's folder. Runs before every step too.
     */
    private fun relocateSetupFiles() {
        runCatching { TermuxRelocation.relocateIfNeeded(appContext, shareDir) }
            .onFailure { Log.w(TAG, "relocating the setup files: ${it.message}") }
    }

    /** Runs `sculta-setup.sh <step>`, streaming its output into the log; false (and an error message) on failure. */
    private suspend fun shellTask(progress: String, step: String, timeoutSeconds: Long): Boolean {
        val script = File(shareDir, "sculta-setup.sh")
        if (!script.exists()) throw IllegalStateException(L.sculta.manager.theSetupFilesAreMissingTap)
        UbuntuSetup.checkTarget(runInstall?.path)
        runInstall?.let { return chrootTask(it, progress, step, timeoutSeconds) }
        relocateSetupFiles()
        _state.update { it.copy(progress = progress) }
        appendLog("$ bash sculta-setup.sh $step")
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
            report(last ?: L.sculta.manager.theStepStepFailedExitExitcode(step, result.exitCode), isError = true)
            return false
        }
        return true
    }

    /** [shellTask] in the Ubuntu chroot: the same `sculta-setup.sh <step>`, run inside the chroot as root. */
    private suspend fun chrootTask(install: ChrootInstall, progress: String, step: String, timeoutSeconds: Long): Boolean {
        if (!copyFilesToChroot(install)) throw IllegalStateException(L.sculta.manager.couldNotCopyTheSetupFiles2)
        _state.update { it.copy(progress = progress) }
        appendLog("$ bash sculta-setup.sh $step   (in the Ubuntu chroot, as root)")
        val r = ChrootSetup.runScript(appContext, install, CHROOT_SHARE, "sculta-setup.sh", step.split(' ').filter { it.isNotBlank() },
            timeoutSeconds * 1000) { line -> if (line.isNotBlank()) appendLog(line.trimEnd()) }
        if (!r.ok) {
            val last = if (_state.value.log.takeLast(40).any(StorageSpace::isOutOfSpaceLine)) StorageSpace.outOfSpaceMessage()
                else _state.value.log.lastOrNull { it.startsWith("✗") }?.removePrefix("✗ ") ?: r.message().ifBlank { null }
            report(last ?: L.sculta.manager.theStepStepFailedExitExitcode(step, r.exitCode), isError = true)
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
            if (response.code == 404) throw IllegalStateException(L.sculta.manager.notFoundUrlIsTheRepository(url))
            if (!response.isSuccessful) throw IllegalStateException(L.sculta.manager.downloadFailedHttpCodeUrl(response.code, url))
            response.body?.string() ?: throw IllegalStateException(L.sculta.manager.emptyResponseUrl(url))
        }
    }

    /**
     * Whether an MCP server command starts the native `sculta-mcp` server:
     * `sculta-mcp`, `/path/to/sculta-mcp`, `/path/to/sculta-mcp --root <dir>`.
     */
    fun isScultaMcpCommand(command: String?, args: List<String>?): Boolean {
        val cmd = command?.trim().orEmpty()
        if (cmd.isEmpty()) return false
        val name = cmd.substringAfterLast('/').substringAfterLast('\\')
        return name == "sculta-mcp"
    }

    // ---------------- uv / uvx for other MCP servers ----------------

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
     * Makes sure uv / uvx are available for MCP servers that run `uvx …` (Unity, the recommended Python presets).
     * Runs the `uv` step of sculta-setup.sh: uv / uvx in Ubuntu and the Termux wrapper that runs it inside the container
     * (or in Pico Dev's Ubuntu chroot). No-op when they are already installed, when the Ubuntu container is missing, or
     * (with [ifConfigured]) when no saved agent MCP server uses uvx. Works in the background.
     */
    @Synchronized fun ensureUv(context: Context, ifConfigured: Boolean = false) {
        init(context)
        if (uvJob?.isActive == true) return
        uvJob = scope.launch {
            if (ifConfigured && !configuredAgentsUseUvx(LocalEnvironmentManager.getHomeDir(appContext))) return@launch
            if (uvInstalled()) return@launch
            if (ChrootSetup.install() == null && !File(rootfs(), "usr/bin/apt-get").exists()) return@launch
            // another setup (REA, Android Development) may be using the container: wait for it quietly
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
                    if (!_state.value.filesReady) {
                        fetchSetupFiles()
                        if (_state.value.isError) return@tryRunTask
                    }
                    if (shellTask(L.sculta.manager.uvAndUvxRunner, "uv", 1800)) {
                        report(L.sculta.manager.labelInstalled(L.sculta.manager.uvAndUvxRunner))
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
}
