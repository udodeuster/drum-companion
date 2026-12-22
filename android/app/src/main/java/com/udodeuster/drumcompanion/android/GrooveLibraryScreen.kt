package com.udodeuster.drumcompanion.android

import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private fun DrumInstrument.label(): String =
    key.replace('_', ' ').replaceFirstChar { it.uppercase() }

private val DraftSaver = Saver<GrooveDraft, Bundle>(
    save = { draft ->
        Bundle().apply {
            putString("id", draft.id)
            putString("name", draft.name)
            putString("meter", draft.meter.name)
            putStringArrayList(
                "tracks",
                ArrayList(DrumInstrument.entries.map { instrument ->
                    draft.tracks.getValue(instrument).joinToString("") { if (it) "1" else "0" }
                }),
            )
            putFloatArray("levels", DrumInstrument.entries.map { draft.levels.getValue(it) }.toFloatArray())
        }
    },
    restore = { bundle ->
        val tracks = requireNotNull(bundle.getStringArrayList("tracks"))
        val levels = requireNotNull(bundle.getFloatArray("levels"))
        GrooveDraft(
            id = requireNotNull(bundle.getString("id")),
            name = requireNotNull(bundle.getString("name")),
            meter = GrooveMeter.valueOf(requireNotNull(bundle.getString("meter"))),
            tracks = DrumInstrument.entries.associateWith { instrument ->
                tracks[instrument.ordinal].map { it == '1' }
            },
            levels = DrumInstrument.entries.associateWith { levels[it.ordinal] },
        )
    },
)

@Composable
internal fun GrooveLibraryScreen(
    onExit: () -> Unit,
    statusMessage: String,
    selectedGrooveId: String?,
    isPreviewing: Boolean,
    previewGrooveId: String?,
    sessionActive: Boolean,
    onSelectGroove: (SavedGroove?) -> Unit,
    onStartPreview: (GrooveDraft) -> Unit,
    onUpdatePreview: (GrooveDraft) -> Unit,
    onStopPreview: () -> Unit,
    onSavedGrooveChanged: (SavedGroove) -> Unit,
    onSavedGrooveDeleted: (String) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val library = remember(context) { GrooveLibrary.forApp(context) }
    val scope = rememberCoroutineScope()
    var grooves by remember { mutableStateOf<List<SavedGroove>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var dirty by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable(stateSaver = DraftSaver) {
        mutableStateOf(GrooveDraft.create(GrooveMeter.FOUR_FOUR))
    }
    var confirmDiscard by remember { mutableStateOf(false) }
    var pendingMeter by remember { mutableStateOf<GrooveMeter?>(null) }
    var pendingDelete by remember { mutableStateOf<SavedGroove?>(null) }
    var selectedTrack by rememberSaveable { mutableStateOf(DrumInstrument.KICK) }
    val stepScroll = rememberScrollState()

    suspend fun reload() {
        busy = true
        try {
            grooves = withContext(Dispatchers.IO) { library.list() }
            loaded = true
            message = null
        } catch (exception: GrooveLibraryException) {
            loaded = false
            message = exception.message
        } catch (exception: SecurityException) {
            loaded = false
            message = "Access to the groove library was denied."
        } finally {
            busy = false
        }
    }

    fun leave() {
        if (busy) return
        if (isPreviewing) {
            message = "Stop the preview before leaving."
        } else if (editing && dirty) {
            confirmDiscard = true
        } else if (editing) {
            editing = false
            message = null
        } else {
            onExit()
        }
    }

    fun save() {
        val groove = try {
            draft.toSavedGroove()
        } catch (exception: IllegalArgumentException) {
            message = exception.message
            return
        }
        scope.launch {
            busy = true
            try {
                grooves = withContext(Dispatchers.IO) { library.save(groove) }
                onSavedGrooveChanged(groove)
                dirty = false
                message = "Groove saved."
            } catch (exception: GrooveLibraryException) {
                message = exception.message
            } catch (exception: IllegalArgumentException) {
                message = exception.message
            } catch (exception: SecurityException) {
                message = "Access to the groove library was denied."
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(library) { reload() }
    LaunchedEffect(draft, editing, isPreviewing, previewGrooveId) {
        if (editing && isPreviewing && previewGrooveId == draft.id) onUpdatePreview(draft)
    }
    BackHandler { leave() }

    MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF247A55))) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFFF5F7F5)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(WindowInsets.safeDrawing.asPaddingValues())
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = ::leave, enabled = !busy) {
                    Text(if (editing) "Back to grooves" else "Back")
                }
                Text(if (editing) "Edit groove" else "Saved grooves", style = MaterialTheme.typography.headlineSmall)
                Text(statusMessage, style = MaterialTheme.typography.bodySmall)
                message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (busy) Text("Working…")
                if (!loaded && !busy) {
                    OutlinedButton(onClick = { scope.launch { reload() } }) { Text("Retry") }
                } else if (loaded && !editing) {
                    if (sessionActive) Text("Stop the live session to preview a groove.")
                    if (selectedGrooveId != null) {
                        OutlinedButton(
                            enabled = !busy && !isPreviewing,
                            onClick = { onSelectGroove(null) },
                        ) { Text("Use automatic groove") }
                    }
                    Button(
                        onClick = {
                            draft = GrooveDraft.create(GrooveMeter.FOUR_FOUR)
                            dirty = false
                            editing = true
                            message = null
                        },
                        enabled = !busy && !isPreviewing,
                    ) { Text("New groove") }
                    if (grooves.isEmpty()) Text("No saved grooves yet.")
                    for (groove in grooves) {
                        Text(
                            "${groove.name} · ${groove.meter.label}" +
                                if (groove.id == selectedGrooveId) " · Selected" else "",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                enabled = !busy && !isPreviewing,
                                onClick = {
                                    draft = GrooveDraft.fromSaved(groove)
                                    dirty = false
                                    editing = true
                                    message = null
                                },
                            ) { Text("Edit") }
                            OutlinedButton(
                                enabled = !busy && !isPreviewing,
                                onClick = { pendingDelete = groove },
                            ) { Text("Delete") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                enabled = !busy && !isPreviewing && groove.id != selectedGrooveId,
                                onClick = { onSelectGroove(groove) },
                            ) { Text("Select") }
                            OutlinedButton(
                                enabled = !busy && !sessionActive &&
                                    (!isPreviewing || previewGrooveId == groove.id),
                                onClick = {
                                    if (isPreviewing) onStopPreview()
                                    else onStartPreview(GrooveDraft.fromSaved(groove))
                                },
                            ) { Text(if (isPreviewing && previewGrooveId == groove.id) "Stop preview" else "Preview") }
                        }
                    }
                } else if (loaded) {
                    OutlinedTextField(
                        value = draft.name,
                        onValueChange = { draft = draft.copy(name = it); dirty = true },
                        label = { Text("Groove name") },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Time signature")
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (meter in GrooveMeter.entries) {
                            FilterChip(
                                selected = meter == draft.meter,
                                enabled = !busy,
                                onClick = {
                                    if (meter == draft.meter) {
                                        return@FilterChip
                                    } else if (draft.truncatedHitCount(meter) > 0) {
                                        pendingMeter = meter
                                    } else {
                                        draft = draft.withMeter(meter)
                                        dirty = true
                                    }
                                },
                                label = { Text(meter.label) },
                            )
                        }
                    }
                    Text("${draft.meter.label} · ${draft.meter.stepsPerBar * 2} steps per track")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = ::save, enabled = !busy) { Text("Save groove") }
                        OutlinedButton(
                            enabled = !busy && !sessionActive &&
                                (!isPreviewing || previewGrooveId == draft.id),
                            onClick = {
                                if (isPreviewing) onStopPreview() else onStartPreview(draft)
                            },
                        ) { Text(if (isPreviewing && previewGrooveId == draft.id) "Stop preview" else "Preview") }
                    }
                    if (sessionActive) Text("Stop the live session to preview this groove.")
                    Text("Select a track to adjust its level. Swipe the grid to see more steps.")
                    val selectedLabel = selectedTrack.label()
                    Text("$selectedLabel level · ${(draft.levels.getValue(selectedTrack) * 100).roundToInt()}%")
                    Slider(
                        value = draft.levels.getValue(selectedTrack),
                        onValueChange = { value ->
                            draft = draft.copy(levels = draft.levels + (selectedTrack to value))
                            dirty = true
                        },
                        enabled = !busy,
                    )
                    Row {
                        Column(modifier = Modifier.width(104.dp)) {
                            Box(modifier = Modifier.height(48.dp), contentAlignment = Alignment.CenterStart) {
                                Text("Track", style = MaterialTheme.typography.labelMedium)
                            }
                            for (instrument in DrumInstrument.entries) {
                                TextButton(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .background(
                                            if (instrument == selectedTrack) MaterialTheme.colorScheme.secondaryContainer
                                            else Color.Transparent,
                                        ),
                                    contentPadding = PaddingValues(horizontal = 4.dp),
                                    enabled = !busy,
                                    onClick = { selectedTrack = instrument },
                                ) {
                                    Text(instrument.label(), maxLines = 1, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                        Column(modifier = Modifier.horizontalScroll(stepScroll)) {
                            Row {
                                repeat(draft.meter.stepsPerBar * 2) { index ->
                                    Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                        Text("${index + 1}", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                            for (instrument in DrumInstrument.entries) {
                                Row {
                                    draft.tracks.getValue(instrument).forEachIndexed { index, enabled ->
                                        Box(
                                            modifier = Modifier
                                                .size(48.dp)
                                                .padding(2.dp)
                                                .background(
                                                    if (enabled) MaterialTheme.colorScheme.primary
                                                    else MaterialTheme.colorScheme.surfaceVariant,
                                                )
                                                .toggleable(
                                                    value = enabled,
                                                    enabled = !busy,
                                                    role = Role.Checkbox,
                                                    onValueChange = { value ->
                                                        draft = draft.withStep(instrument, index, value)
                                                        dirty = true
                                                    },
                                                )
                                                .semantics {
                                                    contentDescription = "${instrument.label()} step ${index + 1}"
                                                },
                                            contentAlignment = Alignment.Center,
                                        ) {}
                                    }
                                }
                            }
                        }
                    }
                    Button(onClick = ::save, enabled = !busy) { Text("Save groove") }
                }

            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard changes?") },
            text = { Text("Unsaved groove changes will be lost.") },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; dirty = false; editing = false; message = null }) {
                    Text("Discard")
                }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") } },
        )
    }
    pendingMeter?.let { meter ->
        AlertDialog(
            onDismissRequest = { pendingMeter = null },
            title = { Text("Change time signature?") },
            text = { Text("Changing to ${meter.label} removes ${draft.truncatedHitCount(meter)} hits in the final steps.") },
            confirmButton = {
                TextButton(onClick = { draft = draft.withMeter(meter); dirty = true; pendingMeter = null }) {
                    Text("Change")
                }
            },
            dismissButton = { TextButton(onClick = { pendingMeter = null }) { Text("Cancel") } },
        )
    }
    pendingDelete?.let { groove ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete groove?") },
            text = { Text("Delete ${groove.name}?") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    scope.launch {
                        busy = true
                        try {
                            grooves = withContext(Dispatchers.IO) { library.delete(groove.id) }
                            onSavedGrooveDeleted(groove.id)
                            message = "Groove deleted."
                        } catch (exception: GrooveLibraryException) {
                            message = exception.message
                        } catch (exception: IllegalArgumentException) {
                            message = exception.message
                        } catch (exception: SecurityException) {
                            message = "Access to the groove library was denied."
                        } finally {
                            busy = false
                        }
                    }

                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } },
        )
    }
}
