"""Audio feature analysis for live input and WAV-file previews."""

from __future__ import annotations

from collections import deque
from pathlib import Path

import librosa
import numpy as np
import soundfile as sf

from drum_companion.audio.input import AudioBlock
from drum_companion.models import AudioAnalysisObservation, PerformanceContext
from drum_companion.meter import get_meter


def estimate_performance_context(
    tempo_hint: float,
    voice_energy: float,
    guitar_energy: float,
    phrase: str = "verse",
) -> PerformanceContext:
    """Create a simplified context for the manual/demo CLI mode.

    Args:
        tempo_hint (float): Optional tempo estimate used to guide audio analysis.
        voice_energy (float): Measured energy of the vocal input.
        guitar_energy (float): Measured energy of the guitar input.
        phrase (str): Musical phrase or section name.

    Returns:
        PerformanceContext: The result produced by this operation.
    """
    if tempo_hint <= 0:
        raise ValueError("tempo_hint must be greater than zero")

    confidence = min(1.0, (voice_energy + guitar_energy) / 2.0 + 0.25)
    return PerformanceContext(
        tempo_bpm=tempo_hint,
        voice_energy=max(0.0, min(1.0, voice_energy)),
        guitar_energy=max(0.0, min(1.0, guitar_energy)),
        phrase=phrase,
        confidence=confidence,
    )


def _onset_strengths(
    onset_times: np.ndarray, onset_envelope: np.ndarray, sample_rate: int, hop_length: int
) -> np.ndarray:
    frames = librosa.time_to_frames(onset_times, sr=sample_rate, hop_length=hop_length)
    return np.array([
        np.max(onset_envelope[max(0, frame - 1):min(len(onset_envelope), frame + 2)])
        for frame in frames
    ])


def _onset_grid(
    onset_times: np.ndarray, strengths: np.ndarray, period: float, tolerance: float
) -> dict[int, tuple[float, float]]:
    phase = max(
        onset_times,
        key=lambda t: float(np.sum(strengths[
            np.abs((onset_times - t + period / 2) % period - period / 2) <= tolerance
        ])),
    )
    indices = np.rint((onset_times - phase) / period).astype(int)
    aligned = np.abs(onset_times - (phase + indices * period)) <= tolerance
    grid: dict[int, tuple[float, float]] = {}
    for index, timestamp, strength in zip(indices[aligned], onset_times[aligned], strengths[aligned]):
        if index not in grid or strength > grid[index][1]:
            grid[index] = (float(timestamp), float(strength))
    return grid


def _grid_energies(
    grid: dict[int, tuple[float, float]], samples: np.ndarray, sample_rate: int
) -> dict[int, float]:
    energies = {}
    for index, (timestamp, _) in grid.items():
        start = max(0, round((timestamp - 0.06) * sample_rate))
        end = min(len(samples), round((timestamp + 0.06) * sample_rate))
        if end > start:
            energies[index] = float(np.sqrt(np.mean(np.square(samples[start:end], dtype=np.float64))))
    return energies


def _resolve_compound_pulse(
    tempo: float,
    onset_times: np.ndarray,
    onset_envelope: np.ndarray,
    samples: np.ndarray,
    sample_rate: int,
    hop_length: int,
    min_tempo: float,
    max_tempo: float,
) -> tuple[float, np.ndarray] | None:
    """Find a three-eighth grouping only when its accents support it."""
    if len(onset_times) < 9 or tempo <= 0:
        return None
    strengths = _onset_strengths(onset_times, onset_envelope, sample_rate, hop_length)
    for fast in (tempo * 2, tempo, tempo / 2):
        if not min_tempo <= fast / 3 <= max_tempo:
            continue
        period = 60.0 / fast
        tolerance = min(0.06, period * 0.2)
        grid = _onset_grid(onset_times, strengths, period, tolerance)
        if len(grid) < 9 or len(grid) / (max(grid) - min(grid) + 1) < 0.8:
            continue
        groups: list[list[float]] = [[], [], []]
        for index, energy in _grid_energies(grid, samples, sample_rate).items():
            groups[index % 3].append(energy)
        if any(len(group) < 3 for group in groups):
            continue
        means = [float(np.mean(group)) for group in groups]
        strongest = int(np.argmax(means))
        if means[strongest] <= 0 or max(means[i] for i in range(3) if i != strongest) > 0.7 * means[strongest]:
            continue
        beats = np.array([grid[index][0] for index in sorted(grid) if index % 3 == strongest])
        selected_indices = np.array([index for index in sorted(grid) if index % 3 == strongest])
        span = float(beats[-1] - beats[0])
        count = (selected_indices[-1] - selected_indices[0]) / 3
        if span > 0 and count > 0:
            measured = 60.0 * count / span
            if min_tempo <= measured <= max_tempo:
                return measured, beats
    return None


def _resolve_strum_octave(
    tempo: float,
    onset_times: np.ndarray,
    onset_envelope: np.ndarray,
    samples: np.ndarray,
    sample_rate: int,
    hop_length: int,
    min_tempo: float,
    max_tempo: float,
) -> tuple[float, bool, np.ndarray | None]:
    """Compare alternating grid attacks while ignoring extra string onsets."""
    alternative_in_range = (
        min_tempo <= tempo / 2.0 <= max_tempo
        or min_tempo <= tempo * 2.0 <= max_tempo
    )
    if len(onset_times) < 6:
        return tempo, alternative_in_range, None
    strengths = _onset_strengths(onset_times, onset_envelope, sample_rate, hop_length)
    for fast in (tempo * 2.0, tempo):
        slow = fast / 2.0
        if not (min_tempo <= slow <= max_tempo and min_tempo <= fast <= max_tempo):
            continue
        period = 60.0 / fast
        tolerance = min(0.065, period * 0.18)
        grid = _onset_grid(onset_times, strengths, period, tolerance)
        if len(grid) < 6:
            continue
        first, last = min(grid), max(grid)
        if len(grid) / (last - first + 1) < 0.8:
            continue
        energies = _grid_energies(grid, samples, sample_rate)
        even = [energy for index, energy in energies.items() if index % 2 == 0]
        odd = [energy for index, energy in energies.items() if index % 2 != 0]
        if len(even) < 3 or len(odd) < 3:
            continue
        even_mean, odd_mean = float(np.mean(even)), float(np.mean(odd))
        if max(even_mean, odd_mean) <= 0:
            return tempo, True, None
        contrast = abs(even_mean - odd_mean) / max(even_mean, odd_mean)
        if contrast >= 0.3:
            parity = 0 if even_mean > odd_mean else 1
            beats = np.array([grid[index][0] for index in sorted(grid) if index % 2 == parity])
            return slow, False, beats
        return tempo, True, None
    return tempo, alternative_in_range, None


class AudioAnalyzer:
    """Produce rolling observations from audio blocks on a non-capture thread."""

    def __init__(
        self,
        sample_rate: int,
        *,
        window_seconds: float = 6.0,
        update_interval_seconds: float = 0.5,
        hop_length: int = 512,
        min_tempo_bpm: float = 60.0,
        max_tempo_bpm: float = 180.0,
        time_signature: str = "4/4",
    ) -> None:
        """Initialize the instance.

        Args:
            sample_rate (int): Audio sampling rate in samples per second.
            window_seconds (float): Analysis window length in seconds.
            update_interval_seconds (float): The update interval seconds used by
                this operation.
            hop_length (int): Sample count between adjacent analysis windows.
            min_tempo_bpm (float): Minimum accepted tempo in beats per minute.
            max_tempo_bpm (float): Maximum accepted tempo in beats per minute.

        Returns:
            None: No value is returned.
        """
        if sample_rate <= 0 or window_seconds <= 0 or update_interval_seconds <= 0:
            raise ValueError("sample rate and analysis durations must be positive")
        self.set_tempo_range(min_tempo_bpm, max_tempo_bpm)
        get_meter(time_signature)
        self.time_signature = time_signature
        self.sample_rate = sample_rate
        self.window_samples = int(sample_rate * window_seconds)
        self.update_interval_seconds = update_interval_seconds
        self.hop_length = hop_length
        self._chunks: deque[np.ndarray] = deque()
        self._buffered_samples = 0
        self._processed_samples = 0
        self._last_analysis_seconds = 0.0
        self._last_emitted_onset = -1.0
        self._last_detected_onset = -1.0

    def set_tempo_range(self, min_tempo_bpm: float, max_tempo_bpm: float) -> None:
        # A range narrower than one octave could not fold every estimate into it.
        """Set tempo range.

        Args:
            min_tempo_bpm (float): Minimum accepted tempo in beats per minute.
            max_tempo_bpm (float): Maximum accepted tempo in beats per minute.

        Returns:
            None: No value is returned.
        """
        if min_tempo_bpm <= 0 or max_tempo_bpm < 2.0 * min_tempo_bpm:
            raise ValueError("tempo range must be positive and span at least one octave")
        self.min_tempo_bpm = float(min_tempo_bpm)
        self.max_tempo_bpm = float(max_tempo_bpm)

    def process_block(self, block: AudioBlock) -> AudioAnalysisObservation | None:
        """Handle process block.

        Args:
            block (AudioBlock): Audio block to process.

        Returns:
            AudioAnalysisObservation | None: The result produced by this operation.
        """
        if block.sample_rate != self.sample_rate:
            raise ValueError("audio block sample rate changed during analysis")

        samples = np.asarray(block.data, dtype=np.float32).reshape(-1)
        if samples.size == 0:
            return None
        if block.discontinuity:
            self._chunks.clear()
            self._buffered_samples = 0

        self._processed_samples += samples.size
        self._chunks.append(samples.copy())
        self._buffered_samples += samples.size
        self._trim_window()

        timestamp = self._processed_samples / self.sample_rate
        if timestamp - self._last_analysis_seconds < self.update_interval_seconds:
            return None
        self._last_analysis_seconds = timestamp

        window = np.concatenate(tuple(self._chunks))
        energy_window = window[-min(window.size, int(self.sample_rate * 0.75)) :]
        energy = float(np.sqrt(np.mean(np.square(energy_window, dtype=np.float64))))
        energy = float(np.clip(energy, 0.0, 1.0))
        signal_active = energy >= 0.008
        silence_duration = (
            timestamp - self._last_detected_onset if self._last_detected_onset >= 0 else timestamp
        )
        phrase_break_confidence = None
        if self._last_detected_onset >= 0 and silence_duration >= 1.0:
            phrase_break_confidence = float(np.clip((silence_duration - 1.0) / 1.5, 0.0, 1.0))

        if window.size < self.sample_rate * 2:
            return AudioAnalysisObservation(
                timestamp_seconds=timestamp,
                onset_times_seconds=(),
                tempo_bpm=None,
                tempo_confidence=0.0,
                combined_energy=energy,
                energy_confidence=1.0,
                signal_active=signal_active,
                phrase_break_confidence=phrase_break_confidence,
                discontinuity=block.discontinuity,
            )

        onset_envelope = librosa.onset.onset_strength(
            y=window,
            sr=self.sample_rate,
            hop_length=self.hop_length,
        )
        local_onsets = librosa.onset.onset_detect(
            onset_envelope=onset_envelope,
            sr=self.sample_rate,
            hop_length=self.hop_length,
            units="time",
            backtrack=False,
        )
        window_start = timestamp - window.size / self.sample_rate
        absolute_onsets = [window_start + float(onset) for onset in local_onsets]
        if absolute_onsets:
            self._last_detected_onset = absolute_onsets[-1]
            silence_duration = timestamp - self._last_detected_onset
            if silence_duration >= 1.0:
                phrase_break_confidence = float(np.clip((silence_duration - 1.0) / 1.5, 0.0, 1.0))
        new_onsets = tuple(
            onset
            for onset in absolute_onsets
            if onset > self._last_emitted_onset + 0.02 and onset <= timestamp
        )
        if new_onsets:
            self._last_emitted_onset = new_onsets[-1]

        tempo_values, beat_times = librosa.beat.beat_track(
            onset_envelope=onset_envelope,
            sr=self.sample_rate,
            hop_length=self.hop_length,
            units="time",
        )
        tempo_bpm = float(np.asarray(tempo_values).reshape(-1)[0])
        beat_tempo = tempo_bpm
        if np.isfinite(tempo_bpm) and tempo_bpm > 0:
            while tempo_bpm < self.min_tempo_bpm:
                tempo_bpm *= 2.0
            while tempo_bpm > self.max_tempo_bpm:
                tempo_bpm /= 2.0
        else:
            tempo_bpm = 0.0

        tempo_octave_ambiguous = False
        accented_beats = None
        compound = None
        if self.time_signature == "6/8" and np.isfinite(beat_tempo) and beat_tempo > 0:
            compound = _resolve_compound_pulse(
                beat_tempo, np.asarray(local_onsets), onset_envelope, window,
                self.sample_rate, self.hop_length, self.min_tempo_bpm, self.max_tempo_bpm,
            )
        if compound is not None:
            tempo_bpm, beat_times = compound
            beat_tempo = tempo_bpm
        elif tempo_bpm > 0:
            tempo_bpm, tempo_octave_ambiguous, accented_beats = _resolve_strum_octave(
                tempo_bpm, np.asarray(local_onsets), onset_envelope, window,
                self.sample_rate, self.hop_length, self.min_tempo_bpm, self.max_tempo_bpm,
            )
            if accented_beats is not None:
                beat_times = accented_beats
                beat_tempo = tempo_bpm

        intervals = np.diff(np.asarray(local_onsets, dtype=np.float64))
        pulse_intervals = intervals[(intervals >= 0.25) & (intervals <= 2.0)]
        if len(pulse_intervals) < 2:
            pulse_intervals = intervals[(intervals >= 0.125) & (intervals <= 2.0)]
        intervals = pulse_intervals
        if len(intervals) < 2 or tempo_bpm <= 0:
            tempo_bpm_value = None
            tempo_confidence = 0.0
        else:
            variation = float(np.std(intervals) / max(np.mean(intervals), 1e-9))
            enough_events = min(1.0, len(intervals) / 6.0)
            tempo_confidence = float(np.clip(enough_events * np.exp(-2.0 * variation), 0.0, 1.0))
            if silence_duration > 0.7:
                tempo_confidence *= float(np.exp(-1.5 * (silence_duration - 0.7)))
            tempo_bpm_value = tempo_bpm if tempo_confidence >= 0.15 else None

        beat_monotonic = None
        beat_times = np.asarray(beat_times).reshape(-1)
        if (
            block.capture_monotonic_seconds is not None
            and beat_times.size
            and np.isfinite(beat_tempo)
            and beat_tempo > 0
            and signal_active
            and tempo_confidence >= 0.35
            and silence_duration <= 0.7
            and not block.discontinuity
        ):
            matches = []
            for beat in beat_times:
                nearest = min(local_onsets, key=lambda onset: abs(onset - beat), default=None)
                if (
                    nearest is not None
                    and abs(nearest - beat) <= 0.1
                    and (not matches or nearest > matches[-1][1])
                ):
                    matches.append((float(beat), float(nearest)))
            nearest_onset = matches[-1][1] if matches else None
            beat_absolute = window_start + float(nearest_onset) if nearest_onset is not None else -1.0
            if len(matches) >= 3:
                beat_span = matches[-1][0] - matches[0][0]
                onset_span = matches[-1][1] - matches[0][1]
                beat_count = round(beat_span * beat_tempo / 60.0)
                if beat_count > 0 and onset_span > 0:
                    beat_tempo = 60.0 * beat_count / onset_span
            if (
                nearest_onset is not None
                and len(matches) >= 3
                and 0 <= timestamp - beat_absolute <= 2.0 * 60.0 / beat_tempo
            ):
                beat_monotonic = (
                    block.capture_monotonic_seconds
                    + samples.size / self.sample_rate
                    - (timestamp - beat_absolute)
                )
                if beat_monotonic < 0:
                    beat_monotonic = None

        return AudioAnalysisObservation(
            timestamp_seconds=timestamp,
            onset_times_seconds=new_onsets,
            tempo_bpm=tempo_bpm_value,
            tempo_confidence=tempo_confidence,
            combined_energy=energy,
            energy_confidence=1.0,
            signal_active=signal_active,
            phrase_break_confidence=phrase_break_confidence,
            discontinuity=block.discontinuity,
            beat_monotonic_seconds=beat_monotonic,
            beat_tempo_bpm=beat_tempo if beat_monotonic is not None else None,
            tempo_octave_ambiguous=tempo_octave_ambiguous,
            compound_pulse_ambiguous=self.time_signature == "6/8" and compound is None,
            tempo_octave_pending=(
                window.size < min(self.window_samples, self.sample_rate * 3)
                and tempo_bpm_value is not None
                and (
                    self.min_tempo_bpm <= tempo_bpm / 2 <= self.max_tempo_bpm
                    or self.min_tempo_bpm <= tempo_bpm * 2 <= self.max_tempo_bpm
                )
            ),
        )

    def _trim_window(self) -> None:
        """Handle trim window.

        Returns:
            None: No value is returned.
        """
        while self._buffered_samples > self.window_samples and self._chunks:
            excess = self._buffered_samples - self.window_samples
            first = self._chunks[0]
            if excess >= first.size:
                self._chunks.popleft()
                self._buffered_samples -= first.size
            else:
                self._chunks[0] = first[excess:]
                self._buffered_samples -= excess


def analyze_wav(
    path: str | Path,
    *,
    update_interval_seconds: float = 0.5,
    block_size: int = 1024,
) -> list[AudioAnalysisObservation]:
    """Analyze a WAV file using the same block processor as live capture.

    Args:
        path (str | Path): Filesystem path used by the operation.
        update_interval_seconds (float): The update interval seconds used by this
            operation.
        block_size (int): Number of audio frames per captured block.

    Returns:
        list[AudioAnalysisObservation]: The result produced by this operation.
    """
    samples, sample_rate = sf.read(path, dtype="float32", always_2d=True)
    mono = np.mean(samples, axis=1, dtype=np.float32)
    analyzer = AudioAnalyzer(
        int(sample_rate),
        update_interval_seconds=update_interval_seconds,
    )
    observations: list[AudioAnalysisObservation] = []
    for offset in range(0, len(mono), block_size):
        block_samples = mono[offset : offset + block_size]
        observation = analyzer.process_block(
            AudioBlock(
                data=block_samples,
                sample_rate=int(sample_rate),
                timestamp_seconds=offset / sample_rate,
            )
        )
        if observation is not None:
            observations.append(observation)
    return observations