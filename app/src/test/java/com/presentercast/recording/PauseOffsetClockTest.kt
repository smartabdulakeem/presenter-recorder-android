package com.presentercast.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PauseOffsetClockTest {

    @Test
    fun adjustPtsProducesContinuousMonotonicTimestampsAcrossMultiplePauses() {
        val clock = PauseOffsetClock()
        clock.start(1_000_000L)

        val frame1 = clock.adjustPtsUs(1_500_000L)
        assertNotNull(frame1)
        assertEquals(500_000L, frame1)

        clock.pause(2_000_000L)
        assertTrue(clock.isPaused())
        assertNull(clock.adjustPtsUs(3_000_000L))

        clock.resume(5_000_000L)
        assertFalse(clock.isPaused())

        val frame2 = clock.adjustPtsUs(5_100_000L)
        assertNotNull(frame2)
        assertEquals(600_000L, frame2!! - frame1!!)

        clock.pause(6_000_000L)
        assertTrue(clock.isPaused())
        assertNull(clock.adjustPtsUs(7_000_000L))

        clock.resume(8_000_000L)
        assertFalse(clock.isPaused())

        val frame3 = clock.adjustPtsUs(8_200_000L)
        assertNotNull(frame3)
        assertEquals(1_100_000L, frame3!! - frame2)
    }

    @Test
    fun repeatedPauseOrResumeIsIdempotent() {
        val clock = PauseOffsetClock()
        clock.start(1_000_000L)

        // Repeated resume while already active has no effect
        clock.resume(1_200_000L)
        clock.resume(1_300_000L)
        assertFalse(clock.isPaused())
        assertEquals(500_000L, clock.adjustPtsUs(1_500_000L))

        // Repeated pause retains the original pause timestamp (2_000_000L)
        clock.pause(2_000_000L)
        clock.pause(3_500_000L)
        assertTrue(clock.isPaused())
        assertNull(clock.adjustPtsUs(4_000_000L))

        // Repeated resume retains the original resume timestamp (5_000_000L)
        clock.resume(5_000_000L)
        clock.resume(7_000_000L)
        assertFalse(clock.isPaused())

        // Total paused time must be 3_000_000L (5_000_000L - 2_000_000L)
        assertEquals(3_100_000L, clock.adjustPtsUs(7_100_000L))
    }

    @Test
    fun outOfOrderTimestampNeverGoesBackwards() {
        val clock = PauseOffsetClock()
        clock.start(1_000_000L)

        val first = clock.adjustPtsUs(1_500_000L)!!
        assertEquals(500_000L, first)

        // Older and duplicate timestamps must still advance strictly monotonically
        val outOfOrder = clock.adjustPtsUs(1_400_000L)!!
        assertTrue(outOfOrder >= first + 1L)

        val duplicate = clock.adjustPtsUs(1_400_000L)!!
        assertTrue(duplicate >= outOfOrder + 1L)
    }

    @Test
    fun returnsNullBeforeStart() {
        val clock = PauseOffsetClock()
        assertFalse(clock.isPaused())
        assertNull(clock.adjustPtsUs(1_000_000L))

        clock.pause(1_200_000L)
        assertFalse(clock.isPaused())
        assertNull(clock.adjustPtsUs(1_500_000L))

        clock.resume(1_800_000L)
        assertFalse(clock.isPaused())
        assertNull(clock.adjustPtsUs(2_000_000L))
    }

    @Test
    fun longRecordingBeyond120SecondsPreservesHardwarePtsWhileWrongEpochFallsBack() {
        val clock = PauseOffsetClock()
        val startClockUs = 500_000_000L
        clock.start(startClockUs)

        // Advance > 120 seconds (plus a 70-second pause) into the recording
        clock.pause(startClockUs + 20_000_000L)
        clock.resume(startClockUs + 90_000_000L)

        val nowUs = startClockUs + 150_000_000L
        val hardwareRawPtsUs = nowUs - 16_667L
        val normalizedHardwarePts = ScreenRecorderEngine.normalizeVideoPtsUs(
            rawPtsUs = hardwareRawPtsUs,
            nowUs = nowUs
        )
        assertEquals(hardwareRawPtsUs, normalizedHardwarePts)

        val adjusted = clock.adjustPtsUs(normalizedHardwarePts)
        assertEquals(80_000_000L - 16_667L, adjusted)

        // Genuine wrong-epoch or non-positive timestamps fall back to current monotonic clock
        assertEquals(
            nowUs,
            ScreenRecorderEngine.normalizeVideoPtsUs(rawPtsUs = 16_667L, nowUs = nowUs)
        )
        assertEquals(
            nowUs,
            ScreenRecorderEngine.normalizeVideoPtsUs(rawPtsUs = 0L, nowUs = nowUs)
        )
    }
}
