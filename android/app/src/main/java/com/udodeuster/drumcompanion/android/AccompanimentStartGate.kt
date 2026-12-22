package com.udodeuster.drumcompanion.android

import kotlin.math.ceil
import kotlin.math.max

internal class AccompanimentStartGate {
    @Volatile
    private var pulse: Pulse? = null

    val hasAcceptedPulse: Boolean get() = pulse != null

    fun acceptReliablePulse(onsetSeconds: Double, tempoBpm: Int) {
        require(onsetSeconds.isFinite() && tempoBpm > 0) { "A valid pulse and tempo are required." }
        if (pulse == null) pulse = Pulse(onsetSeconds, tempoBpm)
    }

    fun firstBeatFrame(earliestFrame: Long, playbackStartSeconds: Double, sampleRate: Int): Double? {
        require(earliestFrame >= 0 && playbackStartSeconds.isFinite() && sampleRate > 0) {
            "Invalid playback clock."
        }
        val accepted = pulse ?: return null
        val beatSeconds = 60.0 / accepted.tempoBpm
        val earliestSeconds = playbackStartSeconds + earliestFrame.toDouble() / sampleRate
        val beatsAfterOnset = max(0.0, ceil((earliestSeconds - accepted.onsetSeconds) / beatSeconds))
        val frame = (accepted.onsetSeconds + beatsAfterOnset * beatSeconds - playbackStartSeconds) * sampleRate
        return max(earliestFrame.toDouble(), frame)
    }

    fun prepareBlock(
        pcm: ShortArray,
        earliestFrame: Long,
        playbackStartSeconds: Double,
        sampleRate: Int,
    ): Double? {
        val firstBeat = firstBeatFrame(earliestFrame, playbackStartSeconds, sampleRate)
        if (firstBeat == null) pcm.fill(0)
        return firstBeat
    }

    private data class Pulse(val onsetSeconds: Double, val tempoBpm: Int)
}
