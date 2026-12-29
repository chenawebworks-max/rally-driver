package net.akadventure.bendcast.core.drive

/**
 * Decides when a GPS outage is real enough to announce.
 * Startup acquisition and ordinary gaps between fixes are not losses.
 * After a lost announcement, flapping fixes do not announce again until
 * GPS has stayed available for [stableRecoveryMs].
 */
class GpsWatchdog(
    private val sustainedLossMs: Long = 20_000L,
    private val stableRecoveryMs: Long = 12_000L,
) {
    private var hadFix = false
    private var lastFixMs = 0L
    private var lostAnnounced = false
    private var recoveryStartedMs = 0L

    fun onFix(nowMs: Long) {
        val previousFixMs = lastFixMs
        hadFix = true
        lastFixMs = nowMs
        if (!lostAnnounced) return
        val gap = if (previousFixMs == 0L) 0L else nowMs - previousFixMs
        if (recoveryStartedMs == 0L || gap > 5_000L) {
            recoveryStartedMs = nowMs
            return
        }
        if (nowMs - recoveryStartedMs >= stableRecoveryMs) {
            lostAnnounced = false
            recoveryStartedMs = 0L
        }
    }

    fun shouldAnnounceLost(nowMs: Long): Boolean {
        if (!hadFix || lostAnnounced) return false
        return nowMs - lastFixMs >= sustainedLossMs
    }

    fun markLostAnnounced() {
        lostAnnounced = true
        recoveryStartedMs = 0L
    }

    fun reset() {
        hadFix = false
        lastFixMs = 0L
        lostAnnounced = false
        recoveryStartedMs = 0L
    }
}
