package com.jason.homehub.band

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BandRadioPowerPolicyTest {

    @Test
    fun quietSleepModeAndRawBinCadenceAdaptToScreenOffDuration() {
        val base = 1_700_000_000_000L
        // Screen ON -> active 20m cadence
        assertFalse(BandRadioPowerPolicy.isQuietSleepMode(isScreenOn = true, screenOffSinceMs = 0L, nowMs = base))
        assertEquals(
            BandRadioPowerPolicy.RAW_BIN_ACTIVE_INTERVAL_MS,
            BandRadioPowerPolicy.nextRawBinDelayMs(isScreenOn = true, screenOffSinceMs = 0L, nowMs = base),
        )

        // Screen OFF for 10m -> still active 20m cadence
        assertFalse(BandRadioPowerPolicy.isQuietSleepMode(isScreenOn = false, screenOffSinceMs = base, nowMs = base + 10 * 60_000L))
        assertEquals(
            BandRadioPowerPolicy.RAW_BIN_ACTIVE_INTERVAL_MS,
            BandRadioPowerPolicy.nextRawBinDelayMs(isScreenOn = false, screenOffSinceMs = base, nowMs = base + 10 * 60_000L),
        )

        // Screen OFF for 30m -> quiet 45m cadence
        assertTrue(BandRadioPowerPolicy.isQuietSleepMode(isScreenOn = false, screenOffSinceMs = base, nowMs = base + 30 * 60_000L))
        assertEquals(
            BandRadioPowerPolicy.RAW_BIN_QUIET_INTERVAL_MS,
            BandRadioPowerPolicy.nextRawBinDelayMs(isScreenOn = false, screenOffSinceMs = base, nowMs = base + 30 * 60_000L),
        )
    }

    @Test
    fun heartbeatSkipsBatteryPollUntilFallbackThreshold() {
        val t0 = 1_700_000_000_000L
        // Never polled -> poll immediately
        assertTrue(BandRadioPowerPolicy.shouldPollBatteryInHeartbeat(0L, isQuiet = false, nowMs = t0))
        // 3m, 15m, 29m after last poll -> ZERO BT Classic wakeup in heartbeat!
        assertFalse(BandRadioPowerPolicy.shouldPollBatteryInHeartbeat(t0, isQuiet = false, nowMs = t0 + 3 * 60_000L))
        assertFalse(BandRadioPowerPolicy.shouldPollBatteryInHeartbeat(t0, isQuiet = false, nowMs = t0 + 29 * 60_000L))
        // 30m active -> fallback triggers
        assertTrue(BandRadioPowerPolicy.shouldPollBatteryInHeartbeat(t0, isQuiet = false, nowMs = t0 + 30 * 60_000L))
        // Quiet sleep mode holds off until 60m
        assertFalse(BandRadioPowerPolicy.shouldPollBatteryInHeartbeat(t0, isQuiet = true, nowMs = t0 + 45 * 60_000L))
        assertTrue(BandRadioPowerPolicy.shouldPollBatteryInHeartbeat(t0, isQuiet = true, nowMs = t0 + 60 * 60_000L))
    }

    @Test
    fun piggybackBatteryAndFetchPastThrottlingWorkCleanly() {
        val t0 = 1_700_000_000_000L
        assertFalse(BandRadioPowerPolicy.shouldPiggybackBatteryOnRawSync(t0, manual = false, nowMs = t0 + 5 * 60_000L))
        assertTrue(BandRadioPowerPolicy.shouldPiggybackBatteryOnRawSync(t0, manual = true, nowMs = t0 + 5 * 60_000L))
        assertTrue(BandRadioPowerPolicy.shouldPiggybackBatteryOnRawSync(t0, manual = false, nowMs = t0 + 20 * 60_000L))

        // Routine 20m poll skips FETCH_PAST within 3 hours on same calendar day
        assertFalse(
            BandRadioPowerPolicy.shouldIncludePastFiles(
                lastPastScanAtMs = t0,
                lastPastScanDayKey = "2026-12-17",
                currentDayKey = "2026-12-17",
                forceIncludePast = false,
                nowMs = t0 + 20 * 60_000L,
            ),
        )
        // Day rollover -> include FETCH_PAST immediately
        assertTrue(
            BandRadioPowerPolicy.shouldIncludePastFiles(
                lastPastScanAtMs = t0,
                lastPastScanDayKey = "2026-12-17",
                currentDayKey = "2026-12-18",
                forceIncludePast = false,
                nowMs = t0 + 20 * 60_000L,
            ),
        )
        // After 3h -> include FETCH_PAST
        assertTrue(
            BandRadioPowerPolicy.shouldIncludePastFiles(
                lastPastScanAtMs = t0,
                lastPastScanDayKey = "2026-12-17",
                currentDayKey = "2026-12-17",
                forceIncludePast = false,
                nowMs = t0 + 3 * 60 * 60_000L,
            ),
        )
    }

    @Test
    fun wakeCatchupSyncFiresOnlyAfterSustainedSleepAndStaleSync() {
        val t0 = 1_700_000_000_000L
        // Short 10m screen-off -> no catch-up needed
        assertFalse(BandRadioPowerPolicy.shouldTriggerWakeCatchupSync(10 * 60_000L, t0 - 30 * 60_000L, t0))
        // 60m screen-off, but synced 5m ago -> no catch-up needed
        assertFalse(BandRadioPowerPolicy.shouldTriggerWakeCatchupSync(60 * 60_000L, t0 - 5 * 60_000L, t0))
        // 60m screen-off and last sync 25m ago -> trigger immediate catch-up!
        assertTrue(BandRadioPowerPolicy.shouldTriggerWakeCatchupSync(60 * 60_000L, t0 - 25 * 60_000L, t0))
    }
}
