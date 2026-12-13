"""Build a continuous clothed surface from anatomical landmarks at each key."""

import numpy as np
from scipy.interpolate import CubicSpline
from scipy.spatial.transform import Rotation

from extremities import Hands, foot, foot_outline, wrist
from geometry import smooth, unit
from portrait import neck_ring
from surface import (
    Poses,
    Surface,
    angles,
    arc,
    axes,
    blend,
    dot,
    length,
    limit,
    mix,
    orthogonal,
    panel,
    sweep,
    transport,
)


def body_axis(poses):
    H = poses.at("root")
    x, y, z = poses.basis("root")
    L = poses.at("upperleg01.L")
    R = poses.at("upperleg01.R")
    dl = unit(poses.at("lowerleg01.L") - L)
    dr = unit(poses.at("lowerleg01.R") - R)
    down = orthogonal(dl + dr - 0.34 * y, x)
    middle = unit(down - y)
    facing = unit(np.cross(x, -middle))
    depth = 1 + dot(down, y)
    bend = smooth(0.03, 1.28, depth)
    return H, x, y, z, middle, facing, bend


class Flexion:
    def __init__(self, poses, side):
        H = poses.at("root")
        y = poses.basis("root")[1]
        self.hip = poses.at("upperleg01." + side)
        self.leg = unit(poses.at("lowerleg01." + side) - self.hip)
        self.spine = unit(poses.at("spine03") - H)
        self.out = unit(self.leg - self.spine)
        self.into = unit(self.leg + self.spine)
        self.amount = smooth(-0.21, 0.56, dot(self.leg, self.spine))
        self.offset = 0.005
        self.mid = unit(self.leg - y)

    def separate(self, p, leg, gap):
        orientation = 1 if leg else -1
        distance = (dot(p - self.hip, self.out) - self.offset) * orientation
        crease = dot(p - self.hip, self.into)
        factor = self.amount * smooth(0.012, 0.086, crease)
        return p + orientation * self.out * factor * (limit(distance, gap, 0.018) - distance)


def compress(poses, p, gap):
    a = Flexion(poses, "L").separate(p, False, gap)
    b = Flexion(poses, "R").separate(p, False, gap)
    return a + b - p


def waistband(poses, sign, angle):
    H, x, y, z, middle, facing, bend = body_axis(poses)
    front = np.cos(angle)
    width = 0.160 + 0.003 * bend
    height = 0.089 + 0.019 * bend * front + 0.006 * front**2
    side = "L" if sign > 0 else "R"
    sleeve = unit(poses.at("lowerarm01." + side) - poses.at("upperarm01." + side))
    lift = smooth(-0.17, 0.74, dot(sleeve, y))
    drape = 0.004 * np.sin(4 * angle) - 0.003 * np.sin(7 * angle) * sign
    height += (1 - bend) * (drape + 0.013 * np.sin(angle) ** 3 * lift - 0.008 * front**2)
    offset = height * y
    base = sweep(H + offset, sign * x, z, width, 0.110, angle, rz=-0.008 - 0.012 * bend)
    return compress(poses, base, 0.007)


def leg(surface, side, sign):
    poses = surface.poses
    H, x, y, z, down, front, bend = body_axis(poses)
    femur = "upperleg01." + side
    tibia = "lowerleg01." + side
    hip = poses.at(femur)
    knee = poses.at(tibia)
    ankle = poses.at("foot." + side)
    d = unit(knee - hip)
    shin = unit(ankle - knee)
    out = transport(sign * x, -y, d)
    forward = sign * unit(np.cross(d, out))
    knee_axis = unit(d + shin)
    kneex = transport(out, d, knee_axis)
    kneez = sign * unit(np.cross(knee_axis, kneex))
    shinx = transport(out, d, shin)
    shinz = sign * unit(np.cross(shin, shinx))

    n, m = 32, 20
    start = -np.pi * (m / n - 0.5)
    t = angles(m, 0, np.pi)
    a = angles(n, start, 2 * np.pi + start)
    c = np.cos(t)
    h = np.sin(t)
    front_flex = smooth(0.05, 0.92, c)
    waist = waistband(poses, sign, t)
    spread = 0.006 * bend
    back = np.minimum(0, c)
    seat = -0.014 - 0.013 * bend
    glutes = 0.007 * np.exp(-(((h - 0.45) / 0.37) ** 2)) * back
    flexion = Flexion(poses, side)
    mid = flexion.mid
    depth = 0.122 * c + glutes + seat + 0.004 * back + 0.023 * front_flex * bend
    crest = H + sign * x * ((0.182 + spread) * h) + front * depth
    crest += down * (0.008 + 0.015 * h * h - 0.015 * front_flex * bend)
    bent_x = transport(sign * x, -y, mid)
    bent_z = transport(z, -y, mid)
    shifted = hip + bent_x * ((0.180 + spread) * h - 0.088) + bent_z * depth
    shifted += mid * (0.016 + 0.004 * h)
    activity = smooth(0.0, 0.54, abs(dot(mid, sign * x)))
    crest = mix(crest, shifted, activity * smooth(0, 0.96, h))
    crease = dot(crest - hip, flexion.into)
    aim = flexion.offset - dot(crest - hip, flexion.out)
    crest += flexion.out * aim * flexion.amount * smooth(0.038, 0.094, crease) * smooth(0, 0.42, h)
    crest0 = crest[:, :1, :]
    crest1 = crest[:, -1:, :]
    velocity = unit(down + (0.08 * sign * x * h) + (mid - down) * smooth(0, 0.8, h))
    rows = [waist] + arc(waist, crest, unit(crest - waist), velocity, 7, 0.84)
    bone = ["root"] * len(rows)
    surface.grid(rows, bone, "seat" + side, panel(m, 10, 246, np.linspace(4, 78, len(rows))), sign == 1)
    u = angles(n - m, 0.0, np.pi)
    bridge = mix(crest1, crest0, 0.5 - 0.5 * np.cos(u)) + 0.111 * np.sin(u) * down
    origin = np.concatenate([crest, bridge[:, 1:]], axis=1)
    bridge_vector = unit(sign * x + 0.25 * down * np.cos(u) ** 2)
    branch = unit(velocity + 1.8 * sign * x * np.exp(-np.square(h / 0.29)))
    roots = np.concatenate([branch, bridge_vector[:, 1:-1], branch[:, :1]], axis=1)

    def thigh_section(s, width, depth, offset):
        ca = np.cos(a)
        sa = np.sin(a)
        width = width - 0.005 * smooth(-0.65, -1, sa)
        vastus = np.exp(-(((s - 0.25) / 0.12) ** 2)) * 0.006 * smooth(0.36, 0.97, ca)
        center = hip + s * d + forward * offset
        line = sweep(center, out, forward, width, depth + vastus, a)
        normal = orthogonal(flexion.out, d)
        across = unit(np.cross(normal, d))
        transverse = dot(flexion.out, normal)
        radius = length(np.concatenate([dot(normal, out) * 0.089, dot(normal, forward) * depth], axis=-1))
        free = dot(center - hip, flexion.out) - flexion.offset - 0.010
        pressure = limit(transverse * radius - free, 0.0, 0.027) * flexion.amount
        ratio = np.clip(dot(line - center, normal) / np.maximum(0.01, radius), -1.0, 1.0)
        line += normal * pressure * (0.735 - 0.285 * ratio) / np.maximum(transverse, 0.4)
        line += across * dot(line - center, across) * np.minimum(0.138, 1.84 * pressure)
        return flexion.separate(line, True, 0.010)

    thigh = thigh_section(0.158, 0.089, 0.098, 0.003)
    stride = length(thigh - origin)
    root_speed = np.minimum(0.168, stride) * (0.48 + 0.52 * smooth(-0.80, -0.15, np.sin(a)))
    hip_rows = [origin] + [
        blend(origin, thigh, v, root_speed * roots, d * stride * 0.86) for v in np.arange(1, 10) / 9
    ]
    for i in range(1, len(hip_rows) - 1):
        t0 = i / 9
        curve = 4 * t0 * (1 - t0)
        ca = np.cos(a)
        sa = np.sin(a)
        lateral = out * (0.003 + 0.004 * bend) * np.maximum(sa, 0) ** 2
        backfill = -forward * (0.007 + 0.008 * bend) * np.maximum(-ca, 0) ** 2
        away = smooth(0.42, 0.88, abs(dot(mid, sign * x)))
        seat_fill = 0.039 * away * np.exp((np.cos(a - 3.57) - 1) / 0.18)
        hip_rows[i] += curve * (lateral + backfill + sign * x * seat_fill)
        hip_rows[i] = mix(hip_rows[i], flexion.separate(hip_rows[i], True, 0.010 * t0), smooth(0, 0.47, t0))
    stations = [
        (0.184, 0.088, 0.096, 0.005),
        (0.207, 0.086, 0.093, 0.006),
        (0.230, 0.083, 0.088, 0.008),
        (0.25, 0.080, 0.083, 0.009),
        (0.27, 0.077, 0.080, 0.009),
        (0.286, 0.074, 0.077, 0.009),
        (0.303, 0.071, 0.075, 0.008),
        (0.315, 0.069, 0.074, 0.007),
    ]
    rows = hip_rows + [thigh_section(*p) for p in stations]
    bone = ["root"] * 4 + [femur] * (len(rows) - 4)
    dims = np.r_[np.linspace(83, 186, 10), [186 + (station[0] - 0.158) * 600 for station in stations]]
    bend_dir = d - shin
    flex = np.clip(length(bend_dir) * 0.67, 0, 1)
    dot_front = dot(unit(bend_dir), kneex) * np.sin(a) + dot(unit(bend_dir), kneez) * np.cos(a)
    patella = 0.007 * flex * smooth(0.15, 0.95, dot_front)
    center = sweep(knee, kneex, kneez, 0.064 + patella, 0.068 + patella, a)
    crease = unit(shin - d)
    pinch = smooth(0.5, 0.91, -dot_front) * smooth(0.3, 1.52, length(bend_dir))
    center += crease * pinch * 0.025
    for i in range(11, 18):
        stop = 0.010 + (0.315 - stations[i - 10][0]) * 0.5
        travel = dot(knee - rows[i], knee_axis)
        rows[i] -= knee_axis * (limit(travel, stop, 0.016) - travel) * flex
    lower = sweep(knee + shin * 0.083, shinx, shinz, 0.063, 0.071, a, rz=-0.009)

    def clear_shin(line, s):
        travel = dot(line - knee, knee_axis)
        stop = 0.010 + (s - 0.083) * 0.47
        return line + knee_axis * (limit(travel, stop, 0.016) - travel) * flex

    lower = clear_shin(lower, 0.083)
    behind = 1 - 0.53 * pinch
    rows.extend(arc(rows[-1], center, d, knee_axis, 5, behind))
    rows.extend(arc(center, lower, knee_axis, shin, 5, behind))
    dims = list(dims) + list(np.linspace(dims[-1], 385, 11)[1:])
    bone.extend([femur] * 5 + [tibia] * 5)
    for s, w, r, b in [
        (0.101, 0.065, 0.073, -0.011),
        (0.120, 0.066, 0.074, -0.012),
        (0.144, 0.066, 0.075, -0.012),
        (0.170, 0.065, 0.073, -0.011),
        (0.198, 0.062, 0.069, -0.010),
        (0.223, 0.059, 0.064, -0.010),
        (0.244, 0.056, 0.060, -0.009),
        (0.268, 0.054, 0.056, -0.008),
        (0.285, 0.054, 0.054, -0.006),
        (0.300, 0.052, 0.053, -0.005),
        (0.310, 0.053, 0.053, -0.005),
        (0.317, 0.053, 0.053, -0.005),
        (0.322, 0.047, 0.048, -0.005),
        (0.326, 0.045, 0.047, -0.005),
        (0.335, 0.045, 0.046, -0.005),
        (0.348, 0.044, 0.045, -0.004),
        (0.351, 0.043, 0.044, -0.004),
        (0.353, 0.038, 0.038, -0.004),
    ]:
        fold = 0.0025 * np.sin(98 * s + 2 * np.cos(a)) * smooth(0.19, 0.28, s) * smooth(0.334, 0.315, s)
        ring = sweep(knee + s * shin, shinx, shinz, w + fold, r + fold, a, rz=b)
        rows.append(clear_shin(ring, s))
        dims.append(385 + (s - 0.083) * 600)
        bone.append(tibia)
    ids = surface.grid(rows, bone, "leg" + side, panel(n, 10, 246, dims), sign == 1)
    return ids[-1], rows[-1], shinx, shinz, shin, a


def trunk_basis(poses, h):
    markers = ["root", "spine05", "spine03", "spine01", "neck01"]
    heights = poses.rig.rest[[poses.rig.index[m] for m in markers], 1]
    centers = np.stack([poses.at(name) for name in markers])
    path = CubicSpline(heights, centers, axis=0, bc_type="natural")
    center = path(h)
    axis = unit(path(h, 1))
    laterals = np.stack([poses.basis(name)[0] for name in markers])
    span = CubicSpline(heights, laterals, axis=0, bc_type="natural")(h)
    x, z = axes(span, axis)
    return center, x, axis, z


def shoulder(poses, side, sign):
    upper = "upperarm01." + side
    elbow = "lowerarm01." + side
    wrist = "wrist." + side
    x, y, z = poses.basis("spine01")
    x = sign * x
    original = poses.at(upper)
    pivot = poses.at("neck01")
    guide = unit(poses.at(elbow) - original)
    spread = dot(original - pivot, x)
    rising = smooth(0.02, 0.92, dot(guide, y))
    reaching = smooth(0.32, 0.98, dot(guide, z))
    pressure = smooth(0.20, -0.32, dot(guide, x))
    center = original - x * (0.73 * (spread - 0.211) + 0.009 * rising) - 0.020 * y
    center += y * (0.033 * rising + 0.007 * reaching) + z * (0.034 * reaching + 0.009)
    center += pressure * (x * 0.015 + z * (0.010 + 0.041 * reaching))
    low = smooth(-0.06, -0.73, dot(guide, y))
    center -= low * (0.011 * x + 0.008 * y)
    shift = center - original
    arm = (
        poses.at(elbow) + 0.42 * shift + pressure * (x * 0.028 * (1 - 0.74 * reaching) + z * 0.016 * reaching)
    )
    hand = poses.at(wrist)
    direction = unit(arm - center)
    mid = unit(x + direction)
    top = transport(y, x, mid)
    face = transport(z, x, mid)
    a = angles(28, -np.pi * 0.5, 1.5 * np.pi)
    sa = np.sin(a)
    ca = np.cos(a)
    delta = unit(y * sa + z * ca)
    inside = dot(delta, direction)
    capr = 0.071 + 0.002 * smooth(0.1, 0.8, -inside) - 0.008 * smooth(0, 0.9, inside)
    cap = center + capr * (top * sa + face * ca)
    cap += low * (0.014 * face * ca - 0.017 * y * smooth(-0.1, -0.9, sa))
    base = pivot - 0.125 * y + 0.015 * z + 0.150 * x
    axilla = (0.030 - 0.019 * smooth(0.35, 0.95, -dot(y, direction))) * np.maximum(0, -sa)
    edge = base + y * (0.082 * sa + 0.018 * rising - 0.001 * sa * sa) + x * axilla
    edge += z * (0.086 * ca - 0.004 + 0.013 * reaching)
    edge += y * (0.020 * rising * np.maximum(sa, 0) - 0.012 * low * np.maximum(-sa, 0))
    reach = dot(cap - edge, x)
    edge -= x * np.maximum(0, 0.014 - reach) * (1 - 0.82 * smooth(-0.1, -0.85, sa))
    edge -= pressure * 0.032 * x * smooth(0.25, 0.85, inside)
    return edge, cap, center, arm, hand, direction, mid, x, y, z, a


def torso(surface, side, sign, edge):
    q = surface.poses
    n = 20
    a = angles(n, 0, np.pi)
    ca = np.cos(a)
    sa = np.sin(a)
    waist = waistband(q, sign, a)
    base = waist
    H, x, y, z, _, _, bend = body_axis(q)
    r = sign * x * sa + ca * z
    rows = [base]
    tags = ["root"]
    v = [6]
    for h, depth in [(0.003, 0.004), (0.006, 0.008), (0.013, 0.009), (0.020, 0.008), (0.026, 0.006)]:
        rows.append(compress(q, base + y * h + r * depth, 0.007 + depth * 0.6))
        tags.append("root")
        v.append(v[0] + h * 720)
    stations = [
        (1.05, 0.160, 0.114, 0.001),
        (1.073, 0.156, 0.113, 0.001),
        (1.098, 0.154, 0.110, 0.002),
        (1.129, 0.148, 0.107, 0.003),
        (1.155, 0.150, 0.109, 0.006),
        (1.18, 0.157, 0.111, 0.007),
        (1.203, 0.165, 0.114, 0.009),
        (1.226, 0.171, 0.118, 0.011),
        (1.251, 0.177, 0.121, 0.013),
        (1.276, 0.181, 0.124, 0.016),
        (1.297, 0.183, 0.127, 0.018),
    ]
    for h, radius, depth, cz in stations:
        o, ex, ey, ez = trunk_basis(q, h)
        wave = np.pi * 2 * (h - 1) * 14 + 1.9 * ca
        crease = 0.0026 * np.cos(wave) * np.exp(-(((h - 1.05) / 0.081) ** 2)) * (0.6 + 0.35 * sa)
        ring = sweep(o, sign * ex, ez, radius + crease, depth + crease, a, rz=cz)
        ring += ey * bend * 0.025 * ca * smooth(1.126, 1.035, h)
        w = smooth(1.198, 1.333, h) * sa**5
        ring += w * (edge[:, :1] - ring[:, 10:11] - (1.303 - h) * ey)
        rows.append(compress(q, ring, 0.009))
        tags.append("spine05" if h < 1.156 else "spine03")
        v.append(6 + (h - 0.985) * 716)
    base = rows[5]
    belt = rows[10]
    ease = smooth(0.003, 0.037, length(rows[6] - base) - dot(rows[6] - base, y))
    for i, guide in enumerate(arc(base, belt, y, unit(rows[11] - belt), 5, 0.72), 6):
        rows[i] = mix(rows[i], guide, ease)
    o, ex, ey, ez = trunk_basis(q, 1.303)
    full = sweep(o, sign * ex, ez, 0.184, 0.128, a, rz=0.018)
    full += sa**4 * (edge[:, :1] - full[:, 10:11])
    full = compress(q, full, 0.009)
    full += sa**5 * (edge[:, :1] - full[:, 10:11])
    rows.append(full)
    tags.append("spine03")
    v.append(235)
    u0 = 522 if sign == 1 else 777
    surface.grid(rows, tags, "torso" + side, panel(n, u0, u0 + 235, v), sign < 0)

    socket = q.at("neck01")
    lx, up, fwd = q.basis("spine01")
    lx = sign * lx
    collar = []
    for direction in (1, -1):
        rib = full[:, :11] if direction == 1 else full[:, ::-1][:, :11]
        outline = edge[:, :15] if direction == 1 else edge[:, ::-1][:, :15]
        t = angles(6, 0, np.pi / 2)
        neck = socket + lx * 0.081 * np.sin(t) + fwd * (0.080 * np.cos(t) * direction + 0.004)
        front = direction * np.cos(t)
        bend = dot(q.basis("head")[1], fwd)
        chin = 0.014 * smooth(0.15, 0.70, bend) * np.maximum(0, front) ** 2
        nape = 0.022 * smooth(-0.60, -0.87, bend) * smooth(0.15, -0.83, front)
        lean = dot(q.basis("head")[1], lx * np.sin(t) + fwd * front)
        tuck = 0.024 * smooth(0.36, 0.91, lean) * np.sin(t) ** 2
        neck -= up * (0.005 + 0.044 * np.maximum(0, front) ** 2 + chin + nape + tuck)
        collar.append(neck)
        ridge = neck[:, -1:]
        upper = np.concatenate(
            [neck]
            + [
                mix(ridge, outline[:, -1:], r) - up * 0.002 * np.sin(r * np.pi)
                for r in [0.25, 0.5, 0.75, 1.0]
            ],
            axis=1,
        )
        v = angles(10, 0, 1)
        transverse = np.sin(v * np.pi / 2)
        upper_rows = [rib]
        for i in range(1, 15):
            u = i / 14
            tangent0 = unit(up + direction * 0.13 * fwd + 0.14 * lx * transverse)
            tangent1 = unit(up * (1 - 0.8 * smooth(0.3, 0.75, v)) - direction * fwd * (0.65 + 0.35 * v))
            height = length(upper - rib)
            row = blend(rib, upper, u, tangent0 * height, tangent1 * height * 0.66)
            row += transverse**4 * (outline[:, i : i + 1] - row[:, -1:])
            relief = (0.021 if direction == 1 else 0.014) * np.sin(np.pi * u) ** 1.55
            row += fwd * (
                direction * relief * (0.44 + 0.56 * np.exp(-(((v - 0.41) / 0.28) ** 2))) * (1 - v**6)
            )
            upper_rows.append(row)
        start, end = (u0, u0 + 117.5) if direction > 0 else (u0 + 235, u0 + 117.5)
        surface.grid(
            upper_rows,
            ["spine01"] * 15,
            "chest" + side,
            panel(10, start, end, np.linspace(235, 392, 15)),
            sign * direction < 0,
        )
    return np.concatenate([collar[0], collar[1][:, ::-1][:, 1:]], axis=1)


def neckline(surface, sign, collar):
    q = surface.poses
    axis = q.at("neck01")
    up = q.basis("spine01")[1]
    outer = orthogonal(collar - axis, up)
    rows = [collar]
    for height, offset in [
        (0.002, 0.002),
        (0.005, 0.002),
        (0.007, 0.001),
        (0.008, -0.002),
        (0.009, -0.005),
        (0.0085, -0.008),
    ]:
        rows.append(collar + height * up + offset * outer)
    tags = ["spine01"] * len(rows)
    a = angles(12, 0, np.pi)
    head_basis = q.rotation[:, q.rig.index["head"]]
    spine_basis = q.rotation[:, q.rig.index["spine01"]]
    local_end = neck_ring(sign * a.flatten())[None, :, :] - q.rig.ref("head")
    end = q.at("head") + local_end @ head_basis.transpose(0, 2, 1)
    begin = rows[-1]
    bottom = (begin[:, :1] + begin[:, -1:]) * 0.5
    top = (end[:, :1] + end[:, -1:]) * 0.5
    offset = (begin - bottom) @ spine_basis
    cap = (end - top) @ head_basis
    rotation = Rotation.from_matrix(spine_basis.transpose(0, 2, 1) @ head_basis).as_rotvec()
    for t in np.arange(1, 12) / 11:
        basis = spine_basis @ Rotation.from_rotvec(rotation * t).as_matrix()
        axis = sign * np.sin(a) * basis[:, None, :, 0] + np.cos(a) * basis[:, None, :, 2]
        point = mix(bottom, top, t) + mix(offset, cap, t) @ basis.transpose(0, 2, 1)
        ridge = 0.004 * np.exp(-np.square((a - 0.39 - t * 1.12) / 0.24))
        throat = 0.0034 * np.exp(-np.square((t - 0.45) / 0.16) - np.square(a / 0.29))
        point += axis * (ridge + throat - 0.005) * np.sin(t * np.pi)
        slope = (0.011 + 0.023 * np.maximum(0, np.cos(a))) * axis
        below = end - (head_basis[:, None, :, 1] * length(end - begin) + slope) * (1 - t)
        blend_top = smooth(0.57, 1.0, t) * smooth(0.022, 0.052, length(end - begin))
        point = mix(point, below, 0.67 * blend_top)
        rows.append(point if t < 1.0 else end)
        tags.append("neck01" if t < 0.66 else "head")

    coords = [392, 395, 398, 401, 404, 407, 410] + list(np.linspace(414, 486, 11))
    left = 522 if sign > 0 else 777
    surface.grid(rows, tags, "neck", panel(12, left, left + 235, coords), sign < 0)


def arm(surface, side, sign, data):
    edge, cap, S, E, W, d, mid, x, y, z, a = data
    elbow = "lowerarm01." + side
    upper = "upperarm01." + side
    under = unit(W - E)
    ux = transport(y, x, d)
    uz = transport(z, x, d)
    fore_x = transport(ux, d, under)
    fore_z = transport(uz, d, under)
    mid_arm = unit(d + under)
    mid_x = transport(ux, d, mid_arm)
    mid_z = transport(uz, d, mid_arm)
    n = 28
    sa = np.sin(a)
    ca = np.cos(a)
    nrm = ux * sa + uz * ca
    inside = dot(y * sa + z * ca, d)
    bulge = -0.003 * inside
    end = E - S
    low = smooth(-0.06, -0.73, dot(d, y))
    start = sweep(S + end * 0.326, ux, uz, 0.064 + bulge, 0.066 + bulge + 0.009 * low, a)
    rows = [edge] + arc(edge, cap, x, mid, 5) + arc(cap, start, mid, d, 6)
    for i in range(6, 11):
        rows[i] += np.sin((i - 5) * np.pi / 6) * (0.002 + 0.002 * smooth(0.2, -0.9, inside)) * nrm
    tags = ["spine01"] * 3 + [upper] * 9
    vs = list(np.linspace(515, 663, 12))
    for t, w, r, v in [
        (0.375, 0.068, 0.068, 678),
        (0.416, 0.066, 0.067, 693),
        (0.456, 0.065, 0.066, 707),
        (0.508, 0.066, 0.067, 724),
        (0.546, 0.067, 0.067, 736),
        (0.565, 0.067, 0.068, 741),
        (0.578, 0.066, 0.067, 746),
        (0.582, 0.064, 0.065, 749),
        (0.583, 0.057, 0.058, 751),
        (0.591, 0.056, 0.057, 754),
        (0.628, 0.055, 0.056, 764),
        (0.681, 0.053, 0.054, 781),
        (0.749, 0.048, 0.048, 801),
        (0.796, 0.044, 0.045, 817),
    ]:
        bump = 0.005 * smooth(0.35, 0.63, t) * smooth(0.86, 0.65, t) * np.maximum(0.0, ca)
        size = 0.004 * smooth(0.619, 0.527, t)
        r += low * 0.008 * smooth(0.55, 0.34, t)
        hem = smooth(0.36, 0.55, t) * smooth(0.78, 0.6, t)
        pull = hem * (0.010 + 0.006 * sa + 0.003 * np.sin(3 * a + 0.7))
        line = sweep(S + end * t - d * pull, ux, uz, w - size, r + bump - size, a, rz=-0.002)
        if t < 0.575:
            line += nrm * 0.0018 * np.sin(46 * t + 1.8 * sa)
        rows.append(line)
        tags.append(upper)
        vs.append(v)
    pressure = smooth(0.36, -0.23, dot(d, x)) * smooth(0.34, 0.88, inside)
    for i in range(1, 14):
        s = i / 14
        guide = blend(edge, rows[14], s, 0.051 * x, 0.060 * d)
        rows[i] = mix(rows[i], guide, pressure)
    elbow_dir = d - under
    outside = dot(unit(elbow_dir), mid_x) * sa + dot(unit(elbow_dir), mid_z) * ca
    ridge = 0.007 * np.maximum(0, outside) ** 3 * smooth(0.1, 1, length(elbow_dir))
    tip = sweep(E, mid_x, mid_z, 0.042 + ridge, 0.040 + ridge, a)
    lower = sweep(E + (W - E) * 0.20, fore_x, fore_z, 0.045, 0.043, a)
    tight = smooth(0.70, 1.61, length(elbow_dir))
    inside_elbow = tight * smooth(0.26, 0.89, -outside)
    tip -= unit(elbow_dir) * 0.038 * inside_elbow

    def free(line, orientation, gap):
        dist = orientation * dot(line - E, mid_arm)
        return line + mid_arm * orientation * (limit(dist, gap, 0.013) - dist) * tight

    for i in range(20, 26):
        rows[i] = free(rows[i], -1, 0.008 + 0.0026 * (25 - i))
    lower = free(lower, 1, 0.006)
    speed = 1 - 0.57 * inside_elbow
    rows += arc(rows[-1], tip, d, mid_arm, 5, speed) + arc(tip, lower, mid_arm, under, 5, speed)
    tags += 5 * [upper] + 5 * [elbow]
    vs += list(np.linspace(823, 884, 10))
    for t, w, r in [
        (0.235, 0.046, 0.044),
        (0.285, 0.046, 0.044),
        (0.346, 0.045, 0.043),
        (0.416, 0.043, 0.041),
        (0.48, 0.041, 0.038),
        (0.55, 0.038, 0.035),
        (0.613, 0.035, 0.032),
        (0.67, 0.032, 0.0295),
        (0.72, 0.031, 0.028),
        (0.776, 0.029, 0.027),
        (0.82, 0.028, 0.026),
    ]:
        rows.append(free(sweep(E + t * (W - E), fore_x, fore_z, w, r, a), 1, 0.006 + 0.046 * (t - 0.20)))
        tags.append(elbow)
        vs.append(884 + (t - 0.2) * 158)
    base = 522 if sign > 0 else 777
    ids = surface.grid(rows, tags, "arm" + side, panel(n, base, base + 235, vs), sign == 1)
    return ids[-1], rows[-1], fore_x, fore_z, under, a


def construct(surface, rig, motions, sample):
    q = Poses(rig, motions, sample)
    pattern = Surface(q)
    hands = Hands(surface)
    for side, sign in [("L", 1), ("R", -1)]:
        sock = foot_outline(q, side, sign)
        pants = leg(pattern, side, sign)
        foot(pattern, side, sign, pants, sock)
        hand = hands.piece(q, side, sign)
        data = shoulder(q, side, sign)
        collar = torso(pattern, side, sign, data[0])
        neckline(pattern, sign, collar)
        sleeve = arm(pattern, side, sign, data)
        wrist(pattern, hand, side, sign, sleeve)
    return q, pattern.collect()
