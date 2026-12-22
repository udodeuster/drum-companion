package com.udodeuster.drumcompanion.android

import java.util.Collections
import java.util.UUID

internal enum class DrumInstrument(val key: String) {
    KICK("kick"),
    SNARE("snare"),
    CLOSED_HAT("closed_hat"),
    OPEN_HAT("open_hat"),
    CYMBAL("cymbal"),
    RIMSHOT("rimshot"),
    CLAP("clap"),
    TOM_HIGH("tom_high"),
    TOM_LOW("tom_low"),
    RIDE("ride"),
    SHAKER("shaker"),
    COWBELL("cowbell"),
}

internal class SavedGroove(
    val id: String,
    val name: String,
    val meter: GrooveMeter,
    tracks: Map<DrumInstrument, List<Boolean>>,
    levels: Map<DrumInstrument, Float>,
) {
    val tracks: Map<DrumInstrument, List<Boolean>>
    val levels: Map<DrumInstrument, Float>

    init {
        val validId = try {
            UUID.fromString(id).toString() == id
        } catch (_: IllegalArgumentException) {
            false
        }
        require(validId) {
            "Groove id must be a canonical UUID."
        }
        require(name.isNotEmpty() && name == name.trim()) { "Groove name must not be blank or padded." }
        require(tracks.keys == DrumInstrument.entries.toSet()) { "Groove must contain all twelve tracks." }
        require(levels.keys == DrumInstrument.entries.toSet()) { "Groove must contain all twelve levels." }
        val editorSteps = meter.stepsPerBar * 2
        require(tracks.values.all { it.size == editorSteps }) {
            "Every track must contain $editorSteps steps for ${meter.label}."
        }
        require(levels.values.all { it in 0f..1f }) { "Track levels must be between 0 and 1." }
        this.tracks = Collections.unmodifiableMap(
            tracks.mapValues { (_, steps) -> Collections.unmodifiableList(steps.toList()) },
        )
        this.levels = Collections.unmodifiableMap(levels.toMap())
    }

    companion object {
        fun create(
            name: String,
            meter: GrooveMeter,
            tracks: Map<DrumInstrument, List<Boolean>>,
            levels: Map<DrumInstrument, Float>,
        ): SavedGroove = SavedGroove(UUID.randomUUID().toString(), name, meter, tracks, levels)
    }
}
