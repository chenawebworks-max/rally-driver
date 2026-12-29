package net.akadventure.bendcast.core.record

import net.akadventure.bendcast.core.geo.Geo
import net.akadventure.bendcast.core.geo.LatLon
import net.akadventure.bendcast.core.model.GpsFix

object TrackSmoother {
    fun smooth(points: List<LatLon>, window: Int = 7): List<LatLon> {
        if (points.size < 3) return points
        val averaged = movingAverage(points, window)
        return simplify(averaged, toleranceM = 6.0)
    }

    fun cleanFixes(fixes: List<GpsFix>): List<LatLon> {
        if (fixes.isEmpty()) return emptyList()
        val kept = mutableListOf<GpsFix>()
        for (fix in fixes) {
            if ((fix.accuracyM ?: 0.0) > 30.0) continue
            val prev = kept.lastOrNull()
            if (prev != null) {
                val dt = ((fix.timeMs - prev.timeMs).coerceAtLeast(1L)) / 1000.0
                val dist = Geo.distanceM(prev.point, fix.point)
                if (dist / dt > 55.0) continue
                if (dist < 1.5) continue
            }
            kept += fix
        }
        val smoothed = smooth(kept.map { it.point }, window = 7)
        return if (smoothed.size >= 2) Geo.resample(smoothed, 6.0) else smoothed
    }

    private fun movingAverage(points: List<LatLon>, window: Int): List<LatLon> {
        val half = (window / 2).coerceAtLeast(1)
        return points.indices.map { i ->
            val from = (i - half).coerceAtLeast(0)
            val to = (i + half).coerceAtMost(points.lastIndex)
            var lat = 0.0
            var lon = 0.0
            var n = 0
            for (k in from..to) {
                lat += points[k].lat
                lon += points[k].lon
                n++
            }
            LatLon(lat / n, lon / n)
        }
    }

    /** Douglas-Peucker simplification so small GPS wiggles do not become corners. */
    fun simplify(points: List<LatLon>, toleranceM: Double): List<LatLon> {
        if (points.size < 3) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true
        fun recurse(start: Int, end: Int) {
            var maxDist = 0.0
            var index = -1
            for (i in start + 1 until end) {
                val d = Geo.projectOnSegment(points[i], points[start], points[end]).distanceM
                if (d > maxDist) {
                    maxDist = d
                    index = i
                }
            }
            if (index >= 0 && maxDist > toleranceM) {
                keep[index] = true
                recurse(start, index)
                recurse(index, end)
            }
        }
        recurse(0, points.lastIndex)
        return points.filterIndexed { i, _ -> keep[i] }
    }
}
