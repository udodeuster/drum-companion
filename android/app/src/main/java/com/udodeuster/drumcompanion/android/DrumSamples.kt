package com.udodeuster.drumcompanion.android

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class DrumSamples private constructor(
    private val samples: Map<DrumInstrument, FloatArray>,
) {
    operator fun get(instrument: DrumInstrument): FloatArray = samples.getValue(instrument)

    companion object {
        fun load(openAsset: (String) -> InputStream): DrumSamples {
            val samples = DrumInstrument.entries.associateWith { instrument ->
                val data = openAsset("drums/${instrument.key}.wav").use { it.readBytes() }
                decodeWav(data, instrument.key)
            }
            return DrumSamples(samples)
        }

        fun fromPcm(samples: Map<DrumInstrument, FloatArray>): DrumSamples {
            require(samples.keys == DrumInstrument.entries.toSet()) { "All drum samples are required." }
            require(samples.values.all { it.isNotEmpty() && it.size % 2 == 0 && it.all(Float::isFinite) }) {
                "Drum samples must contain finite stereo PCM."
            }
            return DrumSamples(samples.mapValues { it.value.copyOf() })
        }

        private fun decodeWav(data: ByteArray, name: String): FloatArray {
            fun invalid(): Nothing = throw IllegalArgumentException("Invalid PCM drum sample: $name")
            if (data.size < 12) invalid()
            val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            if (buffer.int != 0x46464952) invalid()
            val riffSize = buffer.int
            if (riffSize < 4 || riffSize.toLong() + 8 != data.size.toLong()) invalid()
            if (buffer.int != 0x45564157) invalid()
            var formatValid = false
            var pcm: FloatArray? = null
            while (buffer.remaining() >= 8) {
                val chunkId = buffer.int
                val chunkSize = buffer.int
                if (chunkSize < 0 || chunkSize.toLong() + (chunkSize % 2) > buffer.remaining()) invalid()
                val chunkStart = buffer.position()
                when (chunkId) {
                    0x20746d66 -> {
                        if (formatValid || chunkSize < 16) invalid()
                        val format = buffer.short.toInt() and 0xffff
                        val channels = buffer.short.toInt() and 0xffff
                        val sampleRate = buffer.int
                        val byteRate = buffer.int
                        val blockAlign = buffer.short.toInt() and 0xffff
                        val bits = buffer.short.toInt() and 0xffff
                        if (format != 1 || channels != 2 || sampleRate != 44_100 ||
                            byteRate != 176_400 || blockAlign != 4 || bits != 16
                        ) invalid()
                        formatValid = true
                    }
                    0x61746164 -> {
                        if (pcm != null || chunkSize == 0 || chunkSize % 4 != 0) invalid()
                        pcm = FloatArray(chunkSize / 2) { buffer.short / 32768f }
                    }
                }
                buffer.position(chunkStart + chunkSize + (chunkSize % 2))
            }
            if (buffer.hasRemaining() || !formatValid) invalid()
            return pcm ?: invalid()
        }
    }
}
