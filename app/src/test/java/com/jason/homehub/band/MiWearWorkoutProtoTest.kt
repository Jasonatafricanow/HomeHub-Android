package com.jason.homehub.band

import dev.miband11.bridge.MiWearProto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MiWearWorkoutProtoTest {

    @Test
    fun decodeWorkoutOpenAndEncodeReplyRoundTrip() {
        // Watch -> Phone: WorkoutOpenWatch(sport=1 outdoor running, supportedVersions=2, mainSport=1)
        val openBody = MiWearProto.pbVarint(1, 1L) + MiWearProto.pbVarint(2, 2L) + MiWearProto.pbVarint(3, 1L)
        val cmdBytes = MiWearProto.encodeCommand(
            MiWearProto.CMD_TYPE_HEALTH,
            MiWearProto.HEALTH_SUBTYPE_WORKOUT_OPEN,
            health = MiWearProto.pbBytes(25, openBody),
        )
        val decoded = MiWearProto.decodeCommand(cmdBytes)
        assertEquals(MiWearProto.CMD_TYPE_HEALTH, decoded.cmdType)
        assertEquals(MiWearProto.HEALTH_SUBTYPE_WORKOUT_OPEN, decoded.subtype)
        val req = MiWearProto.decodeWorkoutOpen(decoded.healthBytes!!)
        assertNotNull(req)
        assertEquals(1, req!!.sport)
        assertEquals(2, req.supportedVersions)

        // Phone -> Watch: WorkoutOpenReply(code=0 OK, selectedVersion=2, gpsAccuracy=2 HIGH)
        val replyBytes = MiWearProto.encodeWorkoutOpenReply(
            code = MiWearProto.WORKOUT_OPEN_OK,
            selectedVersion = 2,
            gpsAccuracy = MiWearProto.GPS_ACCURACY_HIGH,
        )
        val repCmd = MiWearProto.decodeCommand(replyBytes)
        assertEquals(MiWearProto.CMD_TYPE_HEALTH, repCmd.cmdType)
        assertEquals(MiWearProto.HEALTH_SUBTYPE_WORKOUT_OPEN, repCmd.subtype)
        val repFields = MiWearProto.parseFields(MiWearProto.parseFields(repCmd.healthBytes!!)[26]!!.single().bytes)
        assertEquals(0L, repFields[1]!!.single().varint)
        assertEquals(2L, repFields[2]!!.single().varint)
        assertEquals(2L, repFields[3]!!.single().varint)
    }

    @Test
    fun decodeWorkoutStatusV1AndV2AndEncodeLocation() {
        // V1 status: finished (status=3, sport=1, ts=1797400000)
        val st1 = MiWearProto.pbVarint(1, 1797400000L) + MiWearProto.pbVarint(3, 1L) + MiWearProto.pbVarint(4, 3L)
        val ev1 = MiWearProto.decodeWorkoutStatus(MiWearProto.pbBytes(20, st1))
        assertNotNull(ev1)
        assertTrue(ev1!!.isFinished)
        assertEquals(1, ev1.sport)

        // V2 status: started (status=0, ts=1797400100, sport.type=6)
        val st2 = MiWearProto.pbVarint(1, 0L) + MiWearProto.pbVarint(2, 1797400100L) +
            MiWearProto.pbBytes(3, MiWearProto.pbVarint(1, 6L))
        val ev2 = MiWearProto.decodeWorkoutStatusV2(MiWearProto.pbBytes(24, st2))
        assertNotNull(ev2)
        assertTrue(ev2!!.isStarted)
        assertEquals(6, ev2.sport)

        // WorkoutLocation (8, 48): health field 40 with IEEE754 double lon/lat/alt
        val locBytes = MiWearProto.encodeWorkoutLocation(
            timestampSec = 1797400105L,
            latitude = 31.230416,
            longitude = 121.473701,
            altitude = 12.5,
            speedMps = 3.2f,
            bearingDeg = 180.0f,
            accuracyM = 5.0f,
        )
        val locCmd = MiWearProto.decodeCommand(locBytes)
        assertEquals(MiWearProto.CMD_TYPE_HEALTH, locCmd.cmdType)
        assertEquals(MiWearProto.HEALTH_SUBTYPE_WORKOUT_LOCATION, locCmd.subtype)
        val locFields = MiWearProto.parseFields(MiWearProto.parseFields(locCmd.healthBytes!!)[40]!!.single().bytes)
        assertEquals(2L, locFields[1]!!.single().varint)
        assertEquals(1797400105L, locFields[2]!!.single().varint)
        val lon = ByteBuffer.wrap(locFields[3]!!.single().bytes).order(ByteOrder.LITTLE_ENDIAN).double
        val lat = ByteBuffer.wrap(locFields[4]!!.single().bytes).order(ByteOrder.LITTLE_ENDIAN).double
        assertEquals(121.473701, lon, 1e-6)
        assertEquals(31.230416, lat, 1e-6)
    }

    @Test
    fun workoutPauseResumeAndGpsFixQualityGate() {
        val paused = MiWearProto.WorkoutStatusEvent(status = 1, sport = 2, timestampSec = 1797466036L, isV2 = true)
        assertTrue(paused.isPaused)
        assertFalse(paused.isStarted)
        assertFalse(paused.isFinished)

        val resumed = MiWearProto.WorkoutStatusEvent(status = 2, sport = 2, timestampSec = 1797466041L, isV2 = true)
        assertTrue(resumed.isResumed)
        assertFalse(resumed.isPaused)

        val nowMs = 1_797_466_050_000L
        // Fresh accurate fix passes
        assertTrue(BandWorkoutGpsBridge.isFixAcceptable(nowMs - 1000L, nowMs, nowMs - 2000L, 6.5f))
        // Duplicate or older timestamp rejected (kills stale cached frames)
        assertFalse(BandWorkoutGpsBridge.isFixAcceptable(nowMs - 2000L, nowMs, nowMs - 2000L, 4.0f))
        assertFalse(BandWorkoutGpsBridge.isFixAcceptable(nowMs - 3000L, nowMs, nowMs - 2000L, 4.0f))
        // Stale fix > 10s rejected
        assertFalse(BandWorkoutGpsBridge.isFixAcceptable(nowMs - 12_000L, nowMs, 0L, 5.0f))
        // Poor accuracy > 25m rejected for streaming
        assertFalse(BandWorkoutGpsBridge.isFixAcceptable(nowMs - 500L, nowMs, 0L, 28.0f))
        assertTrue(
            BandWorkoutGpsBridge.isFixAcceptable(
                nowMs - 500L,
                nowMs,
                0L,
                28.0f,
                maxAccuracyM = BandWorkoutGpsBridge.MAX_INITIAL_LOCK_ACCURACY_M,
            ),
        )

        // Walking speed spike gate (>8.0 km/h over 1-3s rejected, normal 5 km/h accepted)
        assertFalse(
            BandWorkoutGpsBridge.isWalkingSpeedSpike(
                prevLat = 31.23000,
                prevLon = 121.47000,
                prevTimeMs = nowMs - 1000L,
                curLat = 31.230012, // ~1.33 m/s = 4.8 km/h
                curLon = 121.47000,
                curTimeMs = nowMs,
            ),
        )
        assertTrue(
            BandWorkoutGpsBridge.isWalkingSpeedSpike(
                prevLat = 31.23000,
                prevLon = 121.47000,
                prevTimeMs = nowMs - 1000L,
                curLat = 31.230030, // ~3.33 m/s = 12.0 km/h doorway spike!
                curLon = 121.47000,
                curTimeMs = nowMs,
            ),
        )
    }

    @Test
    fun walkingGpsFilterDropsIsolatedDoorwaySpikeButStreamsSustainedJoggingAt1Hz() {
        val filter = BandWorkoutGpsBridge.WalkingGpsFilter()
        val t0 = 1_797_644_300_000L
        var lat = 30.39700
        val lon = 120.26300

        // 1. Normal walking fixes accepted at 1 Hz
        assertTrue(filter.evaluate(lat, lon, t0, 4.0f, 1.3f).accepted)
        lat += 0.000012
        assertTrue(filter.evaluate(lat, lon, t0 + 1_000L, 4.0f, 1.3f).accepted)

        // 2. Isolated 1-second doorway spike (~12 km/h) rejected cleanly, next normal fix accepted
        assertFalse(filter.evaluate(lat + 0.000030, lon, t0 + 2_000L, 5.0f, 3.3f).accepted)
        lat += 0.000024
        assertTrue(filter.evaluate(lat, lon, t0 + 3_000L, 4.0f, 1.3f).accepted)

        // 3. Sustained smooth jogging (~9.6 km/h = 2.67 m/s, acc=3.8m) confirms after 1 fix and streams 1 Hz!
        var jogAccepted = 0
        for (i in 1..10) {
            lat += 0.000024 // ~2.67 m/s
            val res = filter.evaluate(lat, lon, t0 + (3 + i) * 1_000L, 3.8f, 2.67f)
            if (res.accepted) {
                jogAccepted += 1
                assertEquals(BandWorkoutGpsBridge.WALKING_JOG_MAX_SPEED_MPS, res.speedCeilingMps, 0.001f)
            }
        }
        // Only the very first fast fix is held for confirmation; the remaining 9 consecutive 1 Hz fixes MUST pass
        assertEquals(9, jogAccepted)

        // 4. Brisk walking (~7.0 km/h) for 3s MUST decay jogModeActive so a subsequent doorway spike is dropped!
        for (i in 1..3) {
            lat += 0.0000175 // ~1.94 m/s = 7.0 km/h
            assertTrue(filter.evaluate(lat, lon, t0 + (13 + i) * 1_000L, 4.0f, 1.94f).accepted)
        }
        assertFalse(filter.evaluate(lat + 0.000032, lon, t0 + 17_000L, 5.0f, 3.5f).accepted)

        // 5. >4s GPS outage re-anchors conservatively at walking speed ceiling (8.0 km/h, not 16.2 km/h)
        val afterGap = filter.evaluate(lat + 0.000090, lon, t0 + 23_000L, 20.0f, 4.2f)
        assertTrue(afterGap.accepted)
        assertEquals(BandWorkoutGpsBridge.WALKING_MAX_SPEED_MPS, afterGap.speedCeilingMps, 0.001f)

        // 6. Poor-accuracy jump (>12m acc) at 11 km/h is still dropped instead of triggering jog mode
        filter.reset()
        assertTrue(filter.evaluate(30.39700, lon, t0, 4.0f, 1.3f).accepted)
        assertFalse(filter.evaluate(30.397028, lon, t0 + 1_000L, 18.0f, 3.1f).accepted)
        assertFalse(filter.evaluate(30.397056, lon, t0 + 2_000L, 18.0f, 3.1f).accepted)
    }
}
