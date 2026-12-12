"""Transform pose landmarks and join curved sections with indexed triangles."""

import numpy as np
from scipy.spatial.transform import Rotation

from cycle import progress
from geometry import smooth, unit


def length(x):
    return np.linalg.norm(x, axis=-1, keepdims=True)


def dot(a, b):
    return (a * b).sum(axis=-1, keepdims=True)


def orthogonal(a, b):
    return unit(a - b * dot(a, b))


def transport(vector, origin, target):
    """Rotate a transverse vector with the shortest arc from origin to target."""
    return unit(vector - (origin + target) * dot(vector, target) / np.maximum(1 + dot(origin, target), 1e-9))


def mix(a, b, t):
    return a + (b - a) * t


def blend(a, b, t, ta, tb):
    return a + (b - a) * (t * t * (3 - 2 * t)) + t * (1 - t) * ((1 - t) * ta - t * tb)


def arc(a, b, ta, tb, steps, weight=1.0):
    d = length(a - b) * weight
    return [blend(a, b, t, ta * d, tb * d) for t in np.arange(1, steps + 1) / steps]


def axes(x, y):
    z = unit(np.cross(x, y))
    return unit(np.cross(y, z)), z


def sweep(center, x, z, width, depth, angle, rz=0.0):
    return center + x * (width * np.sin(angle)) + z * (depth * np.cos(angle) + rz)


class Poses:
    def __init__(self, rig, motions, sample):
        self.rig = rig
        self.keys = ["bind"] + [k for k, _ in sample]
        self.phase = np.array([0] + [progress(i) for _, i in sample])[:, None, None]
        self.t = smooth(0, 1, self.phase)
        self.count = len(self.keys)
        world = np.broadcast_to(np.eye(4), (self.count, len(rig.names), 4, 4)).copy()
        world[:, :, :3, 3] = rig.delta
        for row, (key, frame) in enumerate(sample, 1):
            for label, values in motions[key].items():
                value = values[frame]
                if label[1] == "rotation":
                    world[row, label[0], :3, :3] = Rotation.from_quat(value).as_matrix()
                else:
                    world[row, label[0], :3, 3] = value
        for i, parent in enumerate(rig.parent):
            if parent >= 0:
                world[:, i] = world[:, parent] @ world[:, i]
        self.rotation = world[:, :, :3, :3].copy()
        self.position = world[:, :, :3, 3].copy()
        self.adjustments = {}

    def is_pose(self, *names):
        return np.isin(self.keys, names)[:, None, None]

    def at(self, name):
        return self.position[:, self.rig.index[name], None, :] + self.adjustments.get(name, 0)

    def basis(self, name):
        m = self.rotation[:, self.rig.index[name]]
        return tuple(m[:, None, :, i] for i in range(3))


class Surface:
    def __init__(self, poses):
        self.poses = poses
        self.parts = []
        self.panels = []
        self.colors = []
        self.triangles = []
        self.attachments = []
        self.names = []
        self.size = 0

    def add(self, points, faces, bones, part, uv, color=255.0):
        n = points.shape[1]
        ids = np.arange(n) + self.size
        self.parts.append(points)
        self.triangles.append(faces + self.size)
        self.panels.append(uv)
        self.colors.append(np.broadcast_to(color, (n, 3)))
        self.attachments.append(np.broadcast_to(bones, (n,)))
        self.names.append(np.full(n, part, dtype="U16"))
        self.size += n
        return ids

    def grid(self, rows, bones, part, uv, flip=False):
        p = np.stack(rows, axis=1)
        _, h, w, _ = p.shape
        index = np.arange(h * w).reshape(h, w)
        a, b, c, d = index[:-1, :-1], index[:-1, 1:], index[1:, 1:], index[1:, :-1]
        f = np.stack([a, b, d, b, c, d], axis=-1).reshape(-1, 3)
        if flip:
            f = f[:, ::-1]
        coords = np.stack(np.broadcast_arrays(*uv), axis=-1)
        joints = [self.poses.rig.index[name] for name in bones]
        if len(joints) != h or coords.shape != (h, w, 2):
            raise ValueError(f"{part}: panel grid and texture coordinates disagree")
        ids = self.add(p.reshape(len(p), -1, 3), f, np.repeat(joints, w), part, coords.reshape(-1, 2))
        return ids.reshape(h, w)

    def collect(self):
        p = np.concatenate(self.parts, axis=1)
        f = np.concatenate(self.triangles)
        uv = np.concatenate(self.panels)
        bones = np.concatenate(self.attachments)
        regions = np.concatenate(self.names)
        uv[(uv[:, 0] < 510) & np.char.endswith(regions, "R"), 0] += 252
        return p, f, uv, bones, regions, np.concatenate(self.colors)


def angles(n, start=0.0, end=2 * np.pi):
    return np.linspace(start, end, n + 1)[None, :, None]


def panel(n, lo, hi, vs):
    return (np.linspace(lo, hi, n + 1)[None, :], np.asarray(vs)[:, None])


def limit(value, minimum, feather):
    return (
        minimum
        + np.maximum(value - minimum, 0.0)
        + np.maximum(0, feather - abs(value - minimum)) ** 2 / (4 * feather)
    )
