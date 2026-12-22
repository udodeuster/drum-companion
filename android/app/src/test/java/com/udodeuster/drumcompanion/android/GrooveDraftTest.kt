package com.udodeuster.drumcompanion.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GrooveDraftTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun editsAndReloadsAllTracksForEveryMeter() {
        val library = GrooveLibrary(temporaryFolder.root.resolve("grooves.json"))
        for (meter in GrooveMeter.entries) {
            var draft = GrooveDraft.create(meter).copy(name = meter.label)
            for (instrument in DrumInstrument.entries) {
                draft = draft.withStep(instrument, meter.stepsPerBar * 2 - 1, true)
            }
            draft = draft.copy(levels = draft.levels + (DrumInstrument.KICK to 0.4f))
            library.save(draft.toSavedGroove())
            val reloaded = GrooveDraft.fromSaved(library.list().single { it.id == draft.id })
            assertEquals(draft, reloaded)
            assertTrue(reloaded.tracks.values.all { it.last() })
        }
    }

    @Test
    fun meterChangeReportsTruncatedHitsAndKeepsRemainingSteps() {
        val draft = GrooveDraft.create(GrooveMeter.FOUR_FOUR)
            .withStep(DrumInstrument.KICK, 0, true)
            .withStep(DrumInstrument.SNARE, 15, true)
        assertEquals(1, draft.truncatedHitCount(GrooveMeter.THREE_FOUR))

        val shorter = draft.withMeter(GrooveMeter.THREE_FOUR)
        assertEquals(12, shorter.tracks.getValue(DrumInstrument.KICK).size)
        assertTrue(shorter.tracks.getValue(DrumInstrument.KICK)[0])
        val restoredLength = shorter.withMeter(GrooveMeter.FOUR_FOUR)
        assertFalse(restoredLength.tracks.getValue(DrumInstrument.SNARE)[15])
    }
}
