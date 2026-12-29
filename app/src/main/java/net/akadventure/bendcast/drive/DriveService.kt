package net.akadventure.bendcast.drive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import net.akadventure.bendcast.BendcastApp
import net.akadventure.bendcast.MainActivity
import net.akadventure.bendcast.R
import net.akadventure.bendcast.audio.CalloutSpeaker
import net.akadventure.bendcast.core.drive.DriveEngine
import net.akadventure.bendcast.core.geo.LatLon
import net.akadventure.bendcast.core.model.DriveSnapshot
import net.akadventure.bendcast.core.model.GpsFix
import net.akadventure.bendcast.core.model.MapLoadState
import net.akadventure.bendcast.core.model.TravelMode
import net.akadventure.bendcast.core.record.TrackSmoother
import net.akadventure.bendcast.core.route.ActiveRoute
import net.akadventure.bendcast.core.route.RouteClient
import java.util.concurrent.Executors

class DriveService : Service(), LocationListener {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var engine: DriveEngine
    private lateinit var speaker: CalloutSpeaker
    private lateinit var locations: LocationManager
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastFetchMs = 0L
    private var lastFixMs = 0L
    private val gpsWatchdog = net.akadventure.bendcast.core.drive.GpsWatchdog()
    private var recording = false
    private val recorded = mutableListOf<GpsFix>()
    private var lastNetworkLat = Double.NaN
    private var lastNetworkLon = Double.NaN
    private var trackingActive = false
    private var mapState = MapLoadState.IDLE
    private var mapError: String? = null
    private var roadCount = 0
    private var lastCallout: String? = null
    private var rerouting = false
    private var lastRerouteMs = 0L
    private var lastFix: GpsFix? = null

    private val gpsWatch = object : Runnable {
        override fun run() {
            if (!trackingActive) return
            val now = System.currentTimeMillis()
            if (gpsWatchdog.shouldAnnounceLost(now)) {
                gpsWatchdog.markLostAnnounced()
                publish(engine.onGpsLost())
            } else {
                DriveBus.diagnostics = diagnosticsNow()
            }
            main.postDelayed(this, 2_000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val store = (application as BendcastApp).store
        engine = DriveEngine(store.loadSettings())
        engine.updateLibrary(store.loadLibrary())
        speaker = CalloutSpeaker(this)
        speaker.onReady = {
            val resolved = speaker.resolvedSettings()
            store.saveSettings(resolved)
            speaker.applySettings(resolved)
        }
        speaker.applySettings(store.loadSettings())
        locations = getSystemService(LOCATION_SERVICE) as LocationManager
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                endDrive()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RECORD_START -> if (trackingActive) recording = true
            ACTION_RECORD_STOP -> {
                recording = false
                val name = intent.getStringExtra(EXTRA_NAME)?.ifBlank { null } ?: "Ride"
                val points = TrackSmoother.cleanFixes(recorded.toList())
                recorded.clear()
                if (points.size >= 2) {
                    (application as BendcastApp).store.saveRecording(name, points)
                    engine.updateLibrary((application as BendcastApp).store.loadLibrary())
                }
            }
            ACTION_FOLLOW -> {
                if (!trackingActive) startTracking()
                val id = intent.getStringExtra(EXTRA_TRACK_ID)
                val reverse = intent.getBooleanExtra(EXTRA_REVERSE, false)
                val track = (application as BendcastApp).store.loadLibrary().tracks.firstOrNull { it.id == id }
                if (track != null) engine.startFollow(track, reverse) else engine.clearFollow()
            }
            ACTION_CLEAR_FOLLOW -> engine.clearFollow()
            ACTION_SET_ROUTE -> {
                if (!trackingActive) startTracking()
                DriveBus.pendingRoute?.let { engine.setRoute(it) }
                DriveBus.pendingRoute = null
                DriveBus.routeMessage = engine.activeRoute()?.let { "Route to ${it.destinationName}" }
            }
            ACTION_CLEAR_ROUTE -> {
                engine.clearRoute()
                rerouting = false
                DriveBus.routeMessage = null
                val fix = lastFix
                if (trackingActive && fix != null) publish(decorate(engine.onLocation(fix)))
            }
            ACTION_RETRY_MAP -> {
                lastFetchMs = 0L
                lastNetworkLat = Double.NaN
                val fix = lastFix
                if (fix != null) maybeFetch(fix.lat, fix.lon)
            }
            ACTION_RELOAD -> {
                val store = (application as BendcastApp).store
                engine.updateSettings(store.loadSettings())
                engine.updateLibrary(store.loadLibrary())
                speaker.applySettings(store.loadSettings())
            }
            else -> {
                val store = (application as BendcastApp).store
                if (intent == null && !store.driveActive()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startTracking()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        endDrive()
        speaker.shutdown()
        io.shutdownNow()
        super.onDestroy()
    }

    override fun onLocationChanged(location: Location) {
        if (!trackingActive) return
        lastFixMs = System.currentTimeMillis()
        gpsWatchdog.onFix(lastFixMs)
        val speed = if (location.hasSpeed()) location.speed.toDouble() else 0.0
        val bearing = if (location.hasBearing()) location.bearing.toDouble() else null
        val accuracy = if (location.hasAccuracy()) location.accuracy.toDouble() else null
        val fix = GpsFix(location.latitude, location.longitude, speed, bearing, accuracy, location.time)
        lastFix = fix
        DriveBus.lastFix = fix
        if (recording) recorded += fix
        maybeFetch(location.latitude, location.longitude)
        val snap = decorate(engine.onLocation(fix))
        if (snap.newCallouts.isNotEmpty()) lastCallout = snap.newCallouts.last().text
        speaker.enqueue(snap.newCallouts)
        publish(snap)
        maybeReroute(fix, snap)
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) {
        // A provider toggle is not itself a sustained loss. The watchdog decides.
    }

    private fun startTracking() {
        val notification = notification("Rally Driver is watching the road ahead")
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIF_ID, notification)
        }
        val store = (application as BendcastApp).store
        store.setDriveActive(true)
        engine.updateSettings(store.loadSettings())
        engine.updateLibrary(store.loadLibrary())
        engine.start()
        trackingActive = true
        acquireWakeLock()
        lastFixMs = 0L
        gpsWatchdog.reset()
        mapState = MapLoadState.LOADING
        try {
            locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, this, Looper.getMainLooper())
        } catch (_: SecurityException) {
            publish(
                DriveSnapshot(
                    tracking = true,
                    mode = TravelMode.ROAD,
                    matched = false,
                    noKnownTrail = false,
                    followingName = null,
                    nextCallout = "Location permission needed",
                    distanceToNextM = null,
                    speedMps = 0.0,
                    speedLimitKph = null,
                    status = "Location permission needed",
                    roadName = null,
                    newCallouts = emptyList(),
                    gpsLost = false,
                ),
            )
        }
        main.removeCallbacks(gpsWatch)
        main.postDelayed(gpsWatch, 2_000)
        DriveBus.tracking = true
        publish(
            DriveSnapshot(
                tracking = true,
                mode = store.loadSettings().mode,
                matched = false,
                noKnownTrail = false,
                followingName = null,
                nextCallout = "Waiting for GPS",
                distanceToNextM = null,
                speedMps = 0.0,
                speedLimitKph = null,
                status = "Waiting for GPS",
                roadName = null,
                newCallouts = emptyList(),
                gpsLost = false,
                mapState = MapLoadState.LOADING,
            ),
        )
    }

    private fun endDrive() {
        trackingActive = false
        recording = false
        rerouting = false
        main.removeCallbacks(gpsWatch)
        runCatching { locations.removeUpdates(this) }
        engine.stop()
        gpsWatchdog.reset()
        speaker.stopNow()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        (application as BendcastApp).store.setDriveActive(false)
        DriveBus.tracking = false
        DriveBus.lastFix = null
        DriveBus.routeMessage = null
        DriveBus.pendingRoute = null
        val idle = DriveSnapshot(
            tracking = false,
            mode = TravelMode.ROAD,
            matched = false,
            noKnownTrail = false,
            followingName = null,
            nextCallout = null,
            distanceToNextM = null,
            speedMps = 0.0,
            speedLimitKph = null,
            status = "Stopped",
            roadName = null,
            newCallouts = emptyList(),
            gpsLost = false,
            mapState = MapLoadState.IDLE,
        )
        DriveBus.snapshot = idle
        DriveBus.listeners.toList().forEach { it(idle) }
        DriveBus.diagnostics = diagnosticsNow()
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(NOTIF_ID)
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun maybeFetch(lat: Double, lon: Double) {
        val store = (application as BendcastApp).store
        val moved = if (lastNetworkLat.isNaN()) 9999.0 else {
            net.akadventure.bendcast.core.geo.Geo.distanceM(LatLon(lastNetworkLat, lastNetworkLon), LatLon(lat, lon))
        }
        val cached = store.nearbyCached(lat, lon)
        if (cached.ways.isNotEmpty()) {
            engine.updateNetwork(cached)
            roadCount = cached.ways.size
            if (mapState != MapLoadState.FAILED) mapState = MapLoadState.READY
        } else if (mapState != MapLoadState.FAILED) {
            mapState = MapLoadState.LOADING
        }
        if (moved < 700 && System.currentTimeMillis() - lastFetchMs < 20_000) return
        if (System.currentTimeMillis() - lastFetchMs < 8_000) return
        lastFetchMs = System.currentTimeMillis()
        lastNetworkLat = lat
        lastNetworkLon = lon
        if (cached.ways.isEmpty()) mapState = MapLoadState.LOADING
        io.execute {
            val radius = if (store.loadSettings().mode == TravelMode.TRAIL) 900 else 1200
            val result = runCatching { store.fetchAndCache(lat, lon, radius) }
            val merged = store.nearbyCached(lat, lon)
            main.post {
                if (!trackingActive) return@post
                result.fold(
                    onSuccess = {
                        engine.updateNetwork(if (merged.ways.isNotEmpty()) merged else it)
                        roadCount = if (merged.ways.isNotEmpty()) merged.ways.size else it.ways.size
                        mapState = if (roadCount > 0) MapLoadState.READY else MapLoadState.FAILED
                        mapError = if (roadCount > 0) null else "Map download returned no roads"
                    },
                    onFailure = {
                        if (merged.ways.isNotEmpty()) {
                            engine.updateNetwork(merged)
                            roadCount = merged.ways.size
                            mapState = MapLoadState.READY
                            mapError = "Map refresh failed; using saved roads"
                        } else {
                            mapState = MapLoadState.FAILED
                            mapError = it.message ?: "Map download failed"
                            roadCount = 0
                        }
                    },
                )
                DriveBus.diagnostics = diagnosticsNow()
            }
        }
    }

    private fun maybeReroute(fix: GpsFix, snap: DriveSnapshot) {
        if (!snap.offRoute || !engine.wantsReroute() || rerouting) return
        val route = engine.activeRoute() ?: return
        if (route.source != "osrm") return
        val now = System.currentTimeMillis()
        if (now - lastRerouteMs < 8_000) return
        rerouting = true
        lastRerouteMs = now
        DriveBus.routeMessage = "Off route, finding a new route"
        io.execute {
            val result = runCatching {
                RouteClient.route(LatLon(fix.lat, fix.lon), route.destination, route.destinationName)
            }
            main.post {
                rerouting = false
                if (!trackingActive) return@post
                result.fold(
                    onSuccess = {
                        engine.setRoute(it)
                        DriveBus.routeMessage = "Route to ${it.destinationName}"
                        mapError = null
                    },
                    onFailure = {
                        DriveBus.routeMessage = "Could not reroute"
                        mapError = it.message ?: "Reroute failed"
                    },
                )
            }
        }
    }

    private fun decorate(snap: DriveSnapshot): DriveSnapshot {
        val callout = when {
            mapState == MapLoadState.LOADING && !snap.matched && snap.tracking -> "Loading map data"
            mapState == MapLoadState.FAILED && !snap.matched && snap.tracking -> "Map data failed"
            else -> snap.nextCallout
        }
        val status = when {
            mapState == MapLoadState.LOADING && !snap.matched -> "Loading map data"
            mapState == MapLoadState.FAILED && !snap.matched -> mapError ?: "Map data failed"
            mapState == MapLoadState.FAILED && mapError != null -> "${snap.status}. $mapError"
            else -> snap.status
        }
        return snap.copy(
            nextCallout = callout,
            status = status,
            mapState = mapState,
            roadCount = roadCount,
            lastError = mapError,
            routeName = engine.activeRoute()?.name ?: snap.routeName,
        )
    }

    private fun publish(snap: DriveSnapshot) {
        if (!trackingActive && snap.tracking) return
        DriveBus.snapshot = snap
        DriveBus.diagnostics = diagnosticsNow()
        DriveBus.listeners.toList().forEach { it(snap) }
        if (!trackingActive) return
        val text = snap.nextCallout ?: snap.status
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIF_ID, notification(text))
    }

    private fun diagnosticsNow(): DriveDiagnostics {
        val age = if (lastFixMs == 0L) null else System.currentTimeMillis() - lastFixMs
        return DriveDiagnostics(
            fixAgeMs = age,
            roadName = DriveBus.snapshot?.roadName,
            roadCount = roadCount,
            lastCallout = lastCallout,
            lastError = mapError ?: DriveBus.routeMessage,
            matched = DriveBus.snapshot?.matched == true,
            mapState = mapState,
        )
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, DriveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Rally Driver")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, "Stop", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun createChannel() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Driving alerts", NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bendcast:drive").also {
            it.setReferenceCounted(false)
            it.acquire(6 * 60 * 60 * 1000L)
        }
    }

    companion object {
        const val ACTION_STOP = "net.akadventure.bendcast.STOP"
        const val ACTION_RECORD_START = "net.akadventure.bendcast.RECORD_START"
        const val ACTION_RECORD_STOP = "net.akadventure.bendcast.RECORD_STOP"
        const val ACTION_FOLLOW = "net.akadventure.bendcast.FOLLOW"
        const val ACTION_CLEAR_FOLLOW = "net.akadventure.bendcast.CLEAR_FOLLOW"
        const val ACTION_SET_ROUTE = "net.akadventure.bendcast.SET_ROUTE"
        const val ACTION_CLEAR_ROUTE = "net.akadventure.bendcast.CLEAR_ROUTE"
        const val ACTION_RETRY_MAP = "net.akadventure.bendcast.RETRY_MAP"
        const val ACTION_RELOAD = "net.akadventure.bendcast.RELOAD"
        const val EXTRA_NAME = "name"
        const val EXTRA_TRACK_ID = "trackId"
        const val EXTRA_REVERSE = "reverse"
        private const val CHANNEL = "drive"
        private const val NOTIF_ID = 41
    }
}

data class DriveDiagnostics(
    val fixAgeMs: Long?,
    val roadName: String?,
    val roadCount: Int,
    val lastCallout: String?,
    val lastError: String?,
    val matched: Boolean,
    val mapState: MapLoadState,
)

object DriveBus {
    @Volatile var tracking: Boolean = false
    @Volatile var snapshot: DriveSnapshot? = null
    @Volatile var lastFix: GpsFix? = null
    @Volatile var pendingRoute: ActiveRoute? = null
    @Volatile var routeMessage: String? = null
    @Volatile var diagnostics: DriveDiagnostics? = null
    val listeners = mutableListOf<(DriveSnapshot) -> Unit>()
}
