package com.jason.homehub.band

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.util.Log
import com.jason.homehub.data.HubGatewayClient
import com.jason.homehub.data.HubPrefs
import com.jason.homehub.widget.HubWidgetCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Zero-permission, zero-GPS-polling Home-LAN context detector attached to [BandBridgeService].
 *
 * Uses [ConnectivityManager.registerDefaultNetworkCallback] + an 800ms TCP reachability check to
 * `prefs.lanUrl` to emit debounced `wifi_home_exit` / `wifi_home_enter` events to NAS
 * `/_miband/api/mobile/timeline/events` (buffered offline in [HubPrefs] until LAN or Tailscale
 * connectivity returns).
 */
class HomeContextMonitor(
    private val context: Context,
    private val prefs: HubPrefs,
    private val client: HubGatewayClient,
    private val scope: CoroutineScope,
) {
    private val tracker = HomeContextTracker(
        initialPresence = HomePresence.fromStored(prefs.bandHomePresence),
    )
    private val stateMutex = Mutex()
    private val flushMutex = Mutex()
    private val started = AtomicBoolean(false)
    private val pendingForceRetry = AtomicBoolean(false)

    @Volatile
    private var lastWifiFlag: Boolean? = null
    @Volatile
    private var lastFlushFailureMs: Long = 0L
    private var exitDebounceJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    fun start() {
        if (!started.compareAndSet(false, true)) return
        BandBridgeController.updateState {
            it.copy(homeStatusLabel = tracker.statusLabel())
        }
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm != null) {
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scheduleEvaluation("net_available")
                }

                override fun onLost(network: Network) {
                    scheduleEvaluation("net_lost")
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    if (lastWifiFlag != isWifi) {
                        lastWifiFlag = isWifi
                        scheduleEvaluation("wifi_changed_$isWifi")
                    }
                }
            }
            runCatching {
                cm.registerDefaultNetworkCallback(cb)
                networkCallback = cb
            }.onFailure { err ->
                Log.w(TAG, "registerDefaultNetworkCallback failed: ${err.message}")
            }
        }
        scheduleEvaluation("startup")
    }

    fun stop() {
        if (!started.compareAndSet(true, false)) return
        exitDebounceJob?.cancel()
        exitDebounceJob = null
        val cb = networkCallback
        networkCallback = null
        if (cb != null) {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            runCatching { cm?.unregisterNetworkCallback(cb) }
        }
    }

    fun scheduleEvaluation(reason: String) {
        if (!started.get()) return
        scope.launch {
            evaluateAndFlush(reason)
        }
    }

    fun enqueueExternalEvent(event: PendingTimelineEvent, flushNow: Boolean = true) {
        scope.launch {
            stateMutex.withLock {
                prefs.bandPendingTimelineJson = TimelineEventQueue.enqueue(
                    prefs.bandPendingTimelineJson,
                    listOf(event),
                )
            }
            if (flushNow) {
                flushPendingEvents(forceRetry = true)
            }
        }
    }

    suspend fun evaluateAndFlush(reason: String) {
        val shouldFlush = stateMutex.withLock {
            val outcome = probeHomeLanOutcome()
            val nowMs = System.currentTimeMillis()
            val events = tracker.onProbeOutcome(outcome, nowMs)
            val newPresence = tracker.presence
            if (newPresence != HomePresence.UNKNOWN && prefs.bandHomePresence != newPresence.name) {
                prefs.bandHomePresence = newPresence.name
            }
            if (events.isNotEmpty()) {
                prefs.bandPendingTimelineJson = TimelineEventQueue.enqueue(prefs.bandPendingTimelineJson, events)
                Log.i(TAG, "Context transition ($reason, outcome=$outcome): emitted=${events.map { it.kind }} presence=$newPresence")
            }
            BandBridgeController.updateState {
                it.copy(homeStatusLabel = tracker.statusLabel())
            }
            if (events.isNotEmpty()) {
                runCatching { HubWidgetCoordinator.renderAllFromCache(context) }
            }
            if (tracker.hasPendingExit()) {
                if (exitDebounceJob?.isActive != true) {
                    exitDebounceJob = scope.launch {
                        delay(HomeContextTracker.DEFAULT_EXIT_DEBOUNCE_MS + 5_000L)
                        evaluateAndFlush("exit_debounce")
                    }
                }
            } else {
                exitDebounceJob?.cancel()
                exitDebounceJob = null
            }
            val hasPending = TimelineEventQueue.parse(prefs.bandPendingTimelineJson).isNotEmpty()
            Pair(events.isNotEmpty(), hasPending)
        }
        val (emittedNew, hasPending) = shouldFlush
        val isNetRecovery = reason.startsWith("net_") || reason == "wifi_changed_true"
        if (emittedNew || hasPending) {
            flushPendingEvents(forceRetry = emittedNew || isNetRecovery)
        }
    }

    suspend fun flushPendingEvents(forceRetry: Boolean = false) {
        if (!prefs.hasCredentials()) return
        // Single-flight non-blocking gate: never queue concurrent NetworkCallback + heartbeat callers
        // into back-to-back offline timeouts; if an urgent event or network recovery arrives mid-flight,
        // flag `pendingForceRetry` so the active holder runs one immediate follow-up pass.
        if (!flushMutex.tryLock()) {
            if (forceRetry) pendingForceRetry.set(true)
            return
        }
        try {
            var currentForce = forceRetry
            var attempts = 0
            while (attempts < 2) {
                attempts += 1
                pendingForceRetry.set(false)
                val nowMs = System.currentTimeMillis()
                if (!currentForce && lastFlushFailureMs > 0L && (nowMs - lastFlushFailureMs) in 0 until FLUSH_FAILURE_COOLDOWN_MS) {
                    return
                }
                val pending = stateMutex.withLock {
                    TimelineEventQueue.parse(prefs.bandPendingTimelineJson)
                }
                if (pending.isEmpty()) return

                val payload = TimelineEventQueue.toUploadPayload(pending)
                val result = client.uploadTimelineEvents(payload)
                result.onSuccess { accepted ->
                    lastFlushFailureMs = 0L
                    // Complete queue cleanup even if serviceScope cancels right after HTTP 200
                    withContext(NonCancellable) {
                        stateMutex.withLock {
                            val uploadedKeys = pending.map { "${it.tsMs}:${it.kind}" }.toSet()
                            val current = TimelineEventQueue.parse(prefs.bandPendingTimelineJson)
                            val remaining = current.filterNot { "${it.tsMs}:${it.kind}" in uploadedKeys }
                            prefs.bandPendingTimelineJson = TimelineEventQueue.serialize(remaining)
                        }
                    }
                    Log.i(TAG, "Uploaded ${pending.size} timeline event(s) to NAS (accepted=$accepted)")
                }.onFailure { err ->
                    lastFlushFailureMs = System.currentTimeMillis()
                    Log.d(TAG, "Deferred ${pending.size} timeline event(s) (offline): ${err.message}")
                }
                if (!pendingForceRetry.getAndSet(false)) break
                currentForce = true
            }
        } finally {
            flushMutex.unlock()
        }
    }

    private fun probeHomeLanOutcome(): LanProbeOutcome {
        val appCtx = context.applicationContext
        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isScreenOn = runCatching { pm?.isInteractive == true }.getOrDefault(false)
        val isDoze = runCatching {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && pm?.isDeviceIdleMode == true
        }.getOrDefault(false)

        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return LanProbeOutcome.INCONCLUSIVE_DOZE
        val active = cm.activeNetwork
        val caps = active?.let { cm.getNetworkCapabilities(it) }
        val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val hasWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val hasCellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        lastWifiFlag = hasWifi

        if (hasWifi) {
            val (host, port) = TimelineEventQueue.parseHostPort(prefs.lanUrl)
                ?: return LanProbeOutcome.INCONCLUSIVE_DOZE
            val tcpOk = runCatching {
                Socket().use { sock ->
                    sock.connect(InetSocketAddress(host, port), LAN_PROBE_TIMEOUT_MS)
                    true
                }
            }.getOrDefault(false)
            if (tcpOk) return LanProbeOutcome.HOME_REACHABLE
            // Still attached to Wi-Fi while screen off / Doze -> OriginOS/Android Doze often
            // blocks background LAN sockets overnight; never emit a false wifi_home_exit.
            return if (!isScreenOn || isDoze) {
                LanProbeOutcome.INCONCLUSIVE_DOZE
            } else {
                LanProbeOutcome.AWAY_CONFIRMED
            }
        }

        // Actually switched onto live Cellular -> real departure even with screen off in pocket!
        if (hasCellular && hasInternet) {
            return LanProbeOutcome.AWAY_CONFIRMED
        }

        // No network / Wi-Fi sleeping while screen off or Doze -> hold current HOME/AWAY state
        return if (!isScreenOn || isDoze) {
            LanProbeOutcome.INCONCLUSIVE_DOZE
        } else {
            LanProbeOutcome.AWAY_CONFIRMED
        }
    }

    companion object {
        private const val TAG = "HomeContextMonitor"
        private const val LAN_PROBE_TIMEOUT_MS = 800
        private const val FLUSH_FAILURE_COOLDOWN_MS = 15_000L
    }
}
