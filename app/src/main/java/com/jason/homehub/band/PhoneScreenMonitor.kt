package com.jason.homehub.band

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-JVM state machine tracking meaningful phone screen-on sessions (`phone_screen_on` /
 * `phone_screen_off`) so NAS can distinguish lying-in-bed phone scrolling (`卧床刷手机`) from
 * eyes-closed quiet bed rest (`闭目静休`) with zero extra band or phone battery drain.
 *
 * Brief <15s notification peeks / lockscreen glances emit zero events.
 */
class PhoneScreenTracker(
    val minSessionMs: Long = DEFAULT_MIN_SESSION_MS,
) {
    @Volatile
    var isScreenOn: Boolean = false
        private set

    private var pendingOnSinceMs: Long? = null
    private var sessionEmitted: Boolean = false

    @Synchronized
    fun onScreenOn(nowMs: Long): List<PendingTimelineEvent> {
        if (isScreenOn) return emptyList()
        isScreenOn = true
        pendingOnSinceMs = nowMs
        sessionEmitted = false
        return emptyList()
    }

    @Synchronized
    fun onConfirmElapsed(nowMs: Long): List<PendingTimelineEvent> {
        val started = pendingOnSinceMs ?: return emptyList()
        if (!isScreenOn || sessionEmitted) return emptyList()
        if (nowMs - started < minSessionMs) return emptyList()
        sessionEmitted = true
        return listOf(
            PendingTimelineEvent(
                tsMs = started,
                kind = KIND_SCREEN_ON,
                label = "screen",
            ),
        )
    }

    @Synchronized
    fun onScreenOff(nowMs: Long): List<PendingTimelineEvent> {
        if (!isScreenOn) return emptyList()
        isScreenOn = false
        val started = pendingOnSinceMs
        pendingOnSinceMs = null
        if (sessionEmitted) {
            sessionEmitted = false
            return listOf(
                PendingTimelineEvent(
                    tsMs = nowMs,
                    kind = KIND_SCREEN_OFF,
                    label = "screen",
                ),
            )
        }
        if (started != null && (nowMs - started) >= minSessionMs) {
            return listOf(
                PendingTimelineEvent(tsMs = started, kind = KIND_SCREEN_ON, label = "screen"),
                PendingTimelineEvent(tsMs = nowMs, kind = KIND_SCREEN_OFF, label = "screen"),
            )
        }
        return emptyList()
    }

    @Synchronized
    fun onStop(nowMs: Long): List<PendingTimelineEvent> = onScreenOff(nowMs)

    companion object {
        const val DEFAULT_MIN_SESSION_MS = 15_000L
        const val KIND_SCREEN_ON = "phone_screen_on"
        const val KIND_SCREEN_OFF = "phone_screen_off"
    }
}

/**
 * Zero-permission, zero-polling Android broadcast listener for screen on/off state.
 * Buffers events silently into [HomeContextMonitor] so uploads piggyback on existing
 * 3-minute heartbeats without waking the network radio on every screen toggle.
 */
class PhoneScreenMonitor internal constructor(
    private val scope: CoroutineScope,
    private val onTimelineEvent: (PendingTimelineEvent) -> Unit,
    private val onScreenInteractiveChanged: ((isScreenOn: Boolean, prevDurationMs: Long, nowMs: Long) -> Unit)? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val isInteractiveProvider: () -> Boolean,
    private val registerReceiverAction: (onScreenChanged: (Boolean) -> Unit) -> (() -> Unit)?,
) {
    constructor(
        context: Context,
        scope: CoroutineScope,
        onTimelineEvent: (PendingTimelineEvent) -> Unit,
        onScreenInteractiveChanged: ((isScreenOn: Boolean, prevDurationMs: Long, nowMs: Long) -> Unit)? = null,
    ) : this(
        scope = scope,
        onTimelineEvent = onTimelineEvent,
        onScreenInteractiveChanged = onScreenInteractiveChanged,
        clockMs = System::currentTimeMillis,
        isInteractiveProvider = {
            val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            try {
                pm?.isInteractive == true
            } catch (_: Throwable) {
                false
            }
        },
        registerReceiverAction = { onScreenChanged ->
            Companion.registerAndroidScreenReceiver(context.applicationContext, onScreenChanged)
        },
    )

    private val tracker = PhoneScreenTracker()
    private val started = AtomicBoolean(false)
    private var unregisterAction: (() -> Unit)? = null
    private var confirmJob: Job? = null
    @Volatile private var lastScreenOffAtMs: Long = 0L
    @Volatile private var lastScreenOnAtMs: Long = 0L

    fun isScreenOnNow(): Boolean = tracker.isScreenOn

    fun screenOffSinceMs(): Long = if (tracker.isScreenOn) 0L else lastScreenOffAtMs

    fun start() {
        if (!started.compareAndSet(false, true)) return
        val nowMs = clockMs()
        if (isInteractiveProvider()) {
            lastScreenOnAtMs = nowMs
            handleScreenOn(nowMs, notifyCallback = false)
        } else {
            lastScreenOffAtMs = nowMs
        }
        unregisterAction = registerReceiverAction { isScreenOn ->
            val now = clockMs()
            if (isScreenOn) handleScreenOn(now) else handleScreenOff(now)
        }
    }

    fun stop() {
        if (!started.compareAndSet(true, false)) return
        confirmJob?.cancel()
        confirmJob = null
        val unregister = unregisterAction
        unregisterAction = null
        unregister?.invoke()
        for (ev in tracker.onStop(clockMs())) {
            onTimelineEvent(ev)
        }
    }

    private fun handleScreenOn(nowMs: Long, notifyCallback: Boolean = true) {
        val prevOffMs = if (lastScreenOffAtMs > 0L) (nowMs - lastScreenOffAtMs).coerceAtLeast(0L) else 0L
        lastScreenOnAtMs = nowMs
        lastScreenOffAtMs = 0L
        tracker.onScreenOn(nowMs)
        confirmJob?.cancel()
        confirmJob = scope.launch {
            delay(PhoneScreenTracker.DEFAULT_MIN_SESSION_MS + 500L)
            for (ev in tracker.onConfirmElapsed(clockMs())) {
                onTimelineEvent(ev)
            }
        }
        if (notifyCallback) {
            runCatching { onScreenInteractiveChanged?.invoke(true, prevOffMs, nowMs) }
        }
    }

    private fun handleScreenOff(nowMs: Long) {
        val prevOnMs = if (lastScreenOnAtMs > 0L) (nowMs - lastScreenOnAtMs).coerceAtLeast(0L) else 0L
        lastScreenOffAtMs = nowMs
        confirmJob?.cancel()
        confirmJob = null
        for (ev in tracker.onScreenOff(nowMs)) {
            onTimelineEvent(ev)
        }
        runCatching { onScreenInteractiveChanged?.invoke(false, prevOnMs, nowMs) }
    }

    companion object {
        private const val TAG = "PhoneScreenMonitor"

        private fun registerAndroidScreenReceiver(
            appContext: Context,
            onScreenChanged: (Boolean) -> Unit,
        ): (() -> Unit)? {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            val rec = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    when (intent?.action) {
                        Intent.ACTION_SCREEN_ON -> onScreenChanged(true)
                        Intent.ACTION_SCREEN_OFF -> onScreenChanged(false)
                    }
                }
            }
            return runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appContext.registerReceiver(rec, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    appContext.registerReceiver(rec, filter)
                }
                {
                    runCatching { appContext.unregisterReceiver(rec) }
                    Unit
                }
            }.onFailure { err ->
                Log.w(TAG, "registerReceiver failed: ${err.message}")
            }.getOrNull()
        }
    }
}
