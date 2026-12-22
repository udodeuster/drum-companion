package com.udodeuster.drumcompanion.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.json.JSONObject

class GrooveLibraryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun groove(name: String, meter: GrooveMeter = GrooveMeter.FOUR_FOUR): SavedGroove {
        val tracks = DrumInstrument.entries.associateWith {
            List(meter.stepsPerBar * 2) { index -> it == DrumInstrument.KICK && index == 0 }
        }
        val levels = DrumInstrument.entries.associateWith { 0.75f }
        return SavedGroove.create(name, meter, tracks, levels)
    }

    @Test
    fun savesAndReloadsGroovesForEveryMeterAndDeletesById() {
        val file = temporaryFolder.root.resolve("grooves.json")
        val library = GrooveLibrary(file)
        assertTrue(library.list().isEmpty())
        assertFalse(file.exists())

        val grooves = GrooveMeter.entries.map { groove(it.label, it) }
        grooves.forEach { library.save(it) }
        val reloaded = GrooveLibrary(file).list()
        assertEquals(grooves.map { it.id }, reloaded.map { it.id })
        for ((expected, actual) in grooves.zip(reloaded)) {
            assertEquals(expected.name, actual.name)
            assertEquals(expected.meter, actual.meter)
            assertEquals(expected.tracks, actual.tracks)
            assertEquals(expected.levels, actual.levels)
        }

        library.delete(grooves[1].id)
        assertEquals(listOf(grooves[0].id, grooves[2].id), GrooveLibrary(file).list().map { it.id })
        assertThrows(IllegalArgumentException::class.java) { library.delete(grooves[1].id) }
    }

    @Test
    fun rejectsDuplicateNamesButAllowsUpdatingTheSameGroove() {
        val file = temporaryFolder.root.resolve("grooves.json")
        val library = GrooveLibrary(file)
        val first = groove("Verse")
        library.save(first)
        val original = file.readText()
        assertThrows(IllegalArgumentException::class.java) { library.save(groove("verse")) }
        assertEquals(original, file.readText())

        val updated = SavedGroove(first.id, "Chorus", first.meter, first.tracks, first.levels)
        library.save(updated)
        assertEquals(listOf("Chorus"), GrooveLibrary(file).list().map { it.name })
    }

    @Test
    fun rejectsMalformedOrUnsupportedLibrariesWithoutOverwritingThem() {
        val file = temporaryFolder.root.resolve("grooves.json")
        val library = GrooveLibrary(file)
        for (contents in listOf(
            "{",
            """{"version":2,"grooves":[]}""",
            """{"version":1,"grooves":[{}]}""",
            """{"version":1,"grooves":[]} trailing""",
        )) {
            file.writeText(contents)
            assertThrows(GrooveLibraryException::class.java) { library.list() }
            assertThrows(GrooveLibraryException::class.java) { library.save(groove("Verse")) }
            assertEquals(contents, file.readText())
        }
    }

    @Test
    fun rejectsInvalidTrackStepsWithoutCoercingOrOverwriting() {
        val file = temporaryFolder.root.resolve("grooves.json")
        val library = GrooveLibrary(file)
        library.save(groove("Verse"))
        val document = JSONObject(file.readText())
        document.getJSONArray("grooves").getJSONObject(0)
            .getJSONObject("tracks").getJSONArray("kick").put(0, "true")
        val malformed = document.toString()
        file.writeText(malformed)

        assertThrows(GrooveLibraryException::class.java) { library.list() }
        assertThrows(GrooveLibraryException::class.java) { library.delete("unknown") }
        assertEquals(malformed, file.readText())
    }

    @Test
    fun validatesGroovesAndCopiesMutableTrackData() {
        val valid = groove("Verse")
        assertThrows(IllegalArgumentException::class.java) {
            SavedGroove(valid.id, " ", valid.meter, valid.tracks, valid.levels)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SavedGroove(valid.id, valid.name, valid.meter, valid.tracks - DrumInstrument.KICK, valid.levels)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SavedGroove(valid.id, valid.name, valid.meter, valid.tracks, valid.levels + (DrumInstrument.KICK to Float.NaN))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SavedGroove(valid.id, valid.name, valid.meter, valid.tracks + (DrumInstrument.KICK to listOf(true)), valid.levels)
        }
        val mutableSteps = MutableList(16) { false }
        val copied = SavedGroove(
            valid.id, valid.name, valid.meter,
            valid.tracks + (DrumInstrument.KICK to mutableSteps), valid.levels,
        )
        mutableSteps[0] = true
        assertFalse(copied.tracks.getValue(DrumInstrument.KICK)[0])
    }
}
