package net.akadventure.bendcast.core.route

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.akadventure.bendcast.core.geo.Geo
import net.akadventure.bendcast.core.geo.LatLon

object OsrmParser {
    fun parse(jsonText: String, destinationName: String): ActiveRoute {
        val root = Json.parseToJsonElement(jsonText).jsonObject
        val code = root["code"]?.jsonPrimitive?.content
        require(code == "Ok") { "Routing failed: ${code ?: "no route"}" }
        val route = root["routes"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: error("Routing returned no route")
        val coords = route["geometry"]?.jsonObject?.get("coordinates")?.jsonArray
            ?: error("Route geometry missing")
        val points = coords.map { pair ->
            val lon = pair.jsonArray[0].jsonPrimitive.double
            val lat = pair.jsonArray[1].jsonPrimitive.double
            LatLon(lat, lon)
        }
        require(points.size >= 2) { "Route geometry is too short" }
        val steps = route["legs"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("steps")?.jsonArray.orEmpty()
        val maneuvers = mutableListOf<RouteManeuver>()
        steps.forEachIndexed { index, element ->
            val step = element.jsonObject
            val maneuver = step["maneuver"]?.jsonObject ?: return@forEachIndexed
            val type = maneuver.string("type").orEmpty()
            val modifier = maneuver.string("modifier").orEmpty()
            if (!keep(type, modifier)) return@forEachIndexed
            val location = maneuver["location"]?.jsonArray ?: return@forEachIndexed
            val point = LatLon(location[1].jsonPrimitive.double, location[0].jsonPrimitive.double)
            val street = step.string("name")?.trim()?.ifBlank { null }
            val along = distanceAlong(points, point)
            maneuvers += RouteManeuver(
                id = "turn:$index:${"%.4f".format(point.lat)}:${"%.4f".format(point.lon)}",
                point = point,
                distanceAlongM = along,
                direction = directionOf(modifier),
                modifier = modifier.ifBlank { type },
                streetName = street,
                instruction = instruction(type, modifier, street),
                arrive = type == "arrive",
            )
        }
        val dest = points.last()
        return ActiveRoute(
            name = destinationName,
            destination = dest,
            destinationName = destinationName,
            points = points,
            maneuvers = maneuvers,
            source = "osrm",
        )
    }

    private fun keep(type: String, modifier: String): Boolean {
        if (type == "depart" || type == "notification") return false
        if (type == "arrive") return true
        if (type == "continue" && (modifier.isBlank() || modifier == "straight")) return false
        if (type == "new name" && (modifier.isBlank() || modifier == "straight")) return false
        return type in setOf(
            "turn", "end of road", "fork", "merge", "on ramp", "off ramp",
            "roundabout", "rotary", "roundabout turn", "exit roundabout",
            "exit rotary", "continue", "new name",
        ) || modifier.isNotBlank()
    }

    fun instruction(type: String, modifier: String, street: String?): String {
        if (type == "arrive") {
            return if (street.isNullOrBlank()) "Arrive at destination" else "Arrive at $street"
        }
        val turn = when (modifier) {
            "uturn" -> "Make a U-turn"
            "sharp right" -> "Turn sharp right"
            "right" -> "Turn right"
            "slight right" -> "Bear right"
            "sharp left" -> "Turn sharp left"
            "left" -> "Turn left"
            "slight left" -> "Bear left"
            "straight" -> "Continue"
            else -> when (type) {
                "roundabout", "rotary", "roundabout turn" -> "Enter the roundabout"
                "fork" -> "Keep " + (modifier.ifBlank { "ahead" })
                else -> "Continue"
            }
        }
        return if (street.isNullOrBlank()) turn else "$turn onto $street"
    }

    fun directionOf(modifier: String): String = when {
        modifier.contains("left") -> "left"
        modifier.contains("right") || modifier == "uturn" -> "right"
        else -> "straight"
    }

    fun severityOf(modifier: String): Int = when (modifier) {
        "slight left", "slight right" -> 6
        "left", "right" -> 3
        "sharp left", "sharp right" -> 2
        "uturn" -> 1
        else -> 4
    }

    private fun distanceAlong(points: List<LatLon>, point: LatLon): Double {
        var along = 0.0
        var bestAlong = 0.0
        var bestOff = Double.POSITIVE_INFINITY
        for (i in 0 until points.lastIndex) {
            val proj = Geo.projectOnSegment(point, points[i], points[i + 1])
            val seg = Geo.distanceM(points[i], points[i + 1])
            if (proj.distanceM < bestOff) {
                bestOff = proj.distanceM
                bestAlong = along + proj.fraction * seg
            }
            along += seg
        }
        return bestAlong
    }

    private fun JsonObject.string(key: String): String? =
        this[key]?.jsonPrimitive?.content
}
