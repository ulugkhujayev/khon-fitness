"""Attach the hands and socks to the sleeves and trouser legs."""

import numpy as np
from scipy.interpolate import CubicSpline

from geometry import smooth, unit
from kit import hand_color
from surface import angles, arc, blend, dot, length, mix, panel, sweep, transport


class Hands:
    def __init__(self, base):
        p, j, w, f, uv = base
        _, ids, back = np.unique(p.round(7), axis=0, return_index=True, return_inverse=True)
        self.p, self.j, self.w, self.f = p[ids], j[ids], w[ids], back[f]
        self.uv = uv[ids]

    def piece(self, q, side, sign):
        bone = "wrist." + side
        prior = "lowerarm01." + side
        a, b = (q.rig.ref(name) for name in (bone, prior))
        x, y, z = self.p.T
        ref = (x * sign > 0.43) & (y > 0.80)
        use = ref & (((self.p - a) @ unit(a - b)) > -0.01)
        idx, f = np.unique(self.f[use[self.f].all(1)], return_inverse=True)
        f = f.reshape(-1, 3)
        edges = np.concatenate([f[:, [i, (i + 1) % 3]] for i in range(3)])
        _, select, c = np.unique(np.sort(edges, axis=1), axis=0, return_index=True, return_counts=True)
        boundary = edges[select[c == 1]]
        chain = dict(boundary)
        ring = [boundary[0, 0]]
        while len(ring) < len(boundary):
            ring.append(chain[ring[-1]])
        if len(set(ring)) != len(ring) or chain[ring[-1]] != ring[0]:
            raise ValueError("Expected a single loop at " + bone)
        origin = (self.p[idx] - a) @ unit(a - b)
        j, w = self.j[idx], self.w[idx]
        posed = np.zeros((q.count, len(idx), 3))
        for i in range(4):
            b = j[:, i]
            local = self.p[idx] - q.rig.rest[b]
            posed += w[None, :, i, None] * (
                np.einsum("tnij,nj->tni", q.rotation[:, b], local) + q.position[:, b]
            )
        self.floor(q, posed, self.p[idx], bone, sign)
        pigment = hand_color(self.uv[idx], origin)
        return posed, f, np.array(ring), j[np.arange(len(idx)), w.argmax(1)], pigment

    @staticmethod
    def floor(q, points, rest, bone, sign):
        height = points[:, :, 1]
        contact = 0.00165
        clearance = height.min(1, keepdims=True)
        ramp = q.t[:, :, 0]
        correction = contact - clearance

        def on(*keys):
            return q.is_pose(*keys)[:, :, 0]

        palm = on("catcow", "elephant", "plow").astype(float)
        palm += on("wgs") * (1 if sign < 0 else 1 - smooth(0, 0.033, ramp))
        palm += on("needle") * (1 if sign < 0 else 1 - smooth(0.006, 0.205, ramp))
        palm += on("fold", "ninety") * smooth(0.82, 0.994, ramp)
        s = bone[-1]
        heel = q.rig.ref(bone)
        fingers = np.mean([q.rig.ref(f"finger{i}-1." + s) for i in range(2, 6)], axis=0)
        along = (rest - heel) @ unit(fingers - heel)
        stations = np.linspace(0.006, 0.188, 14)
        depths = np.stack([(height + (along - t) ** 2 / 0.032).min(1) for t in stations], axis=1)
        depths = CubicSpline(stations, depths, axis=1, bc_type="natural")(np.clip(along, *stations[[0, -1]]))
        pressure = palm * (contact - depths)
        heel_shift = pressure[:, along < 0.016].mean(1, keepdims=True)
        height += pressure
        height -= 0.0065 * palm * smooth(0.001, 0.014, along) * smooth(0.135, 0.083, along)
        contact_back = on("needle") * (sign > 0) * smooth(0.55, 0.91, ramp)
        adjustment = contact_back * correction
        height += adjustment
        lift = np.maximum(0, contact - height.min(1, keepdims=True))
        lift *= 1 - palm
        height += lift
        q.adjustments[bone] = (adjustment + heel_shift + lift)[:, :, None] * np.array([0.0, 1.0, 0.0])


def stitch(surface, circle, ring, theta, flip):
    ids = circle[:-1]
    a, b = len(ids), len(ring)
    i = j = 0
    faces = []
    while i < a or j < b:
        left = ids[i % a]
        right = ring[j % b]
        if i < a and (j == b or (i + 1) / a < (theta[j + 1] if j + 1 < b else 1 + theta[0])):
            faces.append([left, ids[(i + 1) % a], right])
            i += 1
        else:
            faces.append([left, ring[(j + 1) % b], right])
            j += 1
    faces = np.array(faces)
    surface.triangles.append(faces[:, ::-1] if flip else faces)


def roll(surface, ids, x, z, twist, start):
    q = surface.poses
    limb = surface.parts[-1].reshape(q.count, -1, len(ids), 3)
    for i in range(start, len(limb[0])):
        line = limb[:, i]
        center = line[:, :-1].mean(1, keepdims=True)
        offset = line - center
        progress = (i - start) / (len(limb[0]) - 1 - start)
        turn = twist * (0.37 * progress + 0.63 * smooth(0, 1, progress))
        front = z * np.cos(turn) - x * np.sin(turn)
        side_axis = x * np.cos(turn) + z * np.sin(turn)
        line[:] += (side_axis - x) * dot(offset, x) + (front - z) * dot(offset, z)
    return limb[:, -1]


def wrist(surface, parts, side, sign, guide):
    ids, last, x, z, axis, a = guide
    bone = "wrist." + side
    prior = "lowerarm01." + side
    p, f, loop, joints, pigment = parts
    rim = p[:, loop]
    rest = rim[0] - rim[0].mean(0)
    phase = np.arctan2(rest @ x[0, 0], rest @ z[0, 0])
    first = a.ravel()[0]
    order = (phase - first) % (2 * np.pi)
    k = order.argmin()
    rev = -1 if np.median(np.diff(np.unwrap(phase))) < 0 else 1
    order = (k + rev * np.arange(len(loop))) % len(loop)
    loop = loop[order]
    rim = p[:, loop]
    theta = (phase[order] - first) % (2 * np.pi) / (2 * np.pi)
    local = rim - rim.mean(1, keepdims=True)
    ordered = phase[order]
    frame = np.stack([np.sin(ordered), np.cos(ordered)], axis=1)
    span, depth = (np.linalg.pinv(frame) @ local.transpose(1, 0, 2).reshape(len(loop), -1)).reshape(
        2, -1, 1, 3
    )
    tangent = sign * unit(np.cross(span, depth))
    u = transport(unit(span), tangent, axis)
    v = transport(unit(depth), tangent, axis)
    twist = np.arctan2(dot(u, z) - dot(v, x), dot(u, x) + dot(v, z))
    if np.any(np.abs(twist) > 3.1):
        raise ValueError(f"{bone} roll exceeds the continuous range")

    end = roll(surface, ids, x, z, twist, 35)
    front = z * np.cos(twist) - x * np.sin(twist)
    side_axis = x * np.cos(twist) + z * np.sin(twist)
    target = rim.mean(1, keepdims=True)
    root = end[:, :-1].mean(1, keepdims=True)
    width = 0.026
    height = 0.029
    contact_x = transport(side_axis, axis, tangent)
    contact_z = transport(front, axis, tangent)
    ideal = sweep(target, contact_x, contact_z, width, height, ordered[None, :, None])
    p[:, loop] = mix(rim, ideal, 0.38)
    rows = [end]
    for t in (0.24, 0.5, 0.74, 0.89):
        guide = unit(mix(axis, tangent, t * t * 0.84))
        cross = transport(side_axis, axis, guide)
        radial = transport(front, axis, guide)
        center = blend(root, target, t, axis * length(target - root), tangent * 0.62 * length(target - root))
        rows.append(sweep(center, cross, radial, mix(0.028, width, t), mix(0.026, height, t), a))
    base = 522 if sign == 1 else 777
    y0 = 982
    region = "wrist" + side
    path = panel(len(ids) - 1, base, base + 235, np.linspace(y0, y0 + 20, 5))
    link = surface.grid(rows, [prior] * 5, region, path, sign == 1)
    uv = np.broadcast_to([base + 118, y0 + 26], (p.shape[1], 2))
    extra = surface.add(p, f, joints, "hand" + side, uv, pigment)
    stitch(surface, link[-1], extra[loop], theta, sign == 1)


FOOT_PROFILE = [
    (6, 42, -30, -53, 37, 0),
    (-7, 45, -44, -59, 38, 0),
    (-15, 51, -59, -61, 39, 0),
    (-22, 58, -73, -60, 39, 0),
    (-28, 66, -85, -55, 39, 0),
    (-33, 76, -95, -46, 39, 0),
    (-37, 87, -100, -32, 40, 1),
    (-41, 98, -102, -14, 41, 2),
    (-44, 108, -102, 7, 42, 3),
    (-46, 116, -101, 29, 44, 4),
    (-47, 124, -99, 53, 46, 4),
    (-47, 131, -99, 78, 49, 4),
    (-48, 138, -101, 99, 51, 3),
    (-48, 145, -102, 116, 53, 2),
    (-48, 152, -102, 130, 54, 1),
    (-49, 159, -102, 143, 55, 0),
    (-51, 166, -102, 155, 54, -1),
    (-53, 173, -102, 166, 52, -3),
    (-55, 180, -102, 175, 50, -5),
    (-57, 187, -101, 183, 46, -8),
    (-59, 194, -99, 191, 41, -11),
    (-61, 199, -96, 198, 35, -13),
    (-65, 204, -93, 203, 29, -15),
    (-69, 208, -89, 207, 21, -16),
    (-73, 210, -85, 210, 13, -17),
    (-77, 211, -81, 211, 6, -17),
]


def toe_flex(y, z, angle):
    length = 0.081
    distance = np.clip(z - 0.097, 0.0, length)
    tail = np.maximum(0, z - 0.097 - length)
    phi = angle * distance / length
    c, s = np.cos(phi), np.sin(phi)
    offset = distance * 0.5 * phi * np.sinc(0.5 * phi / np.pi) ** 2
    return (
        -0.072 - offset - tail * s + (y + 0.072) * c,
        np.minimum(z, 0.097) + distance * np.sinc(phi / np.pi) + tail * c + (y + 0.072) * s,
    )


def foot_outline(q, side, sign):
    bone = "foot." + side
    x, y, z = q.basis(bone)
    toe = q.basis("toe2-1." + side)[2]
    flex = np.arctan2(-dot(toe, y), dot(toe, z))
    a = angles(32, -np.pi * 0.125, np.pi * 1.875)
    c, s = np.cos(a), np.sin(a)
    rows = []
    for top, front, sole, rear, width, shift in np.asarray(FOOT_PROFILE) * 0.001:
        u = 0.5 + 0.5 * c
        depth = mix(rear, front, u)
        wide = smooth(0.007, 0.124, depth)
        shape = u - 0.57 * wide * c**2 * u * (1 - u)
        arch = 0.014 * np.exp(-(((depth - 0.058) / 0.048) ** 2)) * smooth(-0.03, -0.79, s)
        h = mix(sole, top, shape) + arch
        h, depth = toe_flex(h, depth, flex)
        row = x * sign * (s * width + shift) + y * h + z * depth
        rows.append(row)
    outline = np.stack(rows, axis=1)
    floor = outline[:, :, :, 1].min((1, 2))[:, None]
    ankle = q.at(bone)
    k = q.t[:, :, 0]
    planted = 1 - q.is_pose("plow")[:, :, 0] * smooth(0.0, 0.003, k) * smooth(1.0, 0.997, k)
    dy = (0.00165 - floor - ankle[:, :, 1]) * planted
    dy = np.maximum(dy, 0.0012 - floor - ankle[:, :, 1])
    dz = q.is_pose("elephant")[:, :, 0] * (-0.33 + 0.175 - ankle[:, :, 2] - rows[18][:, 18:19, 2])
    q.adjustments[bone] = dy[:, :, None] * np.array([0, 1, 0]) + dz[:, :, None] * np.array([0, 0, 1])
    return q.at(bone)[:, None] + outline


def foot(surface, side, sign, guide, outline):
    q = surface.poses
    ids, last, x, z, shin, a = guide
    bone = "foot." + side
    prior = "lowerleg01." + side
    fx, fy, fz = q.basis(bone)
    u = transport(sign * fx, -fy, shin)
    twist = np.arctan2(dot(u, z), dot(u, x))
    ring = roll(surface, ids, x, z, twist, 27)
    target = outline[:, 0]
    rows = [ring] + arc(ring, target, shin, unit(outline[:, 1] - target), 5, 0.92)
    rows.extend(outline.transpose(1, 0, 2, 3)[1:])
    tags = [prior] * 4 + [bone] * (len(rows) - 4)
    maps = panel(32, 10, 246, np.r_[np.linspace(551, 601, 6), np.linspace(611, 856, len(rows) - 6)])
    ids = surface.grid(rows, tags, "foot" + side, maps, sign == 1)
    pivot = rows[-1][:, :-1].mean(1, keepdims=True) + fz * 0.0005
    cap = np.column_stack([ids[-1, :-1], ids[-1, 1:], np.full(32, surface.size)])
    if sign > 0:
        cap = cap[:, ::-1]
    surface.add(pivot, cap - surface.size, q.rig.index[bone], "foot" + side, np.array([[128.0, 858.0]]))
