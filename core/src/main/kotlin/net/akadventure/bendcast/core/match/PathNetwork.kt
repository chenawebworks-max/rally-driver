package net.akadventure.bendcast.core.match

import net.akadventure.bendcast.core.geo.Geo
import net.akadventure.bendcast.core.geo.LatLon
import net.akadventure.bendcast.core.model.SavedLibrary
import net.akadventure.bendcast.core.model.TravelMode
import net.akadventure.bendcast.core.osm.HighwayClass
import net.akadventure.bendcast.core.osm.RoadNetwork
import net.akadventure.bendcast.core.osm.SpeedLimit
import net.akadventure.bendcast.core.osm.SurfaceClass

enum class PathSource { OSM, IMPORTED, RECORDED }

data class PathWay(
    val id: String,
    val name: String?,
    val ref: String?,
    val points: List<LatLon>,
    val source: PathSource,
    val highway: String?,
    val surface: String?,
    val maxspeedKph: Double?,
    val nodeIds: List<Long> = emptyList(),
)

data class PathMatch(
    val way: PathWay,
    val segmentIndex: Int,
    val point: LatLon,
    val distanceM: Double,
    val alongM: Double,
    val forward: Boolean,
    val headingDeg: Double,
)

data class LookaheadPath(
    val points: List<LatLon>,
    val surfaces: List<Pair<Double, String?>>,
    val bumps: List<Pair<Double, LatLon>>,
    val cameras: List<Pair<Double, LatLon>>,
    val speedLimitKph: Double?,
    val roadName: String?,
)

class PathNetwork(
    private val osm: RoadNetwork,
    private val library: SavedLibrary,
    private val mode: TravelMode,
) {
    private val ways: List<PathWay> = buildWays()

    fun match(point: LatLon, headingDeg: Double?, maxDistanceM: Double): PathMatch? {
        var best: PathMatch? = null
        var bestScore = Double.POSITIVE_INFINITY
        for (way in ways) {
            if (way.points.size < 2) continue
            var along = 0.0
            for (i in 0 until way.points.lastIndex) {
                val a = way.points[i]
                val b = way.points[i + 1]
                val proj = Geo.projectOnSegment(point, a, b)
                val segLen = Geo.distanceM(a, b)
                if (proj.distanceM <= maxDistanceM) {
                    val headingPenalty = if (headingDeg == null) {
                        0.0
                    } else {
                        val fwd = Geo.absAngleDiff(headingDeg, proj.segmentBearingDeg)
                        val rev = Geo.absAngleDiff(headingDeg, (proj.segmentBearingDeg + 180.0) % 360.0)
                        minOf(fwd, rev) * 0.35
                    }
                    val sourceBonus = when (way.source) {
                        PathSource.OSM -> 0.0
                        PathSource.IMPORTED, PathSource.RECORDED -> if (mode == TravelMode.TRAIL) -4.0 else 2.0
                    }
                    val score = proj.distanceM + headingPenalty + sourceBonus
                    if (score < bestScore) {
                        bestScore = score
                        val forward = headingDeg == null ||
                            Geo.absAngleDiff(headingDeg, proj.segmentBearingDeg) <= 90.0
                        val heading = if (forward) proj.segmentBearingDeg else (proj.segmentBearingDeg + 180.0) % 360.0
                        best = PathMatch(
                            way = way,
                            segmentIndex = i,
                            point = proj.point,
                            distanceM = proj.distanceM,
                            alongM = along + proj.fraction * segLen,
                            forward = forward,
                            headingDeg = heading,
                        )
                    }
                }
                along += segLen
            }
        }
        return best
    }

    fun lookahead(match: PathMatch, distanceM: Double): LookaheadPath {
        val points = mutableListOf(match.point)
        val surfaces = mutableListOf<Pair<Double, String?>>()
        var traveled = 0.0
        var current = match.way
        var forward = match.forward
        var index = match.segmentIndex
        var guard = 0

        fun oriented(way: PathWay, fwd: Boolean): List<LatLon> =
            if (fwd) way.points else way.points.asReversed()

        var line = oriented(current, forward)
        // Convert segment index into oriented index.
        var seg = if (forward) index else (current.points.lastIndex - 1 - index)
        var cursor = match.point
        surfaces += 0.0 to current.surface

        while (traveled < distanceM && guard++ < 80) {
            if (seg >= line.lastIndex) {
                val next = nextWay(current, forward, line.last(), headingAtEnd(line))
                if (next == null) break
                current = next.first
                forward = next.second
                line = oriented(current, forward)
                seg = 0
                surfaces += traveled to current.surface
                continue
            }
            val target = line[seg + 1]
            val step = Geo.distanceM(cursor, target)
            if (step < 0.2) {
                seg++
                cursor = target
                continue
            }
            val remain = distanceM - traveled
            if (step <= remain) {
                points += target
                traveled += step
                cursor = target
                seg++
            } else {
                val frac = remain / step
                val cut = Geo.interpolate(cursor, target, frac)
                points += cut
                traveled += remain
                break
            }
        }

        val bumps = mutableListOf<Pair<Double, LatLon>>()
        val cameras = mutableListOf<Pair<Double, LatLon>>()
        collectHazards(points, bumps, cameras)

        return LookaheadPath(
            points = points,
            surfaces = surfaces,
            bumps = bumps,
            cameras = cameras,
            speedLimitKph = match.way.maxspeedKph,
            roadName = match.way.name ?: match.way.ref,
        )
    }

    fun hazardsAlong(path: List<LatLon>): Pair<List<Pair<Double, LatLon>>, List<Pair<Double, LatLon>>> {
        val bumps = mutableListOf<Pair<Double, LatLon>>()
        val cameras = mutableListOf<Pair<Double, LatLon>>()
        collectHazards(path, bumps, cameras)
        return bumps to cameras
    }

    fun followTrack(trackPoints: List<LatLon>, reverse: Boolean, from: LatLon, headingDeg: Double?): PathMatch? {
        val points = if (reverse) trackPoints.asReversed() else trackPoints
        val way = PathWay(
            id = "follow",
            name = null,
            ref = null,
            points = points,
            source = PathSource.IMPORTED,
            highway = null,
            surface = null,
            maxspeedKph = null,
        )
        val temp = PathNetwork(RoadNetwork(), SavedLibrary(), mode)
        return temp.matchOn(way, from, headingDeg, maxDistanceM = 80.0)
    }

    fun lookaheadAlong(points: List<LatLon>, from: PathMatch, distanceM: Double): LookaheadPath {
        val way = from.way.copy(points = points)
        val forced = from.copy(way = way, forward = true)
        // Build a temporary network with only this line.
        return PathNetwork(RoadNetwork(), SavedLibrary(), mode).lookaheadForced(forced, distanceM)
    }

    private fun lookaheadForced(match: PathMatch, distanceM: Double): LookaheadPath {
        val points = mutableListOf(match.point)
        var traveled = 0.0
        var cursor = match.point
        val line = match.way.points
        var seg = match.segmentIndex
        while (traveled < distanceM && seg < line.lastIndex) {
            val target = line[seg + 1]
            val step = Geo.distanceM(cursor, target)
            val remain = distanceM - traveled
            if (step <= remain) {
                points += target
                traveled += step
                cursor = target
                seg++
            } else {
                points += Geo.interpolate(cursor, target, if (step < 0.2) 1.0 else remain / step)
                break
            }
        }
        return LookaheadPath(points, emptyList(), emptyList(), emptyList(), null, match.way.name)
    }

    private fun matchOn(way: PathWay, point: LatLon, headingDeg: Double?, maxDistanceM: Double): PathMatch? {
        var best: PathMatch? = null
        var along = 0.0
        for (i in 0 until way.points.lastIndex) {
            val a = way.points[i]
            val b = way.points[i + 1]
            val proj = Geo.projectOnSegment(point, a, b)
            val segLen = Geo.distanceM(a, b)
            if (proj.distanceM <= maxDistanceM && (best == null || proj.distanceM < best.distanceM)) {
                best = PathMatch(way, i, proj.point, proj.distanceM, along + proj.fraction * segLen, true, proj.segmentBearingDeg)
            }
            along += segLen
        }
        return best
    }

    private fun buildWays(): List<PathWay> {
        val out = mutableListOf<PathWay>()
        for (way in osm.waysFor(mode)) {
            val pts = osm.polyline(way)
            if (pts.size < 2) continue
            out += PathWay(
                id = "osm:${way.id}",
                name = way.name,
                ref = way.ref,
                points = pts,
                source = PathSource.OSM,
                highway = way.highway,
                surface = way.surface,
                maxspeedKph = SpeedLimit.parseKph(way.maxspeed),
                nodeIds = way.nodeIds,
            )
        }
        if (mode == TravelMode.TRAIL) {
            for (track in library.tracks) {
                if (track.points.size < 2) continue
                out += PathWay(
                    id = "lib:${track.id}",
                    name = track.name,
                    ref = null,
                    points = track.points,
                    source = if (track.kind.name == "RECORDED") PathSource.RECORDED else PathSource.IMPORTED,
                    highway = null,
                    surface = null,
                    maxspeedKph = null,
                )
            }
        }
        return out
    }

    private fun nextWay(
        current: PathWay,
        forward: Boolean,
        endPoint: LatLon,
        heading: Double,
    ): Pair<PathWay, Boolean>? {
        val endNode = if (current.nodeIds.isNotEmpty()) {
            if (forward) current.nodeIds.last() else current.nodeIds.first()
        } else {
            null
        }
        val candidates = mutableListOf<Triple<PathWay, Boolean, Double>>()
        for (way in ways) {
            if (way.id == current.id) continue
            val startsForward = Geo.distanceM(way.points.first(), endPoint) < 8.0 ||
                (endNode != null && way.nodeIds.firstOrNull() == endNode)
            val startsReverse = Geo.distanceM(way.points.last(), endPoint) < 8.0 ||
                (endNode != null && way.nodeIds.lastOrNull() == endNode)
            if (!startsForward && !startsReverse) continue
            val fwd = startsForward
            val line = if (fwd) way.points else way.points.asReversed()
            if (line.size < 2) continue
            val outHeading = Geo.bearingDeg(line[0], line[1])
            val turn = Geo.absAngleDiff(heading, outHeading)
            if (turn > 120.0) continue
            var score = turn
            if (!current.name.isNullOrBlank() && current.name == way.name) score -= 35.0
            if (!current.ref.isNullOrBlank() && current.ref == way.ref) score -= 40.0
            score -= HighwayClass.rank(way.highway) * 1.5
            if (way.source != PathSource.OSM && mode == TravelMode.TRAIL) score -= 8.0
            candidates += Triple(way, fwd, score)
        }
        val best = candidates.minByOrNull { it.third } ?: return null
        return best.first to best.second
    }

    private fun headingAtEnd(line: List<LatLon>): Double {
        if (line.size < 2) return 0.0
        return Geo.bearingDeg(line[line.lastIndex - 1], line.last())
    }

    private fun collectHazards(
        path: List<LatLon>,
        bumps: MutableList<Pair<Double, LatLon>>,
        cameras: MutableList<Pair<Double, LatLon>>,
    ) {
        if (path.size < 2) return
        for (node in osm.nodes.values) {
            val tags = node.tags
            if (tags.isEmpty()) continue
            val calming = tags["traffic_calming"]
            val isBump = tags["highway"] == "speed_bump" ||
                calming == "bump" || calming == "hump" || calming == "table" || calming == "cushion"
            val isCamera = tags["highway"] == "speed_camera"
            if (!isBump && !isCamera) continue
            val along = distanceAlong(path, node.point, maxOffM = 18.0) ?: continue
            if (isBump) bumps += along to node.point
            if (isCamera) cameras += along to node.point
        }
    }

    private fun distanceAlong(path: List<LatLon>, point: LatLon, maxOffM: Double): Double? {
        var along = 0.0
        var best: Double? = null
        var bestOff = maxOffM
        for (i in 0 until path.lastIndex) {
            val proj = Geo.projectOnSegment(point, path[i], path[i + 1])
            if (proj.distanceM <= bestOff) {
                bestOff = proj.distanceM
                best = along + proj.fraction * Geo.distanceM(path[i], path[i + 1])
            }
            along += Geo.distanceM(path[i], path[i + 1])
        }
        return best
    }
}

fun surfaceEvents(path: LookaheadPath): List<Triple<Double, String, String>> {
    val events = mutableListOf<Triple<Double, String, String>>()
    var lastFamily: String? = null
    var lastLabel: String? = null
    for ((dist, surface) in path.surfaces) {
        val label = SurfaceClass.label(surface) ?: continue
        val family = SurfaceClass.family(surface) ?: continue
        if (lastFamily != null && family != lastFamily) {
            events += Triple(dist, label, lastLabel ?: "")
        }
        lastFamily = family
        lastLabel = label
    }
    return events
}
