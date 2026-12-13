"""Bake diffuse and directional visibility in vertex order for both mirrored poses."""

import argparse
import ctypes
import subprocess
import tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import numpy as np
from PIL import Image
from scipy.ndimage import gaussian_filter1d
from scipy.sparse import csr_matrix

from check import GLB
from geometry import unit
from measure import Clip
from sources import HERE, disk_guard


def lights(count, side):
    t = (np.arange(count) + 0.5) / count
    angle = 2.399963229728653 * np.arange(count)
    if side:
        center = unit(np.array([-0.60 * side, 0.96, 0.76]))
        x = unit(np.cross([0, 1, 0], center))
        y = np.cross(center, x)
        r = 0.48 * np.sqrt(t)
        eye = unit(center + np.outer(r * np.cos(angle), x) + np.outer(r * np.sin(angle), y))
    else:
        height = 1 - 2 * t
        r = np.sqrt(1 - height**2)
        eye = np.stack([r * np.cos(angle), height, r * np.sin(angle)], axis=1)
    right = unit(np.cross([0.0, 1.0, 0.0], eye))
    return np.stack([right, np.cross(eye, right), eye], axis=1)


def program(folder):
    library = folder / "visibility.so"
    subprocess.run(
        ["cc", "-O3", "-ffp-contract=off", "-shared", "-fPIC", HERE / "visibility.c", "-o", library],
        check=True,
    )
    evaluate = ctypes.CDLL(str(library)).visibility
    doubles = np.ctypeslib.ndpointer(np.float64, flags="C_CONTIGUOUS")
    ints = np.ctypeslib.ndpointer(np.int32, flags="C_CONTIGUOUS")
    scalar = ctypes.c_int
    evaluate.argtypes = [scalar, scalar, doubles, doubles, scalar, ints, scalar, doubles, scalar, doubles]
    evaluate.restype = scalar
    return evaluate


def bake_clip(path, key, evaluate, quick):
    disk_guard()
    clip = Clip(path, key)
    (name,) = clip.parts
    rest = clip.parts[name][0]
    count = len(rest)
    if count > 32768:
        raise ValueError("The light map has space for 32768 vertices per frame")
    faces = clip.indices[name].reshape(-1, 3).astype(np.int32)
    _, weld = np.unique(rest.round(6), axis=0, return_inverse=True)
    a, b = np.stack([faces, np.roll(faces, -1, axis=1)], axis=-1).reshape(-1, 2).T
    links = csr_matrix((np.ones(len(a)), (weld[a], weld[b])), shape=(count, count))
    matrix = links + links.T
    smooth = matrix.multiply(1 / np.maximum(np.asarray(matrix.sum(1)), 1)).tocsr()
    rows = np.zeros((31, count, 3))
    setups = [lights(14 if quick else 44, 0), lights(6 if quick else 18, 1), lights(6 if quick else 18, -1)]
    for frame in range(31):
        t = frame / 30
        pos = np.ascontiguousarray(clip.points(clip.transforms(t), t)[name])
        p, q, r = pos[faces].transpose(1, 0, 2)
        areas = np.cross(q - p, r - p)
        normal = np.zeros_like(pos)
        for corner in faces.T:
            np.add.at(normal, weld[corner], areas)
        normals = unit(normal[weld])
        cover = np.zeros((count, 3))
        output = np.empty(count)
        for channel, views in enumerate(setups):
            code = evaluate(
                320 if quick else 640,
                count,
                pos,
                normals,
                len(faces),
                faces,
                len(views),
                views,
                int(channel == 0),
                output,
            )
            if code:
                raise MemoryError("Failed to allocate the visibility buffers")
            cover[:, channel] = output
        merged = np.zeros_like(cover)
        merged[weld] = cover
        for _ in range(2):
            merged += 0.50 * (smooth @ merged - merged)
        rows[frame] = merged[weld]
    filtered = gaussian_filter1d(rows[:-1], 0.51, axis=0, mode="wrap")
    texture = np.zeros((32, 32768, 3), np.uint8)
    texture[:30, :count] = np.rint(filtered * 63).astype(np.uint8) * 4
    texture[30] = texture[0]
    target = path.parent / "light" / (key + ".png")
    adjacent = texture.reshape(32, 32, 1024, 3).transpose(1, 0, 2, 3)
    Image.fromarray(adjacent.reshape(1024, 1024, 3)).save(target)
    print(f"{key} {target.stat().st_size} bytes of lighting", flush=True)


def bake(path, keys=None, quick=False):
    disk_guard()
    (path.parent / "light").mkdir(exist_ok=True)
    names = keys or [clip["name"] for clip in GLB(path).doc["animations"]]
    with tempfile.TemporaryDirectory() as tmp:
        evaluate = program(Path(tmp))
        with ThreadPoolExecutor(max_workers=4) as workers:
            list(workers.map(lambda key: bake_clip(path, key, evaluate, quick), names))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("glb", type=Path)
    parser.add_argument("clips", nargs="*")
    parser.add_argument("--quick", action="store_true")
    args = parser.parse_args()
    bake(args.glb, args.clips, args.quick)
