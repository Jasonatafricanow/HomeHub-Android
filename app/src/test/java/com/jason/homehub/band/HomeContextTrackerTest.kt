package com.jason.homehub.band

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeContextTrackerTest {

    @Test
    fun briefWifiBlipDoesNotEmitFalseOuting() {
        val tracker = HomeContextTracker(exitDebounceMs = 90_000L)
        // Baseline initialization at home emits nothing
        assertTrue(tracker.onReachabilitySample(homeLanReachable = true, nowMs = 1_000_000L).isEmpty())
        assertEquals(HomePresence.HOME, tracker.presence)
        assertEquals("在家", tracker.statusLabel())

        // Wi-Fi drops at t=1_100_000 -> enters pending exit state without emitting
        assertTrue(tracker.onReachabilitySample(homeLanReachable = false, nowMs = 1_100_000L).isEmpty())
        assertTrue(tracker.hasPendingExit())
        assertEquals(HomePresence.HOME, tracker.presence)

        // Still unreachable 45s later -> still pending
        assertTrue(tracker.onReachabilitySample(homeLanReachable = false, nowMs = 1_145_000L).isEmpty())
        assertTrue(tracker.hasPendingExit())

        // Wi-Fi recovers at 60s -> cancels pending exit, ZERO events emitted
        assertTrue(tracker.onReachabilitySample(homeLanReachable = true, nowMs = 1_160_000L).isEmpty())
        assertFalse(tracker.hasPendingExit())
        assertEquals(HomePresence.HOME, tracker.presence)
    }

    @Test
    fun confirmedDepartureUsesOriginalTimestampAndReturnEmitsHomeEnter() {
        val tracker = HomeContextTracker(exitDebounceMs = 90_000L)
        tracker.onReachabilitySample(true, 1_000_000L)

        // Leave home at t=2_000_000
        assertTrue(tracker.onReachabilitySample(false, 2_000_000L).isEmpty())
        // Confirmed 95s later -> emits wifi_home_exit stamped at 2_000_000!
        val exitEvents = tracker.onReachabilitySample(false, 2_095_000L)
        assertEquals(1, exitEvents.size)
        assertEquals(HomeContextTracker.KIND_HOME_EXIT, exitEvents[0].kind)
        assertEquals(2_000_000L, exitEvents[0].tsMs)
        assertEquals(HomePresence.AWAY, tracker.presence)
        assertEquals("外出", tracker.statusLabel())
        assertFalse(tracker.hasPendingExit())

        // Further away samples do not re-emit exit
        assertTrue(tracker.onReachabilitySample(false, 2_300_000L).isEmpty())

        // Return home at t=3_500_000 -> emits wifi_home_enter
        val enterEvents = tracker.onReachabilitySample(true, 3_500_000L)
        assertEquals(1, enterEvents.size)
        assertEquals(HomeContextTracker.KIND_HOME_ENTER, enterEvents[0].kind)
        assertEquals(3_500_000L, enterEvents[0].tsMs)
        assertEquals(HomePresence.HOME, tracker.presence)
    }

    @Test
    fun serviceRestartWhileAwayStillEmitsHomeEnterOnReturn() {
        val restored = HomeContextTracker(initialPresence = HomePresence.fromStored("AWAY"))
        assertEquals(HomePresence.AWAY, restored.presence)
        val ev = restored.onReachabilitySample(true, 5_000_000L)
        assertEquals(1, ev.size)
        assertEquals(HomeContextTracker.KIND_HOME_ENTER, ev[0].kind)
        assertEquals(5_000_000L, ev[0].tsMs)
    }

    @Test
    fun dozeInconclusiveHoldsHomePresenceAndCancelsPendingExit() {
        val tracker = HomeContextTracker(exitDebounceMs = 90_000L)
        assertTrue(tracker.onProbeOutcome(LanProbeOutcome.HOME_REACHABLE, 1_000_000L).isEmpty())
        assertEquals(HomePresence.HOME, tracker.presence)

        // Overnight Doze blocks LAN sockets for hours -> must NEVER emit wifi_home_exit
        assertTrue(tracker.onProbeOutcome(LanProbeOutcome.INCONCLUSIVE_DOZE, 2_000_000L).isEmpty())
        assertTrue(tracker.onProbeOutcome(LanProbeOutcome.INCONCLUSIVE_DOZE, 5_000_000L).isEmpty())
        assertFalse(tracker.hasPendingExit())
        assertEquals(HomePresence.HOME, tracker.presence)

        // Even if an exit was pending, Doze cancels it rather than fabricating a nighttime outing
        assertTrue(tracker.onProbeOutcome(LanProbeOutcome.AWAY_CONFIRMED, 6_000_000L).isEmpty())
        assertTrue(tracker.hasPendingExit())
        assertTrue(tracker.onProbeOutcome(LanProbeOutcome.INCONCLUSIVE_DOZE, 6_120_000L).isEmpty())
        assertFalse(tracker.hasPendingExit())
        assertEquals(HomePresence.HOME, tracker.presence)

        // Genuine cellular departure still confirms cleanly after 90s debounce
        assertTrue(tracker.onProbeOutcome(LanProbeOutcome.AWAY_CONFIRMED, 7_000_000L).isEmpty())
        val evs = tracker.onProbeOutcome(LanProbeOutcome.AWAY_CONFIRMED, 7_095_000L)
        assertEquals(1, evs.size)
        assertEquals(HomeContextTracker.KIND_HOME_EXIT, evs[0].kind)
        assertEquals(HomePresence.AWAY, tracker.presence)
    }

    @Test
    fun timelineEventQueueDeduplicatesAndParsesHostPort() {
        val e1 = PendingTimelineEvent(1_000L, "wifi_home_exit", label = "home_lan")
        val e2 = PendingTimelineEvent(2_000L, "wifi_home_enter", label = "home_lan")
        val q1 = TimelineEventQueue.enqueue("", listOf(e1, e1))
        val q2 = TimelineEventQueue.enqueue(q1, listOf(e2))
        val parsed = TimelineEventQueue.parse(q2)
        assertEquals(2, parsed.size)
        assertEquals("wifi_home_exit", parsed[0].kind)
        assertEquals("wifi_home_enter", parsed[1].kind)

        val payload = TimelineEventQueue.toUploadPayload(parsed)
        assertEquals(2, payload.getJSONArray("events").length())

        assertEquals("192.0.2.10" to 8780, TimelineEventQueue.parseHostPort("http://192.0.2.10:8780"))
        assertEquals("192.0.2.10" to 80, TimelineEventQueue.parseHostPort("http://192.0.2.10"))
        assertEquals("nas.local" to 443, TimelineEventQueue.parseHostPort("https://nas.local/foo"))
        assertNull(TimelineEventQueue.parseHostPort(""))
    }
}
