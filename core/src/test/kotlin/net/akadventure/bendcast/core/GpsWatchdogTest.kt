package net.akadventure.bendcast.core

import net.akadventure.bendcast.core.drive.GpsWatchdog
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GpsWatchdogTest {
    @Test
    fun startupAndNormalFixGapsAreNotLosses() {
        val watch = GpsWatchdog(sustainedLossMs = 20_000L, stableRecoveryMs = 12_000L)
        assertFalse(watch.shouldAnnounceLost(30_000L))
        watch.onFix(1_000L)
        assertFalse(watch.shouldAnnounceLost(9_000L))
        assertFalse(watch.shouldAnnounceLost(20_000L))
        watch.onFix(20_500L)
        assertFalse(watch.shouldAnnounceLost(28_000L))
    }

    @Test
    fun sustainedLossAnnouncesOnceUntilGpsStaysBack() {
        val watch = GpsWatchdog(sustainedLossMs = 20_000L, stableRecoveryMs = 12_000L)
        watch.onFix(1_000L)
        assertTrue(watch.shouldAnnounceLost(21_000L))
        watch.markLostAnnounced()
        assertFalse(watch.shouldAnnounceLost(40_000L))

        watch.onFix(41_000L)
        watch.onFix(45_000L)
        assertFalse(watch.shouldAnnounceLost(70_000L))

        var t = 46_000L
        while (t <= 58_000L) {
            watch.onFix(t)
            t += 1_000L
        }
        assertTrue(watch.shouldAnnounceLost(78_000L))
    }
}
