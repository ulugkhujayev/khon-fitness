"""Solve the nine stretches and export the offline training model."""

import argparse
import json
import subprocess
import tempfile
from pathlib import Path

import numpy as np
from scipy.spatial.transform import Rotation

from cycle import COUNT, PEAK, progress
from finish import finish
from geometry import smooth, subdivide
from portrait import portrait
from rig import Rig
from sources import HERE, OUTPUT, WORK, disk_guard
from stretch_motion import KEYS, pose
from visibility import bake


def gaze(rig, key, transforms, k, returning):
    if key == "wgs":

        def position(name):
            return transforms[rig.index[name], :3] @ np.r_[rig.ref(name), 1]

        palm = position("finger2-1.L")
        eyes = (position("LEye") + position("REye")) / 2
        direction = transforms[rig.index["head"], :3, :3].T @ (palm - eyes)
        angles = np.arctan2(direction[:2], direction[2])
        yaw, elevation = np.array([11, 7]) * np.tanh(angles / 0.24)
    else:
        rest, reach, turn = {
            "hipflexor": ((0, -5), (-3, 2), (-5, 1)),
            "needle": ((3, -5), (-5, -3), (-5, -3)),
            "ninety": ((-2, -5), (2, -6), (3, -2)),
            "catcow": ((0, -3), (0, 1), (0, 2)),
            "fold": ((0, -2), (0, -3), (0, -6)),
            "elephant": ((-3, -6), (3, -6), (0, 0)),
            "plow": ((0, 0), (0, -5), (0, -2)),
            "shoulderir": ((0, -1), (4, -3), (5, -3)),
        }[key]
        glance = smooth(0.035, 0.72, k)
        shift = 4 * k * (1 - k)
        yaw, elevation = (
            (1 - glance) * np.array(rest)
            + glance * np.array(reach)
            + shift * np.array(turn) * (0.36 if returning else 1)
        )
    focus = 1.5 if key in ("wgs", "ninety", "needle") else 0.65
    return Rotation.from_euler(
        "YX", [[yaw - focus, -elevation], [yaw + focus, -elevation]], degrees=True
    ).as_quat()


def animate(rig, key, head):
    roots, quats = [], []
    head_offset = []
    skull = rig.index["head"]
    neck = rig.index["neck01"]
    rig.posed_delta = rig.delta
    for frame in range(COUNT):
        t = progress(frame)
        returning = frame > PEAK
        k = smooth(0, 1, t)
        if key == "hipflexor":
            root, q, transforms = rig.pose(t, [0.075, 0.054, 0.104], returning)
        else:
            offsets = {"footL": 0.031, "footR": 0.031, "handL": 0.008, "handR": 0.008}
            if key == "wgs":
                offsets["footR"] = -0.007
            if key in ("needle", "catcow"):
                offsets.update(footL=-0.017, footR=-0.017)
            if key == "needle":
                offsets["handL"] += 0.044 * np.sin(np.pi * min(k / 0.61, 1)) ** 2 - 0.015 * k
            root, q, transforms = pose(rig, key, t, offsets, returning)
        if key == "plow":
            root[2] -= 0.198
        if key in ("needle", "plow"):
            height = (head @ transforms[skull, 1, :3]).min() + transforms[skull, 1, 3]
            shift = 0.0016 - height
            if key == "needle":
                shift = max(shift, shift * smooth(0.66, 0.93, t))
            head_offset.append(rig.delta[skull] + shift * transforms[neck, 1, :3])
        q[[rig.index["LEye"], rig.index["REye"]]] = gaze(rig, key, transforms, k, returning)
        roots.append(root)
        if quats:
            q[(quats[-1] * q).sum(1) < 0] *= -1
        quats.append(q)
    motion = {(0, "translation"): np.array(roots)}
    if head_offset:
        motion[skull, "translation"] = np.array(head_offset)
    for i in np.flatnonzero(np.any(rig.posed_delta != rig.delta, axis=1)):
        motion[int(i), "translation"] = np.tile(rig.posed_delta[i], (COUNT, 1))
    for i, values in enumerate(np.swapaxes(quats, 0, 1)):
        if abs(values[:, :3]).max() > 1e-7:
            motion[i, "rotation"] = values
    return motion


def solve():
    source = HERE / "rocketbox"
    WORK.mkdir(exist_ok=True, parents=True)
    with tempfile.NamedTemporaryFile(dir=WORK) as data:
        subprocess.run(["node", HERE / "extract.mjs", source / "Sports_Male_01.fbx", data.name], check=True)
        model = json.loads(Path(data.name).read_text())
    geo = model["geometry"]
    matrix = np.array(model["transform"]).reshape(4, 4).T

    def vectors(name, width):
        return np.array(geo[name]).reshape(-1, width)

    p = vectors("position", 3) @ matrix[:3, :3].T * 0.01
    floor = p[:, 1].min()
    p[:, 1] -= floor
    rig = Rig(model["skeleton"], floor)
    j = rig.remap[vectors("skinIndex", 4)]
    w = vectors("skinWeight", 4)
    w /= w.sum(1)[:, None]
    hands = subdivide(p, j, w, vectors("uv", 2))
    head = portrait(model, p, j, w, rig)
    motions = {key: animate(rig, key, head.positions) for key in ("hipflexor", *KEYS)}
    return hands, rig, motions, head


def build(folder):
    disk_guard()
    folder.mkdir(parents=True, exist_ok=True)
    finish(*solve(), folder)
    bake(folder / "man.glb")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=OUTPUT)
    args = parser.parse_args()
    build(args.output)
