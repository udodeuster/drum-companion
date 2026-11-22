"""Supported musical meters and their playback grids."""

from dataclasses import dataclass


@dataclass(frozen=True)
class Meter:
    beats: int
    automatic_steps: int
    editor_steps: int
    eighths_per_beat: int


METERS = {
    "3/4": Meter(3, 6, 12, 2),
    "4/4": Meter(4, 8, 16, 2),
    "6/8": Meter(2, 6, 12, 3),
}


def get_meter(time_signature: str) -> Meter:
    try:
        return METERS[time_signature]
    except (KeyError, TypeError) as exc:
        raise ValueError("time_signature must be 3/4, 4/4, or 6/8") from exc
