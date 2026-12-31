package ai.picodev.ui.kilo

import ai.picodev.data.agent.kilo.KiloChatBackend
import ai.picodev.data.agent.kilo.KiloPreferences
import ai.picodev.data.agent.kilo.KiloState
import ai.picodev.domain.model.AgentKind
import ai.picodev.i18n.L
import ai.picodev.ui.claude.ClaudeCard
import ai.picodev.ui.components.accent
import ai.picodev.ui.opencode.openCodeModeDescription
import ai.picodev.ui.opencode.openCodeModeLabel
import ai.picodev.ui.settings.AgentSkillsPanel
import ai.picodev.ui.settings.SettingsSection
import ai.picodev.ui.settings.agents.AgentTarget
import ai.picodev.ui.settings.agents.CliAgentJob
import ai.picodev.ui.settings.agents.CliAgentServerCard
import ai.picodev.ui.settings.agents.cliToast
import ai.picodev.ui.settings.components.settingsScroll
import ai.picodev.ui.settings.search.searchableSetting
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** The pages of Settings → Kilo CLI (each opens from the Kilo CLI row list). */
enum class KiloSettingsPage(private val titleText: () -> String, private val subtitleText: () -> String) {
    SERVER({ L.opencode.settings.kiloCli }, { "Install, update and restart Kilo CLI" }),
    PROVIDERS({ L.settings.agents.provider }, { "Auto Free is the default; add your own provider if you want" }),
    PERMISSIONS({ L.common.permissions }, { "What Kilo CLI asks before acting" }),
    MCP({ L.common.mcpServers }, { "Tools Kilo CLI can call: presets and your own servers" }),
    SKILLS({ L.common.skills }, { "Add skills from GitHub, update or remove them" });

    val title: String get() = titleText()
    val subtitle: String get() = subtitleText()
}

/** One page of Settings → Kilo CLI. */
@Composable
fun KiloSettingsScreen(
    backend: KiloChatBackend,
    page: KiloSettingsPage = KiloSettingsPage.SERVER,
    onOpenRea: () -> Unit = {},
    onOpenReaGroups: () -> Unit = {},
    onOpenSculta: () -> Unit = {}
) {
    when (page) {
        KiloSettingsPage.SKILLS -> Column(
            Modifier.fillMaxSize().settingsScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AgentSkillsPanel(AgentKind.KILO_CLI)
        }
        KiloSettingsPage.MCP -> Column(
            Modifier.fillMaxSize().settingsScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AgentTarget(L.opencode.settings.kiloCli)
            KiloMcpPage(backend, onOpenRea, onOpenReaGroups, onOpenSculta)
        }
        KiloSettingsPage.SERVER -> KiloServerPage(backend)
        KiloSettingsPage.PROVIDERS -> KiloProvidersPage(backend)
        KiloSettingsPage.PERMISSIONS -> KiloPermissionsPage(backend)
    }
}

@Composable
private fun KiloServerPage(backend: KiloChatBackend) {
    val scope = rememberCoroutineScope()
    val state by backend.state.collectAsState()
    val status by backend.status.collectAsState()
    val job by backend.cliJob.collectAsState()
    val jobRunning = job?.running == true
    var loading by remember { mutableStateOf(false) }
    var restarting by remember { mutableStateOf(false) }

    suspend fun reload() {
        loading = true
        backend.refreshStatus(showProgress = false)
        loading = false
    }
    if (ai.picodev.ui.settings.LocalSettingsReady.current) LaunchedEffect(Unit) {
        backend.refreshCliJob()
        reload()
    }
    if (ai.picodev.ui.settings.LocalSettingsReady.current) LaunchedEffect(jobRunning) {
        if (!jobRunning && job != null) reload()
    }

    Column(
        Modifier.fillMaxSize().settingsScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AgentTarget(L.opencode.settings.kiloCli)
        CliAgentServerCard(
            kind = AgentKind.KILO_CLI,
            title = L.opencode.settings.kiloCli,
            stateLabel = state.label,
            accent = AgentKind.KILO_CLI.accent(),
            installed = status?.installed == true,
            ready = state == KiloState.READY,
            running = status?.running == true,
            binary = status?.binary,
            version = status?.version,
            error = status?.error,
            job = job?.let { CliAgentJob(it.kind, it.running, it.exit_code, it.log) },
            loading = loading,
            restarting = restarting,
            onRefresh = { scope.launch { reload() } },
            onInstall = { backend.startCliJob("install") },
            onUpdate = { backend.startCliJob("update") },
            onRestart = {
                restarting = true
                backend.restartServer { err ->
                    restarting = false
                    if (err == null) cliToast(L.opencode.settings.kiloRestarted)
                    else cliToast(L.opencode.settings.restartFailedErr(err), ok = false)
                    scope.launch { reload() }
                }
            },
            onUninstall = { deleteData -> backend.startCliJob("uninstall", deleteData) },
            loadUninstallInfo = { backend.uninstallInfo() },
            notInstalledText = L.opencode.settings.kiloIsNotInstalledOnThe,
            installLabel = "Install Kilo CLI",
            restartLabel = "Restart Kilo",
            startLabel = "Start Kilo",
            uninstallAgentName = "Kilo",
            restartNote = "Running replies stop when Kilo CLI restarts."
        )
        if (state == KiloState.NOT_INSTALLED) {
            Text(
                L.settings.agents.manualInstall + "\n" + "npm install -g @kilocode/cli",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
            )
        }
    }
}

@Composable
private fun KiloProvidersPage(backend: KiloChatBackend) {
    val model by backend.prefs.model.collectAsState()
    val providers by backend.providers.collectAsState()
    val connected by backend.connectedProviders.collectAsState()

    Column(
        Modifier.fillMaxSize().settingsScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AgentTarget(L.opencode.settings.kiloCli)
        ClaudeCard(Modifier.searchableSetting(
            SettingsSection.KILO_CLI_PAGE, L.settings.agents.provider,
            keywords = "providers auto free models api key", page = "PROVIDERS"
        )) {
            Text(L.settings.agents.provider, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = model.isBlank(),
                    onClick = { backend.prefs.setModel("") },
                    label = { Text("Auto Free") }
                )
            }
            Text(
                "Auto Free is the default provider: no API key is needed.",
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                modifier = Modifier.padding(top = 6.dp)
            )
            if (providers.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                providers.forEach { p ->
                    val active = p.name in connected
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                            Text(p.id, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f))
                        }
                        if (active) Text(
                            "Connected",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KiloPermissionsPage(backend: KiloChatBackend) {
    val mode by backend.prefs.permissionMode.collectAsState()
    Column(
        Modifier.fillMaxSize().settingsScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AgentTarget(L.opencode.settings.kiloCli)
        ClaudeCard(Modifier.searchableSetting(
            SettingsSection.KILO_CLI_PAGE, L.common.permissions,
            keywords = "permission mode ask auto rules", page = "PERMISSIONS"
        )) {
            Text(L.common.permissions, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            listOf(
                KiloPreferences.MODE_ASK,
                KiloPreferences.MODE_AUTO,
                KiloPreferences.MODE_DEFAULT
            ).forEach { m ->
                Row(
                    Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                        .selectable(selected = mode == m, role = Role.RadioButton) { backend.setPermissionMode(m) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = mode == m, onClick = { backend.setPermissionMode(m) })
                    Column {
                        Text(openCodeModeLabel(m), fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                        Text(
                            openCodeModeDescription(m),
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    }
                }
            }
        }
    }
}
