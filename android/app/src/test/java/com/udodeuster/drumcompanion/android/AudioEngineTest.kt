package com.udodeuster.drumcompanion.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AudioEngineTest {
    private val samples = DrumSamples.fromPcm(
        DrumInstrument.entries.associateWith { floatArrayOf(0f, 0f) },
    )

    @Test
    fun rejectsInvalidMasterLevel() {
        val engine = AudioEngine(onTempoEstimate = {}, onError = {}, onInputDiagnostics = {}, drumSamples = samples)

        for (level in listOf(-0.01f, 1.01f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) {
                engine.setMasterLevel(level)
            }
        }
        assertEquals(0.65f, engine.masterLevel, 0f)
    }

    @Test
    fun updatesPlaybackSettingsWithoutRecreatingTheEngine() {
        val engine = AudioEngine(onTempoEstimate = {}, onError = {}, onInputDiagnostics = {}, drumSamples = samples)
        val originalPattern = engine.groovePattern
        val settings = GrooveSettings(
            meter = GrooveMeter.THREE_FOUR,
            style = GrooveStyle.INDIE,
            feel = GrooveFeel.RELAXED,
            intensity = 0.1f,
            isMuted = true,
        )

        engine.setGrooveSettings(settings)
        engine.setMasterLevel(0.4f)

        assertEquals(settings, engine.groovePattern.settings)
        assertEquals(6, engine.groovePattern.steps.size)
        assertNotEquals(originalPattern.steps, engine.groovePattern.steps)
        assertEquals(0.4f, engine.masterLevel, 0f)

        val unmuted = settings.copy(isMuted = false)
        engine.setGrooveSettings(unmuted)
        assertEquals(unmuted, engine.groovePattern.settings)
        assertEquals(0.4f, engine.masterLevel, 0f)
    }
}
