package net.akadventure.bendcast.core

import net.akadventure.bendcast.core.detect.CornerDetector
import net.akadventure.bendcast.core.detect.DetectionProfile
import net.akadventure.bendcast.core.geo.Geo
import net.akadventure.bendcast.core.geo.LatLon
import net.akadventure.bendcast.core.gpx.MarkupCodec
import net.akadventure.bendcast.core.model.GpsFix
import net.akadventure.bendcast.core.model.TravelMode
import net.akadventure.bendcast.core.record.TrackSmoother
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MarkupImportTest {
    @Test
    fun importsMultipleGpxTracksRoutesAndWaypoints() {
        val xml = """
            <?xml version="1.0"?>
            <gpx version="1.1">
              <wpt lat="64.85" lon="-147.70"><name>Trailhead</name></wpt>
              <wpt lat="64.86" lon="-147.68"><name> overlook </name></wpt>
              <trk>
                <name>Ridge Track</name>
                <trkseg>
                  <trkpt lat="64.850" lon="-147.700"/>
                  <trkpt lat="64.851" lon="-147.699"/>
                  <trkpt lat="64.852" lon="-147.698"/>
                </trkseg>
              </trk>
              <trk>
                <name>Creek Track</name>
                <trkseg>
                  <trkpt lat="64.840" lon="-147.710"/>
                  <trkpt lat="64.841" lon="-147.709"/>
                </trkseg>
              </trk>
              <rte>
                <name>Return Route</name>
                <rtept lat="64.852" lon="-147.698"/>
                <rtept lat="64.850" lon="-147.700"/>
              </rte>
            </gpx>
        """.trimIndent()
        val result = MarkupCodec.importGpx(xml, "onx-export.gpx")
        assertEquals(listOf("Ridge Track", "Creek Track", "Return Route"), result.tracks.map { it.name })
        assertEquals(listOf("Trailhead", "overlook"), result.waypoints.map { it.name })
        assertTrue(result.tracks.all { it.points.size >= 2 })
    }

    @Test
    fun importsKmlLineStringsAndWaypointsAndIgnoresPolygons() {
        val xml = """
            <?xml version="1.0"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <Placemark>
                  <name>Camp</name>
                  <Point><coordinates>-147.70,64.85,0</coordinates></Point>
                </Placemark>
                <Placemark>
                  <name>North Line</name>
                  <LineString>
                    <coordinates>
                      -147.700,64.850,0 -147.699,64.851,0 -147.698,64.852,0
                    </coordinates>
                  </LineString>
                </Placemark>
                <Placemark>
                  <name>South Line</name>
                  <LineString>
                    <coordinates>-147.710,64.840,0 -147.709,64.841,0</coordinates>
                  </LineString>
                </Placemark>
                <Placemark>
                  <name>Lease Area</name>
                  <Polygon>
                    <outerBoundaryIs>
                      <LinearRing>
                        <coordinates>
                          -147.70,64.85,0 -147.69,64.85,0 -147.69,64.86,0 -147.70,64.85,0
                        </coordinates>
                      </LinearRing>
                    </outerBoundaryIs>
                  </Polygon>
                </Placemark>
              </Document>
            </kml>
        """.trimIndent()
        val result = MarkupCodec.importKml(xml, "onx-export.kml")
        assertEquals(listOf("North Line", "South Line"), result.tracks.map { it.name })
        assertEquals(listOf("Camp"), result.waypoints.map { it.name })
        assertEquals(1, result.ignoredPolygons)
        assertTrue(result.tracks.none { it.name == "Lease Area" })
    }

    @Test
    fun smoothingRemovesFakeCornersFromNoisyRecording() {
        val clean = mutableListOf(LatLon(64.84, -147.72))
        var p = clean.first()
        repeat(40) {
            p = Geo.destination(p, 90.0, 8.0)
            clean += p
        }
        val noisyFixes = clean.mapIndexed { i, pt ->
            val jitter = if (i % 2 == 0) 0.000035 else -0.000035
            GpsFix(pt.lat + jitter, pt.lon, 8.0, 90.0, 6.0, i * 1000L)
        }
        val rawCorners = CornerDetector.detect(noisyFixes.map { LatLon(it.lat, it.lon) }, DetectionProfile.forMode(TravelMode.TRAIL))
        val smoothed = TrackSmoother.cleanFixes(noisyFixes)
        val smoothCorners = CornerDetector.detect(smoothed, DetectionProfile.forMode(TravelMode.TRAIL))
        assertTrue(smoothCorners.size <= rawCorners.size)
        assertTrue(smoothCorners.isEmpty(), "smoothed straight ride should not invent corners: $smoothCorners")
    }
}
