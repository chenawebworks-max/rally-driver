package net.akadventure.bendcast.core

import net.akadventure.bendcast.core.update.UpdateLogic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UpdateLogicTest {
    private val json = """
        {
          "versionCode": 2,
          "versionName": "1.1.0",
          "apkUrl": "https://akadventure.net/apps/bendcast/bendcast-1.1.0.apk",
          "sha256": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
          "notes": "Turn arrows and update checks."
        }
    """.trimIndent()

    @Test
    fun parsesManifestAndDetectsNewerVersion() {
        val manifest = UpdateLogic.parse(json)
        assertEquals(2, manifest.versionCode)
        assertEquals("1.1.0", manifest.versionName)
        assertTrue(UpdateLogic.isNewer(manifest, localVersionCode = 1))
        assertFalse(UpdateLogic.isNewer(manifest, localVersionCode = 2))
        assertFalse(UpdateLogic.isNewer(manifest, localVersionCode = 3))
    }

    @Test
    fun automaticOfferWaitsUntilDriveEnds() {
        val manifest = UpdateLogic.parse(json)
        assertTrue(UpdateLogic.shouldOfferAutomatically(manifest, 1, driveInProgress = false))
        assertFalse(UpdateLogic.shouldOfferAutomatically(manifest, 1, driveInProgress = true))
        assertFalse(UpdateLogic.shouldOfferAutomatically(manifest, 2, driveInProgress = false))
    }

    @Test
    fun rejectsNonHttpsApkUrl() {
        val bad = json.replace("https://", "http://")
        assertFails { UpdateLogic.parse(bad) }
    }

    @Test
    fun verifiesSha256AndPackageName() {
        val bytes = "bendcast".toByteArray()
        val hash = UpdateLogic.sha256Hex(bytes)
        assertTrue(UpdateLogic.sha256Matches(bytes, hash))
        assertFalse(UpdateLogic.sha256Matches(bytes, "0".repeat(64)))
        assertTrue(UpdateLogic.isSameApp("net.akadventure.bendcast"))
        assertFalse(UpdateLogic.isSameApp("com.example.other"))
        assertFalse(UpdateLogic.isSameApp(null))
    }
}
