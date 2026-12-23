package com.jason.homehub.band

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneActivityTrackerTest {

    @Test
    fun emitsCyclingEnterAndStillExitWithoutDuplicates() {
        val tracker = PhoneActivityTracker()
        val t0 = 1_797_510_000_000L

        val e1 = tracker.onTransition("ON_BICYCLE", isEnter = true, nowMs = t0)
        assertEquals(1, e1.size)
        assertEquals("activity", e1[0].kind)
        assertEquals("ON_BICYCLE", e1[0].activity)
        assertEquals("骑行", tracker.statusLabel())

        // Duplicate enter is ignored
        assertTrue(tracker.onTransition("ON_BICYCLE", isEnter = true, nowMs = t0 + 10_000L).isEmpty())

        // Switching directly to WALKING closes ON_BICYCLE then opens WALKING
        val e2 = tracker.onTransition("WALKING", isEnter = true, nowMs = t0 + 600_000L)
        assertEquals(2, e2.size)
        assertEquals("activity_exit", e2[0].kind)
        assertEquals("ON_BICYCLE", e2[0].activity)
        assertEquals("activity", e2[1].kind)
        assertEquals("WALKING", e2[1].activity)

        // Entering STILL closes WALKING
        val e3 = tracker.onTransition("STILL", isEnter = true, nowMs = t0 + 900_000L)
        assertEquals(1, e3.size)
        assertEquals("activity_exit", e3[0].kind)
        assertEquals("WALKING", e3[0].activity)
        assertEquals("静止", tracker.statusLabel())
    }

    @Test
    fun timelineEventQueueRoundTripsActivityField() {
        val ev = PendingTimelineEvent(
            tsMs = 1_797_510_000_000L,
            kind = "activity",
            label = "enter",
            activity = "ON_BICYCLE",
        )
        val encoded = TimelineEventQueue.enqueue("", listOf(ev))
        val parsed = TimelineEventQueue.parse(encoded)
        assertEquals(1, parsed.size)
        assertEquals("ON_BICYCLE", parsed[0].activity)
        val payload = TimelineEventQueue.toUploadPayload(parsed)
        val arr = payload.getJSONArray("events")
        assertEquals("ON_BICYCLE", arr.getJSONObject(0).getString("activity"))
    }
}
