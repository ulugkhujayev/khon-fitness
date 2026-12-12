"""Surface operations in metres, in the glTF coordinate system."""

from dataclasses import dataclass

import numpy as np


def unit(vector):
    return vector / np.maximum(np.linalg.norm(vector, axis=-1, keepdims=True), 1e-14)


def smooth(lo, hi, v):
    t = np.clip((v - lo) / (hi - lo), 0, 1)
    return t * t * (3 - 2 * t)


def normal(p, f):
    a, b, c = p[f].transpose(1, 0, 2)
    area = np.cross(b - a, c - a)
    _, same = np.unique(np.round(p, 7), axis=0, return_inverse=True)
    n = np.zeros((same.max() + 1, 3))
    for corner in f.T:
        np.add.at(n, same[corner], area)
    return unit(n[same])


@dataclass
class MatMesh:
    p: np.ndarray
    f: np.ndarray
    uv: np.ndarray
    n: np.ndarray


def subdivide(points, joints, weights, texcoords):
    faces = np.arange(len(points)).reshape(-1, 3)
    n = normal(points, faces)
    a = faces
    b = np.roll(a, -1, axis=1)
    edge = points[b] - points[a]
    mids = (points[a] + points[b]) * 0.5
    mids += ((edge * n[a]).sum(2)[:, :, None] * n[a] - (edge * n[b]).sum(2)[:, :, None] * n[b]) * 0.125
    grid = np.concatenate([points[a], mids], axis=1).reshape(-1, 3)
    triangles = (
        np.arange(len(faces))[:, None, None] * 6 + np.array([[0, 3, 5], [3, 1, 4], [5, 4, 2], [3, 4, 5]])
    ).reshape(-1, 3)

    def blend(values):
        return np.concatenate([values[a], (values[a] + values[b]) * 0.5], axis=1).reshape(-1, values.shape[1])

    dense = np.zeros((len(points), joints.max() + 1))
    np.add.at(dense, (np.arange(len(points))[:, None], joints), weights)
    dense = blend(dense)
    top = np.argsort(-dense, axis=1, kind="stable")[:, :4]
    weights = np.take_along_axis(dense, top, axis=1)
    weights /= weights.sum(1)[:, None]
    top[weights == 0] = 0
    return grid, top, weights, triangles, blend(texcoords)
