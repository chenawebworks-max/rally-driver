package net.akadventure.bendcast.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.akadventure.bendcast.core.model.CalloutKind
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun CueGlyph(
    kind: CalloutKind?,
    direction: String?,
    severity: Int?,
    followingDirection: String?,
    followingSeverity: Int?,
) {
    if (kind == null) return
    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (kind == CalloutKind.CORNER && direction != null && severity != null) {
            TurnArrow(direction, severity, 148.dp, Color(0xFFF0B429))
            if (followingDirection != null && followingSeverity != null) {
                TurnArrow(followingDirection, followingSeverity, 84.dp, Color(0xFFF4F1EA))
            }
        } else if (kind != CalloutKind.CORNER && kind != CalloutKind.GPS_LOST && kind != CalloutKind.GPS_RESTORED) {
            HazardMark(kind, 96.dp)
        }
    }
}

@Composable
private fun TurnArrow(direction: String, severity: Int, size: Dp, color: Color) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val left = direction == "left"
        val sign = if (left) -1f else 1f
        // 6 is a slight bend; 1 is a hairpin that nearly reverses.
        val turn = when (severity.coerceIn(1, 6)) {
            6 -> 40f
            5 -> 60f
            4 -> 85f
            3 -> 115f
            2 -> 145f
            else -> 170f
        }
        val stroke = w * 0.13f
        val baseX = if (left) w * 0.68f else w * 0.32f
        val path = Path()
        path.moveTo(baseX, h * 0.90f)
        path.lineTo(baseX, h * 0.48f)
        var tip = Offset(baseX, h * 0.48f)
        var heading = -90f
        val steps = 16
        for (i in 1..steps) {
            val t = i / steps.toFloat()
            heading = -90f + sign * turn * t
            val rad = Math.toRadians(heading.toDouble())
            val step = h * 0.34f / steps
            tip = Offset(
                tip.x + (cos(rad) * step).toFloat(),
                tip.y + (sin(rad) * step).toFloat(),
            )
            path.lineTo(tip.x, tip.y)
        }
        drawPath(path, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        val headLen = w * 0.24f
        val leftWing = Math.toRadians((heading + 148f).toDouble())
        val rightWing = Math.toRadians((heading - 148f).toDouble())
        val head = Path().apply {
            moveTo(
                tip.x + (cos(Math.toRadians(heading.toDouble())) * headLen * 0.35f).toFloat(),
                tip.y + (sin(Math.toRadians(heading.toDouble())) * headLen * 0.35f).toFloat(),
            )
            lineTo(tip.x + (cos(leftWing) * headLen).toFloat(), tip.y + (sin(leftWing) * headLen).toFloat())
            lineTo(tip.x + (cos(rightWing) * headLen).toFloat(), tip.y + (sin(rightWing) * headLen).toFloat())
            close()
        }
        drawPath(head, color)
    }
}

@Composable
private fun HazardMark(kind: CalloutKind, size: Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val color = Color(0xFFF0B429)
        val stroke = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (kind) {
            CalloutKind.SURFACE -> {
                drawLine(color, Offset(w * 0.12f, h * 0.62f), Offset(w * 0.88f, h * 0.62f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                drawLine(Color(0xFFF4F1EA), Offset(w * 0.12f, h * 0.40f), Offset(w * 0.88f, h * 0.40f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
            }
            CalloutKind.BUMP -> {
                val hump = Path().apply {
                    moveTo(w * 0.12f, h * 0.68f)
                    quadraticTo(w * 0.50f, h * 0.18f, w * 0.88f, h * 0.68f)
                }
                drawPath(hump, color, style = stroke)
                drawLine(color, Offset(w * 0.10f, h * 0.72f), Offset(w * 0.90f, h * 0.72f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
            }
            CalloutKind.CAMERA -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * 0.18f, h * 0.30f),
                    size = Size(w * 0.64f, h * 0.42f),
                    cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
                    style = stroke,
                )
                drawCircle(color, radius = w * 0.12f, center = Offset(w * 0.50f, h * 0.51f), style = stroke)
            }
            CalloutKind.WAYPOINT -> {
                drawCircle(color, radius = w * 0.16f, center = Offset(w * 0.50f, h * 0.36f), style = stroke)
                val pin = Path().apply {
                    moveTo(w * 0.50f, h * 0.86f)
                    lineTo(w * 0.32f, h * 0.48f)
                    lineTo(w * 0.68f, h * 0.48f)
                    close()
                }
                drawPath(pin, color)
            }
            else -> Unit
        }
    }
}
