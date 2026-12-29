package net.akadventure.bendcast.core.osm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import net.akadventure.bendcast.core.geo.LatLon
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object Overpass {
    const val USER_AGENT = "Bendcast/1.0 (Android; net.akadventure.bendcast; personal driving alerts)"
    private val endpoints = listOf(
        "https://overpass.kumi.systems/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
        "https://overpass-api.de/api/interpreter",
    )

    fun queryAround(lat: Double, lon: Double, radiusM: Int): String {
        return """
            [out:json][timeout:25];
            (
              way(around:$radiusM,$lat,$lon)[highway];
              node(around:$radiusM,$lat,$lon)[highway=speed_camera];
              node(around:$radiusM,$lat,$lon)[traffic_calming];
              node(around:$radiusM,$lat,$lon)[highway=speed_bump];
            );
            out body;
            >;
            out skel qt;
        """.trimIndent()
    }

    fun fetchAround(lat: Double, lon: Double, radiusM: Int): RoadNetwork {
        val query = queryAround(lat, lon, radiusM)
        var lastError: Exception? = null
        for (endpoint in endpoints) {
            try {
                val body = post(endpoint, query)
                return parse(body)
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("Overpass request failed")
    }

    fun parse(jsonText: String): RoadNetwork {
        val root = Json.parseToJsonElement(jsonText).jsonObject
        val elements = root["elements"]?.jsonArray ?: return RoadNetwork()
        val nodes = mutableMapOf<Long, OsmNode>()
        val ways = mutableMapOf<Long, OsmWay>()
        for (el in elements) {
            val obj = el.jsonObject
            when (obj.string("type")) {
                "node" -> {
                    val id = obj.long("id")
                    val lat = obj.double("lat")
                    val lon = obj.double("lon")
                    nodes[id] = OsmNode(id, LatLon(lat, lon), obj.tags())
                }
                "way" -> {
                    val id = obj.long("id")
                    val nodeIds = obj["nodes"]?.jsonArray?.map { it.jsonPrimitive.long } ?: emptyList()
                    ways[id] = OsmWay(id, nodeIds, obj.tags())
                }
            }
        }
        return RoadNetwork(ways, nodes)
    }

    private fun post(endpoint: String, query: String): String {
        val url = URI(endpoint).toURL()
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 40_000
            doOutput = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        }
        val payload = "data=" + URLEncoder.encode(query, StandardCharsets.UTF_8)
        conn.outputStream.use { it.write(payload.toByteArray(StandardCharsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code !in 200..299) {
            throw IllegalStateException("Overpass HTTP $code")
        }
        return text
    }

    private fun JsonObject.string(key: String): String? =
        this[key]?.jsonPrimitive?.content

    private fun JsonObject.long(key: String): Long =
        this[key]!!.jsonPrimitive.long

    private fun JsonObject.double(key: String): Double =
        this[key]!!.jsonPrimitive.double

    private fun JsonObject.tags(): Map<String, String> {
        val tags = this["tags"]?.jsonObject ?: return emptyMap()
        return tags.mapValues { it.value.jsonPrimitive.content }
    }
}
