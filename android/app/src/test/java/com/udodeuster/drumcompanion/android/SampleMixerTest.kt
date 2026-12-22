package com.udodeuster.drumcompanion.android

import java.io.ByteArrayInputStream
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SampleMixerTest {
    private fun samples(): DrumSamples = DrumSamples.fromPcm(
        DrumInstrument.entries.associateWith { instrument ->
            when (instrument) {
                DrumInstrument.KICK -> floatArrayOf(0.4f, 0.2f, 0.2f, 0.1f)
                DrumInstrument.SNARE -> floatArrayOf(0.2f, 0.4f, 0.1f, 0.2f)
                else -> floatArrayOf(0f, 0f)
            }
        },
    )

    @Test
    fun allBundledSamplesDecodeAndHaveCc0Provenance() {
        val assets = File("src/main/assets")
        val loaded = DrumSamples.load { path -> File(assets, path).inputStream() }
        val manifest = JSONObject(File(assets, "drums/source-manifest.json").readText())
        assertEquals("CC0-1.0", manifest.getString("license"))
        val sources = manifest.getJSONArray("assets")
        assertEquals(DrumInstrument.entries.size, sources.length())
        val names = mutableSetOf<String>()
        for (index in 0 until sources.length()) {
            val source = sources.getJSONObject(index)
            assertEquals("CC0-1.0", source.getString("license"))
            assertTrue(source.getString("source_url").isNotBlank())
            names += when (val instrument = source.getString("instrument")) {
                "closed hi-hat" -> "closed_hat"
                "open hi-hat" -> "open_hat"
                else -> instrument
            }
        }
        assertEquals(DrumInstrument.entries.map { it.key }.toSet(), names)
        for (instrument in DrumInstrument.entries) {
            val sample = loaded[instrument]
            assertTrue(sample.isNotEmpty())
            assertEquals(0, sample.size % 2)
            assertTrue(sample.any { it != 0f })
        }
    }

    @Test
    fun rejectsMalformedSampleRatherThanProducingSilence() {
        assertThrows(IllegalArgumentException::class.java) {
            DrumSamples.load { ByteArrayInputStream(byteArrayOf(0, 1, 2)) }
        }
    }

    @Test
    fun mixesOverlappingHitsWithIndependentLevelsAndStereoChannels() {
        val mixer = SampleMixer(samples())
        val frame = ShortArray(2)
        mixer.trigger(DrumInstrument.KICK, 0.5f)
        mixer.trigger(DrumInstrument.SNARE, 0.25f)
        mixer.writeFrame(frame, 0, 0.5f, false)
        assertEquals(0.125f, frame[0] / 32767f, 0.0001f)
        assertEquals(0.1f, frame[1] / 32767f, 0.0001f)

        mixer.trigger(DrumInstrument.KICK, 0.5f)
        mixer.writeFrame(frame, 0, 0.5f, false)
        assertEquals(0.1625f, frame[0] / 32767f, 0.0001f)
        assertEquals(0.1f, frame[1] / 32767f, 0.0001f)
    }

    @Test
    fun muteAndClearStopTheOutputWithoutReplayingOldSamples() {
        val mixer = SampleMixer(samples())
        val frame = ShortArray(2)
        mixer.trigger(DrumInstrument.KICK, 1f)
        mixer.writeFrame(frame, 0, 1f, true)
        assertEquals(0, frame[0].toInt())
        assertEquals(0, frame[1].toInt())
        mixer.clear()
        mixer.writeFrame(frame, 0, 1f, false)
        assertEquals(0, frame[0].toInt())
        assertEquals(0, frame[1].toInt())

        mixer.trigger(DrumInstrument.SNARE, 1f)
        mixer.writeFrame(frame, 0, 1f, false)
        assertTrue(frame[0] > 0 && frame[1] > 0)
    }

    @Test
    fun clipsOverlappingSamplesToPcmRange() {
        val mixer = SampleMixer(samples())
        val frame = ShortArray(2)
        repeat(4) { mixer.trigger(DrumInstrument.KICK, 1f) }
        mixer.writeFrame(frame, 0, 1f, false)
        assertEquals(Short.MAX_VALUE, frame[0])
    }
}
