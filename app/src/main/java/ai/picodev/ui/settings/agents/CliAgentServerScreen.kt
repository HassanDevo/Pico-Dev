package ai.picodev.ui.settings.agents

import ai.picodev.domain.model.AgentKind
import ai.picodev.i18n.L
import ai.picodev.ui.agents.AgentMark
import ai.picodev.ui.agents.AgentUninstallCard
import ai.picodev.ui.claude.ClaudeCard
import ai.picodev.ui.components.AppToastHelper
import ai.picodev.ui.components.ChatToastType
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

fun cliToast(msg: String, ok: Boolean = true) =
    AppToastHelper.showToast(msg, if (ok) ChatToastType.SUCCESS else ChatToastType.ERROR)

/** A CLI job as the shared server card needs it, independent of the agent's own bridge client types. */
data class CliAgentJob(val kind: String, val running: Boolean, val exitCode: Int?, val log: String)

/** Shared CLI install / version / server card for a dedicated agent settings page. */
@Composable
fun CliAgentServerCard(
    kind: AgentKind,
    title: String,
    stateLabel: String,
    accent: Color,
    installed: Boolean,
    ready: Boolean,
    running: Boolean,
    binary: String?,
    version: String?,
    error: String?,
    job: CliAgentJob?,
    loading: Boolean,
    restarting: Boolean,
    onRefresh: () -> Unit,
    onInstall: () -> Unit,
    onUpdate: () -> Unit,
    onRestart: () -> Unit,
    onUninstall: (Boolean) -> Unit,
    loadUninstallInfo: suspend () -> Result<ai.picodev.ui.agents.AgentUninstallInfo>,
    notInstalledText: String,
    installLabel: String,
    restartLabel: String,
    startLabel: String,
    uninstallAgentName: String,
    restartNote: String = "Running replies stop when the agent restarts."
) {
    val jobRunning = job?.running == true
    val actionable = ready || (installed && !error.isNullOrBlank())
    ClaudeCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AgentMark(kind, size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    listOfNotNull(
                        stateLabel,
                        version?.let { if (it.startsWith("v")) it else "v$it" },
                        if (running) L.opencode.settings.serverRunning else null
                    ).joinToString(" · "),
                    fontSize = 12.sp,
                    color = if (ready) accent else MaterialTheme.colorScheme.error
                )
            }
            if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else IconButton(onClick = onRefresh) { Icon(Icons.Outlined.Refresh, L.common.refresh) }
        }
        binary?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f))
        }
        if (!installed) {
            Spacer(Modifier.height(8.dp))
            Text(notInstalledText, fontSize = 12.5.sp, lineHeight = 17.sp)
        }
        if (!installed || actionable) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!installed) {
                    Button(
                        onClick = onInstall,
                        enabled = !jobRunning,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                    ) { Text(if (jobRunning) L.common.installing else installLabel) }
                } else {
                    OutlinedButton(
                        onClick = onUpdate, enabled = !jobRunning, shape = RoundedCornerShape(12.dp)
                    ) { Text(if (jobRunning) L.common.checking else L.common.checkForUpdates) }
                }
                if (jobRunning) {
                    Spacer(Modifier.width(10.dp))
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = accent)
                }
            }
            job?.let { j -> AgentJob(j.kind, j.running, j.exitCode, j.log) }
        }
        error?.takeIf { !ready || !running }?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.error, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        if (actionable) {
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = onRestart,
                enabled = !restarting,
                shape = RoundedCornerShape(12.dp)
            ) {
                if (restarting) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp) else Icon(Icons.Outlined.Refresh, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (running) restartLabel else startLabel)
            }
            Text(restartNote, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f), modifier = Modifier.padding(top = 4.dp))
        }
    }
    if (installed) {
        AgentUninstallCard(
            agentName = uninstallAgentName,
            jobRunning = jobRunning,
            uninstalling = jobRunning && job?.kind == "uninstall",
            loadInfo = loadUninstallInfo,
            onConfirmUninstall = onUninstall
        )
    }
}

