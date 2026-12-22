package com.udodeuster.drumcompanion.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class TempoControllerTest {
    @Test
    fun rejectsInvalidTempoRanges() {
        val controller = TempoController()

        assertThrows(IllegalArgumentException::class.java) {
            controller.setTempoRange(71, 140)
        }
        assertEquals(40, controller.minTempoBpm)
        assertEquals(140, controller.maxTempoBpm)
    }

    @Test
    fun rejectsAutomaticEstimatesOutsideConfiguredRange() {
        val controller = TempoController()
        controller.setTempoRange(50, 120)

        assertNull(controller.acceptEstimate(40))
        assertEquals(50, controller.minTempoBpm)
        assertEquals(120, controller.maxTempoBpm)
    }

    @Test
    fun manualOctaveCorrectionIsRetainedAgainstLaterAutomaticEstimate() {
        val controller = TempoController(isLocked = false)
        assertEquals(120, controller.acceptEstimate(120))

        assertEquals(60, controller.adjustOctave(0.5))
        assertEquals(60, controller.acceptEstimate(120))
    }

    @Test
    fun outOfRangeCorrectionLeavesAcceptedTempoUnchanged() {
        val controller = TempoController()
        controller.acceptEstimate(120)

        assertThrows(IllegalArgumentException::class.java) {
            controller.adjustOctave(2.0)
        }
        assertEquals(120, controller.acceptedTempoBpm)
    }
}
