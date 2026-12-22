package com.udodeuster.drumcompanion.android

import java.util.UUID

internal data class GrooveDraft(
    val id: String,
    val name: String,
    val meter: GrooveMeter,
    val tracks: Map<DrumInstrument, List<Boolean>>,
    val levels: Map<DrumInstrument, Float>,
) {
    fun withStep(instrument: DrumInstrument, index: Int, enabled: Boolean): GrooveDraft {
        val steps = tracks.getValue(instrument).toMutableList()
        steps[index] = enabled
        return copy(tracks = tracks + (instrument to steps))
    }

    fun truncatedHitCount(newMeter: GrooveMeter): Int {
        val newSize = newMeter.stepsPerBar * 2
        return tracks.values.sumOf { steps -> steps.drop(newSize).count { it } }
    }

    fun withMeter(newMeter: GrooveMeter): GrooveDraft {
        val newSize = newMeter.stepsPerBar * 2
        return copy(
            meter = newMeter,
            tracks = tracks.mapValues { (_, steps) ->
                List(newSize) { index -> steps.getOrElse(index) { false } }
            },
        )
    }

    fun toSavedGroove(): SavedGroove = SavedGroove(id, name, meter, tracks, levels)

    companion object {
        fun create(meter: GrooveMeter): GrooveDraft = GrooveDraft(
            id = UUID.randomUUID().toString(),
            name = "",
            meter = meter,
            tracks = DrumInstrument.entries.associateWith { List(meter.stepsPerBar * 2) { false } },
            levels = DrumInstrument.entries.associateWith { 1f },
        )

        fun fromSaved(groove: SavedGroove): GrooveDraft = GrooveDraft(
            id = groove.id,
            name = groove.name,
            meter = groove.meter,
            tracks = groove.tracks,
            levels = groove.levels,
        )
    }
}
