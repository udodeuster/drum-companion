package com.udodeuster.drumcompanion.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.graphics.drawable.Icon
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.io.IOException

internal data class AudioSessionState(
    val statusMessage: String = "Ready",
    val tempoBpm: Int? = null,
    val tempoConfidence: Float = 0f,
    val minTempoBpm: Int = TempoRange.DEFAULT_MIN_BPM,
    val maxTempoBpm: Int = TempoRange.DEFAULT_MAX_BPM,
    val isTempoLocked: Boolean = true,
    val grooveSettings: GrooveSettings = GrooveSettings(),
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val isPreviewing: Boolean = false,
    val previewGrooveId: String? = null,
    val selectedGroove: SavedGroove? = null,
    val inputDiagnostics: InputDiagnostics? = null,
    val masterLevel: Float = 0.65f,
) {
    val canStartPreview: Boolean get() = !isRunning && !isPaused && !isPreviewing
    val canStartLive: Boolean get() = !isPreviewing
}

class AudioSessionService : Service() {
    inner class LocalBinder : Binder() {
        val service: AudioSessionService
            get() = this@AudioSessionService
    }

    private val binder = LocalBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private val stateListeners = mutableSetOf<(AudioSessionState) -> Unit>()
    private val tempoController = TempoController()
    private var state = AudioSessionState()
    private var audioEngine: AudioEngine? = null
    private var previewPlayer: GroovePreviewPlayer? = null
    private var drumSamples: DrumSamples? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var isForeground = false
    private var tempoControlMessage: String? = null
    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        if (focusChange < 0) {
            mainHandler.post {
                if (state.isPreviewing) stopPreview("Preview stopped because audio focus was lost.")
                else pauseForAudioFocus()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onUnbind(intent: Intent?): Boolean {
        if (state.isPreviewing) stopPreview("Preview stopped when the app was backgrounded.")
        return super.onUnbind(intent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startSession()
            ACTION_RESUME -> resumeSession()
            ACTION_STOP -> stopSession()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        previewPlayer?.stop()
        previewPlayer = null
        audioEngine?.stop()
        audioEngine = null
        abandonAudioFocus()
        super.onDestroy()
    }

    internal fun addStateListener(listener: (AudioSessionState) -> Unit) {
        stateListeners.add(listener)
        listener(state)
    }

    internal fun removeStateListener(listener: (AudioSessionState) -> Unit) {
        stateListeners.remove(listener)
    }

    internal fun setMasterLevel(level: Float) {
        audioEngine?.setMasterLevel(level)
        previewPlayer?.updateSettings(state.grooveSettings, level)
        publishState(state.copy(masterLevel = level), refreshNotification = false)
    }

    internal fun setGrooveSettings(settings: GrooveSettings) {
        val selected = state.selectedGroove?.takeIf { it.meter == settings.meter }
        if (state.selectedGroove != null && selected == null) audioEngine?.setSavedGroove(null)
        audioEngine?.setGrooveSettings(settings)
        previewPlayer?.updateSettings(settings, state.masterLevel)
        publishState(state.copy(grooveSettings = settings, selectedGroove = selected), refreshNotification = false)
    }

    internal fun selectGroove(groove: SavedGroove?) {
        if (state.isPreviewing) {
            publishState(state.copy(statusMessage = "Stop the preview before selecting a groove."))
            return
        }
        val settings = groove?.let { state.grooveSettings.copy(meter = it.meter) } ?: state.grooveSettings
        audioEngine?.setGrooveSettings(settings)
        audioEngine?.setSavedGroove(groove)
        publishState(state.copy(grooveSettings = settings, selectedGroove = groove), refreshNotification = false)
    }

    internal fun updateSelectedGroove(groove: SavedGroove) {
        if (state.selectedGroove?.id != groove.id) return
        val settings = state.grooveSettings.copy(meter = groove.meter)
        audioEngine?.setGrooveSettings(settings)
        audioEngine?.setSavedGroove(groove)
        publishState(state.copy(grooveSettings = settings, selectedGroove = groove), refreshNotification = false)
    }

    internal fun removeSelectedGroove(id: String) {
        if (state.selectedGroove?.id == id) selectGroove(null)
    }

    internal fun startPreview(draft: GrooveDraft) {
        if (state.isRunning || state.isPaused || audioEngine != null || isForeground) {
            publishState(state.copy(statusMessage = "Stop the live session before starting a preview."))
            return
        }
        if (!state.canStartPreview) {
            publishState(state.copy(statusMessage = "Stop the current preview first."))
            return
        }
        if (!requestAudioFocus()) {
            publishState(state.copy(statusMessage = "Audio focus is unavailable for preview."))
            return
        }
        try {
            val samples = drumSamples ?: DrumSamples.load { path -> assets.open(path) }.also { drumSamples = it }
            lateinit var player: GroovePreviewPlayer
            player = GroovePreviewPlayer(
                samples = samples,
                initialDraft = draft,
                tempoBpm = (state.tempoBpm ?: 100).coerceIn(state.minTempoBpm, state.maxTempoBpm),
                initialSettings = state.grooveSettings,
                initialMasterLevel = state.masterLevel,
                onError = { error ->
                    mainHandler.post {
                        if (previewPlayer === player) stopPreview(error)
                    }
                },
            )
            previewPlayer = player
            player.start()
            publishState(
                state.copy(
                    statusMessage = "Preview playing · tap Stop preview before starting a live session.",
                    isPreviewing = true,
                    previewGrooveId = draft.id,
                ),
                refreshNotification = false,
            )
        } catch (exception: IOException) {
            stopPreview("Unable to load drum samples: ${exception.message}")
        } catch (exception: IllegalArgumentException) {
            stopPreview("Unable to start preview: ${exception.message}")
        } catch (exception: IllegalStateException) {
            stopPreview("Unable to start preview: ${exception.message}")
        } catch (exception: SecurityException) {
            stopPreview("Audio permission was denied for preview.")
        } catch (exception: UnsupportedOperationException) {
            stopPreview("This device does not support preview playback.")
        }
    }

    internal fun updatePreview(draft: GrooveDraft) {
        if (state.isPreviewing && state.previewGrooveId == draft.id) {
            previewPlayer?.updateDraft(draft)
        }
    }

    internal fun stopPreview(message: String = "Preview stopped.") {
        if (state.isRunning || state.isPaused || audioEngine != null || isForeground) return
        previewPlayer?.stop()
        previewPlayer = null
        abandonAudioFocus()
        publishState(
            state.copy(statusMessage = message, isPreviewing = false, previewGrooveId = null),
            refreshNotification = false,
        )
    }

    internal fun setTempoRange(minTempoBpm: Int, maxTempoBpm: Int) {
        if (state.isRunning || state.isPaused) {
            publishState(state.copy(statusMessage = "Stop the session before changing the BPM range."))
            return
        }
        try {
            tempoController.setTempoRange(minTempoBpm, maxTempoBpm)
            tempoControlMessage = null
            publishState(
                state.copy(
                    minTempoBpm = minTempoBpm,
                    maxTempoBpm = maxTempoBpm,
                ),
            )
        } catch (exception: IllegalArgumentException) {
            publishState(
                state.copy(
                    statusMessage = exception.message ?: "The BPM range is invalid.",
                ),
            )
        }
    }

    internal fun setTempoLocked(isLocked: Boolean) {
        tempoController.setLocked(isLocked)
        tempoControlMessage = null
        publishState(state.copy(isTempoLocked = isLocked), refreshNotification = false)
    }

    internal fun adjustTempoOctave(factor: Double) {
        try {
            val adjustedBpm = tempoController.adjustOctave(factor)
            audioEngine?.setTempoBpm(adjustedBpm)
            val message = "Tempo corrected to $adjustedBpm BPM"
            tempoControlMessage = message
            publishState(
                state.copy(
                    tempoBpm = adjustedBpm,
                    statusMessage = message,
                ),
            )
        } catch (exception: IllegalArgumentException) {
            val message = exception.message ?: "The tempo correction is outside the BPM range."
            tempoControlMessage = message
            publishState(
                state.copy(
                    statusMessage = message,
                ),
            )
        } catch (exception: IllegalStateException) {
            val message = exception.message ?: "A reliable tempo must be detected first."
            tempoControlMessage = message
            publishState(
                state.copy(
                    statusMessage = message,
                ),
            )
        }
    }

    internal fun stopSession() {
        if (state.isPreviewing) stopPreview()
        audioEngine?.stop()
        audioEngine = null
        abandonAudioFocus()
        tempoController.reset()
        tempoControlMessage = null
        publishState(
            state.copy(
                statusMessage = "Stopped",
                tempoBpm = null,
                tempoConfidence = 0f,
                isRunning = false,
                isPaused = false,
            ),
        )
        if (isForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
        stopSelf()
    }

    private fun startSession() {
        if (!state.canStartLive) {
            publishState(state.copy(statusMessage = "Stop the preview before starting a live session."))
            stopSelf()
            return
        }
        if (state.isPaused) {
            resumeSession()
            return
        }
        if (audioEngine != null) return
        createNotificationChannel()
        publishState(state.copy(statusMessage = "Starting audio..."))
        try {
            startForegroundCompat(buildNotification())
            isForeground = true
            check(requestAudioFocus()) { "Audio focus is currently unavailable" }
            startAudioEngine()
        } catch (exception: IllegalArgumentException) {
            failSession("Unable to start audio: ${exception.message}")
        } catch (exception: IllegalStateException) {
            failSession("Unable to start audio: ${exception.message}")
        } catch (exception: SecurityException) {
            failSession("Audio permission was denied.")
        } catch (exception: UnsupportedOperationException) {
            failSession("This device does not support the required audio mode.")
        } catch (exception: IOException) {
            failSession("Unable to load drum samples: ${exception.message}")
        }
    }

    internal fun resumeSession() {
        if (!state.canStartLive) {
            publishState(state.copy(statusMessage = "Stop the preview before resuming the live session."))
            return
        }
        if (!state.isPaused) return
        if (!requestAudioFocus()) {
            publishState(state.copy(statusMessage = "Audio focus is unavailable. Tap Resume to try again."))
            return
        }
        try {
            startAudioEngine()
        } catch (exception: IllegalArgumentException) {
            failSession("Unable to resume audio: ${exception.message}")
        } catch (exception: IllegalStateException) {
            failSession("Unable to resume audio: ${exception.message}")
        } catch (exception: SecurityException) {
            failSession("Audio permission was denied.")
        } catch (exception: UnsupportedOperationException) {
            failSession("This device does not support the required audio mode.")
        } catch (exception: IOException) {
            failSession("Unable to load drum samples: ${exception.message}")
        }
    }

    private fun startAudioEngine() {
        tempoControlMessage = null
        val samples = drumSamples ?: DrumSamples.load { path -> assets.open(path) }.also { drumSamples = it }
        lateinit var engine: AudioEngine
        engine = AudioEngine(
            onTempoEstimate = { estimate ->
                mainHandler.post {
                    if (state.isRunning && audioEngine === engine) {
                        val defaultStatusMessage = estimate.bpm?.let {
                            val acceptedBpm = tempoController.acceptEstimate(it)
                            val onset = estimate.beatOnsetSeconds
                            if (acceptedBpm == null || onset == null || !onset.isFinite()) {
                                failSession("Unable to start accompaniment: invalid pulse estimate.")
                                return@post
                            }
                            engine.acceptDetectedPulse(acceptedBpm, onset)
                            "Listening and playing at $acceptedBpm BPM"
                        } ?: if (engine.hasDetectedPulse) {
                            "Listening · no reliable pulse"
                        } else {
                            "Listening · waiting for a steady pulse; drums are silent"
                        }
                        val nextStatusMessage = tempoControlMessage ?: defaultStatusMessage
                        publishState(
                            state.copy(
                                statusMessage = nextStatusMessage,
                                tempoBpm = if (estimate.bpm != null) {
                                    tempoController.acceptedTempoBpm
                                } else {
                                    null
                                },
                                tempoConfidence = estimate.confidence,
                            ),
                            refreshNotification = nextStatusMessage != state.statusMessage,
                        )
                    }
                }
            },
            onError = { message ->
                mainHandler.post {
                    if (audioEngine === engine) failSession(message)
                }
            },
            onInputDiagnostics = { diagnostics ->
                mainHandler.post {
                    if (state.isRunning && audioEngine === engine) {
                        publishState(state.copy(inputDiagnostics = diagnostics), refreshNotification = false)
                    }
                }
            },
            drumSamples = samples,
            initialTempoBpm = tempoController.acceptedTempoBpm
                ?: 92.coerceIn(state.minTempoBpm, state.maxTempoBpm),
            minTempoBpm = state.minTempoBpm,
            maxTempoBpm = state.maxTempoBpm,
            initialGrooveSettings = state.grooveSettings,
            initialSavedGroove = state.selectedGroove,
        )
        audioEngine = engine
        engine.setMasterLevel(state.masterLevel)
        engine.start()
        publishState(
            state.copy(
                statusMessage = "Listening · waiting for a steady pulse",
                tempoBpm = null,
                tempoConfidence = 0f,
                inputDiagnostics = null,
                isRunning = true,
                isPaused = false,
            ),
        )
    }

    private fun pauseForAudioFocus() {
        if (!state.isRunning) return
        audioEngine?.stop()
        audioEngine = null
        abandonAudioFocus()
        publishState(
            state.copy(
                statusMessage = "Paused · audio focus was lost",
                isRunning = false,
                isPaused = true,
                tempoConfidence = 0f,
            ),
        )
    }

    private fun failSession(message: String) {
        audioEngine?.stop()
        audioEngine = null
        abandonAudioFocus()
        tempoController.reset()
        tempoControlMessage = null
        publishState(
            AudioSessionState(
                statusMessage = message,
                tempoBpm = null,
                tempoConfidence = 0f,
                minTempoBpm = state.minTempoBpm,
                maxTempoBpm = state.maxTempoBpm,
                isTempoLocked = state.isTempoLocked,
                grooveSettings = state.grooveSettings,
                selectedGroove = state.selectedGroove,
                masterLevel = state.masterLevel,
            ),
        )
        if (isForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
        stopSelf()
    }

    private fun requestAudioFocus(): Boolean {
        if (audioFocusRequest != null) return true
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(audioFocusChangeListener, mainHandler)
            .build()
        if (audioManager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            return false
        }
        audioFocusRequest = request
        return true
    }

    private fun abandonAudioFocus() {
        val request = audioFocusRequest ?: return
        audioManager.abandonAudioFocusRequest(request)
        audioFocusRequest = null
    }

    private fun publishState(nextState: AudioSessionState, refreshNotification: Boolean = true) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { publishState(nextState, refreshNotification) }
            return
        }
        state = nextState
        stateListeners.toList().forEach { it(state) }
        if (isForeground && refreshNotification) {
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, buildNotification())
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "Drum Companion session",
                NotificationManager.IMPORTANCE_LOW,
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, AudioSessionService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this,
            STOP_REQUEST_CODE,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val resumePendingIntent = PendingIntent.getService(
            this,
            RESUME_REQUEST_CODE,
            Intent(this, AudioSessionService::class.java).setAction(ACTION_RESUME),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val openIntent = Intent(this, MainActivity::class.java)
        val openPendingIntent = PendingIntent.getActivity(
            this,
            OPEN_REQUEST_CODE,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notificationBuilder = Notification.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Drum Companion")
            .setContentText(state.statusMessage)
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (state.isPaused) {
            notificationBuilder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_media_play),
                    "Resume",
                    resumePendingIntent,
                ).build(),
            )
        }
        return notificationBuilder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_media_pause),
                    "Stop",
                    stopPendingIntent,
                ).build(),
            ).build()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val serviceTypes =
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            startForeground(NOTIFICATION_ID, notification, serviceTypes)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val ACTION_START = "com.udodeuster.drumcompanion.android.action.START"
        const val ACTION_RESUME = "com.udodeuster.drumcompanion.android.action.RESUME"
        const val ACTION_STOP = "com.udodeuster.drumcompanion.android.action.STOP"

        private const val NOTIFICATION_CHANNEL_ID = "drum_companion_audio"
        private const val NOTIFICATION_ID = 1001
        private const val STOP_REQUEST_CODE = 1002
        private const val OPEN_REQUEST_CODE = 1003
        private const val RESUME_REQUEST_CODE = 1004
    }
}
