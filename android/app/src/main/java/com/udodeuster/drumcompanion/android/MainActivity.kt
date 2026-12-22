package com.udodeuster.drumcompanion.android

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable

class MainActivity : ComponentActivity() {
    private var statusMessage by mutableStateOf("Ready")
    private var tempoBpm by mutableStateOf<Int?>(null)
    private var tempoConfidence by mutableFloatStateOf(0f)
    private var minTempoBpm by mutableIntStateOf(TempoRange.DEFAULT_MIN_BPM)
    private var maxTempoBpm by mutableIntStateOf(TempoRange.DEFAULT_MAX_BPM)
    private var isTempoLocked by mutableStateOf(true)
    private var grooveSettings by mutableStateOf(GrooveSettings())
    private var isRunning by mutableStateOf(false)
    private var isPaused by mutableStateOf(false)
    private var isPreviewing by mutableStateOf(false)
    private var previewGrooveId by mutableStateOf<String?>(null)
    private var selectedGroove by mutableStateOf<SavedGroove?>(null)
    private var inputDiagnostics by mutableStateOf<InputDiagnostics?>(null)
    private var masterLevel by mutableFloatStateOf(0.65f)

    private var audioService: AudioSessionService? = null
    private var isServiceBound = false
    private var pendingTempoRange: Pair<Int, Int>? = null
    private var pendingTempoLock: Boolean? = null
    private var pendingGrooveSettings: GrooveSettings? = null
    private lateinit var requestMicrophonePermission: ActivityResultLauncher<String>
    private lateinit var requestNotificationPermission: ActivityResultLauncher<String>

    private val sessionStateListener: (AudioSessionState) -> Unit = { state ->
        statusMessage = state.statusMessage
        tempoBpm = state.tempoBpm
        tempoConfidence = state.tempoConfidence
        minTempoBpm = state.minTempoBpm
        maxTempoBpm = state.maxTempoBpm
        isTempoLocked = state.isTempoLocked
        grooveSettings = state.grooveSettings
        isRunning = state.isRunning
        isPaused = state.isPaused
        isPreviewing = state.isPreviewing
        previewGrooveId = state.previewGrooveId
        selectedGroove = state.selectedGroove
        inputDiagnostics = state.inputDiagnostics
        masterLevel = state.masterLevel
    }

    private fun resumeListening() {
        val service = audioService
        if (service != null) {
            service.resumeSession()
        } else {
            startService(
                Intent(this, AudioSessionService::class.java)
                    .setAction(AudioSessionService.ACTION_RESUME),
            )
        }

    }

    private fun selectGroove(groove: SavedGroove?) {
        val service = audioService
        if (service != null) {
            service.selectGroove(groove)
        } else {
            statusMessage = "The audio service is not connected."
        }
    }

    private fun startPreview(draft: GrooveDraft) {
        val service = audioService
        if (service != null) {
            service.startPreview(draft)
        } else {
            statusMessage = "The audio service is not connected."
        }
    }

    private fun updatePreview(draft: GrooveDraft) {
        val service = audioService
        if (service != null) {
            service.updatePreview(draft)
        } else {
            statusMessage = "The audio service is not connected."
        }
    }

    private fun stopPreview() {
        val service = audioService
        if (service != null) {
            service.stopPreview()
        } else {
            statusMessage = "The audio service is not connected."
        }
    }

    private fun updateSelectedGroove(groove: SavedGroove) {
        val service = audioService
        if (service != null) {
            service.updateSelectedGroove(groove)
        } else {
            statusMessage = "Groove saved, but the audio service is not connected."
        }
    }

    private fun removeSelectedGroove(id: String) {
        val service = audioService
        if (service != null) {
            service.removeSelectedGroove(id)
        } else {
            statusMessage = "Groove deleted, but the audio service is not connected."
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val localBinder = binder as? AudioSessionService.LocalBinder ?: return
            audioService = localBinder.service
            audioService?.addStateListener(sessionStateListener)
            pendingTempoRange?.let { (min, max) ->
                audioService?.setTempoRange(min, max)
                pendingTempoRange = null
            }
            pendingTempoLock?.let { locked ->
                audioService?.setTempoLocked(locked)
                pendingTempoLock = null
            }
            pendingGrooveSettings?.let { settings ->
                audioService?.setGrooveSettings(settings)
                pendingGrooveSettings = null
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            audioService = null
            isRunning = false
            isPaused = false
            isPreviewing = false
            previewGrooveId = null
            selectedGroove = null
            statusMessage = "Audio service disconnected."
            tempoBpm = null
            tempoConfidence = 0f
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestMicrophonePermission = registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            if (granted) {
                requestNotificationPermissionIfNeeded()
            } else {
                statusMessage = "Microphone permission is required to listen."
            }
        }
        requestNotificationPermission = registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            if (granted) {
                startListening()
            } else {
                statusMessage = "Notification permission is required for background playback."
            }
        }

        setContent {
            var showGrooves by rememberSaveable { mutableStateOf(false) }
            if (showGrooves) {
                GrooveLibraryScreen(
                    onExit = { showGrooves = false },
                    statusMessage = statusMessage,
                    selectedGrooveId = selectedGroove?.id,
                    isPreviewing = isPreviewing,
                    previewGrooveId = previewGrooveId,
                    sessionActive = isRunning || isPaused,
                    onSelectGroove = ::selectGroove,
                    onStartPreview = ::startPreview,
                    onUpdatePreview = ::updatePreview,
                    onStopPreview = ::stopPreview,
                    onSavedGrooveChanged = ::updateSelectedGroove,
                    onSavedGrooveDeleted = ::removeSelectedGroove,
                )
            } else {
                DrumCompanionScreen(
                    statusMessage = statusMessage,
                    tempoBpm = tempoBpm,
                    tempoConfidence = tempoConfidence,
                    minTempoBpm = minTempoBpm,
                    maxTempoBpm = maxTempoBpm,
                    isTempoLocked = isTempoLocked,
                    grooveSettings = grooveSettings,
                    isRunning = isRunning,
                    isPaused = isPaused,
                    isPreviewing = isPreviewing,
                    selectedGrooveName = selectedGroove?.name,
                    inputDiagnostics = inputDiagnostics,
                    masterLevel = masterLevel,
                    onStart = ::requestMicrophoneAndStart,
                    onResume = ::resumeListening,
                    onStop = ::stopListening,
                    onGrooves = { showGrooves = true },
                    onUseAutomaticGroove = { selectGroove(null) },
                    onMasterLevelChange = ::updateMasterLevel,
                    onMinTempoBpmChange = { updateTempoRange(it, maxTempoBpm) },
                    onMaxTempoBpmChange = { updateTempoRange(minTempoBpm, it) },
                    onTempoLockChange = ::updateTempoLock,
                    onTempoCorrection = ::adjustTempoOctave,
                    onMeterChange = { updateGrooveSettings(grooveSettings.copy(meter = it)) },
                    onStyleChange = { updateGrooveSettings(grooveSettings.copy(style = it)) },
                    onFeelChange = { updateGrooveSettings(grooveSettings.copy(feel = it)) },
                    onIntensityChange = { updateGrooveSettings(grooveSettings.copy(intensity = it)) },
                    onMuteChange = { updateGrooveSettings(grooveSettings.copy(isMuted = it)) },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        isServiceBound = bindService(
            Intent(this, AudioSessionService::class.java),
            serviceConnection,
            BIND_AUTO_CREATE,
        )
    }

    override fun onStop() {
        if (isServiceBound) {
            audioService?.removeStateListener(sessionStateListener)
            unbindService(serviceConnection)
            isServiceBound = false
            audioService = null
        }
        super.onStop()
    }

    private fun requestMicrophoneAndStart() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestMicrophonePermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        requestNotificationPermissionIfNeeded()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        startListening()
    }

    private fun startListening() {
        if (isRunning || isPaused) return
        statusMessage = "Starting audio..."
        val serviceIntent = Intent(this, AudioSessionService::class.java)
            .setAction(AudioSessionService.ACTION_START)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
        } catch (exception: IllegalStateException) {
            statusMessage = "Unable to start audio service: ${exception.message}"
        } catch (exception: SecurityException) {
            statusMessage = "Audio service permission was denied."
        }
    }

    private fun stopListening() {
        val service = audioService
        if (service != null) {
            service.stopSession()
        } else {
            startService(
                Intent(this, AudioSessionService::class.java)
                    .setAction(AudioSessionService.ACTION_STOP),
            )
        }
    }

    private fun updateMasterLevel(level: Float) {
        masterLevel = level
        audioService?.setMasterLevel(level)
    }

    private fun updateTempoRange(minBpm: Int, maxBpm: Int) {
        try {
            TempoRange.requireValid(minBpm, maxBpm)
        } catch (exception: IllegalArgumentException) {
            statusMessage = exception.message ?: "The BPM range is invalid."
            return
        }
        minTempoBpm = minBpm
        maxTempoBpm = maxBpm
        val service = audioService
        if (service != null) {
            service.setTempoRange(minBpm, maxBpm)
        } else {
            pendingTempoRange = minBpm to maxBpm
        }
    }

    private fun updateTempoLock(isLocked: Boolean) {
        isTempoLocked = isLocked
        val service = audioService
        if (service != null) {
            service.setTempoLocked(isLocked)
        } else {
            pendingTempoLock = isLocked
        }
    }

    private fun updateGrooveSettings(settings: GrooveSettings) {
        grooveSettings = settings
        val service = audioService
        if (service != null) {
            service.setGrooveSettings(settings)
        } else {
            pendingGrooveSettings = settings
        }
    }

    private fun adjustTempoOctave(factor: Double) {
        val service = audioService
        if (service != null) {
            service.adjustTempoOctave(factor)
        } else {
            statusMessage = "The audio service is not connected."
        }
    }
}
