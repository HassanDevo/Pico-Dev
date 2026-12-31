package ai.picodev.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Crisp 24dp vector icons for Kilo CLI and Freebuff, matching the visual weight of existing agent icons. */
object AgentIcons {
    val KiloCliIcon: ImageVector = ImageVector.Builder(
        name = "KiloCliIcon",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color(0xFF10B981)),
            stroke = null,
            strokeLineWidth = 0f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathFillType = PathFillType.NonZero
        ) {
            // terminal bracket / sharp K emblem
            moveTo(4f, 4f)
            lineTo(4f, 20f)
            lineTo(8f, 20f)
            lineTo(8f, 13f)
            lineTo(13f, 20f)
            lineTo(17.5f, 20f)
            lineTo(12f, 12f)
            lineTo(17.5f, 4f)
            lineTo(13f, 4f)
            lineTo(8f, 11f)
            lineTo(8f, 4f)
            close()
        }
    }.build()

    val FreebuffIcon: ImageVector = ImageVector.Builder(
        name = "FreebuffIcon",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color(0xFF8B5CF6)),
            stroke = null,
            strokeLineWidth = 0f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathFillType = PathFillType.NonZero
        ) {
            // bolt / spark
            moveTo(13f, 2f)
            lineTo(4f, 14f)
            lineTo(10f, 14f)
            lineTo(9f, 22f)
            lineTo(18f, 10f)
            lineTo(12f, 10f)
            close()
        }
    }.build()

    /** Alias matching the task's expected name. */
    val FREEBUFF: ImageVector get() = FreebuffIcon
}
