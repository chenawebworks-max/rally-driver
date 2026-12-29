package net.akadventure.bendcast.core.model

import net.akadventure.bendcast.core.geo.LatLon

enum class TravelMode { ROAD, TRAIL }

enum class Units { IMPERIAL, METRIC }

enum class SeverityStyle { WORDS, RALLY }

enum class CalloutTiming { EARLY, STANDARD, LATE }

enum class AudioFocusMode { PAUSE, DUCK }

enum class TrackKind { IMPORTED, RECORDED }

data class GpsFix(
    val lat: Double,
    val lon: Double,
    val speedMps: Double,
    val bearingDeg: Double?,
    val accuracyM: Double?,
    val timeMs: Long,
) {
    val point: LatLon get() = LatLon(lat, lon)
}

data class SavedWaypoint(
    val id: String,
    val name: String,
    val point: LatLon,
)

data class SavedTrack(
    val id: String,
    val name: String,
    val kind: TrackKind,
    val points: List<LatLon>,
    val sourceFile: String? = null,
)

data class SavedLibrary(
    val tracks: List<SavedTrack> = emptyList(),
    val waypoints: List<SavedWaypoint> = emptyList(),
)

data class AlertToggles(
    val corners: Boolean = true,
    val turns: Boolean = true,
    val surfaces: Boolean = true,
    val bumps: Boolean = true,
    val cameras: Boolean = true,
    val gps: Boolean = true,
    val waypoints: Boolean = true,
)

data class DriveSettings(
    val mode: TravelMode = TravelMode.ROAD,
    val units: Units = Units.IMPERIAL,
    val severityStyle: SeverityStyle = SeverityStyle.WORDS,
    val timing: CalloutTiming = CalloutTiming.STANDARD,
    val alerts: AlertToggles = AlertToggles(),
    val audioFocus: AudioFocusMode = AudioFocusMode.PAUSE,
    val speechRate: Float = 1.0f,
    val speechVolume: Float = 1.0f,
    val speechPitch: Float = 1.0f,
    val voiceName: String? = null,
    val ttsEngine: String? = null,
)

enum class CalloutKind {
    CORNER, TURN, ARRIVE, SURFACE, BUMP, CAMERA, GPS_LOST, WAYPOINT
}

enum class MapLoadState { IDLE, LOADING, READY, FAILED }

data class SpokenCallout(
    val id: String,
    val kind: CalloutKind,
    val text: String,
    val distanceM: Double,
    val staleAfterM: Double = 12.0,
)

data class DriveSnapshot(
    val tracking: Boolean,
    val mode: TravelMode,
    val matched: Boolean,
    val noKnownTrail: Boolean,
    val followingName: String?,
    val nextCallout: String?,
    val distanceToNextM: Double?,
    val speedMps: Double,
    val speedLimitKph: Double?,
    val status: String,
    val roadName: String?,
    val newCallouts: List<SpokenCallout>,
    val gpsLost: Boolean,
    val nextKind: CalloutKind? = null,
    val nextDirection: String? = null,
    val nextSeverity: Int? = null,
    val followingDirection: String? = null,
    val followingSeverity: Int? = null,
    val nextStreet: String? = null,
    val routeName: String? = null,
    val offRoute: Boolean = false,
    val straightAhead: Boolean = false,
    val mapState: MapLoadState = MapLoadState.IDLE,
    val roadCount: Int = 0,
    val lastError: String? = null,
)
