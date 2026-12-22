package com.udodeuster.drumcompanion.android

internal enum class GrooveMeter(
    val label: String,
    val beatsPerBar: Int,
    val subdivisionsPerBeat: Int,
    val stepsPerBar: Int,
) {
    THREE_FOUR("3/4", 3, 2, 6),
    FOUR_FOUR("4/4", 4, 2, 8),
    SIX_EIGHT("6/8", 2, 3, 6),
    ;

    fun stepDurationSeconds(tempoBpm: Int): Double {
        require(tempoBpm > 0) { "Tempo must be positive." }
        return 60.0 / (tempoBpm * subdivisionsPerBeat)
    }

    companion object {
        val options = entries.toList()
    }
}

internal enum class GrooveStyle(val label: String) {
    ROCK("Rock"),
    FOLK("Folk"),
    INDIE("Indie"),
    ;

    companion object {
        val options = entries.toList()
    }
}

internal enum class GrooveFeel(val label: String) {
    TIGHT("Tight"),
    RELAXED("Relaxed"),
    ;

    companion object {
        val options = entries.toList()
    }
}

internal data class GrooveSettings(
    val meter: GrooveMeter = GrooveMeter.FOUR_FOUR,
    val style: GrooveStyle = GrooveStyle.ROCK,
    val feel: GrooveFeel = GrooveFeel.TIGHT,
    val intensity: Float = 0.8f,
    val isMuted: Boolean = false,
) {
    init {
        require(intensity in 0f..1f) { "Groove intensity must be between 0 and 1." }
    }
}

internal data class GroovePatternStep(
    val kick: Boolean,
    val snare: Boolean,
    val hat: Boolean,
    val ghostSnare: Boolean = false,
)

internal data class GroovePattern(
    val settings: GrooveSettings,
    val steps: List<GroovePatternStep>,
) {
    fun stepOffsetSeconds(stepIndex: Int, tempoBpm: Int): Double {
        require(stepIndex in steps.indices) { "Step index is outside the pattern." }
        require(tempoBpm > 0) { "Tempo must be positive." }
        return if (
            settings.feel == GrooveFeel.RELAXED &&
            settings.meter != GrooveMeter.SIX_EIGHT &&
            stepIndex % GrooveMeter.FOUR_FOUR.subdivisionsPerBeat == 1
        ) {
            RELAXED_SWING_FRACTION * 60.0 / tempoBpm
        } else {
            0.0
        }
    }

    private companion object {
        const val RELAXED_SWING_FRACTION = 0.05
    }
}

internal object GroovePatternGenerator {
    fun generate(settings: GrooveSettings): GroovePattern {
        val baseSteps = when (settings.meter) {
            GrooveMeter.FOUR_FOUR -> fourFourSteps(settings.style, settings.feel)
            GrooveMeter.THREE_FOUR -> threeFourSteps(settings.style)
            GrooveMeter.SIX_EIGHT -> sixEightSteps(settings.style)
        }
        val steps = baseSteps.map { step ->
            GroovePatternStep(
                kick = step.kick && settings.intensity > 0f,
                snare = step.snare && settings.intensity > 0f,
                hat = step.hat && settings.intensity > 0.2f,
                ghostSnare = step.ghostSnare && settings.intensity > 0f,
            )
        }
        return GroovePattern(settings, steps)
    }

    private fun fourFourSteps(style: GrooveStyle, feel: GrooveFeel): List<GroovePatternStep> {
        val kickSteps = when (style) {
            GrooveStyle.ROCK -> setOf(0, 4)
            GrooveStyle.FOLK -> setOf(0, 4, 7)
            GrooveStyle.INDIE -> setOf(0, 3, 4, 7)
        }
        val hatSteps = when (style) {
            GrooveStyle.ROCK -> (0..7).toSet()
            GrooveStyle.FOLK -> setOf(1, 3, 5, 7)
            GrooveStyle.INDIE -> setOf(0, 2, 4, 6)
        }
        return (0 until GrooveMeter.FOUR_FOUR.stepsPerBar).map { index ->
            GroovePatternStep(
                kick = index in kickSteps,
                snare = index == 2 || index == 6,
                hat = index in hatSteps,
                ghostSnare = feel == GrooveFeel.RELAXED &&
                    style != GrooveStyle.INDIE &&
                    index in setOf(1, 5),
            )
        }
    }

    private fun threeFourSteps(style: GrooveStyle): List<GroovePatternStep> {
        val kickSteps = when (style) {
            GrooveStyle.ROCK -> setOf(0, 4)
            GrooveStyle.FOLK -> setOf(0)
            GrooveStyle.INDIE -> setOf(0, 3)
        }
        val snareSteps = when (style) {
            GrooveStyle.ROCK -> setOf(2)
            GrooveStyle.FOLK -> setOf(4)
            GrooveStyle.INDIE -> setOf(2, 4)
        }
        return (0 until GrooveMeter.THREE_FOUR.stepsPerBar).map { index ->
            val beatStart = index % GrooveMeter.THREE_FOUR.subdivisionsPerBeat == 0
            GroovePatternStep(
                kick = index in kickSteps,
                snare = index in snareSteps,
                hat = when (style) {
                    GrooveStyle.ROCK -> true
                    GrooveStyle.FOLK, GrooveStyle.INDIE -> beatStart
                },
            )
        }
    }

    private fun sixEightSteps(style: GrooveStyle): List<GroovePatternStep> {
        val kickSteps = when (style) {
            GrooveStyle.ROCK, GrooveStyle.FOLK -> setOf(0)
            GrooveStyle.INDIE -> setOf(0, 3)
        }
        val hatSteps = when (style) {
            GrooveStyle.ROCK -> (0 until GrooveMeter.SIX_EIGHT.stepsPerBar).toSet()
            GrooveStyle.FOLK -> setOf(0, 3)
            GrooveStyle.INDIE -> setOf(0, 2, 3, 5)
        }
        return (0 until GrooveMeter.SIX_EIGHT.stepsPerBar).map { index ->
            GroovePatternStep(
                kick = index in kickSteps,
                snare = index == 3,
                hat = index in hatSteps,
            )
        }
    }
}
