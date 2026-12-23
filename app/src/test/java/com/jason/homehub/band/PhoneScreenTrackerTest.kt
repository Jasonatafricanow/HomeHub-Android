package com.jason.homehub.band

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneScreenTrackerTest {

    @Test
    fun ignoresBriefLockscreenNotificationPeeksUnder15Seconds() {
        val tracker = PhoneScreenTracker(minSessionMs = 15_000L)
        assertTrue(tracker.onScreenOn(10_000L).isEmpty())
        assertTrue(tracker.onConfirmElapsed(18_000L).isEmpty())
        // Turns off after only 6s -> zero events emitted
        assertTrue(tracker.onScreenOff(16_000L).isEmpty())
    }

    @Test
    fun emitsScreenOnAfter15sAndScreenOffWhenLocked() {
        val tracker = PhoneScreenTracker(minSessionMs = 15_000L)
        assertTrue(tracker.onScreenOn(100_000L).isEmpty())

        val onEvents = tracker.onConfirmElapsed(115_500L)
        assertEquals(1, onEvents.size)
        assertEquals(PhoneScreenTracker.KIND_SCREEN_ON, onEvents[0].kind)
        // Carries exact initial screen-on timestamp
        assertEquals(100_000L, onEvents[0].tsMs)

        // Duplicate confirm tick is a no-op
        assertTrue(tracker.onConfirmElapsed(130_000L).isEmpty())

        val offEvents = tracker.onScreenOff(250_000L)
        assertEquals(1, offEvents.size)
        assertEquals(PhoneScreenTracker.KIND_SCREEN_OFF, offEvents[0].kind)
        assertEquals(250_000L, offEvents[0].tsMs)
    }

    @Test
    fun emitsBothStartAndEndIfScreenOffOccursBeforeConfirmTickAfter15s() {
        val tracker = PhoneScreenTracker(minSessionMs = 15_000L)
        assertTrue(tracker.onScreenOn(500_000L).isEmpty())
        val both = tracker.onScreenOff(520_000L)
        assertEquals(2, both.size)
        assertEquals(PhoneScreenTracker.KIND_SCREEN_ON, both[0].kind)
        assertEquals(500_000L, both[0].tsMs)
        assertEquals(PhoneScreenTracker.KIND_SCREEN_OFF, both[1].kind)
        assertEquals(520_000L, both[1].tsMs)
    }
}
