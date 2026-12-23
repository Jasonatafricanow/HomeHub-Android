package com.jason.homehub.band

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import dev.miband11.bridge.MiWearProto
import dev.miband11.bridge.MiWearSppSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Headless Connected-GPS bridge for Mi Band 11 native outdoor workouts.
 *
 * State-machine-first lifecycle (verified on Mi Band 11 firmware 4.100.161):
 * - Mi Band 11 drives workouts via `WorkoutStatus` (`0=START, 1=PAUSE, 2=RESUME, 3=FINISH`) and
 *   does NOT stream `WorkoutLiveStats` unless subscribed.
 * - `PAUSE` and `STOP` are authoritative GPS shutoff triggers: on `PAUSE` we actually stop the
 *   Android `LocationManager` GPS listener (zero battery drain & zero indoor drift while paused),
 *   while preserving workout state; on `RESUME` we immediately restart GPS and re-anchor cleanly
 *   onto the first valid moving fix.
 * - Disconnects shut off GPS immediately; a 4-hour hard ceiling and 60-minute abandoned-pause
 *   ceiling exist only as leak-prevention backstops, never as active kill switches.
 * - Phone-side Layer 1 pre-filter drops stale/duplicate timestamps (`> 10s`), poor-accuracy fixes
 *   (`> 25m` when streaming), and isolated walking multipath speed spikes (`> 8.0 km/h` over 1-3s).
 */
class BandWorkoutGpsBridge(
    private val context: Context,
    private val scope: CoroutineScope,
    private val sessionProvider: () -> MiWearSppSession?,
    private val onWorkoutFinished: () -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()

    @Volatile
    private var gpsStarted = false
    @Volatile
    private var gpsFixAcquired = false
    @Volatile
    private var workoutStarted = false
    @Volatile
    private var workoutPaused = false
    @Volatile
    private var locationRequested = false
    @Volatile
    private var locationWorkoutOpen = false
    @Volatile
    private var activeSportCode = 0
    private val fixCount = AtomicInteger(0)
    @Volatile
    private var lastSentLocationTimeMs = 0L
    private var gpsSessionGen = 0L
    private val walkingFilter = WalkingGpsFilter()
    private var workoutWakeLock: PowerManager.WakeLock? = null

    private var preStartTimeoutJob: Job? = null
    private var pauseTimeoutJob: Job? = null
    private var maxDurationCeilingJob: Job? = null

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            handleGpsFix(location)
        }

        override fun onProviderDisabled(provider: String) {
            Log.w(TAG, "GPS provider disabled during workout")
        }

        override fun onProviderEnabled(provider: String) = Unit
    }

    fun onWorkoutOpen(req: MiWearProto.WorkoutOpenRequest) {
        val session = sessionProvider() ?: return
        activeSportCode = req.sport
        if (!canProvideGps()) {
            Log.i(TAG, "WorkoutOpenWatch sport=${req.sport}: location permission/GPS unavailable -> replying NO_PERMISSION")
            scope.launch {
                runCatching {
                    session.sendWorkoutOpenReply(
                        code = MiWearProto.WORKOUT_OPEN_NO_PERMISSION,
                        selectedVersion = MiWearProto.WORKOUT_PROTOCOL_VERSION,
                        gpsAccuracy = MiWearProto.GPS_ACCURACY_UNKNOWN,
                    )
                }
            }
            return
        }

        synchronized(lock) {
            locationRequested = true
            locationWorkoutOpen = true
            workoutPaused = false
            val startedNow = startGpsUpdatesLocked(resetCounters = true)
            if (!startedNow) {
                locationRequested = false
                locationWorkoutOpen = false
            } else if (!workoutStarted) {
                val expectedGen = gpsSessionGen
                preStartTimeoutJob?.cancel()
                preStartTimeoutJob = scope.launch {
                    delay(PRE_START_TIMEOUT_MS)
                    stopWorkoutAndGps(
                        triggerSync = false,
                        expectedGen = expectedGen,
                        requireNotStarted = true,
                        logReason = "Workout pre-start GPS timed out without start -> stopping GPS",
                    )
                }
            }
            publishStateLocked()
        }
    }

    fun onWorkoutStatus(ev: MiWearProto.WorkoutStatusEvent) {
        if (ev.sport > 0) activeSportCode = ev.sport
        when {
            ev.isStarted -> {
                val gpsNow: Boolean
                synchronized(lock) {
                    locationWorkoutOpen = locationRequested || gpsStarted
                    locationRequested = false
                    workoutStarted = true
                    workoutPaused = false
                    preStartTimeoutJob?.cancel()
                    preStartTimeoutJob = null
                    pauseTimeoutJob?.cancel()
                    pauseTimeoutJob = null
                    if (!gpsStarted && locationWorkoutOpen && canProvideGps()) {
                        startGpsUpdatesLocked(resetCounters = false)
                    }
                    armMaxDurationCeilingLocked()
                    gpsNow = gpsStarted
                    publishStateLocked()
                }
                Log.i(TAG, "Band workout STARTED sport=$activeSportCode gpsActive=$gpsNow")
            }

            ev.isPaused -> {
                val wasStarted: Boolean
                synchronized(lock) {
                    workoutPaused = true
                    // Clear anchor so resumption re-anchors cleanly onto the first valid moving GPS point
                    walkingFilter.reset()
                    wasStarted = stopGpsListenerOnlyLocked()
                    armAbandonedPauseCeilingLocked()
                    publishStateLocked()
                }
                if (wasStarted) {
                    postRemoveLocationUpdates()
                }
                Log.i(TAG, "Band workout PAUSED sport=$activeSportCode -> stopped GPS listener cleanly")
            }

            ev.isResumed -> {
                val gpsNow: Boolean
                synchronized(lock) {
                    workoutStarted = true
                    workoutPaused = false
                    walkingFilter.reset()
                    preStartTimeoutJob?.cancel()
                    preStartTimeoutJob = null
                    pauseTimeoutJob?.cancel()
                    pauseTimeoutJob = null
                    if (!gpsStarted && locationWorkoutOpen && canProvideGps()) {
                        startGpsUpdatesLocked(resetCounters = false)
                    }
                    armMaxDurationCeilingLocked()
                    gpsNow = gpsStarted
                    publishStateLocked()
                }
                Log.i(TAG, "Band workout RESUMED sport=$activeSportCode gpsActive=$gpsNow (re-anchoring on first valid fix)")
            }

            ev.isFinished -> {
                Log.i(TAG, "Band workout FINISHED sport=$activeSportCode fixes=${fixCount.get()} -> stopping GPS & syncing")
                stopWorkoutAndGps(triggerSync = true)
            }
        }
    }

    fun onWorkoutLiveStats(stats: MiWearProto.WorkoutLiveStats) {
        synchronized(lock) {
            if (!workoutStarted) {
                if (!locationWorkoutOpen || !canProvideGps()) return
                workoutStarted = true
                workoutPaused = false
                preStartTimeoutJob?.cancel()
                preStartTimeoutJob = null
                pauseTimeoutJob?.cancel()
                pauseTimeoutJob = null
                if (!gpsStarted) startGpsUpdatesLocked(resetCounters = false)
                armMaxDurationCeilingLocked()
                publishStateLocked()
            }
        }
    }

    fun onDisconnected() {
        // Stop active GPS immediately on disconnect so location never leaks if watch goes out of range
        stopWorkoutAndGps(triggerSync = false)
    }

    private fun publishStateLocked() {
        val active = gpsStarted
        val paused = workoutPaused
        BandBridgeController.updateState { it.copy(workoutGpsActive = active, workoutPaused = paused) }
    }

    private fun armMaxDurationCeilingLocked() {
        val expectedGen = gpsSessionGen
        maxDurationCeilingJob?.cancel()
        maxDurationCeilingJob = scope.launch {
            delay(MAX_WORKOUT_DURATION_MS)
            stopWorkoutAndGps(
                triggerSync = true,
                expectedGen = expectedGen,
                logReason = "Workout GPS reached 4h hard safety ceiling -> stopping GPS",
            )
        }
    }

    private fun armAbandonedPauseCeilingLocked() {
        val expectedGen = gpsSessionGen
        pauseTimeoutJob?.cancel()
        pauseTimeoutJob = scope.launch {
            delay(MAX_PAUSED_DURATION_MS)
            stopWorkoutAndGps(
                triggerSync = false,
                expectedGen = expectedGen,
                requirePaused = true,
                logReason = "Workout remained PAUSED for 60m -> clearing stale workout state",
            )
        }
    }

    private fun canProvideGps(): Boolean {
        if (!BandBridgeController.hasFineLocationPermission(context)) return false
        val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return false
        return runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    private fun startGpsUpdatesLocked(resetCounters: Boolean): Boolean {
        if (gpsStarted) return true
        val activeSession = sessionProvider()
        if (activeSession == null || !activeSession.isAuthenticated) return false
        gpsStarted = true
        gpsSessionGen += 1L
        val myGen = gpsSessionGen
        if (resetCounters) {
            gpsFixAcquired = false
            fixCount.set(0)
        }
        lastSentLocationTimeMs = 0L
        walkingFilter.reset()
        acquireWorkoutWakeLockLocked()
        mainHandler.post {
            val stillCurrent = synchronized(lock) { gpsSessionGen == myGen && gpsStarted }
            if (!stillCurrent) return@post
            val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            if (lm == null) {
                Log.w(TAG, "LocationManager unavailable -> releasing workout wake lock")
                stopWorkoutAndGps(triggerSync = false, expectedGen = myGen)
                return@post
            }
            runCatching {
                lm.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    GPS_INTERVAL_MS,
                    0f,
                    locationListener,
                    Looper.getMainLooper(),
                )
                val last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                if (last != null && isFixAcceptable(
                        fixTimeMs = last.time,
                        nowMs = System.currentTimeMillis(),
                        lastSentTimeMs = 0L,
                        accuracyM = if (last.hasAccuracy()) last.accuracy else null,
                        maxAccuracyM = MAX_STREAM_ACCURACY_M,
                    )
                ) {
                    handleGpsFix(last)
                }
                Log.i(TAG, "Started 1 Hz Connected-GPS for Mi Band 11 workout")
            }.onFailure { err ->
                Log.w(TAG, "Failed to start GPS updates: ${err.message}")
                stopWorkoutAndGps(triggerSync = false, expectedGen = myGen)
            }
        }
        return true
    }

    private fun stopGpsListenerOnlyLocked(): Boolean {
        val prev = gpsStarted
        gpsStarted = false
        gpsSessionGen += 1L
        lastSentLocationTimeMs = 0L
        releaseWorkoutWakeLockLocked()
        return prev
    }

    private fun postRemoveLocationUpdates() {
        mainHandler.post {
            val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            runCatching { lm?.removeUpdates(locationListener) }
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWorkoutWakeLockLocked() {
        runCatching {
            val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val wl = workoutWakeLock ?: pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "HomeHub:BandWorkoutGps",
            ).apply {
                setReferenceCounted(false)
            }
            workoutWakeLock = wl
            if (!wl.isHeld) {
                wl.acquire(MAX_WORKOUT_DURATION_MS + 60_000L)
            }
        }.onFailure { err ->
            Log.w(TAG, "Unable to acquire workout wake lock: ${err.message}")
        }
    }

    private fun releaseWorkoutWakeLockLocked() {
        runCatching {
            val wl = workoutWakeLock
            if (wl != null && wl.isHeld) {
                wl.release()
            }
        }.onFailure { err ->
            Log.w(TAG, "Unable to release workout wake lock: ${err.message}")
        }
    }

    private fun handleGpsFix(location: Location) {
        val session = sessionProvider()
        if (session == null || !session.isAuthenticated || !gpsStarted) return

        val nowMs = System.currentTimeMillis()
        val accM = if (location.hasAccuracy()) location.accuracy else null
        val fixTimeMs = if (location.time > 0L) location.time else nowMs
        val isWalkingSport = activeSportCode in WALKING_SPORT_CODES

        val decision = synchronized(lock) {
            if (!gpsStarted) return
            // Allow <=35m solely to confirm initial GPS lock to watch; require <=25m for track streaming
            val maxAcc = if (gpsFixAcquired) MAX_STREAM_ACCURACY_M else MAX_INITIAL_LOCK_ACCURACY_M
            if (!isFixAcceptable(
                    fixTimeMs = fixTimeMs,
                    nowMs = nowMs,
                    lastSentTimeMs = lastSentLocationTimeMs,
                    accuracyM = accM,
                    maxAccuracyM = maxAcc,
                )
            ) {
                return
            }
            val first = !gpsFixAcquired
            if (first) gpsFixAcquired = true

            // Layer 1 streaming filter: accuracy <= 25m + walking multipath spike filter that still
            // permits sustained high-accuracy jogging (8-16.2 km/h, acc <= 12m) at full 1 Hz.
            var streamAllowed = workoutStarted && !workoutPaused && (accM == null || accM <= MAX_STREAM_ACCURACY_M)
            var speedCeilingMps = WALKING_MAX_SPEED_MPS
            if (streamAllowed && isWalkingSport) {
                val filterRes = walkingFilter.evaluate(
                    lat = location.latitude,
                    lon = location.longitude,
                    fixTimeMs = fixTimeMs,
                    accuracyM = accM,
                    reportedSpeedMps = if (location.hasSpeed()) location.speed else null,
                )
                streamAllowed = filterRes.accepted
                speedCeilingMps = filterRes.speedCeilingMps
            }
            if (streamAllowed) {
                lastSentLocationTimeMs = fixTimeMs
            }
            Triple(first, streamAllowed, speedCeilingMps)
        }

        val (firstFix, streamAllowed, speedCeilingMps) = decision
        val tsSec = (fixTimeMs / 1000L).takeIf { it > 1_500_000_000L } ?: (nowMs / 1000L)
        scope.launch {
            if (firstFix) {
                runCatching {
                    session.sendWorkoutOpenReply(
                        code = MiWearProto.WORKOUT_OPEN_OK,
                        selectedVersion = MiWearProto.WORKOUT_PROTOCOL_VERSION,
                        gpsAccuracy = MiWearProto.GPS_ACCURACY_HIGH,
                    )
                }.onFailure { Log.w(TAG, "sendWorkoutOpenReply failed: ${it.message}") }
            }
            if (streamAllowed) {
                val curFixes = fixCount.incrementAndGet()
                if (curFixes == 1 || curFixes % 5 == 0) {
                    BandBridgeController.updateState { it.copy(workoutGpsFixes = curFixes) }
                }
                val rawSpd = if (location.hasSpeed()) location.speed else 0f
                val safeSpd = if (isWalkingSport) rawSpd.coerceAtMost(speedCeilingMps) else rawSpd
                runCatching {
                    session.sendWorkoutLocation(
                        timestampSec = tsSec,
                        latitude = location.latitude,
                        longitude = location.longitude,
                        altitude = if (location.hasAltitude()) location.altitude else 0.0,
                        speedMps = safeSpd,
                        bearingDeg = if (location.hasBearing()) location.bearing else 0f,
                        accuracyM = accM,
                    )
                }.onFailure { Log.w(TAG, "sendWorkoutLocation failed: ${it.message}") }
            }
        }
    }

    fun stopWorkoutAndGps(
        triggerSync: Boolean,
        expectedGen: Long? = null,
        requireNotStarted: Boolean = false,
        requirePaused: Boolean = false,
        logReason: String? = null,
    ) {
        val wasStarted: Boolean
        synchronized(lock) {
            if (expectedGen != null && gpsSessionGen != expectedGen) return
            if (requireNotStarted && workoutStarted) return
            if (requirePaused && !workoutPaused) return
            if (expectedGen != null && !workoutStarted && !gpsStarted && !workoutPaused) return
            preStartTimeoutJob?.cancel()
            preStartTimeoutJob = null
            pauseTimeoutJob?.cancel()
            pauseTimeoutJob = null
            maxDurationCeilingJob?.cancel()
            maxDurationCeilingJob = null
            wasStarted = gpsStarted
            gpsStarted = false
            gpsSessionGen += 1L
            gpsFixAcquired = false
            workoutStarted = false
            workoutPaused = false
            locationRequested = false
            locationWorkoutOpen = false
            lastSentLocationTimeMs = 0L
            walkingFilter.reset()
            releaseWorkoutWakeLockLocked()
            publishStateLocked()
        }
        if (logReason != null) {
            Log.i(TAG, logReason)
        }
        if (wasStarted) {
            mainHandler.post {
                val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                runCatching { lm?.removeUpdates(locationListener) }
                Log.i(TAG, "Stopped Connected-GPS")
            }
        }
        if (triggerSync) {
            scope.launch {
                // Allow Mi Band 11 ~3.5s to flush its TYPE_SPORTS SUMMARY/DETAILS/GPS files before fetching
                delay(3_500L)
                onWorkoutFinished()
            }
        }
    }

    internal data class WalkingFilterDecision(
        val accepted: Boolean,
        val speedCeilingMps: Float,
    )

    /**
     * Stateful walking-mode GPS spike filter:
     * - Rejects isolated 1-second doorway multipath spikes (>8.0 km/h) and poor-accuracy jumps (>12m).
     * - Detects sustained smooth high-accuracy jogging (8.0-16.2 km/h, acc <= 12m) after a 1-fix
     *   forward confirmation and streams full 1 Hz fixes without sawtooth drops or 8.0 km/h speed clamping.
     * - Decays `jogModeActive` cleanly on slow walking (<6.0 km/h) or after 3 consecutive walking fixes (<=8.0 km/h).
     */
    internal class WalkingGpsFilter {
        private var lastAcceptedLat: Double? = null
        private var lastAcceptedLon: Double? = null
        private var lastAcceptedTimeMs = 0L
        private var pendingFastLat: Double? = null
        private var pendingFastLon: Double? = null
        private var pendingFastTimeMs = 0L
        private var jogModeActive = false
        private var consecutiveWalkFixes = 0
        private var consecutiveSpikeDrops = 0

        fun reset() {
            lastAcceptedLat = null
            lastAcceptedLon = null
            lastAcceptedTimeMs = 0L
            pendingFastLat = null
            pendingFastLon = null
            pendingFastTimeMs = 0L
            jogModeActive = false
            consecutiveWalkFixes = 0
            consecutiveSpikeDrops = 0
        }

        fun evaluate(
            lat: Double,
            lon: Double,
            fixTimeMs: Long,
            accuracyM: Float?,
            reportedSpeedMps: Float? = null,
        ): WalkingFilterDecision {
            val prevLat = lastAcceptedLat
            val prevLon = lastAcceptedLon
            val prevT = lastAcceptedTimeMs
            if (prevLat == null || prevLon == null || prevT <= 0L) {
                accept(lat, lon, fixTimeMs)
                return WalkingFilterDecision(true, WALKING_MAX_SPEED_MPS)
            }
            val dtSec = (fixTimeMs - prevT) / 1000.0
            if (dtSec <= 0.0) {
                return WalkingFilterDecision(false, WALKING_MAX_SPEED_MPS)
            }
            if (dtSec > 4.0) {
                // After a >4s GPS outage (e.g. doorway/underpass), re-anchor conservatively at walking ceiling
                jogModeActive = false
                consecutiveWalkFixes = 0
                accept(lat, lon, fixTimeMs)
                return WalkingFilterDecision(true, WALKING_MAX_SPEED_MPS)
            }

            val distM = haversineMeters(prevLat, prevLon, lat, lon)
            val calcSpeed = distM / dtSec
            val goodAcc = accuracyM != null && accuracyM <= WALKING_JOG_MAX_ACCURACY_M

            // Hard physical ceiling (>16.2 km/h): always treat as multipath spike in walking mode
            if (calcSpeed > WALKING_JOG_MAX_SPEED_MPS) {
                clearPendingFast()
                jogModeActive = false
                consecutiveWalkFixes = 0
                return dropOrReanchor(lat, lon, fixTimeMs, WALKING_MAX_SPEED_MPS)
            }

            // Normal / brisk walking pace (<= 8.0 km/h): always pass cleanly and decay jog latch
            val overWalkCap = isWalkingSpeedSpike(
                prevLat = prevLat,
                prevLon = prevLon,
                prevTimeMs = prevT,
                curLat = lat,
                curLon = lon,
                curTimeMs = fixTimeMs,
                reportedSpeedMps = reportedSpeedMps,
            )
            if (!overWalkCap) {
                consecutiveWalkFixes += 1
                if (calcSpeed < WALKING_MAX_SPEED_MPS * 0.75 || consecutiveWalkFixes >= JOG_DECAY_WALK_FIXES) {
                    jogModeActive = false
                }
                accept(lat, lon, fixTimeMs)
                val ceil = if (jogModeActive) WALKING_JOG_MAX_SPEED_MPS else WALKING_MAX_SPEED_MPS
                return WalkingFilterDecision(true, ceil)
            }

            // Moderate pace (8.0..16.2 km/h): require crisp GPS accuracy (<=12m) to distinguish jog from spike
            if (!goodAcc) {
                clearPendingFast()
                jogModeActive = false
                consecutiveWalkFixes = 0
                return dropOrReanchor(lat, lon, fixTimeMs, WALKING_MAX_SPEED_MPS)
            }

            // Already confirmed jogging -> stream full 1 Hz smoothly
            if (jogModeActive) {
                consecutiveWalkFixes = 0
                accept(lat, lon, fixTimeMs)
                return WalkingFilterDecision(true, WALKING_JOG_MAX_SPEED_MPS)
            }

            // Check if this fix continues smoothly forward from the held 1-second fast candidate
            val pLat = pendingFastLat
            val pLon = pendingFastLon
            val pT = pendingFastTimeMs
            if (pLat != null && pLon != null && pT > 0L) {
                val stepDt = (fixTimeMs - pT) / 1000.0
                if (stepDt > 0.0 && stepDt <= 2.5) {
                    val stepSpeed = haversineMeters(pLat, pLon, lat, lon) / stepDt
                    val anchorToPending = haversineMeters(prevLat, prevLon, pLat, pLon)
                    if (stepSpeed in 1.8..WALKING_JOG_MAX_SPEED_MPS.toDouble() && distM > anchorToPending * 1.15) {
                        jogModeActive = true
                        consecutiveWalkFixes = 0
                        accept(lat, lon, fixTimeMs)
                        return WalkingFilterDecision(true, WALKING_JOG_MAX_SPEED_MPS)
                    }
                }
                clearPendingFast()
                return dropOrReanchor(lat, lon, fixTimeMs, WALKING_MAX_SPEED_MPS)
            }

            // First fast fix: hold 1 second (within spike-drop budget) so an isolated doorway spike is still dropped
            if (consecutiveSpikeDrops < MAX_CONSECUTIVE_SPIKE_DROPS) {
                pendingFastLat = lat
                pendingFastLon = lon
                pendingFastTimeMs = fixTimeMs
                consecutiveSpikeDrops += 1
                return WalkingFilterDecision(false, WALKING_MAX_SPEED_MPS)
            }
            accept(lat, lon, fixTimeMs)
            return WalkingFilterDecision(true, WALKING_MAX_SPEED_MPS)
        }

        private fun accept(lat: Double, lon: Double, fixTimeMs: Long) {
            lastAcceptedLat = lat
            lastAcceptedLon = lon
            lastAcceptedTimeMs = fixTimeMs
            clearPendingFast()
            consecutiveSpikeDrops = 0
        }

        private fun clearPendingFast() {
            pendingFastLat = null
            pendingFastLon = null
            pendingFastTimeMs = 0L
        }

        private fun dropOrReanchor(
            lat: Double,
            lon: Double,
            fixTimeMs: Long,
            ceilingMps: Float,
        ): WalkingFilterDecision {
            if (consecutiveSpikeDrops < MAX_CONSECUTIVE_SPIKE_DROPS) {
                consecutiveSpikeDrops += 1
                return WalkingFilterDecision(false, ceilingMps)
            }
            accept(lat, lon, fixTimeMs)
            return WalkingFilterDecision(true, ceilingMps)
        }
    }

    companion object {
        private const val TAG = "BandWorkoutGpsBridge"
        private const val GPS_INTERVAL_MS = 1_000L
        private const val PRE_START_TIMEOUT_MS = 30_000L
        private const val MAX_PAUSED_DURATION_MS = 60L * 60_000L
        private const val MAX_WORKOUT_DURATION_MS = 4L * 3600_000L
        internal const val MAX_FIX_AGE_MS = 10_000L
        internal const val MAX_INITIAL_LOCK_ACCURACY_M = 35f
        internal const val MAX_STREAM_ACCURACY_M = 25f
        internal const val WALKING_MAX_SPEED_MPS = 2.222f // 8.0 km/h
        internal const val WALKING_JOG_MAX_SPEED_MPS = 4.50f // 16.2 km/h sustained jog in walking mode
        internal const val WALKING_JOG_MAX_ACCURACY_M = 12.0f
        private const val JOG_DECAY_WALK_FIXES = 3
        private const val MAX_CONSECUTIVE_SPIKE_DROPS = 2
        // Xiaomi outdoor walking / brisk walk / hiking sport codes
        private val WALKING_SPORT_CODES = setOf(2, 3, 4, 15, 207)

        internal fun isFixAcceptable(
            fixTimeMs: Long,
            nowMs: Long,
            lastSentTimeMs: Long,
            accuracyM: Float?,
            maxAccuracyM: Float = MAX_STREAM_ACCURACY_M,
        ): Boolean {
            if (accuracyM != null && (accuracyM <= 0f || accuracyM > maxAccuracyM)) {
                return false
            }
            if (fixTimeMs > 0L) {
                if (lastSentTimeMs > 0L && fixTimeMs <= lastSentTimeMs) return false
                val ageMs = nowMs - fixTimeMs
                if (ageMs > MAX_FIX_AGE_MS || ageMs < -30_000L) return false
            }
            return true
        }

        internal fun isWalkingSpeedSpike(
            prevLat: Double,
            prevLon: Double,
            prevTimeMs: Long,
            curLat: Double,
            curLon: Double,
            curTimeMs: Long,
            reportedSpeedMps: Float? = null,
        ): Boolean {
            val dtSec = (curTimeMs - prevTimeMs) / 1000.0
            if (dtSec <= 0.0 || dtSec > 4.0) return false
            val distM = haversineMeters(prevLat, prevLon, curLat, curLon)
            val calcSpeed = distM / dtSec
            if (calcSpeed > WALKING_MAX_SPEED_MPS) return true
            if (reportedSpeedMps != null && reportedSpeedMps > WALKING_MAX_SPEED_MPS + 0.3f && calcSpeed > WALKING_MAX_SPEED_MPS * 0.85) {
                return true
            }
            return false
        }

        internal fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6_371_000.0
            val p1 = Math.toRadians(lat1)
            val p2 = Math.toRadians(lat2)
            val dp = Math.toRadians(lat2 - lat1)
            val dl = Math.toRadians(lon2 - lon1)
            val a = sin(dp / 2.0) * sin(dp / 2.0) + cos(p1) * cos(p2) * sin(dl / 2.0) * sin(dl / 2.0)
            return 2.0 * r * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        }
    }
}
