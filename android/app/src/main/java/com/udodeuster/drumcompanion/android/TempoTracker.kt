package com.udodeuster.drumcompanion.android

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal data class TempoEstimate(
    val bpm: Int?,
    val confidence: Float,
    val lastOnsetSeconds: Double? = null,
    val beatOnsetSeconds: Double? = null,
)

internal class TempoTracker(
    private val minTempoBpm: Int = TempoRange.DEFAULT_MIN_BPM,
    private val maxTempoBpm: Int = TempoRange.DEFAULT_MAX_BPM,
) {
    private val intervals = ArrayDeque<Double>()
    private val onsets = ArrayDeque<Onset>()
    private val recentRms = ArrayDeque<RmsSample>()
    private var gridCandidate: GridCandidate? = null
    private var gridAmbiguous = false
    private var noiseFloor = 0.003f
    private var previousRms = 0f
    private var risingBlocks = 0
    private var attackArmed = true
    private var peakSinceAttack = 0f
    private var lastOnsetSeconds: Double? = null
    private var lastSignalSeconds = Double.NEGATIVE_INFINITY

    val onsetThreshold: Float get() = maxOf(0.018f, noiseFloor * 2.7f)

    init {
        TempoRange.requireValid(minTempoBpm, maxTempoBpm)
    }

    fun observe(rms: Float, timestampSeconds: Double): TempoEstimate {
        val threshold = onsetThreshold
        while (recentRms.isNotEmpty() && timestampSeconds - recentRms.first().seconds > ATTACK_HISTORY_SECONDS) {
            recentRms.removeFirst()
        }
        val recentMinimum = recentRms.minOfOrNull { it.rms } ?: 0f
        if (!attackArmed) {
            peakSinceAttack = maxOf(peakSinceAttack, rms)
            if (rms <= peakSinceAttack * ATTACK_REARM_FRACTION) attackArmed = true
        }
        risingBlocks = if (rms > previousRms) risingBlocks + 1 else 0
        val immediateAttack = rms >= maxOf(threshold, previousRms * ATTACK_RISE_FACTOR)
        val gradualAttack = attackArmed && risingBlocks >= MIN_GRADUAL_RISE_BLOCKS &&
            rms >= maxOf(threshold, recentMinimum * ATTACK_RISE_FACTOR)
        val isAttack = rms >= threshold && (immediateAttack || gradualAttack)
        if (isAttack) {
            attackArmed = false
            peakSinceAttack = rms
        }
        recentRms.addLast(RmsSample(timestampSeconds, rms))

        if (rms >= threshold) {
            lastSignalSeconds = timestampSeconds
        } else if (timestampSeconds - lastSignalSeconds > NOISE_FLOOR_HOLD_SECONDS) {
            noiseFloor = noiseFloor * 0.96f + rms * 0.04f
        }
        previousRms = rms

        if (!isAttack) return estimateAt(timestampSeconds)
        val lastOnset = lastOnsetSeconds
        if (lastOnset != null && timestampSeconds - lastOnset < MIN_ONSET_INTERVAL_SECONDS) {
            return estimateAt(timestampSeconds)
        }
        lastOnsetSeconds = timestampSeconds

        if (lastOnset != null) {
            val interval = timestampSeconds - lastOnset
            if (interval > MAX_INTERVAL_SECONDS) onsets.clear()
            if (interval !in MIN_INTERVAL_SECONDS..MAX_INTERVAL_SECONDS) {
                intervals.clear()
            } else {
                intervals.addLast(interval)
                if (intervals.size > MAX_INTERVALS) intervals.removeFirst()
            }
        }
        onsets.addLast(Onset(timestampSeconds, rms))
        while (onsets.isNotEmpty() && timestampSeconds - onsets.first().seconds > ONSET_HISTORY_SECONDS) {
            onsets.removeFirst()
        }
        gridCandidate = findGridCandidate()
        return estimateAt(timestampSeconds)
    }

    private fun estimateAt(timestampSeconds: Double): TempoEstimate {
        if (gridAmbiguous) return TempoEstimate(null, 0f, lastOnsetSeconds)
        var estimate: TempoEstimate? = null
        if (onsets.size >= MIN_ACCENT_ONSETS) {
            val strengths = onsets.map { it.strength }.sorted()
            val quieterStrength = strengths[(strengths.size - 1) / 4]
            val strongest = strengths.last()
            if (strongest >= quieterStrength * MIN_ACCENT_CONTRAST) {
                val accentThreshold = strongest * ACCENT_STRENGTH_FRACTION
                val accents = onsets.filter { it.strength >= accentThreshold }
                val accentIntervals = ArrayDeque<Double>()
                for (index in 1 until accents.size) {
                    val interval = accents[index].seconds - accents[index - 1].seconds
                    if (interval !in MIN_INTERVAL_SECONDS..MAX_INTERVAL_SECONDS) {
                        accentIntervals.clear()
                    } else {
                        accentIntervals.addLast(interval)
                        if (accentIntervals.size > MAX_INTERVALS) accentIntervals.removeFirst()
                    }
                }
                estimate = estimateFromIntervals(
                    accentIntervals,
                    accents.lastOrNull()?.seconds,
                    timestampSeconds,
                    requireStableIntervals = true,
                )
            }
        }
        val directEstimate = estimate ?: estimateFromIntervals(intervals, lastOnsetSeconds, timestampSeconds)
        val gridEstimate = gridCandidate?.let {
            estimateFromIntervals(it.intervals, it.beatOnsetSeconds, timestampSeconds, requireStableIntervals = true)
        }
        if (directEstimate.bpm != null && gridEstimate?.bpm != null &&
            abs(directEstimate.bpm - gridEstimate.bpm) > directEstimate.bpm * MAX_GRID_TEMPO_DIFFERENCE
        ) {
            return TempoEstimate(null, 0f, lastOnsetSeconds)
        }
        return if (directEstimate.bpm != null) directEstimate else gridEstimate?.takeIf { it.bpm != null }
            ?: directEstimate
    }

    private fun findGridCandidate(): GridCandidate? {
        gridAmbiguous = false
        if (onsets.size < MIN_GRID_BEATS) return null
        val events = onsets.toList()
        val duration = events.last().seconds - events.first().seconds
        if (duration <= 0.0 || events.size / duration > MAX_GRID_ONSETS_PER_SECOND) return null
        val candidates = mutableListOf<GridCandidate>()
        val periods = mutableSetOf<Int>()
        for (index in 0 until events.lastIndex) {
            for (next in index + 1 until minOf(index + MAX_GRID_EVENT_DISTANCE + 1, events.size)) {
                val period = events[next].seconds - events[index].seconds
                if (period > 60.0 / minTempoBpm) break
                if (period >= 60.0 / maxTempoBpm) periods.add((period * 100).roundToInt())
            }
        }
        for (periodInHundredths in periods) {
            val period = periodInHundredths / 100.0
            val tolerance = minOf(MAX_GRID_TOLERANCE_SECONDS, period * GRID_TOLERANCE_FRACTION)
            for (start in 0..events.size - MIN_GRID_BEATS) {
                var previous = events[start].seconds
                val beatIntervals = mutableListOf<Double>()
                for (eventIndex in start + 1 until events.size) {
                    val event = events[eventIndex]
                    val interval = event.seconds - previous
                    if (interval < period - tolerance) continue
                    if (interval > period + tolerance) break
                    beatIntervals.add(interval)
                    previous = event.seconds
                }
                if (beatIntervals.size < MIN_GRID_BEATS - 1) continue
                if (previous - events[start].seconds < MIN_GRID_SPAN_SECONDS) continue
                val mean = beatIntervals.average()
                val variation = sqrt(beatIntervals.sumOf { (it - mean) * (it - mean) } / beatIntervals.size)
                if (variation / mean > MAX_BEAT_VARIATION) continue

                val startSeconds = events[start].seconds
                val quarterBeat = mean / 4.0
                val gridTolerance = minOf(MAX_GRID_TOLERANCE_SECONDS, mean * GRID_ALIGNMENT_FRACTION)
                val inSpan = events.filter { it.seconds >= startSeconds && it.seconds <= previous }
                val aligned = inSpan.count {
                    val offset = it.seconds - startSeconds
                    abs(offset - round(offset / quarterBeat) * quarterBeat) <= gridTolerance
                }
                if (aligned.toDouble() / inSpan.size < MIN_GRID_ALIGNMENT) continue
                candidates.add(GridCandidate(beatIntervals, previous))
            }
        }
        val best = candidates.maxWithOrNull(
            compareBy<GridCandidate> { it.intervals.size }.thenBy { it.beatOnsetSeconds },
        ) ?: return null
        val bestTempo = 60.0 / best.intervals.average()
        val bestPeriod = best.intervals.average()
        if (candidates.any {
                it.intervals.size >= best.intervals.size - 1 &&
                    abs(it.beatOnsetSeconds - best.beatOnsetSeconds) <= bestPeriod * 1.5 &&
                    abs(60.0 / it.intervals.average() - bestTempo) > bestTempo * MAX_GRID_TEMPO_DIFFERENCE
            }
        ) {
            gridAmbiguous = true
            return null
        }
        return best
    }

    private fun estimateFromIntervals(
        candidateIntervals: Collection<Double>,
        beatOnsetSeconds: Double?,
        timestampSeconds: Double,
        requireStableIntervals: Boolean = false,
    ): TempoEstimate {
        if (candidateIntervals.size < MIN_INTERVALS || beatOnsetSeconds == null) {
            return TempoEstimate(null, 0f, lastOnsetSeconds)
        }

        val sorted = candidateIntervals.sorted()
        val middle = sorted.size / 2
        val medianInterval = if (sorted.size % 2 == 0) {
            (sorted[middle - 1] + sorted[middle]) / 2.0
        } else {
            sorted[middle]
        }
        val rawBpm = 60.0 / medianInterval
        var bpm = rawBpm
        while (bpm < minTempoBpm) bpm *= 2.0
        while (bpm > maxTempoBpm) bpm /= 2.0
        if (rawBpm !in minTempoBpm.toDouble()..maxTempoBpm.toDouble()) {
            if (
                candidateIntervals.size < MAX_INTERVALS ||
                bpm / 2.0 >= minTempoBpm ||
                bpm * 2.0 <= maxTempoBpm
            ) {
                return TempoEstimate(null, 0f, lastOnsetSeconds)
            }
        }

        val detectedBpm = bpm.roundToInt().coerceIn(minTempoBpm, maxTempoBpm)
        val meanInterval = candidateIntervals.average()
        val variation = sqrt(
            candidateIntervals.sumOf { (it - meanInterval) * (it - meanInterval) } / candidateIntervals.size,
        )
        if (requireStableIntervals && variation / meanInterval > MAX_BEAT_VARIATION) {
            return TempoEstimate(null, 0f, lastOnsetSeconds)
        }
        val consistency = exp(-2.0 * variation / meanInterval)
        val eventSupport = (candidateIntervals.size.toFloat() / MAX_CONFIDENT_INTERVALS).coerceAtMost(1f)
        val elapsedSinceOnset = (timestampSeconds - beatOnsetSeconds).coerceAtLeast(0.0)
        val freshness = exp(-elapsedSinceOnset / CONFIDENCE_DECAY_SECONDS)
        val confidence = (eventSupport * consistency * freshness).toFloat().coerceIn(0f, 1f)

        return TempoEstimate(
            bpm = detectedBpm.takeIf { confidence >= MIN_RELIABLE_CONFIDENCE },
            confidence = confidence,
            lastOnsetSeconds = lastOnsetSeconds,
            beatOnsetSeconds = beatOnsetSeconds.takeIf { confidence >= MIN_RELIABLE_CONFIDENCE },
        )
    }

    private data class Onset(val seconds: Double, val strength: Float)
    private data class GridCandidate(val intervals: List<Double>, val beatOnsetSeconds: Double)
    private data class RmsSample(val seconds: Double, val rms: Float)

    private companion object {
        const val MIN_ONSET_INTERVAL_SECONDS = 0.16
        const val ATTACK_HISTORY_SECONDS = 0.10
        const val ATTACK_RISE_FACTOR = 1.45f
        const val ATTACK_REARM_FRACTION = 0.8f
        const val MIN_GRADUAL_RISE_BLOCKS = 4
        const val MIN_INTERVAL_SECONDS = 0.24
        const val MAX_INTERVAL_SECONDS = 2.2
        const val MIN_INTERVALS = 3
        const val MAX_INTERVALS = 5
        const val MAX_CONFIDENT_INTERVALS = 4f
        const val CONFIDENCE_DECAY_SECONDS = 2.5
        const val MIN_RELIABLE_CONFIDENCE = 0.45f
        const val NOISE_FLOOR_HOLD_SECONDS = 2.2
        const val ONSET_HISTORY_SECONDS = 8.0
        const val MIN_ACCENT_ONSETS = 3
        const val MIN_ACCENT_CONTRAST = 1.7f
        const val ACCENT_STRENGTH_FRACTION = 0.65f
        const val MAX_BEAT_VARIATION = 0.12
        const val MIN_GRID_BEATS = 5
        const val MIN_GRID_SPAN_SECONDS = 3.0
        const val MAX_GRID_EVENT_DISTANCE = 4
        const val MAX_GRID_ONSETS_PER_SECOND = 3.5
        const val MAX_GRID_TOLERANCE_SECONDS = 0.06
        const val GRID_TOLERANCE_FRACTION = 0.1
        const val GRID_ALIGNMENT_FRACTION = 0.08
        const val MIN_GRID_ALIGNMENT = 0.75
        const val MAX_GRID_TEMPO_DIFFERENCE = 0.08
    }
}
