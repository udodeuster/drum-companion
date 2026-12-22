package com.udodeuster.drumcompanion.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroovePauseControllerTest {
    @Test
    fun zeroBarTimeoutBeginsAfterTheOnsetTimestamp() {
        val controller = GroovePauseController(onsetTimeoutBars = 0)
        val atOnset = controller.update(1.0, 1.0, 120, 120, 0.9f)
        val afterOnset = controller.update(1.01, 1.0, null, 120, 0f)

        assertFalse(atOnset.timedOut)
        assertTrue(afterOnset.timedOut)
    }

    @Test
    fun onsetTimeoutIsMeasuredInBarsAndRetainsTheAcceptedTempo() {
        val controller = GroovePauseController(onsetTimeoutBars = 1)
        val active = controller.update(
            timestampSeconds = 0.5,
            onsetSeconds = 0.5,
            detectedTempoBpm = 120,
            acceptedTempoBpm = 120,
            confidence = 0.9f,
        )
        val beforeTimeout = controller.update(
            timestampSeconds = 2.49,
            onsetSeconds = 0.5,
            detectedTempoBpm = null,
            acceptedTempoBpm = 120,
            confidence = 0f,
        )
        val timedOut = controller.update(
            timestampSeconds = 2.5,
            onsetSeconds = 0.5,
            detectedTempoBpm = null,
            acceptedTempoBpm = 120,
            confidence = 0f,
        )

        assertFalse(active.timedOut)
        assertFalse(beforeTimeout.timedOut)
        assertTrue(timedOut.timedOut)
    }

    @Test
    fun ongoingAttacksKeepGrooveActiveWhenTempoBecomesUncertain() {
        val controller = GroovePauseController()
        controller.update(0.0, 0.0, 120, 120, 0.9f)

        for (second in 1..20) {
            val state = controller.update(second.toDouble(), second.toDouble(), null, 120, 0f)
            assertFalse("Detected activity at $second seconds must not be treated as a pause", state.timedOut)
            assertEquals(1f, state.intensityScale, 0f)
            assertFalse(state.kickOnly)
        }

        assertTrue(controller.update(22.0, 20.0, null, 120, 0f).timedOut)
    }

    @Test
    fun isolatedUncertainAttackDoesNotEndAnEstablishedPause() {
        val controller = GroovePauseController()
        controller.update(0.0, 0.0, 120, 120, 0.9f)
        assertTrue(controller.update(2.0, 0.0, null, 120, 0f).timedOut)

        val uncertain = controller.update(4.0, 4.0, null, 120, 0f)
        assertTrue(uncertain.timedOut)
        assertEquals(0.75f, uncertain.intensityScale, 0f)
        assertFalse(controller.update(5.0, 5.0, 120, 120, 0.9f).timedOut)
    }

    @Test
    fun lateUncertainAttackDoesNotHideAnElapsedPause() {
        val controller = GroovePauseController()
        controller.update(0.0, 0.0, 120, 120, 0.9f)

        assertTrue(controller.update(3.0, 3.0, null, 120, 0f).timedOut)
    }

    @Test
    fun trackerAndPauseControllerKeepPlayingThroughIrregularAttacks() {
        val tracker = TempoTracker()
        val controller = GroovePauseController()
        val attackFrames = mutableSetOf<Int>()
        for (frame in 0 until 400 step 50) attackFrames.add(frame)
        var frame = 400
        val gaps = listOf(31, 57, 73, 42, 63)
        var gapIndex = 0
        while (frame < 1800) {
            attackFrames.add(frame)
            frame += gaps[gapIndex++ % gaps.size]
        }

        var uncertainDuringPlaying = false
        for (index in 0 until 1800) {
            val seconds = index / 100.0
            val estimate = tracker.observe(if (index in attackFrames) 0.08f else 0.005f, seconds)
            val state = controller.update(seconds, estimate.lastOnsetSeconds, estimate.bpm, 120, estimate.confidence)
            if (index >= 400 && estimate.bpm == null) uncertainDuringPlaying = true
            assertFalse("The groove faded despite ongoing detected attacks at $seconds s", state.timedOut)
        }
        assertTrue("The test must exercise uncertain tempo", uncertainDuringPlaying)
    }

    @Test
    fun pauseFadesThenKeepsKickAndReliableInputRestoresFullGroove() {
        val controller = GroovePauseController()
        controller.update(
            timestampSeconds = 1.0,
            onsetSeconds = 1.0,
            detectedTempoBpm = 120,
            acceptedTempoBpm = 120,
            confidence = 0.9f,
        )

        val pauseStarted = controller.update(3.0, 1.0, null, 120, 0f)
        val faded = controller.update(5.0, 1.0, null, 120, 0f)
        val kickOnly = controller.update(13.0, 1.0, null, 120, 0f)
        val resumed = controller.update(14.0, 14.0, 120, 120, 0.9f)

        assertTrue(pauseStarted.timedOut)
        assertEquals(1f, pauseStarted.intensityScale, 0f)
        assertEquals(0.75f, faded.intensityScale, 0f)
        assertFalse(faded.kickOnly)
        assertTrue(kickOnly.kickOnly)
        assertFalse(resumed.timedOut)
        assertEquals(1f, resumed.intensityScale, 0f)
        assertFalse(resumed.kickOnly)
    }
}
