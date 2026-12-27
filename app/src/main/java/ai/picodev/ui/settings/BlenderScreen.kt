@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ai.picodev.ui.settings

import ai.picodev.ui.settings.components.*
import kotlinx.coroutines.launch
import ai.picodev.data.clipboard.SafeClipboard
import ai.picodev.R
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.picodev.data.blender.BlenderManager
import ai.picodev.data.blender.BlenderManager.Component
import ai.picodev.theme.QuotaGreen
import ai.picodev.ui.components.mergedIntoRow
import kotlinx.coroutines.delay
import ai.picodev.i18n.L
import ai.picodev.ui.settings.search.SearchableSetting
import ai.picodev.ui.settings.search.searchableSetting

/**
 * Settings → Blender · 3D Modeling: sets up Blender 4.0 with Xvfb, the uv / uvx runner and the mcp-for-blender
 * add-on in the proot-distro Ubuntu container (or in Pico Dev's Ubuntu chroot when that is the phone's runtime),
 * then starts the background Blender server agents connect to with `uvx mcp-for-blender`.
 *
 * Blender works with any agent: it is connected in each agent's own MCP settings with the Blender preset
 * ([BlenderServerDialog]). Manual command examples remain available for other agents.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BlenderScreen(
    cardBg: Color,
    cardBorder: BorderStroke,
    agentLinks: @Composable () -> Unit,
    onOpenTerminalSetup: () -> Unit
) {
    val context = LocalContext.current
    if (setupForeground()) LaunchedEffect(Unit) {
        BlenderManager.init(context)
        BlenderManager.refreshPage().join()
        // The terminal and other screens change things while the user is away; keep the page live
        while (true) {
            delay(2000)
            if (!BlenderManager.state.value.busy) BlenderManager.refreshPage().join()
        }
    }
    val state by BlenderManager.state.collectAsState()
    val busy = state.busy

    // Installs take minutes: keep the screen on while one runs (the manager also holds a wake lock)
    ai.picodev.ui.components.KeepScreenOn(LocalSettingsPresented.current && busy)

    val scroll = rememberScrollState()
    var confirm by remember(state.source, state.runtimePath, state.containerName, busy) { mutableStateOf(false) }
    if (LocalSettingsReady.current && busy) LaunchedEffect(state.runId) { scroll.scrollTo(0) }
    Column(
        Modifier.fillMaxSize().settingsScroll(scroll).padding(horizontal = 16.dp, vertical = SettingsGap),
        verticalArrangement = Arrangement.spacedBy(SettingsGap)
    ) {
        ai.picodev.ui.settings.search.searchDependency(!state.isError || busy || state.logTask != "files",
            "settings.blender.setupFiles", L.settings.blender.setupFiles) { it == "settings.setup.retryFiles" }
        ai.picodev.ui.settings.search.searchDependency(!state.isError || busy || state.logTask != "doctor",
            "settings.blender.checkItWorks", L.settings.blender.checkItWorks) { it == "settings.setup.retryCheck" }
        SetupOutput(
            SettingsSection.BLENDER.title, state.runId, busy, state.progress, state.log, state.message, state.isError,
            BlenderManager::clearMessage, state.stopping, BlenderManager::stop,
            state.batch.map { it.label }, state.batchIndex,
            hidden = state.outputHidden, setHidden = { BlenderManager.setOutputHidden(state.runId, it) },
            recovery = {
                when (state.logTask) {
                    "files" -> TextButton(modifier = Modifier.searchableSetting(SettingsSection.BLENDER, L.settings.setup.retryFiles),
                        onClick = BlenderManager::downloadSetupFiles) { Text(L.settings.setup.retryFiles) }
                    "doctor" -> TextButton(modifier = Modifier.searchableSetting(SettingsSection.BLENDER, L.settings.setup.retryCheck),
                        enabled = state.filesReady, onClick = BlenderManager::runDoctor) { Text(L.settings.setup.retryCheck) }
                    else -> { if (state.batch.isNotEmpty()) Hint(L.settings.setup.diagnostic) }
                }
            }
        )
        BlenderIntroCard(state)

        if (!state.ready) {
            SettingsStatus(SettingsState.Busy, L.common.checking)
            return@Column
        }
        if (!state.bootstrapInstalled) {
            ai.picodev.ui.settings.search.missingSearchItem(true)
            BlenderInfoCard(L.settings.blender.installTheTerminalFirst, cardBg, cardBorder) {
                Hint(L.settings.blender.blenderInstallsIntoPicoDevsTerminal)
            }
            SettingsRowGroup(listOf(SettingsRowItem(Icons.Outlined.Terminal, MaterialTheme.colorScheme.primary,
                SettingsSection.TERMINAL.title, onClick = onOpenTerminalSetup)))
            return@Column
        }

        ai.picodev.ui.settings.search.searchDependency(!state.chroot, "common.install", L.common.install) {
            it == "settings.setup.checkEnvironment"
        }
        if (state.chroot) {
            SearchableSetting(SettingsSection.BLENDER, L.settings.setup.checkEnvironment, keywords = "ubuntu root status") {
                SettingsCardRow {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Hint(if (state.statusKnown) L.settings.setup.checkHint else L.settings.setup.unknown)
                        if (!state.filesReady && !state.statusKnown) Hint(L.settings.setup.downloadRequired)
                        TextButton(enabled = !busy, onClick = BlenderManager::checkEnvironment) {
                            Text(L.settings.setup.checkEnvironment)
                        }
                    }
                }
            }
        }
        val requestedRow = ai.picodev.ui.settings.search.LocalSettingsSearchNav.current?.target?.row
        ai.picodev.ui.settings.search.searchDependency(busy, "common.install", L.common.install) {
            it in listOf("settings.setup.review", "common.selectAll", "common.clear")
        }
        // Step 1: setup files, downloaded on demand (nothing of Blender ships in the app)
        SearchableSetting(SettingsSection.BLENDER, L.settings.blender.setupFiles,
            hint = L.settings.blender.setupFilesHelp, keywords = "download scripts update source") {
            SetupStep(
                1, L.settings.blender.setupFiles,
                when {
                    state.filesUpdate != null -> L.common.update
                    state.filesVersion != null -> L.settings.shell.version(state.filesVersion)
                    else -> null
                },
                initiallyOpen = !state.filesReady && !state.busy,
                reveal = (state.isError && state.logTask == "files") || requestedRow in listOf(
                    "common.checkForUpdate", "settings.blender.getSetupFiles",
                    "settings.blender.downloadAgain", "settings.shell.repoLabel")
            ) {
                Hint(L.settings.blender.setupFilesHelp)
                if (state.previousSource) Hint(L.settings.setup.sourceChanged)
                SetupFiles(state.source, BlenderManager.DEFAULT_SOURCE, !busy && !state.checkingSource,
                    L.settings.rea.aForkOfThePicoDevPlugins,
                    Modifier.searchableSetting(SettingsSection.BLENDER, L.settings.shell.repoLabel)) {
                    BlenderManager.setSource(it)
                    BlenderManager.checkForUpdate()
                }
                ai.picodev.ui.settings.search.searchDependency(state.filesReady, "settings.blender.setupFiles",
                    L.settings.blender.setupFiles) { it == "settings.blender.getSetupFiles" }
                ai.picodev.ui.settings.search.searchDependency(!state.filesReady || state.filesUpdate != null, "settings.blender.setupFiles",
                    L.settings.blender.setupFiles) { it == "settings.blender.downloadAgain" }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        state.filesVersion == null -> Button(modifier = Modifier.searchableSetting(SettingsSection.BLENDER, L.settings.blender.getSetupFiles), enabled = !busy, onClick = BlenderManager::downloadSetupFiles) {
                            Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(L.settings.blender.getSetupFiles)
                        }
                        state.filesUpdate != null -> Button(enabled = !busy, onClick = BlenderManager::downloadSetupFiles) {
                            Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(L.settings.blender.updateToVFilesupdate(state.filesUpdate))
                        }
                        else -> OutlinedButton(modifier = Modifier.searchableSetting(SettingsSection.BLENDER, L.settings.blender.downloadAgain), enabled = !busy, onClick = BlenderManager::downloadSetupFiles) { Text(L.settings.blender.downloadAgain) }
                    }
                    if (state.checkingSource) Hint(L.settings.setup.checkingSource)
                    if (!state.checkingSource) {
                        TextButton(modifier = Modifier.searchableSetting(SettingsSection.BLENDER, L.common.checkForUpdate), enabled = !busy, onClick = BlenderManager::checkForUpdate) { Text(L.common.checkForUpdate) }
                    }
                }
            }
        }

        // Step 2: the parts, installed one by one or several at once
        SearchableSetting(SettingsSection.BLENDER, L.common.install, keywords = "uv blender xvfb addon ubuntu components") {
            InstallStep(state)
        }

        // Step 3: health check
        SearchableSetting(SettingsSection.BLENDER, L.settings.blender.checkItWorks,
            hint = L.settings.blender.runsBlenderDoctor, keywords = "doctor health test") {
            SetupStep(3, L.settings.blender.checkItWorks, null,
                reveal = state.task == "doctor" || requestedRow == "settings.blender.runHealthCheck") {
                Hint(L.settings.blender.runsBlenderDoctor)
                OutlinedButton(modifier = Modifier.searchableSetting(SettingsSection.BLENDER, L.settings.blender.runHealthCheck),
                    enabled = !busy && state.usable && state.filesReady, onClick = BlenderManager::runDoctor) {
                    Icon(Icons.Outlined.HealthAndSafety, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(L.settings.blender.runHealthCheck)
                }
                if (!state.filesReady) Hint(L.settings.setup.installFiles)
                DoctorResult(state.doctorAt, state.doctorPassed, state.doctorLog)
                Text(L.settings.blender.tryInChat, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                listOf(
                    L.settings.blender.exampleCubeOnPlane,
                    L.settings.blender.exampleRenderPreview,
                    L.settings.blender.exampleSaveBlend
                ).forEach { CopyLine(it) }
            }
        }

        // Step 4: the background server and connecting it to an agent
        SearchableSetting(SettingsSection.BLENDER, L.settings.blender.connectBlenderToYourAgent, keywords = "mcp server claude codex") {
            SetupStep(4, L.settings.blender.connectBlenderToYourAgent, null,
                reveal = state.task in setOf("server-start", "server-stop") || requestedRow == "settings.blender.backgroundServer") {
                ConnectGuide(state, busy)
            }
        }

        if (ai.picodev.data.preferences.AuthPreferences.currentRemoteMode) {
            SettingsCardRow { SettingsGroupLabel(L.settings.rea.serverModeIsOnAgentsStart) }
        }
        agentLinks()

        SearchableSetting(SettingsSection.BLENDER, L.settings.blender.setUpInTheTerminal,
            hint = L.settings.blender.preferTheTerminalOrSettingUp, keywords = "manual commands shell") {
            ManualSetupCard(state, cardBg, cardBorder)
        }

        RemoveCard(state, busy, cardBg, cardBorder) { confirm = true }
    }

    if (LocalSettingsPresented.current && confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(L.settings.blender.removeBlenderTitle) },
            text = { Text(L.settings.blender.removesBlenderDialog) },
            confirmButton = {
                TextButton(onClick = { BlenderManager.uninstall(); confirm = false }) { Text(L.common.remove, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(L.common.cancel) } }
        )
    }
}

@Composable
private fun BlenderIntroCard(state: BlenderManager.State) {
    SettingsCardRow {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_blender_tool), null, tint = Color.Unspecified, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(10.dp))
                Text(L.settings.dialog.blender3dModeling, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                when {
                    !state.ready -> Unit
                    !state.statusKnown -> Pill(L.settings.adbConnect.notChecked, MaterialTheme.colorScheme.primary)
                    state.usable && state.requiredDone -> Pill(L.common.ready, QuotaGreen)
                    state.installed.isNotEmpty() -> Pill(L.common.partlySetUp, Amber)
                    else -> Pill(L.settings.blender.notSetUp, MaterialTheme.colorScheme.primary)
                }
            }
            Hint(L.settings.blender.purpose)
            if (state.ready) {
                Text(if (state.chroot) L.settings.setup.chroot else L.settings.setup.container,
                    fontWeight = FontWeight.Medium, fontSize = 14.sp)
                Hint(L.settings.rea.fromSource(state.source))
                if (state.source != BlenderManager.DEFAULT_SOURCE) Hint(L.settings.setup.verifySource)
            }
            Hint(if (state.usable && state.requiredDone) L.settings.blender.readyText else L.settings.blender.installOnlyThePartsYouNeed)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstallStep(state: BlenderManager.State) {
    val busy = state.busy
    val installedCount = state.installed.size
    val total = Component.entries.size
    // What the user ticked; starts with every missing part
    val selected = rememberSetupChoices<Component>()
    var initialized by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.ready, state.installed) {
        if (!initialized && state.ready) {
            selected.clear()
            selected.addAll(Component.entries.filter { it !in state.installed })
            initialized = true
        } else {
            selected.removeAll { it in state.installed }
        }
    }
    val plan = BlenderManager.plan(selected.toList())

    var review by remember(plan, state.source, state.filesVersion, state.runtimePath, state.containerName, busy) { mutableStateOf(false) }
    if (review && LocalSettingsPresented.current) {
        InstallReview(state.source, if (state.chroot) L.settings.setup.chroot else L.settings.setup.container,
            plan.map { part ->
                val line = L.settings.shell.versionStatus(part.label, part.size)
                val reason = selected.firstOrNull { part in it.needs }
                if (part in selected || reason == null) line else line + "\n" + L.settings.setup.autoAdded(reason.label)
            }, !state.filesReady,
            total = ai.picodev.data.local.StorageSpace.format(plan.sumOf { ai.picodev.data.local.StorageSpace.parseSize(it.size) }),
            onCancel = { review = false },
            onInstall = {
                review = false
                val current = BlenderManager.state.value
                if (!current.busy && current.source == state.source && current.runtimePath == state.runtimePath &&
                    current.filesVersion == state.filesVersion && plan == BlenderManager.plan(selected.toList())) BlenderManager.installAll(plan)
            })
    }

    SetupStep(
        2, L.common.install,
        if (installedCount > 0) L.settings.shell.installedCount(installedCount, total) else null,
        initiallyOpen = !state.requiredDone,
        reveal = (state.isError && state.batch.isNotEmpty()) || ai.picodev.ui.settings.search.LocalSettingsSearchNav.current?.target?.row in
            listOf("settings.setup.parts", "common.selectAll", "common.clear", "settings.setup.review")
    ) {
        Hint(L.settings.blender.pickThePartsYouNeedAnd)
        val facts = listOfNotNull(
            state.containerName?.let { if (state.chroot) L.settings.rea.ubuntuChrootValue(it) else L.settings.rea.containerValue(it) },
            state.blenderVersion?.let { L.settings.blender.blenderVersion(it) }
        )
        if (facts.isNotEmpty()) Mono(facts.joinToString("\n"))

        var parts by rememberSaveable { mutableStateOf(false) }
        TextButton(modifier = Modifier.searchableSetting(SettingsSection.BLENDER, L.settings.setup.parts),
            onClick = { parts = !parts }) {
            Text(L.settings.setup.parts, Modifier.weight(1f))
            Text(if (parts) L.common.hide else L.common.show)
        }
        if (parts) {
            Component.entries.forEach { c ->
                ComponentRow(c, state, c in selected, busy) { on -> if (on) selected.add(c) else selected.remove(c) }
            }
        }
        if (!busy) {
            if (plan.isNotEmpty()) {
                val extra = plan.filter { it !in selected }
                Hint(
                    if (extra.isNotEmpty()) L.settings.blender.installsCountPartsPartsExtraAdded(plan.size, plan.joinToString(", ") { it.label }, extra.joinToString(", ") { it.label })
                    else L.settings.blender.installsCountPartsParts(plan.size, plan.joinToString(", ") { it.label })
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(modifier = Modifier.searchableSetting(SettingsSection.BLENDER, L.settings.setup.review),
                    enabled = plan.isNotEmpty() && (state.statusKnown || !state.filesReady), onClick = { review = true }) {
                    Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                    Text(L.settings.setup.review)
                }
                TextButton(modifier = Modifier.searchableSetting(SettingsSection.BLENDER, L.common.selectAll), onClick = {
                    selected.clear(); selected.addAll(Component.entries.filter { it !in state.installed })
                }) { Text(L.common.selectAll) }
                TextButton(modifier = Modifier.searchableSetting(SettingsSection.BLENDER, L.common.clear), onClick = { selected.clear() }) { Text(L.common.clear) }
            }
            if (plan.isEmpty()) Hint(L.settings.blender.nothingToInstall)
            if (!state.filesReady) Hint(L.settings.blender.theSetupFilesAreDownloadedFirst)
            if (!state.statusKnown && state.filesReady) Hint(L.settings.setup.checkBeforeInstall)
        }
    }
}

@Composable
private fun ComponentRow(c: Component, state: BlenderManager.State, checked: Boolean, busy: Boolean, onCheck: (Boolean) -> Unit) {
    val installed = c in state.installed
    val plan = BlenderManager.plan(listOf(c), reinstall = true)
    val action = if (!installed) L.common.install else L.common.reinstall
    SetupPart(c.label, c.description, c.size,
        installed, state.installing == c, !busy && (state.statusKnown || !state.filesReady), checked, onCheck,
        action, plan.map { it.label }, state.source, state.chroot, state.filesReady,
        install = {
            val current = BlenderManager.state.value
            if (!current.busy && current.source == state.source && current.runtimePath == state.runtimePath &&
                current.filesVersion == state.filesVersion && plan == BlenderManager.plan(listOf(c), reinstall = true)) {
                BlenderManager.install(c)
            }
        })
}

/** The background Blender server switch and what to add in each agent's MCP settings. */
@Composable
private fun ConnectGuide(state: BlenderManager.State, busy: Boolean) {
    Hint(L.settings.blender.serverDescription)
    SearchableSetting(SettingsSection.BLENDER, L.settings.blender.backgroundServer,
        hint = L.settings.blender.backgroundServerHint, keywords = "server start stop xvfb") {
        SwitchRow(
            L.settings.blender.backgroundServer,
            L.settings.blender.backgroundServerHint,
            state.serverRunning,
            enabled = !busy && state.usable && state.filesReady
        ) { BlenderManager.setServerRunning(it) }
    }
    CopyLine("xvfb-run -a blender --python ~/start_blender_mcp.py", mono = true)
    if (state.serverRunning) {
        Hint(state.serverPid?.let { L.settings.blender.serverRunningPid(it) } ?: L.settings.blender.serverRunning)
    }
    if (!state.usable) Hint(L.settings.blender.installBlenderFirst)
    if (busy && state.task == "server-start") Hint(L.settings.blender.serverStartingHint)
    Text(L.settings.blender.connectToYourAgent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    Hint(L.settings.blender.connectToAgentHelp)
    CopyLine("uvx mcp-for-blender", mono = true)
}

@Composable
private fun SwitchRow(title: String, text: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }
            .semantics { role = Role.Switch; toggleableState = ToggleableState(checked) }
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Text(text, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = onChange, modifier = Modifier.mergedIntoRow())
    }
}

@Composable
private fun ManualSetupCard(state: BlenderManager.State, cardBg: Color, cardBorder: BorderStroke) {
    val requested = ai.picodev.ui.settings.search.LocalSettingsSearchNav.current?.target?.row
    var open by rememberSaveable { mutableStateOf(requested == "settings.blender.setUpInTheTerminal") }
    val repo = runCatching { ai.picodev.ui.browser.PluginRepositories.parse(state.source) }.getOrNull()
    val raw = "https://raw.githubusercontent.com/${repo?.slug ?: "HassanDevo/Pico-Dev-RSS"}/${repo?.ref?.ifBlank { "main" } ?: "main"}/blender/skills/blender/scripts"
    // In the Ubuntu chroot the scripts run inside it, as root (Pico Dev copies the files to /opt/picodev/share/picodev-blender)
    val chrootSetup = "sudo env PICODEV_RUNTIME=chroot bash /opt/picodev/share/picodev-blender/blender-setup.sh"
    val steps = if (state.chroot) listOf(
        L.settings.blender.n1SeeEveryStep to "$chrootSetup help",
        L.settings.blender.n2InstallAllParts to "$chrootSetup all",
        L.settings.blender.n3CheckIt to "$chrootSetup doctor",
        L.settings.blender.n4StartTheBackgroundServer to "$chrootSetup start",
        L.settings.blender.n5ConnectItToAnAgent to "uvx mcp-for-blender"
    ) else listOf(
        L.settings.blender.n1DownloadTheSetupFiles to
            "mkdir -p \$PREFIX/share/picodev-blender && cd \$PREFIX/share/picodev-blender && for f in files.json blender-setup.sh blender-chroot; do curl -fsSLO $raw/\$f; done",
        L.settings.blender.n2SeeEveryStep to "bash \$PREFIX/share/picodev-blender/blender-setup.sh help",
        L.settings.blender.n3InstallAllParts to "bash \$PREFIX/share/picodev-blender/blender-setup.sh all",
        L.settings.blender.n4CheckIt to "bash \$PREFIX/share/picodev-blender/blender-setup.sh doctor",
        L.settings.blender.n5StartTheBackgroundServer to "bash \$PREFIX/share/picodev-blender/blender-setup.sh start",
        L.settings.blender.n6ConnectItToAnAgent to "uvx mcp-for-blender"
    )
    SettingsCardRow {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L.settings.blender.setUpInTheTerminal, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { open = !open }) { Text(if (open) L.common.hide else L.common.show, fontSize = 12.5.sp) }
            }
            if (!open) {
                Hint(L.settings.blender.preferTheTerminalOrSettingUp)
                return@Column
            }
            steps.forEach { (label, command) ->
                Hint(label)
                CopyLine(command, mono = true)
            }
            Hint(L.settings.blender.eachStepCanBeRunAgain)
        }
    }
}

@Composable
private fun RemoveCard(state: BlenderManager.State, busy: Boolean, cardBg: Color, cardBorder: BorderStroke, onConfirm: () -> Unit) {
    val requested = ai.picodev.ui.settings.search.LocalSettingsSearchNav.current?.target?.row == "settings.blender.removeBlender"
    if (state.installed.isEmpty()) {
        ai.picodev.ui.settings.search.missingSearchItem(requested && state.ready)
        return
    }
    var open by rememberSaveable { mutableStateOf(requested) }
    SettingsCardRow {
        Column(Modifier.searchableSetting(SettingsSection.BLENDER, L.settings.blender.removeBlender, keywords = "uninstall delete")
            .fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L.common.remove, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { open = !open }) { Text(if (open) L.common.hide else L.common.show, fontSize = 12.5.sp) }
            }
            if (!open) return@Column
            if (!state.filesReady) Hint(L.settings.setup.packageRequired)
            Hint(if (state.chroot) L.settings.blender.removeBlenderKeepsChroot else L.settings.blender.removeBlenderKeepsContainer)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !busy && state.filesReady && state.installed.isNotEmpty(), onClick = onConfirm) {
                    Text(L.settings.blender.removeBlender)
                }
            }
        }
    }
}

@Composable
private fun BlenderInfoCard(
    title: String,
    cardBg: Color,
    cardBorder: BorderStroke,
    pill: Pair<String, Color>? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    SettingsCardRow {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                pill?.let { Pill(it.first, it.second) }
            }
            content()
        }
    }
}

@Composable
private fun CopyLine(text: String, mono: Boolean = false) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            if (mono) Mono(text) else Text(text, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
        }
        IconButton(onClick = { SafeClipboard.copy(context, L.common.copy, text) }) { Icon(Icons.Outlined.ContentCopy, L.common.copy, Modifier.size(18.dp)) }
    }
}
