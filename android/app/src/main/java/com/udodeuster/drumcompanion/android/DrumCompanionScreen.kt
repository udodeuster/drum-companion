package com.udodeuster.drumcompanion.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import java.util.Locale

private val DrumGreen = Color(0xFF247A55)
private val DrumBackground = Color(0xFFF5F7F5)
private val DrumInk = Color(0xFF1C3629)
private val DrumMutedInk = Color(0xFF5B6960)

@Composable
internal fun DrumCompanionScreen(
    statusMessage: String,
    tempoBpm: Int?,
    tempoConfidence: Float,
    grooveSettings: GrooveSettings,
    minTempoBpm: Int,
    maxTempoBpm: Int,
    isTempoLocked: Boolean,
    isRunning: Boolean,
    isPaused: Boolean,
    isPreviewing: Boolean,
    selectedGrooveName: String?,
    inputDiagnostics: InputDiagnostics?,
    masterLevel: Float,
    onStart: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onGrooves: () -> Unit,
    onUseAutomaticGroove: () -> Unit,
    onMasterLevelChange: (Float) -> Unit,
    onMinTempoBpmChange: (Int) -> Unit,
    onMaxTempoBpmChange: (Int) -> Unit,
    onTempoLockChange: (Boolean) -> Unit,
    onTempoCorrection: (Double) -> Unit,
    onMeterChange: (GrooveMeter) -> Unit,
    onStyleChange: (GrooveStyle) -> Unit,
    onFeelChange: (GrooveFeel) -> Unit,
    onIntensityChange: (Float) -> Unit,
    onMuteChange: (Boolean) -> Unit,
) {
    val confidencePercent = (tempoConfidence.coerceIn(0f, 1f) * 100).roundToInt()
    val displayedTempoBpm = tempoBpm.takeIf { isRunning }
    val confidenceMessage = when {
        isPaused -> "Paused · resume to detect tempo"
        !isRunning -> "Start listening to detect tempo"
        tempoBpm != null -> "Reliable pulse · $confidencePercent% confidence"
        tempoConfidence > 0f -> "Pulse uncertain · $confidencePercent% confidence"
        else -> "No pulse detected · 0% confidence"
    }

    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = DrumGreen,
            onPrimary = Color.White,
            background = DrumBackground,
            surface = Color.White,
            onSurface = DrumInk,
            onBackground = DrumInk,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = DrumBackground,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(WindowInsets.safeDrawing.asPaddingValues())
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = "Drum Companion",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = DrumInk,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "A simple live groove for guitar and voice",
                    style = MaterialTheme.typography.bodyLarge,
                    color = DrumMutedInk,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(32.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp, horizontal = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "TEMPO",
                            style = MaterialTheme.typography.labelLarge,
                            color = DrumMutedInk,
                        )
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = displayedTempoBpm?.toString() ?: "—",
                                style = MaterialTheme.typography.displayLarge,
                                color = DrumGreen,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                modifier = Modifier.padding(start = 8.dp, bottom = 10.dp),
                                text = "BPM",
                                style = MaterialTheme.typography.titleMedium,
                                color = DrumMutedInk,
                            )
                        }
                        Text(
                            text = "${grooveSettings.meter.label}  ·  ${grooveSettings.style.label}",
                            style = MaterialTheme.typography.bodyLarge,
                            color = DrumMutedInk,
                        )
                        if (selectedGrooveName != null) {
                            Text("Saved groove: $selectedGrooveName", style = MaterialTheme.typography.bodyMedium)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = confidenceMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = DrumMutedInk,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                Spacer(Modifier.height(20.dp))
                Text(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(vertical = 12.dp),
                    text = statusMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = DrumInk,
                    textAlign = TextAlign.Center,
                )
                inputDiagnostics?.let { diagnostics ->
                    Text(
                        text = String.format(
                            Locale.US,
                            "Diagnostic · peak %.4f · threshold %.4f · above %d · onsets %d\nIntervals: %s\nFirst 15s (peak x1000 / above / onsets): %s\nRaw BPM (reliable blocks / total / range): %s\nFirst onsets (seconds / RMS x1000): %s",
                            diagnostics.peakRms,
                            diagnostics.threshold,
                            diagnostics.aboveThresholdBlocks,
                            diagnostics.onsets,
                            diagnostics.recentIntervals.joinToString(", ") { String.format(Locale.US, "%.2f", it) },
                            diagnostics.firstSeconds.mapIndexed { index, second ->
                                String.format(
                                    Locale.US,
                                    "%d:%.0f/%d/%d",
                                    index + 1,
                                    second.peakRms * 1000,
                                    second.aboveThresholdBlocks,
                                    second.onsets,
                                )
                            }.joinToString(" "),
                            diagnostics.firstSeconds.mapIndexed { index, second ->
                                val range = if (second.minBpm != null) "${second.minBpm}-${second.maxBpm}" else "-"
                                "${index + 1}:${second.reliableBlocks}/${second.blocks}/$range"
                            }.joinToString(" "),
                            diagnostics.firstOnsets.joinToString(" ") { onset ->
                                String.format(Locale.US, "%.2f/%.0f", onset.seconds, onset.rms * 1000)
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Button(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    enabled = !isRunning && !isPaused && !isPreviewing,
                    onClick = onStart,
                ) {
                    Text("Start listening")
                }
                Spacer(Modifier.height(8.dp))
                if (isPaused) {
                    Button(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        onClick = onResume,
                    ) {
                        Text("Resume")
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Button(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    enabled = isRunning || isPaused,
                    onClick = onStop,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DrumBackground,
                        contentColor = DrumInk,
                    ),
                ) {
                    Text("Stop")
                }

                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onGrooves,
                ) {
                    Text("Saved grooves")
                }
                if (selectedGrooveName != null) {
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isPreviewing,
                        onClick = onUseAutomaticGroove,
                    ) { Text("Use automatic groove") }
                    Text(
                        text = "Style affects automatic grooves; the saved groove provides its own pattern.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                Spacer(Modifier.height(24.dp))
                Text(
                    modifier = Modifier.fillMaxWidth(),
                    text = "Master level",
                    style = MaterialTheme.typography.titleSmall,
                    color = DrumInk,
                )
                Slider(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    value = masterLevel,
                    onValueChange = onMasterLevelChange,
                    valueRange = 0f..1f,
                )

                Spacer(Modifier.height(20.dp))
                Text(
                    modifier = Modifier.fillMaxWidth(),
                    text = "Musical settings",
                    style = MaterialTheme.typography.titleSmall,
                    color = DrumInk,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    modifier = Modifier.fillMaxWidth(),
                    text = "Time signature",
                    style = MaterialTheme.typography.bodyMedium,
                    color = DrumInk,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GrooveMeter.options.forEach { meter ->
                        if (meter == grooveSettings.meter) {
                            Button(
                                modifier = Modifier.weight(1f),
                                onClick = { onMeterChange(meter) },
                            ) {
                                Text(meter.label)
                            }
                        } else {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = { onMeterChange(meter) },
                            ) {
                                Text(meter.label)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    modifier = Modifier.fillMaxWidth(),
                    text = "Style",
                    style = MaterialTheme.typography.bodyMedium,
                    color = DrumInk,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GrooveStyle.options.forEach { style ->
                        if (style == grooveSettings.style) {
                            Button(
                                modifier = Modifier.weight(1f),
                                onClick = { onStyleChange(style) },
                            ) {
                                Text(style.label)
                            }
                        } else {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = { onStyleChange(style) },
                            ) {
                                Text(style.label)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    modifier = Modifier.fillMaxWidth(),
                    text = "Feel",
                    style = MaterialTheme.typography.bodyMedium,
                    color = DrumInk,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GrooveFeel.options.forEach { feel ->
                        if (feel == grooveSettings.feel) {
                            Button(
                                modifier = Modifier.weight(1f),
                                onClick = { onFeelChange(feel) },
                            ) {
                                Text(feel.label)
                            }
                        } else {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = { onFeelChange(feel) },
                            ) {
                                Text(feel.label)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    modifier = Modifier.fillMaxWidth(),
                    text = "Intensity · ${(grooveSettings.intensity * 100).roundToInt()}%",
                    style = MaterialTheme.typography.bodyMedium,
                    color = DrumInk,
                )
                Slider(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    value = grooveSettings.intensity,
                    onValueChange = onIntensityChange,
                    valueRange = 0f..1f,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Mute drums",
                        style = MaterialTheme.typography.bodyMedium,
                        color = DrumInk,
                    )
                    Switch(
                        checked = grooveSettings.isMuted,
                        onCheckedChange = onMuteChange,
                    )
                }

                Spacer(Modifier.height(20.dp))
                Text(
                    modifier = Modifier.fillMaxWidth(),
                    text = "Tempo controls",
                    style = MaterialTheme.typography.titleSmall,
                    color = DrumInk,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Lock tempo",
                        style = MaterialTheme.typography.bodyMedium,
                        color = DrumInk,
                    )
                    Switch(
                        checked = isTempoLocked,
                        onCheckedChange = onTempoLockChange,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        enabled = isRunning && tempoBpm != null,
                        onClick = { onTempoCorrection(0.5) },
                    ) {
                        Text("Half-time")
                    }
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        enabled = isRunning && tempoBpm != null,
                        onClick = { onTempoCorrection(2.0) },
                    ) {
                        Text("Double-time")
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    modifier = Modifier.fillMaxWidth(),
                    text = "Accepted range: $minTempoBpm–$maxTempoBpm BPM",
                    style = MaterialTheme.typography.bodyMedium,
                    color = DrumInk,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("Minimum")
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(
                                enabled = !isRunning && !isPaused && minTempoBpm > 30,
                                onClick = { onMinTempoBpmChange(minTempoBpm - 5) },
                            ) {
                                Text("−5")
                            }
                            OutlinedButton(
                                enabled = !isRunning && !isPaused &&
                                    minTempoBpm + 5 <= maxTempoBpm / 2,
                                onClick = { onMinTempoBpmChange(minTempoBpm + 5) },
                            ) {
                                Text("+5")
                            }
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("Maximum")
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(
                                enabled = !isRunning && !isPaused &&
                                    maxTempoBpm - 5 >= minTempoBpm * 2,
                                onClick = { onMaxTempoBpmChange(maxTempoBpm - 5) },
                            ) {
                                Text("−5")
                            }
                            OutlinedButton(
                                enabled = !isRunning && !isPaused && maxTempoBpm < 300,
                                onClick = { onMaxTempoBpmChange(maxTempoBpm + 5) },
                            ) {
                                Text("+5")
                            }
                        }
                    }
                }
            }
        }
    }
}
