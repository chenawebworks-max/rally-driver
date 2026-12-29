package net.akadventure.bendcast.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.akadventure.bendcast.core.model.CalloutKind
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

@Composable
fun CueGlyph(
    kind: CalloutKind?,
    direction: String?,
    severity: Int?,
    followingDirection: String?,
    followingSeverity: Int?,
    straightAhead: Boolean = false,
) {
    val straightManeuver = kind == CalloutKind.TURN && direction == "straight"
    if (kind == null && !straightAhead) return
    Row(
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (straightAhead || straightManeuver) {
            StraightArrow(156.dp, Color(0xFFF0B429))
        } else if ((kind == CalloutKind.CORNER || kind == CalloutKind.TURN) && direction != null && severity != null) {
            TurnArrow(direction, severity, 156.dp, Color(0xFFF0B429))
            if (followingDirection != null && followingSeverity != null) {
                TurnArrow(followingDirection, followingSeverity, 112.dp, Color(0xFFF4F1EA))
            }
        } else if (kind != null && kind != CalloutKind.CORNER && kind != CalloutKind.TURN && kind != CalloutKind.GPS_LOST) {
            HazardMark(kind, 96.dp)
        }
    }
}

@Composable
fun ArrowSetPreview() {
    val labels = listOf(
        6 to "6 slight",
        5 to "5 easy",
        4 to "4 medium",
        3 to "3 open",
        2 to "2 tight",
        1 to "1 hairpin",
    )
    Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Left and right turn arrows", color = Color(0xFFF4F1EA), fontSize = 18.sp)
        labels.forEach { (severity, label) ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, color = Color(0xFFF0B429), fontSize = 14.sp, modifier = Modifier.padding(end = 4.dp))
                TurnArrow("left", severity, 92.dp, Color(0xFFF0B429))
                TurnArrow("right", severity, 92.dp, Color(0xFFF0B429))
            }
        }
    }
}

@Composable
private fun TurnArrow(direction: String, severity: Int, size: Dp, color: Color) {
    Canvas(Modifier.size(size)) {
        if (direction == "straight") drawStraightArrow(color) else drawNavigationArrow(direction == "left", severity, color)
    }
}

@Composable
private fun StraightArrow(size: Dp, color: Color) {
    Canvas(Modifier.size(size)) {
        drawStraightArrow(color)
    }
}

internal fun turnAngleDeg(severity: Int): Float = when (severity.coerceIn(1, 6)) {
    6 -> 30f
    5 -> 50f
    4 -> 70f
    3 -> 90f
    2 -> 125f
    else -> 180f
}

private fun DrawScope.drawStraightArrow(color: Color) {
    val center = listOf(Offset(0f, 0f), Offset(0f, -1.45f))
    val outline = arrowOutline(center, shaft = 0.16f, headLength = 0.34f, headWidth = 0.46f)
    val fitted = fitToCanvas(outline, size.width, size.height, pad = size.minDimension * 0.08f)
    val path = Path().apply {
        moveTo(fitted.first().x, fitted.first().y)
        for (i in 1 until fitted.size) lineTo(fitted[i].x, fitted[i].y)
        close()
    }
    drawPath(path, color)
}

private fun DrawScope.drawNavigationArrow(left: Boolean, severity: Int, color: Color) {
    val turn = turnAngleDeg(severity)
    val sign = if (left) -1f else 1f
    val center = centerline(turn, sign)
    val shaft = 0.16f
    val outline = arrowOutline(center, shaft, headLength = 0.34f, headWidth = 0.46f)
    val fitted = fitToCanvas(outline, size.width, size.height, pad = size.minDimension * 0.08f)
    val path = Path().apply {
        moveTo(fitted.first().x, fitted.first().y)
        for (i in 1 until fitted.size) lineTo(fitted[i].x, fitted[i].y)
        close()
    }
    drawPath(path, color)
}

private fun centerline(turnDeg: Float, sign: Float): List<Offset> {
    val points = mutableListOf(Offset(0f, 0f))
    val stem = 1.05f
    points += Offset(0f, -stem)
    val radius = 0.52f
    val steps = max(18, (turnDeg / 4f).toInt())
    val arcLen = radius * Math.toRadians(turnDeg.toDouble()).toFloat()
    val step = arcLen / steps
    var x = 0f
    var y = -stem
    for (i in 1..steps) {
        val heading = sign * turnDeg * ((i - 0.5f) / steps)
        val rad = Math.toRadians(heading.toDouble())
        x += (sin(rad) * step).toFloat()
        y += (-cos(rad) * step).toFloat()
        points += Offset(x, y)
    }
    val exit = if (turnDeg >= 120f) 0.62f else 0.16f
    val endRad = Math.toRadians((sign * turnDeg).toDouble())
    x += (sin(endRad) * exit).toFloat()
    y += (-cos(endRad) * exit).toFloat()
    points += Offset(x, y)
    return points
}

private fun arrowOutline(
    center: List<Offset>,
    shaft: Float,
    headLength: Float,
    headWidth: Float,
): List<Offset> {
    val half = shaft / 2f
    val left = mutableListOf<Offset>()
    val right = mutableListOf<Offset>()
    for (i in center.indices) {
        val tangent = tangentAt(center, i)
        val normal = Offset(-tangent.y, tangent.x)
        left += center[i] + normal * half
        right += center[i] - normal * half
    }
    val tipBase = center.last()
    val heading = tangentAt(center, center.lastIndex)
    val normal = Offset(-heading.y, heading.x)
    val tip = tipBase + heading * headLength
    val wingLeft = tipBase + normal * (headWidth / 2f)
    val wingRight = tipBase - normal * (headWidth / 2f)
    val outline = mutableListOf<Offset>()
    outline += left
    outline += wingLeft
    outline += tip
    outline += wingRight
    outline += right.asReversed()
    return outline
}

private fun tangentAt(points: List<Offset>, index: Int): Offset {
    val a = points[max(0, index - 1)]
    val b = points[min(points.lastIndex, index + 1)]
    val dx = b.x - a.x
    val dy = b.y - a.y
    val len = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(0.0001f)
    return Offset(dx / len, dy / len)
}

private fun fitToCanvas(points: List<Offset>, width: Float, height: Float, pad: Float): List<Offset> {
    var minX = Float.POSITIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    for (p in points) {
        minX = min(minX, p.x)
        minY = min(minY, p.y)
        maxX = max(maxX, p.x)
        maxY = max(maxY, p.y)
    }
    val spanX = (maxX - minX).coerceAtLeast(0.001f)
    val spanY = (maxY - minY).coerceAtLeast(0.001f)
    val scale = min((width - pad * 2f) / spanX, (height - pad * 2f) / spanY)
    val drawnW = spanX * scale
    val drawnH = spanY * scale
    val dx = (width - drawnW) / 2f - minX * scale
    val dy = (height - drawnH) / 2f - minY * scale
    return points.map { Offset(it.x * scale + dx, it.y * scale + dy) }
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
