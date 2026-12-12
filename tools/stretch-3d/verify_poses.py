"""Check the decoded animation, including the intervals between exported keys."""

import sys
from pathlib import Path

import numpy as np
from scipy.spatial import cKDTree

from check import GLB
from cycle import COUNT
from measure import Clip
from sources import OUTPUT, disk_guard

SUPPORTS = {
    "hipflexor": ("L_Foot", "R_Calf"),
    "wgs": ("R_Hand", "L_Foot", "R_Foot"),
    "needle": ("R_Hand", "L_Calf", "R_Calf"),
    "ninety": ("Pelvis", "L_Calf", "R_Calf", "L_Foot", "R_Foot"),
    "catcow": ("L_Hand", "R_Hand", "L_Calf", "R_Calf"),
    "fold": ("L_Foot", "R_Foot"),
    "elephant": ("L_Hand", "R_Hand"),
    "plow": ("Head", "L_Hand", "R_Hand"),
    "shoulderir": ("L_Foot", "R_Foot"),
}


def check_pose(path, key):
    clip = Clip(path, key)
    times = np.linspace(0, 1, COUNT)
    errors = check_transition(clip, key, times, times / 2)
    errors.extend("return " + error for error in check_transition(clip, key, times, 1 - times / 2))
    return errors


def check_transition(clip, key, times, samples):
    (name,) = clip.parts
    transforms = np.stack([clip.transforms(t) for t in samples])
    world = transforms @ np.linalg.inv(clip.inv)
    joints = world[:, :, :3, 3]
    names = [clip.doc["nodes"][i]["name"].removeprefix("Bip01_") for i in clip.skin["joints"]]
    points = np.stack([clip.points(m, t)[name] for m, t in zip(transforms, samples)])
    x, y, z = clip.parts[name][0].T
    errors = []

    def joint(part):
        return joints[:, names.index(part)]

    def angle(a, b):
        cosine = (a * b).sum(1) / (np.linalg.norm(a, axis=1) * np.linalg.norm(b, axis=1))
        return np.degrees(np.arccos(np.clip(cosine, -1, 1)))

    def elbow(side):
        pivot = joint(side + "_Forearm")
        return angle(joint(side + "_UpperArm") - pivot, joint(side + "_Hand") - pivot)

    def require(condition, what):
        if not condition:
            errors.append(what)

    def support(label, mask, frames=slice(None), limit=0.006):
        gap = points[frames][:, mask, 1].min(axis=1).max()
        require(gap <= limit, f"{label} gap {gap * 1000:.1f} mm")

    floor = points[:, :, 1].min()
    require(np.isfinite(points).all() and floor >= 0, f"floor {floor * 1000:.2f} mm")
    for part in SUPPORTS[key]:
        travel = np.ptp(joint(part)[:, [0, 2]], axis=0).max()
        require(travel <= 0.005, f"{part} drift {travel * 1000:.1f} mm")
    for side, sign in (("L", 1), ("R", -1)):
        palm = (sign * x > 0.60) & (sign * x < 0.636) & (z > 0.068) & (z < 0.118)
        if side + "_Hand" in SUPPORTS[key]:
            support(side + " palm", palm)
        if key == "wgs" and side == "L":
            support("lead palm", palm, slice(1))
        if key in ("fold", "ninety"):
            support(side + " palm", palm, slice(-1, None))
        if key != "plow":
            support(side + " foot", (sign * x > 0) & (y < 0.14))
        if side + "_Calf" in SUPPORTS[key]:
            support(side + " knee", (sign * x > 0) & (abs(y - 0.498) < 0.065))
    pelvis = joint("Pelvis")
    if key == "hipflexor":
        require(np.ptp(pelvis[:, 0]) > 0.01, "no weight transfer to the front leg")
        require(joint("Pelvis")[-1, 2] - joint("Pelvis")[0, 2] > 0.06, "no lunge")
        hand = joint("R_Hand")
        knuckles = np.mean([joint(f"R_Finger{i}") for i in range(1, 5)], axis=0)
        arm = hand - joint("R_Forearm")
        palm = knuckles - hand
        bend = angle(arm, palm)[times >= 0.4].max()
        require(elbow("R")[-1] >= 165, "raised elbow stays bent")
        require(bend <= 12, f"raised wrist bends {bend:.1f} degrees")
    elif key == "wgs":
        require(pelvis[0, 0] - pelvis[:, 0].min() > 0.012, "no transfer to the supporting side")
        require(joint("L_Hand")[-1, 1] > joint("Head")[-1, 1] + 0.25, "arm not raised")
        require(elbow("L")[-1] >= 165 and elbow("R").min() >= 145, "twisting lunge elbows collapse")
        gaze = world[:, names.index("Head"), :3, 2]
        sight = angle(joint("L_Hand") - joint("Head"), gaze)
        require(sight[-1] < 28, "head does not follow the leading hand")
        require(abs(joint("L_Calf")[-1, 2] - joint("L_Foot")[-1, 2]) < 0.06, "front shin slants")
    elif key == "needle":
        require(pelvis[0, 2] - pelvis[:, 2].min() > 0.018, "hips do not shift back for the arm")
        require(joint("L_Hand")[-1, 0] < joint("R_Hand")[-1, 0], "hand not threaded")
        support("ear", y > 1.60, slice(-1, None))
        support("shoulder", (x > 0.12) & (x < 0.28) & (y > 1.32), slice(-1, None))
    elif key == "ninety":
        support("seat", (abs(x) < 0.17) & (y > 0.76) & (y < 1.02))
        progress = []
        for part in ("L_Hand", "R_Hand"):
            distance = np.linalg.norm(np.diff(joint(part), axis=0), axis=1).cumsum()
            progress.append(distance / max(distance[-1], 1e-6))
        require(np.max(abs(progress[0] - progress[1])) > 0.08, "hands reach in lockstep")
        for side in ("L", "R"):
            knee = joint(side + "_Calf")
            bend = angle(joint(side + "_Thigh") - knee, joint(side + "_Foot") - knee)
            require(np.max(abs(bend - 90)) < 12, f"{side} knee leaves the seated position")
        require(joint("Head")[0, 1] - joint("Head")[-1, 1] > 0.10, "missing forward lean")
    elif key == "catcow":
        require(np.ptp(pelvis[:, 2]) > 0.035, "hips stay fixed while the back moves")
        require(np.ptp(joint("Head")[:, 1]) > 0.15, "missing extension")
    elif key == "fold":
        require(pelvis[0, 2] - pelvis[:, 2].min() > 0.05, "hips do not counterbalance the fold")
        for side in ("L", "R"):
            wrist = joint(side + "_Hand")
            bend = angle(wrist - joint(side + "_Forearm"), joint(side + "_Finger2") - wrist)
            require(bend.max() < 90, f"{side} wrist bends {bend.max():.1f} degrees")
        require(joint("Head")[-1, 1] < joint("L_Calf")[-1, 1], "head above knee")
    elif key == "elephant":
        require(pelvis[0, 0] - pelvis[-1, 0] > 0.04, "weight does not follow the planted heel")
        for side, sign in (("L", 1), ("R", -1)):
            toes = points[:, (x * sign > 0) & (y < 0.025) & (z > 0.154)]
            planted = toes[:, :, 1].max(0) < 0.005
            require(
                planted.sum() >= 4 and np.ptp(toes[:, planted], axis=0).max() < 0.005, side + " toes slide"
            )
            heel = points[:, (x * sign > 0) & (y < 0.037) & (z < -0.018), 1].min(1)
            if side == "R":
                heel = heel[::-1]
            require(
                heel[0] < 0.006 and heel[-1] > 0.055 and np.min(np.diff(heel)) > -0.001, side + " heel motion"
            )
        for part in ("Foot", "Calf"):
            delta = joint("L_" + part)[:, 1] - joint("R_" + part)[:, 1]
            require(delta.max() > 0.035 and delta.min() < -0.035, f"{part} does not alternate")
    elif key == "plow":
        support("head", y > 1.60)
        for sign in (1, -1):
            side = "L" if sign > 0 else "R"
            knee = joint(side + "_Calf")
            flex = angle(knee - joint(side + "_Thigh"), joint(side + "_Foot") - knee)
            require(flex.max() > 20 and max(flex[0], flex[-1]) < 12, f"{side} knee misses the tuck")
            support("shoulder", (x * sign > 0.185) & (x * sign < 0.29) & (y > 1.28) & (y < 1.49))
        require(joint("L_Foot")[-1, 2] < joint("Head")[-1, 2], "feet not overhead")
    elif key == "shoulderir":
        require(np.ptp(pelvis[:, 0]) > 0.017, "body stays fixed during the reach")
        require(np.ptp(joint("R_Hand")[:, 2]) > 0.018, "free arm stays rigid")
        require(joint("L_Hand")[-1, 2] < joint("Pelvis")[-1, 2] - 0.12, "hand not behind back")
        shirt = points[-1, (abs(x) < 0.165) & (z < -0.061) & (y > 1.02) & (y < 1.52)]
        gap = cKDTree(shirt).query(points[-1, x > 0.605])[0].min()
        require(gap < 0.01, f"hand {gap * 1000:.1f} mm from shirt")
        wrist = joint("L_Hand")
        bend = angle(wrist - joint("L_Forearm"), joint("L_Finger2") - wrist)
        require(bend[-1] < 35 and wrist[-1, 1] > joint("L_Forearm")[-1, 1] + 0.06, "wrist takes the reach")
    change = np.linalg.norm(np.diff(joints[::2], n=2, axis=0), axis=2)
    require(change.max() < 0.06, f"abrupt joint motion {change.max() * 1000:.1f} mm")
    surface_change = np.linalg.norm(np.diff(points, n=2, axis=0), axis=2).max()
    require(surface_change < 0.030, f"abrupt surface motion {surface_change * 1000:.1f} mm")
    return errors


def verify(path):
    disk_guard()
    clips = GLB(path).doc["animations"]
    if sorted(c["name"] for c in clips) != sorted(SUPPORTS):
        raise ValueError("Expected the nine stretch clips")
    failed = False
    for key in SUPPORTS:
        errors = check_pose(path, key)
        print(key, ", ".join(errors) or "PASS", flush=True)
        failed |= bool(errors)
    return failed


if __name__ == "__main__":
    sys.exit(verify(Path(sys.argv[1]) if len(sys.argv) > 1 else OUTPUT / "man.glb"))
