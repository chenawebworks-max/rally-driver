package net.akadventure.bendcast.core

import net.akadventure.bendcast.core.drive.DriveEngine
import net.akadventure.bendcast.core.geo.Geo
import net.akadventure.bendcast.core.geo.LatLon
import net.akadventure.bendcast.core.model.AlertToggles
import net.akadventure.bendcast.core.model.CalloutTiming
import net.akadventure.bendcast.core.model.DriveSettings
import net.akadventure.bendcast.core.model.GpsFix
import net.akadventure.bendcast.core.model.SavedLibrary
import net.akadventure.bendcast.core.model.SavedTrack
import net.akadventure.bendcast.core.model.SavedWaypoint
import net.akadventure.bendcast.core.model.TrackKind
import net.akadventure.bendcast.core.model.TravelMode
import net.akadventure.bendcast.core.osm.OsmNode
import net.akadventure.bendcast.core.osm.OsmWay
import net.akadventure.bendcast.core.osm.RoadNetwork
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DriveEngineTest {
    private val origin = LatLon(64.8400, -147.7200)

    @Test
    fun postedMphLimitDisplaysAsWholeMph() {
        val kph = net.akadventure.bendcast.core.osm.SpeedLimit.parseKph("55 mph")
        assertEquals("55 mph", net.akadventure.bendcast.core.drive.UnitsFormat.speedLimit(kph, net.akadventure.bendcast.core.model.Units.IMPERIAL))
        assertEquals("55 mph", net.akadventure.bendcast.core.drive.UnitsFormat.speedLimit(88.5, net.akadventure.bendcast.core.model.Units.IMPERIAL))
        assertEquals("50 km/h", net.akadventure.bendcast.core.drive.UnitsFormat.speedLimit(50.0, net.akadventure.bendcast.core.model.Units.METRIC))
    }

    @Test
    fun leadDistanceScalesWithSpeed() {
        val engine = DriveEngine(DriveSettings(timing = CalloutTiming.STANDARD))
        val slow = engine.leadDistanceM(8.0)
        val fast = engine.leadDistanceM(25.0)
        assertTrue(fast > slow)
    }

    @Test
    fun trailModeReportsNoKnownTrailInsteadOfGuessing() {
        val engine = DriveEngine(DriveSettings(mode = TravelMode.TRAIL))
        engine.start()
        val snap = engine.onLocation(fix(origin, speed = 6.0, bearing = 90.0))
        assertTrue(snap.noKnownTrail)
        assertEquals("No known trail", snap.status)
        assertTrue(snap.newCallouts.isEmpty())
    }

    @Test
    fun announcesMappedSurfaceChangeAndIgnoresMissingSurface() {
        val paved = line(origin, 90.0, 220.0)
        val gravelStart = paved.last()
        val gravel = line(gravelStart, 90.0, 220.0).drop(1)
        val network = networkOf(
            way(1, paved, mapOf("highway" to "secondary", "surface" to "asphalt", "name" to "Test Road", "maxspeed" to "45 mph")),
            way(2, listOf(gravelStart) + gravel, mapOf("highway" to "secondary", "surface" to "gravel", "name" to "Test Road")),
        )
        val engine = DriveEngine(DriveSettings(mode = TravelMode.ROAD, timing = CalloutTiming.EARLY))
        engine.updateNetwork(network)
        engine.start()
        val spoken = mutableListOf<String>()
        paved.forEachIndexed { i, p ->
            val snap = engine.onLocation(fix(p, speed = 18.0, bearing = 90.0, t = i * 1000L))
            spoken += snap.newCallouts.map { it.text }
        }
        assertTrue(spoken.any { it == "Gravel" }, "spoken=$spoken")
    }

    @Test
    fun doesNotInventSpeedBumpWhenUnmapped() {
        val pts = line(origin, 90.0, 300.0)
        val network = networkOf(way(1, pts, mapOf("highway" to "residential", "name" to "Quiet")))
        val engine = DriveEngine()
        engine.updateNetwork(network)
        engine.start()
        val spoken = pts.flatMap { engine.onLocation(fix(it, 12.0, 90.0)).newCallouts.map { c -> c.text } }
        assertFalse(spoken.any { it.contains("bump", ignoreCase = true) })
    }

    @Test
    fun announcesMappedSpeedBump() {
        val pts = line(origin, 90.0, 300.0)
        val bumpAt = pts[pts.size / 2]
        val nodes = mutableMapOf<Long, OsmNode>()
        val ids = mutableListOf<Long>()
        pts.forEachIndexed { i, p ->
            val id = i + 1L
            ids += id
            nodes[id] = OsmNode(id, p)
        }
        nodes[999] = OsmNode(999, bumpAt, mapOf("traffic_calming" to "bump"))
        val network = RoadNetwork(
            ways = mapOf(1L to OsmWay(1, ids, mapOf("highway" to "residential"))),
            nodes = nodes,
        )
        val engine = DriveEngine(DriveSettings(timing = CalloutTiming.EARLY))
        engine.updateNetwork(network)
        engine.start()
        val spoken = mutableListOf<String>()
        pts.take(pts.size / 2).forEachIndexed { i, p ->
            spoken += engine.onLocation(fix(p, 12.0, 90.0, i * 1000L)).newCallouts.map { it.text }
        }
        assertTrue(spoken.any { it == "Speed bump" }, "spoken=$spoken")
    }

    @Test
    fun gpsLostIsAnnouncedOnceAndRestoreIsSilent() {
        val engine = DriveEngine()
        engine.start()
        val lost = engine.onGpsLost()
        assertEquals("GPS signal lost", lost.newCallouts.single().text)
        val again = engine.onGpsLost()
        assertTrue(again.newCallouts.none { it.text.contains("GPS") })
        val pts = line(origin, 90.0, 80.0)
        engine.updateNetwork(networkOf(way(1, pts, mapOf("highway" to "residential"))))
        val restored = engine.onLocation(fix(pts.first(), 10.0, 90.0))
        assertTrue(restored.newCallouts.none { it.text.contains("restored", ignoreCase = true) })
        assertTrue(restored.newCallouts.none { it.kind == net.akadventure.bendcast.core.model.CalloutKind.GPS_LOST })
    }

    @Test
    fun followsImportedTrackInReverseAndCallsWaypoint() {
        val pts = line(origin, 90.0, 240.0)
        val track = SavedTrack("t1", "Ridge", TrackKind.IMPORTED, pts)
        val wpt = SavedWaypoint("w1", "Creek crossing", pts[pts.size / 2])
        val engine = DriveEngine(
            DriveSettings(mode = TravelMode.TRAIL, alerts = AlertToggles(waypoints = true), timing = CalloutTiming.EARLY),
        )
        engine.updateLibrary(SavedLibrary(tracks = listOf(track), waypoints = listOf(wpt)))
        engine.startFollow(track, reverse = true)
        engine.start()
        val spoken = mutableListOf<String>()
        pts.asReversed().forEachIndexed { i, p ->
            spoken += engine.onLocation(fix(p, 7.0, 270.0, i * 1000L)).newCallouts.map { it.text }
        }
        assertTrue(spoken.any { it == "Creek crossing" }, "spoken=$spoken")
    }

    @Test
    fun sameCornerIsNotAnnouncedTwiceWhileApproaching() {
        val east = line(origin, 90.0, 220.0)
        val south = line(east.last(), 180.0, 220.0).drop(1)
        val pts = east + south
        val engine = DriveEngine(DriveSettings(timing = CalloutTiming.EARLY))
        engine.updateNetwork(networkOf(way(1, pts, mapOf("highway" to "secondary", "name" to "Bend Road"))))
        engine.start()
        val spoken = mutableListOf<String>()
        east.forEachIndexed { i, p ->
            spoken += engine.onLocation(fix(p, 16.0, 90.0, i * 1000L)).newCallouts.map { it.text }
        }
        val cornerCalls = spoken.filter { it.contains("right") }
        assertTrue(cornerCalls.size == 1, "corner announced ${cornerCalls.size} times: $spoken")
    }

    @Test
    fun trailModeCanMatchSavedRecording() {
        val pts = line(origin, 45.0, 200.0)
        val track = SavedTrack("r1", "Evening ride", TrackKind.RECORDED, pts)
        val engine = DriveEngine(DriveSettings(mode = TravelMode.TRAIL))
        engine.updateLibrary(SavedLibrary(tracks = listOf(track)))
        engine.start()
        val snap = engine.onLocation(fix(pts[3], 6.0, 45.0))
        assertFalse(snap.noKnownTrail)
        assertTrue(snap.matched)
    }

    private fun fix(p: LatLon, speed: Double, bearing: Double, t: Long = 0L) =
        GpsFix(p.lat, p.lon, speed, bearing, 5.0, t)

    private fun line(start: LatLon, bearing: Double, lengthM: Double): List<LatLon> {
        val out = mutableListOf(start)
        var p = start
        var walked = 0.0
        while (walked < lengthM) {
            p = Geo.destination(p, bearing, 10.0)
            out += p
            walked += 10.0
        }
        return out
    }

    private fun way(id: Long, points: List<LatLon>, tags: Map<String, String>): Pair<OsmWay, List<OsmNode>> {
        val nodes = points.mapIndexed { i, p -> OsmNode(id * 1000 + i, p) }
        val way = OsmWay(id, nodes.map { it.id }, tags)
        return way to nodes
    }

    private fun networkOf(vararg parts: Pair<OsmWay, List<OsmNode>>): RoadNetwork {
        val ways = parts.associate { it.first.id to it.first }
        val nodes = parts.flatMap { it.second }.associateBy { it.id }
        return RoadNetwork(ways, nodes)
    }
}
