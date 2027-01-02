package ai.picodev.ui.freebuff

import android.content.Intent
import android.net.Uri
import ai.picodev.data.agent.freebuff.FreebuffChatBackend
import ai.picodev.data.agent.freebuff.FreebuffPreferences
import ai.picodev.data.agent.freebuff.FreebuffState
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The pages of Settings → Freebuff (each opens from the Freebuff row list). */
enum class FreebuffSettingsPage(private val titleText: () -> String, private val subtitleText: () -> String) {
    SERVER({ L.common.freebuff }, { L.freebuff.settings.serverSubtitle }),
    AUTH({ L.freebuff.settings.authTitle }, { L.freebuff.settings.authSubtitle }),
    PERMISSIONS({ L.common.permissions }, { L.freebuff.settings.permissionsSubtitle }),
    MCP({ L.common.mcpServers }, { L.freebuff.settings.mcpSubtitle }),
    SKILLS({ L.common.skills }, { L.freebuff.settings.skillsSubtitle });

    val title: String get() = titleText()
    val subtitle: String get() = subtitleText()
}

/** One page of Settings → Freebuff. */
@Composable
fun FreebuffSettingsScreen(
    backend: FreebuffChatBackend,
    page: FreebuffSettingsPage = FreebuffSettingsPage.SERVER,
    onOpenRea: () -> Unit = {},
    onOpenReaGroups: () -> Unit = {},
    onOpenSculta: () -> Unit = {}
) {
    when (page) {
        FreebuffSettingsPage.SKILLS -> Column(
            Modifier.fillMaxSize().settingsScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AgentSkillsPanel(AgentKind.FREEBUFF)
        }
        FreebuffSettingsPage.MCP -> Column(
            Modifier.fillMaxSize().settingsScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AgentTarget(L.common.freebuff)
            FreebuffMcpPage(backend, onOpenRea, onOpenReaGroups, onOpenSculta)
        }
        FreebuffSettingsPage.SERVER -> FreebuffServerPage(backend)
        FreebuffSettingsPage.AUTH -> FreebuffAuthPage(backend)
        FreebuffSettingsPage.PERMISSIONS -> FreebuffPermissionsPage(backend)
    }
}

@Composable
private fun FreebuffServerPage(backend: FreebuffChatBackend) {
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
        AgentTarget(L.common.freebuff)
        ClaudeCard(Modifier.searchableSetting(SettingsSection.FREEBUFF_PAGE, L.settings.agents.provider, keywords = "manual add custom endpoint")) {
            val baseUrlState = remember { mutableStateOf(backend.prefs.manualBaseUrl.value) }
            val apiKeyState = remember { mutableStateOf(backend.prefs.manualApiKey.value) }
            val modelsState = remember { mutableStateOf(backend.prefs.manualModels.value) }
            Text("Add manually (OpenAI-compatible)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            androidx.compose.material3.OutlinedTextField(value = baseUrlState.value, onValueChange = { baseUrlState.value = it }, label = { Text("Base URL") }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            androidx.compose.material3.OutlinedTextField(value = apiKeyState.value, onValueChange = { apiKeyState.value = it }, label = { Text("API key") }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            androidx.compose.material3.OutlinedTextField(value = modelsState.value, onValueChange = { modelsState.value = it }, label = { Text("Model IDs (comma separated)") }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            androidx.compose.material3.Button(onClick = { backend.prefs.setManualEndpoint(baseUrlState.value, apiKeyState.value, modelsState.value) }) { Text("Save") }
        }
        CliAgentServerCard(
            kind = AgentKind.FREEBUFF,
            title = L.common.freebuff,
            stateLabel = state.label,
            accent = AgentKind.FREEBUFF.accent(),
            installed = status?.installed == true,
            ready = state == FreebuffState.READY,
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
                    if (err == null) cliToast("Freebuff restarted")
                    else cliToast(L.opencode.settings.restartFailedErr(err), ok = false)
                    scope.launch { reload() }
                }
            },
            onUninstall = { deleteData -> backend.startCliJob("uninstall", deleteData) },
            loadUninstallInfo = { backend.uninstallInfo() },
            notInstalledText = "Freebuff is not installed on this device.",
            installLabel = "Install Freebuff",
            restartLabel = "Restart Freebuff",
            startLabel = "Start Freebuff",
            uninstallAgentName = "Freebuff",
            restartNote = "Running replies stop when Freebuff restarts."
        )
    }
}

@Composable
private fun FreebuffAuthPage(backend: FreebuffChatBackend) {
    val scope = rememberCoroutineScope()
    val auth by backend.auth.collectAsState()
    val status by backend.status.collectAsState()
    val context = LocalContext.current
    var checking by remember { mutableStateOf(false) }
    val installed = status?.installed == true

    fun openBrowser(url: String) = runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    if (ai.picodev.ui.settings.LocalSettingsReady.current) LaunchedEffect(Unit) {
        backend.refreshStatus()
    }
    // While a browser sign-in is pending, poll the helper until the user approves it in the browser.
    val pendingUrl = auth?.loginUrl?.takeIf { auth?.pending == true && auth?.signedIn != true }
    LaunchedEffect(pendingUrl) {
        if (!pendingUrl.isNullOrBlank()) {
            while (true) {
                delay(2_000)
                val r = backend.refreshAuth()
                val st = r.getOrNull()
                if (st?.signedIn == true || st?.pending != true) break
            }
        }
    }

    Column(
        Modifier.fillMaxSize().settingsScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AgentTarget(L.common.freebuff)
        ClaudeCard(Modifier.searchableSetting(
            SettingsSection.FREEBUFF_PAGE, L.settings.agents.signInOrApi,
            keywords = "authorize sign in login account freebuff device code token", page = "AUTH"
        )) {
            val a = auth
            when {
                !installed -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.AccountCircle, null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f), modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(L.settings.agents.signInOrApi, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(
                                if (status == null) "Checking the Freebuff runtime…" else "Install the Freebuff runtime first from Settings → Freebuff → Server. Sign-in starts once it is installed.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                            )
                        }
                    }
                }
                a?.signedIn == true -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Signed in to Freebuff", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            val who = if (a.envKey) "Using CODEBUFF_API_KEY on the server"
                            else listOfNotNull(a.user?.name?.takeIf { it.isNotBlank() }, a.user?.email?.takeIf { it.isNotBlank() })
                                .joinToString(" · ").ifBlank { "Freebuff free account" }
                            Text(who, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { backend.logout() },
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("Sign out") }
                }
                !a?.loginUrl.isNullOrBlank() && a?.pending == true -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Waiting for Freebuff sign-in", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("Open the sign-in page in your browser and finish signing in to your Freebuff account. This screen updates by itself.",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(a.loginUrl, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f))
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { openBrowser(a.loginUrl) }, shape = RoundedCornerShape(12.dp)) {
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open sign-in page")
                        }
                        OutlinedButton(
                            onClick = {
                                checking = true
                                scope.launch {
                                    backend.refreshAuth()
                                    checking = false
                                }
                            },
                            enabled = !checking,
                            shape = RoundedCornerShape(12.dp)
                        ) { Text(if (checking) L.common.checking else L.common.check) }
                    }
                    a.error?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.AccountCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Sign in to Freebuff", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("Use your free Freebuff account (no paid plan or API key needed). The app opens the Freebuff sign-in page in your browser.",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                        }
                    }
                    a?.error?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                    if (a?.expired == true) {
                        Spacer(Modifier.height(6.dp))
                        Text("The previous sign-in link expired. Start sign-in again.", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = { backend.startAuth() },
                        enabled = installed,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Outlined.AccountCircle, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sign in with Freebuff")
                    }
                }
            }
        }
    }
}

@Composable
private fun FreebuffPermissionsPage(backend: FreebuffChatBackend) {
    val mode by backend.prefs.permissionMode.collectAsState()
    Column(
        Modifier.fillMaxSize().settingsScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AgentTarget(L.common.freebuff)
        ClaudeCard(Modifier.searchableSetting(
            SettingsSection.FREEBUFF_PAGE, L.common.permissions,
            keywords = "permission mode ask auto rules", page = "PERMISSIONS"
        )) {
            Text(L.common.permissions, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            listOf(
                FreebuffPreferences.MODE_ASK,
                FreebuffPreferences.MODE_AUTO,
                FreebuffPreferences.MODE_DEFAULT
            ).forEach { m ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .selectable(selected = mode == m, role = Role.RadioButton) { backend.setPermissionMode(m) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = mode == m, onClick = { backend.setPermissionMode(m) })
                    Column {
                        Text(if (m == FreebuffPreferences.MODE_DEFAULT) "Freebuff rules" else openCodeModeLabel(m), fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                        Text(
                            if (m == FreebuffPreferences.MODE_DEFAULT) "Freebuff's own rules from its config (by default most tools run without asking)." else openCodeModeDescription(m),
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    }
                }
            }
        }
    }
}
