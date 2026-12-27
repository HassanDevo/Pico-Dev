@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ai.picodev.ui.settings

import ai.picodev.ui.settings.components.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.picodev.data.blender.BlenderManager
import ai.picodev.i18n.L

/**
 * The Blender preset of every agent's MCP settings (Antigravity, Claude Code, OpenCode, Codex, DeepSeek Harness):
 * adds or updates a local stdio server that runs `uvx mcp-for-blender` and connects to the background Blender
 * server on this phone (port 9876).
 *
 * Agent-neutral: [existing] are this agent's Blender server names, [takenNames] all its server names.
 * [canReplace]: the agent can update a server in place (otherwise an existing name must be removed first).
 */
@Composable
internal fun BlenderServerDialog(
    agent: String,
    existing: Set<String>,
    takenNames: Set<String>,
    canReplace: Boolean,
    onDismiss: () -> Unit,
    onSave: (name: String) -> Unit,
    onOpenBlender: (() -> Unit)? = null
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    if (LocalSettingsReady.current) LaunchedEffect(Unit) {
        BlenderManager.init(context)
        BlenderManager.refreshPage().join()
    }
    val state by BlenderManager.state.collectAsState()
    // A free name for a new Blender server (a user can add more than one for different scenes/setups)
    var name by rememberSaveable {
        mutableStateOf(generateSequence(1) { it + 1 }.map { if (it == 1) "blender" else "blender-$it" }.first { it !in takenNames })
    }
    var changed by rememberSaveable { mutableStateOf(false) }
    val nameError = when {
        name.isBlank() -> L.settings.rea.enterAName
        !Regex("[A-Za-z0-9_-]+").matches(name) -> L.settings.rea.lettersDigitsAndOnly
        name in takenNames && (name !in existing || !canReplace) -> L.settings.rea.anotherServerHasThisName
        else -> null
    }
    if (!LocalSettingsReady.current) return
    val dismiss = toolDismiss(changed, close = onDismiss)
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(L.settings.blenderServer.addToAgent(agent)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!state.usable) {
                    Text(L.settings.blenderServer.notSetUp, fontSize = 12.5.sp, color = Amber)
                    if (onOpenBlender != null) OutlinedButton(onClick = onOpenBlender) { Text(L.settings.blenderServer.openSetup) }
                }
                if (ai.picodev.data.preferences.AuthPreferences.currentRemoteMode) {
                    Text(L.settings.blenderServer.remoteMode, fontSize = 12.5.sp, color = Amber)
                }
                OutlinedTextField(
                    value = name, onValueChange = { changed = true; name = it.trim() }, singleLine = true,
                    label = { Text(L.settings.blenderServer.serverName) }, isError = nameError != null,
                    supportingText = { Text(nameError ?: L.settings.blenderServer.serverNameHint) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(L.settings.blenderServer.command, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Mono("uvx mcp-for-blender")
                Hint(L.settings.blenderServer.description)
                if (state.usable && !state.serverRunning) Hint(L.settings.blenderServer.serverNotRunning)
            }
        },
        confirmButton = {
            TextButton(
                enabled = nameError == null,
                onClick = { onSave(name) }
            ) { Text(L.common.save) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(L.common.cancel) } }
    )
}
