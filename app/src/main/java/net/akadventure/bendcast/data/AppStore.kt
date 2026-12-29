package net.akadventure.bendcast.data

import android.content.Context
import net.akadventure.bendcast.core.geo.LatLon
import net.akadventure.bendcast.core.gpx.MarkupCodec
import net.akadventure.bendcast.core.model.AlertToggles
import net.akadventure.bendcast.core.model.AudioFocusMode
import net.akadventure.bendcast.core.model.CalloutTiming
import net.akadventure.bendcast.core.model.DriveSettings
import net.akadventure.bendcast.core.model.SavedLibrary
import net.akadventure.bendcast.core.model.SavedTrack
import net.akadventure.bendcast.core.model.SavedWaypoint
import net.akadventure.bendcast.core.model.SeverityStyle
import net.akadventure.bendcast.core.model.TrackKind
import net.akadventure.bendcast.core.model.TravelMode
import net.akadventure.bendcast.core.model.Units
import net.akadventure.bendcast.core.osm.Overpass
import net.akadventure.bendcast.core.osm.RoadNetwork
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class AppStore(context: Context) {
    private val prefs = context.getSharedPreferences("bendcast", Context.MODE_PRIVATE)
    private val root = File(context.filesDir, "library").apply { mkdirs() }
    private val cacheDir = File(context.filesDir, "osm-cache").apply { mkdirs() }
    private val libraryFile = File(root, "library.json")

    @Synchronized
    fun loadSettings(): DriveSettings {
        val migrated = net.akadventure.bendcast.core.voice.VoiceCatalog.migrateVoice(
            engineKeyPresent = prefs.contains("ttsEngine"),
            storedEngine = prefs.getString("ttsEngine", null),
            storedVoice = prefs.getString("voice", null),
        )
        return DriveSettings(
            mode = enumValue(prefs.getString("mode", TravelMode.ROAD.name), TravelMode.ROAD),
            units = enumValue(prefs.getString("units", Units.IMPERIAL.name), Units.IMPERIAL),
            severityStyle = enumValue(prefs.getString("severity", SeverityStyle.WORDS.name), SeverityStyle.WORDS),
            timing = enumValue(prefs.getString("timing", CalloutTiming.STANDARD.name), CalloutTiming.STANDARD),
            alerts = AlertToggles(
                corners = prefs.getBoolean("alert_corners", true),
                turns = prefs.getBoolean("alert_turns", true),
                surfaces = prefs.getBoolean("alert_surfaces", true),
                bumps = prefs.getBoolean("alert_bumps", true),
                cameras = prefs.getBoolean("alert_cameras", true),
                gps = prefs.getBoolean("alert_gps", true),
                waypoints = prefs.getBoolean("alert_waypoints", true),
            ),
            audioFocus = enumValue(prefs.getString("audio", AudioFocusMode.PAUSE.name), AudioFocusMode.PAUSE),
            speechRate = prefs.getFloat("rate", 1.0f),
            speechVolume = prefs.getFloat("volume", 1.0f),
            speechPitch = prefs.getFloat("pitch", 1.0f),
            voiceName = migrated.second,
            ttsEngine = migrated.first,
        )
    }

    @Synchronized
    fun saveSettings(settings: DriveSettings) {
        prefs.edit()
            .putString("mode", settings.mode.name)
            .putString("units", settings.units.name)
            .putString("severity", settings.severityStyle.name)
            .putString("timing", settings.timing.name)
            .putBoolean("alert_corners", settings.alerts.corners)
            .putBoolean("alert_turns", settings.alerts.turns)
            .putBoolean("alert_surfaces", settings.alerts.surfaces)
            .putBoolean("alert_bumps", settings.alerts.bumps)
            .putBoolean("alert_cameras", settings.alerts.cameras)
            .putBoolean("alert_gps", settings.alerts.gps)
            .putBoolean("alert_waypoints", settings.alerts.waypoints)
            .putString("audio", settings.audioFocus.name)
            .putFloat("rate", settings.speechRate)
            .putFloat("volume", settings.speechVolume)
            .putFloat("pitch", settings.speechPitch)
            .putString("voice", settings.voiceName)
            .putString("ttsEngine", settings.ttsEngine ?: "")
            .apply()
    }

    @Synchronized
    fun loadLibrary(): SavedLibrary {
        if (!libraryFile.exists()) return SavedLibrary()
        val rootJson = JSONObject(libraryFile.readText())
        val tracks = rootJson.optJSONArray("tracks").orEmpty().map { obj ->
            SavedTrack(
                id = obj.getString("id"),
                name = obj.getString("name"),
                kind = TrackKind.valueOf(obj.getString("kind")),
                points = obj.getJSONArray("points").points(),
                sourceFile = obj.optString("source").ifBlank { null },
            )
        }
        val waypoints = rootJson.optJSONArray("waypoints").orEmpty().map { obj ->
            SavedWaypoint(
                id = obj.getString("id"),
                name = obj.getString("name"),
                point = LatLon(obj.getDouble("lat"), obj.getDouble("lon")),
            )
        }
        return SavedLibrary(tracks, waypoints)
    }

    @Synchronized
    fun saveLibrary(library: SavedLibrary) {
        val rootJson = JSONObject()
        val tracks = JSONArray()
        library.tracks.forEach { track ->
            tracks.put(
                JSONObject()
                    .put("id", track.id)
                    .put("name", track.name)
                    .put("kind", track.kind.name)
                    .put("source", track.sourceFile ?: "")
                    .put("points", JSONArray().also { arr ->
                        track.points.forEach { p ->
                            arr.put(JSONObject().put("lat", p.lat).put("lon", p.lon))
                        }
                    }),
            )
        }
        val waypoints = JSONArray()
        library.waypoints.forEach { w ->
            waypoints.put(
                JSONObject().put("id", w.id).put("name", w.name).put("lat", w.point.lat).put("lon", w.point.lon),
            )
        }
        rootJson.put("tracks", tracks)
        rootJson.put("waypoints", waypoints)
        libraryFile.writeText(rootJson.toString())
    }

    @Synchronized
    fun addImport(tracks: List<SavedTrack>, waypoints: List<SavedWaypoint>): SavedLibrary {
        val current = loadLibrary()
        val next = SavedLibrary(current.tracks + tracks, current.waypoints + waypoints)
        saveLibrary(next)
        return next
    }

    @Synchronized
    fun saveRecording(name: String, points: List<LatLon>): SavedTrack {
        val track = SavedTrack(UUID.randomUUID().toString(), name, TrackKind.RECORDED, points)
        val current = loadLibrary()
        saveLibrary(current.copy(tracks = current.tracks + track))
        return track
    }

    @Synchronized
    fun deleteTrack(id: String) {
        val current = loadLibrary()
        saveLibrary(current.copy(tracks = current.tracks.filterNot { it.id == id }))
    }

    @Synchronized
    fun deleteWaypoint(id: String) {
        val current = loadLibrary()
        saveLibrary(current.copy(waypoints = current.waypoints.filterNot { it.id == id }))
    }

    fun cachedNetwork(lat: Double, lon: Double, radiusM: Int): RoadNetwork? {
        val key = tileKey(lat, lon)
        val file = File(cacheDir, "$key.json")
        if (!file.exists()) return null
        val ageMs = System.currentTimeMillis() - file.lastModified()
        if (ageMs > 14L * 24 * 60 * 60 * 1000) return null
        return runCatching { Overpass.parse(file.readText()) }.getOrNull()
    }

    fun fetchAndCache(lat: Double, lon: Double, radiusM: Int): RoadNetwork {
        cachedNetwork(lat, lon, radiusM)?.let { return it }
        val query = Overpass.queryAround(lat, lon, radiusM)
        val json = postOverpass(query)
        val key = tileKey(lat, lon)
        File(cacheDir, "$key.json").writeText(json)
        return Overpass.parse(json)
    }

    fun nearbyCached(lat: Double, lon: Double): RoadNetwork {
        var merged = RoadNetwork()
        cacheDir.listFiles()?.forEach { file ->
            if (file.extension == "json") {
                runCatching { merged = merged.merge(Overpass.parse(file.readText())) }
            }
        }
        return merged
    }

    private fun postOverpass(query: String): String {
        val endpoints = listOf(
            "https://overpass.kumi.systems/api/interpreter",
            "https://overpass.private.coffee/api/interpreter",
            "https://overpass-api.de/api/interpreter",
        )
        var last: Exception? = null
        for (endpoint in endpoints) {
            try {
                val conn = java.net.URI(endpoint).toURL().openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 20_000
                conn.readTimeout = 40_000
                conn.doOutput = true
                conn.setRequestProperty("User-Agent", Overpass.USER_AGENT)
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                val payload = "data=" + java.net.URLEncoder.encode(query, "UTF-8")
                conn.outputStream.use { it.write(payload.toByteArray()) }
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                conn.disconnect()
                if (code in 200..299) return text
                last = IllegalStateException("Overpass HTTP $code")
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IllegalStateException("Map download failed")
    }

    fun setDriveActive(active: Boolean) {
        prefs.edit().putBoolean("drive_active", active).apply()
    }

    fun driveActive(): Boolean = prefs.getBoolean("drive_active", false)

    private fun tileKey(lat: Double, lon: Double): String {
        val tLat = kotlin.math.floor(lat / 0.03) * 0.03
        val tLon = kotlin.math.floor(lon / 0.05) * 0.05
        return "t_${"%.2f".format(tLat)}_${"%.2f".format(tLon)}"
    }

    private inline fun <reified T : Enum<T>> enumValue(raw: String?, fallback: T): T {
        return runCatching { java.lang.Enum.valueOf(T::class.java, raw ?: fallback.name) }.getOrDefault(fallback)
    }
}

private fun JSONArray?.orEmpty(): List<JSONObject> {
    if (this == null) return emptyList()
    return (0 until length()).map { getJSONObject(it) }
}

private fun JSONArray.points(): List<LatLon> {
    return (0 until length()).map { i ->
        val o = getJSONObject(i)
        LatLon(o.getDouble("lat"), o.getDouble("lon"))
    }
}
