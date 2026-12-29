package net.akadventure.bendcast.core.sim

import net.akadventure.bendcast.core.drive.DriveEngine
import net.akadventure.bendcast.core.geo.Geo
import net.akadventure.bendcast.core.geo.LatLon
import net.akadventure.bendcast.core.model.CalloutTiming
import net.akadventure.bendcast.core.model.DriveSettings
import net.akadventure.bendcast.core.model.GpsFix
import net.akadventure.bendcast.core.model.SavedLibrary
import net.akadventure.bendcast.core.model.SavedTrack
import net.akadventure.bendcast.core.model.TrackKind
import net.akadventure.bendcast.core.model.TravelMode
import net.akadventure.bendcast.core.osm.Overpass
import net.akadventure.bendcast.core.osm.RoadNetwork
import net.akadventure.bendcast.core.record.TrackSmoother
import java.io.File
import kotlin.math.min

fun main() {
    val outDir = File("sim-output").apply { mkdirs() }
    val report = StringBuilder()

    report.appendLine("Bendcast Fairbanks simulation")
    report.appendLine("Data: OpenStreetMap via Overpass, cached locally for this run.")
    report.appendLine()

    // Chena Hot Springs Road, curvy stretch east of Fairbanks near 64.886, -147.28.
    val roadCenter = LatLon(64.8865, -147.2820)
    val roadNet = fetchCached(outDir, "chena-hot-springs-curves.json", roadCenter, 1600)
    val roadPts = stitchNamedRoad(roadNet, "Chena Hot Springs Road")
    report.appendLine("== Road mode: Chena Hot Springs Road ==")
    if (roadPts.size < 4) {
        report.appendLine("No named Chena Hot Springs Road way returned.")
    } else {
        val drivePts = sliceNear(roadPts, roadCenter, 6500.0, leadInM = 1800.0)
        report.appendLine("Stitched Chena Hot Springs Road points=${drivePts.size} length=${Geo.pathLengthM(drivePts).toInt()} m near ${roadCenter.lat}, ${roadCenter.lon}")
        val callouts = simulate(roadNet, SavedLibrary(), TravelMode.ROAD, drivePts, speedMps = 20.0)
        callouts.take(12).forEach { report.appendLine("  $it") }
        if (callouts.isEmpty()) report.appendLine("  (no callouts)")
    }
    report.appendLine()

    // Mapped trail near Fairbanks: search a trail-heavy area around Birch Hill / UAF.
    val trailCenter = LatLon(64.8685, -147.8250)
    val trailNet = fetchCached(outDir, "fairbanks-trails.json", trailCenter, 1600)
    val trailWay = trailNet.ways.values
        .filter { it.highway in setOf("track", "path", "cycleway", "bridleway") }
        .sortedWith(
            compareByDescending<net.akadventure.bendcast.core.osm.OsmWay> { !it.name.isNullOrBlank() }
                .thenByDescending { Geo.pathLengthM(trailNet.polyline(it)) },
        )
        .firstOrNull()
    report.appendLine("== Trail mode: mapped trail near Fairbanks ==")
    if (trailWay == null) {
        report.appendLine("No mapped trail returned.")
    } else {
        val pts = trailNet.polyline(trailWay)
        report.appendLine("Way ${trailWay.id} name=${trailWay.name ?: "(unnamed)"} highway=${trailWay.highway} length=${Geo.pathLengthM(pts).toInt()} m")
        val callouts = simulate(trailNet, SavedLibrary(), TravelMode.TRAIL, pts, speedMps = 7.0)
        callouts.take(12).forEach { report.appendLine("  $it") }
        if (callouts.isEmpty()) report.appendLine("  (no callouts)")
    }
    report.appendLine()

    report.appendLine("== Trail mode: recorded-style track ==")
    val recordedBase = trailWay?.let { trailNet.polyline(it) }.orEmpty().ifEmpty { roadPts }
    if (recordedBase.size >= 4) {
        val noisy = recordedBase.mapIndexed { i, p ->
            val jitterLat = if (i % 2 == 0) 0.00003 else -0.000025
            LatLon(p.lat + jitterLat, p.lon)
        }
        val smoothed = TrackSmoother.smooth(noisy, window = 5)
        val track = SavedTrack("sim-rec", "Sim recorded ride", TrackKind.RECORDED, smoothed)
        val library = SavedLibrary(tracks = listOf(track))
        val callouts = simulate(RoadNetwork(), library, TravelMode.TRAIL, smoothed, speedMps = 6.5, follow = track)
        report.appendLine("Recorded points raw=${noisy.size} smoothed=${smoothed.size}")
        callouts.take(12).forEach { report.appendLine("  $it") }
        if (callouts.isEmpty()) report.appendLine("  (no callouts)")
    } else {
        report.appendLine("Not enough geometry to build a recorded-style track.")
    }
    report.appendLine()

    report.appendLine("== Trail mode: no known trail ==")
    val engine = DriveEngine(DriveSettings(mode = TravelMode.TRAIL))
    engine.start()
    val empty = engine.onLocation(GpsFix(64.9500, -147.1000, 5.0, 90.0, 5.0, 0L))
    report.appendLine("  status=${empty.status} callouts=${empty.newCallouts.size}")

    report.appendLine()
    report.append(cityAndRouteReport(outDir))

    val text = report.toString()
    File(outDir, "fairbanks-callouts.txt").writeText(text)
    println(text)
}

private fun cityAndRouteReport(outDir: File): String {
    val report = StringBuilder()
    val cityFile = File("/tmp/rally-osm-city.json")
    val city = if (cityFile.exists()) {
        Overpass.parse(cityFile.readText())
    } else {
        fetchCached(outDir, "fairbanks-city.json", LatLon(64.8214, -147.7448), 1600)
    }
    val chenaFile = File("/tmp/rally-osm-chena.json")
    val chena = if (chenaFile.exists()) {
        Overpass.parse(chenaFile.readText())
    } else {
        fetchCached(outDir, "chena-ridge.json", LatLon(64.8469, -147.8724), 1800)
    }

    report.appendLine("== Free roam: 30th Avenue toward Lathrop Street ==")
    report.append(freeRoamReport(city, stitchNamedRoad(city, "30th Avenue"), eastbound = true))
    report.appendLine()
    report.appendLine("== Free roam: Lathrop Street toward Van Horn Road ==")
    val lathrop = stitchNamedRoad(city, "Lathrop Street")
    val lathropSouth = if (lathrop.firstOrNull()?.lat ?: 0.0 < (lathrop.lastOrNull()?.lat ?: 0.0)) lathrop.asReversed() else lathrop
    report.append(freeRoamReport(city, lathropSouth, eastbound = true))
    report.appendLine()
    report.appendLine("== Free roam: South Cushman Street ==")
    report.append(freeRoamReport(city, stitchNamedRoad(city, "South Cushman Street"), eastbound = true))
    report.appendLine()
    report.appendLine("== Free roam: Chena Ridge Road ==")
    report.append(freeRoamReport(chena, stitchNamedRoad(chena, "Chena Ridge Road"), eastbound = true, limit = 12))
    report.appendLine()

    report.appendLine("== Free roam along the 30th / Lathrop / Van Horn drive ==")
    val driveOrigin = LatLon(64.8201905, -147.7510768)
    val driveDest = LatLon(64.8129448, -147.7362429)
    val driveRoute = net.akadventure.bendcast.core.route.RouteClient.route(driveOrigin, driveDest, "Van Horn Road")
    report.append(freeRoamReport(city, driveRoute.points, eastbound = false))
    report.appendLine()

    report.appendLine("== Route mode: 30th Avenue to Lathrop Street to Van Horn Road ==")
    val origin = LatLon(64.8201905, -147.7510768)
    val dest = LatLon(64.8129448, -147.7362429)
    val route = net.akadventure.bendcast.core.route.RouteClient.route(origin, dest, "Van Horn Road")
    report.appendLine("Route source=${route.source} points=${route.points.size} maneuvers=${route.maneuvers.size}")
    route.maneuvers.forEach { report.appendLine("  planned ${it.instruction}") }
    val engine = DriveEngine(DriveSettings(mode = TravelMode.ROAD))
    engine.updateNetwork(city)
    engine.setRoute(route)
    engine.start()
    val sampled = Geo.resample(route.points, 16.0)
    val spoken = mutableListOf<String>()
    val shown = linkedSetOf<String>()
    sampled.forEachIndexed { i, p ->
        val bearing = if (i < sampled.lastIndex) Geo.bearingDeg(p, sampled[i + 1]) else null
        val snap = engine.onLocation(GpsFix(p.lat, p.lon, 12.0, bearing, 4.0, i * 1000L))
        snap.nextCallout?.let { shown += "${it} @ ${snap.distanceToNextM?.toInt() ?: "-"} m on ${snap.roadName}" }
        snap.newCallouts.forEach { spoken += "${it.text} @ ${it.distanceM.toInt()} m" }
    }
    report.appendLine("Spoken:")
    if (spoken.isEmpty()) report.appendLine("  (no callouts)") else spoken.forEach { report.appendLine("  $it") }
    report.appendLine("Shown:")
    shown.take(12).forEach { report.appendLine("  $it") }
    return report.toString()
}

private fun freeRoamReport(network: RoadNetwork, points: List<LatLon>, eastbound: Boolean, limit: Int = 8): String {
    val report = StringBuilder()
    if (points.size < 4) {
        report.appendLine("  not enough geometry")
        return report.toString()
    }
    val ordered = if (eastbound && points.first().lon > points.last().lon) points.asReversed() else points
    val engine = DriveEngine(DriveSettings(mode = TravelMode.ROAD))
    engine.updateNetwork(network)
    engine.start()
    val sampled = Geo.resample(ordered, 18.0)
    var blank = 0
    var straight = 0
    val spoken = mutableListOf<String>()
    sampled.forEachIndexed { i, p ->
        val bearing = if (i < sampled.lastIndex) Geo.bearingDeg(p, sampled[i + 1]) else null
        val snap = engine.onLocation(GpsFix(p.lat, p.lon, 12.0, bearing, 4.0, i * 1000L))
        if (snap.nextCallout == null) blank++
        if (snap.straightAhead) straight++
        snap.newCallouts.forEach { spoken += "${it.text} @ ${it.distanceM.toInt()} m" }
    }
    report.appendLine("  samples=${sampled.size} blank=$blank straightMessages=$straight")
    spoken.take(limit).forEach { report.appendLine("  $it") }
    if (spoken.isEmpty()) report.appendLine("  (no spoken bends)")
    val first = engine.let {
        val probe = DriveEngine(DriveSettings(mode = TravelMode.ROAD))
        probe.updateNetwork(network)
        probe.start()
        probe.onLocation(GpsFix(ordered[2].lat, ordered[2].lon, 12.0, Geo.bearingDeg(ordered[2], ordered[3]), 4.0, 1L))
    }
    report.appendLine("  first screen: ${first.nextCallout} / ${first.distanceToNextM?.toInt()} m / ${first.roadName}")
    return report.toString()
}

private fun fetchCached(dir: File, name: String, center: LatLon, radiusM: Int): RoadNetwork {
    val file = File(dir, name)
    if (!file.exists()) {
        println("Fetching OSM around ${center.lat},${center.lon} r=$radiusM")
        var last: Exception? = null
        repeat(4) { attempt ->
            try {
                val net = Overpass.fetchAround(center.lat, center.lon, radiusM)
                file.writeText(serialize(net))
                Thread.sleep(2000)
                return net
            } catch (e: Exception) {
                last = e
                println("Overpass attempt ${attempt + 1} failed: ${e.message}")
                Thread.sleep(4000L * (attempt + 1))
            }
        }
        throw last ?: IllegalStateException("Overpass request failed")
    }
    val text = file.readText()
    return if (text.trimStart().startsWith("{")) Overpass.parse(text) else deserialize(text)
}

private fun simulate(
    network: RoadNetwork,
    library: SavedLibrary,
    mode: TravelMode,
    points: List<LatLon>,
    speedMps: Double,
    follow: SavedTrack? = null,
): List<String> {
    val engine = DriveEngine(DriveSettings(mode = mode, timing = CalloutTiming.STANDARD))
    engine.updateNetwork(network)
    engine.updateLibrary(library)
    if (follow != null) engine.startFollow(follow, reverse = false)
    engine.start()
    val spoken = mutableListOf<String>()
    val step = if (mode == TravelMode.ROAD) 18.0 else 8.0
    val sampled = Geo.resample(points, step)
    sampled.forEachIndexed { i, p ->
        val bearing = if (i < sampled.lastIndex) Geo.bearingDeg(p, sampled[i + 1]) else null
        val snap = engine.onLocation(GpsFix(p.lat, p.lon, speedMps, bearing, 4.0, i * 1000L))
        snap.newCallouts.forEach { c ->
            spoken += "${c.text}  @ ${c.distanceM.toInt()} m"
        }
    }
    return spoken
}

private fun serialize(net: RoadNetwork): String {
    val sb = StringBuilder()
    net.nodes.values.forEach { n ->
        val tags = n.tags.entries.joinToString(";") { "${it.key}=${it.value}" }
        sb.appendLine("N\t${n.id}\t${n.point.lat}\t${n.point.lon}\t$tags")
    }
    net.ways.values.forEach { w ->
        val tags = w.tags.entries.joinToString(";") { "${it.key}=${it.value}" }
        sb.appendLine("W\t${w.id}\t${w.nodeIds.joinToString(",")}\t$tags")
    }
    return sb.toString()
}

private fun deserialize(text: String): RoadNetwork {
    val nodes = mutableMapOf<Long, net.akadventure.bendcast.core.osm.OsmNode>()
    val ways = mutableMapOf<Long, net.akadventure.bendcast.core.osm.OsmWay>()
    text.lineSequence().forEach { line ->
        if (line.isBlank()) return@forEach
        val parts = line.split('\t')
        when (parts[0]) {
            "N" -> {
                val tags = parseTags(parts.getOrElse(4) { "" })
                nodes[parts[1].toLong()] = net.akadventure.bendcast.core.osm.OsmNode(
                    parts[1].toLong(),
                    LatLon(parts[2].toDouble(), parts[3].toDouble()),
                    tags,
                )
            }
            "W" -> {
                val ids = parts[2].split(',').filter { it.isNotBlank() }.map { it.toLong() }
                ways[parts[1].toLong()] = net.akadventure.bendcast.core.osm.OsmWay(parts[1].toLong(), ids, parseTags(parts.getOrElse(3) { "" }))
            }
        }
    }
    return RoadNetwork(ways, nodes)
}

private fun sliceNear(points: List<LatLon>, center: LatLon, lengthM: Double, leadInM: Double = 0.0): List<LatLon> {
    if (points.size < 2) return points
    var startIdx = points.indices.minBy { Geo.distanceM(points[it], center) }
    var back = 0.0
    while (startIdx > 0 && back < leadInM) {
        back += Geo.distanceM(points[startIdx - 1], points[startIdx])
        startIdx--
    }
    val out = mutableListOf(points[startIdx])
    var walked = 0.0
    var i = startIdx
    while (i < points.lastIndex && walked < lengthM) {
        walked += Geo.distanceM(points[i], points[i + 1])
        out += points[i + 1]
        i++
    }
    return out
}

private fun stitchNamedRoad(net: RoadNetwork, name: String): List<LatLon> {
    val pieces = net.ways.values
        .filter { it.name?.contains(name, ignoreCase = true) == true }
        .map { net.polyline(it) }
        .filter { it.size >= 2 }
        .toMutableList()
    if (pieces.isEmpty()) return emptyList()
    val used = BooleanArray(pieces.size)
    var start = pieces.indices.minBy { pieces[it].first().lon }
    val path = pieces[start].toMutableList()
    used[start] = true
    var grew = true
    while (grew) {
        grew = false
        val end = path.last()
        var bestIdx = -1
        var bestRev = false
        var bestDist = 30.0
        for (i in pieces.indices) {
            if (used[i]) continue
            val d0 = Geo.distanceM(end, pieces[i].first())
            val d1 = Geo.distanceM(end, pieces[i].last())
            if (d0 < bestDist) {
                bestDist = d0
                bestIdx = i
                bestRev = false
            }
            if (d1 < bestDist) {
                bestDist = d1
                bestIdx = i
                bestRev = true
            }
        }
        if (bestIdx >= 0) {
            val add = if (bestRev) pieces[bestIdx].asReversed() else pieces[bestIdx]
            path.addAll(add.drop(1))
            used[bestIdx] = true
            grew = true
        }
    }
    return path
}

private fun parseTags(raw: String): Map<String, String> {
    if (raw.isBlank()) return emptyMap()
    return raw.split(';').mapNotNull {
        val idx = it.indexOf('=')
        if (idx <= 0) null else it.substring(0, idx) to it.substring(idx + 1)
    }.toMap()
}
