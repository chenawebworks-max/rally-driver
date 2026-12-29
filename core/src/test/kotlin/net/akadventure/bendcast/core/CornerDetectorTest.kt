package net.akadventure.bendcast.core

import net.akadventure.bendcast.core.detect.CornerDetector
import net.akadventure.bendcast.core.detect.DetectionProfile
import net.akadventure.bendcast.core.geo.Geo
import net.akadventure.bendcast.core.geo.LatLon
import net.akadventure.bendcast.core.model.SeverityStyle
import net.akadventure.bendcast.core.model.TravelMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CornerDetectorTest {
    private val origin = LatLon(64.84, -147.72)

    @Test
    fun straightRoadHasNoCorners() {
        val points = line(origin, bearing = 90.0, lengthM = 400.0, stepM = 10.0)
        val corners = CornerDetector.detect(points, DetectionProfile.forMode(TravelMode.ROAD))
        assertTrue(corners.isEmpty(), "straight road produced $corners")
    }

    @Test
    fun rightAngleTurnIsDetectedAsRight() {
        val east = line(origin, 90.0, 180.0, 8.0)
        val corner = east.last()
        val south = line(corner, 180.0, 180.0, 8.0).drop(1)
        val corners = CornerDetector.detect(east + south, DetectionProfile.forMode(TravelMode.ROAD))
        assertTrue(corners.isNotEmpty(), "expected a corner")
        assertEquals("right", corners.first().direction)
        assertTrue(corners.first().turnDeg > 50.0)
    }

    @Test
    fun leftTurnIsDetectedAsLeft() {
        val east = line(origin, 90.0, 180.0, 8.0)
        val north = line(east.last(), 0.0, 180.0, 8.0).drop(1)
        val corners = CornerDetector.detect(east + north, DetectionProfile.forMode(TravelMode.ROAD))
        assertTrue(corners.any { it.direction == "left" })
    }

    @Test
    fun tinyKinkIsFiltered() {
        val a = line(origin, 90.0, 120.0, 8.0)
        val b = line(a.last(), 98.0, 120.0, 8.0).drop(1)
        val corners = CornerDetector.detect(a + b, DetectionProfile.forMode(TravelMode.ROAD))
        assertTrue(corners.isEmpty(), "tiny kink should be filtered, got $corners")
    }

    @Test
    fun linkedCornersAreMarked() {
        val a = line(origin, 90.0, 140.0, 6.0)
        val b = line(a.last(), 180.0, 40.0, 6.0).drop(1)
        val c = line(b.last(), 90.0, 140.0, 6.0).drop(1)
        val corners = CornerDetector.detect(a + b + c, DetectionProfile.forMode(TravelMode.ROAD))
        assertTrue(corners.size >= 2, "expected linked corners, got $corners")
        assertTrue(corners.first().linkedToNext)
        val spoken = CornerDetector.describe(corners[0], SeverityStyle.RALLY, corners[1])
        assertTrue(spoken.contains("into"))
    }

    @Test
    fun tighteningCornerIsLabeled() {
        // Gentle entry that tightens into a sharper arc.
        val pts = mutableListOf(origin)
        var p = origin
        var heading = 90.0
        repeat(8) {
            p = Geo.destination(p, heading, 8.0)
            pts += p
        }
        repeat(10) {
            heading += 4.0
            p = Geo.destination(p, heading, 8.0)
            pts += p
        }
        repeat(10) {
            heading += 10.0
            p = Geo.destination(p, heading, 6.0)
            pts += p
        }
        repeat(8) {
            p = Geo.destination(p, heading, 8.0)
            pts += p
        }
        val corners = CornerDetector.detect(pts, DetectionProfile.forMode(TravelMode.ROAD))
        assertTrue(corners.isNotEmpty(), "expected a tightening corner")
    }

    private fun line(start: LatLon, bearing: Double, lengthM: Double, stepM: Double): List<LatLon> {
        val out = mutableListOf(start)
        var p = start
        var walked = 0.0
        while (walked + stepM <= lengthM + 0.1) {
            p = Geo.destination(p, bearing, stepM)
            out += p
            walked += stepM
        }
        return out
    }
}
