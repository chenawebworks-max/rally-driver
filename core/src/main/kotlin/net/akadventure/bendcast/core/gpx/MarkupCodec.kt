package net.akadventure.bendcast.core.gpx

import net.akadventure.bendcast.core.geo.LatLon
import net.akadventure.bendcast.core.model.SavedTrack
import net.akadventure.bendcast.core.model.SavedWaypoint
import net.akadventure.bendcast.core.model.TrackKind
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

data class ImportResult(
    val tracks: List<SavedTrack>,
    val waypoints: List<SavedWaypoint>,
    val ignoredPolygons: Int,
)

object MarkupCodec {
    fun importBytes(fileName: String, bytes: ByteArray): ImportResult {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".kmz") || looksLikeZip(bytes) -> importKmz(bytes, fileName)
            lower.endsWith(".kml") || looksLikeKml(bytes) -> importKml(bytes.decodeToString(), fileName)
            else -> importGpx(bytes.decodeToString(), fileName)
        }
    }

    fun importGpx(xml: String, sourceFile: String? = null): ImportResult {
        val doc = parseXml(xml)
        val root = doc.documentElement
        val tracks = mutableListOf<SavedTrack>()
        val waypoints = mutableListOf<SavedWaypoint>()

        children(root, "wpt").forEach { wpt ->
            val point = latLon(wpt) ?: return@forEach
            val name = childText(wpt, "name")?.ifBlank { null } ?: "Waypoint"
            waypoints += SavedWaypoint(newId(), name, point)
        }

        children(root, "trk").forEachIndexed { index, trk ->
            val name = childText(trk, "name")?.ifBlank { null } ?: "Track ${index + 1}"
            val points = mutableListOf<LatLon>()
            children(trk, "trkseg").forEach { seg ->
                children(seg, "trkpt").forEach { pt ->
                    latLon(pt)?.let { points += it }
                }
            }
            if (points.size >= 2) {
                tracks += SavedTrack(newId(), name, TrackKind.IMPORTED, points, sourceFile)
            }
        }

        children(root, "rte").forEachIndexed { index, rte ->
            val name = childText(rte, "name")?.ifBlank { null } ?: "Route ${index + 1}"
            val points = children(rte, "rtept").mapNotNull { latLon(it) }
            if (points.size >= 2) {
                tracks += SavedTrack(newId(), name, TrackKind.IMPORTED, points, sourceFile)
            }
        }

        return ImportResult(tracks, waypoints, ignoredPolygons = 0)
    }

    fun importKml(xml: String, sourceFile: String? = null): ImportResult {
        val doc = parseXml(xml)
        val tracks = mutableListOf<SavedTrack>()
        val waypoints = mutableListOf<SavedWaypoint>()
        var ignored = 0
        val placemarks = elementsByLocalName(doc.documentElement, "Placemark")
        placemarks.forEachIndexed { index, placemark ->
            val name = childText(placemark, "name")?.ifBlank { null } ?: "Placemark ${index + 1}"
            val polygons = elementsByLocalName(placemark, "Polygon")
            if (polygons.isNotEmpty()) {
                ignored += polygons.size
            }
            elementsByLocalName(placemark, "Point").forEach { pointEl ->
                parseKmlCoordinates(childText(pointEl, "coordinates")).firstOrNull()?.let { point ->
                    waypoints += SavedWaypoint(newId(), name, point)
                }
            }
            val lines = elementsByLocalName(placemark, "LineString") +
                elementsByLocalName(placemark, "LinearRing").filter { ring ->
                    // LinearRing belongs to a polygon; skip those. Standalone rings are rare.
                    ring.parentNode?.let { localName(it) } != "outerBoundaryIs" &&
                        ring.parentNode?.let { localName(it) } != "innerBoundaryIs" &&
                        !isInsidePolygon(ring)
                }
            lines.forEachIndexed { lineIndex, line ->
                val points = parseKmlCoordinates(childText(line, "coordinates"))
                if (points.size >= 2) {
                    val trackName = if (lines.size == 1) name else "$name ${lineIndex + 1}"
                    tracks += SavedTrack(newId(), trackName, TrackKind.IMPORTED, points, sourceFile)
                }
            }
            // gx:Track
            elementsByLocalName(placemark, "Track").forEach { trackEl ->
                val points = elementsByLocalName(trackEl, "coord").mapNotNull { coord ->
                    val parts = coord.textContent.trim().split(Regex("\\s+"))
                    if (parts.size >= 2) LatLon(parts[1].toDouble(), parts[0].toDouble()) else null
                }
                if (points.size >= 2) {
                    tracks += SavedTrack(newId(), name, TrackKind.IMPORTED, points, sourceFile)
                }
            }
        }
        return ImportResult(tracks, waypoints, ignored)
    }

    fun importKmz(bytes: ByteArray, sourceFile: String? = null): ImportResult {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            var fallback: ByteArray? = null
            while (entry != null) {
                val name = entry.name.lowercase()
                if (!entry.isDirectory && name.endsWith(".kml")) {
                    val data = zip.readBytes()
                    if (name.endsWith("doc.kml") || fallback == null) {
                        if (name.endsWith("doc.kml")) return importKml(data.decodeToString(), sourceFile)
                        fallback = data
                    }
                }
                entry = zip.nextEntry
            }
            if (fallback != null) return importKml(fallback.decodeToString(), sourceFile)
        }
        return ImportResult(emptyList(), emptyList(), 0)
    }

    fun exportGpx(track: SavedTrack): String {
        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<gpx version="1.1" creator="Rally Driver" xmlns="http://www.topografix.com/GPX/1/1">""")
        sb.appendLine("  <trk>")
        sb.appendLine("    <name>${escape(track.name)}</name>")
        sb.appendLine("    <trkseg>")
        track.points.forEach { p ->
            sb.appendLine("""      <trkpt lat="${p.lat}" lon="${p.lon}"></trkpt>""")
        }
        sb.appendLine("    </trkseg>")
        sb.appendLine("  </trk>")
        sb.appendLine("</gpx>")
        return sb.toString()
    }

    private fun looksLikeZip(bytes: ByteArray): Boolean =
        bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()

    private fun looksLikeKml(bytes: ByteArray): Boolean {
        val head = bytes.decodeToString().take(400).lowercase()
        return head.contains("<kml")
    }

    private fun parseXml(xml: String) = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        isIgnoringComments = true
    }.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))

    private fun children(parent: Element, local: String): List<Element> {
        val out = mutableListOf<Element>()
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n is Element && localName(n) == local) out += n
        }
        return out
    }

    private fun elementsByLocalName(root: Element, local: String): List<Element> {
        val out = mutableListOf<Element>()
        fun walk(node: Node) {
            if (node is Element && localName(node) == local) out += node
            val kids = node.childNodes
            for (i in 0 until kids.length) walk(kids.item(i))
        }
        walk(root)
        return out
    }

    private fun childText(parent: Element, local: String): String? {
        return children(parent, local).firstOrNull()?.textContent?.trim()
    }

    private fun latLon(el: Element): LatLon? {
        val lat = el.getAttribute("lat").toDoubleOrNull() ?: return null
        val lon = el.getAttribute("lon").toDoubleOrNull() ?: return null
        return LatLon(lat, lon)
    }

    private fun parseKmlCoordinates(text: String?): List<LatLon> {
        if (text.isNullOrBlank()) return emptyList()
        return text.trim().split(Regex("\\s+")).mapNotNull { token ->
            val parts = token.split(",")
            if (parts.size < 2) null
            else {
                val lon = parts[0].toDoubleOrNull()
                val lat = parts[1].toDoubleOrNull()
                if (lat == null || lon == null) null else LatLon(lat, lon)
            }
        }
    }

    private fun localName(node: Node): String = node.localName ?: node.nodeName.substringAfter(':')

    private fun isInsidePolygon(node: Node): Boolean {
        var p = node.parentNode
        while (p != null) {
            if (localName(p) == "Polygon") return true
            p = p.parentNode
        }
        return false
    }

    private fun newId(): String = UUID.randomUUID().toString()

    private fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
