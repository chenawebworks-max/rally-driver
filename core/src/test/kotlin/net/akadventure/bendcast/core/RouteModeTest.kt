package net.akadventure.bendcast.core

import net.akadventure.bendcast.core.drive.DriveEngine
import net.akadventure.bendcast.core.geo.Geo
import net.akadventure.bendcast.core.geo.LatLon
import net.akadventure.bendcast.core.model.CalloutKind
import net.akadventure.bendcast.core.model.DriveSettings
import net.akadventure.bendcast.core.model.GpsFix
import net.akadventure.bendcast.core.model.TravelMode
import net.akadventure.bendcast.core.osm.OsmNode
import net.akadventure.bendcast.core.osm.OsmWay
import net.akadventure.bendcast.core.osm.RoadNetwork
import net.akadventure.bendcast.core.route.MapsLink
import net.akadventure.bendcast.core.route.OsrmParser
import net.akadventure.bendcast.core.route.RouteGuide
import net.akadventure.bendcast.core.route.RouteManeuver
import net.akadventure.bendcast.core.route.ActiveRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RouteModeTest {
    private val origin = LatLon(64.82019, -147.75108)

    @Test
    fun straightRoadSaysSoInsteadOfListening() {
        val pts = line(origin, 90.0, 400.0)
        val engine = DriveEngine(DriveSettings(mode = TravelMode.ROAD))
        engine.updateNetwork(networkOf(way(1, pts, mapOf("highway" to "tertiary", "name" to "30th Avenue", "maxspeed" to "30 mph"))))
        engine.start()
        val snap = engine.onLocation(GpsFix(pts[4].lat, pts[4].lon, 9.0, 90.0, 4.0, 1L))
        assertTrue(snap.matched)
        assertEquals("Road ahead is straight", snap.nextCallout)
        assertTrue(snap.straightAhead)
        assertNotNull(snap.distanceToNextM)
        assertTrue(snap.distanceToNextM!! > 100.0)
    }

    @Test
    fun routeTurnIsShownAndSpokenWithStreetName() {
        val east = line(origin, 90.0, 220.0)
        val south = line(east.last(), 180.0, 220.0).drop(1)
        val points = east + south
        val turnAt = east.last()
        val route = ActiveRoute(
            name = "Van Horn Road",
            destination = points.last(),
            destinationName = "Van Horn Road",
            points = points,
            maneuvers = listOf(
                RouteManeuver(
                    id = "turn-lathrop",
                    point = turnAt,
                    distanceAlongM = Geo.pathLengthM(east),
                    direction = "right",
                    modifier = "right",
                    streetName = "Lathrop Street",
                    instruction = "Turn right onto Lathrop Street",
                ),
            ),
            source = "osrm",
        )
        val engine = DriveEngine(DriveSettings(mode = TravelMode.ROAD))
        engine.updateNetwork(networkOf(way(1, points, mapOf("highway" to "secondary", "name" to "30th Avenue"))))
        engine.setRoute(route)
        engine.start()
        val spoken = mutableListOf<String>()
        var shown: String? = null
        east.forEachIndexed { i, p ->
            val snap = engine.onLocation(GpsFix(p.lat, p.lon, 12.0, 90.0, 4.0, i * 1000L))
            if (shown == null && snap.nextKind == CalloutKind.TURN) shown = snap.nextCallout
            spoken += snap.newCallouts.map { it.text }
        }
        assertEquals("Turn right onto Lathrop Street", shown)
        assertEquals(1, spoken.count { it.contains("Lathrop") }, "spoken=$spoken")
        assertFalse(spoken.any { it.contains("right") && !it.contains("Lathrop") }, "bend was announced separately: $spoken")
    }

    @Test
    fun leavingTheRouteAsksForAReroute() {
        val pts = line(origin, 90.0, 300.0)
        val route = ActiveRoute("Dest", pts.last(), "Dest", pts, emptyList(), "osrm")
        val engine = DriveEngine()
        engine.setRoute(route)
        engine.start()
        val off = Geo.destination(pts[5], 0.0, 90.0)
        repeat(3) { i ->
            engine.onLocation(GpsFix(off.lat, off.lon, 10.0, 0.0, 4.0, i * 1000L))
        }
        assertTrue(engine.wantsReroute())
        engine.clearRoute()
        assertFalse(engine.wantsReroute())
        val snap = engine.onLocation(GpsFix(pts[6].lat, pts[6].lon, 10.0, 90.0, 4.0, 4000L))
        assertEquals(null, snap.routeName)
    }

    @Test
    fun mapsLinksYieldADestination() {
        val coord = MapsLink.parse("https://www.google.com/maps/dir/?api=1&destination=64.8129,-147.7446")
        assertEquals(64.8129, coord?.point?.lat)
        assertEquals(-147.7446, coord?.point?.lon)

        val at = MapsLink.parse("https://www.google.com/maps/place/Lathrop+Street/@64.8201,-147.7447,17z")
        assertEquals(64.8201, at?.point?.lat)

        val query = MapsLink.parse("https://maps.google.com/?q=Van+Horn+Road,+Fairbanks")
        assertEquals("Van Horn Road, Fairbanks", query?.query)

        val geo = MapsLink.parse("geo:64.8201,-147.7447")
        assertEquals(64.8201, geo?.point?.lat)

        val short = MapsLink.parse("https://maps.app.goo.gl/abc123")
        assertEquals("https://maps.app.goo.gl/abc123", short?.resolveUrl)

        val shared = MapsLink.parse("Meet here https://maps.google.com/?q=64.8129,-147.7446 thanks")
        assertEquals(64.8129, shared?.point?.lat)
    }

    @Test
    fun osrmStepsBecomeTurnCallouts() {
        val json = """
            {
              "code": "Ok",
              "routes": [{
                "geometry": {"coordinates": [[-147.75108, 64.82019], [-147.74470, 64.82010], [-147.74465, 64.81295]]},
                "legs": [{
                  "steps": [
                    {"name": "30th Avenue", "distance": 300, "maneuver": {"type": "depart", "location": [-147.75108, 64.82019]}},
                    {"name": "Lathrop Street", "distance": 800, "maneuver": {"type": "turn", "modifier": "right", "location": [-147.74470, 64.82010]}},
                    {"name": "Van Horn Road", "distance": 0, "maneuver": {"type": "arrive", "location": [-147.74465, 64.81295]}}
                  ]
                }]
              }]
            }
        """.trimIndent()
        val route = OsrmParser.parse(json, "Van Horn Road")
        assertEquals(2, route.maneuvers.size)
        assertEquals("Turn right onto Lathrop Street", route.maneuvers[0].instruction)
        val continued = OsrmParser.parse(
            """
            {
              "code": "Ok",
              "routes": [{
                "geometry": {"coordinates": [[-147.75108, 64.82019], [-147.74470, 64.82010], [-147.74465, 64.81295]]},
                "legs": [{
                  "steps": [
                    {"name": "30th Avenue", "distance": 300, "maneuver": {"type": "depart", "location": [-147.75108, 64.82019]}},
                    {"name": "Lathrop Street", "distance": 800, "maneuver": {"type": "continue", "modifier": "straight", "location": [-147.74470, 64.82010]}},
                    {"name": "Van Horn Road", "distance": 0, "maneuver": {"type": "arrive", "location": [-147.74465, 64.81295]}}
                  ]
                }]
              }]
            }
            """.trimIndent(),
            "Van Horn Road",
        )
        assertEquals("straight", continued.maneuvers[0].direction)
        assertEquals("Continue onto Lathrop Street", continued.maneuvers[0].instruction)
        assertEquals("right", route.maneuvers[0].direction)
        assertTrue(route.maneuvers[1].arrive)
        val progress = RouteGuide.progress(route, LatLon(64.82019, -147.75108))
        assertNotNull(progress)
        val upcoming = RouteGuide.upcoming(route, progress.distanceAlongM)
        assertTrue(upcoming.first().second > 100.0)
    }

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
        return OsmWay(id, nodes.map { it.id }, tags) to nodes
    }

    private fun networkOf(vararg parts: Pair<OsmWay, List<OsmNode>>): RoadNetwork {
        return RoadNetwork(
            ways = parts.associate { it.first.id to it.first },
            nodes = parts.flatMap { it.second }.associateBy { it.id },
        )
    }
}
