package com.udodeuster.drumcompanion.android

internal class SavedGroovePattern private constructor(
    val meter: GrooveMeter,
    private val steps: Array<Array<Hit>>,
) {
    val stepCount: Int get() = steps.size

    fun stepDurationSeconds(bpm: Int): Double {
        require(bpm > 0) { "Tempo must be positive." }
        return 60.0 / (bpm * meter.subdivisionsPerBeat * 2)
    }

    fun stepOffsetSeconds(index: Int, bpm: Int, feel: GrooveFeel): Double {
        require(index in steps.indices && bpm > 0) { "Invalid step or tempo." }
        return if (feel == GrooveFeel.RELAXED && meter != GrooveMeter.SIX_EIGHT && index % 4 == 2) {
            0.05 * 60.0 / bpm
        } else {
            0.0
        }
    }

    fun triggerStep(mixer: SampleMixer, index: Int, kickOnly: Boolean = false) {
        for (hit in steps[index]) {
            if (!kickOnly || hit.instrument == DrumInstrument.KICK) {
                mixer.trigger(hit.instrument, hit.level)
            }
        }
    }

    private data class Hit(val instrument: DrumInstrument, val level: Float)

    companion object {
        fun fromGroove(groove: SavedGroove): SavedGroovePattern =
            create(groove.meter, groove.tracks, groove.levels)

        fun fromDraft(draft: GrooveDraft): SavedGroovePattern =
            create(draft.meter, draft.tracks, draft.levels)

        private fun create(
            meter: GrooveMeter,
            tracks: Map<DrumInstrument, List<Boolean>>,
            levels: Map<DrumInstrument, Float>,
        ): SavedGroovePattern {
            val instruments = DrumInstrument.entries
            require(tracks.keys == instruments.toSet() && levels.keys == instruments.toSet()) {
                "A groove must contain all twelve tracks and levels."
            }
            val count = meter.stepsPerBar * 2
            require(tracks.values.all { it.size == count } && levels.values.all { it in 0f..1f }) {
                "Invalid groove steps or levels."
            }
            return SavedGroovePattern(
                meter,
                Array(count) { index ->
                    instruments.mapNotNull { instrument ->
                        if (tracks.getValue(instrument)[index]) {
                            Hit(instrument, levels.getValue(instrument) * instrument.playbackGain())
                        } else {
                            null
                        }
                    }.toTypedArray()
                },
            )
        }
    }
}

private fun DrumInstrument.playbackGain(): Float = when (this) {
    DrumInstrument.KICK -> 1.44f
    DrumInstrument.SNARE -> 0.72f
    DrumInstrument.CLOSED_HAT -> 0.22f
    DrumInstrument.OPEN_HAT -> 0.3f
    DrumInstrument.CYMBAL -> 0.35f
    DrumInstrument.RIMSHOT, DrumInstrument.CLAP -> 0.55f
    DrumInstrument.TOM_HIGH, DrumInstrument.TOM_LOW -> 0.65f
    DrumInstrument.RIDE, DrumInstrument.SHAKER, DrumInstrument.COWBELL -> 0.4f
}
