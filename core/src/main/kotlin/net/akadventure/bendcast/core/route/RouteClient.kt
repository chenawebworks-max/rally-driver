package net.akadventure.bendcast.core.route

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.akadventure.bendcast.core.geo.LatLon
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Free geocoding and driving routes.
 *
 * Nominatim: user-triggered search only, identifying User-Agent, at most one
 * request per second, results cached. No autocomplete.
 * OSRM: FOSSGIS routing.openstreetmap.de, one request per second, with the
 * public OSRM demo as a fallback.
 */
object RouteClient {
    const val USER_AGENT = "RallyDriver/1.2 (net.akadventure.bendcast; personal driving alerts)"
    private const val MIN_INTERVAL_MS = 1_100L
    private val cache = mutableMapOf<String, List<PlaceHit>>()
    private var lastRequestMs = 0L

    @Synchronized
    fun search(query: String): List<PlaceHit> {
        val key = query.trim().lowercase()
        require(key.length >= 2) { "Enter a destination" }
        cache[key]?.let { return it }
        throttle()
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8)
        val url = "https://nominatim.openstreetmap.org/search?q=$encoded&format=json&limit=5&addressdetails=0"
        val body = get(url)
        val hits = parseSearch(body)
        cache[key] = hits
        return hits
    }

    @Synchronized
    fun route(from: LatLon, to: LatLon, destinationName: String): ActiveRoute {
        throttle()
        val path = "${from.lon},${from.lat};${to.lon},${to.lat}?overview=full&geometries=geojson&steps=true"
        val endpoints = listOf(
            "https://routing.openstreetmap.de/routed-car/route/v1/driving/$path",
            "https://router.project-osrm.org/route/v1/driving/$path",
        )
        var last: Exception? = null
        for (endpoint in endpoints) {
            try {
                return OsrmParser.parse(get(endpoint), destinationName)
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IllegalStateException("Routing failed")
    }

    @Synchronized
    fun expandShortLink(url: String): String {
        throttle()
        val conn = open(url, follow = false)
        val code = conn.responseCode
        val location = conn.getHeaderField("Location")
        conn.disconnect()
        if (code in 300..399 && !location.isNullOrBlank()) {
            return if (location.startsWith("http")) location else URI(url).resolve(location).toString()
        }
        // Some short links land on an interstitial page. Follow once and read the final URL.
        val followed = open(url, follow = true)
        val finalUrl = followed.url.toString()
        followed.disconnect()
        return finalUrl
    }

    fun parseSearch(jsonText: String): List<PlaceHit> {
        val root = Json.parseToJsonElement(jsonText)
        val array = root as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val name = obj["display_name"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val lat = obj["lat"]?.jsonPrimitive?.double ?: return@mapNotNull null
            val lon = obj["lon"]?.jsonPrimitive?.double ?: return@mapNotNull null
            PlaceHit(name, LatLon(lat, lon))
        }
    }

    private fun throttle() {
        val wait = MIN_INTERVAL_MS - (System.currentTimeMillis() - lastRequestMs)
        if (wait > 0) Thread.sleep(wait)
        lastRequestMs = System.currentTimeMillis()
    }

    private fun get(url: String): String {
        val conn = open(url, follow = true)
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code !in 200..299) throw IllegalStateException("HTTP $code")
        return text
    }

    private fun open(url: String, follow: Boolean): HttpURLConnection {
        val conn = URI(url).toURL().openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = follow
        conn.connectTimeout = 15_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("User-Agent", USER_AGENT)
        conn.setRequestProperty("Accept", "application/json")
        conn.setRequestProperty("Referer", "https://akadventure.net/apps/bendcast/")
        return conn
    }
}
