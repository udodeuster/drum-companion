package com.udodeuster.drumcompanion.android

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class TempoTrackerTest {
    @Test
    fun generatedSteadyPulseProducesTempoEstimate() {
        val estimates = analyzePulseTrain(tempoBpm = 90, jitterSeconds = 0.0)
        val estimate = estimates.first { it.estimate.bpm != null }

        assertTrue(abs((estimate.estimate.bpm ?: 0) - 90) <= 5)
        assertTrue(estimate.estimate.confidence >= MIN_RELIABLE_CONFIDENCE)
        assertTrue(estimate.timestampSeconds <= 6.0)
    }

    @Test
    fun supportedTemposConvergeWithinSixSeconds() {
        for (targetBpm in listOf(60, 90, 120)) {
            val estimate = analyzePulseTrain(targetBpm, jitterSeconds = 0.0)
                .first { it.estimate.bpm != null }
            val detectedBpm = estimate.estimate.bpm ?: error("Expected a reliable tempo")

            assertTrue(abs(detectedBpm - targetBpm) <= 5)
            assertTrue(estimate.timestampSeconds <= 6.0)
        }
    }

    @Test
    fun jitteredPulseWithBackgroundNoiseStaysNearTargetTempo() {
        val estimates = analyzePulseTrain(tempoBpm = 90, jitterSeconds = 0.035)
        val estimate = estimates.first { it.estimate.bpm != null }
        val detectedBpm = estimate.estimate.bpm ?: error("Expected a reliable tempo")

        assertTrue(abs(detectedBpm - 90) <= 5)
        assertTrue(estimate.estimate.confidence >= MIN_RELIABLE_CONFIDENCE)
    }

    @Test
    fun sustainedGuitarLevelDoesNotRaiseNoiseFloorOverAttacks() {
        val tracker = TempoTracker()
        var estimate = TempoEstimate(null, 0f)
        for (frame in 0 until 15 * 50) {
            val isPlaying = frame >= 2 * 50
            val rms = when {
                !isPlaying -> 0.002f
                (frame - 2 * 50) % 25 == 0 -> 0.03f
                else -> 0.014f
            }
            estimate = tracker.observe(rms, frame / 50.0)
        }

        assertTrue("The guitar signal must not become the noise floor", tracker.onsetThreshold <= 0.0181f)
        assertTrue("Attacks must remain detectable", estimate.lastOnsetSeconds!! >= 14.5)
        assertTrue("The sustained pulse should remain reliable", estimate.bpm == 120)
    }

    @Test
    fun gradualAttacksAboveASustainedLevelProduceAPulse() {
        val tracker = TempoTracker()
        val levels = listOf(0.020f, 0.023f, 0.026f, 0.029f, 0.032f, 0.035f, 0.030f, 0.025f)
        val estimates = (0 until 50 * DURATION_SECONDS).map { frame ->
            val rms = levels.getOrElse(frame % 50) { 0.020f }
            TimedEstimate(frame / 50.0, tracker.observe(rms, frame / 50.0))
        }
        val reliable = estimates.firstOrNull { it.estimate.bpm != null }

        assertTrue("Gradual attacks should establish a pulse", reliable != null)
        assertTrue(abs((reliable?.estimate?.bpm ?: 0) - 60) <= 5)
        assertTrue((reliable?.timestampSeconds ?: Double.POSITIVE_INFINITY) <= 6.0)
        assertTrue(estimates.last().estimate.lastOnsetSeconds!! >= 7.0)
    }

    @Test
    fun smallGradualLevelChangesDoNotProduceAPulse() {
        val tracker = TempoTracker()
        val levels = listOf(0.020f, 0.021f, 0.022f, 0.023f, 0.024f, 0.025f, 0.024f, 0.022f)
        val estimates = (0 until 50 * DURATION_SECONDS).map { frame ->
            tracker.observe(levels.getOrElse(frame % 50) { 0.020f }, frame / 50.0)
        }

        assertTrue(estimates.all { it.bpm == null })
    }

    @Test
    fun suddenAttacksRemainDetectableWithoutAFullLevelDrop() {
        val tracker = TempoTracker()
        val estimates = (0 until 50 * 4).map { frame ->
            val rms = when {
                frame == 0 -> 0.04f
                frame % 25 == 0 -> 0.055f
                else -> 0.035f
            }
            tracker.observe(rms, frame / 50.0)
        }

        assertTrue(estimates.any { it.bpm == 120 })
    }

    @Test
    fun quietBackgroundCanRaiseTheNoiseFloorAfterActivityStops() {
        val tracker = TempoTracker()
        repeat(300) { frame ->
            val rms = if (frame < 50) 0.03f else 0.01f
            tracker.observe(rms, frame / 50.0)
        }

        assertTrue(tracker.onsetThreshold > 0.018f)
    }

    @Test
    fun accentedBeatsRemainReliableWithQuieterSubdivisions() {
        for (targetBpm in listOf(60, 90)) {
            val tracker = TempoTracker()
            val attacks = mutableMapOf<Int, Float>()
            val beatFrames = SAMPLE_RATE_HZ * 60.0 / targetBpm
            for (step in 0 until 36) {
                val frame = kotlin.math.round(step * beatFrames / 4).toInt()
                attacks[frame] = if (step % 4 == 0) 0.18f else 0.05f
            }
            val estimates = (0 until SAMPLE_RATE_HZ * 6).map { frame ->
                tracker.observe(attacks[frame] ?: 0.005f, frame.toDouble() / SAMPLE_RATE_HZ)
            }
            val reliable = estimates.filter { it.bpm != null }
            assertTrue("Expected a reliable $targetBpm BPM pulse", reliable.isNotEmpty())
            assertTrue(
                "Subdivisions must not produce an incorrect reliable tempo",
                reliable.all { abs((it.bpm ?: 0) - targetBpm) <= 5 },
            )
        }
    }

    @Test
    fun quieterSubdivisionsDoNotChangeTheBeatAnchor() {
        val tracker = TempoTracker()
        var estimate = TempoEstimate(null, 0f)
        for (frame in 0..575) {
            val rms = when {
                frame % 100 == 0 -> 0.18f
                frame % 25 == 0 -> 0.05f
                else -> 0.005f
            }
            estimate = tracker.observe(rms, frame / 100.0)
        }

        assertTrue(estimate.bpm == 60)
        assertTrue(estimate.lastOnsetSeconds == 5.75)
        assertTrue(estimate.beatOnsetSeconds == 5.0)
    }

    @Test
    fun mixedSubdivisionsWithJitterFollowAccentedBeats() {
        val tracker = TempoTracker()
        val random = Random(31)
        val attacks = mutableMapOf<Int, Float>()
        val beatFrames = SAMPLE_RATE_HZ * 60.0 / 90
        for (step in 0 until 36) {
            val subdivision = step % 4
            val include = subdivision == 0 ||
                (step / 4 % 2 == 0 && subdivision == 2) ||
                (step / 4 % 2 == 1 && subdivision in listOf(1, 3))
            if (!include) continue
            val jitter = if (step == 0) 0.0 else random.nextDouble(-2.0, 2.0)
            val frame = kotlin.math.round(step * beatFrames / 4 + jitter).toInt()
            attacks[frame] = if (subdivision == 0) 0.06f else 0.028f
        }
        val estimates = (0 until SAMPLE_RATE_HZ * 6).map { frame ->
            val background = random.nextDouble(0.001, 0.010).toFloat()
            tracker.observe(attacks[frame] ?: background, frame / 100.0)
        }
        val reliable = estimates.filter { it.bpm != null }

        assertTrue(reliable.isNotEmpty())
        assertTrue(reliable.all { abs((it.bpm ?: 0) - 90) <= 5 })
    }

    @Test
    fun steadyBeatsCanHaveUnevenStrengthAndExtraAttacks() {
        val tracker = TempoTracker()
        val attacks = mapOf(
            0 to 0.04f, 50 to 0.065f, 67 to 0.055f,
            133 to 0.024f, 150 to 0.027f, 200 to 0.044f,
            250 to 0.063f, 267 to 0.03f, 333 to 0.058f,
            350 to 0.029f, 400 to 0.032f, 450 to 0.060f, 467 to 0.045f,
        )
        val estimates = (0 until 500).map { frame ->
            tracker.observe(attacks[frame] ?: 0.005f, frame / 100.0)
        }
        val reliable = estimates.filter { it.bpm != null }

        assertTrue("Expected a reliable pulse despite uneven accents", reliable.isNotEmpty())
        assertTrue(reliable.all { abs((it.bpm ?: 0) - 90) <= 5 })
        val afterSilence = (500..850).map { frame -> tracker.observe(0f, frame / 100.0) }.last()
        assertTrue("The pulse must expire after silence", afterSilence.bpm == null)
    }

    @Test
    fun unevenBeatIntervalsUseTheMiddleOfAnEvenSizedSample() {
        val tracker = TempoTracker()
        val attacks = setOf(0, 50, 72, 140, 160, 206, 228, 278, 350, 420)
        var estimate = TempoEstimate(null, 0f)
        for (frame in 0..420) {
            estimate = tracker.observe(if (frame in attacks) 0.04f else 0.005f, frame / 100.0)
        }

        assertTrue("Expected approximately 86 BPM", estimate.bpm?.let { abs(it - 86) <= 1 } == true)
    }

    @Test
    fun briefFastSubdivisionsDoNotEstablishAPulse() {
        val tracker = TempoTracker()
        val estimates = (0..172).map { frame ->
            val rms = when {
                frame == 0 -> 0.06f
                frame % 43 == 0 -> 0.025f
                else -> 0.005f
            }
            tracker.observe(rms, frame / 100.0)
        }

        assertTrue(estimates.all { it.bpm == null })
    }

    @Test
    fun octaveAmbiguousFastAttacksDoNotProduceReliableTempo() {
        val tracker = TempoTracker()
        val estimates = (0 until SAMPLE_RATE_HZ * 6).map { frame ->
            tracker.observe(if (frame % 25 == 0) 0.18f else 0.005f, frame / 100.0)
        }

        assertTrue(estimates.all { it.bpm == null })
    }

    @Test
    fun competingPulsesDoNotProduceAConfidentBeat() {
        val tracker = TempoTracker()
        val attacks = setOf(0, 80, 100, 160, 200, 240, 300, 320, 400)
        var estimate = TempoEstimate(null, 0f)
        for (frame in 0..400) {
            estimate = tracker.observe(if (frame in attacks) 0.18f else 0.005f, frame / 100.0)
        }

        assertTrue("Two equally supported pulse grids are ambiguous", estimate.bpm == null)
        for (frame in 401..800) {
            estimate = tracker.observe(if (frame % 100 == 0) 0.18f else 0.005f, frame / 100.0)
        }
        assertTrue("A later consistent pulse should resolve the ambiguity", estimate.bpm == 60)
    }

    @Test
    fun singleInRangeOctaveRequiresMoreEvidence() {
        val tracker = TempoTracker()
        val estimates = (0 until SAMPLE_RATE_HZ * 6).map { frame ->
            tracker.observe(if (frame % 40 == 0) 0.18f else 0.005f, frame / 100.0)
        }

        assertTrue(estimates.take(200).all { it.bpm == null })
        assertTrue(estimates.any { it.bpm == 75 })
    }

    @Test
    fun irregularAccentsDoNotProduceReliableTempo() {
        val tracker = TempoTracker()
        val accents = setOf(0, 70, 170, 250)
        val subdivisions = setOf(25, 100, 200)
        val estimates = (0..250).map { frame ->
            val rms = when (frame) {
                in accents -> 0.18f
                in subdivisions -> 0.05f
                else -> 0.005f
            }
            tracker.observe(rms, frame / 100.0)
        }

        assertTrue(estimates.all { it.bpm == null })
    }

    @Test
    fun subThresholdNoiseDoesNotProduceTempoEstimate() {
        val tracker = TempoTracker()
        val noise = Random(17)
        val estimates = (0 until SAMPLE_RATE_HZ * DURATION_SECONDS).mapNotNull { frame ->
            tracker.observe(
                rms = noise.nextDouble(0.001, 0.014).toFloat(),
                timestampSeconds = frame.toDouble() / SAMPLE_RATE_HZ,
            ).bpm
        }

        assertTrue(estimates.isEmpty())
    }

    @Test
    fun fluctuatingLoudNoiseDoesNotProduceReliableTempo() {
        for (seed in 0..63) {
            val tracker = TempoTracker()
            val noise = Random(seed)
            val estimates = (0 until 50 * DURATION_SECONDS).mapNotNull { frame ->
                val estimate = tracker.observe(noise.nextDouble(0.005, 0.045).toFloat(), frame / 50.0)
                estimate.bpm?.let { "$frame:$it:${estimate.confidence}" }
            }
            assertTrue("Unexpected tempo for noise seed $seed: ${estimates.take(3)}", estimates.isEmpty())
        }
    }

    @Test
    fun silenceDoesNotProduceTempoEstimate() {
        val tracker = TempoTracker()
        val estimates = (0 until SAMPLE_RATE_HZ * DURATION_SECONDS).mapNotNull { frame ->
            tracker.observe(
                rms = 0f,
                timestampSeconds = frame.toDouble() / SAMPLE_RATE_HZ,
            ).bpm
        }

        assertTrue(estimates.isEmpty())
    }

    @Test
    fun tempoBecomesUnavailableAfterThePulseStops() {
        val tracker = TempoTracker()
        val pulseFrames = mutableSetOf<Int>()
        var nextPulseFrame = 0.0
        while (nextPulseFrame < SAMPLE_RATE_HZ * 4) {
            pulseFrames.add(nextPulseFrame.toInt())
            nextPulseFrame += SAMPLE_RATE_HZ * 60.0 / 90
        }

        var reliableDuringPulse = false
        var estimateAfterSilence: TempoEstimate? = null
        for (frame in 0 until SAMPLE_RATE_HZ * DURATION_SECONDS) {
            val isActivePeriod = frame < SAMPLE_RATE_HZ * 4
            val rms = when {
                !isActivePeriod -> 0f
                frame in pulseFrames -> 0.18f
                else -> 0.005f
            }
            val estimate = tracker.observe(rms, frame.toDouble() / SAMPLE_RATE_HZ)
            if (isActivePeriod && estimate.bpm != null) reliableDuringPulse = true
            if (frame == SAMPLE_RATE_HZ * 7) estimateAfterSilence = estimate
        }

        val staleEstimate = estimateAfterSilence ?: error("Expected an estimate after silence")
        assertTrue(reliableDuringPulse)
        assertTrue(staleEstimate.bpm == null)
        assertTrue(staleEstimate.confidence < MIN_RELIABLE_CONFIDENCE)
    }

    private fun analyzePulseTrain(tempoBpm: Int, jitterSeconds: Double): List<TimedEstimate> {
        val tracker = TempoTracker()
        val random = Random(29)
        val pulseFrames = mutableSetOf<Int>()
        var nextPulseFrame = 0.0
        while (nextPulseFrame < SAMPLE_RATE_HZ * DURATION_SECONDS) {
            pulseFrames.add(nextPulseFrame.toInt())
            val jitterFrames = if (jitterSeconds == 0.0) {
                0.0
            } else {
                random.nextDouble(-jitterSeconds, jitterSeconds) * SAMPLE_RATE_HZ
            }
            nextPulseFrame +=
                60.0 / tempoBpm * SAMPLE_RATE_HZ +
                jitterFrames
        }

        return (0 until SAMPLE_RATE_HZ * DURATION_SECONDS).map { frame ->
            val backgroundNoise = random.nextDouble(0.001, 0.014).toFloat()
            val rms = if (frame in pulseFrames) 0.18f else backgroundNoise
            val timestamp = frame.toDouble() / SAMPLE_RATE_HZ
            TimedEstimate(timestamp, tracker.observe(rms, timestamp))
        }
    }

    private data class TimedEstimate(
        val timestampSeconds: Double,
        val estimate: TempoEstimate,
    )

    private companion object {
        const val SAMPLE_RATE_HZ = 100
        const val DURATION_SECONDS = 8
        const val MIN_RELIABLE_CONFIDENCE = 0.45f
    }
}
