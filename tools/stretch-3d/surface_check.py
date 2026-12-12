"""Check the decoded player surface at keys and throughout the intervals between them."""

import argparse
import ctypes
import json
import subprocess
import tempfile
from pathlib import Path

import numpy as np

from cycle import COUNT, LAST
from geometry import smooth
from measure import Clip, array
from sources import HERE, OUTPUT, disk_guard
from stage import DURATION_MS


def crossing_probe(directory):
    library = Path(directory) / "intersections.so"
    subprocess.run(
        ["cc", "-std=c99", "-O3", "-shared", "-fPIC", HERE / "intersections.c", "-o", library], check=True
    )
    probe = ctypes.CDLL(str(library)).first_crossing
    probe.argtypes = [ctypes.c_int] * 2 + [
        np.ctypeslib.ndpointer(dtype, ndim=dim, flags="C_CONTIGUOUS")
        for dtype, dim in [(np.int32, 2), (np.float64, 2), (np.int32, 1)]
    ]
    probe.restype = ctypes.c_int
    return probe


def tangent(a, b):
    return (np.sign(a) + np.sign(b)) * np.minimum(np.abs(a + b) * 0.25, np.minimum(abs(a), abs(b)))


def interpolate(keys, frame, t, rigid=False):
    b, c = keys[frame : frame + 2]
    if t == 0:
        return b
    if t == 1:
        return c
    last = len(keys) - 1
    a, d = keys[(frame - 1) % last], keys[(frame + 2) % last]
    if rigid:
        m0 = (c - a) / 2
        m1 = (d - b) / 2
    else:
        m0, m1 = tangent(b - a, c - b), tangent(c - b, d - c)
    return b + (c - b) * t * t * (3 - 2 * t) + t * (1 - t) * ((1 - t) * m0 - t * m1)


def area(points):
    centered = points - points.mean(axis=-2, keepdims=True)
    return 0.5 * np.linalg.norm(np.sum(np.cross(centered, np.roll(centered, -1, axis=-2)), axis=-2), axis=-1)


def sections(uv, weld):
    x, y = uv.T
    regions = {
        "thigh": (10, 262, 236, 32, (186.0, 201.6, 229.2, 253.2)),
        "sleeve": (522, 777, 235, 28, (663.0, 693.0, 724.0, 746.0)),
        "arm": (522, 777, 235, 28, (754.0, 781.0, 801.0, 817.0)),
        "forearm": (522, 777, 235, 28, (884.0, 918.128, 949.254)),
    }
    rings = []
    for part, (left, right, width, edges, rows) in regions.items():
        for side, start in (("L", left), ("R", right)):
            for height in rows:
                indices = np.flatnonzero((abs(y - height) < 0.01) & (x >= start) & (x < start + width))
                label = f"{part}{side} at {height:g}"
                if len(indices) != edges:
                    raise ValueError(f"missing section {label}")
                rings.append((label, weld[indices[np.argsort(x[indices])]]))
    width = max(len(ring) for _, ring in rings)
    return [name for name, _ in rings], np.stack(
        [np.pad(ring, (0, width - len(ring)), mode="edge") for _, ring in rings]
    )


def check_topology(vertices, faces):
    directed = np.column_stack([faces.ravel(), np.roll(faces, -1, axis=1).ravel()])
    edges, counts = np.unique(np.sort(directed, axis=1), axis=0, return_counts=True)
    rim = edges[counts == 1]
    if (
        np.any(counts > 2)
        or len(rim) != 24
        or np.any(abs(vertices[rim] - [0, 1.587, 0.01]) > [0.057, 0.015, 0.057])
    ):
        raise ValueError("body must have just the neck opening")
    if len(np.unique(directed, axis=0)) != len(directed):
        raise ValueError("inconsistent triangle winding")
    return np.unique(rim)


def check_neck_edges(faces, rim):
    zone = faces[np.isin(faces, rim).any(axis=1)]
    edges = np.column_stack([zone.ravel(), np.roll(zone, -1, axis=1).ravel()])
    edges = edges[np.isin(edges, rim).all(axis=1)]
    forward = np.unique(edges, axis=0)
    reverse = np.unique(edges[:, ::-1], axis=0)
    if len(forward) != 2 * len(rim) or len(edges) != len(forward) or not np.array_equal(forward, reverse):
        raise ValueError("the head and neck must share a closed, oriented rim")


class Playback:
    def __init__(self, path, key):
        clip = Clip(path, key)
        (name,) = clip.parts
        mat_index = next(node["mesh"] for node in clip.doc["nodes"] if node.get("name") == "mat")
        mat = clip.doc["meshes"][mat_index]["primitives"][0]
        pad = array(clip.glb, mat["attributes"]["POSITION"])
        top = pad[pad[:, 1] == 0][:, [0, 2]]
        self.left = top.min(0)
        self.right = top.max(0)
        mesh = clip.doc["meshes"][0]
        primitive = mesh["primitives"][0]
        position, joint, weights = clip.parts[name]
        n = mesh["extras"]["portraitStart"]
        uv = array(clip.glb, primitive["attributes"]["TEXCOORD_1"])[:n] * 1024
        head_bone, right, left = (
            next(i for i, node in enumerate(clip.doc["nodes"]) if node["name"] == "Bip01_" + bone)
            for bone in ("Head", "REye", "LEye")
        )
        if np.any(weights[:, 0] != 1) or set(joint[n:, 0]) != {head_bone, right, left}:
            raise ValueError("unexpected joint layout")
        faces = clip.indices[name].reshape(-1, 3)
        head = faces[:, 0] >= n
        if np.any(faces < 0) or np.any(faces >= len(position)):
            raise ValueError("triangle index outside mesh")
        if ((faces >= n) != head[:, None]).any():
            raise ValueError("body triangle reaches into portrait")
        bind, ids, weld = np.unique(position[:n].round(5), axis=0, return_index=True, return_inverse=True)
        body = weld[faces[~head]]
        self.rim = check_topology(bind, body)
        join = np.asarray(mesh["extras"]["neckJoin"])
        expected = np.flatnonzero(np.isin(weld, self.rim))
        if not np.array_equal(np.sort(join), expected):
            raise ValueError("neck attachment must cover the entire rim")
        pairs = np.linalg.norm(position[ids[self.rim], None] - position[None, n:], axis=-1)
        if np.max(pairs.min(1)) > 1e-6:
            raise ValueError("open seam between the neck and head")
        self.joined = pairs.argmin(1)
        portrait = np.arange(len(position) - n) + len(ids)
        portrait[self.joined] = self.rim
        self.head_start = len(body)
        self.faces = np.ascontiguousarray(np.vstack([body, portrait[faces[head] - n]]), dtype=np.int32)
        check_neck_edges(self.faces, self.rim)
        self.labels, self.rings = sections(uv, weld)
        self.reference = area(position[ids][self.rings])
        if np.any(self.reference < 1e-4):
            raise ValueError("degenerate bind section")
        times = np.arange(COUNT) / LAST
        matrices = np.stack([clip.transforms(t) for t in times])
        points = np.stack([clip.points(m, t)[name][:n] for m, t in zip(matrices, times)])
        self.body = points[:, ids]
        delta = clip.shapes[name][:, -2].toarray().reshape(-1, 3)[:n]
        breath = np.einsum("tnij,nj->tni", matrices[:, joint[:n, 0], :3, :3], delta)
        self.breath = breath[:, ids]
        self.seam = max(np.max(abs(self.body[:, weld] - points)), np.max(abs(self.breath[:, weld] - breath)))
        self.head = matrices[:, head_bone]
        self.eyes = [(np.flatnonzero(joint[n:, 0] == i), matrices[:, i]) for i in (right, left)]
        self.portrait = position[n:]
        self.blink = clip.shapes[name][:, -1].toarray().reshape(-1, 3)[n:]
        pinned = (
            self.portrait[self.joined] @ self.head[:, :3, :3].transpose(0, 2, 1) + self.head[:, None, :3, 3]
        )
        if (
            np.any(self.blink[self.joined])
            or np.any(breath[:, join])
            or np.max(abs(pinned - self.body[:, self.rim])) > 1e-6
        ):
            raise ValueError("neck and portrait differ at an animation key")

    def sample(self, frame, t):
        body = interpolate(self.body, frame, t)
        breath = ((1 - t) * self.breath[frame] + t * self.breath[frame + 1]) * smooth(
            0.006, 0.096, body[:, 1:2]
        )
        head = interpolate(self.head, frame, t, rigid=True)
        for strength in (0.0, 1.0):
            rest = self.portrait + strength * self.blink
            face = rest @ head[:3, :3].T + head[:3, 3]
            for ids, transforms in self.eyes:
                eye = interpolate(transforms, frame, t, rigid=True)
                face[ids] = rest[ids] @ eye[:3, :3].T + eye[:3, 3]
            chest = body + strength * breath
            chest[self.rim] = face[self.joined]
            yield np.vstack([chest, face])

    def crossing(self, probe, points):
        pair = np.empty(2, np.int32)
        if points.shape != (len(self.portrait) + self.body.shape[1], 3) or not np.isfinite(points).all():
            raise ValueError("invalid vertex data")
        result = probe(len(self.faces), self.head_start, self.faces, points, pair)
        if result < 0:
            raise MemoryError("cannot allocate bounding boxes")
        if result:
            location = points[self.faces[pair]].mean(axis=(0, 1))
            return f"triangles {pair.tolist()} cross near {np.rint(location * 1000).astype(int).tolist()} mm"
        return None


def check_clip(path, key, probe, subdivisions):
    surface = Playback(path, key)
    if surface.seam > 0.00002:
        raise ValueError(f"{key} open seam {surface.seam * 1000:.3f} mm")
    lowest = np.inf
    margin = np.inf
    narrowest = (np.inf, "", 0)
    widest = (0, "", 0)
    frames = LAST * subdivisions + 1
    for step in range(frames):
        key_time = step / subdivisions
        frame = min(LAST - 1, int(key_time))
        for strength, points in enumerate(surface.sample(frame, key_time - frame)):
            label = f"{key} frame {key_time:g} breath {strength}"
            gap = points[:, 1].min()
            if gap < 0:
                raise ValueError(f"{label} below floor {gap * 1000:.3f} mm")
            lowest = min(lowest, gap)
            contact = points[points[:, 1] < 0.012][:, [0, 2]]
            if not len(contact):
                raise ValueError(f"{label} has no support")
            margin = min(
                margin, (contact.min(0) - surface.left).min(), (surface.right - contact.max(0)).min()
            )
            if margin < 0.02:
                raise ValueError(f"{label} contact reaches the mat edge")
            ratios = area(points[surface.rings]) / surface.reference
            narrowest = min(narrowest, (float(ratios.min()), surface.labels[ratios.argmin()], key_time))
            widest = max(widest, (float(ratios.max()), surface.labels[ratios.argmax()], key_time))
            issue = surface.crossing(probe, points)
            if issue:
                raise ValueError(f"{label} {issue}")
    if narrowest[0] < 0.80 or widest[0] > 1.25:
        raise ValueError(f"{key} section ratios {narrowest}, {widest}")
    return dict(
        samples=frames * 2,
        floor_mm=round(float(lowest) * 1000, 3),
        mat_margin_mm=round(float(margin) * 1000, 3),
        seam_mm=round(float(surface.seam) * 1000, 6),
        sections=len(surface.rings),
        minimum=narrowest,
        maximum=widest,
    )


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("model", nargs="?", type=Path, default=OUTPUT / "man.glb")
    parser.add_argument("--subdivisions", type=int, default=4)
    parser.add_argument("--clip", choices=list(DURATION_MS))
    parser.add_argument("--report", type=Path)
    args = parser.parse_args()
    if args.subdivisions < 1:
        parser.error("use at least one interval")
    results = {}
    disk_guard()
    with tempfile.TemporaryDirectory() as directory:
        probe = crossing_probe(directory)
        for key in [args.clip] if args.clip else DURATION_MS:
            disk_guard()
            results[key] = check_clip(args.model, key, probe, args.subdivisions)
            print(key, json.dumps(results[key]), flush=True)
    if args.report:
        args.report.write_text(json.dumps(results, indent=2) + "\n")


if __name__ == "__main__":
    main()
