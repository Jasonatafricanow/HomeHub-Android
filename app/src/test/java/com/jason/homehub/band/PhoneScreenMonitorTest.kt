package com.jason.homehub.band

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneScreenMonitorTest {

    private data class InteractiveChange(
        val isScreenOn: Boolean,
        val prevDurationMs: Long,
        val nowMs: Long,
    )

    @Test
    fun startRegistersOnceIsIdempotentAndSupportsStopRestart() {
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        var nowMs = 1_700_000_000_000L
        var registerCount = 0
        var unregisterCount = 0
        var interactive = false
        val changes = mutableListOf<InteractiveChange>()
        val events = mutableListOf<PendingTimelineEvent>()

        val monitor = PhoneScreenMonitor(
            scope = scope,
            onTimelineEvent = { events.add(it) },
            onScreenInteractiveChanged = { isOn, prevMs, ts -> changes.add(InteractiveChange(isOn, prevMs, ts)) },
            clockMs = { nowMs },
            isInteractiveProvider = { interactive },
            registerReceiverAction = {
                registerCount++
                { unregisterCount++ }
            },
        )

        try {
            // Stop before start is a no-op
            monitor.stop()
            assertEquals(0, registerCount)
            assertEquals(0, unregisterCount)

            // First start registers and initializes screen-off timestamp without notifying callback
            monitor.start()
            assertEquals(1, registerCount)
            assertFalse(monitor.isScreenOnNow())
            assertEquals(nowMs, monitor.screenOffSinceMs())
            assertTrue(changes.isEmpty())

            // Second start is a no-op (state lock prevents duplicate registration)
            nowMs += 5_000L
            monitor.start()
            assertEquals(1, registerCount)
            assertEquals(1_700_000_000_000L, monitor.screenOffSinceMs())

            // Stop unregisters once and is idempotent
            monitor.stop()
            monitor.stop()
            assertEquals(1, unregisterCount)

            // Restart after stop registers again and picks up new interactive state
            interactive = true
            nowMs += 10_000L
            monitor.start()
            assertEquals(2, registerCount)
            assertTrue(monitor.isScreenOnNow())
            assertEquals(0L, monitor.screenOffSinceMs())
            assertTrue(changes.isEmpty())

            monitor.stop()
            assertEquals(2, unregisterCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun broadcastsUpdateStateNotifyCallbackAndEmitTimelineEvents() {
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        var nowMs = 1_700_000_000_000L
        var dispatch: ((Boolean) -> Unit)? = null
        val changes = mutableListOf<InteractiveChange>()
        val events = mutableListOf<PendingTimelineEvent>()

        val monitor = PhoneScreenMonitor(
            scope = scope,
            onTimelineEvent = { events.add(it) },
            onScreenInteractiveChanged = { isOn, prevMs, ts -> changes.add(InteractiveChange(isOn, prevMs, ts)) },
            clockMs = { nowMs },
            isInteractiveProvider = { true },
            registerReceiverAction = { cb ->
                dispatch = cb
                { dispatch = null }
            },
        )

        try {
            monitor.start()
            assertNotNull(dispatch)
            assertTrue(monitor.isScreenOnNow())
            assertEquals(0L, monitor.screenOffSinceMs())
            assertTrue(changes.isEmpty())

            // Screen stays on for 20s then turns off -> emits ON+OFF timeline pair and callback
            val offAt = nowMs + 20_000L
            nowMs = offAt
            dispatch!!.invoke(false)

            assertFalse(monitor.isScreenOnNow())
            assertEquals(offAt, monitor.screenOffSinceMs())
            assertEquals(listOf(InteractiveChange(false, 20_000L, offAt)), changes)
            assertEquals(2, events.size)
            assertEquals(PhoneScreenTracker.KIND_SCREEN_ON, events[0].kind)
            assertEquals(PhoneScreenTracker.KIND_SCREEN_OFF, events[1].kind)

            // Screen stays off for 50m (quiet sleep) -> then wakes up
            val wakeAt = offAt + 50L * 60_000L
            nowMs = wakeAt
            dispatch!!.invoke(true)

            assertTrue(monitor.isScreenOnNow())
            assertEquals(0L, monitor.screenOffSinceMs())
            assertEquals(2, changes.size)
            assertEquals(InteractiveChange(true, 50L * 60_000L, wakeAt), changes[1])
            assertTrue(
                BandRadioPowerPolicy.shouldTriggerWakeCatchupSync(
                    screenOffDurationMs = changes[1].prevDurationMs,
                    lastRawSyncAtMs = wakeAt - 25L * 60_000L,
                    nowMs = wakeAt,
                ),
            )
        } finally {
            monitor.stop()
            scope.cancel()
        }
    }
}
