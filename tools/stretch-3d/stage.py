"""Camera bounds and timing for a complete pass through a stretch."""

import numpy as np
from PIL import Image
from PIL.PngImagePlugin import PngInfo
from scipy.ndimage import gaussian_filter, gaussian_filter1d, maximum_filter
from scipy.spatial import ConvexHull

from cycle import COUNT, LAST, PEAK
from rig import skinned


DURATION_MS = {
    "hipflexor": (420, 2460, 1590, 2250),
    "wgs": (440, 2870, 1370, 2610),
    "needle": (440, 2840, 1620, 2650),
    "ninety": (450, 3010, 1500, 2730),
    "catcow": (0, 3050, 0, 3050),
    "fold": (460, 3340, 1530, 3110),
    "elephant": (0, 1830, 0, 1830),
    "plow": (480, 4150, 1710, 3880),
    "shoulderir": (380, 2280, 1520, 2190),
}


def cycle_times(key, steps):
    lead, reach, hold, release = DURATION_MS[key]
    distance = gaussian_filter1d(np.percentile(np.linalg.norm(steps, axis=2), 99.5, axis=1), 1.6, mode="wrap")
    change = np.linalg.norm(steps - np.roll(steps, 1, axis=0), axis=2)
    bend = gaussian_filter1d(np.sqrt(np.percentile(change, 99.9, axis=1)), 1.25, mode="wrap")
    bend = 0.5 * (bend + np.roll(bend, -1))
    weight = {"wgs": 0.6, "shoulderir": 0.58, "needle": 0.45, "plow": 0.48}.get(key, 0.34)
    step = np.arange(PEAK) + 0.5

    def ease(duration, width):
        envelope = np.exp(-0.5 * (step / width) ** 2)
        return 0.5 * duration * envelope / envelope.sum()

    settling = ease(lead, 2.45) + ease(hold, 1.95)[::-1]

    def intervals(section, duration, direction):
        travel = distance[section]
        turn = bend[section]
        motion = 1 + weight * (travel / travel.mean() - 1) + 0.22 * (turn / turn.mean() - 1)
        motion *= 1 + direction * 0.05 * np.sin(2 * np.pi * step / PEAK)
        return duration * motion / motion.sum() + settling[::direction]

    out = intervals(slice(0, PEAK), reach, 1)
    back = intervals(slice(PEAK, LAST), release, -1)
    return np.rint(10000 * np.r_[0, np.cumsum(np.r_[out, back])] / sum(DURATION_MS[key])).astype(int).tolist()


class Stage:
    def __init__(self, p, j, w, modes, head_start, folder):
        self.folder = folder
        self.folder.mkdir(parents=True, exist_ok=True)
        indices = np.r_[np.arange(head_start), head_start + ConvexHull(p[head_start:]).vertices]
        self.p, self.j, self.w = p[indices], j[indices], w[indices]
        self.shapes = np.ascontiguousarray(modes.reshape(len(modes), -1))

    def metadata(self, key, transforms, weights):
        points = self.p.copy()
        shells = []
        steps = []
        previous = None
        shadow = np.zeros((1024, 1024, 3), np.uint8)
        for i, (matrices, strengths) in enumerate(zip(transforms, weights, strict=True)):
            offset = (strengths @ self.shapes).reshape(-1, 3)
            points[: len(offset)] = self.p[: len(offset)] + offset
            frame = skinned(points, self.j, self.w, matrices)
            shells.append(frame[ConvexHull(frame).vertices])
            if i % 2 == 0:
                row, col = divmod(i // 2, 8)
                shadow[row * 256 : (row + 1) * 256, col * 128 : (col + 1) * 128] = mat_shadow(frame)
            if previous is not None:
                steps.append(frame - previous)
            previous = frame
        labels = PngInfo()
        labels.add_text("mat-shadow", key)
        Image.fromarray(shadow).save(self.folder / (key + ".png"), pnginfo=labels)

        def envelope(series):
            samples = np.vstack(series)
            hull = samples[ConvexHull(samples).vertices]
            quantized = np.unique(np.rint(hull * 100).astype(int), axis=0)
            return quantized[ConvexHull(quantized).vertices].ravel().tolist()

        if key in ("fold", "plow", "wgs"):
            bounds = [envelope([shells[j % LAST] for j in range(i - 6, i + 7)]) for i in range(0, COUNT, 3)]
        else:
            bounds = [envelope(shells)]
        return dict(hullCm=bounds, phasesMs=DURATION_MS[key], keyTimes=cycle_times(key, np.stack(steps)))


def mat_shadow(points):
    x, y, z = points.T

    def layer(dx, dz, decay, size, sigma):
        weights = np.exp(-np.maximum(0, y) / decay)
        cols = np.rint((x + dx * y + 0.590) * 128 / 1.18 - 0.5).astype(int) + 12
        rows = np.rint((z + dz * y + 1.160) * 256 / 2.320 - 0.5).astype(int) + 12
        out = np.zeros((280, 152), np.float32)
        inside = (cols >= 0) & (cols < 152) & (rows >= 0) & (rows < 280)
        np.maximum.at(out, (rows[inside], cols[inside]), weights[inside])
        return gaussian_filter(maximum_filter(out, size=size), sigma)[12:-12, 12:-12]

    contact = layer(0, 0, 0.022, 3, 0.76)
    diffuse = layer(0, 0, 0.14, 7, 3.7)
    key = layer(0.55, -0.64, 0.92, 7, 3.6)
    mirror = layer(-0.55, -0.64, 0.92, 7, 3.6)
    occlusion = 1 - (1 - 0.84 * contact) * (1 - 0.55 * diffuse)
    return np.rint(63 * np.stack([occlusion, key, mirror], axis=-1)).astype(np.uint8) * 4
