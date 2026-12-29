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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.picodev.data.agenttoolkit.AgentToolkitManager
import ai.picodev.data.agenttoolkit.AgentToolkitManager.Component
import ai.picodev.theme.QuotaGreen
import kotlinx.coroutines.delay
import ai.picodev.i18n.L
import ai.picodev.ui.settings.search.SearchableSetting
import ai.picodev.ui.settings.search.searchableSetting
import ai.picodev.ui.settings.search.missingSearchItem
import ai.picodev.ui.settings.search.searchDependency

/**
 * Settings → Agent Toolkit · Code & Memory: installs lightweight Rust CLI tools for coding agents
 * in Pico Dev's Ubuntu environment.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgentToolkitScreen(
    cardBg: Color,
    cardBorder: BorderStroke,
    onOpenTerminalSetup: () -> Unit,
    onOpenPlugins: () -> Unit
) {
    val context = LocalContext.current
    if (setupForeground()) LaunchedEffect(Unit) {
        AgentToolkitManager.init(context)
        AgentToolkitManager.refreshPage().join()
        while (true) {
            delay(2000)
            if (!AgentToolkitManager.state.value.busy) AgentToolkitManager.refreshPage().join()
        }
    }
    val state by AgentToolkitManager.state.collectAsState()
    val busy = state.busy

    ai.picodev.ui.components.KeepScreenOn(LocalSettingsPresented.current && busy)

    val scroll = rememberScrollState()
    var confirm by remember(state.source, state.runtimePath, busy) { mutableStateOf(false) }
    if (LocalSettingsReady.current && busy) LaunchedEffect(state.runId) { scroll.scrollTo(0) }
    Column(
        Modifier.fillMaxSize().settingsScroll(scroll).padding(horizontal = 16.dp, vertical = SettingsGap),
        verticalArrangement = Arrangement.spacedBy(SettingsGap)
    ) {
        searchDependency(!state.isError || busy || state.logTask != "files",
            "settings.agentToolkit.setupFiles", L.settings.agentToolkit.setupFiles) { it == "settings.setup.retryFiles" }
        searchDependency(!state.isError || busy || state.logTask != "doctor",
            "settings.agentToolkit.checkItWorks", L.settings.agentToolkit.checkItWorks) { it == "settings.setup.retryCheck" }
        SetupOutput(
            SettingsSection.AGENT_TOOLKIT.title, state.runId, busy, state.progress, state.log, state.message, state.isError,
            AgentToolkitManager::clearMessage, state.stopping, AgentToolkitManager::stop,
            state.batch.map { it.label }, state.batchIndex,
            hidden = state.outputHidden, setHidden = { AgentToolkitManager.setOutputHidden(state.runId, it) },
            recovery = {
                when (state.logTask) {
                    "files" -> TextButton(modifier = Modifier.searchableSetting(SettingsSection.AGENT_TOOLKIT, L.settings.setup.retryFiles),
                        onClick = AgentToolkitManager::downloadSetupFiles) { Text(L.settings.setup.retryFiles) }
                    "doctor" -> TextButton(modifier = Modifier.searchableSetting(SettingsSection.AGENT_TOOLKIT, L.settings.setup.retryCheck),
                        enabled = state.filesReady, onClick = AgentToolkitManager::runDoctor) { Text(L.settings.setup.retryCheck) }
                    else -> { if (state.batch.isNotEmpty()) Hint(L.settings.setup.diagnostic) }
                }
            }
        )
        IntroCard(state)

        if (!state.ready) {
            SettingsStatus(SettingsState.Busy, L.common.checking)
            return@Column
        }
        if (!state.bootstrapInstalled) {
            missingSearchItem(true)
            SettingsCardRow {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(L.settings.rea.installTheTerminalFirst, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
                    Hint(L.settings.rea.reaInstallsIntoPicoDevsTerminalInstall)
                }
            }
            SettingsRowGroup(listOf(SettingsRowItem(Icons.Outlined.Terminal, MaterialTheme.colorScheme.primary,
                SettingsSection.TERMINAL.title, onClick = onOpenTerminalSetup)))
            return@Column
        }

        searchDependency(!state.chroot, "common.install", L.common.install) { it == "settings.setup.checkEnvironment" }
        if (state.chroot) {
            SearchableSetting(SettingsSection.AGENT_TOOLKIT, L.settings.setup.checkEnvironment, keywords = "ubuntu root status") {
                SettingsCardRow {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Hint(if (state.statusKnown) L.settings.setup.checkHint else L.settings.setup.unknown)
                        if (!state.filesReady && !state.statusKnown) Hint(L.settings.setup.downloadRequired)
                        TextButton(enabled = !busy, onClick = AgentToolkitManager::checkEnvironment) { Text(L.settings.setup.checkEnvironment) }
                    }
                }
            }
        }
        val requestedRow = ai.picodev.ui.settings.search.LocalSettingsSearchNav.current?.target?.row

        SearchableSetting(SettingsSection.AGENT_TOOLKIT, L.settings.agentToolkit.setupFiles,
            hint = L.settings.agentToolkit.setupFilesHelp, keywords = "download scripts update source") {
            SetupStep(
                1, L.settings.agentToolkit.setupFiles,
                when {
                    state.filesUpdate != null -> L.common.update
                    state.filesVersion != null -> L.settings.shell.version(state.filesVersion)
                    else -> null
                },
                initiallyOpen = !state.filesReady && !state.busy,
                reveal = (state.isError && state.logTask == "files") || requestedRow in listOf(
                    "common.checkForUpdate", "settings.agentToolkit.getSetupFiles",
                    "settings.agentToolkit.downloadAgain", "settings.shell.repoLabel")
            ) {
                Hint(L.settings.agentToolkit.setupFilesHelp)
                if (state.previousSource) Hint(L.settings.setup.sourceChanged)
                SetupFiles(state.source, AgentToolkitManager.DEFAULT_SOURCE, !busy && !state.checkingSource,
                    L.settings.rea.aForkOfThePicoDevPlugins,
                    Modifier.searchableSetting(SettingsSection.AGENT_TOOLKIT, L.settings.shell.repoLabel)) {
                    AgentToolkitManager.setSource(it); AgentToolkitManager.checkForUpdate()
                }
                searchDependency(state.filesReady, "settings.agentToolkit.setupFiles", L.settings.agentToolkit.setupFiles) { it == "settings.agentToolkit.getSetupFiles" }
                searchDependency(!state.filesReady || state.filesUpdate != null, "settings.agentToolkit.setupFiles", L.settings.agentToolkit.setupFiles) { it == "settings.agentToolkit.downloadAgain" }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        state.filesVersion == null -> Button(modifier = Modifier.searchableSetting(SettingsSection.AGENT_TOOLKIT, L.settings.agentToolkit.getSetupFiles), enabled = !busy, onClick = AgentToolkitManager::downloadSetupFiles) {
                            Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(L.settings.agentToolkit.getSetupFiles)
                        }
                        state.filesUpdate != null -> Button(enabled = !busy, onClick = AgentToolkitManager::downloadSetupFiles) {
                            Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(L.settings.agentToolkit.updateToVFilesupdate(state.filesUpdate))
                        }
                        else -> OutlinedButton(modifier = Modifier.searchableSetting(SettingsSection.AGENT_TOOLKIT, L.settings.agentToolkit.downloadAgain), enabled = !busy, onClick = AgentToolkitManager::downloadSetupFiles) { Text(L.settings.agentToolkit.downloadAgain) }
                    }
                    if (state.checkingSource) Hint(L.settings.setup.checkingSource)
                    if (!state.checkingSource) {
                        TextButton(modifier = Modifier.searchableSetting(SettingsSection.AGENT_TOOLKIT, L.common.checkForUpdate), enabled = !busy, onClick = AgentToolkitManager::checkForUpdate) { Text(L.common.checkForUpdate) }
                    }
                }
            }
        }

        SearchableSetting(SettingsSection.AGENT_TOOLKIT, L.common.install, keywords = "rg ripgrep ast-grep code2prompt tree-sitter span llm-wiki") {
            InstallStep(state)
        }

        SearchableSetting(SettingsSection.AGENT_TOOLKIT, L.settings.agentToolkit.checkItWorks,
            hint = L.settings.agentToolkit.runsHealthCheck, keywords = "doctor health test version") {
            SetupStep(3, L.settings.agentToolkit.checkItWorks, null,
                reveal = state.task == "doctor" || requestedRow == "settings.agentToolkit.runHealthCheck") {
                Hint(L.settings.agentToolkit.runsHealthCheck)
                OutlinedButton(modifier = Modifier.searchableSetting(SettingsSection.AGENT_TOOLKIT, L.settings.agentToolkit.runHealthCheck),
                    enabled = !busy && state.installed.isNotEmpty() && state.filesReady, onClick = AgentToolkitManager::runDoctor) {
                    Icon(Icons.Outlined.HealthAndSafety, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(L.settings.agentToolkit.runHealthCheck)
                }
                if (!state.filesReady) Hint(L.settings.setup.installFiles)
                DoctorResult(state.doctorAt, state.doctorPassed, state.doctorLog)
                Text(L.settings.agentToolkit.tryInChat, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                listOf(
                    L.settings.agentToolkit.exampleRg,
                    L.settings.agentToolkit.exampleAstGrep,
                    L.settings.agentToolkit.exampleCode2prompt
                ).forEach { CopyLine(it) }
            }
        }

        SearchableSetting(SettingsSection.AGENT_TOOLKIT, L.settings.agentToolkit.connectToAgent, keywords = "agent terminal usage") {
            SetupStep(4, L.settings.agentToolkit.connectToAgent, null) {
                Hint(L.settings.agentToolkit.connectHelp)
                if (state.installed.isEmpty()) Hint(L.settings.agentToolkit.installFirst)
                CopyLine("rg --version && sg --version && code2prompt --version", mono = true)
                CopyLine("llm-wiki-cli --help", mono = true)
            }
        }

        SearchableSetting(SettingsSection.AGENT_TOOLKIT, L.settings.agentToolkit.skillTitle, hint = L.settings.agentToolkit.skillHelp, keywords = "skill plugin") {
            SkillPluginCard(state, busy, cardBg, cardBorder)
        }
        SettingsRowGroup(listOf(SettingsRowItem(Icons.Outlined.Extension, MaterialTheme.colorScheme.primary,
            L.common.plugins, onClick = onOpenPlugins)))

        SearchableSetting(SettingsSection.AGENT_TOOLKIT, L.settings.agentToolkit.setUpInTheTerminal,
            hint = L.settings.agentToolkit.preferTheTerminalOrSettingUp, keywords = "manual commands shell") {
            ManualSetupCard(state)
        }

        RemoveCard(state, busy, cardBg, cardBorder) { confirm = true }
    }

    if (LocalSettingsPresented.current && confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(L.settings.agentToolkit.removeTitle) },
            text = { Text(L.settings.agentToolkit.removeBody) },
            confirmButton = {
                TextButton(onClick = { AgentToolkitManager.uninstall(); confirm = false }) { Text(L.common.remove, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(L.common.cancel) } }
        )
    }
}

@Composable
private fun IntroCard(state: AgentToolkitManager.State) {
    SettingsCardRow {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_tool_agent_toolkit), null, tint = Color.Unspecified, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(10.dp))
                Text(L.settings.dialog.agentToolkitCodeMemory, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                when {
                    !state.ready -> Unit
                    !state.statusKnown -> Pill(L.settings.adbConnect.notChecked, MaterialTheme.colorScheme.primary)
                    state.requiredDone -> Pill(L.common.ready, QuotaGreen)
                    state.installed.isNotEmpty() -> Pill(L.common.partlySetUp, Amber)
                    else -> Pill(L.settings.agentToolkit.notSetUp, MaterialTheme.colorScheme.primary)
                }
            }
            Hint(L.settings.agentToolkit.purpose)
            if (state.ready && state.installed.isNotEmpty()) {
                Text(if (state.chroot) L.settings.setup.chroot else L.settings.agentToolkit.installLocation,
                    fontWeight = FontWeight.Medium, fontSize = 14.sp)
            }
            if (state.ready) {
                Hint(L.settings.rea.fromSource(state.source))
                if (state.source != AgentToolkitManager.DEFAULT_SOURCE) Hint(L.settings.setup.verifySource)
            }
            Hint(if (state.requiredDone) L.settings.agentToolkit.readyText else L.settings.agentToolkit.installOnlyThePartsYouNeed)
        }
    }
}

private fun iconFor(c: Component): ImageVector = when (c) {
    Component.RG -> Icons.Outlined.Search
    Component.SG -> Icons.Outlined.AccountTree
    Component.CODE2PROMPT -> Icons.Outlined.Description
    Component.TREE_SITTER -> Icons.Outlined.AccountTree
    Component.SPAN -> Icons.Outlined.SwapHoriz
    Component.LLM_WIKI -> Icons.Outlined.MenuBook
    Component.VISION_ANALYZE -> Icons.Outlined.Visibility
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstallStep(state: AgentToolkitManager.State) {
    val busy = state.busy
    val installedCount = state.installed.size
    val total = Component.entries.size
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
    val plan = AgentToolkitManager.plan(selected.toList())
    var review by remember(plan, state.source, state.filesVersion, state.runtimePath, busy) { mutableStateOf(false) }
    if (review && LocalSettingsPresented.current) {
        InstallReview(state.source, if (state.chroot) L.settings.setup.chroot else L.settings.agentToolkit.installLocation,
            plan.map { part ->
                val line = L.settings.shell.versionStatus(part.label, part.size)
                val reason = selected.firstOrNull { part in it.needs }
                if (part in selected || reason == null) line else line + "\n" + L.settings.setup.autoAdded(reason.label)
            }, !state.filesReady,
            total = ai.picodev.data.local.StorageSpace.format(plan.sumOf { ai.picodev.data.local.StorageSpace.parseSize(it.size) }),
            onCancel = { review = false },
            onInstall = {
                review = false
                val current = AgentToolkitManager.state.value
                if (!current.busy && current.source == state.source && current.runtimePath == state.runtimePath &&
                    current.filesVersion == state.filesVersion && plan == AgentToolkitManager.plan(selected.toList())) {
                    AgentToolkitManager.installAll(plan)
                }
            })
    }

    SetupStep(
        2, L.common.install,
        L.settings.shell.installedCount(installedCount, total),
        initiallyOpen = !state.requiredDone,
        reveal = (state.isError && state.batch.isNotEmpty()) || ai.picodev.ui.settings.search.LocalSettingsSearchNav.current?.target?.row in
            listOf("settings.setup.parts", "common.selectAll", "common.clear", "settings.setup.review")
    ) {
        Hint(L.settings.agentToolkit.pickThePartsYouNeedAnd)
        val facts = listOfNotNull(
            state.runtimePath?.let { if (state.chroot) L.settings.rea.ubuntuChrootValue(it) else it }
        ) + Component.entries.filter { it in state.installed }.mapNotNull { c ->
            state.versions[c]?.let { "${c.label}: $it" }
        }
        if (facts.isNotEmpty()) Mono(facts.joinToString("\n"))

        var parts by rememberSaveable { mutableStateOf(true) }
        TextButton(modifier = Modifier.searchableSetting(SettingsSection.AGENT_TOOLKIT, L.settings.setup.parts),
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
                    if (extra.isNotEmpty()) L.settings.agentToolkit.installsCountPartsPartsExtraAdded(plan.size, plan.joinToString(", ") { it.label }, extra.joinToString(", ") { it.label })
                    else L.settings.agentToolkit.installsCountPartsParts(plan.size, plan.joinToString(", ") { it.label })
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(modifier = Modifier.searchableSetting(SettingsSection.AGENT_TOOLKIT, L.settings.setup.review),
                    enabled = plan.isNotEmpty() && (state.statusKnown || !state.filesReady), onClick = { review = true }) {
                    Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(L.settings.setup.review)
                }
                TextButton(modifier = Modifier.searchableSetting(SettingsSection.AGENT_TOOLKIT, L.common.selectAll), onClick = {
                    selected.clear(); selected.addAll(Component.entries.filter { it !in state.installed })
                }) { Text(L.common.selectAll) }
                TextButton(modifier = Modifier.searchableSetting(SettingsSection.AGENT_TOOLKIT, L.common.clear), onClick = { selected.clear() }) { Text(L.common.clear) }
            }
            if (plan.isEmpty()) Hint(L.settings.agentToolkit.nothingToInstall)
            if (!state.filesReady) Hint(L.settings.agentToolkit.theSetupFilesAreDownloadedFirst)
            if (!state.statusKnown && state.filesReady) Hint(L.settings.setup.checkBeforeInstall)
        }
    }
}

@Composable
private fun ComponentRow(c: Component, state: AgentToolkitManager.State, checked: Boolean, busy: Boolean, onCheck: (Boolean) -> Unit) {
    val installed = c in state.installed
    val plan = AgentToolkitManager.plan(listOf(c), reinstall = true)
    val action = if (!installed) L.common.install else L.common.reinstall
    SetupPart(c.label, c.description, c.size,
        installed, state.installing == c, !busy && (state.statusKnown || !state.filesReady), checked, onCheck,
        action, plan.map { it.label }, state.source, state.chroot, state.filesReady,
        install = {
            val current = AgentToolkitManager.state.value
            if (!current.busy && current.source == state.source && current.runtimePath == state.runtimePath &&
                current.filesVersion == state.filesVersion && plan == AgentToolkitManager.plan(listOf(c), reinstall = true)) {
                AgentToolkitManager.install(c)
            }
        },
        icon = iconFor(c))
}

@Composable
private fun SkillPluginCard(state: AgentToolkitManager.State, busy: Boolean, cardBg: Color, cardBorder: BorderStroke) {
    SettingsCardRow {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L.settings.agentToolkit.skillTitle, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Pill(if (state.filesVersion != null) L.settings.shell.version(state.filesVersion ?: "1.0.0") else L.common.optional, if (state.filesVersion != null) QuotaGreen else MaterialTheme.colorScheme.primary)
            }
            Hint(L.settings.agentToolkit.skillHelp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = AgentToolkitManager::installSkillPlugin) {
                    Icon(Icons.Outlined.Extension, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                    Text(if (state.pluginInstalled) L.settings.agentToolkit.updateSkill else L.settings.agentToolkit.installSkill)
                }
            }
            if (state.pluginInstalled) Hint(L.settings.agentToolkit.skillInstalled)
        }
    }
}

@Composable
private fun ManualSetupCard(state: AgentToolkitManager.State) {
    val requested = ai.picodev.ui.settings.search.LocalSettingsSearchNav.current?.target?.row
    var open by rememberSaveable { mutableStateOf(requested == "settings.agentToolkit.setUpInTheTerminal") }
    val repo = runCatching { ai.picodev.ui.browser.PluginRepositories.parse(state.source) }.getOrNull()
    val raw = "https://raw.githubusercontent.com/${repo?.slug ?: "HassanDevo/Pico-Dev-RSS"}/${repo?.ref?.ifBlank { "main" } ?: "main"}/agent-toolkit/skills/agent-toolkit/scripts"
    val chrootSetup = "sudo env PICODEV_RUNTIME=chroot bash /opt/picodev/share/picodev-agent-toolkit/install_agent_toolkit.sh"
    val steps = if (state.chroot) listOf(
        L.settings.agentToolkit.manualStep2 to "$chrootSetup --help",
        L.settings.agentToolkit.manualStep3 to "$chrootSetup --all",
        L.settings.agentToolkit.manualStep4 to "$chrootSetup --check",
        L.settings.agentToolkit.manualStep5 to "$chrootSetup --uninstall"
    ) else listOf(
        L.settings.agentToolkit.manualStep1 to "mkdir -p \$PREFIX/share/picodev-agent-toolkit && cd \$PREFIX/share/picodev-agent-toolkit && for f in files.json install_agent_toolkit.sh; do curl -fsSLO $raw/\$f; done",
        L.settings.agentToolkit.manualStep2 to "bash \$PREFIX/share/picodev-agent-toolkit/install_agent_toolkit.sh --help",
        L.settings.agentToolkit.manualStep3 to "bash \$PREFIX/share/picodev-agent-toolkit/install_agent_toolkit.sh --all",
        L.settings.agentToolkit.manualStep4 to "bash \$PREFIX/share/picodev-agent-toolkit/install_agent_toolkit.sh --check",
        L.settings.agentToolkit.manualStep5 to "bash \$PREFIX/share/picodev-agent-toolkit/install_agent_toolkit.sh --uninstall"
    )
    SettingsCardRow {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L.settings.agentToolkit.setUpInTheTerminal, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { open = !open }) { Text(if (open) L.common.hide else L.common.show, fontSize = 12.5.sp) }
            }
            if (!open) { Hint(L.settings.agentToolkit.preferTheTerminalOrSettingUp); return@Column }
            steps.forEach { (label, command) -> Hint(label); CopyLine(command, mono = true) }
        }
    }
}

@Composable
private fun RemoveCard(state: AgentToolkitManager.State, busy: Boolean, cardBg: Color, cardBorder: BorderStroke, onConfirm: () -> Unit) {
    val requested = ai.picodev.ui.settings.search.LocalSettingsSearchNav.current?.target?.row == "settings.agentToolkit.removeAgentToolkit"
    if (state.installed.isEmpty()) { missingSearchItem(requested && state.ready); return }
    var open by rememberSaveable { mutableStateOf(requested) }
    SettingsCardRow {
        Column(Modifier.searchableSetting(SettingsSection.AGENT_TOOLKIT, L.settings.agentToolkit.removeAgentToolkit, keywords = "uninstall delete")
            .fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(L.common.remove, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { open = !open }) { Text(if (open) L.common.hide else L.common.show, fontSize = 12.5.sp) }
            }
            if (!open) return@Column
            if (!state.filesReady) Hint(L.settings.setup.packageRequired)
            Hint(L.settings.agentToolkit.removeKeeps)
            OutlinedButton(enabled = !busy && state.filesReady && state.installed.isNotEmpty(), onClick = onConfirm) { Text(L.settings.agentToolkit.removeAgentToolkit) }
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
