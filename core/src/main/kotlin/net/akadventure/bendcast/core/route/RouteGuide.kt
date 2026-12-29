package net.akadventure.bendcast.core.route

import net.akadventure.bendcast.core.geo.Geo
import net.akadventure.bendcast.core.geo.LatLon
import kotlin.math.abs

object RouteGuide {
    const val OFF_ROUTE_M = 55.0
    const val DEDUPE_M = 48.0

    fun progress(route: ActiveRoute, point: LatLon): RouteProgress? {
        val points = route.points
        if (points.size < 2) return null
        var along = 0.0
        var best: RouteProgress? = null
        for (i in 0 until points.lastIndex) {
            val proj = Geo.projectOnSegment(point, points[i], points[i + 1])
            val seg = Geo.distanceM(points[i], points[i + 1])
            if (best == null || proj.distanceM < best.offRouteM) {
                best = RouteProgress(
                    point = proj.point,
                    distanceAlongM = along + proj.fraction * seg,
                    offRouteM = proj.distanceM,
                    headingDeg = proj.segmentBearingDeg,
                )
            }
            along += seg
        }
        return best
    }

    fun upcoming(route: ActiveRoute, alongM: Double): List<Pair<RouteManeuver, Double>> {
        return route.maneuvers.mapNotNull { maneuver ->
            val dist = maneuver.distanceAlongM - alongM
            if (dist > 4.0) maneuver to dist else null
        }
    }

    fun lookahead(route: ActiveRoute, progress: RouteProgress, distanceM: Double): List<LatLon> {
        val points = route.points
        val out = mutableListOf(progress.point)
        var traveled = 0.0
        var cursor = progress.point
        var seg = 0
        var walked = 0.0
        while (seg < points.lastIndex) {
            val segLen = Geo.distanceM(points[seg], points[seg + 1])
            if (walked + segLen >= progress.distanceAlongM - 0.5) break
            walked += segLen
            seg++
        }
        while (traveled < distanceM && seg < points.lastIndex) {
            val target = points[seg + 1]
            val step = Geo.distanceM(cursor, target)
            if (step < 0.2) {
                seg++
                cursor = target
                continue
            }
            val remain = distanceM - traveled
            if (step <= remain) {
                out += target
                traveled += step
                cursor = target
                seg++
            } else {
                out += Geo.interpolate(cursor, target, remain / step)
                break
            }
        }
        return out
    }

    fun sameTurn(cornerPlace: LatLon, cornerDistanceM: Double, maneuver: RouteManeuver, maneuverDistanceM: Double): Boolean {
        if (abs(cornerDistanceM - maneuverDistanceM) <= DEDUPE_M) return true
        return Geo.distanceM(cornerPlace, maneuver.point) <= DEDUPE_M
    }

    fun fromTrack(name: String, points: List<LatLon>): ActiveRoute {
        require(points.size >= 2) { "Track is too short to use as a route" }
        val samples = Geo.resample(points, 8.0)
        val maneuvers = mutableListOf<RouteManeuver>()
        var along = 0.0
        val distances = DoubleArray(samples.size)
        for (i in 1 until samples.size) {
            along += Geo.distanceM(samples[i - 1], samples[i])
            distances[i] = along
        }
        var i = 1
        while (i < samples.lastIndex) {
            val before = Geo.bearingDeg(samples[(i - 2).coerceAtLeast(0)], samples[i])
            val after = Geo.bearingDeg(samples[i], samples[(i + 2).coerceAtMost(samples.lastIndex)])
            val turn = Geo.angleDiff(before, after)
            if (abs(turn) >= 40.0) {
                val direction = if (turn > 0) "right" else "left"
                val modifier = when {
                    abs(turn) >= 150 -> "uturn"
                    abs(turn) >= 110 -> "sharp $direction"
                    abs(turn) >= 55 -> direction
                    else -> "slight $direction"
                }
                maneuvers += RouteManeuver(
                    id = "track-turn:$i:${direction}",
                    point = samples[i],
                    distanceAlongM = distances[i],
                    direction = direction,
                    modifier = modifier,
                    streetName = null,
                    instruction = OsrmParser.instruction("turn", modifier, null),
                )
                i += 4
            } else {
                i++
            }
        }
        val end = points.last()
        maneuvers += RouteManeuver(
            id = "track-arrive",
            point = end,
            distanceAlongM = Geo.pathLengthM(points),
            direction = "straight",
            modifier = "straight",
            streetName = name,
            instruction = "Arrive at $name",
            arrive = true,
        )
        return ActiveRoute(
            name = name,
            destination = end,
            destinationName = name,
            points = points,
            maneuvers = maneuvers,
            source = "track",
        )
    }
}
