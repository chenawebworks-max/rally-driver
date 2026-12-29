package net.akadventure.bendcast.core.osm

import net.akadventure.bendcast.core.geo.LatLon
import net.akadventure.bendcast.core.model.TravelMode

data class OsmNode(
    val id: Long,
    val point: LatLon,
    val tags: Map<String, String> = emptyMap(),
)

data class OsmWay(
    val id: Long,
    val nodeIds: List<Long>,
    val tags: Map<String, String>,
) {
    val highway: String? get() = tags["highway"]
    val name: String? get() = tags["name"]
    val ref: String? get() = tags["ref"]
    val surface: String? get() = tags["surface"]
    val maxspeed: String? get() = tags["maxspeed"]
}

data class RoadNetwork(
    val ways: Map<Long, OsmWay> = emptyMap(),
    val nodes: Map<Long, OsmNode> = emptyMap(),
) {
    fun point(nodeId: Long): LatLon? = nodes[nodeId]?.point

    fun polyline(way: OsmWay): List<LatLon> = way.nodeIds.mapNotNull { point(it) }

    fun waysFor(mode: TravelMode): List<OsmWay> = ways.values.filter { way ->
        val hw = way.highway ?: return@filter false
        when (mode) {
            TravelMode.ROAD -> HighwayClass.isRoad(hw)
            TravelMode.TRAIL -> HighwayClass.isTrail(hw)
        }
    }

    fun merge(other: RoadNetwork): RoadNetwork {
        return RoadNetwork(
            ways = ways + other.ways,
            nodes = nodes + other.nodes,
        )
    }
}

object HighwayClass {
    private val road = setOf(
        "motorway", "motorway_link", "trunk", "trunk_link",
        "primary", "primary_link", "secondary", "secondary_link",
        "tertiary", "tertiary_link", "unclassified", "residential",
        "living_street", "service", "road",
    )
    private val trail = setOf(
        "track", "path", "bridleway", "cycleway", "footway",
    )

    fun isRoad(highway: String): Boolean = highway in road
    fun isTrail(highway: String): Boolean = highway in trail

    fun rank(highway: String?): Int = when (highway) {
        "motorway" -> 9
        "trunk" -> 8
        "primary" -> 7
        "secondary" -> 6
        "tertiary" -> 5
        "unclassified", "residential" -> 4
        "service", "road", "living_street" -> 3
        "track" -> 2
        "path", "cycleway", "bridleway", "footway" -> 1
        else -> 0
    }
}

object SurfaceClass {
    private val paved = setOf(
        "paved", "asphalt", "concrete", "concrete:lanes", "concrete:plates",
        "paving_stones", "sett", "cobblestone", "metal", "wood", "chipseal",
    )
    private val unpaved = setOf(
        "unpaved", "gravel", "fine_gravel", "dirt", "earth", "ground",
        "sand", "mud", "grass", "compacted", "pebblestone", "rock", "snow",
    )

    fun label(surface: String?): String? {
        if (surface.isNullOrBlank()) return null
        val s = surface.lowercase()
        return when {
            s in paved || s.startsWith("concrete") -> "pavement"
            s == "gravel" || s == "fine_gravel" || s == "pebblestone" -> "gravel"
            s in unpaved -> "unpaved"
            else -> s.replace('_', ' ')
        }
    }

    fun family(surface: String?): String? {
        val label = label(surface) ?: return null
        return if (label == "pavement") "paved" else "unpaved"
    }
}

object SpeedLimit {
    fun parseKph(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        val text = raw.trim().lowercase()
        if (text == "none" || text == "signals" || text == "walk") return null
        val mph = text.endsWith("mph")
        val number = text.replace("mph", "").replace("km/h", "").replace("kph", "").trim()
            .toDoubleOrNull() ?: return null
        // Keep the posted value exact so 55 mph does not become 54 after display rounding.
        return if (mph) number * 1.609344 else number
    }
}
