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
