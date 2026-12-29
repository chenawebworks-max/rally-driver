package net.akadventure.bendcast.core.geo

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLon(val lat: Double, val lon: Double)

data class Projection(
    val point: LatLon,
    val distanceM: Double,
    val fraction: Double,
    val segmentBearingDeg: Double,
)

object Geo {
    private const val EARTH_M = 6_371_000.0

    fun distanceM(a: LatLon, b: LatLon): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val la1 = Math.toRadians(a.lat)
        val la2 = Math.toRadians(b.lat)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(la1) * cos(la2) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_M * asin(min(1.0, sqrt(h)))
    }

    fun bearingDeg(a: LatLon, b: LatLon): Double {
        val la1 = Math.toRadians(a.lat)
        val la2 = Math.toRadians(b.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val y = sin(dLon) * cos(la2)
        val x = cos(la1) * sin(la2) - sin(la1) * cos(la2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /** Signed smallest difference to - from, in degrees. Positive means clockwise (right). */
    fun angleDiff(fromDeg: Double, toDeg: Double): Double {
        return (toDeg - fromDeg + 540.0) % 360.0 - 180.0
    }

    fun absAngleDiff(a: Double, b: Double): Double = kotlin.math.abs(angleDiff(a, b))

    fun destination(start: LatLon, bearingDeg: Double, distanceM: Double): LatLon {
        val br = Math.toRadians(bearingDeg)
        val lat1 = Math.toRadians(start.lat)
        val lon1 = Math.toRadians(start.lon)
        val ang = distanceM / EARTH_M
        val lat2 = asin(sin(lat1) * cos(ang) + cos(lat1) * sin(ang) * cos(br))
        val lon2 = lon1 + atan2(
            sin(br) * sin(ang) * cos(lat1),
            cos(ang) - sin(lat1) * sin(lat2),
        )
        return LatLon(Math.toDegrees(lat2), Math.toDegrees(lon2))
    }

    fun interpolate(a: LatLon, b: LatLon, fraction: Double): LatLon {
        val t = fraction.coerceIn(0.0, 1.0)
        return LatLon(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
    }

    fun projectOnSegment(p: LatLon, a: LatLon, b: LatLon): Projection {
        val ax = 0.0
        val ay = 0.0
        val bx = localX(a, b)
        val by = localY(a, b)
        val px = localX(a, p)
        val py = localY(a, p)
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 < 1e-6) 0.0 else ((px * dx + py * dy) / len2).coerceIn(0.0, 1.0)
        val proj = interpolate(a, b, t)
        return Projection(
            point = proj,
            distanceM = distanceM(p, proj),
            fraction = t,
            segmentBearingDeg = if (distanceM(a, b) < 0.5) 0.0 else bearingDeg(a, b),
        )
    }

    fun pathLengthM(points: List<LatLon>): Double {
        var sum = 0.0
        for (i in 1 until points.size) sum += distanceM(points[i - 1], points[i])
        return sum
    }

    fun resample(points: List<LatLon>, stepM: Double): List<LatLon> {
        if (points.size < 2) return points
        val out = mutableListOf(points.first())
        var remaining = stepM
        var i = 1
        var prev = points.first()
        while (i < points.size) {
            val next = points[i]
            val seg = distanceM(prev, next)
            if (seg < 1e-3) {
                i++
                prev = next
                continue
            }
            if (seg >= remaining) {
                val t = remaining / seg
                val p = interpolate(prev, next, t)
                out += p
                prev = p
                remaining = stepM
            } else {
                remaining -= seg
                prev = next
                i++
            }
        }
        if (distanceM(out.last(), points.last()) > stepM * 0.35) out += points.last()
        return out
    }

    private fun localX(origin: LatLon, p: LatLon): Double {
        val mPerDegLon = 111_320.0 * cos(Math.toRadians(origin.lat))
        return (p.lon - origin.lon) * mPerDegLon
    }

    private fun localY(origin: LatLon, p: LatLon): Double {
        return (p.lat - origin.lat) * 110_540.0
    }
}
