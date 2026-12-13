"""Contact targets in metres and rotations in the standing rig's world axes."""

import numpy as np
from scipy.interpolate import CubicSpline
from scipy.spatial.transform import Rotation

from geometry import smooth, unit
from rig import IDENTITY, aim, turn, two_bones

X, Y, Z = np.eye(3)
KEYS = ("wgs", "needle", "ninety", "catcow", "fold", "elephant", "plow", "shoulderir")


PHASES = [0, 0.18, 0.36, 0.55, 0.78, 1.0]
LUNGE_RISE = CubicSpline(PHASES, [3.75, 8.1, 12.54, 14.72, 13.0, 7.35], bc_type="natural")
LUNGE_PATH = CubicSpline(
    PHASES,
    [
        [-0.51, -0.78, 0.30],
        [-0.27, -0.74, 0.60],
        [0.36, -0.42, 0.83],
        [0.78, 0.12, 0.55],
        [0.52, 0.82, 0.17],
        [0.055, 1, 0.03],
    ],
    bc_type="natural",
)
LUNGE_REACH = CubicSpline(PHASES, [0.326, 0.372, 0.474, 0.525, 0.557, 0.577], bc_type="natural")
LUNGE_GAZE = CubicSpline(
    PHASES,
    [
        [-0.19, -0.95, 0.31],
        [0.01, -0.92, 0.48],
        [0.59, -0.44, 0.81],
        [0.91, 0.14, 0.50],
        [0.62, 0.82, 0.02],
        [0.22, 0.96, -0.13],
    ],
    bc_type="natural",
)


def mix(a, b, t):
    return (1 - t) * np.asarray(a) + t * np.asarray(b)


def segment(start, length, height, heading):
    dy = np.clip(height - start[1], -length * 0.9999, length * 0.9999)
    return start + Y * dy + unit(np.array([heading[0], 0, heading[1]])) * np.sqrt(length**2 - dy**2)


def posture(key, k, returning, follow):
    arc = 4 * k * (1 - k)
    if key == "fold":
        hip = [0.0, 0.896 - 0.016 * k - 0.024 * arc, -0.025 * k - 0.066 * arc]
        if returning:
            pitch = [
                133 * k - 10 * arc,
                146 * k - 2 * arc,
                155 * k + 7 * arc,
                164 * k + 19 * arc,
                178 * k + 31 * arc,
            ]
        else:
            pitch = [133 * k + 8 * arc, 146 * k, 155 * k - 6 * arc, 164 * k - 4 * arc, 178 * k + 4 * arc]
        pitch[-2] -= 2.6 * follow
        pitch[-1] -= 4.6 * follow
        return hip, pitch, 0
    if key == "elephant":
        side = 2 * k - 1
        load = side + 0.28 * follow
        hip = [-0.029 * load, 0.874 + 0.008 * arc, -0.33 + (-0.012 if returning else 0.008) * arc]
        nod = -follow
        return hip, [127.6, 128.8, 111 + 2 * arc, 94 + 5 * nod, 80 + 10 * nod], -1.9 * load
    if key == "shoulderir":
        shift = -0.023 * k + (0.006 if returning else -0.017) * arc
        hip = [shift, 0.896 - 0.004 * arc, -0.008 * arc]
        reach = 2.85 * arc + 1.65 * follow
        return hip, [0, 1.1 * arc, -2 + reach, 2 + 2 * k + reach, 4 + 5 * k + 1.9 * reach], -3 * k + 4 * arc
    if key == "plow":
        roll = smooth(0.17, 0.965, k)
        spread = 4 * roll * (1 - roll)
        roll += spread * np.array(
            [0.036, -0.021, -0.051, 0, 0] if returning else [0.105, 0.005, -0.113, 0, 0]
        )
        return (
            [0.0, 0.15, 0.0],
            mix([-90, -90, -102, -72, -90], [-193, -171, -135, -77, -90], roll),
            0,
        )
    if key == "wgs":
        return (
            [-0.012 * k + (-0.009 if returning else -0.022) * arc, 0.416 - 0.003 * arc, 0.072 - 0.008 * arc],
            mix([91, 92, 92, 64, 46], [73, 62, 50, 30, 8], k),
            mix(-22, 76, k) + (2.3 if returning else 6.4) * arc,
        )
    if key == "needle":
        return (
            [0.0, 0.490, -0.20],
            mix([89, 85, 72, 36, 8], [107, 125, 128, 144, 95], k) + (2 if returning else -2) * arc,
            -65 * k + (-4 if returning else 2.5) * arc,
        )
    if key == "ninety":
        pitch = mix([6, 5, 4, 5, 7], [39, 41, 39, 32, 28], k)
        pitch += arc * np.array([0, -1.5, -2, 1, 5] if returning else [0, 1, 2, 6, 12])
        pitch[-2] += 1.6 * follow
        pitch[-1] += 3.6 * follow
        return [0.0, 0.119, -0.12], pitch, (1.2 if returning else 5.3) * arc
    wave = k + (0.65 * arc * (1 if returning else -1) - 0.35 * follow) * np.array(
        [-0.142, -0.071, 0.026, 0.087, 0.123]
    )
    return [0.0, 0.482, -0.20], mix([68, 92, 110, 117, 127], [96, 84, 49, 22, 5], wave), 0


def pose(rig, key, t, offset, returning):
    k = smooth(0, 1, t)
    arc = 4 * k * (1 - k)
    follow = np.sin(np.pi * t) * (-1 if returning else 1)
    hip, pitches, twist = posture(key, k, returning, follow)
    if key == "wgs":
        rise = LUNGE_RISE(k) + (0.78 if returning else 1.58) * arc
        pitches = pitches - rise * np.array([0.78, 1, 1, 0.45, 0])
    if key == "needle":
        pitches = pitches + 18.5 * k * np.array([0.7, 1, 1, 0, 0])
        twist -= 0.63 * k
    hip = np.asarray(hip)
    hip[1] += offset.get("seat", 0)
    if key in ("needle", "catcow"):
        if key == "needle":
            transfer = np.array([-0.0155 * arc - 0.0075 * follow, 0, -0.034 * arc + 0.01 * follow])
        else:
            transfer = np.array([0, 0, 0.046 * (k - 0.5) + (0.025 if returning else -0.025) * arc])
        length = np.linalg.norm(rig.ref("lowerleg01.L") - rig.ref("upperleg01.L"))
        transfer[1] = np.sqrt(length * length - transfer @ transfer) - length
        hip += transfer
    authored = {}
    rotation = np.empty((len(rig.names), 3, 3))
    position = np.empty_like(rig.rest)
    ref = rig.ref

    delta = rig.delta.copy()
    spread = {
        "needle": 0.016,
        "wgs": 0.041,
        "plow": 0.026,
        "catcow": 0.026,
        "fold": 0.013,
        "shoulderir": 0.016,
    }.get(key, 0)
    for side, sign in (("L", 1), ("R", -1)):
        delta[rig.index["clavicle." + side], 0] += sign * spread
    rig.posed_delta = delta

    def place():
        for i, name in enumerate(rig.names):
            parent = rig.parent[i]
            rotation[i] = authored.get(name, rotation[parent] if parent >= 0 else IDENTITY)
            position[i] = root if parent < 0 else position[parent] + rotation[parent] @ delta[i]

    pelvis_pitch = pitches[0] - (8 if key == "ninety" else 12)
    if key in ("fold", "shoulderir", "plow"):
        pelvis_pitch = pitches[0]
    if key in ("fold", "elephant"):
        pelvis_pitch = pitches[0] * (0.79 if key == "elephant" else 0.76)
    authored["root"] = turn(X, pelvis_pitch)
    root = hip - authored["root"] @ (ref("upperleg01.L") - X * ref("upperleg01.L")[0] - ref("root"))
    for bone, pitch, fraction in zip(
        ("spine05", "spine03", "spine01", "neck01", "head"),
        pitches,
        (0.12, 0.44, 1, 1.13, 1.27),
        strict=True,
    ):
        authored[bone] = turn(X, pitch) @ turn(Y, twist * fraction)
        if key == "needle":
            authored[bone] = turn(Y, 19 * k) @ authored[bone]
    if key in ("shoulderir", "ninety", "elephant"):
        lean = {"shoulderir": 2.6 * k + 0.8 * arc, "ninety": -2.5 * arc, "elephant": -1.6 * (2 * k - 1)}[key]
        for name, factor in (("spine03", 0.62), ("spine01", 1), ("neck01", 0.62), ("head", 0.32)):
            authored[name] = turn(Z, lean * factor) @ authored[name]
    if key == "shoulderir":
        look = smooth(0.06, 0.915, k) + 0.28 * follow
        authored["clavicle.L"] = authored["spine01"] @ turn(Z, -(4.4 if returning else 8.1) * arc)
        authored["neck01"] = turn(Y, 5 * look) @ authored["neck01"]
        authored["head"] = turn(Y, 12 * look) @ authored["head"]
    if key in ("plow", "elephant"):
        drop = 22 * k if key == "plow" else 26
        for side, sign in (("L", 1), ("R", -1)):
            authored["clavicle." + side] = turn(Z, -sign * drop) @ authored["spine01"]
    if key == "wgs":
        chest = authored["spine01"]
        forward = chest @ Z
        gaze = unit(LUNGE_GAZE(k + 0.038 * arc + 0.026 * follow))
        axis = unit(np.cross(forward, gaze))
        angle = np.arccos(np.clip(forward @ gaze, -1, 1))
        authored["head"] = Rotation.from_rotvec(axis * min(angle, np.deg2rad(82))).as_matrix() @ chest
        authored["clavicle.L"] = chest @ turn(Z, 10.5 * smooth(0.16, 1, k) - 3.7 * arc)
    if key == "needle":
        look = k + (0.058 if returning else -0.077) * arc
        authored["head"] = aim(
            Z,
            unit(mix([0, -0.92, 0.54], [-0.42, 0.04, 0.91], look)),
            Y,
            unit(mix([0, 0.54, 0.92], [0.85, 0.310, 0.47], look)),
        )
    if key in ("needle", "wgs"):
        chest = Rotation.from_matrix(authored["spine01"])
        bend = (chest.inv() * Rotation.from_matrix(authored["head"])).as_rotvec()
        reach = 1 - 0.15 * k if key == "needle" else 1.0
        authored["head"] = (chest * Rotation.from_rotvec(reach * bend)).as_matrix()
        authored["neck01"] = (
            chest * Rotation.from_rotvec((0.554 if key == "needle" else 0.48) * reach * bend)
        ).as_matrix()
    place()

    if key == "plow":
        roll_height = smooth(0.17, 0.965, k)
        neck = position[rig.index["neck01"]]
        root += np.array([0, 0.082 - 0.003 * roll_height, -0.233]) - neck
        place()

    def point(name):
        return position[rig.index[name]]

    def limb(side, upper, lower, end, middle, tip, leg=False):
        a, b, c = [name + "." + side for name in (upper + "01", lower + "01", end)]
        old1, old2 = ref(b) - ref(a), ref(c) - ref(b)
        new1, new2 = middle - point(a), tip - middle
        old_axis = X if leg else unit(np.cross(old1, old2))
        new_axis = unit(np.cross(new1, new2))
        authored[a] = aim(old1, new1, old_axis, new_axis)
        authored[b] = aim(old2, new2, old_axis, new_axis)
        return new_axis

    for side, sign in [("L", 1), ("R", -1)]:
        h = point("upperleg01." + side)
        l1 = np.linalg.norm(ref("lowerleg01." + side) - ref("upperleg01." + side))
        l2 = np.linalg.norm(ref("foot." + side) - ref("lowerleg01." + side))
        floor = offset.get("foot" + side, 0)
        if key in ("fold", "elephant", "shoulderir"):
            step = 0.0
            if key == "elephant":
                step = smooth(0.43, 1, t if sign > 0 else 1 - t)
            ankle = np.array(
                [
                    sign * (0.136 if key != "elephant" else 0.126),
                    0.073 + floor + 0.073 * step,
                    (-0.33 if key == "elephant" else -0.019) + 0.095 * step - 0.005 * np.sin(np.pi * step),
                ]
            )
            knee, ankle = two_bones(h, ankle, h + [sign * 0.043, 0, 1], l1, l2)
            foot = turn(X, 40 * step)
            if step:
                authored["toe2-1." + side] = turn(X, 9 * step)
        elif key == "plow":
            tuck = arc * (1 - smooth(0.44, 0.94, k))
            bend = 4 + (19.5 if returning else 11.2) * tuck - 1.25 * follow * k
            swing = mix(-85.0, -306.8, k) - (2.8 if returning else 0.0) * arc
            knee = h + turn(X, swing - bend) @ (-Y * l1)
            ankle = knee + turn(X, swing + bend) @ (-Y * l2)
            extend = 0.74 * bend - 2.96 + 8 * arc
            foot = turn(X, mix(-87, -293, k) + extend)
            authored["toe2-1." + side] = turn(X, mix(-87, -348, k) + extend)
        elif key == "ninety":
            yaw = 15 if sign > 0 else -97
            out = np.radians(yaw)
            knee = segment(h, l1, 0.071, [np.sin(out), np.cos(out)])
            ankle = segment(knee, l2, 0.054, [-np.cos(out), np.sin(out)])
            foot = turn(Y, yaw) @ turn(Z, -90) @ turn(X, 13 if sign > 0 else 40)
        elif key == "wgs":
            ankle = np.array(
                [
                    0.320 if sign == 1 else -0.136,
                    0.073 + floor if sign == 1 else 0.186 + floor,
                    0.410 if sign == 1 else -0.686,
                ]
            )
            knee, ankle = two_bones(h, ankle, h + [sign * (0.57 if sign == 1 else 0.02), 0.12, 0.90], l1, l2)
            foot = turn(Y, sign * 4) @ turn(X, 0 if sign == 1 else 62)
            if sign < 0:
                authored["toe2-1.R"] = turn(X, 8)
        else:
            knee = h - transfer - Y * l1
            ankle = segment(knee, l2, 0.071 + floor, [sign * 0.08, -1])
            foot = turn(Y, sign * 5) @ turn(X, 149)
        limb(side, "upperleg", "lowerleg", "foot", knee, ankle, True)
        authored["foot." + side] = foot
    place()
    for side, sign in [("L", 1), ("R", -1)]:
        shoulder = point("upperarm01." + side)
        base = np.array([sign * 0.211, 0.030 + offset.get("hand" + side, 0), 0.330])
        digits, palm = unit([sign * 0.10, 0, 1]), -Y
        pole = shoulder + np.array([sign * 0.18, -0.05, -0.6])
        relaxed = 0.0
        if key in ("fold", "shoulderir"):
            base = shoulder + [sign * 0.037, -0.548, 0.054]
            relaxed = 1.0 - smooth(0.08, 0.62, k) if key == "fold" or sign > 0 else 1.0
            digits, palm = -Y, -sign * X
            if key == "fold":
                down = smooth(0.28, 1, k)
                trail = (0.025 if returning else -0.048) * arc
                base += [sign * 0.014 * arc, (0.031 if returning else 0.009) * arc, trail]
                base = mix(
                    base, [sign * 0.238, 0.027 + max(-0.024, offset.get("hand" + side, 0)), 0.282], down
                )
                bend = np.pi / 2 * smooth(0.34, 0.952, t) + 1.9 * trail
                roll = np.pi / 2 * smooth(0.27, 0.823, t)
                digits = -Y * np.cos(bend) + Z * np.sin(bend)
                palm = -sign * X * np.cos(roll) - (Y * np.sin(bend) + Z * np.cos(bend)) * np.sin(roll)
            elif sign == 1:
                sweep = smooth(0, 0.84, t - (0.014 if returning else 0.05) * arc)
                reach_up = smooth(0.418, 0.987, t)
                base = mix(base, [0.097, 1.046, -0.145], sweep)
                base += np.sin(np.pi * sweep) * np.array([0.079, -0.005, -0.107])
                base += reach_up * np.array([-0.054, 0.213, 0.006])
                if returning:
                    base += np.sin(np.pi * sweep) * np.array([0.026, -0.014, -0.026])
                pole = shoulder + [0.15 + 0.073 * arc, -0.52, -0.201]
            else:
                counter = -follow
                base += [-0.006 * arc, 0.005 * arc, 0.043 * counter + 0.029 * k]
                digits = unit(-Y + 0.125 * counter * Z)
                relaxed = 0.85 + 0.15 * counter
        elif key == "elephant":
            base = np.array([sign * 0.224, 0.034 + offset.get("hand" + side, 0), 0.223])
        elif key == "plow":
            base = np.array([sign * 0.276, 0.034, 0.376])
            pole = shoulder + [sign * 0.15, 0.0, 0.48]
            digits = unit([sign * 0.08, -0.06, 1])
        elif key == "wgs":
            base[0] = -0.199
            base[2] = 0.548
            digits = unit([-0.31, 0.0, 1.0])
            if sign == 1:
                sweep = k - 0.0305 * arc + 0.0375 * k * follow
                line = unit(LUNGE_PATH(sweep))
                base = shoulder + line * (LUNGE_REACH(sweep) - (0.022 if returning else 0.0) * arc)
                base[1] -= 0.092 * (1 - smooth(0.056, 0.399, t))
                pole = shoulder + unit(mix([-0.16, -0.68, -0.78], [0.08, -0.17, -1], k)) * 0.45
                digits = unit(mix([-0.38, 0.01, 1.0], [0.07, 1, 0.01], k))
                palm = unit(mix(-Y, Z, k) + 0.25 * np.sin(np.pi * k) * X)
        elif key == "needle":
            if sign == 1:
                slide = k + (-0.026 if returning else 0.062) * arc
                base = mix(base, [-0.395, 0.035 + offset.get("handL", 0), 0.259], slide)
                base[2] -= (0.142 if returning else 0.164) * np.sin(np.pi * slide)
                digits = unit(mix(digits, [-1, 0, -0.04], smooth(0.019, 0.694, t)))
                roll = np.pi * smooth(0.072, 0.573, t)
                palm = -Y * np.cos(roll) - unit(np.cross(Y, digits)) * np.sin(roll)
                pole = shoulder + [0.07, 0.221, -0.475]
            else:
                base[2] = 0.424
                pole = shoulder + [-0.49, -0.09, -0.39 + 0.48 * k]
        elif key == "ninety":
            reach = smooth(0.005, 0.972, t)
            lead = (0.039 + 0.071 * sign) if returning else (0.067 - 0.088 * sign)
            reach += 4 * reach * (1 - reach) * lead
            home = [0.186, 0.2315, 0.071] if sign > 0 else [-0.272, 0.2065, -0.118]
            base = mix(home, [sign * 0.359, 0.030, 0.235], reach)
            base += np.sin(np.pi * reach) * np.array([sign * 0.058, 0.058, 0.050])
            if returning:
                base += np.sin(np.pi * reach) * np.array([sign * 0.041, 0.026, 0.009])
            pole = shoulder + [sign * 0.38, -0.076, -0.47]
            near = [0.025, -0.24, 1] if sign > 0 else [-0.42, -0.24, 0.94]
            digits = unit(mix(near, [sign * 0.16, 0, 1], reach))
            relaxed = 0.46 * np.sin(np.pi * reach)
        s = "upperarm01." + side
        e = "lowerarm01." + side
        w = "wrist." + side
        middle, tip = two_bones(
            shoulder,
            base,
            pole,
            np.linalg.norm(ref(e) - ref(s)),
            np.linalg.norm(ref(w) - ref(e)),
            0.030
            if key in ("fold", "ninety", "shoulderir", "needle")
            else 0.012
            if key in ("catcow", "wgs", "elephant")
            else 0,
        )
        limb(side, "upperarm", "lowerarm", "wrist", middle, tip)
        knuckles = np.array([ref(f"finger{i}-1.{side}") for i in range(2, 6)])
        old_axis = unit(knuckles.mean(0) - ref(w))
        old_palm = unit(np.cross(old_axis, knuckles[0] - knuckles[-1]))
        if old_palm[0] * sign > 0:
            old_palm = -old_palm
        if key == "wgs" and sign > 0:
            align = 0.87 * smooth(0, 0.32, k)
            direction = unit(mix(digits, unit(tip - middle), align))
            axis = np.cross(digits, direction)
            angle = np.arctan2(np.linalg.norm(axis), digits @ direction)
            palm = Rotation.from_rotvec(unit(axis) * angle).apply(palm)
            digits = direction
        if key == "shoulderir" and sign > 0:
            turn_in = smooth(0.4, 0.925, t)
            digits = unit(mix(authored[e] @ old_axis, [-0.764, 0.644, 0.008], turn_in))
            palm = unit(mix(authored[e] @ old_palm, -Z, turn_in))
        bearing = -unit(np.cross(digits, palm)) * sign
        hand = aim(old_axis, unit(digits + 0.042 * palm), old_palm, palm)
        thumb = "finger1-1." + side
        thumb_axis = ref("finger1-3." + side) - ref(thumb)
        thumb_spread = mix(0.515, 0.73, reach) if key == "ninety" else 0.73
        thumb_spread -= 0.26 * relaxed
        authored[thumb] = aim(
            thumb_axis, unit(0.66 * digits + thumb_spread * bearing + 0.19 * palm), old_palm, palm
        )
        if key in ("elephant", "catcow", "fold", "wgs", "needle", "shoulderir"):
            forearm = ref(w) - ref(e)
            axis = unit(forearm)
            relative = Rotation.from_matrix(authored[e].T @ hand).as_quat(canonical=True)
            twist = 2 * np.arctan2(relative[:3] @ axis, relative[3])
            authored[e] = authored[e] @ Rotation.from_rotvec(0.81 * np.sin(twist) * axis).as_matrix()
        authored[w] = hand
        for i in range(2, 6):
            name = f"finger{i}-1.{side}"
            old = ref(f"finger{i}-3.{side}") - ref(name)
            splay = 0.042 if key == "shoulderir" else (0.092 if key == "plow" else 0.10)
            spread = unit(np.cross(digits, palm)) * (i - 3.5) * mix(splay, 0.047, relaxed) * sign
            curl = 0.15 + 0.026 * (i - 2) + relaxed * (0.08 + 0.026 * (i - 2))
            authored[name] = aim(old, unit(digits + spread + curl * palm), old_palm, palm)
            free = relaxed
            if key == "needle" and sign > 0:
                free = 0.38 * smooth(0.028, 0.25, k) * (1 - smooth(0.25, 0.61, k))
            if key == "wgs" and sign > 0:
                free = smooth(0.05, 0.43, k) * (1 - 0.76 * smooth(0.53, 1.0, k))
            if free:
                hinge = unit(np.cross(digits, palm))
                bend = (0.30 + 0.054 * (i - 2)) * free
                for phalanx, factor in ((2, 1.0), (3, 1.45)):
                    authored[f"finger{i}-{phalanx}.{side}"] = (
                        Rotation.from_rotvec(hinge * bend * factor).as_matrix() @ authored[name]
                    )
    place()
    local = rotation.copy()
    local[1:] = rotation[rig.parent[1:]].transpose(0, 2, 1) @ rotation[1:]
    transform = np.tile(np.eye(4), (len(local), 1, 1))
    transform[:, :3, :3] = rotation
    transform[:, :3, 3] = position - np.einsum("nij,nj->ni", rotation, rig.rest)
    return root, Rotation.from_matrix(local).as_quat(), transform
