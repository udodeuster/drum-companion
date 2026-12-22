package com.udodeuster.drumcompanion.android

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max

internal data class InputDiagnostics(
    val peakRms: Float,
    val threshold: Float,
    val aboveThresholdBlocks: Int,
    val onsets: Int,
    val recentIntervals: List<Double>,
    val firstSeconds: List<InputDiagnosticSecond>,
    val firstOnsets: List<InputDiagnosticOnset>,
)

internal data class InputDiagnosticSecond(
    val peakRms: Float,
    val aboveThresholdBlocks: Int,
    val onsets: Int,
    val blocks: Int,
    val reliableBlocks: Int,
    val minBpm: Int?,
    val maxBpm: Int?,
)

internal data class InputDiagnosticOnset(val seconds: Double, val rms: Float)

internal class InputDiagnosticTimeline {
    private var startSeconds: Double? = null
    private val completedSeconds = mutableListOf<InputDiagnosticSecond>()
    private val firstOnsets = mutableListOf<InputDiagnosticOnset>()
    private var peakRms = 0f
    private var aboveThresholdBlocks = 0
    private var onsets = 0
    private var blocks = 0
    private var reliableBlocks = 0
    private var minBpm: Int? = null
    private var maxBpm: Int? = null

    fun observe(rms: Float, threshold: Float, onset: Boolean, timestampSeconds: Double, bpm: Int?) {
        val start = startSeconds ?: timestampSeconds.also { startSeconds = it }
        val elapsedSeconds = (timestampSeconds - start).toInt().coerceIn(0, DURATION_SECONDS)
        while (completedSeconds.size < elapsedSeconds) {
            completedSeconds.add(
                InputDiagnosticSecond(peakRms, aboveThresholdBlocks, onsets, blocks, reliableBlocks, minBpm, maxBpm),
            )
            peakRms = 0f
            aboveThresholdBlocks = 0
            onsets = 0
            blocks = 0
            reliableBlocks = 0
            minBpm = null
            maxBpm = null
        }
        if (completedSeconds.size == DURATION_SECONDS) return
        blocks++
        peakRms = max(peakRms, rms)
        if (rms >= threshold) aboveThresholdBlocks++
        if (bpm != null) {
            reliableBlocks++
            minBpm = minOf(minBpm ?: bpm, bpm)
            maxBpm = maxOf(maxBpm ?: bpm, bpm)
        }
        if (onset) {
            onsets++
            firstOnsets.add(InputDiagnosticOnset(timestampSeconds - start, rms))
        }
    }

    fun snapshot(): List<InputDiagnosticSecond> = completedSeconds.toList()
    fun onsetSnapshot(): List<InputDiagnosticOnset> = firstOnsets.toList()

    private companion object {
        const val DURATION_SECONDS = 15
    }
}

internal class AudioEngine(
    private val onTempoEstimate: (TempoEstimate) -> Unit,
    private val onError: (String) -> Unit,
    private val onInputDiagnostics: (InputDiagnostics) -> Unit,
    private val drumSamples: DrumSamples,
    initialTempoBpm: Int = 92,
    minTempoBpm: Int = TempoRange.DEFAULT_MIN_BPM,
    maxTempoBpm: Int = TempoRange.DEFAULT_MAX_BPM,
    initialGrooveSettings: GrooveSettings = GrooveSettings(),
    initialSavedGroove: SavedGroove? = null,
) {
    private val inputSampleRate = 16_000
    private val outputSampleRate = 44_100
    private val blockFrames = 256
    private val tracker = TempoTracker(minTempoBpm, maxTempoBpm)
    private val phaseFollower = BeatPhaseFollower()
    private val pauseController = GroovePauseController()
    private val pendingPhaseObservation = AtomicReference<PhaseObservation?>(null)
    private var accompanimentStartGate = AccompanimentStartGate()

    @Volatile
    var groovePattern = GroovePatternGenerator.generate(initialGrooveSettings)
        private set

    @Volatile
    private var savedGroovePattern = initialSavedGroove?.let(SavedGroovePattern::fromGroove)

    @Volatile
    private var running = false

    @Volatile
    private var pauseState = GroovePauseState()

    @Volatile
    private var playbackStartTimeSeconds = 0.0

    @Volatile
    private var tempoBpm = initialTempoBpm

    @Volatile
    var masterLevel = 0.65f
        private set

    private var recorder: AudioRecord? = null
    private var track: AudioTrack? = null
    private var captureThread: Thread? = null
    private var playbackThread: Thread? = null

    fun start() {
        check(!running) { "Audio is already running" }
        accompanimentStartGate = AccompanimentStartGate()
        val inputBufferBytes = AudioRecord.getMinBufferSize(
            inputSampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(inputBufferBytes > 0) { "This device does not support microphone capture" }

        val outputBufferBytes = AudioTrack.getMinBufferSize(
            outputSampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(outputBufferBytes > 0) { "This device does not support audio playback" }

        val input = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            inputSampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            max(inputBufferBytes, inputSampleRate / 2),
        )
        check(input.state == AudioRecord.STATE_INITIALIZED) {
            input.release()
            "Unable to initialize the microphone"
        }

        val outputFormat = AudioFormat.Builder()
            .setSampleRate(outputSampleRate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()
        val outputAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val output = try {
            AudioTrack.Builder()
                .setAudioAttributes(outputAttributes)
                .setAudioFormat(outputFormat)
                .setBufferSizeInBytes(max(outputBufferBytes, blockFrames * 2 * 2 * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
        } catch (exception: IllegalArgumentException) {
            input.release()
            throw exception
        } catch (exception: IllegalStateException) {
            input.release()
            throw exception
        } catch (exception: UnsupportedOperationException) {
            input.release()
            throw exception
        }
        if (output.state != AudioTrack.STATE_INITIALIZED) {
            input.release()
            output.release()
            error("Unable to initialize audio playback")
        }

        try {
            input.startRecording()
            output.play()
        } catch (exception: IllegalStateException) {
            input.release()
            output.release()
            throw IllegalStateException("Unable to start audio: ${exception.message}", exception)
        } catch (exception: SecurityException) {
            input.release()
            output.release()
            throw exception
        }

        recorder = input
        track = output
        running = true
        playbackStartTimeSeconds = System.nanoTime() / 1_000_000_000.0
        captureThread = Thread({ captureLoop(input) }, "DrumCompanion-Microphone").also { it.start() }
        playbackThread = Thread({
            try {
                playbackLoop(output)
            } catch (exception: IllegalStateException) {
                if (running) onError("Audio playback stopped: ${exception.message}")
                running = false
            }
        }, "DrumCompanion-Playback").also { it.start() }
    }

    fun setMasterLevel(level: Float) {
        require(level in 0f..1f) { "Master level must be between 0 and 1" }
        masterLevel = level
    }

    fun setTempoBpm(bpm: Int) {
        require(bpm in 30..300) { "Tempo must be between 30 and 300 BPM" }
        tempoBpm = bpm
    }

    fun acceptDetectedPulse(bpm: Int, onsetSeconds: Double) {
        setTempoBpm(bpm)
        accompanimentStartGate.acceptReliablePulse(onsetSeconds, bpm)
    }

    val hasDetectedPulse: Boolean get() = accompanimentStartGate.hasAcceptedPulse

    fun setGrooveSettings(settings: GrooveSettings) {
        groovePattern = GroovePatternGenerator.generate(settings)
    }

    fun setSavedGroove(groove: SavedGroove?) {
        savedGroovePattern = groove?.let(SavedGroovePattern::fromGroove)
    }

    fun stop() {
        running = false
        try {
            recorder?.stop()
        } catch (_: IllegalStateException) {
            // The recorder may not have reached the recording state.
        }
        try {
            track?.pause()
            track?.flush()
        } catch (_: IllegalStateException) {
            // The track may already have stopped after an audio-device error.
        }

        try {
            captureThread?.join(500)
            playbackThread?.join(500)
        } catch (exception: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        recorder?.release()
        track?.release()
        recorder = null
        track = null
        captureThread = null
        playbackThread = null
    }

    private fun captureLoop(input: AudioRecord) {
        val samples = ShortArray(320)
        var lastEstimatePublishedSeconds = Double.NEGATIVE_INFINITY
        var lastPhaseOnsetSeconds: Double? = null
        var previousOnsetSeconds: Double? = null
        val recentIntervals = ArrayDeque<Double>()
        var peakRms = 0f
        var aboveThresholdBlocks = 0
        var onsetCount = 0
        val diagnosticTimeline = InputDiagnosticTimeline()
        try {
            while (running) {
                val count = input.read(samples, 0, samples.size, AudioRecord.READ_BLOCKING)
                if (count < 0) {
                    if (running) onError("Microphone capture failed (code $count)")
                    running = false
                    return
                }
                if (count == 0) continue

                var sumSquares = 0.0
                for (index in 0 until count) {
                    val value = samples[index] / 32768.0
                    sumSquares += value * value
                }
                val rms = kotlin.math.sqrt(sumSquares / count).toFloat()
                val timestampSeconds = System.nanoTime() / 1_000_000_000.0
                val threshold = tracker.onsetThreshold
                peakRms = max(peakRms, rms)
                if (rms >= threshold) aboveThresholdBlocks++
                val estimate = tracker.observe(rms, timestampSeconds)
                val onsetSeconds = estimate.lastOnsetSeconds
                val onsetDetected = onsetSeconds != null && onsetSeconds != previousOnsetSeconds
                diagnosticTimeline.observe(rms, threshold, onsetDetected, timestampSeconds, estimate.bpm)
                if (onsetDetected) {
                    previousOnsetSeconds?.let {
                        if (recentIntervals.size == 10) recentIntervals.removeFirst()
                        recentIntervals.addLast(onsetSeconds - it)
                    }
                    previousOnsetSeconds = onsetSeconds
                    onsetCount++
                }
                val currentMeter = savedGroovePattern?.meter ?: groovePattern.settings.meter
                pauseState = pauseController.update(
                    timestampSeconds = timestampSeconds,
                    onsetSeconds = onsetSeconds,
                    detectedTempoBpm = estimate.bpm,
                    acceptedTempoBpm = tempoBpm,
                    confidence = estimate.confidence,
                    beatsPerBar = currentMeter.beatsPerBar,
                )
                val beatOnsetSeconds = estimate.beatOnsetSeconds
                if (beatOnsetSeconds != null && beatOnsetSeconds != lastPhaseOnsetSeconds) {
                    lastPhaseOnsetSeconds = beatOnsetSeconds
                    if (estimate.bpm != null) {
                        pendingPhaseObservation.set(
                            PhaseObservation(
                                onsetSeconds = beatOnsetSeconds,
                                confidence = estimate.confidence,
                                tempoBpm = estimate.bpm,
                            ),
                        )
                    }
                }
                if (timestampSeconds - lastEstimatePublishedSeconds >= ESTIMATE_UPDATE_INTERVAL_SECONDS) {
                    onTempoEstimate(estimate)
                    onInputDiagnostics(
                        InputDiagnostics(
                            peakRms,
                            threshold,
                            aboveThresholdBlocks,
                            onsetCount,
                            recentIntervals.toList(),
                            diagnosticTimeline.snapshot(),
                            diagnosticTimeline.onsetSnapshot(),
                        ),
                    )
                    lastEstimatePublishedSeconds = timestampSeconds
                }
            }
        } catch (exception: IllegalStateException) {
            if (running) onError("Microphone capture stopped: ${exception.message}")
            running = false
        } catch (exception: SecurityException) {
            if (running) onError("Microphone permission was revoked.")
            running = false
        }
    }

    private fun playbackLoop(output: AudioTrack) {
        val mixer = SampleMixer(drumSamples)
        val pcm = ShortArray(blockFrames * 2)
        var renderedFrames = 0L
        var nextTickFrame = 0.0
        var tick = 0
        var previousStepCount = savedGroovePattern?.stepCount ?: groovePattern.steps.size
        var accompanimentStarted = false

        while (running) {
            if (!accompanimentStarted) {
                val firstBeat = accompanimentStartGate.prepareBlock(
                    pcm, renderedFrames, playbackStartTimeSeconds, outputSampleRate,
                )
                if (firstBeat == null) {
                    renderedFrames += blockFrames
                    if (!writePcm(output, pcm)) return
                    continue
                }
                nextTickFrame = firstBeat
                accompanimentStarted = true
            }
            val currentPauseState = pauseState
            val currentGroovePattern = groovePattern
            val currentSavedPattern = savedGroovePattern
            val stepCount = currentSavedPattern?.stepCount ?: currentGroovePattern.steps.size
            if (stepCount != previousStepCount) {
                tick = (tick / previousStepCount) * stepCount +
                    (tick % previousStepCount) * stepCount / previousStepCount
                previousStepCount = stepCount
            }
            val observation = pendingPhaseObservation.getAndSet(null)
            if (observation != null) {
                val currentTempoBpm = tempoBpm
                nextTickFrame = phaseFollower.adjustNextBeatFrame(
                    nextBeatFrame = nextTickFrame,
                    earliestUnscheduledFrame = renderedFrames.toDouble(),
                    observedOnsetSeconds = observation.onsetSeconds,
                    nextBeatTimeSeconds = playbackStartTimeSeconds + nextTickFrame / outputSampleRate,
                    beatIntervalSeconds = 60.0 / currentTempoBpm,
                    confidence = observation.confidence,
                    observedTempoBpm = observation.tempoBpm,
                    acceptedTempoBpm = currentTempoBpm,
                    sampleRateHz = outputSampleRate,
                )
            }

            var stepIndex = tick % stepCount
            var eventFrame = nextTickFrame +
                outputSampleRate * stepOffsetSeconds(currentGroovePattern, currentSavedPattern, stepIndex, tempoBpm)
            for (frame in 0 until blockFrames) {
                if (renderedFrames >= eventFrame) {
                    if (currentSavedPattern != null) {
                        currentSavedPattern.triggerStep(mixer, stepIndex, currentPauseState.kickOnly)
                    } else {
                        val step = currentGroovePattern.steps[stepIndex]
                        if (step.kick) mixer.trigger(DrumInstrument.KICK, 1.44f)
                        if (!currentPauseState.kickOnly) {
                            if (step.snare) mixer.trigger(DrumInstrument.SNARE, 0.72f)
                            val barIndex = tick / stepCount
                            if (step.ghostSnare && barIndex % 2 == 1) mixer.trigger(DrumInstrument.SNARE, 0.14f)
                            if (step.hat) mixer.trigger(DrumInstrument.CLOSED_HAT, 0.22f)
                        }
                    }
                    tick += 1
                    nextTickFrame += outputSampleRate *
                        (currentSavedPattern?.stepDurationSeconds(tempoBpm)
                            ?: currentGroovePattern.settings.meter.stepDurationSeconds(tempoBpm))
                    stepIndex = tick % stepCount
                    eventFrame = nextTickFrame +
                        outputSampleRate * stepOffsetSeconds(
                            currentGroovePattern, currentSavedPattern, stepIndex, tempoBpm,
                        )
                }

                mixer.writeFrame(
                    pcm,
                    frame * 2,
                    masterLevel * currentPauseState.intensityScale * currentGroovePattern.settings.intensity,
                    currentGroovePattern.settings.isMuted,
                )
                renderedFrames += 1
            }
            if (!writePcm(output, pcm)) return
        }
        mixer.clear()
    }

    private fun writePcm(output: AudioTrack, pcm: ShortArray): Boolean {
        var offset = 0
        while (offset < pcm.size && running) {
            val written = try {
                output.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
            } catch (exception: IllegalStateException) {
                if (running) onError("Audio playback stopped: ${exception.message}")
                running = false
                return false
            }
            if (written <= 0) {
                if (running) onError("Audio playback failed (code $written)")
                running = false
                return false
            }
            offset += written
        }
        return running
    }

    private fun stepOffsetSeconds(
        automatic: GroovePattern,
        saved: SavedGroovePattern?,
        stepIndex: Int,
        bpm: Int,
    ): Double = saved?.stepOffsetSeconds(stepIndex, bpm, automatic.settings.feel)
        ?: automatic.stepOffsetSeconds(stepIndex, bpm)

    private data class PhaseObservation(
        val onsetSeconds: Double,
        val confidence: Float,
        val tempoBpm: Int,
    )

    private companion object {
        const val ESTIMATE_UPDATE_INTERVAL_SECONDS = 0.25
    }
}
