package net.akadventure.bendcast.core.drive

import net.akadventure.bendcast.core.detect.Corner
import net.akadventure.bendcast.core.detect.CornerDetector
import net.akadventure.bendcast.core.detect.DetectionProfile
import net.akadventure.bendcast.core.geo.Geo
import net.akadventure.bendcast.core.geo.LatLon
import net.akadventure.bendcast.core.match.LookaheadPath
import net.akadventure.bendcast.core.match.PathMatch
import net.akadventure.bendcast.core.match.PathNetwork
import net.akadventure.bendcast.core.match.PathWay
import net.akadventure.bendcast.core.match.PathSource
import net.akadventure.bendcast.core.match.surfaceEvents
import net.akadventure.bendcast.core.model.CalloutKind
import net.akadventure.bendcast.core.model.CalloutTiming
import net.akadventure.bendcast.core.model.DriveSettings
import net.akadventure.bendcast.core.model.DriveSnapshot
import net.akadventure.bendcast.core.model.GpsFix
import net.akadventure.bendcast.core.model.SavedLibrary
import net.akadventure.bendcast.core.model.SavedTrack
import net.akadventure.bendcast.core.model.SpokenCallout
import net.akadventure.bendcast.core.model.TravelMode
import net.akadventure.bendcast.core.model.Units
import net.akadventure.bendcast.core.osm.RoadNetwork
import kotlin.math.max

class DriveEngine(
    private var settings: DriveSettings = DriveSettings(),
) {
    private var network: RoadNetwork = RoadNetwork()
    private var library: SavedLibrary = SavedLibrary()
    private var tracking = false
    private var gpsLost = false
    private var announced = mutableSetOf<String>()
    private val announcedPlaces = mutableListOf<LatLon>()
    private var lastSpeedMps = 0.0
    private var followTrack: SavedTrack? = null
    private var followReverse: Boolean = false
    private var lastMatchPoint: LatLon? = null

    fun updateSettings(next: DriveSettings) {
        settings = next
    }

    fun updateNetwork(next: RoadNetwork) {
        network = next
    }

    fun updateLibrary(next: SavedLibrary) {
        library = next
    }

    fun startFollow(track: SavedTrack, reverse: Boolean) {
        followTrack = track
        followReverse = reverse
        announced.clear()
        announcedPlaces.clear()
    }

    fun clearFollow() {
        followTrack = null
        announced.clear()
        announcedPlaces.clear()
    }

    fun following(): Pair<SavedTrack, Boolean>? = followTrack?.let { it to followReverse }

    fun start() {
        tracking = true
        gpsLost = false
        announced.clear()
        announcedPlaces.clear()
    }

    fun stop() {
        tracking = false
        gpsLost = false
    }

    fun onGpsLost(): DriveSnapshot {
        if (!tracking) return idleSnapshot("Stopped")
        val callouts = mutableListOf<SpokenCallout>()
        if (!gpsLost && settings.alerts.gps) {
            gpsLost = true
            callouts += SpokenCallout("gps-lost", CalloutKind.GPS_LOST, "GPS signal lost", 0.0)
        }
        return DriveSnapshot(
            tracking = true,
            mode = settings.mode,
            matched = false,
            noKnownTrail = false,
            followingName = followTrack?.name,
            nextCallout = null,
            distanceToNextM = null,
            speedMps = lastSpeedMps,
            speedLimitKph = null,
            status = "GPS signal lost",
            roadName = null,
            newCallouts = callouts,
            gpsLost = true,
        )
    }

    fun onLocation(fix: GpsFix): DriveSnapshot {
        lastSpeedMps = fix.speedMps.coerceAtLeast(0.0)
        if (!tracking) return idleSnapshot("Stopped")

        val callouts = mutableListOf<SpokenCallout>()
        if (gpsLost && settings.alerts.gps) {
            callouts += SpokenCallout("gps-restored-${fix.timeMs}", CalloutKind.GPS_RESTORED, "GPS signal restored", 0.0)
        }
        gpsLost = false

        val profile = DetectionProfile.forMode(settings.mode)
        val followed = followTrack
        val match: PathMatch?
        val ahead: LookaheadPath?

        if (followed != null) {
            val oriented = if (followReverse) followed.points.asReversed() else followed.points
            match = matchPolyline(oriented, fix.point, profile.matchRadiusM + 20.0)
            ahead = match?.let { lookaheadPolyline(oriented, it, profile.lookaheadM, followed.name) }
        } else {
            val paths = PathNetwork(network, library, settings.mode)
            match = paths.match(fix.point, fix.bearingDeg, profile.matchRadiusM)
            ahead = match?.let { paths.lookahead(it, profile.lookaheadM) }
        }

        val noTrail = settings.mode == TravelMode.TRAIL && followed == null && match == null
        if (match == null || ahead == null) {
            val status = when {
                noTrail -> "No known trail"
                settings.mode == TravelMode.ROAD -> "No mapped road nearby"
                else -> "Off the followed track"
            }
            return DriveSnapshot(
                tracking = true,
                mode = settings.mode,
                matched = false,
                noKnownTrail = noTrail,
                followingName = followed?.name,
                nextCallout = if (noTrail) "No known trail" else null,
                distanceToNextM = null,
                speedMps = lastSpeedMps,
                speedLimitKph = null,
                status = status,
                roadName = null,
                newCallouts = callouts,
                gpsLost = false,
            )
        }

        lastMatchPoint = match.point
        val events = upcomingEvents(ahead, profile)
        val lead = leadDistanceM(lastSpeedMps, profile)
        var nextText: String? = null
        var nextDist: Double? = null
        var nextEvent: PendingEvent? = null

        for (event in events) {
            if (nextText == null && event.distanceM > 4.0) {
                nextText = event.text
                nextDist = event.distanceM
                nextEvent = event
            }
            val suppressM = if (settings.mode == TravelMode.TRAIL) 28.0 else 140.0
            val alreadyNear = event.place != null && announcedPlaces.any { Geo.distanceM(it, event.place) < suppressM }
            if (event.distanceM in 0.0..lead && event.id !in announced && !alreadyNear) {
                announced += event.id
                event.place?.let { announcedPlaces += it }
                callouts += SpokenCallout(event.id, event.kind, event.text, event.distanceM)
            }
        }

        // Waypoints near the current position or just ahead.
        if (settings.alerts.waypoints) {
            for (wpt in library.waypoints) {
                val dist = Geo.distanceM(fix.point, wpt.point)
                val id = "wpt:${wpt.id}"
                if (dist <= lead && id !in announced && dist > 6.0) {
                    announced += id
                    val text = wpt.name
                    callouts += SpokenCallout(id, CalloutKind.WAYPOINT, text, dist)
                    if (nextText == null || dist < (nextDist ?: Double.MAX_VALUE)) {
                        nextText = text
                        nextDist = dist
                        nextEvent = PendingEvent(id, CalloutKind.WAYPOINT, text, dist)
                    }
                } else if (dist <= lead * 1.6 && (nextDist == null || dist < nextDist!!)) {
                    if (nextText == null) {
                        nextText = wpt.name
                        nextDist = dist
                        nextEvent = PendingEvent(id, CalloutKind.WAYPOINT, wpt.name, dist)
                    }
                }
            }
        }

        callouts.sortBy { it.distanceM }
        return DriveSnapshot(
            tracking = true,
            mode = settings.mode,
            matched = true,
            noKnownTrail = false,
            followingName = followed?.name,
            nextCallout = nextText,
            distanceToNextM = nextDist,
            speedMps = lastSpeedMps,
            speedLimitKph = ahead.speedLimitKph,
            status = followed?.let { "Following ${it.name}" } ?: (ahead.roadName ?: "On route"),
            roadName = ahead.roadName,
            newCallouts = callouts,
            gpsLost = false,
            nextKind = nextEvent?.kind,
            nextDirection = nextEvent?.direction,
            nextSeverity = nextEvent?.severity,
            followingDirection = nextEvent?.followingDirection,
            followingSeverity = nextEvent?.followingSeverity,
        )
    }

    fun leadDistanceM(speedMps: Double, profile: DetectionProfile = DetectionProfile.forMode(settings.mode)): Double {
        val seconds = profile.leadSeconds[settings.timing.name] ?: 8.0
        val raw = max(speedMps, 1.5) * seconds
        return raw.coerceIn(profile.minLeadM, profile.maxLeadM)
    }

    private fun upcomingEvents(ahead: LookaheadPath, profile: DetectionProfile): List<PendingEvent> {
        val events = mutableListOf<PendingEvent>()
        if (settings.alerts.corners) {
            val cornerPoints = if (settings.mode == TravelMode.TRAIL) {
                net.akadventure.bendcast.core.record.TrackSmoother.simplify(ahead.points, 4.0)
            } else {
                ahead.points
            }
            val corners = CornerDetector.detect(cornerPoints, profile)
            var skipNext = false
            corners.forEachIndexed { index, corner ->
                if (skipNext) {
                    skipNext = false
                    return@forEachIndexed
                }
                val linked = if (corner.linkedToNext) corners.getOrNull(index + 1) else null
                if (linked != null) skipNext = true
                val text = CornerDetector.describe(corner, settings.severityStyle, linked)
                events += PendingEvent(
                    id = corner.id,
                    kind = CalloutKind.CORNER,
                    text = text,
                    distanceM = corner.startDistanceM,
                    place = corner.apex,
                    direction = corner.direction,
                    severity = corner.severity,
                    followingDirection = linked?.direction,
                    followingSeverity = linked?.severity,
                )
            }
        }
        if (settings.alerts.surfaces && settings.mode == TravelMode.ROAD) {
            for ((dist, label, _) in surfaceEvents(ahead)) {
                val spoken = when (label) {
                    "pavement" -> "Pavement"
                    "gravel" -> "Gravel"
                    else -> "Unpaved"
                }
                events += PendingEvent("surface:$label:${dist.toInt()}", CalloutKind.SURFACE, spoken, dist)
            }
        } else if (settings.alerts.surfaces) {
            for ((dist, label, _) in surfaceEvents(ahead)) {
                val spoken = when (label) {
                    "pavement" -> "Pavement"
                    "gravel" -> "Gravel"
                    else -> "Unpaved"
                }
                events += PendingEvent("surface:$label:${dist.toInt()}", CalloutKind.SURFACE, spoken, dist)
            }
        }
        if (settings.alerts.bumps) {
            ahead.bumps.forEachIndexed { i, (dist, _) ->
                events += PendingEvent("bump:$i:${dist.toInt()}", CalloutKind.BUMP, "Speed bump", dist)
            }
        }
        if (settings.alerts.cameras) {
            ahead.cameras.forEachIndexed { i, (dist, _) ->
                events += PendingEvent("camera:$i:${dist.toInt()}", CalloutKind.CAMERA, "Speed camera", dist)
            }
        }
        return events.filter { it.distanceM > 5.0 }.sortedBy { it.distanceM }
    }

    private fun matchPolyline(points: List<LatLon>, point: LatLon, maxDistanceM: Double): PathMatch? {
        val way = PathWay("follow", followTrack?.name, null, points, PathSource.IMPORTED, null, null, null)
        var best: PathMatch? = null
        var along = 0.0
        for (i in 0 until points.lastIndex) {
            val proj = Geo.projectOnSegment(point, points[i], points[i + 1])
            val seg = Geo.distanceM(points[i], points[i + 1])
            if (proj.distanceM <= maxDistanceM && (best == null || proj.distanceM < best.distanceM)) {
                best = PathMatch(way, i, proj.point, proj.distanceM, along + proj.fraction * seg, true, proj.segmentBearingDeg)
            }
            along += seg
        }
        return best
    }

    private fun lookaheadPolyline(points: List<LatLon>, match: PathMatch, distanceM: Double, name: String?): LookaheadPath {
        val out = mutableListOf(match.point)
        var traveled = 0.0
        var cursor = match.point
        var seg = match.segmentIndex
        while (traveled < distanceM && seg < points.lastIndex) {
            val target = points[seg + 1]
            val step = Geo.distanceM(cursor, target)
            val remain = distanceM - traveled
            if (step < 0.2) {
                seg++
                cursor = target
                continue
            }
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
        return LookaheadPath(out, emptyList(), emptyList(), emptyList(), null, name)
    }

    private fun idleSnapshot(status: String) = DriveSnapshot(
        tracking = false,
        mode = settings.mode,
        matched = false,
        noKnownTrail = false,
        followingName = followTrack?.name,
        nextCallout = null,
        distanceToNextM = null,
        speedMps = 0.0,
        speedLimitKph = null,
        status = status,
        roadName = null,
        newCallouts = emptyList(),
        gpsLost = false,
    )

    private data class PendingEvent(
        val id: String,
        val kind: CalloutKind,
        val text: String,
        val distanceM: Double,
        val place: LatLon? = null,
        val direction: String? = null,
        val severity: Int? = null,
        val followingDirection: String? = null,
        val followingSeverity: Int? = null,
    )
}

object UnitsFormat {
    fun speed(mps: Double, units: Units): String {
        return if (units == Units.IMPERIAL) {
            "${(mps * 2.236936).toInt()} mph"
        } else {
            "${(mps * 3.6).toInt()} km/h"
        }
    }

    fun distance(meters: Double, units: Units): String {
        return if (units == Units.IMPERIAL) {
            val feet = meters * 3.28084
            if (feet < 1000) "${feet.toInt()} ft" else String.format("%.1f mi", meters / 1609.344)
        } else {
            if (meters < 1000) "${meters.toInt()} m" else String.format("%.1f km", meters / 1000.0)
        }
    }

    fun speedLimit(kph: Double?, units: Units): String {
        if (kph == null) return "—"
        return if (units == Units.IMPERIAL) {
            "${kotlin.math.round(kph / 1.609344).toInt()} mph"
        } else {
            "${kotlin.math.round(kph).toInt()} km/h"
        }
    }
}
