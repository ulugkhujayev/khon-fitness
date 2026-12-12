import re

import numpy as np
from scipy.spatial.transform import Rotation

from geometry import smooth, unit

IDENTITY = np.eye(3)


def turn(axis, degrees):
    return Rotation.from_rotvec(np.asarray(axis) * np.deg2rad(degrees)).as_matrix()


def frame(axis, roll):
    y = unit(axis)
    x = unit(roll - np.dot(roll, y) * y)
    return np.stack([x, y, np.cross(x, y)], axis=1)


def aim(old, new, old_ref, new_ref):
    return frame(new, np.asarray(new_ref)) @ frame(old, np.asarray(old_ref)).T


def two_bones(a, target, pole, l1, l2, softness=0):
    path = target - a
    direction = unit(path)
    length = np.clip(np.linalg.norm(path), abs(l1 - l2) + 1e-6, l1 + l2 - 0.00008)
    if softness:
        start = l1 + l2 - softness
        if length > start:
            length = start + softness * (1 - np.exp(-(np.linalg.norm(path) - start) / softness))
            length = min(length, l1 + l2 - 0.00008)
    toward = pole - a
    normal = unit(toward - np.dot(toward, direction) * direction)
    along = (l1 * l1 - l2 * l2 + length * length) / (2 * length)
    return a + direction * along + normal * np.sqrt(max(0, l1 * l1 - along * along)), a + length * direction


class Rig:
    def __init__(self, bones, floor):
        segments = {
            "Pelvis": "root",
            "Spine": "spine05",
            "Spine1": "spine03",
            "Spine2": "spine01",
            "Neck": "neck01",
            "Head": "head",
            "Clavicle": "clavicle",
            "UpperArm": "upperarm01",
            "Forearm": "lowerarm01",
            "Hand": "wrist",
            "Thigh": "upperleg01",
            "Calf": "lowerleg01",
            "Foot": "foot",
            "Toe0": "toe2-1",
        }

        def motion_name(name):
            short = name.removeprefix("Bip01_")
            m = re.fullmatch(r"([LR])_(.+)", short)
            if not m:
                return segments.get(short, short)
            side, part = m.groups()
            digit = re.fullmatch(r"Finger([0-4])([12]?)", part)
            if digit:
                number, segment = digit.groups()
                return f"finger{int(number) + 1}-{int(segment or 0) + 1}.{side}"
            return segments[part] + "." + side

        def depth(i):
            parent = bones[i]["parent"]
            return 0 if parent < 0 else 1 + depth(parent)

        order = sorted(range(len(bones)), key=depth)
        self.original = [bones[i]["name"] for i in order]
        self.names = [motion_name(name) for name in self.original]
        self.index = {name: i for i, name in enumerate(self.names)}
        self.remap = np.argsort(order)
        self.parent = np.array([self.remap[bones[i]["parent"]] if depth(i) else -1 for i in order])
        self.rest = np.array([bones[i]["position"] for i in order]) * 0.01
        self.rest[:, 1] -= floor
        for side in ("L", "R"):
            self.parent[self.index["upperleg01." + side]] = self.index["root"]
            self.parent[self.index["clavicle." + side]] = self.index["spine01"]
        self.delta = self.rest - self.rest[np.maximum(self.parent, 0)]
        self.delta[0] = self.rest[0]

    def ref(self, name):
        return self.rest[self.index[name]]

    def pose(self, t, heights, returning):
        reach = smooth(0, 1, t)
        arc = 4 * reach * (1 - reach)
        settle = np.sin(np.pi * t) * (-1 if returning else 1)
        ease = reach + arc * (0.035 if returning else 0.112)
        lift = reach - arc * (0.106 if returning else 0.018)
        brace = reach + arc * (0.143 if returning else 0.186)
        legheight, ankle_back, ankle_front = heights
        idx = self.index
        ref = self.ref
        global_r = np.repeat(IDENTITY[None], len(self.names), axis=0)
        global_p = np.zeros_like(self.rest)
        authored = {}

        def place():
            for k, name in enumerate(self.names):
                par = self.parent[k]
                global_r[k] = authored.get(name, global_r[par] if par >= 0 else IDENTITY)
                global_p[k] = global_p[par] + global_r[par] @ self.delta[k] if par >= 0 else root

        knee = np.array([-0.121, legheight, -0.080])
        direction = unit(np.array([0.006 + 0.031 * ease + 0.021 * arc, 1.0, 0.05 + 0.32 * ease]))
        upper_len = np.linalg.norm(ref("lowerleg01.R") - ref("upperleg01.R"))
        hip = knee + direction * upper_len
        root = hip - (ref("upperleg01.R") - ref("root"))
        roll = -2.8 * reach - (0.4 if returning else 2.4) * arc
        lean = 3.25 * arc + 1.45 * settle
        twist = arc * (-2 if returning else 4.5)
        for name, level in (("spine05", 0.35), ("spine03", 0.68), ("spine01", 1.0)):
            bend = -2 - 2 * reach + lean * level
            authored[name] = (
                turn([0, 0, 1], level * roll) @ turn([1, 0, 0], bend) @ turn([0, 1, 0], level * twist)
            )
        gaze = reach + 0.084 * arc + 0.062 * settle
        authored["neck01"] = turn([0, 1, 0], -6 * gaze) @ turn([1, 0, 0], 2 - 7 * gaze + 0.62 * lean)
        authored["head"] = turn([0, 1, 0], 3 - 13 * gaze - 8 * arc) @ turn([1, 0, 0], 7 - 16 * gaze + lean)
        chest = authored["spine01"]
        authored["clavicle.R"] = chest @ turn([0, 0, 1], -15 * lift + 3.8 * arc)
        authored["clavicle.L"] = chest @ turn([0, 0, 1], -3 * brace - 3 * arc)
        place()

        def limbs(side, upper, lower, end, elbow, wrist, hinge=None):
            up, lo, tip = [s + "." + side for s in [upper + "01", lower + "01", end]]
            old_u = ref(lo) - ref(up)
            old_l = ref(tip) - ref(lo)
            new_u = elbow - global_p[idx[up]]
            new_l = wrist - elbow
            if hinge is None:
                old_ref = new_ref = np.array([1.0, 0, 0])
            else:
                old_ref = unit(np.cross(old_u, old_l))
                new_ref = hinge
            authored[up] = aim(old_u, new_u, old_ref, new_ref)
            authored[lo] = aim(old_l, new_l, old_ref, new_ref)

        for side in ["R", "L"]:
            h = global_p[idx["upperleg01." + side]]
            u = ref("lowerleg01." + side) - ref("upperleg01." + side)
            shin = ref("foot." + side) - ref("lowerleg01." + side)
            if side == "R":
                drop = ankle_back - legheight
                ankle = knee + [0, drop, -np.sqrt(max(0.001, np.dot(shin, shin) - drop * drop))]
                joint = knee
                rot = turn([1, 0, 0], 148.0)
            else:
                ankle = np.array([0.150, ankle_front, 0.410])
                joint, ankle = two_bones(
                    h, ankle, np.array([0.24, 0.48, 1.2]), np.linalg.norm(u), np.linalg.norm(shin)
                )
                rot = turn([0, 1, 0], -5)
            limbs(side, "upperleg", "lowerleg", "foot", joint, ankle)
            authored["foot." + side] = rot
        place()

        for side, sign in [("R", -1), ("L", 1)]:
            s = global_p[idx["upperarm01." + side]]
            up = ref("lowerarm01." + side) - ref("upperarm01." + side)
            lo = ref("wrist." + side) - ref("lowerarm01." + side)
            length = np.linalg.norm(up) + np.linalg.norm(lo)
            waist = global_p[idx["spine05"]] + [sign * 0.181, 0.095, 0.011]
            if side == "R":
                a = (
                    np.array([sign * 0.552, -0.016, 0.374])
                    if returning
                    else np.array([sign * 0.61, 0.035, 0.276])
                )
                b = (
                    np.array([sign * 0.293, 0.604, 0.276])
                    if returning
                    else np.array([sign * 0.36, 0.642, 0.146])
                )
                finish = s + unit(np.array([-0.105, 1, -0.15])) * (length + 0.055)
                k = lift
                wrist = (
                    (1 - k) ** 3 * waist
                    + 3 * (1 - k) ** 2 * k * (s + a)
                    + 3 * (1 - k) * k * k * (s + b)
                    + k**3 * finish
                )
                wrist += settle * reach * np.array([-0.049, 0.008, 0.036])
                pole = s + np.array(
                    [-0.51 + 0.35 * lift, -0.15 + 0.31 * lift - 0.18 * arc, -0.39 + 0.18 * lift]
                )
                digits = unit(
                    (1 - lift) * np.array([0.43, -0.155, 0.91]) + lift * np.array([0.035, 0.999, 0.012])
                )
                palm = unit((1 - lift) * np.array([0.94, 0.18, -0.34]) + lift * np.array([0.46, 0.01, 0.89]))
            else:
                kneetop = global_p[idx["lowerleg01.L"]] + [0.018, 0.071, -0.104]
                wrist = (
                    (1 - brace) * waist
                    + brace * kneetop
                    + [0.066 * np.sin(np.pi * brace), 0.058 * np.sin(np.pi * brace), 0]
                )
                pole = s + np.array([0.50 - 0.17 * ease, -0.17, -0.39 + 0.09 * ease])
                hip_digits = [-0.43, -0.155, 0.91]
                digits = unit((1 - ease) * np.array(hip_digits) + ease * np.array([-0.15, -0.22, 0.97]))
                palm = unit(
                    (1 - ease) * np.array([-0.94, 0.18, -0.34]) + ease * np.array([-0.17, -0.97, -0.12])
                )
                wrist[1] += 0.053 * brace + 0.037 * np.sin(np.pi * brace)
            joint, wrist = two_bones(s, wrist, pole, np.linalg.norm(up), np.linalg.norm(lo), 0.032)
            if side == "R":
                follow = 0.84 * smooth(0.04, 0.34, lift)
                digits = unit((1 - follow) * digits + follow * unit(wrist - joint))
            hinge = unit(np.cross(joint - s, wrist - joint))
            limbs(side, "upperarm", "lowerarm", "wrist", joint, wrist, hinge)
            knuckles = [ref("finger%d-1.%s" % (i, side)) for i in range(2, 6)]
            digit_axis = unit(np.mean(knuckles, axis=0) - ref("wrist." + side))
            palm_axis = unit(np.cross(digit_axis, knuckles[0] - knuckles[3]))
            if palm_axis[0] * sign > 0:
                palm_axis = -palm_axis
            hand_rot = aim(digit_axis, digits, palm_axis, palm)
            authored["wrist." + side] = hand_rot
            thumb_axis = ref("finger1-3." + side) - ref("finger1-1." + side)
            across = -unit(np.cross(digits, palm)) * sign
            toward = unit(0.68 * digits + 0.57 * across + 0.25 * palm + np.array([0, 0.08, 0]))
            thumb_rot = aim(thumb_axis, toward, palm_axis, palm)
            authored["finger1-1." + side] = (
                Rotation.from_rotvec(
                    0.56 * Rotation.from_matrix(thumb_rot @ hand_rot.T).as_rotvec()
                ).as_matrix()
                @ hand_rot
            )
            for i in range(2, 6):
                digit = ref(f"finger{i}-3.{side}") - ref(f"finger{i}-1.{side}")
                curl = 0.38 - 0.22 * smooth(0.03, 0.32, lift) if side == "R" else 0.38 + 0.23 * ease
                relax = np.sin(np.pi * (lift if side == "R" else brace))
                curl += (i - 3) * 0.039 * relax
                if side == "R":
                    curl += (i - 4) * 0.037 * lift
                wanted = unit(digits + curl * palm)
                first = aim(digit, wanted, palm_axis, palm)
                authored[f"finger{i}-1.{side}"] = first
                hinge = unit(np.cross(digits, palm))
                bend = (0.12 + 0.056 * (i - 2)) * relax
                if side == "R":
                    bend += (0.026 + 0.024 * (i - 2)) * lift
                for segment, factor in ((2, 1.0), (3, 1.52)):
                    authored[f"finger{i}-{segment}.{side}"] = (
                        Rotation.from_rotvec(hinge * bend * factor).as_matrix() @ first
                    )
        place()
        local = np.empty_like(global_r)
        for k, par in enumerate(self.parent):
            local[k] = global_r[par].T @ global_r[k] if par >= 0 else global_r[k]
        transforms = np.tile(np.eye(4), (len(self.names), 1, 1))
        transforms[:, :3, :3] = global_r
        transforms[:, :3, 3] = global_p - np.einsum("nij,nj->ni", global_r, self.rest)
        return root, Rotation.from_matrix(local).as_quat(), transforms


def skinned(points, joints, weights, transforms):
    p = np.column_stack([points, np.ones(len(points))])
    return np.einsum("ni,nijk,nk->nj", weights, transforms[joints, :, :][:, :, :3, :], p)
