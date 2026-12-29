package net.akadventure.bendcast.core.route

import net.akadventure.bendcast.core.geo.LatLon
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Reads a destination from a shared Google Maps link or geo URI using the
 * documented query parameters and the plain coordinate patterns those links use.
 * Short links are returned as [DestinationHint.resolveUrl] so the caller can
 * follow the HTTP redirect and parse the expanded URL.
 */
object MapsLink {
    private val shortHosts = setOf("maps.app.goo.gl", "goo.gl", "g.co")
    private val mapsHosts = setOf(
        "maps.google.com",
        "www.google.com",
        "google.com",
        "maps.google.",
    )

    fun parse(raw: String?): DestinationHint? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val url = extractUrl(text) ?: text
        return parseUrl(url) ?: parseBare(text)
    }

    fun parseUrl(raw: String): DestinationHint? {
        val trimmed = raw.trim()
        if (trimmed.startsWith("geo:", ignoreCase = true)) return parseGeo(trimmed)
        if (trimmed.startsWith("google.navigation:", ignoreCase = true)) {
            return parseNavigation(trimmed)
        }
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val host = uri.host?.lowercase().orEmpty()
        if (host in shortHosts || host.endsWith(".app.goo.gl")) {
            return DestinationHint(resolveUrl = trimmed)
        }
        if (!isMapsHost(host) && uri.scheme?.startsWith("http") == true) return null
        if (uri.scheme?.startsWith("http") != true && !trimmed.contains("google.com/maps")) return null

        val params = queryMap(uri.rawQuery)
        coordinate(params["destination"])?.let { return DestinationHint(point = it) }
        coordinate(params["daddr"])?.let { return DestinationHint(point = it) }
        coordinate(params["q"])?.let { return DestinationHint(point = it) }
        coordinate(params["query"])?.let { return DestinationHint(point = it) }
        coordinate(params["ll"])?.let { return DestinationHint(point = it) }
        coordinate(params["sll"])?.let { return DestinationHint(point = it) }

        dataCoordinate(trimmed)?.let { return DestinationHint(point = it) }
        atCoordinate(uri.path.orEmpty())?.let { return DestinationHint(point = it) }
        atCoordinate(trimmed)?.let { return DestinationHint(point = it) }

        val query = listOf("destination", "daddr", "q", "query")
            .mapNotNull { params[it]?.trim()?.takeIf { value -> value.isNotEmpty() } }
            .firstOrNull()
        if (query != null) return DestinationHint(query = query)

        placeQuery(uri.path.orEmpty())?.let { return DestinationHint(query = it) }
        return null
    }

    private fun parseBare(text: String): DestinationHint? {
        coordinate(text)?.let { return DestinationHint(point = it) }
        return null
    }

    private fun parseGeo(raw: String): DestinationHint? {
        val body = raw.substringAfter(':')
        val coordPart = body.substringBefore('?')
        val point = coordinate(coordPart)
        val params = queryMap(body.substringAfter('?', missingDelimiterValue = ""))
        val query = params["q"]?.let { URLDecoder.decode(it, StandardCharsets.UTF_8) }
        val queryPoint = coordinate(query?.substringBefore('(')?.trim())
        return when {
            queryPoint != null -> DestinationHint(point = queryPoint, query = query)
            point != null && (point.lat != 0.0 || point.lon != 0.0) -> DestinationHint(point = point, query = query)
            !query.isNullOrBlank() -> DestinationHint(query = query.substringBefore('(').trim())
            else -> null
        }
    }

    private fun parseNavigation(raw: String): DestinationHint? {
        val params = queryMap(raw.substringAfter('?', missingDelimiterValue = raw.substringAfter(':')))
        val q = params["q"] ?: raw.substringAfter("q=", missingDelimiterValue = "")
        if (q.isBlank()) return null
        val decoded = URLDecoder.decode(q, StandardCharsets.UTF_8)
        coordinate(decoded)?.let { return DestinationHint(point = it) }
        return DestinationHint(query = decoded)
    }

    private fun extractUrl(text: String): String? {
        val match = Regex("""((?:https?://|geo:|google\.navigation:)[^\s]+)""", RegexOption.IGNORE_CASE).find(text)
        return match?.value?.trimEnd('.', ',', ')', ']')
    }

    private fun isMapsHost(host: String): Boolean {
        if (host in mapsHosts) return true
        if (host.startsWith("maps.google.")) return true
        if (host.endsWith(".google.com") && host.startsWith("maps.")) return true
        return host == "www.google.com" || host == "google.com"
    }

    private fun queryMap(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split('&').mapNotNull { part ->
            if (part.isBlank()) return@mapNotNull null
            val key = URLDecoder.decode(part.substringBefore('='), StandardCharsets.UTF_8)
            val value = URLDecoder.decode(part.substringAfter('=', missingDelimiterValue = ""), StandardCharsets.UTF_8)
            key to value
        }.toMap()
    }

    private fun coordinate(raw: String?): LatLon? {
        if (raw.isNullOrBlank()) return null
        val text = raw.trim()
        val match = Regex("""^\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*$""").find(text) ?: return null
        val lat = match.groupValues[1].toDouble()
        val lon = match.groupValues[2].toDouble()
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return LatLon(lat, lon)
    }

    private fun atCoordinate(text: String): LatLon? {
        val match = Regex("""@(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)""").find(text) ?: return null
        val lat = match.groupValues[1].toDouble()
        val lon = match.groupValues[2].toDouble()
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return LatLon(lat, lon)
    }

    private fun dataCoordinate(text: String): LatLon? {
        val match = Regex("""!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)""").find(text) ?: return null
        return LatLon(match.groupValues[1].toDouble(), match.groupValues[2].toDouble())
    }

    private fun placeQuery(path: String): String? {
        val marker = "/maps/place/"
        val idx = path.indexOf(marker)
        if (idx < 0) return null
        val rest = path.substring(idx + marker.length).substringBefore('/')
        if (rest.isBlank() || rest.startsWith("@")) return null
        return URLDecoder.decode(rest.replace('+', ' '), StandardCharsets.UTF_8)
    }
}
