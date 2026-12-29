package ai.picodev.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.DeveloperMode
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** An MCP server's vector mark and its signature accent color. */
internal data class McpIconVisual(val icon: ImageVector, val color: Color)

/**
 * Icon and accent mapping for every MCP server shown in the app's lists. Built-in app servers keep their Material
 * outline glyphs; the recommended catalog and common third-party commands/URLs get dedicated 24 dp line icons.
 * Only unknown user-added local CLI servers fall back to the green terminal, and unknown remote servers to the
 * blue network glyph.
 */
internal object McpServerIcons {
    private const val STROKE = 1.7f

    private fun icon(name: String, draw: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder("Mcp$name", 24.dp, 24.dp, 24f, 24f).apply(draw).build()

    private fun ImageVector.Builder.stroke(width: Float = STROKE, draw: PathBuilder.() -> Unit) {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) { draw() }
    }

    private fun ImageVector.Builder.fill(draw: PathBuilder.() -> Unit) {
        path(fill = SolidColor(Color.Black)) { draw() }
    }

    private fun PathBuilder.line(x1: Float, y1: Float, x2: Float, y2: Float) {
        moveTo(x1, y1)
        lineTo(x2, y2)
    }

    private fun PathBuilder.ring(x: Float, y: Float, r: Float) {
        val d = r * .552285f
        moveTo(x + r, y)
        curveTo(x + r, y + d, x + d, y + r, x, y + r)
        curveTo(x - d, y + r, x - r, y + d, x - r, y)
        curveTo(x - r, y - d, x - d, y - r, x, y - r)
        curveTo(x + d, y - r, x + r, y - d, x + r, y)
        close()
    }

    private fun PathBuilder.box(x: Float, y: Float, w: Float, h: Float, r: Float) {
        val right = x + w
        val bottom = y + h
        moveTo(x + r, y)
        horizontalLineTo(right - r)
        quadTo(right, y, right, y + r)
        verticalLineTo(bottom - r)
        quadTo(right, bottom, right - r, bottom)
        horizontalLineTo(x + r)
        quadTo(x, bottom, x, bottom - r)
        verticalLineTo(y + r)
        quadTo(x, y, x + r, y)
        close()
    }

    // ---------------- custom 24 dp outline marks ----------------

    private val Memory = icon("Memory") {
        stroke {
            box(6f, 6f, 12f, 12f, 2.5f)
            box(9.4f, 9.4f, 5.2f, 5.2f, 1.1f)
            line(9.2f, 3.2f, 9.2f, 6f)
            line(14.8f, 3.2f, 14.8f, 6f)
            line(9.2f, 18f, 9.2f, 20.8f)
            line(14.8f, 18f, 14.8f, 20.8f)
            line(3.2f, 9.2f, 6f, 9.2f)
            line(3.2f, 14.8f, 6f, 14.8f)
            line(18f, 9.2f, 20.8f, 9.2f)
            line(18f, 14.8f, 20.8f, 14.8f)
        }
    }

    private val SequentialThinking = icon("SequentialThinking") {
        stroke {
            ring(5.6f, 17.4f, 2.3f)
            ring(12f, 12f, 2.3f)
            ring(18.4f, 6.6f, 2.3f)
            line(7.2f, 15.8f, 10.4f, 13.6f)
            line(13.6f, 10.4f, 16.8f, 8.2f)
        }
        fill { ring(12f, 12f, 0.9f) }
    }

    private val Repomix = icon("Repomix") {
        stroke {
            moveTo(12f, 3.2f)
            lineTo(20f, 7.6f)
            lineTo(20f, 16.4f)
            lineTo(12f, 20.8f)
            lineTo(4f, 16.4f)
            lineTo(4f, 7.6f)
            close()
            moveTo(4f, 7.6f)
            lineTo(12f, 12f)
            lineTo(20f, 7.6f)
            line(12f, 12f, 12f, 20.8f)
            line(8f, 5.4f, 16f, 9.8f)
        }
    }

    private val GitHub = icon("GitHub") {
        stroke {
            moveTo(6.8f, 9.5f)
            lineTo(6.1f, 5.2f)
            lineTo(9.8f, 6.9f)
            curveTo(10.5f, 6.7f, 11.2f, 6.6f, 12f, 6.6f)
            curveTo(12.8f, 6.6f, 13.5f, 6.7f, 14.2f, 6.9f)
            lineTo(17.9f, 5.2f)
            lineTo(17.2f, 9.5f)
            curveTo(18.3f, 10.8f, 19f, 12.4f, 19f, 14.2f)
            curveTo(19f, 17.5f, 16.2f, 19.6f, 12f, 19.6f)
            curveTo(7.8f, 19.6f, 5f, 17.5f, 5f, 14.2f)
            curveTo(5f, 12.4f, 5.7f, 10.8f, 6.8f, 9.5f)
            close()
            line(12f, 14.2f, 12f, 15.4f)
            moveTo(10.1f, 16.5f)
            quadTo(11.2f, 17.4f, 12f, 15.9f)
            quadTo(12.8f, 17.4f, 13.9f, 16.5f)
        }
        fill {
            ring(9.4f, 13f, 0.95f)
            ring(14.6f, 13f, 0.95f)
        }
    }

    private val Sentry = icon("Sentry") {
        stroke {
            moveTo(12f, 3.2f)
            lineTo(19f, 5.9f)
            lineTo(19f, 11.2f)
            curveTo(19f, 15.8f, 16f, 18.8f, 12f, 20.8f)
            curveTo(8f, 18.8f, 5f, 15.8f, 5f, 11.2f)
            lineTo(5f, 5.9f)
            close()
            line(12f, 8.3f, 12f, 13.2f)
        }
        fill { ring(12f, 15.8f, 1f) }
    }

    private val Tavily = icon("Tavily") {
        stroke {
            ring(10.6f, 10.6f, 6.7f)
            line(3.9f, 10.6f, 17.3f, 10.6f)
            moveTo(10.6f, 3.9f)
            curveTo(8.2f, 6.5f, 8.2f, 14.7f, 10.6f, 17.3f)
            moveTo(10.6f, 3.9f)
            curveTo(13f, 6.5f, 13f, 14.7f, 10.6f, 17.3f)
            line(15.5f, 15.5f, 20.4f, 20.4f)
        }
    }

    private val Firecrawl = icon("Firecrawl") {
        stroke {
            moveTo(12.2f, 3.1f)
            curveTo(12.6f, 6f, 15.2f, 7.5f, 16.9f, 9.9f)
            curveTo(18.6f, 12.3f, 18.1f, 16.4f, 15.4f, 18.6f)
            curveTo(14f, 19.7f, 12.2f, 20.4f, 10.5f, 20.3f)
            curveTo(6.9f, 20.1f, 4.6f, 17f, 5.2f, 13.4f)
            curveTo(5.6f, 11f, 7.3f, 9.8f, 8.2f, 7.5f)
            curveTo(9.3f, 8.3f, 9.6f, 9.7f, 9.3f, 10.8f)
            curveTo(10.6f, 9.5f, 11.5f, 6.6f, 12.2f, 3.1f)
            close()
            moveTo(12f, 13.2f)
            curveTo(13.3f, 14.2f, 13.8f, 15.8f, 12.8f, 17.3f)
            curveTo(12.1f, 18.1f, 10.5f, 17.8f, 10.1f, 16.6f)
            curveTo(9.7f, 15.2f, 10.8f, 14.2f, 12f, 13.2f)
            close()
        }
    }

    private val Exa = icon("Exa") {
        stroke {
            ring(10.6f, 10.6f, 6.7f)
            line(15.5f, 15.5f, 20.4f, 20.4f)
            moveTo(10.6f, 7f)
            lineTo(11.5f, 9.7f)
            lineTo(14.2f, 10.6f)
            lineTo(11.5f, 11.5f)
            lineTo(10.6f, 14.2f)
            lineTo(9.7f, 11.5f)
            lineTo(7f, 10.6f)
            lineTo(9.7f, 9.7f)
            close()
        }
    }

    private val BraveSearch = icon("BraveSearch") {
        stroke {
            moveTo(12f, 3.2f)
            lineTo(15.1f, 4.5f)
            lineTo(18.4f, 6.6f)
            lineTo(19.9f, 10.4f)
            lineTo(20.4f, 13.6f)
            lineTo(18.2f, 16.4f)
            lineTo(16.4f, 19f)
            lineTo(13.8f, 20.4f)
            lineTo(12f, 20.7f)
            lineTo(10.2f, 20.4f)
            lineTo(7.6f, 19f)
            lineTo(5.8f, 16.4f)
            lineTo(3.6f, 13.6f)
            lineTo(4.1f, 10.4f)
            lineTo(5.6f, 6.6f)
            lineTo(8.9f, 4.5f)
            close()
            ring(12f, 11.9f, 3.7f)
            line(12f, 12.8f, 12f, 13.7f)
            moveTo(10.8f, 14.7f)
            quadTo(12f, 15.5f, 13.2f, 14.7f)
        }
        fill {
            ring(10.4f, 11.2f, 0.85f)
            ring(13.6f, 11.2f, 0.85f)
        }
    }

    private val Serena = icon("Serena") {
        stroke {
            moveTo(7.8f, 7.4f)
            lineTo(3.8f, 12f)
            lineTo(7.8f, 16.6f)
            moveTo(16.2f, 7.4f)
            lineTo(20.2f, 12f)
            lineTo(16.2f, 16.6f)
            moveTo(12f, 8.6f)
            lineTo(12.9f, 11.1f)
            lineTo(15.4f, 12f)
            lineTo(12.9f, 12.9f)
            lineTo(12f, 15.4f)
            lineTo(11.1f, 12.9f)
            lineTo(8.6f, 12f)
            lineTo(11.1f, 11.1f)
            close()
        }
    }

    private val Fetch = icon("Fetch") {
        stroke {
            moveTo(7f, 16.4f)
            horizontalLineTo(17f)
            curveTo(19.2f, 16.4f, 20.8f, 14.8f, 20.8f, 12.8f)
            curveTo(20.8f, 10.8f, 19.2f, 9.2f, 17.2f, 9.1f)
            curveTo(16.7f, 6.5f, 14.4f, 4.7f, 11.7f, 4.7f)
            curveTo(9.1f, 4.7f, 7f, 6.4f, 6.4f, 8.8f)
            curveTo(4.6f, 9.1f, 3.4f, 10.6f, 3.7f, 12.4f)
            curveTo(4f, 14.7f, 5.5f, 16.4f, 7f, 16.4f)
            close()
            line(12f, 11.2f, 12f, 20.6f)
            moveTo(9f, 17.6f)
            lineTo(12f, 20.6f)
            lineTo(15f, 17.6f)
        }
    }

    private val Time = icon("Time") {
        stroke {
            ring(12f, 12f, 8.6f)
            moveTo(12f, 7f)
            lineTo(12f, 12.2f)
            lineTo(15.6f, 14.2f)
        }
        fill { ring(12f, 12.2f, 0.9f) }
    }

    private val Git = icon("Git") {
        stroke {
            ring(6f, 18f, 2.4f)
            ring(18f, 6f, 2.4f)
            line(6f, 3.2f, 6f, 15.6f)
            moveTo(18f, 8.4f)
            curveTo(18f, 13.6f, 13.6f, 18f, 8.4f, 18f)
        }
    }

    private val Filesystem = icon("Filesystem") {
        stroke {
            moveTo(3.2f, 7.2f)
            curveTo(3.2f, 6.1f, 4.1f, 5.2f, 5.2f, 5.2f)
            horizontalLineTo(9.1f)
            lineTo(11.2f, 7.4f)
            horizontalLineTo(18.8f)
            curveTo(19.9f, 7.4f, 20.8f, 8.3f, 20.8f, 9.4f)
            verticalLineTo(17.2f)
            curveTo(20.8f, 18.3f, 19.9f, 19.2f, 18.8f, 19.2f)
            horizontalLineTo(5.2f)
            curveTo(4.1f, 19.2f, 3.2f, 18.3f, 3.2f, 17.2f)
            close()
        }
    }

    private val Postgres = icon("Postgres") {
        stroke {
            moveTo(4.8f, 6.2f)
            curveTo(4.8f, 4.7f, 8f, 3.5f, 12f, 3.5f)
            curveTo(16f, 3.5f, 19.2f, 4.7f, 19.2f, 6.2f)
            curveTo(19.2f, 7.7f, 16f, 8.9f, 12f, 8.9f)
            curveTo(8f, 8.9f, 4.8f, 7.7f, 4.8f, 6.2f)
            close()
            moveTo(4.8f, 6.2f)
            verticalLineTo(17.8f)
            curveTo(4.8f, 19.3f, 8f, 20.5f, 12f, 20.5f)
            curveTo(16f, 20.5f, 19.2f, 19.3f, 19.2f, 17.8f)
            verticalLineTo(6.2f)
            moveTo(4.8f, 12f)
            curveTo(4.8f, 13.5f, 8f, 14.7f, 12f, 14.7f)
            curveTo(16f, 14.7f, 19.2f, 13.5f, 19.2f, 12f)
        }
    }

    private val Supabase = icon("Supabase") {
        stroke {
            moveTo(13.2f, 2.8f)
            lineTo(5.2f, 13.5f)
            horizontalLineTo(11.2f)
            lineTo(10.8f, 21.2f)
            lineTo(18.8f, 10.5f)
            horizontalLineTo(12.8f)
            close()
        }
    }

    private val Firebase = icon("Firebase") {
        stroke {
            moveTo(5f, 20f)
            lineTo(7.6f, 5f)
            lineTo(11.2f, 9.3f)
            lineTo(13.7f, 6.3f)
            lineTo(19f, 20f)
            lineTo(12f, 21.2f)
            close()
            moveTo(9.4f, 19.7f)
            lineTo(12f, 12f)
            lineTo(14.6f, 19.7f)
        }
    }

    private val Notion = icon("Notion") {
        stroke {
            moveTo(6f, 3.2f)
            horizontalLineTo(14.2f)
            lineTo(18.2f, 7.2f)
            verticalLineTo(20.8f)
            horizontalLineTo(6f)
            close()
            moveTo(14.2f, 3.2f)
            verticalLineTo(7.2f)
            horizontalLineTo(18.2f)
            moveTo(9.2f, 17.2f)
            verticalLineTo(11f)
            lineTo(14.6f, 17.2f)
            verticalLineTo(11f)
        }
    }

    private val Linear = icon("Linear") {
        stroke {
            ring(12f, 12f, 8.8f)
            line(8.4f, 11.4f, 11.4f, 8.4f)
            line(7.4f, 15.4f, 15.4f, 7.4f)
            line(12.6f, 16.6f, 16.6f, 12.6f)
        }
    }

    private val Slack = icon("Slack") {
        stroke {
            line(9.5f, 3.8f, 7.6f, 20.2f)
            line(16.4f, 3.8f, 14.5f, 20.2f)
            line(4.2f, 8.8f, 20.2f, 8.8f)
            line(3.8f, 15.2f, 19.8f, 15.2f)
        }
    }

    private val Playwright = icon("Playwright") {
        stroke {
            box(3.6f, 5.2f, 7.2f, 13.6f, 3.2f)
            box(13.2f, 5.2f, 7.2f, 13.6f, 3.2f)
            moveTo(5.7f, 14.2f)
            quadTo(7.2f, 15.6f, 8.7f, 14.2f)
            moveTo(15.3f, 15.1f)
            quadTo(16.8f, 13.7f, 18.3f, 15.1f)
        }
        fill {
            ring(5.9f, 10.2f, 0.9f)
            ring(8.5f, 10.2f, 0.9f)
            ring(15.5f, 10.2f, 0.9f)
            ring(18.1f, 10.2f, 0.9f)
        }
    }

    private val ChromeDevTools = icon("ChromeDevTools") {
        stroke {
            ring(12f, 12f, 8.8f)
            ring(12f, 12f, 3.3f)
            line(12f, 8.7f, 12f, 3.4f)
            line(14.86f, 13.65f, 19.6f, 16.4f)
            line(9.14f, 13.65f, 4.4f, 16.4f)
        }
    }

    private val Godot = icon("Godot") {
        stroke {
            box(4.2f, 8.2f, 15.6f, 11.4f, 3.2f)
            line(12f, 8.2f, 12f, 5.8f)
            line(4.2f, 12.2f, 2.6f, 12.2f)
            line(19.8f, 12.2f, 21.4f, 12.2f)
            line(8.4f, 16.2f, 15.6f, 16.2f)
        }
        fill {
            ring(9.2f, 12.6f, 1.1f)
            ring(14.8f, 12.6f, 1.1f)
            ring(12f, 4.7f, 1.2f)
        }
    }

    private val Unity = icon("Unity") {
        stroke {
            moveTo(12f, 2.8f)
            lineTo(20f, 7.4f)
            lineTo(20f, 16.6f)
            lineTo(12f, 21.2f)
            lineTo(4f, 16.6f)
            lineTo(4f, 7.4f)
            close()
            moveTo(4f, 7.4f)
            lineTo(12f, 12f)
            lineTo(20f, 7.4f)
            line(12f, 12f, 12f, 21.2f)
        }
    }

    private val Context7 = icon("Context7") {
        stroke {
            box(5.2f, 3.2f, 13.6f, 17.6f, 2.2f)
            line(8.4f, 3.2f, 8.4f, 20.8f)
            moveTo(11.8f, 8.2f)
            horizontalLineTo(15.8f)
            lineTo(13.6f, 13.8f)
        }
    }

    private val DeepWiki = icon("DeepWiki") {
        stroke {
            moveTo(12f, 6.4f)
            curveTo(10f, 4.9f, 7.4f, 4.4f, 4.2f, 4.8f)
            verticalLineTo(17.4f)
            curveTo(7.4f, 17f, 10f, 17.5f, 12f, 19f)
            curveTo(14f, 17.5f, 16.6f, 17f, 19.8f, 17.4f)
            verticalLineTo(4.8f)
            curveTo(16.6f, 4.4f, 14f, 4.9f, 12f, 6.4f)
            close()
            line(12f, 6.4f, 12f, 19f)
            line(7f, 8.6f, 9.6f, 8.8f)
            line(7f, 11.6f, 9.6f, 11.8f)
            line(14.4f, 8.8f, 17f, 8.6f)
            line(14.4f, 11.8f, 17f, 11.6f)
        }
    }

    // ---------------- plugin-backed MCP servers (App plugins) ----------------

    private val AndroidDev = icon("AndroidDev") {
        stroke {
            moveTo(5.4f, 12.8f)
            curveTo(5.4f, 9.1f, 8.3f, 6.1f, 12f, 6.1f)
            curveTo(15.7f, 6.1f, 18.6f, 9.1f, 18.6f, 12.8f)
            close()
            line(8.2f, 4.2f, 9.9f, 6.5f)
            line(15.8f, 4.2f, 14.1f, 6.5f)
        }
        fill {
            ring(9.5f, 10.2f, .85f)
            ring(14.5f, 10.2f, .85f)
        }
        stroke {
            moveTo(8.3f, 16f)
            verticalLineTo(18.8f)
            moveTo(15.7f, 16f)
            verticalLineTo(18.8f)
            line(5.4f, 15.4f, 6.6f, 17.8f)
            line(18.6f, 15.4f, 17.4f, 17.8f)
            line(10.2f, 15.8f, 13.8f, 15.8f)
        }
    }

    private val BrowserSkill = icon("BrowserSkill") {
        stroke {
            box(3.2f, 5.2f, 17.6f, 13.6f, 2.2f)
            line(3.2f, 9.1f, 20.8f, 9.1f)
            line(6f, 7.2f, 7.3f, 7.2f)
        }
        fill {
            moveTo(10.3f, 11.2f)
            lineTo(10.3f, 17.4f)
            lineTo(12.2f, 15.6f)
            lineTo(13.8f, 18.5f)
            lineTo(15f, 17.9f)
            lineTo(13.4f, 15.1f)
            lineTo(15.8f, 15f)
            close()
        }
    }

    private val ClipPolish = icon("ClipPolish") {
        stroke {
            ring(12f, 12f, 7.6f)
        }
        fill {
            moveTo(10.2f, 8.4f)
            lineTo(15.8f, 12f)
            lineTo(10.2f, 15.6f)
            close()
            moveTo(18.7f, 3.2f)
            lineTo(19.4f, 5.1f)
            lineTo(21.3f, 5.8f)
            lineTo(19.4f, 6.5f)
            lineTo(18.7f, 8.4f)
            lineTo(18f, 6.5f)
            lineTo(16.1f, 5.8f)
            lineTo(18f, 5.1f)
            close()
        }
    }

    private val Rea = icon("Rea") {
        stroke {
            ring(10.5f, 10.5f, 6.4f)
            line(15.2f, 15.2f, 20.5f, 20.5f)
            moveTo(8.8f, 8.8f)
            lineTo(7.3f, 10.5f)
            lineTo(8.8f, 12.2f)
            moveTo(12.2f, 8.8f)
            lineTo(13.7f, 10.5f)
            lineTo(12.2f, 12.2f)
        }
    }

    private val GoogleFlow = icon("GoogleFlow") {
        fill {
            moveTo(11.2f, 2.8f)
            curveTo(11.8f, 7.8f, 15f, 11f, 20f, 11.6f)
            curveTo(15f, 12.2f, 11.8f, 15.4f, 11.2f, 20.4f)
            curveTo(10.6f, 15.4f, 7.4f, 12.2f, 2.4f, 11.6f)
            curveTo(7.4f, 11f, 10.6f, 7.8f, 11.2f, 2.8f)
            close()
            moveTo(18.2f, 14.4f)
            lineTo(19.2f, 17.2f)
            lineTo(22f, 18.2f)
            lineTo(19.2f, 19.2f)
            lineTo(18.2f, 22f)
            lineTo(17.2f, 19.2f)
            lineTo(14.4f, 18.2f)
            lineTo(17.2f, 17.2f)
            close()
        }
    }

    private val Superpowers = icon("Superpowers") {
        stroke {
            moveTo(12f, 3.2f)
            lineTo(19f, 5.8f)
            verticalLineTo(11.6f)
            curveTo(19f, 15.8f, 16.1f, 19.4f, 12f, 21f)
            curveTo(7.9f, 19.4f, 5f, 15.8f, 5f, 11.6f)
            verticalLineTo(5.8f)
            close()
        }
        fill {
            moveTo(13.1f, 7.1f)
            lineTo(8.7f, 13.4f)
            lineTo(11.6f, 13.4f)
            lineTo(10.6f, 17.7f)
            lineTo(15.5f, 11.2f)
            lineTo(12.4f, 11.2f)
            close()
        }
    }

    private val GameDev = icon("GameDev") {
        stroke {
            moveTo(8.4f, 7.8f)
            horizontalLineTo(15.6f)
            curveTo(18f, 7.8f, 19.3f, 9.7f, 19.9f, 12.2f)
            curveTo(20.7f, 15.2f, 19.5f, 17.6f, 17.6f, 17.6f)
            curveTo(16.2f, 17.6f, 15.4f, 16.6f, 14.6f, 15.8f)
            horizontalLineTo(9.4f)
            curveTo(8.6f, 16.6f, 7.8f, 17.6f, 6.4f, 17.6f)
            curveTo(4.5f, 17.6f, 3.3f, 15.2f, 4.1f, 12.2f)
            curveTo(4.7f, 9.7f, 6f, 7.8f, 8.4f, 7.8f)
            close()
            line(8.1f, 10.3f, 8.1f, 13.5f)
            line(6.5f, 11.9f, 9.7f, 11.9f)
        }
        fill {
            ring(15.3f, 10.9f, .8f)
            ring(17.2f, 12.5f, .8f)
        }
    }

    private val PStack = icon("PStack") {
        stroke {
            moveTo(12f, 3.8f)
            lineTo(20.2f, 8f)
            lineTo(12f, 12.2f)
            lineTo(3.8f, 8f)
            close()
            moveTo(3.8f, 12.2f)
            lineTo(12f, 16.4f)
            lineTo(20.2f, 12.2f)
            moveTo(3.8f, 16.2f)
            lineTo(12f, 20.4f)
            lineTo(20.2f, 16.2f)
        }
    }

    private val ContextMode = icon("ContextMode") {
        stroke {
            moveTo(4.2f, 4.2f)
            lineTo(9.7f, 9.7f)
            moveTo(6.3f, 9.7f)
            lineTo(9.7f, 9.7f)
            lineTo(9.7f, 6.3f)
            moveTo(19.8f, 4.2f)
            lineTo(14.3f, 9.7f)
            moveTo(17.7f, 9.7f)
            lineTo(14.3f, 9.7f)
            lineTo(14.3f, 6.3f)
            moveTo(4.2f, 19.8f)
            lineTo(9.7f, 14.3f)
            moveTo(6.3f, 14.3f)
            lineTo(9.7f, 14.3f)
            lineTo(9.7f, 17.7f)
            moveTo(19.8f, 19.8f)
            lineTo(14.3f, 14.3f)
            moveTo(17.7f, 14.3f)
            lineTo(14.3f, 14.3f)
            lineTo(14.3f, 17.7f)
        }
        fill { ring(12f, 12f, 1.5f) }
    }

    private val recommendedVisuals: Map<String, McpIconVisual> = mapOf(
        "context7" to McpIconVisual(Context7, Color(0xFF34D399)),
        "deepwiki" to McpIconVisual(DeepWiki, Color(0xFF38BDF8)),
        "memory" to McpIconVisual(Memory, Color(0xFFA78BFA)),
        "sequential-thinking" to McpIconVisual(SequentialThinking, Color(0xFF38BDF8)),
        "repomix" to McpIconVisual(Repomix, Color(0xFFF59E0B)),
        "github" to McpIconVisual(GitHub, Color(0xFFE2E8F0)),
        "sentry" to McpIconVisual(Sentry, Color(0xFFF43F5E)),
        "tavily" to McpIconVisual(Tavily, Color(0xFF38BDF8)),
        "firecrawl" to McpIconVisual(Firecrawl, Color(0xFFFB923C)),
        "exa" to McpIconVisual(Exa, Color(0xFF818CF8)),
        "brave-search" to McpIconVisual(BraveSearch, Color(0xFFF97316)),
        "serena" to McpIconVisual(Serena, Color(0xFF34D399)),
        "fetch" to McpIconVisual(Fetch, Color(0xFF60A5FA)),
        "time" to McpIconVisual(Time, Color(0xFFFBBF24)),
        "git" to McpIconVisual(Git, Color(0xFFF05032)),
        "filesystem" to McpIconVisual(Filesystem, Color(0xFFFBBF24)),
        "postgres" to McpIconVisual(Postgres, Color(0xFF60A5FA)),
        "supabase" to McpIconVisual(Supabase, Color(0xFF3ECF8E)),
        "firebase" to McpIconVisual(Firebase, Color(0xFFFFCA28)),
        "notion" to McpIconVisual(Notion, Color(0xFFF8FAFC)),
        "linear" to McpIconVisual(Linear, Color(0xFF818CF8)),
        "slack" to McpIconVisual(Slack, Color(0xFFE01E5A)),
        "playwright" to McpIconVisual(Playwright, Color(0xFF4ADE80)),
        "chrome-devtools" to McpIconVisual(ChromeDevTools, Color(0xFF60A5FA)),
        "godot" to McpIconVisual(Godot, Color(0xFF38BDF8)),
        "blender" to McpIconVisual(Icons.Outlined.ViewInAr, Color(0xFF60A5FA)),
        "unity" to McpIconVisual(Unity, Color(0xFFE2E8F0)),
    )

    /** Near-white brand marks (GitHub, Notion, Unity) need a dark slate tint on light surfaces. */
    private fun readable(color: Color, dark: Boolean): Color =
        if (dark || color.red <= .78f || color.green <= .78f || color.blue <= .78f) color else Color(0xFF475569)

    /** The mark for a recommended catalog id (all ids are present). */
    fun recommended(id: String, dark: Boolean): McpIconVisual {
        val visual = recommendedVisuals[id.lowercase()]
            ?: return McpIconVisual(Icons.Outlined.Terminal, if (dark) Color(0xFF28BC4B) else Color(0xFF098340))
        return visual.copy(color = readable(visual.color, dark))
    }

    /**
     * Resolve the icon/color for a configured server: known catalog ids and common commands/URLs first, then the
     * built-in app servers, and finally the transport fallback (green terminal for local CLI, blue hub for remote).
     */
    fun forServer(name: String, local: Boolean, address: String?, accents: List<Color>, dark: Boolean): McpIconVisual {
        val key = name.trim().lowercase().replace('_', '-').replace(' ', '-')
        val probe = address.orEmpty().lowercase()
        builtIn(key, probe, accents)?.let { return it }
        recommendedVisuals[key]?.let { return it.copy(color = readable(it.color, dark)) }
        return recommendedByProbe(key, probe)?.let { it.copy(color = readable(it.color, dark)) }
            ?: if (local) McpIconVisual(Icons.Outlined.Terminal, accents[1])
            else McpIconVisual(Icons.Outlined.Hub, accents[0])
    }

    private fun builtIn(key: String, probe: String, accents: List<Color>): McpIconVisual? {
        val extensions = McpIconVisual(Icons.Outlined.Extension, accents[3])
        val developer = McpIconVisual(Icons.Outlined.DeveloperMode, accents[4])
        val miniApp = McpIconVisual(Icons.Outlined.Apps, accents[0])
        val browser = McpIconVisual(Icons.Outlined.Language, accents[0])
        val terminal = McpIconVisual(Icons.Outlined.Terminal, accents[1])
        val android = McpIconVisual(Icons.Outlined.PhoneAndroid, accents[1])
        val network = McpIconVisual(Icons.Outlined.NetworkCheck, accents[0])
        val notes = McpIconVisual(Icons.Outlined.EditNote, accents[2])
        val jarvis = McpIconVisual(Icons.Outlined.RecordVoiceOver, accents[4])
        val theme = McpIconVisual(Icons.Outlined.Palette, accents[4])
        val language = McpIconVisual(Icons.Outlined.Translate, accents[0])
        val pets = McpIconVisual(Icons.Outlined.Pets, accents[3])
        val stitch = McpIconVisual(Icons.Outlined.Palette, accents[4])
        val androidDev = McpIconVisual(AndroidDev, Color(0xFF3DDC84))
        val browserSkill = McpIconVisual(BrowserSkill, Color(0xFF60A5FA))
        val clipPolish = McpIconVisual(ClipPolish, Color(0xFF8B5CF6))
        val googleFlow = McpIconVisual(GoogleFlow, Color(0xFFA78BFA))
        val superpowers = McpIconVisual(Superpowers, Color(0xFFFBBF24))
        val gameDev = McpIconVisual(GameDev, Color(0xFF38BDF8))
        val pstack = McpIconVisual(PStack, Color(0xFFF472B6))
        val contextMode = McpIconVisual(ContextMode, Color(0xFF34D399))
        val rea = McpIconVisual(Rea, Color(0xFFF472B6))
        val blender = McpIconVisual(Icons.Outlined.ViewInAr, accents[0])
        return when {
            key == "extension-android-dev" || key == "android-dev" || probe.contains("extension=android-dev") -> androidDev
            key == "extension-browser-skill" || key == "browser-skill" ||
                probe.contains("extension=browser_skill") || probe.contains("extension=browser-skill") -> browserSkill
            key == "extension-clippolish" || key == "clippolish" || probe.contains("extension=clippolish") -> clipPolish
            key == "rea" || key == "rea-mcp" || key == "extension-rea" || key.startsWith("rea-") ||
                probe.contains("rea-mcp") || probe.contains("extension=rea") -> rea
            key == "google-flow-mcp" || key == "extension-google-flow" || key == "google-flow" ||
                probe.contains("extension=google-flow") -> googleFlow
            key == "extension-superpowers" || key == "superpowers" || probe.contains("extension=superpowers") -> superpowers
            key == "extension-gamedev-skills" || key == "gamedev-skills" || key == "gamedev" ||
                probe.contains("extension=gamedev-skills") -> gameDev
            key == "extension-pstack" || key == "pstack" || probe.contains("extension=pstack") -> pstack
            key == "extension-context-mode" || key == "context-mode" || probe.contains("extension=context-mode") -> contextMode
            key == "custom-plugin-mcp" || key == "custom-plugin" || key.startsWith("extension-") ||
                key == "google-flow-mcp" -> extensions
            key == "custom-plugin-developer-mcp" || key == "webview-extension-developer-mcp" ||
                key == "plugin-developer" || key == "developer-mcp" || probe.contains("/extension_developer") -> developer
            key == "mini-app-developer-mcp" || key == "mini-app-developer" || key == "miniapp-developer" ||
                probe.contains("/mini_app_developer") -> miniApp
            key == "browser-mcp" || key == "browser" || probe.contains("/browser") -> browser
            key == "terminal-mcp" || key == "terminal" || probe.contains("/terminal") -> terminal
            key == "android-automation-mcp" || key == "android" || probe.contains("/android") -> android
            key == "network-mcp" || key == "netcap" || key == "network" || probe.contains("/network") -> network
            key == "notes-mcp" || key == "notes" || key == "notes-and-todos" || probe.contains("/notes") -> notes
            key == "jarvis-mcp" || key == "jarvis" || probe.contains("/jarvis") -> jarvis
            key == "theme-mcp" || key == "theme" || probe.contains("/theme") -> theme
            key == "language-mcp" || key == "language" || probe.contains("/language") -> language
            key == "pet-mcp" || key == "pet" || key == "pets" || probe.contains("/pet") -> pets
            key == "stitch" || probe.contains("stitch.googleapis.com") -> stitch
            key == "blender" || probe.contains("mcp-for-blender") -> blender
            else -> null
        }
    }

    private fun recommendedByProbe(key: String, probe: String): McpIconVisual? {
        val id = when {
            key == "sequentialthinking" || key.endsWith("sequential-thinking") ||
                probe.contains("server-sequential-thinking") -> "sequential-thinking"
            key.endsWith("brave-search") || probe.contains("brave-search-mcp") || probe.contains("@brave/") -> "brave-search"
            key == "chromedevtools" || key.endsWith("chrome-devtools") || probe.contains("chrome-devtools-mcp") -> "chrome-devtools"
            key.endsWith("context7") || probe.contains("mcp.context7.com") -> "context7"
            key.endsWith("deepwiki") || probe.contains("mcp.deepwiki.com") -> "deepwiki"
            key.contains("memory") || probe.contains("server-memory") -> "memory"
            key.contains("repomix") || probe.contains("repomix") -> "repomix"
            key.contains("github") || probe.contains("githubcopilot.com") || probe.contains("github-mcp") -> "github"
            key.contains("sentry") || probe.contains("sentry") -> "sentry"
            key.contains("tavily") || probe.contains("tavily") -> "tavily"
            key.contains("firecrawl") || probe.contains("firecrawl") -> "firecrawl"
            key == "exa" || key.startsWith("exa-") || probe.contains("exa-mcp") -> "exa"
            key.contains("serena") || probe.contains("serena") -> "serena"
            key == "fetch" || key.endsWith("-fetch") || probe.contains("mcp-server-fetch") -> "fetch"
            key == "time" || key.endsWith("-time") || probe.contains("mcp-server-time") -> "time"
            key == "git" || key == "git-mcp" || probe.contains("mcp-server-git") -> "git"
            key.contains("filesystem") || key.contains("file-system") || probe.contains("server-filesystem") -> "filesystem"
            key.contains("postgres") || probe.contains("postgres") -> "postgres"
            key.contains("supabase") || probe.contains("supabase") -> "supabase"
            key.contains("firebase") || probe.contains("firebase") -> "firebase"
            key.contains("notion") || probe.contains("notion") -> "notion"
            key.contains("linear") || probe.contains("mcp.linear.app") -> "linear"
            key.contains("slack") || probe.contains("slack-mcp") -> "slack"
            key.contains("playwright") || probe.contains("playwright") -> "playwright"
            key.contains("godot") || probe.contains("godot") -> "godot"
            key.contains("unity") || probe.contains("mcp-for-unity") || probe.contains("mcpforunity") -> "unity"
            key.contains("blender") || probe.contains("mcp-for-blender") -> "blender"
            else -> null
        }
        return id?.let { recommendedVisuals[it] }
    }
}
