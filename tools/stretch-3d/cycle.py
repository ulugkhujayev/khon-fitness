"""Shared sample positions in a closed stretch cycle."""

PEAK = 30
LAST = 2 * PEAK
COUNT = LAST + 1


def progress(frame):
    return min(frame, LAST - frame) / PEAK
