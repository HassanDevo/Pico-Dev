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
import ai.picodev.data.sculta.ScultaManager
import ai.picodev.i18n.L

/**
 * The Sculta preset of every agent's MCP settings (Antigravity, Claude Code, OpenCode, Codex, DeepSeek Harness):
 * adds or updates a local stdio server that runs the native `sculta-mcp --root <project folder>` binary.
 *
 * Agent-neutral: [existing] are this agent's Sculta server names, [takenNames] all its server names.
 * [canReplace]: the agent can update a server in place (otherwise an existing name must be removed first).
 */
@Composable
internal fun ScultaServerDialog(
    agent: String,
    existing: Set<String>,
    takenNames: Set<String>,
    canReplace: Boolean,
    onDismiss: () -> Unit,
    onSave: (name: String) -> Unit,
    onOpenSculta: (() -> Unit)? = null
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    if (LocalSettingsReady.current) LaunchedEffect(Unit) {
        ScultaManager.init(context)
        ScultaManager.refreshPage().join()
    }
    val state by ScultaManager.state.collectAsState()
    val root = ai.picodev.ui.settings.toolProject() ?: "/storage/emulated/0"
    // A free name for a new Sculta server (a user can add more than one for different projects)
    var name by rememberSaveable {
        mutableStateOf(generateSequence(1) { it + 1 }.map { if (it == 1) "sculta" else "sculta-$it" }.first { it !in takenNames })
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
        title = { Text(L.settings.scultaServer.addToAgent(agent)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!state.usable) {
                    Text(L.settings.scultaServer.notSetUp, fontSize = 12.5.sp, color = Amber)
                    if (onOpenSculta != null) OutlinedButton(onClick = onOpenSculta) { Text(L.settings.scultaServer.openSetup) }
                }
                if (ai.picodev.data.preferences.AuthPreferences.currentRemoteMode) {
                    Text(L.settings.scultaServer.remoteMode, fontSize = 12.5.sp, color = Amber)
                }
                OutlinedTextField(
                    value = name, onValueChange = { changed = true; name = it.trim() }, singleLine = true,
                    label = { Text(L.settings.scultaServer.serverName) }, isError = nameError != null,
                    supportingText = { Text(nameError ?: L.settings.scultaServer.serverNameHint) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(L.settings.scultaServer.command, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Mono("sculta-mcp --root $root")
                Hint(L.settings.scultaServer.rootHint)
                Hint(L.settings.scultaServer.description)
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
