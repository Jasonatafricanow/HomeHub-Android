package com.jason.homehub.band

/**
 * Pure-JVM BT Classic radio & battery power-saving scheduler for [BandBridgeService].
 *
 * Design goals (verified against 2026-12-17 battery forensics):
 * - Decouple 3-minute HTTP NAS heartbeats from BT Classic `fetchBattery()` RPCs so the band stays
 *   in low-power BR/EDR Sniff Subrating (~90% fewer standalone radio wakeups).
 * - Piggyback battery reads onto the end of `raw-bin` sync bursts while the radio is already awake.
 * - Stretch routine `raw-bin` cadence from 20m -> 45m during sustained phone screen-off periods
 *   (e.g. sleep) and trigger an immediate wake catch-up sync once the user turns the screen back on.
 * - Restrict expensive `FETCH_PAST` scans to initial connect, calendar day rollover, manual/workout
 *   triggers, or once every 3 hours.
 */
object BandRadioPowerPolicy {
    const val HEARTBEAT_INTERVAL_MS: Long = 3L * 60_000L
    const val RAW_BIN_ACTIVE_INTERVAL_MS: Long = 20L * 60_000L
    const val RAW_BIN_QUIET_INTERVAL_MS: Long = 45L * 60_000L
    const val SCREEN_OFF_QUIET_THRESHOLD_MS: Long = 25L * 60_000L
    const val WAKE_SYNC_MIN_SCREEN_OFF_MS: Long = 45L * 60_000L
    const val WAKE_SYNC_MIN_SINCE_SYNC_MS: Long = 15L * 60_000L
    const val FETCH_PAST_INTERVAL_MS: Long = 3L * 60L * 60_000L
    const val BATTERY_PIGGYBACK_MIN_INTERVAL_MS: Long = 15L * 60_000L
    const val BATTERY_FALLBACK_ACTIVE_MS: Long = 30L * 60_000L
    const val BATTERY_FALLBACK_QUIET_MS: Long = 60L * 60_000L

    fun isQuietSleepMode(isScreenOn: Boolean, screenOffSinceMs: Long, nowMs: Long): Boolean {
        if (isScreenOn || screenOffSinceMs <= 0L) return false
        return (nowMs - screenOffSinceMs) >= SCREEN_OFF_QUIET_THRESHOLD_MS
    }

    fun nextRawBinDelayMs(isScreenOn: Boolean, screenOffSinceMs: Long, nowMs: Long): Long {
        return if (isQuietSleepMode(isScreenOn, screenOffSinceMs, nowMs)) {
            RAW_BIN_QUIET_INTERVAL_MS
        } else {
            RAW_BIN_ACTIVE_INTERVAL_MS
        }
    }

    /**
     * Only poll `fetchBattery()` from the 3-minute heartbeat loop if no piggybacked battery read
     * has succeeded within [BATTERY_FALLBACK_ACTIVE_MS] (or [BATTERY_FALLBACK_QUIET_MS] in quiet mode).
     */
    fun shouldPollBatteryInHeartbeat(
        lastBatteryPollAtMs: Long,
        isQuiet: Boolean,
        nowMs: Long,
    ): Boolean {
        if (lastBatteryPollAtMs <= 0L) return true
        val threshold = if (isQuiet) BATTERY_FALLBACK_QUIET_MS else BATTERY_FALLBACK_ACTIVE_MS
        return (nowMs - lastBatteryPollAtMs) >= threshold
    }

    fun shouldPiggybackBatteryOnRawSync(
        lastBatteryPollAtMs: Long,
        manual: Boolean,
        nowMs: Long,
    ): Boolean {
        if (manual || lastBatteryPollAtMs <= 0L) return true
        return (nowMs - lastBatteryPollAtMs) >= BATTERY_PIGGYBACK_MIN_INTERVAL_MS
    }

    fun shouldIncludePastFiles(
        lastPastScanAtMs: Long,
        lastPastScanDayKey: String,
        currentDayKey: String,
        forceIncludePast: Boolean,
        nowMs: Long,
    ): Boolean {
        if (forceIncludePast) return true
        if (lastPastScanAtMs <= 0L) return true
        if (lastPastScanDayKey.isNotEmpty() && currentDayKey.isNotEmpty() && lastPastScanDayKey != currentDayKey) {
            return true
        }
        return (nowMs - lastPastScanAtMs) >= FETCH_PAST_INTERVAL_MS
    }

    fun shouldTriggerWakeCatchupSync(
        screenOffDurationMs: Long,
        lastRawSyncAtMs: Long,
        nowMs: Long,
    ): Boolean {
        if (screenOffDurationMs < WAKE_SYNC_MIN_SCREEN_OFF_MS) return false
        if (lastRawSyncAtMs <= 0L) return true
        return (nowMs - lastRawSyncAtMs) >= WAKE_SYNC_MIN_SINCE_SYNC_MS
    }
}
