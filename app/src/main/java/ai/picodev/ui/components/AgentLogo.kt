package ai.picodev.ui.components

import ai.picodev.R
import ai.picodev.domain.model.AgentKind
import ai.picodev.ui.components.AgentIcons
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource

/** Android painter supplier for shared [AgentLogo] in [AgentBrand.kt]. */
internal val AndroidAgentLogoPainter = AgentLogoPainter { agent, onDark ->
    val logo = when (agent) {
        AgentKind.AGY -> R.drawable.agent_logo_antigravity
        AgentKind.CLAUDE -> R.drawable.agent_logo_claude_code
        AgentKind.OPENCODE -> if (onDark) {
            R.drawable.agent_logo_opencode_on_dark
        } else {
            R.drawable.agent_logo_opencode_on_light
        }
        AgentKind.CODEX -> R.drawable.agent_logo_codex
        AgentKind.DSH -> R.drawable.agent_logo_deepseek_harness
        AgentKind.KILO_CLI -> null
        AgentKind.FREEBUFF -> null
        AgentKind.LOCAL -> null
    }
    when (agent) {
        AgentKind.KILO_CLI -> rememberVectorPainter(AgentIcons.KiloCliIcon)
        AgentKind.FREEBUFF -> rememberVectorPainter(AgentIcons.FreebuffIcon)
        else -> logo?.let { painterResource(it) }
    }
}
