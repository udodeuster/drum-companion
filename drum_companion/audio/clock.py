"""Translate PortAudio callback timestamps to the host monotonic clock."""

import math
import time


def callback_time(time_info: object, field: str) -> float | None:
    current = getattr(time_info, "currentTime", None)
    event = getattr(time_info, field, None)
    if current is None or event is None:
        return None
    current, event = float(current), float(event)
    if not math.isfinite(current) or not math.isfinite(event) or current <= 0 or event <= 0:
        return None
    offset = event - current
    if abs(offset) > 2.0:
        return None
    return time.monotonic() + offset


def estimated_input_time(latency: float | None) -> float | None:
    """Estimate the oldest input sample time when a backend supplies no clock."""
    if latency is None or not math.isfinite(latency) or not 0 < latency <= 2.0:
        return None
    return time.monotonic() - latency
