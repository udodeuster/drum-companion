package com.udodeuster.drumcompanion.android

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.max

internal class GroovePreviewPlayer(
    private val samples: DrumSamples,
    initialDraft: GrooveDraft,
    private val tempoBpm: Int,
    initialSettings: GrooveSettings,
    initialMasterLevel: Float,
    private val onError: (String) -> Unit,
) {
    @Volatile
    private var pattern = SavedGroovePattern.fromDraft(initialDraft)

    @Volatile
    private var settings = initialSettings

    @Volatile
    private var masterLevel = initialMasterLevel

    @Volatile
    private var running = false

    private var track: AudioTrack? = null
    private var thread: Thread? = null

    fun updateDraft(draft: GrooveDraft) {
        pattern = SavedGroovePattern.fromDraft(draft)
    }

    fun updateSettings(settings: GrooveSettings, masterLevel: Float) {
        this.settings = settings
        this.masterLevel = masterLevel
    }

    fun start() {
        check(!running) { "Preview is already running." }
        val minimumBuffer = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minimumBuffer > 0) { "This device does not support audio playback." }
        val output = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build(),
            )
            .setBufferSizeInBytes(max(minimumBuffer, BLOCK_FRAMES * 2 * 2 * 4))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        if (output.state != AudioTrack.STATE_INITIALIZED) {
            output.release()
            error("Unable to initialize preview playback.")
        }
        try {
            output.play()
        } catch (exception: IllegalStateException) {
            output.release()
            throw exception
        }
        track = output
        running = true
        thread = Thread({ render(output) }, "DrumCompanion-Preview").also { it.start() }
    }

    fun stop() {
        running = false
        try {
            track?.pause()
            track?.flush()
        } catch (_: IllegalStateException) {
            // The output may already have stopped after a device error.
        }
        try {
            thread?.join(500)
        } catch (exception: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        track?.release()
        track = null
        thread = null
    }

    private fun render(output: AudioTrack) {
        val mixer = SampleMixer(samples)
        val pcm = ShortArray(BLOCK_FRAMES * 2)
        var frames = 0L
        var nextTickFrame = 0.0
        var tick = 0
        var previousStepCount = pattern.stepCount
        try {
            while (running) {
                val currentPattern = pattern
                val currentSettings = settings
                val stepCount = currentPattern.stepCount
                if (stepCount != previousStepCount) {
                    tick = (tick / previousStepCount) * stepCount +
                        (tick % previousStepCount) * stepCount / previousStepCount
                    previousStepCount = stepCount
                }
                var step = tick % stepCount
                var eventFrame = nextTickFrame + SAMPLE_RATE *
                    currentPattern.stepOffsetSeconds(step, tempoBpm, currentSettings.feel)
                for (frame in 0 until BLOCK_FRAMES) {
                    if (frames >= eventFrame) {
                        currentPattern.triggerStep(mixer, step)
                        tick++
                        nextTickFrame += SAMPLE_RATE * currentPattern.stepDurationSeconds(tempoBpm)
                        step = tick % stepCount
                        eventFrame = nextTickFrame + SAMPLE_RATE *
                            currentPattern.stepOffsetSeconds(step, tempoBpm, currentSettings.feel)
                    }
                    mixer.writeFrame(
                        pcm, frame * 2, masterLevel * currentSettings.intensity, currentSettings.isMuted,
                    )
                    frames++
                }
                var offset = 0
                while (offset < pcm.size && running) {
                    val written = output.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
                    if (written <= 0) error("Preview playback failed (code $written).")
                    offset += written
                }
            }
        } catch (exception: IllegalStateException) {
            if (running) onError("Preview playback stopped: ${exception.message}")
            running = false
        } finally {
            mixer.clear()
        }
    }

    private companion object {
        const val SAMPLE_RATE = 44_100
        const val BLOCK_FRAMES = 256
    }
}
