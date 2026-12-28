package ai.picodev.data.blender

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Keeps uv / uvx available for MCP servers that run `uvx …` (Blender, Unity, the recommended Python presets).
 * [onMcpSaved] is called when an agent's MCP server is saved; the app start and the local bridge start call
 * [ensureIfConfigured] so existing uvx servers get uv / uvx after an update or reset too. When uv / uvx finish
 * installing, agents that are already running are asked to reload their MCP servers.
 */
object UvAutoInstaller {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var appContext: Context? = null

    init {
        BlenderManager.onUvInstalled = { refreshAgents() }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** Starts installing uv / uvx in the background when [command] needs uvx. */
    fun onMcpSaved(command: String?, args: List<String>? = null) {
        if (!BlenderManager.usesUvx(command, args)) return
        val ctx = appContext ?: return
        BlenderManager.ensureUv(ctx)
    }

    /** Installs uv / uvx when a saved agent MCP server uses uvx and they are missing. */
    fun ensureIfConfigured(context: Context) {
        init(context)
        BlenderManager.ensureUv(context, ifConfigured = true)
    }

    private fun refreshAgents() {
        val ctx = appContext ?: return
        scope.launch {
            runCatching { ai.picodev.data.agent.opencode.OpenCodeBridgeClient().reload() }
            if (ai.picodev.domain.model.AgentKind.AGY in ai.picodev.data.agent.AgentPreferences.enabledSync(ctx)) {
                runCatching { ai.picodev.data.remote.services.AgyMcpService.instance.refreshMcpServers() }
            }
        }
    }
}
