package ai.picodev.data.agenttoolkit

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
import ai.picodev.data.sculta.ScultaManager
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
 * Settings → Agent Toolkit · Code & Memory: installs lightweight CLI tools for coding agents
 * (rg, ast-grep, code2prompt, tree-sitter, span, llm-wiki-cli) into Pico Dev's Ubuntu environment.
 */
object AgentToolkitManager {
    private const val TAG = "AgentToolkitManager"
    private const val PREFS = "agent_toolkit_settings"

    const val DEFAULT_SOURCE = ReaManager.DEFAULT_SOURCE
    private const val SCRIPTS_PATH = "agent-toolkit/skills/agent-toolkit/scripts"
    private val CHROOT_SHARE = ChrootSetup.shareDir("picodev-agent-toolkit")
    private const val SCRIPT = "install_agent_toolkit.sh"
    private const val PLUGIN_ID = "agent-toolkit"

    enum class Component(
        val part: String,
        private val labelText: () -> String,
        private val descriptionText: () -> String,
        val size: String,
        val bin: String,
        val statusKey: String,
        val versionKey: String
    ) {
        RG("rg", { L.agentToolkit.manager.ripgrep }, { L.agentToolkit.manager.ripgrepDescription }, "~3 MB", "rg", "rg", "rg_version"),
        SG("sg", { L.agentToolkit.manager.astGrep }, { L.agentToolkit.manager.astGrepDescription }, "~5 MB", "sg", "sg", "sg_version"),
        CODE2PROMPT("code2prompt", { L.agentToolkit.manager.code2prompt }, { L.agentToolkit.manager.code2promptDescription }, "~3 MB", "code2prompt", "code2prompt", "code2prompt_version"),
        TREE_SITTER("tree-sitter", { L.agentToolkit.manager.treeSitter }, { L.agentToolkit.manager.treeSitterDescription }, "~4 MB", "tree-sitter", "tree_sitter", "tree_sitter_version"),
        SPAN("span", { L.agentToolkit.manager.span }, { L.agentToolkit.manager.spanDescription }, "~2 MB", "span", "span", "span_version"),
        LLM_WIKI("llm-wiki", { L.agentToolkit.manager.llmWikiCli }, { L.agentToolkit.manager.llmWikiCliDescription }, "~3 MB", "llm-wiki-cli", "llm_wiki", "llm_wiki_version"),
        VISION_ANALYZE("vision-analyze", { L.agentToolkit.manager.visionAnalyze }, { L.agentToolkit.manager.visionAnalyzeDescription }, "~15 KB", "vision.ts", "vision_analyze", "vision_analyze_version");

        val label: String get() = labelText()
        val description: String get() = descriptionText()
        val needs: List<Component> get() = emptyList()
    }

    data class State(
        val ready: Boolean = false,
        val bootstrapInstalled: Boolean = false,
        val chroot: Boolean = false,
        val source: String = DEFAULT_SOURCE,
        val filesVersion: String? = null,
        val filesUpdate: String? = null,
        val installed: Set<Component> = emptySet(),
        val versions: Map<Component, String> = emptyMap(),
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
        val pluginInstalled: Boolean = false,
        val pluginVersion: String? = null
    ) {
        val filesReady: Boolean get() = filesVersion != null
        val requiredDone: Boolean get() = Component.entries.all { it in installed }
        val usable: Boolean get() = installed.isNotEmpty()
        val busy: Boolean get() = task != null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private lateinit var appContext: Context
    @Volatile private var job: Job? = null
    @Volatile private var runInstall: ChrootInstall? = null
    @Volatile private var stopJob: Job? = null
    private val wakeLock = ai.picodev.data.power.CpuLock("picodev:agent-toolkit-setup")

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }

    private val prefs get() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val prefix get() = LocalEnvironmentManager.getPrefixDir(appContext)
    private val shareDir get() = File(prefix, "share/picodev-agent-toolkit")
    private val pidFile get() = File(shareDir, ".task.pid")
    val setupScriptPath: String get() = File(shareDir, SCRIPT).absolutePath

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        _state.update { it.copy(source = prefs.getString("source", null) ?: DEFAULT_SOURCE) }
    }

    fun setOutputHidden(run: Long, hidden: Boolean) = _state.update { if (it.runId == run) it.copy(outputHidden = hidden) else it }
    fun clearMessage() = _state.update { it.copy(message = null, isError = false) }
    private fun report(message: String, isError: Boolean = false) = _state.update { it.copy(message = message, isError = isError) }

    fun refresh(force: Boolean = false) = scope.launch { refreshNow(force) }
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

    private suspend fun chrootStatus(install: ChrootInstall, force: Boolean): Map<String, String>? {
        val fresh = chrootStatusFor == install.path && System.currentTimeMillis() - chrootStatusAt < CHROOT_STATUS_MS
        if (!force && fresh) return chrootStatus
        var status = ChrootSetup.status(appContext, install, CHROOT_SHARE, SCRIPT)
        if (status == null && prefs.getString("files_source", _state.value.source) == _state.value.source &&
            File(shareDir, SCRIPT).exists() && copyFilesToChroot(install)) {
            status = ChrootSetup.status(appContext, install, CHROOT_SHARE, SCRIPT)
        }
        chrootStatus = status
        chrootStatusFor = install.path
        chrootStatusAt = System.currentTimeMillis()
        return status
    }

    private fun filesVersion(): String? = runCatching {
        JSONObject(File(shareDir, "files.json").readText()).optString("version").ifBlank { null }
    }.getOrNull()?.takeIf { File(shareDir, SCRIPT).exists() }

    private suspend fun refreshChroot(install: ChrootInstall, force: Boolean, passive: Boolean) {
        val snapshot = if (passive) chrootStatus.takeIf { chrootStatusFor == install.path } else chrootStatus(install, force)
        val status = snapshot.orEmpty()
        val installed = buildSet { Component.entries.filter { status[it.statusKey] == "yes" }.forEach { add(it) } }
        val versions = buildMap {
            Component.entries.forEach { c ->
                val v = status[c.versionKey]?.trim().orEmpty()
                if (v.isNotBlank() && v != "missing") put(c, v)
            }
        }
        val filesVersion = filesVersion()
        _state.update {
            it.copy(
                ready = true, bootstrapInstalled = true, chroot = true, runtimePath = install.path,
                doctorAt = it.doctorAt.takeIf { _ -> it.runtimePath == install.path },
                statusKnown = snapshot != null,
                filesVersion = filesVersion.takeIf { _ -> prefs.getString("files_source", it.source) == it.source },
                previousSource = filesVersion != null && prefs.getString("files_source", it.source) != it.source,
                filesUpdate = it.filesUpdate?.takeIf { v -> v != filesVersion },
                installed = installed, versions = versions
            )
        }
    }

    private suspend fun copyFilesToChroot(install: ChrootInstall): Boolean {
        val names = runCatching {
            val arr = JSONObject(File(shareDir, "files.json").readText()).optJSONArray("files")
            arr?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        }.getOrDefault(emptyList()).filter { Regex("[A-Za-z0-9._-]+").matches(it) } + "files.json"
        val r = ChrootSetup.copyIn(appContext, install, shareDir, names.distinct(), CHROOT_SHARE) { name -> !name.endsWith(".json") }
        if (!r.ok) Log.w(TAG, "copying the setup files into the chroot: ${r.message()}")
        return r.ok
    }

    private fun binPath(name: String): File = File(prefix, "bin/$name")
    private fun isInstalledLocal(c: Component): Boolean = when (c) {
        Component.LLM_WIKI -> binPath("llm-wiki-cli").canExecute() || binPath("llm-wiki").canExecute()
        Component.VISION_ANALYZE -> File(LocalEnvironmentManager.getHomeDir(appContext), ".config/opencode/plugins/vision.ts").let { it.isFile && it.length() > 0 }
        else -> binPath(c.bin).canExecute()
    }
    private fun localVersion(c: Component): String? {
        if (c == Component.VISION_ANALYZE) {
            val f = File(LocalEnvironmentManager.getHomeDir(appContext), ".config/opencode/plugins/vision.ts")
            return if (f.isFile && f.length() > 0) "free_first" else null
        }
        val cmd = when (c) {
            Component.LLM_WIKI -> when {
                binPath("llm-wiki-cli").canExecute() -> binPath("llm-wiki-cli")
                binPath("llm-wiki").canExecute() -> binPath("llm-wiki")
                else -> null
            }
            else -> binPath(c.bin).takeIf { it.canExecute() }
        } ?: return null
        return runCatching {
            val p = ProcessBuilder(cmd.absolutePath, "--version").redirectErrorStream(true).start()
            val finished = p.waitFor(3, TimeUnit.SECONDS)
            val out = if (finished) p.inputStream.bufferedReader().use { it.readText() }.lineSequence().firstOrNull()?.trim().orEmpty() else null
            if (!finished) p.destroyForcibly()
            if (finished) out?.ifBlank { null } else null
        }.getOrNull()
    }

    private fun pluginInfo(): Pair<Boolean, String?> {
        val ext = runCatching {
            ai.picodev.ui.browser.BrowserExtensionManager.instance.extensions.firstOrNull { it.id == PLUGIN_ID || it.folderName == PLUGIN_ID }
        }.getOrNull()
        return (ext != null) to ext?.version
    }

    private suspend fun refreshNow(force: Boolean = false, passive: Boolean = false) {
        val ctx = appContext
        val (pluginInstalled, pluginVersion) = pluginInfo()
        ChrootSetup.install()?.let { refreshChroot(it, force, passive); _state.update { it.copy(pluginInstalled = pluginInstalled, pluginVersion = pluginVersion) }; return }
        val installed = buildSet { Component.entries.filter { isInstalledLocal(it) }.forEach { add(it) } }
        val versions = buildMap { installed.forEach { c -> localVersion(c)?.let { put(c, it) } } }
        val filesVersion = filesVersion()
        _state.update {
            it.copy(
                ready = true, bootstrapInstalled = LocalEnvironmentManager.isInstalled(ctx), chroot = false,
                runtimePath = null, doctorAt = it.doctorAt.takeIf { _ -> it.runtimePath == null }, statusKnown = true,
                filesVersion = filesVersion.takeIf { _ -> prefs.getString("files_source", it.source) == it.source },
                previousSource = filesVersion != null && prefs.getString("files_source", it.source) != it.source,
                filesUpdate = it.filesUpdate?.takeIf { v -> v != filesVersion },
                installed = installed, versions = versions,
                pluginInstalled = pluginInstalled, pluginVersion = pluginVersion
            )
        }
    }

    @Synchronized fun setSource(source: String) {
        check(job?.isCompleted != false) { L.sculta.manager.somethingIsAlreadyRunningWaitFor }
        val value = source.trim().ifBlank { DEFAULT_SOURCE }
        val parsed = PluginRepositories.parse(value)
        val label = if (parsed.ref.isBlank()) "${parsed.slug}@main" else parsed.label
        if (label == _state.value.source) return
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
            runCatching { File(shareDir, "files.json").delete() }
            runCatching { names.forEach { File(shareDir, "$it.part").delete() } }
            throw e
        }
    }

    fun checkForUpdate() = scope.launch {
        val requested = _state.value.source
        if (_state.value.checkingSource) return@launch
        _state.update { it.copy(checkingSource = true) }
        runCatching { JSONObject(httpGet(rawUrl("files.json"))).optString("version").also { require(it.isNotBlank()) } }
            .onSuccess { remote ->
                val local = _state.value.filesVersion
                val newer = remote.isNotBlank() && (local == null || (PluginVersions.compare(remote, local) ?: 0) > 0)
                _state.update {
                    if (it.source != requested || it.busy) it
                    else it.copy(filesUpdate = remote.takeIf { newer }, message = if (newer) L.settings.shell.version(remote) else L.settings.setup.upToDate, isError = false)
                }
            }
            .onFailure { if (_state.value.source == requested && !_state.value.busy) report(L.settings.setup.sourceError, isError = true) }
        _state.update { it.copy(checkingSource = false) }
    }

    fun plan(wanted: Collection<Component>, reinstall: Boolean = false): List<Component> {
        val installed = _state.value.installed
        val result = mutableSetOf<Component>()
        for (c in wanted) {
            c.needs.filter { it !in installed }.forEach { result.add(it) }
            if (reinstall || c !in installed) result.add(c)
        }
        return result.sortedBy { it.ordinal }
    }

    fun install(component: Component) = installAll(plan(listOf(component), reinstall = true), single = component)

    fun installAll(components: List<Component>, single: Component? = null) {
        if (components.isEmpty()) { report(L.sculta.manager.everythingSelectedIsAlreadyInstalled); return }
        runTask(single?.part ?: "batch") {
            val chroot = ChrootSetup.install()
            val needed = components.sumOf { StorageSpace.parseSize(it.size) }
            StorageSpace.shortage(chroot?.let { File(it.path) } ?: appContext.filesDir, needed + StorageSpace.MARGIN_BYTES,
                if (components.size == 1) components[0].label else L.sculta.manager.theseComponentscountParts(components.size))?.let {
                report(it, isError = true); return@runTask
            }
            UbuntuSetup.checkTarget(runInstall?.path)
            if (!_state.value.filesReady) { fetchSetupFiles(); if (_state.value.isError) return@runTask }
            _state.update { it.copy(batch = components, batchIndex = 0) }
            for ((i, c) in components.withIndex()) {
                currentCoroutineContext().ensureActive()
                UbuntuSetup.checkTarget(runInstall?.path)
                _state.update { it.copy(installing = c, batchIndex = i) }
                val label = if (components.size > 1) L.sculta.manager.stepValueOfComponentscountLabel(i + 1, components.size, c.label) else c.label
                if (!shellTask("$label…", "--part ${c.part}", 1800)) return@runTask
                refreshNow(force = true)
            }
            report(if (components.size == 1) L.sculta.manager.labelInstalled(components[0].label) else L.sculta.manager.installedComponentscountParts(components.size))
        }
    }

    @Synchronized fun stop() {
        if (!_state.value.busy || _state.value.stopping) return
        _state.update { it.copy(stopping = true) }
        val chroot = runInstall
        val task = _state.value.task
        if (task != "status") {
            if (chroot != null) { stopJob = scope.launch { ChrootSetup.stopScript(appContext, chroot, CHROOT_SHARE) } }
            else { val pid = runCatching { pidFile.readText().trim().toInt() }.getOrNull(); stopJob = scope.launch { if (pid != null) killTree(pid) } }
        }
        job?.cancel()
        report(L.settings.setup.stopResult, isError = true)
    }

    fun runDoctor() = runTask("doctor") {
        _state.update { it.copy(doctorAt = null) }
        val passed = shellTask(L.sculta.manager.checkingTheTools, "--check", 300)
        _state.update { it.copy(doctorAt = System.currentTimeMillis(), doctorPassed = passed, doctorLog = it.log) }
    }

    fun uninstall() = runTask("uninstall") {
        if (shellTask(L.agentToolkit.manager.removingAgentToolkitTools, "--uninstall", 300)) {
            report(L.agentToolkit.manager.agentToolkitToolsRemoved)
        }
    }

    fun installSkillPlugin() = runTask("plugin") {
        ai.picodev.ui.browser.PluginRepositories.init(appContext)
        val wanted = PluginRepositories.parse(_state.value.source)
        _state.update { it.copy(progress = wanted.label) }
        val repo = PluginRepositories.repos.firstOrNull { it.slug.equals(wanted.slug, ignoreCase = true) }
            ?: withContext(Dispatchers.Main) {
                val plain = if (wanted.ref == "main") wanted.copy(ref = "") else wanted
                PluginRepositories.add(plain)
                plain
            }
        appendLog("Repository ${repo.label}")
        _state.update { it.copy(progress = repo.label) }
        PluginRepositories.refresh(repo)
        val listing = PluginRepositories.listings[repo.label]
            ?: throw IllegalStateException(PluginRepositories.errors[repo.label] ?: "Could not read ${repo.label}")
        val plugin = listing.plugins.firstOrNull { it.id == PLUGIN_ID || it.path.substringAfterLast('/') == PLUGIN_ID }
            ?: throw IllegalStateException("No Agent Toolkit plugin found in ${repo.label}")
        val existing = PluginRepositories.installedFor(repo, plugin)
        _state.update { it.copy(progress = plugin.version) }
        val result = PluginRepositories.install(repo, plugin, existing?.folderName ?: PLUGIN_ID, existing?.id)
        appendLog("✓ ${result.name} ${result.version}")
        val inst = PluginRepositories.installedFor(repo, plugin)
        _state.update { it.copy(pluginInstalled = inst != null, pluginVersion = inst?.version ?: result.version) }
        report("${result.name} ${result.version}")
    }

    @Synchronized private fun runTask(task: String, block: suspend () -> Unit) {
        if (job?.isCompleted == false) return
        if (ReaManager.state.value.busy) { report(L.sculta.manager.reasSetupIsRunning, isError = true); return }
        if (AndroidDevManager.state.value.busy) { report(L.sculta.manager.androidDevSetupIsRunning, isError = true); return }
        if (ScultaManager.state.value.busy) { report(L.agentToolkit.manager.scultaSetupIsRunning, isError = true); return }
        val target = ChrootSetup.install()
        if (_state.value.ready && _state.value.runtimePath != target?.path) {
            report(L.settings.setup.runtimeChanged, isError = true); refreshPage(); return
        }
        runInstall = target
        stopJob = null
        job = UbuntuSetup.launchOnce(scope, { report(L.settings.setup.runOther, isError = true) }) {
            _state.update { it.copy(task = task, runId = it.runId + 1, outputHidden = false, stopping = false, logTask = task, log = emptyList(), progress = null, message = null, isError = false, installing = null, batch = emptyList(), batchIndex = 0) }
            wakeLock.acquire(appContext, 3 * 60 * 60 * 1000L)
            try {
                UbuntuSetup.checkTarget(target?.path)
                if (task in setOf("doctor", "uninstall")) check(!_state.value.previousSource) { L.settings.setup.sourceChanged }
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
                withContext(NonCancellable) {
                    stopJob?.join()
                    if (task != "status") runCatching { refreshNow(force = true, passive = target?.path != ChrootSetup.install()?.path) }
                }
                _state.update { it.copy(task = null, stopping = false, progress = null, installing = null, message = if (it.stopping) L.settings.setup.stopResult else it.message, isError = it.stopping || it.isError) }
            }
        }
    }

    private fun relocateSetupFiles() {
        runCatching { TermuxRelocation.relocateIfNeeded(appContext, shareDir) }
            .onFailure { Log.w(TAG, "relocating the setup files: ${it.message}") }
    }

    private suspend fun shellTask(progress: String, args: String, timeoutSeconds: Long): Boolean {
        val script = File(shareDir, SCRIPT)
        if (!script.exists()) throw IllegalStateException(L.sculta.manager.theSetupFilesAreMissingTap)
        UbuntuSetup.checkTarget(runInstall?.path)
        runInstall?.let { return chrootTask(it, progress, args, timeoutSeconds) }
        relocateSetupFiles()
        _state.update { it.copy(progress = progress) }
        appendLog("$ bash $SCRIPT $args")
        val command = "echo $$ > '${pidFile.absolutePath}'; exec bash '${script.absolutePath}' $args < /dev/null"
        val result = LocalEnvironmentManager.executeCommand(
            command, appContext, timeoutSeconds = timeoutSeconds,
            customEnv = mapOf("DEBIAN_FRONTEND" to "noninteractive"),
            onOutputLine = { line -> if (line.isNotBlank()) appendLog(line.trimEnd()) }
        )
        if (result.exitCode != 0) {
            val last = if (_state.value.log.takeLast(40).any(StorageSpace::isOutOfSpaceLine)) StorageSpace.outOfSpaceMessage()
                else _state.value.log.lastOrNull { it.startsWith("✗") }?.removePrefix("✗ ")
            report(last ?: L.sculta.manager.theStepStepFailedExitExitcode(args, result.exitCode), isError = true)
            return false
        }
        return true
    }

    private suspend fun chrootTask(install: ChrootInstall, progress: String, args: String, timeoutSeconds: Long): Boolean {
        if (!copyFilesToChroot(install)) throw IllegalStateException(L.sculta.manager.couldNotCopyTheSetupFiles2)
        _state.update { it.copy(progress = progress) }
        appendLog("$ bash $SCRIPT $args   (in the Ubuntu chroot, as root)")
        val r = ChrootSetup.runScript(appContext, install, CHROOT_SHARE, SCRIPT, args.split(' ').filter { it.isNotBlank() },
            timeoutSeconds * 1000) { line -> if (line.isNotBlank()) appendLog(line.trimEnd()) }
        if (!r.ok) {
            val last = if (_state.value.log.takeLast(40).any(StorageSpace::isOutOfSpaceLine)) StorageSpace.outOfSpaceMessage()
                else _state.value.log.lastOrNull { it.startsWith("✗") }?.removePrefix("✗ ") ?: r.message().ifBlank { null }
            report(last ?: L.sculta.manager.theStepStepFailedExitExitcode(args, r.exitCode), isError = true)
            return false
        }
        return true
    }

    private fun appendLog(line: String) = _state.update { it.copy(log = (it.log + line).takeLast(600)) }

    private suspend fun killTree(root: Int) {
        fun children(): Map<Int, List<Int>> = File("/proc").listFiles().orEmpty().mapNotNull { dir ->
            val pid = dir.name.toIntOrNull() ?: return@mapNotNull null
            val stat = runCatching { File(dir, "stat").readText() }.getOrNull() ?: return@mapNotNull null
            val ppid = stat.substringAfterLast(')').trim().split(' ').getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
            ppid to pid
        }.groupBy({ it.first }, { it.second })
        fun tree(): List<Int> {
            val map = children(); val out = mutableListOf(root); var i = 0
            while (i < out.size) { out.addAll(map[out[i]].orEmpty()); i++ }; return out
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
}
