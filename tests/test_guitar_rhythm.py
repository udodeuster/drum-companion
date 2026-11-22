"""Regression coverage for rolling analysis of synthetic guitar strums."""

import unittest

import numpy as np

from drum_companion.audio.analysis import AudioAnalyzer, _resolve_strum_octave
from drum_companion.audio.groove import GrooveFollower
from drum_companion.audio.input import AudioBlock


def make_multistring_signal(sample_rate: int, *, pick_noise: bool) -> tuple[np.ndarray, np.ndarray]:
    signal = np.zeros(8 * sample_rate, dtype=np.float32)
    attacks = np.arange(0.25, 7.51, 0.5)
    frequencies = (82.4, 110.0, 146.8, 196.0, 246.9, 329.6)
    time = np.arange(round(sample_rate * 0.3)) / sample_rate
    envelope = np.exp(-15.0 * time)
    rng = np.random.default_rng(42)
    for index, attack in enumerate(attacks):
        strings = frequencies if index % 2 == 0 else frequencies[::-1]
        for string_index, frequency in enumerate(strings):
            start = round((attack + string_index * 0.008) * sample_rate)
            note = np.sin(2 * np.pi * frequency * time)
            note += 0.4 * np.sin(4 * np.pi * frequency * time)
            signal[start : start + len(time)] += 0.04 * note * envelope
        if pick_noise:
            start = round((attack + 0.11) * sample_rate)
            length = round(0.035 * sample_rate)
            signal[start : start + length] += 0.08 * rng.normal(size=length)
    return signal, attacks


class GuitarRhythmTests(unittest.TestCase):
    def test_octave_candidates_use_accents_and_report_uniform_ambiguity(self):
        onsets = np.arange(8) * 0.375
        frames = np.rint(onsets * 100).astype(int)
        for strengths, expected, ambiguous in (
            ([4, 1] * 4, 80, False),
            ([1, 4] * 4, 80, False),
            ([2] * 8, 160, True),
        ):
            envelope = np.zeros(400)
            envelope[frames] = strengths
            samples = np.zeros(4000)
            for onset, strength in zip(onsets, strengths):
                samples[max(0, round((onset - 0.06) * 1000)):round((onset + 0.06) * 1000)] = strength
            tempo, uncertain, beats = _resolve_strum_octave(
                160, onsets, envelope, samples, 1000, 10, 40, 180
            )
            self.assertAlmostEqual(tempo, expected)
            self.assertEqual(uncertain, ambiguous)
            if not ambiguous:
                np.testing.assert_allclose(beats, onsets[(0 if strengths[0] == 4 else 1)::2])

    def test_too_few_attacks_do_not_claim_an_unambiguous_octave(self):
        tempo, ambiguous, beats = _resolve_strum_octave(
            120, np.array([0.1, 0.6]), np.zeros(200), np.zeros(2000), 1000, 10, 40, 180
        )
        self.assertEqual(tempo, 120)
        self.assertTrue(ambiguous)
        self.assertIsNone(beats)

    def test_rolling_eighth_strums_select_accents_or_expose_ambiguity(self):
        sample_rate = 22050
        for accented in (False, True):
            with self.subTest(accented=accented):
                samples = np.zeros(10 * sample_rate, dtype=np.float32)
                time = np.arange(round(0.25 * sample_rate)) / sample_rate
                envelope = np.exp(-15 * time)
                for index, attack in enumerate(np.arange(0.25, 9.8, 0.375)):
                    gain = 0.06 if not accented or index % 2 == 0 else 0.015
                    for string, frequency in enumerate((82.4, 110, 146.8, 196, 246.9, 329.6)):
                        start = round((attack + string * 0.006) * sample_rate)
                        samples[start:start + len(time)] += (
                            gain * np.sin(2 * np.pi * frequency * time) * envelope
                        )
                analyzer = AudioAnalyzer(sample_rate, min_tempo_bpm=40, max_tempo_bpm=180)
                follower = GrooveFollower("rock", "tight", 0.8, lock_tempo=True)
                observations = []
                decisions = []
                for offset in range(0, len(samples), 1024):
                    observation = analyzer.process_block(
                        AudioBlock(
                            samples[offset:offset + 1024], sample_rate, offset / sample_rate,
                            capture_monotonic_seconds=100 + offset / sample_rate,
                        )
                    )
                    if observation:
                        decisions.append(follower.update(observation))
                        if observation.timestamp_seconds >= 6:
                            observations.append(observation)
                self.assertTrue(observations)
                if accented:
                    self.assertAlmostEqual(observations[-1].tempo_bpm, 80, delta=5)
                    self.assertFalse(observations[-1].tempo_octave_ambiguous)
                    accepted = [item.tempo_bpm for item in decisions if item.tempo_bpm is not None]
                    self.assertTrue(accepted)
                    self.assertTrue(all(abs(tempo - 80) <= 5 for tempo in accepted))
                    timed = [item for item in observations if item.beat_monotonic_seconds is not None]
                    self.assertTrue(timed)
                    self.assertAlmostEqual(timed[-1].beat_tempo_bpm, 80, delta=5)
                    phase = (timed[-1].beat_monotonic_seconds - 100 - 0.25) % 0.75
                    self.assertLess(min(phase, 0.75 - phase), 0.1)
                else:
                    self.assertTrue(observations[-1].tempo_octave_ambiguous)

    def test_sixteenth_strums_can_support_slower_accented_pulse(self):
        onsets = np.arange(16) * 0.1875 + 0.1
        strengths = [4, 1, 2, 1] * 4
        envelope = np.zeros(400)
        frames = np.rint(onsets * 100).astype(int)
        envelope[frames] = strengths
        samples = np.zeros(4000)
        for onset, strength in zip(onsets, strengths):
            samples[round((onset - 0.06) * 1000):round((onset + 0.06) * 1000)] = strength
        tempo, ambiguous, beats = _resolve_strum_octave(
            160, onsets, envelope, samples, 1000, 10, 40, 180
        )
        self.assertAlmostEqual(tempo, 80)
        self.assertFalse(ambiguous)
        np.testing.assert_allclose(beats, onsets[::4])

    def test_rolling_sixteenth_strums_report_a_reliable_pulse(self):
        sample_rate = 22050
        samples = np.zeros(10 * sample_rate, dtype=np.float32)
        time = np.arange(round(0.14 * sample_rate)) / sample_rate
        envelope = np.exp(-20 * time)
        for index, attack in enumerate(np.arange(0.25, 9.8, 0.1875)):
            gain = (0.08, 0.015, 0.04, 0.015)[index % 4]
            for string, frequency in enumerate((82.4, 110, 146.8, 196, 246.9, 329.6)):
                start = round((attack + string * 0.004) * sample_rate)
                samples[start:start + len(time)] += gain * np.sin(2 * np.pi * frequency * time) * envelope
        analyzer = AudioAnalyzer(sample_rate, min_tempo_bpm=40, max_tempo_bpm=180)
        observations = []
        for offset in range(0, len(samples), 1024):
            item = analyzer.process_block(AudioBlock(
                samples[offset:offset + 1024], sample_rate, offset / sample_rate
            ))
            if item and item.timestamp_seconds >= 6:
                observations.append(item)
        self.assertTrue(observations)
        self.assertGreater(observations[-1].tempo_confidence, 0.35)
        self.assertAlmostEqual(observations[-1].tempo_bpm, 80, delta=6)

    def test_multistring_attacks_and_tempo_at_common_sample_rates(self):
        for sample_rate in (16000, 22050, 44100, 48000):
            for pick_noise in (False, True):
                with self.subTest(sample_rate=sample_rate, pick_noise=pick_noise):
                    signal, attacks = make_multistring_signal(sample_rate, pick_noise=pick_noise)
                    analyzer = AudioAnalyzer(sample_rate)
                    observations = []
                    for offset in range(0, len(signal), 1024):
                        block = AudioBlock(
                            signal[offset : offset + 1024], sample_rate, offset / sample_rate
                        )
                        observation = analyzer.process_block(block)
                        if observation is not None:
                            observations.append(observation)
                    onsets = np.array(
                        [onset for item in observations for onset in item.onset_times_seconds]
                    )
                    for attack in attacks[attacks >= 2.0]:
                        self.assertTrue(np.any(np.abs(onsets - attack) <= 0.06), attack)
                    stable = [
                        item
                        for item in observations
                        if item.timestamp_seconds > 5.0 and item.tempo_bpm is not None
                    ]
                    self.assertTrue(stable)
                    self.assertAlmostEqual(stable[-1].tempo_bpm, 120.0, delta=6.0)


if __name__ == "__main__":
    unittest.main()
