package com.udodeuster.drumcompanion.android

import org.junit.Assert.assertEquals
import org.junit.Test

class InputDiagnosticTimelineTest {
    @Test
    fun timelineGroupsAndFreezesFirstFifteenSeconds() {
        val timeline = InputDiagnosticTimeline()
        timeline.observe(0.01f, 0.02f, false, 100.0)
        timeline.observe(0.03f, 0.02f, true, 100.5)
        timeline.observe(0.04f, 0.02f, false, 101.0)
        val firstSnapshot = timeline.snapshot()
        assertEquals(listOf(InputDiagnosticSecond(0.03f, 1, 1)), firstSnapshot)

        timeline.observe(0f, 0.02f, false, 115.0)
        timeline.observe(0.9f, 0.02f, true, 120.0)
        val result = timeline.snapshot()
        assertEquals(15, result.size)
        assertEquals(InputDiagnosticSecond(0.04f, 1, 0), result[1])
        assertEquals(InputDiagnosticSecond(0f, 0, 0), result[14])
        assertEquals(1, firstSnapshot.size)
        assertEquals(listOf(InputDiagnosticOnset(0.5, 0.03f)), timeline.onsetSnapshot())
    }
}
