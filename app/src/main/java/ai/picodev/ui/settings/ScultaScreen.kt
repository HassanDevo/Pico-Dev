@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ai.picodev.ui.settings

import ai.picodev.ui.settings.components.*
import ai.picodev.data.clipboard.SafeClipboard
import ai.picodev.R
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.picodev.data.sculta.ScultaManager
import ai.picodev.data.sculta.ScultaManager.Component
import ai.picodev.theme.QuotaGreen
import kotlinx.coroutines.delay
import ai.picodev.i18n.L
import ai.picodev.ui.settings.search.SearchableSetting
import ai.picodev.ui.settings.search.searchableSetting

/**
 * Settings → Sculta · 3D Modeling: installs `sculta` and `sculta-mcp`, the lightweight native Rust 3D modeling engine
 * and its stdio MCP server, next to the other Device Tools. No Ubuntu container, Xvfb, add-on or background server
 * is needed: the binaries run directly and agents start `sculta-mcp --root <project folder>`.
 *
 * Sculta works with any agent: it is connected in each agent's own MCP settings with the Sculta preset
 * ([ScultaServerDialog]). Manual command examples remain available for other agents.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScultaScreen(
    cardBg: Color,
    cardBorder: BorderStroke,
    agentLinks: @Composable () -> Unit,
    onOpenTerminalSetup: () -> Unit
) {
    val context = LocalContext.current
    if (setupForeground()) LaunchedEffect(Unit) {
        ScultaManager.init(context)
        ScultaManager.refreshPage().join()
        // The terminal and other screens change things while the user is away; keep the page live
        while (true) {
            delay(2000)
            if (!ScultaManager.state.value.busy) ScultaManager.refreshPage().join()
        }
    }
    val state by ScultaManager.state.collectAsState()
    val busy = state.busy

    // Installs take a few seconds: keep the screen on while one runs (the manager also holds a wake lock)
    ai.picodev.ui.components.KeepScreenOn(LocalSettingsPresented.current && busy)

    val scroll = rememberScrollState()
    var confirm by remember(state.source, state.runtimePath, busy) { mutableStateOf(false) }
    if (LocalSettingsReady.current && busy) LaunchedEffect(state.runId) { scroll.scrollTo(0) }
    Column(
        Modifier.fillMaxSize().settingsScroll(scroll).padding(horizontal = 16.dp, vertical = SettingsGap),
        verticalArrangement = Arrangement.spacedBy(SettingsGap)
    ) {
        ai.picodev.ui.settings.search.searchDependency(!state.isError || busy || state.logTask != "files",
            "settings.sculta.setupFiles", L.settings.sculta.setupFiles) { it == "settings.setup.retryFiles" }
        ai.picodev.ui.settings.search.searchDependency(!state.isError || busy || state.logTask != "doctor",
            "settings.sculta.checkItWorks", L.settings.sculta.checkItWorks) { it == "settings.setup.retryCheck" }
        SetupOutput(
            SettingsSection.SCULTA.title, state.runId, busy, state.progress, state.log, state.message, state.isError,
            ScultaManager::clearMessage, state.stopping, ScultaManager::stop,
            state.batch.map { it.label }, state.batchIndex,
            hidden = state.outputHidden, setHidden = { ScultaManager.setOutputHidden(state.runId, it) },
            recovery = {
                when (state.logTask) {
                    "files" -> TextButton(modifier = Modifier.searchableSetting(SettingsSection.SCULTA, L.settings.setup.retryFiles),
                        onClick = ScultaManager::downloadSetupFiles) { Text(L.settings.setup.retryFiles) }
                    "doctor" -> TextButton(modifier = Modifier.searchableSetting(SettingsSection.SCULTA, L.settings.setup.retryCheck),
                        enabled = state.filesReady, onClick = ScultaManager::runDoctor) { Text(L.settings.setup.retryCheck) }
                    else -> { if (state.batch.isNotEmpty()) Hint(L.settings.setup.diagnostic) }
                }
            }
        )
        ScultaIntroCard(state)

        if (!state.ready) {
            SettingsStatus(SettingsState.Busy, L.common.checking)
            return@Column
        }
        if (!state.bootstrapInstalled) {
            ai.picodev.ui.settings.search.missingSearchItem(true)
            ScultaInfoCard(L.settings.sculta.installTheTerminalFirst, cardBg, cardBorder) {
                Hint(L.settings.sculta.scultaInstallsIntoPicoDevsTerminal)
            }
            SettingsRowGroup(listOf(SettingsRowItem(Icons.Outlined.Terminal, MaterialTheme.colorScheme.primary,
                SettingsSection.TERMINAL.title, onClick = onOpenTerminalSetup)))
            return@Column
        }

        ai.picodev.ui.settings.search.searchDependency(!state.chroot, "common.install", L.common.install) {
            it == "settings.setup.checkEnvironment"
        }
        if (state.chroot) {
            SearchableSetting(SettingsSection.SCULTA, L.settings.setup.checkEnvironment, keywords = "ubuntu root status") {
                SettingsCardRow {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Hint(if (state.statusKnown) L.settings.setup.checkHint else L.settings.setup.unknown)
                        if (!state.filesReady && !state.statusKnown) Hint(L.settings.setup.downloadRequired)
                        TextButton(enabled = !busy, onClick = ScultaManager::checkEnvironment) {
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
        // Step 1: setup files, downloaded on demand (nothing of Sculta ships in the app)
        SearchableSetting(SettingsSection.SCULTA, L.settings.sculta.setupFiles,
            hint = L.settings.sculta.setupFilesHelp, keywords = "download scripts update source") {
            SetupStep(
                1, L.settings.sculta.setupFiles,
                when {
                    state.filesUpdate != null -> L.common.update
                    state.filesVersion != null -> L.settings.shell.version(state.filesVersion)
                    else -> null
                },
                initiallyOpen = !state.filesReady && !state.busy,
                reveal = (state.isError && state.logTask == "files") || requestedRow in listOf(
                    "common.checkForUpdate", "settings.sculta.getSetupFiles",
                    "settings.sculta.downloadAgain", "settings.shell.repoLabel")
            ) {
                Hint(L.settings.sculta.setupFilesHelp)
                if (state.previousSource) Hint(L.settings.setup.sourceChanged)
                SetupFiles(state.source, ScultaManager.DEFAULT_SOURCE, !busy && !state.checkingSource,
                    L.settings.rea.aForkOfThePicoDevPlugins,
                    Modifier.searchableSetting(SettingsSection.SCULTA, L.settings.shell.repoLabel)) {
                    ScultaManager.setSource(it)
                    ScultaManager.checkForUpdate()
                }
                ai.picodev.ui.settings.search.searchDependency(state.filesReady, "settings.sculta.setupFiles",
                    L.settings.sculta.setupFiles) { it == "settings.sculta.getSetupFiles" }
                ai.picodev.ui.settings.search.searchDependency(!state.filesReady || state.filesUpdate != null, "settings.sculta.setupFiles",
                    L.settings.sculta.setupFiles) { it == "settings.sculta.downloadAgain" }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        state.filesVersion == null -> Button(modifier = Modifier.searchableSetting(SettingsSection.SCULTA, L.settings.sculta.getSetupFiles), enabled = !busy, onClick = ScultaManager::downloadSetupFiles) {
                            Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(L.settings.sculta.getSetupFiles)
                        }
                        state.filesUpdate != null -> Button(enabled = !busy, onClick = ScultaManager::downloadSetupFiles) {
                            Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(L.settings.sculta.updateToVFilesupdate(state.filesUpdate))
                        }
                        else -> OutlinedButton(modifier = Modifier.searchableSetting(SettingsSection.SCULTA, L.settings.sculta.downloadAgain), enabled = !busy, onClick = ScultaManager::downloadSetupFiles) { Text(L.settings.sculta.downloadAgain) }
                    }
                    if (state.checkingSource) Hint(L.settings.setup.checkingSource)
                    if (!state.checkingSource) {
                        TextButton(modifier = Modifier.searchableSetting(SettingsSection.SCULTA, L.common.checkForUpdate), enabled = !busy, onClick = ScultaManager::checkForUpdate) { Text(L.common.checkForUpdate) }
                    }
                }
            }
        }

        // Step 2: the native engine and MCP server, installed in one step
        SearchableSetting(SettingsSection.SCULTA, L.common.install, keywords = "sculta sculta-mcp rust binaries components") {
            InstallStep(state)
        }

        // Step 3: health check
        SearchableSetting(SettingsSection.SCULTA, L.settings.sculta.checkItWorks,
            hint = L.settings.sculta.runsScultaDoctor, keywords = "doctor health test") {
            SetupStep(3, L.settings.sculta.checkItWorks, null,
                reveal = state.task == "doctor" || requestedRow == "settings.sculta.runHealthCheck") {
                Hint(L.settings.sculta.runsScultaDoctor)
                OutlinedButton(modifier = Modifier.searchableSetting(SettingsSection.SCULTA, L.settings.sculta.runHealthCheck),
                    enabled = !busy && state.usable && state.filesReady, onClick = ScultaManager::runDoctor) {
                    Icon(Icons.Outlined.HealthAndSafety, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(L.settings.sculta.runHealthCheck)
                }
                if (!state.filesReady) Hint(L.settings.setup.installFiles)
                DoctorResult(state.doctorAt, state.doctorPassed, state.doctorLog)
                Text(L.settings.sculta.tryInChat, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                listOf(
                    L.settings.sculta.exampleBowlWithHole,
                    L.settings.sculta.exampleRenderPreview,
                    L.settings.sculta.exampleExportModel
                ).forEach { CopyLine(it) }
            }
        }

        // Step 4: connecting the native MCP server to an agent
        SearchableSetting(SettingsSection.SCULTA, L.settings.sculta.connectScultaToYourAgent, keywords = "mcp server claude codex opencode") {
            SetupStep(4, L.settings.sculta.connectScultaToYourAgent, null,
                reveal = requestedRow == "settings.sculta.connectScultaToYourAgent") {
                ConnectGuide(state)
            }
        }

        if (ai.picodev.data.preferences.AuthPreferences.currentRemoteMode) {
            SettingsCardRow { SettingsGroupLabel(L.settings.rea.serverModeIsOnAgentsStart) }
        }
        agentLinks()

        SearchableSetting(SettingsSection.SCULTA, L.settings.sculta.setUpInTheTerminal,
            hint = L.settings.sculta.preferTheTerminalOrSettingUp, keywords = "manual commands shell") {
            ManualSetupCard(state, cardBg, cardBorder)
        }

        RemoveCard(state, busy, cardBg, cardBorder) { confirm = true }
    }

    if (LocalSettingsPresented.current && confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(L.settings.sculta.removeScultaTitle) },
            text = { Text(L.settings.sculta.removesScultaDialog) },
            confirmButton = {
                TextButton(onClick = { ScultaManager.uninstall(); confirm = false }) { Text(L.common.remove, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(L.common.cancel) } }
        )
    }
}

@Composable
private fun ScultaIntroCard(state: ScultaManager.State) {
    SettingsCardRow {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_tool_sculta), null, tint = Color.Unspecified, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(10.dp))
                Text(L.settings.dialog.sculta3dModeling, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                when {
                    !state.ready -> Unit
                    !state.statusKnown -> Pill(L.settings.adbConnect.notChecked, MaterialTheme.colorScheme.primary)
                    state.usable && state.requiredDone -> Pill(L.common.ready, QuotaGreen)
                    state.installed.isNotEmpty() -> Pill(L.common.partlySetUp, Amber)
                    else -> Pill(L.settings.sculta.notSetUp, MaterialTheme.colorScheme.primary)
                }
            }
            Hint(L.settings.sculta.purpose)
            if (state.ready && state.requiredDone) {
                Text(if (state.chroot) L.settings.setup.chroot else L.settings.sculta.installLocation,
                    fontWeight = FontWeight.Medium, fontSize = 14.sp)
            }
            if (state.ready) {
                Hint(L.settings.rea.fromSource(state.source))
                if (state.source != ScultaManager.DEFAULT_SOURCE) Hint(L.settings.setup.verifySource)
            }
            Hint(if (state.usable && state.requiredDone) L.settings.sculta.readyText else L.settings.sculta.installOnlyThePartsYouNeed)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstallStep(state: ScultaManager.State) {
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
    val plan = ScultaManager.plan(selected.toList())

    var review by remember(plan, state.source, state.filesVersion, state.runtimePath, busy) { mutableStateOf(false) }
    if (review && LocalSettingsPresented.current) {
        InstallReview(state.source, if (state.chroot) L.settings.setup.chroot else L.settings.sculta.installLocation,
            plan.map { part ->
                val line = L.settings.shell.versionStatus(part.label, part.size)
                val reason = selected.firstOrNull { part in it.needs }
                if (part in selected || reason == null) line else line + "\n" + L.settings.setup.autoAdded(reason.label)
            }, !state.filesReady,
            total = ai.picodev.data.local.StorageSpace.format(plan.sumOf { ai.picodev.data.local.StorageSpace.parseSize(it.size) }),
            onCancel = { review = false },
            onInstall = {
                review = false
                val current = ScultaManager.state.value
                if (!current.busy && current.source == state.source && current.runtimePath == state.runtimePath &&
                    current.filesVersion == state.filesVersion && plan == ScultaManager.plan(selected.toList())) ScultaManager.installAll(plan)
            })
    }

    SetupStep(
        2, L.common.install,
        if (installedCount > 0) L.settings.shell.installedCount(installedCount, total) else null,
        initiallyOpen = !state.requiredDone,
        reveal = (state.isError && state.batch.isNotEmpty()) || ai.picodev.ui.settings.search.LocalSettingsSearchNav.current?.target?.row in
            listOf("settings.setup.parts", "common.selectAll", "common.clear", "settings.setup.review")
    ) {
        Hint(L.settings.sculta.pickThePartsYouNeedAnd)
        val facts = listOfNotNull(
            state.runtimePath?.let { if (state.chroot) L.settings.rea.ubuntuChrootValue(it) else it },
            state.scultaVersion?.let { L.settings.sculta.scultaVersion(it) }
        )
        if (facts.isNotEmpty()) Mono(facts.joinToString("\n"))

        var parts by rememberSaveable { mutableStateOf(false) }
        TextButton(modifier = Modifier.searchableSetting(SettingsSection.SCULTA, L.settings.setup.parts),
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
                    if (extra.isNotEmpty()) L.settings.sculta.installsCountPartsPartsExtraAdded(plan.size, plan.joinToString(", ") { it.label }, extra.joinToString(", ") { it.label })
                    else L.settings.sculta.installsCountPartsParts(plan.size, plan.joinToString(", ") { it.label })
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(modifier = Modifier.searchableSetting(SettingsSection.SCULTA, L.settings.setup.review),
                    enabled = plan.isNotEmpty() && (state.statusKnown || !state.filesReady), onClick = { review = true }) {
                    Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                    Text(L.settings.setup.review)
                }
                TextButton(modifier = Modifier.searchableSetting(SettingsSection.SCULTA, L.common.selectAll), onClick = {
                    selected.clear(); selected.addAll(Component.entries.filter { it !in state.installed })
                }) { Text(L.common.selectAll) }
                TextButton(modifier = Modifier.searchableSetting(SettingsSection.SCULTA, L.common.clear), onClick = { selected.clear() }) { Text(L.common.clear) }
            }
            if (plan.isEmpty()) Hint(L.settings.sculta.nothingToInstall)
            if (!state.filesReady) Hint(L.settings.sculta.theSetupFilesAreDownloadedFirst)
            if (!state.statusKnown && state.filesReady) Hint(L.settings.setup.checkBeforeInstall)
        }
    }
}

@Composable
private fun ComponentRow(c: Component, state: ScultaManager.State, checked: Boolean, busy: Boolean, onCheck: (Boolean) -> Unit) {
    val installed = c in state.installed
    val plan = ScultaManager.plan(listOf(c), reinstall = true)
    val action = if (!installed) L.common.install else L.common.reinstall
    SetupPart(c.label, c.description, c.size,
        installed, state.installing == c, !busy && (state.statusKnown || !state.filesReady), checked, onCheck,
        action, plan.map { it.label }, state.source, state.chroot, state.filesReady,
        install = {
            val current = ScultaManager.state.value
            if (!current.busy && current.source == state.source && current.runtimePath == state.runtimePath &&
                current.filesVersion == state.filesVersion && plan == ScultaManager.plan(listOf(c), reinstall = true)) {
                ScultaManager.install(c)
            }
        })
}

/** What to add in each agent's MCP settings, or by hand. */
@Composable
private fun ConnectGuide(state: ScultaManager.State) {
    Hint(L.settings.sculta.connectToAgentHelp)
    if (!state.usable) Hint(L.settings.sculta.installScultaFirst)
    CopyLine("sculta-mcp --root /storage/emulated/0", mono = true)
    Hint(L.settings.sculta.connectToAgentRootHint)
}

@Composable
private fun ManualSetupCard(state: ScultaManager.State, cardBg: Color, cardBorder: BorderStroke) {
    val requested = ai.picodev.ui.settings.search.LocalSettingsSearchNav.current?.target?.row
    var open by rememberSaveable { mutableStateOf(requested == "settings.sculta.setUpInTheTerminal") }
    val repo = runCatching { ai.picodev.ui.browser.PluginRepositories.parse(state.source) }.getOrNull()
    val raw = "https://raw.githubusercontent.com/${repo?.slug ?: "HassanDevo/Pico-Dev-RSS"}/${repo?.ref?.ifBlank { "main" } ?: "main"}/sculta/skills/sculta/scripts"
    // In the Ubuntu chroot the scripts run inside it, as root (Pico Dev copies the files to /opt/picodev/share/picodev-sculta)
    val chrootSetup = "sudo env PICODEV_RUNTIME=chroot bash /opt/picodev/share/picodev-sculta/sculta-setup.sh"
    val steps = if (state.chroot) listOf(
        L.settings.sculta.n1SeeEveryStep to "$chrootSetup help",
        L.settings.sculta.n2InstallAllParts to "$chrootSetup install",
        L.settings.sculta.n3CheckIt to "$chrootSetup doctor",
        L.settings.sculta.n4ConnectItToAnAgent to "sculta-mcp --root /storage/emulated/0"
    ) else listOf(
        L.settings.sculta.n1DownloadTheSetupFiles to
            "mkdir -p \$PREFIX/share/picodev-sculta && cd \$PREFIX/share/picodev-sculta && for f in files.json sculta-setup.sh; do curl -fsSLO $raw/\$f; done",
        L.settings.sculta.n2SeeEveryStep to "bash \$PREFIX/share/picodev-sculta/sculta-setup.sh help",
        L.settings.sculta.n3InstallAllParts to "bash \$PREFIX/share/picodev-sculta/sculta-setup.sh install",
        L.settings.sculta.n4CheckIt to "bash \$PREFIX/share/picodev-sculta/sculta-setup.sh doctor",
        L.settings.sculta.n5ConnectItToAnAgent to "sculta-mcp --root /storage/emulated/0"
    )
    SettingsCardRow {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L.settings.sculta.setUpInTheTerminal, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { open = !open }) { Text(if (open) L.common.hide else L.common.show, fontSize = 12.5.sp) }
            }
            if (!open) {
                Hint(L.settings.sculta.preferTheTerminalOrSettingUp)
                return@Column
            }
            steps.forEach { (label, command) ->
                Hint(label)
                CopyLine(command, mono = true)
            }
            Hint(L.settings.sculta.eachStepCanBeRunAgain)
        }
    }
}

@Composable
private fun RemoveCard(state: ScultaManager.State, busy: Boolean, cardBg: Color, cardBorder: BorderStroke, onConfirm: () -> Unit) {
    val requested = ai.picodev.ui.settings.search.LocalSettingsSearchNav.current?.target?.row == "settings.sculta.removeSculta"
    if (state.installed.isEmpty()) {
        ai.picodev.ui.settings.search.missingSearchItem(requested && state.ready)
        return
    }
    var open by rememberSaveable { mutableStateOf(requested) }
    SettingsCardRow {
        Column(Modifier.searchableSetting(SettingsSection.SCULTA, L.settings.sculta.removeSculta, keywords = "uninstall delete")
            .fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L.common.remove, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { open = !open }) { Text(if (open) L.common.hide else L.common.show, fontSize = 12.5.sp) }
            }
            if (!open) return@Column
            if (!state.filesReady) Hint(L.settings.setup.packageRequired)
            Hint(L.settings.sculta.removeScultaKeeps)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !busy && state.filesReady && state.installed.isNotEmpty(), onClick = onConfirm) {
                    Text(L.settings.sculta.removeSculta)
                }
            }
        }
    }
}

@Composable
private fun ScultaInfoCard(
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
