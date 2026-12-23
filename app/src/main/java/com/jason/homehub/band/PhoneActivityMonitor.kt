package com.jason.homehub.band

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionRequest
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-JVM state machine normalizing hardware Sensor Hub ActivityRecognition transitions
 * (`WALKING`, `RUNNING`, `ON_BICYCLE`, `IN_VEHICLE`, `STILL`) into debounced timeline events
 * (`kind = "activity"` on enter, `kind = "activity_exit"` on exit).
 */
class PhoneActivityTracker {
    @Volatile
    var currentActivity: String = ""
        private set

    @Volatile
    var currentSinceMs: Long = 0L
        private set

    fun statusLabel(): String = when (currentActivity) {
        ACT_WALKING -> "步行"
        ACT_RUNNING -> "跑步"
        ACT_ON_BICYCLE -> "骑行"
        ACT_IN_VEHICLE -> "乘车"
        ACT_STILL -> "静止"
        else -> ""
    }

    @Synchronized
    fun onTransition(activityName: String, isEnter: Boolean, nowMs: Long): List<PendingTimelineEvent> {
        val norm = normalizeActivity(activityName)
        if (norm.isEmpty() || nowMs <= 0L) return emptyList()

        val emitted = mutableListOf<PendingTimelineEvent>()
        if (norm == ACT_STILL) {
            if (isEnter && currentActivity in MOTION_ACTIVITIES) {
                emitted += PendingTimelineEvent(
                    tsMs = nowMs,
                    kind = KIND_ACTIVITY_EXIT,
                    label = "exit",
                    activity = currentActivity,
                )
            }
            if (isEnter) {
                currentActivity = ACT_STILL
                currentSinceMs = nowMs
            }
            return emitted
        }

        if (isEnter) {
            if (currentActivity == norm) return emptyList()
            if (currentActivity in MOTION_ACTIVITIES) {
                emitted += PendingTimelineEvent(
                    tsMs = nowMs,
                    kind = KIND_ACTIVITY_EXIT,
                    label = "exit",
                    activity = currentActivity,
                )
            }
            currentActivity = norm
            currentSinceMs = nowMs
            emitted += PendingTimelineEvent(
                tsMs = nowMs,
                kind = KIND_ACTIVITY_ENTER,
                label = "enter",
                activity = norm,
            )
            return emitted
        }

        // EXIT of a motion activity
        if (currentActivity == norm) {
            currentActivity = ""
            currentSinceMs = 0L
            emitted += PendingTimelineEvent(
                tsMs = nowMs,
                kind = KIND_ACTIVITY_EXIT,
                label = "exit",
                activity = norm,
            )
        }
        return emitted
    }

    @Synchronized
    fun onStop(nowMs: Long): List<PendingTimelineEvent> {
        if (currentActivity in MOTION_ACTIVITIES && nowMs > 0L) {
            val prev = currentActivity
            currentActivity = ""
            currentSinceMs = 0L
            return listOf(
                PendingTimelineEvent(
                    tsMs = nowMs,
                    kind = KIND_ACTIVITY_EXIT,
                    label = "exit",
                    activity = prev,
                ),
            )
        }
        return emptyList()
    }

    companion object {
        const val KIND_ACTIVITY_ENTER = "activity"
        const val KIND_ACTIVITY_EXIT = "activity_exit"
        const val ACT_WALKING = "WALKING"
        const val ACT_RUNNING = "RUNNING"
        const val ACT_ON_BICYCLE = "ON_BICYCLE"
        const val ACT_IN_VEHICLE = "IN_VEHICLE"
        const val ACT_STILL = "STILL"

        val MOTION_ACTIVITIES = setOf(ACT_WALKING, ACT_RUNNING, ACT_ON_BICYCLE, ACT_IN_VEHICLE)

        fun normalizeActivity(raw: String): String = when (raw.trim().uppercase()) {
            ACT_WALKING -> ACT_WALKING
            ACT_RUNNING -> ACT_RUNNING
            ACT_ON_BICYCLE, "BIKING", "CYCLING" -> ACT_ON_BICYCLE
            ACT_IN_VEHICLE -> ACT_IN_VEHICLE
            ACT_STILL -> ACT_STILL
            else -> ""
        }

        fun fromDetectedActivityType(type: Int): String = when (type) {
            DetectedActivity.WALKING -> ACT_WALKING
            DetectedActivity.RUNNING -> ACT_RUNNING
            DetectedActivity.ON_BICYCLE -> ACT_ON_BICYCLE
            DetectedActivity.IN_VEHICLE -> ACT_IN_VEHICLE
            DetectedActivity.STILL -> ACT_STILL
            else -> ""
        }
    }
}

/**
 * Low-power Android hardware Sensor Hub ActivityRecognition Transition listener.
 *
 * Uses Google Play Services `requestActivityTransitionUpdates` (event-driven, zero polling,
 * near-zero battery) so NAS can distinguish zero-step cycling (`ON_BICYCLE`) and commuting
 * (`IN_VEHICLE`) from stationary strength/kettlebell workouts without turning on the band's
 * power-hungry on-wrist auto-workout gyro.
 *
 * Degrades silently if `ACTIVITY_RECOGNITION` permission is not granted or GMS is unavailable.
 */
class PhoneActivityMonitor(
    private val context: Context,
    private val onTimelineEvent: (PendingTimelineEvent) -> Unit,
) {
    private val tracker = PhoneActivityTracker()
    private val started = AtomicBoolean(false)
    private var receiver: BroadcastReceiver? = null
    private var pendingIntent: PendingIntent? = null

    @SuppressLint("MissingPermission")
    fun start() {
        val appCtx = context.applicationContext
        val hasPerm = BandBridgeController.hasActivityRecognitionPermission(appCtx)
        BandBridgeController.updateState { it.copy(activityRecognitionAuthorized = hasPerm) }
        if (!hasPerm) {
            Log.i(TAG, "ACTIVITY_RECOGNITION not granted yet; skipping transition registration")
            return
        }
        if (!started.compareAndSet(false, true)) return

        val filter = IntentFilter(ACTION_ACTIVITY_TRANSITION)
        val rec = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null || !ActivityTransitionResult.hasResult(intent)) return
                val result = ActivityTransitionResult.extractResult(intent) ?: return
                val nowMs = System.currentTimeMillis()
                for (ev in result.transitionEvents) {
                    val actName = PhoneActivityTracker.fromDetectedActivityType(ev.activityType)
                    if (actName.isEmpty()) continue
                    val isEnter = ev.transitionType == ActivityTransition.ACTIVITY_TRANSITION_ENTER
                    val emitted = tracker.onTransition(actName, isEnter, nowMs)
                    if (emitted.isNotEmpty()) {
                        Log.i(TAG, "ActivityTransition: $actName enter=$isEnter -> ${emitted.map { "${it.kind}:${it.activity}" }}")
                    }
                    for (item in emitted) {
                        onTimelineEvent(item)
                    }
                }
                BandBridgeController.updateState { it.copy(phoneActivityLabel = tracker.statusLabel()) }
            }
        }

        // Explicit package Intent is REQUIRED on Android 14+ (API 34+) when using FLAG_MUTABLE
        val intent = Intent(ACTION_ACTIVITY_TRANSITION).setPackage(appCtx.packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val pi = PendingIntent.getBroadcast(appCtx, REQ_CODE, intent, flags)

        val registered = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appCtx.registerReceiver(rec, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                appCtx.registerReceiver(rec, filter)
            }
            receiver = rec
            pendingIntent = pi
        }.isSuccess
        if (!registered) {
            started.set(false)
            return
        }

        val transitions = buildList {
            for (actType in listOf(
                DetectedActivity.WALKING,
                DetectedActivity.RUNNING,
                DetectedActivity.ON_BICYCLE,
                DetectedActivity.IN_VEHICLE,
                DetectedActivity.STILL,
            )) {
                add(
                    ActivityTransition.Builder()
                        .setActivityType(actType)
                        .setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_ENTER)
                        .build(),
                )
                add(
                    ActivityTransition.Builder()
                        .setActivityType(actType)
                        .setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_EXIT)
                        .build(),
                )
            }
        }
        val req = ActivityTransitionRequest(transitions)
        runCatching {
            ActivityRecognition.getClient(appCtx)
                .requestActivityTransitionUpdates(req, pi)
                .addOnSuccessListener {
                    Log.i(TAG, "Hardware ActivityRecognition transitions registered")
                }
                .addOnFailureListener { err ->
                    Log.w(TAG, "ActivityRecognition registration unavailable: ${err.message}")
                    stop()
                }
        }.onFailure { err ->
            Log.w(TAG, "ActivityRecognition client error: ${err.message}")
            stop()
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        if (!started.compareAndSet(true, false)) return
        val appCtx = context.applicationContext
        val pi = pendingIntent
        pendingIntent = null
        if (pi != null) {
            runCatching { ActivityRecognition.getClient(appCtx).removeActivityTransitionUpdates(pi) }
        }
        val rec = receiver
        receiver = null
        if (rec != null) {
            runCatching { appCtx.unregisterReceiver(rec) }
        }
        for (ev in tracker.onStop(System.currentTimeMillis())) {
            onTimelineEvent(ev)
        }
        BandBridgeController.updateState { it.copy(phoneActivityLabel = "") }
    }

    companion object {
        private const val TAG = "PhoneActivityMonitor"
        private const val ACTION_ACTIVITY_TRANSITION = "com.jason.homehub.band.ACTIVITY_TRANSITION"
        private const val REQ_CODE = 4105
    }
}
