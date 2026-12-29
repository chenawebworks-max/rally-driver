package net.akadventure.bendcast.core.detect

import net.akadventure.bendcast.core.geo.Geo
import net.akadventure.bendcast.core.geo.LatLon
import net.akadventure.bendcast.core.model.SeverityStyle
import net.akadventure.bendcast.core.model.TravelMode
import kotlin.math.abs
import kotlin.math.max

data class DetectionProfile(
    val sampleM: Double,
    val windowM: Double,
    val noiseFloorDeg: Double,
    val minTurnDeg: Double,
    val minCornerLengthM: Double,
    val ignoreRadiusM: Double,
    val linkGapM: Double,
    val matchRadiusM: Double,
    val lookaheadM: Double,
    val leadSeconds: Map<String, Double>,
    val minLeadM: Double,
    val maxLeadM: Double,
) {
    companion object {
        fun forMode(mode: TravelMode): DetectionProfile = when (mode) {
            TravelMode.ROAD -> DetectionProfile(
                sampleM = 8.0,
                windowM = 16.0,
                noiseFloorDeg = 3.2,
                minTurnDeg = 22.0,
                minCornerLengthM = 12.0,
                ignoreRadiusM = 420.0,
                linkGapM = 130.0,
                matchRadiusM = 40.0,
                lookaheadM = 700.0,
                leadSeconds = mapOf("EARLY" to 12.0, "STANDARD" to 8.0, "LATE" to 5.0),
                minLeadM = 45.0,
                maxLeadM = 420.0,
            )
            TravelMode.TRAIL -> DetectionProfile(
                sampleM = 4.0,
                windowM = 10.0,
                noiseFloorDeg = 4.5,
                minTurnDeg = 32.0,
                minCornerLengthM = 12.0,
                ignoreRadiusM = 140.0,
                linkGapM = 70.0,
                matchRadiusM = 28.0,
                lookaheadM = 280.0,
                leadSeconds = mapOf("EARLY" to 8.0, "STANDARD" to 5.5, "LATE" to 3.5),
                minLeadM = 16.0,
                maxLeadM = 160.0,
            )
        }
    }
}

data class Corner(
    val id: String,
    val direction: String,
    val turnDeg: Double,
    val radiusM: Double,
    val severity: Int,
    val shape: String?,
    val start: LatLon,
    val apex: LatLon,
    val end: LatLon,
    val startDistanceM: Double,
    val endDistanceM: Double,
    val linkedToNext: Boolean = false,
)

object CornerDetector {
    fun detect(points: List<LatLon>, profile: DetectionProfile): List<Corner> {
        if (points.size < 3) return emptyList()
        val samples = Geo.resample(points, profile.sampleM)
        if (samples.size < 3) return emptyList()

        val distances = DoubleArray(samples.size)
        for (k in 1 until samples.size) {
            distances[k] = distances[k - 1] + Geo.distanceM(samples[k - 1], samples[k])
        }

        val headings = DoubleArray(samples.size - 1) { i ->
            Geo.bearingDeg(samples[i], samples[i + 1])
        }
        val smooth = smoothHeadings(headings)

        val corners = mutableListOf<Corner>()
        var i = 1
        while (i < smooth.size) {
            val step = Geo.angleDiff(smooth[i - 1], smooth[i])
            if (abs(step) < 0.7) {
                i++
                continue
            }
            val sign = if (step > 0) 1.0 else -1.0
            var j = i
            var total = 0.0
            var quiet = 0
            while (j < smooth.size) {
                val d = Geo.angleDiff(smooth[j - 1], smooth[j])
                if (d * sign >= 0.6) {
                    total += d
                    quiet = 0
                } else if (abs(d) < 0.8) {
                    quiet++
                    if (quiet >= 3 && abs(total) >= profile.minTurnDeg) break
                    if (quiet >= 4) break
                } else {
                    break
                }
                j++
            }
            val endSeg = (j - 1).coerceAtLeast(i).coerceAtMost(smooth.lastIndex)
            val startIdx = (i - 1).coerceAtLeast(0)
            val endIdx = (endSeg + 1).coerceAtMost(samples.lastIndex)
            val signedTurn = Geo.angleDiff(smooth[startIdx], smooth[endSeg])
            val turnDeg = max(abs(signedTurn), abs(total))
            val length = max(distances[endIdx] - distances[startIdx], profile.sampleM)
            val radius = length / Math.toRadians(turnDeg.coerceAtLeast(1.0))
            val sharp = turnDeg >= 45.0
            val keep = turnDeg >= profile.minTurnDeg &&
                (length >= profile.minCornerLengthM || sharp) &&
                (radius <= profile.ignoreRadiusM || sharp)
            if (keep) {
                val apexIdx = (startIdx + endIdx) / 2
                val direction = if (signedTurn >= 0 || (signedTurn == 0.0 && total >= 0)) "right" else "left"
                corners += Corner(
                    id = cornerId(samples[apexIdx], direction),
                    direction = direction,
                    turnDeg = turnDeg,
                    radiusM = radius,
                    severity = severityFor(radius, turnDeg),
                    shape = shapeOf(samples, startIdx, endIdx),
                    start = samples[startIdx],
                    apex = samples[apexIdx],
                    end = samples[endIdx],
                    startDistanceM = distances[startIdx],
                    endDistanceM = distances[endIdx],
                )
                i = (endSeg + 1).coerceAtLeast(i + 1)
            } else {
                i++
            }
        }
        return linkCorners(mergeNearby(corners, profile), profile.linkGapM)
    }

    fun severityWord(severity: Int): String = when (severity) {
        6 -> "slight"
        5 -> "easy"
        4 -> "medium"
        3 -> "tight"
        2 -> "very tight"
        else -> "hairpin"
    }

    fun describe(corner: Corner, style: SeverityStyle, linkedNext: Corner?): String {
        val head = when (style) {
            SeverityStyle.RALLY -> "${corner.direction} ${corner.severity}"
            SeverityStyle.WORDS -> "${corner.direction} ${severityWord(corner.severity)}"
        }
        val shape = corner.shape?.let { " $it" }.orEmpty()
        val linked = linkedNext?.let { next ->
            val nextBit = when (style) {
                SeverityStyle.RALLY -> "${next.direction} ${next.severity}"
                SeverityStyle.WORDS -> "${next.direction} ${severityWord(next.severity)}"
            }
            " into $nextBit"
        }.orEmpty()
        return head + shape + linked
    }

    private fun startsTurn(headings: DoubleArray, i: Int, floor: Double): Boolean {
        if (i + 1 >= headings.size) return false
        return abs(Geo.angleDiff(headings[i], headings[i + 1])) >= floor
    }

    private fun turnSign(headings: DoubleArray, i: Int): Double {
        val d = if (i + 1 < headings.size) Geo.angleDiff(headings[i], headings[minOf(i + 1, headings.lastIndex)]) else 0.0
        val prev = if (i > 0) Geo.angleDiff(headings[i - 1], headings[i]) else d
        val chosen = if (abs(prev) >= abs(d)) prev else d
        return when {
            chosen > 0.4 -> 1.0
            chosen < -0.4 -> -1.0
            else -> 0.0
        }
    }

    private fun smoothHeadings(headings: DoubleArray): DoubleArray {
        if (headings.size < 3) return headings
        return DoubleArray(headings.size) { i ->
            val a = headings[(i - 1).coerceAtLeast(0)]
            val b = headings[i]
            val c = headings[(i + 1).coerceAtMost(headings.lastIndex)]
            // Keep a sharp vertex from being averaged away.
            if (abs(Geo.angleDiff(a, b)) > 35.0 || abs(Geo.angleDiff(b, c)) > 35.0) b
            else circularMean(a, b, c)
        }
    }

    private fun circularMean(vararg deg: Double): Double {
        var x = 0.0
        var y = 0.0
        for (d in deg) {
            val r = Math.toRadians(d)
            x += kotlin.math.cos(r)
            y += kotlin.math.sin(r)
        }
        return (Math.toDegrees(kotlin.math.atan2(y, x)) + 360.0) % 360.0
    }

    private fun severityFor(radiusM: Double, turnDeg: Double): Int {
        if (turnDeg >= 135.0 || radiusM < 22.0) return 1
        if (radiusM < 40.0) return 2
        if (radiusM < 70.0) return 3
        if (radiusM < 120.0) return 4
        if (radiusM < 200.0) return 5
        return 6
    }

    private fun shapeOf(samples: List<LatLon>, start: Int, end: Int): String? {
        if (end - start < 4) return null
        val mid = (start + end) / 2
        val r1 = localRadius(samples, start, mid)
        val r2 = localRadius(samples, mid, end)
        if (r1 <= 0 || r2 <= 0) return null
        return when {
            r2 < r1 * 0.72 -> "tightens"
            r2 > r1 * 1.38 -> "opens"
            else -> null
        }
    }

    private fun localRadius(samples: List<LatLon>, start: Int, end: Int): Double {
        if (end <= start + 1) return 0.0
        var length = 0.0
        for (i in start + 1..end) length += Geo.distanceM(samples[i - 1], samples[i])
        val turn = abs(
            Geo.angleDiff(
                Geo.bearingDeg(samples[start], samples[(start + 1).coerceAtMost(samples.lastIndex)]),
                Geo.bearingDeg(samples[(end - 1).coerceAtLeast(0)], samples[end]),
            ),
        )
        if (turn < 4.0) return 9999.0
        return length / Math.toRadians(turn)
    }

    private fun mergeNearby(corners: List<Corner>, profile: DetectionProfile): List<Corner> {
        if (corners.size < 2) return corners
        val out = mutableListOf<Corner>()
        var current = corners.first()
        for (next in corners.drop(1)) {
            val gap = next.startDistanceM - current.endDistanceM
            if (gap <= profile.sampleM * 1.5 && current.direction == next.direction) {
                val turn = (current.turnDeg + next.turnDeg).coerceAtMost(180.0)
                val length = max(next.endDistanceM - current.startDistanceM, profile.sampleM)
                current = current.copy(
                    turnDeg = turn,
                    radiusM = length / Math.toRadians(turn.coerceAtLeast(1.0)),
                    severity = severityFor(length / Math.toRadians(turn.coerceAtLeast(1.0)), turn),
                    end = next.end,
                    endDistanceM = next.endDistanceM,
                    apex = next.apex,
                )
            } else {
                out += current
                current = next
            }
        }
        out += current
        return out
    }

    private fun linkCorners(corners: List<Corner>, gapM: Double): List<Corner> {
        if (corners.size < 2) return corners
        return corners.mapIndexed { index, corner ->
            val next = corners.getOrNull(index + 1)
            val linked = next != null && (next.startDistanceM - corner.endDistanceM) <= gapM
            corner.copy(linkedToNext = linked)
        }
    }

    private fun cornerId(apex: LatLon, direction: String): String {
        val lat = String.format("%.4f", apex.lat)
        val lon = String.format("%.4f", apex.lon)
        return "corner:$direction:$lat:$lon"
    }
}
