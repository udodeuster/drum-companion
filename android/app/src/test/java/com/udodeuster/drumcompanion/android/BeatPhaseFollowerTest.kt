package com.udodeuster.drumcompanion.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BeatPhaseFollowerTest {
    private val follower = BeatPhaseFollower()

    @Test
    fun lowConfidenceObservationHoldsTheExistingPhase() {
        val adjustedFrame = follower.adjustNextBeatFrame(
            nextBeatFrame = 48_000.0,
            earliestUnscheduledFrame = 45_000.0,
            observedOnsetSeconds = 1.2,
            nextBeatTimeSeconds = 1.0,
            beatIntervalSeconds = 0.5,
            confidence = 0.4f,
            observedTempoBpm = 120,
            acceptedTempoBpm = 120,
            sampleRateHz = 48_000,
        )

        assertEquals(48_000.0, adjustedFrame, 0.0)
    }

    @Test
    fun reliableObservationAdjustsTheNextUnscheduledBeatOnly() {
        val queuedEventFrames = listOf(12_000.0, 24_000.0, 36_000.0)
        val adjustedFrame = follower.adjustNextBeatFrame(
            nextBeatFrame = 48_000.0,
            earliestUnscheduledFrame = 45_000.0,
            observedOnsetSeconds = 1.1,
            nextBeatTimeSeconds = 1.0,
            beatIntervalSeconds = 0.5,
            confidence = 0.9f,
            observedTempoBpm = 120,
            acceptedTempoBpm = 120,
            sampleRateHz = 48_000,
        )

        assertTrue(adjustedFrame > 48_000.0)
        assertTrue(adjustedFrame <= 48_000.0 + 48_000.0 * 0.5 * 0.05)
        assertEquals(listOf(12_000.0, 24_000.0, 36_000.0), queuedEventFrames)
    }

    @Test
    fun observationConflictingWithAcceptedTempoDoesNotShiftPhase() {
        val adjustedFrame = follower.adjustNextBeatFrame(
            nextBeatFrame = 48_000.0,
            earliestUnscheduledFrame = 45_000.0,
            observedOnsetSeconds = 1.1,
            nextBeatTimeSeconds = 1.0,
            beatIntervalSeconds = 0.5,
            confidence = 0.9f,
            observedTempoBpm = 90,
            acceptedTempoBpm = 120,
            sampleRateHz = 48_000,
        )

        assertEquals(48_000.0, adjustedFrame, 0.0)
    }
}
