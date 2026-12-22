package com.udodeuster.drumcompanion.android

internal data class GroovePauseState(
    val timedOut: Boolean = false,
    val intensityScale: Float = 1f,
    val kickOnly: Boolean = false,
)

internal class GroovePauseController(
    private val onsetTimeoutBars: Int = DEFAULT_ONSET_TIMEOUT_BARS,
) {
    private var lastStableTempoBpm: Int? = null
    private var lastActiveOnsetSeconds: Double? = null
    private var pauseStartedSeconds: Double? = null

    init {
        require(onsetTimeoutBars in VALID_ONSET_TIMEOUT_BARS) {
            "Onset timeout must be 0, 1, 2, or 4 bars."
        }
    }

    fun update(
        timestampSeconds: Double,
        onsetSeconds: Double?,
        detectedTempoBpm: Int?,
        acceptedTempoBpm: Int,
        confidence: Float,
        beatsPerBar: Int = DEFAULT_BEATS_PER_BAR,
    ): GroovePauseState {
        require(beatsPerBar > 0) { "Beats per bar must be positive." }
        val reliableInput = detectedTempoBpm != null && confidence >= MIN_RELIABLE_CONFIDENCE && onsetSeconds != null
        if (reliableInput) {
            lastStableTempoBpm = acceptedTempoBpm
            lastActiveOnsetSeconds = onsetSeconds
        }

        val stableTempo = lastStableTempoBpm
        val timeoutSeconds = if (stableTempo != null) {
            60.0 * beatsPerBar * onsetTimeoutBars / stableTempo
        } else {
            Double.POSITIVE_INFINITY
        }
        val lastOnset = lastActiveOnsetSeconds
        if (!reliableInput && pauseStartedSeconds == null && lastOnset != null && onsetSeconds != null &&
            onsetSeconds > lastOnset && timestampSeconds - lastOnset < timeoutSeconds
        ) {
            lastActiveOnsetSeconds = onsetSeconds
        }
        val onsetAgeSeconds = lastActiveOnsetSeconds?.let { timestampSeconds - it }
        val onsetTimedOut = stableTempo != null && onsetAgeSeconds?.let { age ->
            if (onsetTimeoutBars == 0) age > 0.0 else age >= timeoutSeconds
        } == true

        if (onsetTimedOut) {
            if (pauseStartedSeconds == null) pauseStartedSeconds = timestampSeconds
        } else {
            pauseStartedSeconds = null
            return GroovePauseState()
        }

        val pausedBars = (timestampSeconds - (pauseStartedSeconds ?: timestampSeconds)) *
            (stableTempo ?: return GroovePauseState()) / (60.0 * beatsPerBar)
        val kickOnly = pausedBars >= KICK_ONLY_AFTER_BARS
        val intensityScale = if (pausedBars >= FADE_AFTER_BARS) FADE_INTENSITY_SCALE else 1f
        return GroovePauseState(
            timedOut = true,
            intensityScale = intensityScale,
            kickOnly = kickOnly,
        )
    }

    private companion object {
        const val DEFAULT_ONSET_TIMEOUT_BARS = 1
        const val DEFAULT_BEATS_PER_BAR = 4
        const val MIN_RELIABLE_CONFIDENCE = 0.45f
        const val FADE_AFTER_BARS = 1.0
        const val KICK_ONLY_AFTER_BARS = 5.0
        const val FADE_INTENSITY_SCALE = 0.75f
        val VALID_ONSET_TIMEOUT_BARS = setOf(0, 1, 2, 4)
    }
}
