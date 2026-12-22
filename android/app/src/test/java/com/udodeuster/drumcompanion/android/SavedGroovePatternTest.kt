package com.udodeuster.drumcompanion.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedGroovePatternTest {
    @Test
    fun editorStepsHaveCorrectBarDurationAndRelaxedOffset() {
        for (meter in GrooveMeter.entries) {
            val pattern = SavedGroovePattern.fromDraft(GrooveDraft.create(meter))
            val expected = meter.beatsPerBar * 0.5
            assertEquals(expected, pattern.stepCount * pattern.stepDurationSeconds(120), 0.00001)
            assertEquals(
                if (meter == GrooveMeter.SIX_EIGHT) 0.0 else 0.025,
                pattern.stepOffsetSeconds(2, 120, GrooveFeel.RELAXED),
                0.00001,
            )
        }
    }

    @Test
    fun editedHitsAndTrackLevelsDriveTheMixer() {
        val samples = DrumSamples.fromPcm(
            DrumInstrument.entries.associateWith { floatArrayOf(0.5f, 0.5f) },
        )
        val draft = GrooveDraft.create(GrooveMeter.FOUR_FOUR)
            .withStep(DrumInstrument.KICK, 3, true)
            .withStep(DrumInstrument.COWBELL, 3, true)
        val pattern = SavedGroovePattern.fromDraft(
            draft.copy(levels = draft.levels + (DrumInstrument.COWBELL to 0.5f)),
        )
        val mixer = SampleMixer(samples)
        val frame = ShortArray(2)
        pattern.triggerStep(mixer, 2)
        mixer.writeFrame(frame, 0, 1f, false)
        assertEquals(0, frame[0].toInt())
        pattern.triggerStep(mixer, 3)
        mixer.writeFrame(frame, 0, 1f, false)
        assertEquals(0.82f, frame[0] / 32767f, 0.0001f)

        pattern.triggerStep(mixer, 3, kickOnly = true)
        mixer.writeFrame(frame, 0, 1f, false)
        assertEquals(0.72f, frame[0] / 32767f, 0.0001f)
        assertTrue(frame[0] == frame[1])
    }
}
