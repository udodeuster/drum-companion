package com.udodeuster.drumcompanion.android

import kotlin.math.abs
import kotlin.math.roundToInt

internal object TempoRange {
    const val DEFAULT_MIN_BPM = 40
    const val DEFAULT_MAX_BPM = 140

    fun requireValid(minBpm: Int, maxBpm: Int) {
        require(minBpm in 30..300) { "Minimum tempo must be between 30 and 300 BPM." }
        require(maxBpm in 30..300) { "Maximum tempo must be between 30 and 300 BPM." }
        require(maxBpm >= 2 * minBpm) {
            "Maximum tempo must be at least twice the minimum tempo."
        }
    }
}

internal class TempoController(
    minTempoBpm: Int = TempoRange.DEFAULT_MIN_BPM,
    maxTempoBpm: Int = TempoRange.DEFAULT_MAX_BPM,
    isLocked: Boolean = true,
) {
    var minTempoBpm = minTempoBpm
        private set
    var maxTempoBpm = maxTempoBpm
        private set
    var isLocked = isLocked
        private set
    var acceptedTempoBpm: Int? = null
        private set

    private var hasManualOctaveCorrection = false

    init {
        TempoRange.requireValid(minTempoBpm, maxTempoBpm)
    }

    fun setTempoRange(minBpm: Int, maxBpm: Int) {
        TempoRange.requireValid(minBpm, maxBpm)
        minTempoBpm = minBpm
        maxTempoBpm = maxBpm
        if (acceptedTempoBpm?.let { it !in minBpm..maxBpm } == true) {
            acceptedTempoBpm = null
            hasManualOctaveCorrection = false
        }
    }

    fun setLocked(locked: Boolean) {
        isLocked = locked
    }

    fun acceptEstimate(candidateBpm: Int?): Int? {
        if (candidateBpm == null || candidateBpm !in minTempoBpm..maxTempoBpm) {
            return acceptedTempoBpm
        }
        val currentBpm = acceptedTempoBpm
        if (currentBpm == null) {
            acceptedTempoBpm = candidateBpm
            hasManualOctaveCorrection = false
            return acceptedTempoBpm
        }
        if (isLocked || (hasManualOctaveCorrection && isOctaveAlternative(currentBpm, candidateBpm))) {
            return currentBpm
        }

        acceptedTempoBpm = candidateBpm
        hasManualOctaveCorrection = false
        return acceptedTempoBpm
    }

    fun adjustOctave(factor: Double): Int {
        require(factor == 0.5 || factor == 2.0) { "Tempo correction must be half-time or double-time." }
        val currentBpm = acceptedTempoBpm
            ?: throw IllegalStateException("A reliable tempo must be detected before correcting it.")
        val adjustedBpm = (currentBpm * factor).roundToInt()
        require(adjustedBpm in minTempoBpm..maxTempoBpm) {
            "Adjusted tempo is outside the configured BPM range ($minTempoBpm–$maxTempoBpm BPM)."
        }
        acceptedTempoBpm = adjustedBpm
        hasManualOctaveCorrection = true
        return adjustedBpm
    }

    fun reset() {
        acceptedTempoBpm = null
        hasManualOctaveCorrection = false
    }

    private fun isOctaveAlternative(currentBpm: Int, candidateBpm: Int): Boolean {
        val halfTempo = currentBpm / 2.0
        val doubleTempo = currentBpm * 2.0
        return abs(candidateBpm - halfTempo) <= halfTempo * OCTAVE_TOLERANCE ||
            abs(candidateBpm - doubleTempo) <= doubleTempo * OCTAVE_TOLERANCE
    }

    private companion object {
        const val OCTAVE_TOLERANCE = 0.05
    }
}
