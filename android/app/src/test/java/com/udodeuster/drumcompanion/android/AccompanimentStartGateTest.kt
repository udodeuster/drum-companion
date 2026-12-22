package com.udodeuster.drumcompanion.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class AccompanimentStartGateTest {
    @Test
    fun waitsSilentlyUntilReliablePulseAndStartsOnTheNextBeat() {
        val gate = AccompanimentStartGate()
        val output = shortArrayOf(123, -456, 789, -123)
        assertNull(gate.prepareBlock(output, 4_000, 10.0, 1_000))
        assertArrayEquals(shortArrayOf(0, 0, 0, 0), output)

        gate.acceptReliablePulse(onsetSeconds = 13.8, tempoBpm = 120)
        assertEquals(4_300.0, gate.firstBeatFrame(4_000, 10.0, 1_000)!!, 0.00001)
    }

    @Test
    fun keepsTheOriginalStartAnchorAfterLaterPulseUpdates() {
        val gate = AccompanimentStartGate()
        gate.acceptReliablePulse(10.0, 120)
        gate.acceptReliablePulse(10.4, 90)
        assertEquals(500.0, gate.firstBeatFrame(400, 10.0, 1_000)!!, 0.00001)
    }

    @Test
    fun newSessionRequiresANewPulse() {
        val previousSession = AccompanimentStartGate()
        previousSession.acceptReliablePulse(10.0, 120)
        val resumedSession = AccompanimentStartGate()
        assertNull(resumedSession.firstBeatFrame(0, 20.0, 1_000))
    }
}
