"""Time-signature behavior across grooves, scheduling and controls."""

import json
import tempfile
import unittest
from pathlib import Path

import numpy as np

from drum_companion.audio.analysis import AudioAnalyzer, _resolve_compound_pulse
from drum_companion.audio.groove import GrooveFollower, generate_accompaniment, pattern_to_events
from drum_companion.audio.input import AudioBlock
from drum_companion.audio.scheduler import GrooveScheduler
from drum_companion.control import LiveAudioController
from drum_companion.groove_library import GrooveLibrary, INSTRUMENTS, SavedGroove
from drum_companion.models import AudioAnalysisObservation, GrooveDecision


def tracks(steps):
    return {name: tuple(index == 0 for index in range(steps)) for name in INSTRUMENTS}


LEVELS = {name: 1.0 for name in INSTRUMENTS}


class MeterTests(unittest.TestCase):
    def test_patterns_and_exact_step_timing_for_each_meter(self):
        for signature, auto_steps, editor_steps, beats in (
            ("3/4", 6, 12, 3), ("4/4", 8, 16, 4), ("6/8", 6, 12, 2)
        ):
            for style in ("rock", "folk", "indie"):
                with self.subTest(signature=signature, style=style):
                    pattern = generate_accompaniment("verse", style, "tight", 0.8, signature)
                    self.assertEqual(len(pattern), auto_steps)
                    self.assertIn("K", pattern[0])
            with self.subTest(signature=signature):
                for count in (auto_steps, editor_steps):
                    events = pattern_to_events(
                        ["K"] * count, 120, time_signature=signature
                    )
                    self.assertEqual(len(events), count)
                    for index, event in enumerate(events):
                        self.assertAlmostEqual(event.offset_seconds, index * beats * 0.5 / count)
                scheduler = GrooveScheduler(
                    ("K",) * editor_steps, tempo_bpm=120, sample_rate=12000,
                    time_signature=signature
                )
                self.assertEqual(scheduler.bar_frame_count, beats * 6000)
                scheduler.schedule_next_bar()
                self.assertEqual(scheduler.next_bar_frame, beats * 6000)

    def test_six_eight_does_not_apply_additional_eighth_note_swing(self):
        pattern = ("K",) * 6
        tight = pattern_to_events(pattern, 120, time_signature="6/8")
        relaxed = pattern_to_events(pattern, 120, feel="relaxed", time_signature="6/8")
        self.assertEqual(tight, relaxed)

    def test_saved_grooves_round_trip_and_old_files_default_to_four_four(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "grooves.json"
            library = GrooveLibrary(path)
            for signature, length in (("3/4", 12), ("4/4", 16), ("6/8", 12)):
                groove = SavedGroove.create(signature, tracks(length), LEVELS, signature)
                library.save_groove(groove)
                self.assertEqual(library.get_groove(groove.id), groove)
            document = json.loads(path.read_text(encoding="utf-8"))
            legacy = next(item for item in document["grooves"] if item["name"] == "4/4")
            del legacy["time_signature"]
            path.write_text(json.dumps(document), encoding="utf-8")
            self.assertEqual(library.get_groove(legacy["id"]).time_signature, "4/4")
            with self.assertRaises(ValueError):
                SavedGroove.create("invalid", tracks(16), LEVELS, "3/4")

    def test_selecting_saved_groove_sets_meter_and_manual_meter_selects_auto(self):
        with tempfile.TemporaryDirectory() as directory:
            library = GrooveLibrary(Path(directory) / "grooves.json")
            groove = SavedGroove.create("Waltz", tracks(12), LEVELS, "3/4")
            library.save_groove(groove)
            controller = LiveAudioController(groove_library=library)
            settings = controller.update_settings({"selected_groove_id": groove.id})
            self.assertEqual(settings["time_signature"], "3/4")
            settings = controller.update_settings({"time_signature": "6/8"})
            self.assertIsNone(settings["selected_groove_id"])
            self.assertEqual(len(controller.automatic_groove_pattern()), 6)
            with self.assertRaises(ValueError):
                controller.update_settings({"time_signature": "5/4"})
            with self.assertRaises(ValueError):
                controller.update_settings({"selected_groove_id": groove.id, "time_signature": "6/8"})
            controller.update_live_groove_draft({
                "selected_groove_id": None, "tracks": tracks(12), "levels": LEVELS,
                "time_signature": "6/8",
            })
            self.assertEqual(controller._groove_for_playback(controller.settings).time_signature, "6/8")
            with self.assertRaisesRegex(ValueError, "exactly 12"):
                controller.update_live_groove_draft({
                    "selected_groove_id": None, "tracks": tracks(16), "levels": LEVELS,
                    "time_signature": "6/8",
                })

    def test_preview_uses_draft_meter_and_rejects_wrong_grid(self):
        draft = LiveAudioController._normalize_preview_draft({
            "tracks": tracks(12), "levels": LEVELS, "time_signature": "6/8", "tempo_bpm": 120,
        })
        self.assertEqual(draft.time_signature, "6/8")
        with self.assertRaisesRegex(ValueError, "exactly 12"):
            LiveAudioController._normalize_preview_draft({
                "tracks": tracks(16), "levels": LEVELS, "time_signature": "6/8",
            })

    def test_meter_changes_apply_to_unscheduled_bars_and_preserve_issued_events(self):
        scheduler = GrooveScheduler(("K",) * 8, tempo_bpm=120, sample_rate=12000)
        issued = scheduler.schedule_next_bar()
        start = scheduler.next_bar_frame
        decision = GrooveDecision(120, 1, 1, ("K",) * 6, False, True, time_signature="6/8")
        scheduler.update_decision(decision)
        next_events = scheduler.schedule_next_bar()
        self.assertEqual(start, 24000)
        self.assertEqual(scheduler.next_bar_frame, 36000)
        self.assertEqual(next_events[0].frame_position, start)
        self.assertEqual(issued[-1].frame_position, 21000)

    def test_timeout_and_pause_bars_follow_selected_meter(self):
        for signature, beats in (("3/4", 3), ("4/4", 4), ("6/8", 2)):
            with self.subTest(signature=signature):
                follower = GrooveFollower("rock", "tight", 0.8, time_signature=signature)
                follower.update(AudioAnalysisObservation(1, (1,), 120, 1, 0.5, 1))
                before = follower.update(AudioAnalysisObservation(1 + beats / 2 - 0.01, (), None, 0, 0.5, 1))
                after = follower.update(AudioAnalysisObservation(1 + beats / 2, (), None, 0, 0.5, 1))
                self.assertTrue(before.musical_activity_active)
                self.assertFalse(after.musical_activity_active)
                follower.time_signature = "3/4" if signature != "3/4" else "6/8"
                paused = follower.update(AudioAnalysisObservation(1 + beats / 2 + 0.5, (), None, 0, 0, 1, signal_active=False))
                self.assertEqual(len(paused.pattern), 6)

    def test_accented_compound_strums_follow_dotted_quarter_pulse(self):
        sample_rate = 22050
        samples = np.zeros(sample_rate * 10, dtype=np.float32)
        time = np.arange(round(0.1 * sample_rate)) / sample_rate
        envelope = np.exp(-22 * time)
        for index, attack in enumerate(np.arange(0.25, 9.7, 0.25)):
            gain = (0.09, 0.025, 0.025)[index % 3]
            for string, frequency in enumerate((82.4, 110, 146.8, 196, 246.9, 329.6)):
                start = round((attack + string * 0.004) * sample_rate)
                samples[start:start + len(time)] += gain * np.sin(2 * np.pi * frequency * time) * envelope
        analyzer = AudioAnalyzer(sample_rate, min_tempo_bpm=40, max_tempo_bpm=140, time_signature="6/8")
        follower = GrooveFollower("rock", "tight", 0.8, lock_tempo=True, time_signature="6/8")
        observations = []
        decisions = []
        for offset in range(0, len(samples), 1024):
            observation = analyzer.process_block(AudioBlock(
                samples[offset:offset + 1024], sample_rate, offset / sample_rate,
                capture_monotonic_seconds=100 + offset / sample_rate,
            ))
            if observation:
                decisions.append(follower.update(observation))
                if observation.timestamp_seconds >= 6:
                    observations.append(observation)
        self.assertAlmostEqual(observations[-1].tempo_bpm, 80, delta=5)
        accepted = [item.tempo_bpm for item in decisions if item.tempo_bpm is not None]
        self.assertTrue(accepted)
        self.assertTrue(all(abs(tempo - 80) <= 5 for tempo in accepted))
        timed = [item for item in observations if item.beat_monotonic_seconds is not None]
        self.assertTrue(timed)
        self.assertAlmostEqual(timed[-1].beat_tempo_bpm, 80, delta=5)

    def test_equal_eighths_do_not_claim_an_accented_compound_beat(self):
        onsets = np.arange(16) * 0.25 + 0.1
        envelope = np.zeros(500)
        envelope[np.rint(onsets * 100).astype(int)] = 1
        samples = np.zeros(5000)
        for onset in onsets:
            samples[round((onset - 0.06) * 1000):round((onset + 0.06) * 1000)] = 1
        self.assertIsNone(_resolve_compound_pulse(
            120, onsets, envelope, samples, 1000, 10, 40, 140
        ))


if __name__ == "__main__":
    unittest.main()
