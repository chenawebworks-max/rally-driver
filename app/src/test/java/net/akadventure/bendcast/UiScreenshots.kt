package net.akadventure.bendcast

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import net.akadventure.bendcast.core.model.DriveSettings
import net.akadventure.bendcast.core.model.DriveSnapshot
import net.akadventure.bendcast.core.model.SavedLibrary
import net.akadventure.bendcast.core.model.SavedTrack
import net.akadventure.bendcast.core.model.SavedWaypoint
import net.akadventure.bendcast.core.model.TrackKind
import net.akadventure.bendcast.core.model.TravelMode
import net.akadventure.bendcast.core.geo.LatLon
import org.junit.Rule
import org.junit.Test

class UiScreenshots {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5,
        theme = "android:Theme.Material.NoActionBar",
    )

    @Test
    fun driveScreen() {
        paparazzi.snapshot(name = "drive") {
            Frame {
                DriveScreen(
                    snapshot = DriveSnapshot(
                        tracking = true,
                        mode = TravelMode.ROAD,
                        matched = true,
                        noKnownTrail = false,
                        followingName = null,
                        nextCallout = "Turn right onto Lathrop Street",
                        distanceToNextM = 143.0,
                        speedMps = 9.4,
                        speedLimitKph = 30.0 * 1.609344,
                        status = "Route to Van Horn Road",
                        roadName = "30th Avenue",
                        newCallouts = emptyList(),
                        gpsLost = false,
                        nextKind = net.akadventure.bendcast.core.model.CalloutKind.TURN,
                        nextDirection = "right",
                        nextSeverity = 3,
                        nextStreet = "Lathrop Street",
                        routeName = "Van Horn Road",
                    ),
                    settings = DriveSettings(),
                    tracking = true,
                    onMode = {},
                    onStartStop = {},
                    onRecordStart = {},
                    onRecordStop = {},
                )
            }
        }
    }

    @Test
    fun straightScreen() {
        paparazzi.snapshot(name = "straight") {
            Frame {
                DriveScreen(
                    snapshot = DriveSnapshot(
                        tracking = true,
                        mode = TravelMode.ROAD,
                        matched = true,
                        noKnownTrail = false,
                        followingName = null,
                        nextCallout = "Road ahead is straight",
                        distanceToNextM = 700.0,
                        speedMps = 9.4,
                        speedLimitKph = 30.0 * 1.609344,
                        status = "30th Avenue",
                        roadName = "30th Avenue",
                        newCallouts = emptyList(),
                        gpsLost = false,
                        straightAhead = true,
                    ),
                    settings = DriveSettings(),
                    tracking = true,
                    onMode = {},
                    onStartStop = {},
                    onRecordStart = {},
                    onRecordStop = {},
                )
            }
        }
    }

    @Test
    fun arrowSet() {
        paparazzi.snapshot(name = "arrows") {
            Frame {
                net.akadventure.bendcast.ui.ArrowSetPreview()
            }
        }
    }

    @Test
    fun libraryScreen() {
        paparazzi.snapshot(name = "library") {
            Frame {
                LibraryScreen(
                    library = SavedLibrary(
                        tracks = listOf(
                            SavedTrack(
                                id = "1",
                                name = "Jeff Studdert loop",
                                kind = TrackKind.IMPORTED,
                                points = listOf(LatLon(64.86, -147.82), LatLon(64.87, -147.81)),
                            ),
                        ),
                        waypoints = listOf(SavedWaypoint("w", "Trailhead", LatLon(64.86, -147.82))),
                    ),
                    message = "Imported 2 tracks and 1 waypoint.",
                    onImport = {},
                    onFollow = { _, _ -> },
                    onExport = {},
                    onDelete = {},
                    onDeleteWaypoint = {},
                )
            }
        }
    }
}

@Composable
private fun Frame(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(background = Color(0xFF101418), primary = Color(0xFFF0B429))) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF101418))
                .padding(16.dp),
        ) {
            Text("Rally Driver", color = Color(0xFFF0B429), fontSize = 28.sp, fontWeight = FontWeight.Bold)
            content()
        }
    }
}
