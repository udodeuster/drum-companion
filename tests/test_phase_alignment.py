"""Live input/output clock mapping and beat phase alignment."""

import unittest
from unittest.mock import patch

import numpy as np

from drum_companion.audio.analysis import AudioAnalyzer
from drum_companion.audio.clock import callback_time, estimated_input_time
from drum_companion.audio.groove import GrooveFollower
from drum_companion.audio.input import AudioBlock, MicrophoneCapture
from drum_companion.audio.output import PlaybackCoordinator, SampleBank, SampleOutput
from drum_companion.groove_library import INSTRUMENTS
from drum_companion.models import AudioAnalysisObservation, GrooveDecision


class FakeOutput:
    def __init__(self):
        self.sample_bank = SampleBank(
            {name: np.ones((4, 1), dtype=np.float32) for name in INSTRUMENTS},
            sample_rate=1000,
            channels=1,
        )
        self.frame_position = 0
        self.clock_anchor = (0, 100.05)
        self.scheduled = []

    def schedule(self, event, frame_position):
        self.scheduled.append((frame_position, event))


def observation(beat=99.75, tempo=120.0, confidence=0.9, **kwargs):
    return AudioAnalysisObservation(
        timestamp_seconds=5.0,
        onset_times_seconds=(),
        tempo_bpm=tempo,
        tempo_confidence=confidence,
        combined_energy=0.1,
        energy_confidence=1.0,
        beat_monotonic_seconds=beat,
        beat_tempo_bpm=tempo,
        **kwargs,
    )


class PhaseAlignmentTests(unittest.TestCase):
    def test_manual_octave_correction_preserves_already_scheduled_hits(self):
        output = FakeOutput()
        coordinator = PlaybackCoordinator(output, horizon_seconds=0.5, lead_in_seconds=0)
        follower = GrooveFollower("rock", "tight", 0.8, lock_tempo=True)
        initial = follower.update(AudioAnalysisObservation(1, (1,), 120, 0.9, 0.5, 1))
        coordinator.update(initial)
        queued = tuple(output.scheduled)
        self.assertTrue(queued)

        follower.set_manual_tempo(60)
        output.frame_position = 2000
        corrected = follower.update(AudioAnalysisObservation(2, (2,), 120, 0.9, 0.5, 1))
        coordinator.update(corrected)

        self.assertEqual(coordinator.scheduler.tempo_bpm, 60)
        self.assertEqual(tuple(output.scheduled[:len(queued)]), queued)
        self.assertGreater(len(output.scheduled), len(queued))

    def test_callback_clock_accounts_for_input_and_output_latency(self):
        info = type("TimeInfo", (), {
            "currentTime": 500.0,
            "inputBufferAdcTime": 499.9,
            "outputBufferDacTime": 500.05,
        })()
        with patch("drum_companion.audio.clock.time.monotonic", return_value=100.0):
            self.assertAlmostEqual(callback_time(info, "inputBufferAdcTime"), 99.9)
            self.assertAlmostEqual(callback_time(info, "outputBufferDacTime"), 100.05)
            self.assertIsNone(callback_time(object(), "inputBufferAdcTime"))
            self.assertAlmostEqual(estimated_input_time(0.046), 99.954)
            self.assertIsNone(estimated_input_time(None))
            self.assertIsNone(estimated_input_time(0))

    def test_device_callbacks_publish_input_and_output_clock_anchors(self):
        class Stream:
            def __init__(self, callback, **kwargs):
                self.callback = callback
                self.latency = 0.04

            def start(self):
                pass

            def stop(self):
                pass

            def close(self):
                pass

        streams = []
        def factory(**kwargs):
            stream = Stream(**kwargs)
            streams.append(stream)
            return stream

        capture = MicrophoneCapture(
            device_query=lambda: [{"name": "mic", "max_input_channels": 1, "default_samplerate": 1000}],
            stream_factory=factory,
        )
        capture.start()
        info = type("TimeInfo", (), {
            "currentTime": 500.0,
            "inputBufferAdcTime": 499.9,
            "outputBufferDacTime": 500.05,
        })()
        output = SampleOutput(sample_bank=FakeOutput().sample_bank)
        output._running = True
        with patch("drum_companion.audio.clock.time.monotonic", return_value=100.0):
            streams[0].callback(np.zeros((10, 1), dtype=np.float32), 10, info, None)
            block = capture.read(timeout=0.1)
            output._audio_callback(np.zeros((10, 1), dtype=np.float32), 10, info, None)
            self.assertAlmostEqual(block.capture_monotonic_seconds, 99.9)
            self.assertEqual(output.clock_anchor[0], 0)
            self.assertAlmostEqual(output.clock_anchor[1], 100.05)
            output._audio_callback(np.zeros((10, 1), dtype=np.float32), 10, info, "underflow")
            self.assertIsNone(output.clock_anchor)
            streams[0].callback(np.zeros((10, 1), dtype=np.float32), 10, object(), None)
            self.assertAlmostEqual(capture.read(timeout=0.1).capture_monotonic_seconds, 99.96)
        capture.stop()

    @patch("drum_companion.audio.output.time.monotonic", return_value=100.0)
    def test_initial_start_aligns_and_existing_events_never_move(self, _clock):
        output = FakeOutput()
        coordinator = PlaybackCoordinator(output)
        decision = GrooveDecision(120.0, 0.9, 0.8, ("K---",) * 8, False, True)
        coordinator.update(decision, observation=observation())
        first = tuple(output.scheduled)
        self.assertTrue(first)
        self.assertEqual(first[0][0], 200)

        output.frame_position = 1250
        output.clock_anchor = (1250, 101.30)
        with patch("drum_companion.audio.output.time.monotonic", return_value=101.25):
            coordinator.update(decision, observation=observation(beat=100.85))
        self.assertEqual(tuple(output.scheduled[:len(first)]), first)
        self.assertEqual(output.scheduled[len(first)][0], 2260)

    @patch("drum_companion.audio.output.time.monotonic", return_value=100.0)
    def test_uncertain_missing_or_incompatible_phase_keeps_existing_start(self, _clock):
        decision = GrooveDecision(120.0, 0.9, 0.8, ("K---",) * 8, False, True)
        cases = (
            None,
            observation(confidence=0.2),
            observation(tempo=60.0),
            observation(discontinuity=True),
            observation(signal_active=False),
            observation(beat=90.0),
            observation(beat=101.0),
        )
        for item in cases:
            with self.subTest(observation=item):
                output = FakeOutput()
                coordinator = PlaybackCoordinator(output)
                coordinator.update(decision, observation=item)
                self.assertEqual(output.scheduled[0][0], 100)

        for anchor in (None, (0, 98.0), (0, float("nan"))):
            output = FakeOutput()
            output.clock_anchor = anchor
            coordinator = PlaybackCoordinator(output)
            coordinator.update(decision, observation=observation())
            self.assertEqual(output.scheduled[0][0], 100)

    def test_correction_converges_within_four_bars_and_preserves_issued_hits(self):
        output = FakeOutput()
        coordinator = PlaybackCoordinator(output)
        decision = GrooveDecision(120.0, 0.9, 0.8, ("K---",) * 8, False, True)
        with patch("drum_companion.audio.output.time.monotonic") as clock:
            clock.return_value = 100.0
            coordinator.update(decision)
            already_queued = tuple(output.scheduled)
            starts = [100]
            for bar in range(1, 5):
                now = 100.0 + coordinator.scheduler.next_bar_frame / 1000 - 0.9
                clock.return_value = now
                output.frame_position = round((now - 100) * 1000)
                output.clock_anchor = (output.frame_position, now + 0.05)
                beat = 99.85 + round((now - 99.85) / 0.5) * 0.5
                if beat > now:
                    beat -= 0.5
                coordinator.update(decision, observation=observation(beat=beat))
                self.assertEqual(tuple(output.scheduled[:len(already_queued)]), already_queued)
                already_queued = tuple(output.scheduled)
                starts.append(coordinator.scheduler.next_bar_frame - 2000)
        self.assertEqual(starts[:5], [100, 2160, 4220, 6280, 8300])
        final_bar = coordinator.scheduler.next_bar_frame - 2000
        self.assertLessEqual(abs(((final_bar - 300 + 250) % 500) - 250), 80)

    def test_synthetic_live_signal_converges_with_output_latency(self):
        for sample_rate in (16000, 44100):
            for multi_string in (False, True):
                with self.subTest(sample_rate=sample_rate, multi_string=multi_string):
                    self._check_synthetic_live_signal(sample_rate, multi_string)

    def _check_synthetic_live_signal(self, sample_rate, multi_string):
        duration = 12
        signal = np.zeros(duration * sample_rate, dtype=np.float32)
        time = np.arange(round(0.16 * sample_rate)) / sample_rate
        for index, beat in enumerate(np.arange(0.25, duration - 0.2, 0.5)):
            start = round(beat * sample_rate)
            if multi_string:
                frequencies = (82.4, 110.0, 146.8, 196.0, 246.9, 329.6)
                if index % 2:
                    frequencies = frequencies[::-1]
                for string_index, frequency in enumerate(frequencies):
                    position = start + round(string_index * 0.004 * sample_rate)
                    signal[position:position + len(time)] += (
                        0.06 * np.sin(2 * np.pi * frequency * time) * np.exp(-24 * time)
                    )
            else:
                signal[start:start + len(time)] += (
                    0.2 * np.sin(2 * np.pi * 500 * time) * np.exp(-35 * time)
                )
        analyzer = AudioAnalyzer(sample_rate)
        follower = GrooveFollower(style="rock", feel="tight", intensity=0.8)
        output = FakeOutput()
        coordinator = PlaybackCoordinator(output)
        with patch("drum_companion.audio.output.time.monotonic") as clock:
            for offset in range(0, len(signal), 1024):
                samples = signal[offset:offset + 1024]
                now = 100 + (offset + len(samples)) / sample_rate
                clock.return_value = now
                output.frame_position = round((now - 100) * 1000)
                output.clock_anchor = (output.frame_position, now + 0.05)
                item = analyzer.process_block(AudioBlock(
                    samples, sample_rate, offset / sample_rate,
                    capture_monotonic_seconds=100 + offset / sample_rate,
                ))
                if item is not None:
                    decision = follower.update(item)
                    coordinator.update(decision, observation=item)
        kicks = [frame for frame, event in output.scheduled if event.instrument == "kick"]
        self.assertGreater(len(kicks), 5)
        errors = [abs(((frame / 1000 + 0.05 - 0.25 + 0.25) % 0.5) - 0.25) for frame in kicks]
        self.assertLessEqual(max(errors[-4:]), 0.08)


if __name__ == "__main__":
    unittest.main()
