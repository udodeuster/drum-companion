package com.udodeuster.drumcompanion.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GroovePatternTest {
    @Test
    fun rejectsInvalidIntensity() {
        for (intensity in listOf(-0.01f, 1.01f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) {
                GrooveSettings(intensity = intensity)
            }
        }
    }

    @Test
    fun everyMeterAndStyleProducesItsOwnPattern() {
        for (meter in GrooveMeter.options) {
            val patterns = GrooveStyle.options.map { style ->
                GroovePatternGenerator.generate(GrooveSettings(meter, style))
            }

            assertTrue(patterns.all { it.steps.size == meter.stepsPerBar })
            assertEquals(GrooveStyle.options.size, patterns.map { it.steps }.toSet().size)
        }
    }

    @Test
    fun meterDefinesTheCorrectStepAndBarDurations() {
        val expectedBarDurations = mapOf(
            GrooveMeter.THREE_FOUR to 1.5,
            GrooveMeter.FOUR_FOUR to 2.0,
            GrooveMeter.SIX_EIGHT to 1.0,
        )

        for ((meter, expectedBarDuration) in expectedBarDurations) {
            val pattern = GroovePatternGenerator.generate(GrooveSettings(meter))
            val stepDuration = meter.stepDurationSeconds(120)

            assertEquals(expectedBarDuration, stepDuration * pattern.steps.size, 0.0001)
        }

        assertNotEquals(
            GrooveMeter.THREE_FOUR.stepDurationSeconds(120),
            GrooveMeter.SIX_EIGHT.stepDurationSeconds(120),
            0.0001,
        )
    }

    @Test
    fun intensityChangesPatternDensityAndRelaxedFeelOffsetsOnlyOffbeats() {
        val fullIntensity = GroovePatternGenerator.generate(
            GrooveSettings(intensity = 1f),
        )
        val silentIntensity = GroovePatternGenerator.generate(
            GrooveSettings(intensity = 0f),
        )
        val tight = GroovePatternGenerator.generate(
            GrooveSettings(feel = GrooveFeel.TIGHT),
        )
        val relaxed = GroovePatternGenerator.generate(
            GrooveSettings(feel = GrooveFeel.RELAXED),
        )
        val relaxedAgain = GroovePatternGenerator.generate(
            GrooveSettings(feel = GrooveFeel.RELAXED),
        )
        val relaxedSixEight = GroovePatternGenerator.generate(
            GrooveSettings(meter = GrooveMeter.SIX_EIGHT, feel = GrooveFeel.RELAXED),
        )

        assertTrue(fullIntensity.steps.any { it.kick || it.snare || it.hat })
        assertTrue(silentIntensity.steps.none { it.kick || it.snare || it.hat })
        assertEquals(0.0, tight.stepOffsetSeconds(1, 96), 0.0)
        assertEquals(0.03125, relaxed.stepOffsetSeconds(1, 96), 0.00001)
        assertEquals(0.0, relaxed.stepOffsetSeconds(2, 96), 0.0)
        assertTrue(relaxed.steps[1].ghostSnare)
        assertTrue(relaxed.steps[5].ghostSnare)
        assertEquals(relaxed, relaxedAgain)
        assertTrue(tight.steps.none { it.ghostSnare })
        assertEquals(0.0, relaxedSixEight.stepOffsetSeconds(1, 96), 0.0)
    }

    @Test
    fun indiePatternUsesAnOffbeatKickToDistinguishItFromRockAndFolk() {
        val indie = GroovePatternGenerator.generate(
            GrooveSettings(style = GrooveStyle.INDIE),
        )
        val kickSteps = indie.steps.mapIndexedNotNull { index, step ->
            index.takeIf { step.kick }
        }

        assertEquals(listOf(0, 3, 4, 7), kickSteps)
    }
}
