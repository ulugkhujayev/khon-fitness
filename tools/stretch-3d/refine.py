"""Fit cloth around the joints, then form the contact patches on the mat."""

import numpy as np
from scipy.ndimage import gaussian_filter1d, minimum_filter1d
from scipy.sparse import csr_matrix
from scipy.spatial import cKDTree

from cycle import COUNT
from geometry import smooth, unit
from portrait import bell
from surface import limit


def patches(tags, name):
    return (tags == name + "L") | (tags == name + "R")


def strength(uv, parts, p):
    u, v = uv.T
    rates = np.zeros(len(u))

    def set_rate(tag, weight):
        mask = patches(parts, tag) | (parts == tag)
        rates[mask] = np.broadcast_to(weight, mask.shape)[mask]

    set_rate(
        "leg",
        0.12
        + 0.71 * smooth(230, 125, v)
        + 0.34 * smooth(255, 323, v) * smooth(435, 374, v)
        - 0.09 * smooth(492, 530, v),
    )
    set_rate("seat", 0.10 + 0.72 * smooth(10, 57, v))
    set_rate("torso", 0.08 + 0.30 * smooth(20, 76, v) + 0.36 * smooth(170, 221, v))
    set_rate("chest", 0.68 - 0.55 * smooth(328, 392, v))
    set_rate("neck", 0.04 + 0.35 * smooth(405, 427, v))
    set_rate(
        "arm",
        0.12
        + 0.68 * smooth(701, 595, v)
        + 0.32 * smooth(763, 842, v) * smooth(899, 855, v)
        - 0.07 * smooth(718, 738, v) * smooth(764, 752, v)
        + 0.32 * smooth(935, 981, v),
    )
    set_rate("wrist", 0.63)
    set_rate("hand", 0.015 + 0.52 * smooth(0.665, 0.590, abs(p[:, 0])))
    set_rate("foot", 0.16 + 0.20 * smooth(674, 558, v))
    rates[(parts == "neck") & (v > 485)] = 0
    return rates


def neighbours(f, back, parts):
    a, b = np.stack([f, np.roll(f, -1, axis=1)], axis=-1).reshape(-1, 2).T
    grid = (parts[a] == parts[b]) & ~patches(parts[a], "hand")
    wide = np.where(patches(parts, "leg") | patches(parts, "foot"), 32, 20)
    wide[patches(parts, "arm") | patches(parts, "wrist")] = 28
    wide[patches(parts, "chest")] = 10
    wide[parts == "neck"] = 12
    weight = np.where(grid & (abs(a - b) == wide[a]), 0.13, 1.0)
    a, b = back[a], back[b]
    count = back.max() + 1
    directed = csr_matrix((weight, (a, b)), shape=(count, count))
    links = directed + directed.T
    return links.multiply(1 / np.asarray(links.sum(axis=1))).tocsr()


def fair(points, stencil, rate, passes):
    n = len(rate)
    xyz = points.transpose(1, 0, 2).copy().reshape(n, -1)
    for _ in range(passes):
        xyz += rate[:, None] * (stencil @ xyz - xyz)
    return xyz.reshape(n, -1, 3).transpose(1, 0, 2)


def room_for_cloth(shell, parts, uv):
    arm = patches(parts, "arm") | patches(parts, "hand") | patches(parts, "wrist")
    trunk = patches(parts, "chest") | patches(parts, "torso")
    leg = patches(parts, "leg")
    clearance = np.ones(shell.shape[:2])
    for index, points in enumerate(shell):
        for target, obstacle in [(trunk, arm | leg), (leg, arm), (arm, trunk | leg)]:
            distance, _ = cKDTree(points[obstacle]).query(points[target], distance_upper_bound=0.052)
            clearance[index, target] = smooth(0.016, 0.050, distance)
    clearance *= smooth(0.002, 0.033, shell[:, :, 1])
    spans = clearance[1:].reshape(-1, COUNT, len(parts))
    nearest = minimum_filter1d(spans[:, :-1], 11, axis=1, mode="wrap")
    spans[:, :-1] = gaussian_filter1d(nearest, 3.5, axis=1, mode="wrap")
    spans[:, -1] = spans[:, 0]
    v = uv[:, 1]
    clearance[:, leg] *= 1 - 0.96 * bell(v[leg] - 327, 43)
    return clearance


def contours(shell, triangles, stencil, uv, parts):
    x, y, z = shell[0].T
    lateral = abs(x)
    u, v = uv.T
    hip = patches(parts, "seat") | patches(parts, "leg")
    posterior = smooth(-0.038, -0.095, z)
    seat = 0.018 * bell(lateral - 0.078, 0.061) * bell(y - 0.847, 0.075)
    seat -= 0.0055 * bell(x, 0.035) * bell(y - 0.850, 0.062)
    seat -= 0.003 * bell(y - 0.776 - 0.13 * (lateral - 0.09), 0.019)
    seat += 0.003 * bell(y - 0.755, 0.019)
    side = smooth(0.128, 0.181, lateral)
    shape = hip * (posterior * seat + 0.007 * side * bell(y - 0.842, 0.068))
    knee = smooth(0.031, 0.084, z)
    shape += hip * (0.004 * bell(y - 0.52, 0.047) * knee + 0.004 * bell(y - 0.703, 0.073) * side)
    shape += hip * 0.003 * posterior * bell(y - 0.367, 0.064)
    leg = patches(parts, "leg")
    phase = np.pi * 2 * (np.where(u <= 255, u - 10, u - 262) / 236 - 0.0625)
    outside = smooth(0.040, 0.123, lateral)
    drape = 0.0085 * bell(y - 0.558, 0.159) + 0.0088 * bell(y - 0.259, 0.115)
    slant = 0.151 * v + 1.6 * np.sin(phase * 2) - 0.7 * np.cos(3 * phase)
    ripples = 0.0057 * np.sin(slant) * bell(v - 320, 51) + 0.0051 * np.sin(slant * 1.37) * bell(v - 495, 39)
    ripples += 0.0023 * np.cos(6 * phase + 0.03 * v) * bell(v - 197, 55)
    cloth = leg * (drape + ripples) * (0.42 + 0.58 * outside) * smooth(100, 164, v) * smooth(529, 505, v)
    shirt = patches(parts, "torso") | patches(parts, "chest")
    pec = 0.014 * bell(lateral - 0.077, 0.066) * bell(y - 1.372, 0.060)
    scapula = 0.012 * bell(lateral - 0.096, 0.055) * bell(y - 1.397, 0.087)
    shape += shirt * (pec * smooth(0.04, 0.10, z) + scapula * posterior)
    shape += shirt * 0.005 * bell(y - 1.26, 0.092) * side
    roll = y - 1.04 + 0.020 * np.sin(x * 18.0) - 0.012 * np.cos(z * 19.0)
    shape += shirt * (0.0033 * np.sin(109 * roll) * bell(y - 1.092, 0.064) * smooth(0.057, 0.146, lateral))
    angular = np.arctan2(x, z)
    hem = smooth(0.989, 1.039, y) * smooth(1.332, 1.179, y)
    ease = (0.011 + 0.005 * side) * bell(y - 1.109, 0.123)
    ease += 0.0036 * np.cos(6 * angular + 9 * y) * hem
    ease += 0.0035 * np.sin(68 * y - 2 * angular + 36 * x) * hem
    gather = 0.034 * np.sin(angular * 1.6) - 0.031 * np.cos(3 * angular + 1.0)
    ease -= 0.0059 * bell(y - 1.075 + gather, 0.019)
    ease += 0.0053 * bell(y - 1.102 + gather, 0.026)
    ease += 0.0046 * np.sin(14 * angular + 11 * y) * hem * (0.33 + 0.67 * side)
    ease += 0.0040 * np.cos(63 * (y - 1.28) - 24 * x) * bell(y - 1.303, 0.054) * side
    cloth += shirt * ease * smooth(0.985, 1.026, y)
    arm = patches(parts, "arm")
    across = np.where(u < 766, u - 522, u - 777) / 235
    cap = np.maximum(0.0, np.sin(np.pi * across))
    shape += arm * 0.0059 * bell(v - 617, 47) * cap**1.9
    shape += arm * cap * (0.0019 * np.sin(10 * across + 0.084 * v) * bell(v - 689.0, 39.0))
    shape += arm * 0.0038 * bell(v - 777.0, 28.0) * np.maximum(0.0, np.sin(2 * np.pi * across))
    shape += arm * 0.0022 * bell(v - 908.0, 39.0) * np.sin(np.pi * across) ** 2
    shape += arm * 0.0030 * bell(v - 839.0, 13.0) * smooth(-0.010, -0.044, z)
    fullness = 0.0038 * bell(v - 669, 65) + 0.0022 * bell(v - 725, 23)
    ripple = np.sin(0.111 * v - 1.6 * np.sin(2 * np.pi * across) + 5 * np.cos(2 * np.pi * across))
    volume = 0.0038 * bell(v - 674, 66) * ripple
    cloth += arm * (fullness + volume) * smooth(752, 746, v) * (0.2 + 0.8 * cap)
    cloth += arm * (0.0031 * bell(v - 787, 22) * smooth(817, 790, v) + 0.0026 * bell(v - 949, 51))
    tendon = 2 * np.pi * across + 0.51 + 0.009 * (v - 880)
    cloth += arm * 0.00275 * np.cos(3 * tendon) * bell(v - 904, 39) * smooth(880, 902, v)
    cloth -= arm * 0.002 * np.cos(2 * tendon + 0.36) * bell(v - 959, 36) * smooth(884, 916, v)
    cloth += arm * 0.0028 * np.cos(3 * tendon - 0.71) * bell(v - 786, 29) * smooth(820, 799, v)
    shape = 0.84 * shape + 0.16 * (stencil @ shape)
    cloth = 0.84 * cloth + 0.16 * (stencil @ cloth)
    space = room_for_cloth(shell, parts, uv)
    for points, pressure in zip(shell, space, strict=True):
        a, b, c = points[triangles].transpose(1, 0, 2)
        area = np.cross(b - a, c - a)
        normal = np.zeros_like(points)
        for corner in triangles.T:
            np.add.at(normal, corner, area)
        directions = unit(normal)
        directions = unit(0.6 * directions + 0.4 * (stencil @ directions))
        points += (shape + cloth * pressure)[:, None] * directions


def land(q, p, parts, uv):
    contact = 0.0012
    v = uv[:, 1]
    h = p[:, :, 1]

    def support(region, intensity, profile):
        low = h[:, region].min(1, keepdims=True)
        h[:] += profile * intensity.reshape(-1, 1) * (contact - low)

    for side in ("L", "R"):
        leg = parts == "leg" + side
        at_knee = leg & (v > 287) & (v < 374)
        on_knees = q.is_pose("catcow", "needle") | (q.is_pose("hipflexor") & (side == "R"))
        step = on_knees + q.is_pose("ninety").astype(float)
        support(at_knee, step, leg * smooth(134, 290, v) * smooth(528, 375, v))
        region = (parts == "arm" + side) & (v < 689)
        support(
            region, q.is_pose("plow"), (parts == "arm" + side) * smooth(515, 576, v) * smooth(801, 683, v)
        )
    seat = patches(parts, "seat") | (patches(parts, "leg") & (v <= 163))
    support(seat, q.is_pose("ninety"), seat * smooth(0.175, 0.058, h))
    thigh = patches(parts, "leg") * smooth(288, 158, v)
    h[:] -= q.is_pose("ninety")[:, :, 0] * np.maximum(thigh, seat) * 0.012 * smooth(0.130, 0.028, h)
    active = patches(parts, "leg") | patches(parts, "seat") | patches(parts, "arm") | patches(parts, "chest")
    for side in ("L", "R"):
        shoe = parts == "foot" + side
        target = 1 - q.is_pose("plow")[:, :, 0] * smooth(0, 0.003, q.t[:, :, 0]) * smooth(
            1.0, 0.997, q.t[:, :, 0]
        )
        height = (0.0018 - h[:, shoe].min(1, keepdims=True)) * target
        h[:] += height * shoe * smooth(552, 610, v)
    h[:, active] = limit(h[:, active], contact, 0.003)
    h[:] = np.maximum(h, 0.0012)


def refine(q, p, f, uv, parts):
    _, index, back = np.unique(p[0].round(6), axis=0, return_index=True, return_inverse=True)
    if abs(p[:, index[back]] - p).max() > 1e-6:
        raise ValueError("A fabric seam opened during the movement")
    stencil = neighbours(f, back, parts)
    rate = strength(uv, parts, p[0])
    flat = rate[index]
    np.minimum.at(flat, back, rate)
    shell = fair(p[:, index], stencil, flat, 11)
    contours(shell, back[f], stencil, uv[index], parts[index])
    p = shell[:, back].copy()
    land(q, p, parts, uv)
    return p[:, index[back]]
