package com.udodeuster.drumcompanion.android

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal class BeatPhaseFollower {
    fun adjustNextBeatFrame(
        nextBeatFrame: Double,
        earliestUnscheduledFrame: Double,
        observedOnsetSeconds: Double,
        nextBeatTimeSeconds: Double,
        beatIntervalSeconds: Double,
        confidence: Float,
        observedTempoBpm: Int,
        acceptedTempoBpm: Int,
        sampleRateHz: Int,
    ): Double {
        if (
            confidence < MIN_RELIABLE_CONFIDENCE ||
            beatIntervalSeconds <= 0.0 ||
            sampleRateHz <= 0 ||
            !matchesTempo(observedTempoBpm, acceptedTempoBpm)
        ) {
            return nextBeatFrame
        }

        val offsetFromNextBeat = observedOnsetSeconds - nextBeatTimeSeconds
        val nearestBeatOffset = (offsetFromNextBeat / beatIntervalSeconds).roundToLong()
        val phaseErrorSeconds =
            offsetFromNextBeat - nearestBeatOffset * beatIntervalSeconds
        val maxCorrectionSeconds = beatIntervalSeconds * MAX_CORRECTION_FRACTION
        val correctionSeconds =
            (phaseErrorSeconds * CORRECTION_GAIN).coerceIn(
                -maxCorrectionSeconds,
                maxCorrectionSeconds,
            )
        val correctionFrames = correctionSeconds * sampleRateHz

        return max(earliestUnscheduledFrame, nextBeatFrame + correctionFrames)
    }

    private fun matchesTempo(observedTempoBpm: Int, acceptedTempoBpm: Int): Boolean {
        if (acceptedTempoBpm <= 0 || observedTempoBpm <= 0) return false
        val toleranceBpm = max(MIN_TEMPO_TOLERANCE_BPM, (acceptedTempoBpm * 0.05).roundToInt())
        return abs(observedTempoBpm - acceptedTempoBpm) <= toleranceBpm
    }

    private companion object {
        const val MIN_RELIABLE_CONFIDENCE = 0.45f
        const val CORRECTION_GAIN = 0.25
        const val MAX_CORRECTION_FRACTION = 0.05
        const val MIN_TEMPO_TOLERANCE_BPM = 3
    }
}
