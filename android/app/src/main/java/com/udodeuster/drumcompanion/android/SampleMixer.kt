package com.udodeuster.drumcompanion.android

internal class SampleMixer(private val samples: DrumSamples) {
    private val voices = arrayOfNulls<FloatArray>(MAX_VOICES)
    private val positions = IntArray(MAX_VOICES)
    private val levels = FloatArray(MAX_VOICES)
    private var activeVoices = 0

    fun trigger(instrument: DrumInstrument, level: Float) {
        require(level.isFinite() && level >= 0f) { "Sample level must be finite and non-negative." }
        check(activeVoices < MAX_VOICES) { "Too many overlapping drum samples." }
        voices[activeVoices] = samples[instrument]
        positions[activeVoices] = 0
        levels[activeVoices] = level
        activeVoices++
    }

    fun writeFrame(output: ShortArray, offset: Int, gain: Float, muted: Boolean) {
        var left = 0f
        var right = 0f
        var index = 0
        while (index < activeVoices) {
            val sample = checkNotNull(voices[index])
            val position = positions[index]
            left += sample[position] * levels[index]
            right += sample[position + 1] * levels[index]
            val nextPosition = position + 2
            if (nextPosition == sample.size) {
                activeVoices--
                voices[index] = voices[activeVoices]
                positions[index] = positions[activeVoices]
                levels[index] = levels[activeVoices]
                voices[activeVoices] = null
            } else {
                positions[index] = nextPosition
                index++
            }
        }
        output[offset] = if (muted) 0 else ((left * gain).coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
        output[offset + 1] = if (muted) 0 else ((right * gain).coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
    }

    fun clear() {
        java.util.Arrays.fill(voices, null)
        activeVoices = 0
    }

    private companion object {
        const val MAX_VOICES = 1024
    }
}
