package net.akadventure.bendcast

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import net.akadventure.bendcast.audio.CalloutSpeaker
import net.akadventure.bendcast.core.drive.UnitsFormat
import net.akadventure.bendcast.core.gpx.MarkupCodec
import net.akadventure.bendcast.core.model.AudioFocusMode
import net.akadventure.bendcast.core.model.CalloutTiming
import net.akadventure.bendcast.core.model.DriveSettings
import net.akadventure.bendcast.core.model.DriveSnapshot
import net.akadventure.bendcast.core.model.SavedLibrary
import net.akadventure.bendcast.core.model.SeverityStyle
import net.akadventure.bendcast.core.model.TravelMode
import net.akadventure.bendcast.core.model.Units
import net.akadventure.bendcast.drive.DriveBus
import net.akadventure.bendcast.drive.DriveService
import java.io.File

class MainActivity : ComponentActivity() {
    private lateinit var previewSpeaker: CalloutSpeaker
    private var importMessage by mutableStateOf<String?>(null)
    private var libraryTick by mutableStateOf(0)
    private var pendingImport by mutableStateOf<Uri?>(null)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true) startDrive()
    }

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        previewSpeaker = CalloutSpeaker(this)
        previewSpeaker.applySettings((application as BendcastApp).store.loadSettings())
        if (LaunchGate.acknowledged || DriveBus.tracking) {
            if (DriveBus.tracking) LaunchGate.acknowledged = true
            handleIncoming(intent)
        } else {
            pendingImport = incomingUri(intent)
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Color(0xFF101418), primary = Color(0xFFF0B429))) {
                BendcastRoot()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (LaunchGate.acknowledged || DriveBus.tracking) {
            handleIncoming(intent)
        } else {
            pendingImport = incomingUri(intent) ?: pendingImport
        }
    }

    override fun onDestroy() {
        previewSpeaker.shutdown()
        super.onDestroy()
    }

    @Composable
    private fun BendcastRoot() {
        val store = (application as BendcastApp).store
        var tab by remember { mutableStateOf("drive") }
        var settings by remember { mutableStateOf(store.loadSettings()) }
        var library by remember { mutableStateOf(store.loadLibrary()) }
        var snapshot by remember { mutableStateOf(DriveBus.snapshot) }
        var tracking by remember { mutableStateOf(DriveBus.tracking) }
        var updateStatus by remember { mutableStateOf<String?>(null) }
        var pendingUpdate by remember { mutableStateOf<net.akadventure.bendcast.core.update.UpdateManifest?>(null) }
        var voiceTick by remember { mutableStateOf(0) }
        var acknowledged by remember { mutableStateOf(LaunchGate.acknowledged || DriveBus.tracking) }

        if (!acknowledged) {
            AcknowledgmentScreen(
                onContinue = {
                    LaunchGate.acknowledged = true
                    acknowledged = true
                    pendingImport?.let { uri ->
                        pendingImport = null
                        importUri(uri)
                    }
                },
            )
            return
        }

        DisposableEffect(previewSpeaker) {
            previewSpeaker.onReady = {
                val current = store.loadSettings()
                val resolved = previewSpeaker.resolvedSettings()
                if (resolved.ttsEngine != current.ttsEngine || resolved.voiceName != current.voiceName || resolved.speechPitch != current.speechPitch) {
                    settings = resolved
                    store.saveSettings(resolved)
                    reloadService()
                } else {
                    settings = current
                }
                voiceTick++
            }
            onDispose { previewSpeaker.onReady = null }
        }

        DisposableEffect(Unit) {
            val listener: (DriveSnapshot) -> Unit = { snap ->
                snapshot = snap
                tracking = DriveBus.tracking
            }
            DriveBus.listeners += listener
            onDispose { DriveBus.listeners -= listener }
        }

        libraryTick
        library = store.loadLibrary()

        androidx.compose.runtime.LaunchedEffect(Unit) {
            checkForUpdates(manual = false) { status, manifest ->
                updateStatus = status
                pendingUpdate = manifest
            }
        }

        Column(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF101418))
                .padding(16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Rally Driver", color = Color(0xFFF0B429), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text(if (tracking) "LIVE" else "IDLE", color = Color(0xFFF4F1EA), fontSize = 18.sp)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TabButton("Drive", tab == "drive") { tab = "drive" }
                TabButton("Library", tab == "library") { tab = "library" }
                TabButton("Settings", tab == "settings") { tab = "settings" }
            }
            Spacer(Modifier.height(12.dp))
            when (tab) {
                "library" -> LibraryScreen(
                    library = library,
                    message = importMessage,
                    onImport = { importLauncher.launch(arrayOf("*/*")) },
                    onFollow = { id, reverse ->
                        ensureTrackingThen {
                            startService(
                                Intent(this@MainActivity, DriveService::class.java)
                                    .setAction(DriveService.ACTION_FOLLOW)
                                    .putExtra(DriveService.EXTRA_TRACK_ID, id)
                                    .putExtra(DriveService.EXTRA_REVERSE, reverse),
                            )
                            tab = "drive"
                        }
                    },
                    onExport = { track -> exportTrack(track.id) },
                    onDelete = { id ->
                        store.deleteTrack(id)
                        libraryTick++
                        reloadService()
                    },
                    onDeleteWaypoint = { id ->
                        store.deleteWaypoint(id)
                        libraryTick++
                        reloadService()
                    },
                )
                "settings" -> SettingsScreen(
                    settings = settings,
                    engines = previewSpeaker.engines(),
                    voices = previewSpeaker.voiceChoices(),
                    downloadable = previewSpeaker.downloadableVoices(),
                    currentVoiceLabel = previewSpeaker.currentVoiceLabel(),
                    voicesReady = voiceTick > 0 || previewSpeaker.voiceChoices().isNotEmpty(),
                    versionName = packageManager.getPackageInfo(packageName, 0).versionName ?: "1.1.3",
                    updateStatus = updateStatus,
                    onChange = {
                        settings = it
                        store.saveSettings(it)
                        previewSpeaker.applySettings(it)
                        reloadService()
                    },
                    onOpenTtsSettings = { startActivity(previewSpeaker.ttsSettingsIntent()) },
                    onInstallVoiceData = { startActivity(previewSpeaker.installVoiceDataIntent()) },
                    onPreview = { previewSpeaker.preview() },
                    onCheckUpdates = {
                        checkForUpdates(manual = true) { status, manifest ->
                            updateStatus = status
                            pendingUpdate = manifest
                        }
                    },
                    onInstallUpdate = { pendingUpdate?.let { installUpdate(it) { msg -> updateStatus = msg } } },
                    updateReady = pendingUpdate != null && !tracking,
                )
                else -> DriveScreen(
                    snapshot = snapshot,
                    settings = settings,
                    tracking = tracking,
                    onMode = {
                        settings = settings.copy(mode = it)
                        store.saveSettings(settings)
                        reloadService()
                    },
                    onStartStop = {
                        if (tracking) stopDrive() else requestAndStart()
                    },
                    onRecordStart = {
                        startService(Intent(this@MainActivity, DriveService::class.java).setAction(DriveService.ACTION_RECORD_START))
                    },
                    onRecordStop = { name ->
                        startService(
                            Intent(this@MainActivity, DriveService::class.java)
                                .setAction(DriveService.ACTION_RECORD_STOP)
                                .putExtra(DriveService.EXTRA_NAME, name),
                        )
                        libraryTick++
                    },
                )
            }
        }
    }

    private fun checkForUpdates(
        manual: Boolean,
        onResult: (String?, net.akadventure.bendcast.core.update.UpdateManifest?) -> Unit,
    ) {
        Thread {
            val result = runCatching {
                val installer = net.akadventure.bendcast.update.UpdateInstaller(this)
                val manifest = installer.fetchManifest()
                val info = packageManager.getPackageInfo(packageName, 0)
                val local = if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else info.versionCode
                manifest to local
            }
            runOnUiThread {
                result.fold(
                    onSuccess = { (manifest, local) ->
                        val newer = net.akadventure.bendcast.core.update.UpdateLogic.isNewer(manifest, local)
                        when {
                            !newer -> onResult(if (manual) "Rally Driver is up to date." else null, null)
                            DriveBus.tracking -> onResult("Update ${manifest.versionName} is available after this drive.", manifest)
                            else -> onResult("Update ${manifest.versionName} is available. ${manifest.notes}".trim(), manifest)
                        }
                    },
                    onFailure = {
                        onResult(if (manual) "Could not check for updates." else null, null)
                    },
                )
            }
        }.start()
    }

    private fun installUpdate(
        manifest: net.akadventure.bendcast.core.update.UpdateManifest,
        onStatus: (String) -> Unit,
    ) {
        if (DriveBus.tracking) {
            onStatus("Stop the drive before installing an update.")
            return
        }
        val installer = net.akadventure.bendcast.update.UpdateInstaller(this)
        if (!installer.canInstall()) {
            onStatus("Allow Rally Driver to install updates, then tap Install update again.")
            startActivity(installer.unknownSourcesIntent())
            return
        }
        onStatus("Downloading update…")
        Thread {
            val result = runCatching { installer.downloadAndVerify(manifest) }
            runOnUiThread {
                result.fold(
                    onSuccess = { apk ->
                        onStatus("Opening the installer…")
                        startActivity(installer.installIntent(apk))
                    },
                    onFailure = { onStatus(it.message ?: "Update failed.") },
                )
            }
        }.start()
    }

    private fun requestAndStart() {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
        val notify = if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
        } else PackageManager.PERMISSION_GRANTED
        if (fine == PackageManager.PERMISSION_GRANTED && notify == PackageManager.PERMISSION_GRANTED) {
            startDrive()
        } else {
            val needed = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) needed += Manifest.permission.POST_NOTIFICATIONS
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun ensureTrackingThen(block: () -> Unit) {
        if (!DriveBus.tracking) requestAndStart()
        block()
    }

    private fun startDrive() {
        ContextCompat.startForegroundService(this, Intent(this, DriveService::class.java))
    }

    private fun stopDrive() {
        startService(Intent(this, DriveService::class.java).setAction(DriveService.ACTION_STOP))
    }

    private fun reloadService() {
        if (DriveBus.tracking) {
            startService(Intent(this, DriveService::class.java).setAction(DriveService.ACTION_RELOAD))
        }
    }

    private fun handleIncoming(intent: Intent?) {
        val uri = incomingUri(intent) ?: return
        importUri(uri)
    }

    private fun incomingUri(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            }
            else -> null
        }
    }

    private fun importUri(uri: Uri) {
        val name = displayName(uri) ?: uri.lastPathSegment ?: "import.gpx"
        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
        val looksUseful = name.lowercase().let { it.endsWith(".gpx") || it.endsWith(".kml") || it.endsWith(".kmz") } ||
            bytes.decodeToString().take(200).contains("<gpx", ignoreCase = true) ||
            bytes.decodeToString().take(200).contains("<kml", ignoreCase = true) ||
            (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte())
        if (!looksUseful) {
            importMessage = "That file is not a GPX, KML, or KMZ track."
            return
        }
        val result = runCatching { MarkupCodec.importBytes(name, bytes) }.getOrElse {
            importMessage = "Could not read that file."
            return
        }
        (application as BendcastApp).store.addImport(result.tracks, result.waypoints)
        libraryTick++
        reloadService()
        importMessage = "Imported ${result.tracks.size} tracks and ${result.waypoints.size} waypoints" +
            if (result.ignoredPolygons > 0) ". Skipped ${result.ignoredPolygons} shapes." else "."
    }

    private fun displayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getString(0)
        }
        return null
    }

    private fun exportTrack(id: String) {
        val track = (application as BendcastApp).store.loadLibrary().tracks.firstOrNull { it.id == id } ?: return
        val dir = File(cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, track.name.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".gpx")
        file.writeText(MarkupCodec.exportGpx(track))
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/gpx+xml"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Export GPX"))
    }
}

internal object LaunchGate {
    @Volatile
    var acknowledged: Boolean = false
}

@Composable
internal fun AcknowledgmentScreen(onContinue: () -> Unit) {
    var agreed by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF101418))
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Rally Driver", color = Color(0xFFF0B429), fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(20.dp))
        Text(
            "This app gives spoken road and trail cues. You remain responsible for driving.",
            color = Color(0xFFF4F1EA),
            fontSize = 18.sp,
        )
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = agreed, onCheckedChange = { agreed = it })
            Text("I agree to obey all traffic laws.", color = Color(0xFFF4F1EA), fontSize = 18.sp)
        }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = onContinue,
            enabled = agreed,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFFF0B429),
                contentColor = Color(0xFF101418),
                disabledContainerColor = Color(0xFF3A4148),
                disabledContentColor = Color(0xFF9AA3AD),
            ),
        ) {
            Text("Continue", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun TabButton(label: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF0B429), contentColor = Color(0xFF101418))) {
            Text(label)
        }
    } else {
        OutlinedButton(onClick = onClick) { Text(label, color = Color(0xFFF4F1EA)) }
    }
}

@Composable
internal fun DriveScreen(
    snapshot: DriveSnapshot?,
    settings: DriveSettings,
    tracking: Boolean,
    onMode: (TravelMode) -> Unit,
    onStartStop: () -> Unit,
    onRecordStart: () -> Unit,
    onRecordStop: (String) -> Unit,
) {
    var recording by remember { mutableStateOf(false) }
    var rideName by remember { mutableStateOf("Evening ride") }
    val next = snapshot?.nextCallout ?: if (tracking) "Listening" else "Ready"
    val distance = snapshot?.distanceToNextM?.let { UnitsFormat.distance(it, settings.units) } ?: "—"
    val speed = UnitsFormat.speed(snapshot?.speedMps ?: 0.0, settings.units)
    val limit = UnitsFormat.speedLimit(snapshot?.speedLimitKph, settings.units)
    val noTrail = snapshot?.noKnownTrail == true

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = settings.mode == TravelMode.ROAD, onClick = { onMode(TravelMode.ROAD) }, label = { Text("Road") })
            FilterChip(selected = settings.mode == TravelMode.TRAIL, onClick = { onMode(TravelMode.TRAIL) }, label = { Text("Trail") })
        }
        Spacer(Modifier.height(16.dp))
        if (!noTrail) {
            net.akadventure.bendcast.ui.CueGlyph(
                kind = snapshot?.nextKind,
                direction = snapshot?.nextDirection,
                severity = snapshot?.nextSeverity,
                followingDirection = snapshot?.followingDirection,
                followingSeverity = snapshot?.followingSeverity,
            )
            Spacer(Modifier.height(8.dp))
        }
        Text(
            if (noTrail) "No known trail" else next,
            color = if (noTrail) Color(0xFFFF6B4A) else Color(0xFFF4F1EA),
            fontSize = 40.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 44.sp,
        )
        Text(if (noTrail) "Mapped trails, saved rides, and imports only" else distance, color = Color(0xFFF0B429), fontSize = 32.sp)
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("SPEED", color = Color(0xFF9AA3AD), fontSize = 14.sp)
                Text(speed, color = Color(0xFFF4F1EA), fontSize = 36.sp, fontWeight = FontWeight.Bold)
            }
            Column {
                Text("LIMIT", color = Color(0xFF9AA3AD), fontSize = 14.sp)
                Text(limit, color = Color(0xFFF4F1EA), fontSize = 36.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(snapshot?.status ?: "Start to follow GPS", color = Color(0xFFD5Dbe3), fontSize = 18.sp)
        snapshot?.followingName?.let { Text("Track: $it", color = Color(0xFFD5Dbe3), fontSize = 16.sp) }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = onStartStop,
            modifier = Modifier.fillMaxWidth().height(72.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (tracking) Color(0xFFFF6B4A) else Color(0xFFF0B429),
                contentColor = Color(0xFF101418),
            ),
        ) {
            Text(if (tracking) "STOP" else "START", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(12.dp))
        if (tracking) {
            if (recording) {
                androidx.compose.material3.OutlinedTextField(
                    value = rideName,
                    onValueChange = { rideName = it },
                    label = { Text("Ride name") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
            }
            OutlinedButton(
                onClick = {
                    if (recording) {
                        onRecordStop(rideName.ifBlank { "Ride" })
                        recording = false
                    } else {
                        onRecordStart()
                        recording = true
                    }
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                Text(if (recording) "Save ride" else "Record ride", color = Color(0xFFF4F1EA), fontSize = 20.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Map data © OpenStreetMap contributors", color = Color(0xFF9AA3AD), fontSize = 13.sp)
    }
}

@Composable
internal fun LibraryScreen(
    library: SavedLibrary,
    message: String?,
    onImport: () -> Unit,
    onFollow: (String, Boolean) -> Unit,
    onExport: (net.akadventure.bendcast.core.model.SavedTrack) -> Unit,
    onDelete: (String) -> Unit,
    onDeleteWaypoint: (String) -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Button(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text("Import GPX, KML, or KMZ") }
        Spacer(Modifier.height(8.dp))
        Text(
            "From onX Offroad, open My Content, tap Select, choose tracks and waypoints, then Export. onX saves a GPX. Open that file with Rally Driver, or import it here. The onX web map can export GPX or KML. Shapes are skipped.",
            color = Color(0xFFD5Dbe3),
            fontSize = 15.sp,
        )
        message?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = Color(0xFFF0B429))
        }
        Spacer(Modifier.height(12.dp))
        Text("Tracks", color = Color(0xFFF4F1EA), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        if (library.tracks.isEmpty()) Text("No saved tracks yet.", color = Color(0xFF9AA3AD))
        library.tracks.forEach { track ->
            Spacer(Modifier.height(8.dp))
            Text("${track.name} · ${track.kind.name.lowercase()} · ${track.points.size} pts", color = Color(0xFFF4F1EA), fontSize = 18.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { onFollow(track.id, false) }) { Text("Follow") }
                TextButton(onClick = { onFollow(track.id, true) }) { Text("Reverse") }
                TextButton(onClick = { onExport(track) }) { Text("Export") }
                TextButton(onClick = { onDelete(track.id) }) { Text("Delete") }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Waypoints", color = Color(0xFFF4F1EA), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        if (library.waypoints.isEmpty()) Text("No waypoints yet.", color = Color(0xFF9AA3AD))
        library.waypoints.forEach { w ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(w.name, color = Color(0xFFF4F1EA), fontSize = 18.sp)
                TextButton(onClick = { onDeleteWaypoint(w.id) }) { Text("Delete") }
            }
        }
    }
}

@Composable
internal fun SettingsScreen(
    settings: DriveSettings,
    engines: List<net.akadventure.bendcast.audio.EngineOption>,
    voices: List<net.akadventure.bendcast.core.voice.VoiceChoice>,
    downloadable: List<net.akadventure.bendcast.core.voice.VoiceChoice>,
    currentVoiceLabel: String,
    voicesReady: Boolean,
    versionName: String,
    updateStatus: String?,
    onChange: (DriveSettings) -> Unit,
    onPreview: () -> Unit,
    onOpenTtsSettings: () -> Unit,
    onInstallVoiceData: () -> Unit,
    onCheckUpdates: () -> Unit,
    onInstallUpdate: () -> Unit,
    updateReady: Boolean,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text("Updates", color = Color(0xFFF4F1EA), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("Version $versionName", color = Color(0xFFD5Dbe3), fontSize = 18.sp)
        updateStatus?.let { Text(it, color = Color(0xFFF0B429), fontSize = 16.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onCheckUpdates) { Text("Check for updates") }
            if (updateReady) {
                Button(onClick = onInstallUpdate) { Text("Install update") }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Voice", color = Color(0xFFF4F1EA), fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(currentVoiceLabel, color = Color(0xFFD5Dbe3))
        Text("Speech engine", color = Color(0xFFF4F1EA), fontSize = 18.sp)
        engines.forEach { engine ->
            val selected = settings.ttsEngine == engine.packageName ||
                (settings.ttsEngine.isNullOrBlank() && engine.packageName == net.akadventure.bendcast.core.voice.VoiceCatalog.GOOGLE_ENGINE)
            TextButton(onClick = {
                onChange(settings.copy(ttsEngine = engine.packageName, voiceName = null, speechPitch = 1.0f))
            }) {
                Text(if (selected) "• ${engine.label}" else engine.label, color = Color(0xFFF4F1EA))
            }
        }
        if (!voicesReady) {
            Text("Loading voices…", color = Color(0xFF9AA3AD))
        }
        voices.forEach { choice ->
            val selected = net.akadventure.bendcast.core.voice.VoiceCatalog.matchesChoice(choice, settings.voiceName, settings.speechPitch)
            TextButton(onClick = {
                onChange(settings.copy(voiceName = choice.voiceName, speechPitch = choice.pitch))
            }) {
                Text(if (selected) "• ${choice.label}" else choice.label, color = Color(0xFFF4F1EA))
            }
        }
        if (downloadable.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("American voices to download", color = Color(0xFFF4F1EA), fontSize = 18.sp)
            downloadable.forEach { choice ->
                Text(choice.label, color = Color(0xFFD5Dbe3), fontSize = 16.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onPreview) { Text("Preview voice") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onOpenTtsSettings) { Text("Text-to-speech settings", color = Color(0xFFF4F1EA)) }
            OutlinedButton(onClick = onInstallVoiceData) { Text("Install voice data", color = Color(0xFFF4F1EA)) }
        }
        Spacer(Modifier.height(8.dp))
        Text("Speech rate", color = Color(0xFFF4F1EA))
        Slider(value = settings.speechRate, onValueChange = { onChange(settings.copy(speechRate = it)) }, valueRange = 0.6f..1.6f)
        Text("Volume", color = Color(0xFFF4F1EA))
        Slider(value = settings.speechVolume, onValueChange = { onChange(settings.copy(speechVolume = it)) }, valueRange = 0.2f..1f)
        Spacer(Modifier.height(8.dp))
        Text("Units", color = Color(0xFFF4F1EA), fontSize = 20.sp)
        Row {
            FilterChip(selected = settings.units == Units.IMPERIAL, onClick = { onChange(settings.copy(units = Units.IMPERIAL)) }, label = { Text("Miles") })
            FilterChip(selected = settings.units == Units.METRIC, onClick = { onChange(settings.copy(units = Units.METRIC)) }, label = { Text("Metric") })
        }
        Text("Corner words", color = Color(0xFFF4F1EA), fontSize = 20.sp)
        Row {
            FilterChip(selected = settings.severityStyle == SeverityStyle.WORDS, onClick = { onChange(settings.copy(severityStyle = SeverityStyle.WORDS)) }, label = { Text("Words") })
            FilterChip(selected = settings.severityStyle == SeverityStyle.RALLY, onClick = { onChange(settings.copy(severityStyle = SeverityStyle.RALLY)) }, label = { Text("1–6") })
        }
        Text("Timing", color = Color(0xFFF4F1EA), fontSize = 20.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CalloutTiming.entries.forEach { timing ->
                FilterChip(selected = settings.timing == timing, onClick = { onChange(settings.copy(timing = timing)) }, label = { Text(timing.name.lowercase()) })
            }
        }
        Text("Music", color = Color(0xFFF4F1EA), fontSize = 20.sp)
        Row {
            FilterChip(selected = settings.audioFocus == AudioFocusMode.PAUSE, onClick = { onChange(settings.copy(audioFocus = AudioFocusMode.PAUSE)) }, label = { Text("Pause") })
            FilterChip(selected = settings.audioFocus == AudioFocusMode.DUCK, onClick = { onChange(settings.copy(audioFocus = AudioFocusMode.DUCK)) }, label = { Text("Duck") })
        }
        Toggle("Corners", settings.alerts.corners) { onChange(settings.copy(alerts = settings.alerts.copy(corners = it))) }
        Toggle("Surface changes", settings.alerts.surfaces) { onChange(settings.copy(alerts = settings.alerts.copy(surfaces = it))) }
        Toggle("Speed bumps", settings.alerts.bumps) { onChange(settings.copy(alerts = settings.alerts.copy(bumps = it))) }
        Toggle("Speed cameras", settings.alerts.cameras) { onChange(settings.copy(alerts = settings.alerts.copy(cameras = it))) }
        Toggle("GPS signal", settings.alerts.gps) { onChange(settings.copy(alerts = settings.alerts.copy(gps = it))) }
        Toggle("Waypoints", settings.alerts.waypoints) { onChange(settings.copy(alerts = settings.alerts.copy(waypoints = it))) }
        Spacer(Modifier.height(12.dp))
        Text("Map data © OpenStreetMap contributors", color = Color(0xFF9AA3AD))
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Color(0xFFF4F1EA), fontSize = 18.sp)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
