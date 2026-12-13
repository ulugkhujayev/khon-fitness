"""Prepare the Rocketbox head in the same bind coordinates as the training rig."""

from dataclasses import dataclass
from functools import cache

import numpy as np
from PIL import Image
from scipy.sparse import csr_matrix
from scipy.ndimage import gaussian_filter1d, map_coordinates

from geometry import normal, smooth, unit
from sources import HERE


def rgb(value):
    return np.frombuffer(bytes.fromhex(value), np.uint8).astype(float)


def tint(paint, color, amount):
    return paint + (color - paint) * np.asarray(amount)[..., None]


def bell(distance, width):
    return np.exp(-((distance / width) ** 2))


@dataclass
class Portrait:
    positions: np.ndarray
    faces: np.ndarray
    uv: np.ndarray
    blink: np.ndarray
    normals: np.ndarray | None = None
    bridge: slice | None = None

    def eyes(self):
        for side, sign in (("L", 1), ("R", -1)):
            yield side + "Eye", (self.blink[:, 2] < 0) & (self.positions[:, 0] * sign > 0)


BODY_ROWS = 608
SKULL = (0, 620, 792, 400)
MOUTH_AND_EYES = (636, 1024, 208, 374)


def atlas(body):
    image = portrait_atlas().copy()
    image.paste(body.resize((1024, BODY_ROWS), Image.Resampling.LANCZOS))
    return image


@cache
def portrait_atlas():
    image = Image.new("RGB", (1024, 1024), (156, 109, 81))
    with Image.open(HERE / "rocketbox/head.png") as source:
        head = complexion(source.convert("RGB"))
        for bounds, x, right in [(SKULL, 0, 1024), (MOUTH_AND_EYES, 809, 360)]:
            top, bottom, w, h = bounds
            tile = head.crop((0, top, right, bottom)).resize((w, h), Image.Resampling.LANCZOS)
            image.paste(tile, (x, BODY_ROWS + 8))
    x, y = np.meshgrid(np.linspace(0, 1, 208), np.linspace(0, 1, 32))
    lock = tint(rgb("221c18"), rgb("49372a"), x * (0.7 + y * 0.54))
    image.paste(Image.fromarray(lock.astype(np.uint8)), (808, 992))
    return image


def atlas_coords(coords):
    x, y = (coords * 1024).T
    uv = np.empty_like(coords)
    for box, left, right, mask in [
        (SKULL, 0, 1024, y <= 620),
        (MOUTH_AND_EYES, 809, 360, y > 620),
    ]:
        top, bottom, w, h = box
        if np.any(y[mask] < top) or np.any(x[mask] > right):
            raise ValueError("portrait crosses atlas rectangles")
        uv[mask, 0] = left + x[mask] * w / right
        uv[mask, 1] = BODY_ROWS + 8 + (y[mask] - top) * h / (bottom - top)
    return uv / 1024


def rounded_mesh(p, uv, blink):
    tri = np.arange(len(p)).reshape(-1, 3)
    following = np.roll(tri, -1, axis=1)
    n = normal(p, tri)
    edge = p[following] - p[tri]
    a, b = n[tri], n[following]
    rounding = (edge * a).sum(2, keepdims=True) * a - (edge * b).sum(2, keepdims=True) * b
    mid = (p[tri] + p[following]) * 0.5 + 0.112 * rounding
    positions = np.concatenate([p[tri], mid], axis=1).reshape(-1, 3)

    def split(data):
        pair = (data[tri] + data[following]) * 0.5
        return np.concatenate([data[tri], pair], axis=1).reshape(-1, data.shape[1])

    coords = split(uv)
    faces = np.arange(len(tri))[:, None, None] * 6 + np.array([[0, 3, 5], [3, 1, 4], [5, 4, 2], [3, 4, 5]])
    signature = np.column_stack([positions, coords])
    _, ids, inverse = np.unique(signature.round(7), axis=0, return_index=True, return_inverse=True)
    return Portrait(positions[ids], inverse[faces.reshape(-1, 3)], coords[ids], split(blink)[ids])


def neighbours(count, edges):
    links = csr_matrix((np.ones(len(edges)), tuple(edges.T)), shape=(count, count))
    links += links.T
    return links.multiply(1 / np.maximum(np.asarray(links.sum(axis=1)), 1)).tocsr()


def silhouette(mesh):
    p = mesh.positions
    unique, inverse = np.unique(p.round(7), axis=0, return_inverse=True)
    faces = inverse[mesh.faces]
    edges = np.stack([faces, np.roll(faces, 1, axis=1)], axis=2).reshape(-1, 2)
    average = neighbours(len(unique), edges)
    x, y, z = unique.T.copy()
    neck = smooth(1.635, 1.590, y) * smooth(0.106, 0.053, z) * smooth(0.075, 0.055, abs(x))
    rate = np.maximum(0.64 * neck, 0.51 * smooth(1.709, 1.777, y))
    rate = np.maximum(rate, 0.24 * smooth(1.620, 1.574, y))
    for _ in range(5):
        unique += (average @ unique - unique) * rate[:, None]
    p[:] = unique[inverse]


def portrait(model, points, joints, weights, rig):
    material = model["materials"].index("m021_head")
    index = np.concatenate(
        [
            np.arange(g["start"], g["start"] + g["count"])
            for g in model["groups"]
            if g["materialIndex"] == material
        ]
    )
    z = points[index, 2]
    cut = 1.594 - 0.044 * smooth(-0.056, 0.096, z)
    distance = points[index, 1] - cut
    keep = (distance.reshape(-1, 3).max(axis=1) >= 0).repeat(3)
    index = index[keep]
    p = points[index].copy()
    uv = np.array(model["geometry"]["uv"]).reshape(-1, 2)[index]
    uv[:, 1] = 1 - uv[:, 1]
    face = atlas_coords(uv)
    if (np.ptp(face[:, 0].reshape(-1, 3), axis=1) > 0.25).any():
        raise ValueError("a portrait triangle spans two atlas regions")
    p[:, 0] *= 0.982
    p[:, 2] = 0.008 + (p[:, 2] - 0.008) * 0.958
    p[:, 1] = 1.592 + (p[:, 1] - 1.592) * 0.972

    def influence(name):
        match = np.isin(joints[index], [rig.index[side + name] for side in ("L", "R")])
        return np.sum(weights[index] * match, axis=1)

    upper = influence("EyeBlinkTop")
    lower = influence("EyeBlinkBottom")
    eyeball = (uv[:, 1] > 0.84) & (uv[:, 0] > 0.198)
    blink = np.zeros_like(p)
    blink[:, 1] = -0.0104 * upper + 0.0051 * lower
    blink[:, 2] = 0.0032 * upper + 0.0021 * lower - 0.0028 * eyeball
    features(p, blink)
    result = rounded_mesh(p, face, blink)
    silhouette(result)
    crop(result.positions)
    head = groom(nape(result))
    for name, mask in head.eyes():
        xyz = head.positions[mask]
        center = np.linalg.lstsq(np.column_stack([2 * xyz, np.ones(len(xyz))]), (xyz**2).sum(1), rcond=None)[
            0
        ]
        eye = rig.index[name]
        rig.rest[eye] = center[:3]
        rig.delta[eye] = rig.rest[eye] - rig.ref("head")
    return head


def features(p, blink):
    x, y, z = p.T.copy()
    a = abs(x)
    front = smooth(0.052, 0.111, z)
    orbit = front * bell(a - 0.031, 0.022) * bell(y - 1.687, 0.018)
    upper = smooth(1.683, 1.692, y) * orbit
    p[:, 1] -= 0.00168 * upper
    blink[:, 1] += 0.00150 * upper
    p[:, 2] += 0.0022 * front * bell(a - 0.036, 0.031) * bell(y - 1.703, 0.014)
    cheek = bell(y - 1.662, 0.029) * front
    p[:, 2] += 0.003 * cheek * bell(a - 0.047, 0.023)
    p[:, 2] -= 0.0055 * bell(a, 0.015) * bell(y - 1.652, 0.032) * front
    p[:, 0] *= 1.0 + 0.062 * bell(y - 1.596, 0.036) * smooth(-0.022, 0.064, z) + 0.019 * cheek
    p[:, 1] += front * bell(a - 0.028, 0.012) * bell(y - 1.611, 0.009) * (0.00245 + 0.00026 * np.sign(x))
    p[:, 2] += 0.0028 * front * bell(y - 1.581, 0.024)


def crop(p):
    x, y, z = p.T.copy()
    top = smooth(1.723, 1.787, y)
    hairline = smooth(1.742, 1.774, y + 0.35 * abs(x) - 0.08 * z)
    front = smooth(0.015, 0.111, z)
    crown = smooth(-0.074, 0.031, z)
    part = 1.0 - 0.19 * bell(x - 0.043 + z * 0.059, 0.009)
    texture = 0.0006 * np.sin(229 * x - 98 * z + 17 * np.sin(12 * z)) + 0.0006 * np.sin(180 * z - 75 * x)
    volume = (0.010 + 0.006 * crown + 0.007 * front) * part
    p[:, 1] += (volume + texture) * top * (1 - 0.20 * np.tanh(20 * x))
    p[:, 0] += top * (0.006 * np.tanh(x * 52) - 0.005 * crown)
    p[:, 2] += 0.011 * hairline * front * bell(y - 1.767, 0.035) - 0.0016 * top


def complexion(image):
    texture = np.array(image, dtype=np.float32)
    y, x = np.mgrid[:1024, :1024].astype(np.float32)
    dx = np.abs(x - 512)
    light = texture[:, :, 0]
    boundary = 183 + 0.0011 * dx**2 + 135 * smooth(130, 299, dx)
    hair = smooth(202, 118, light) * smooth(boundary + 38, boundary, y)
    hair *= 1.0 - smooth(275, 307, y) * smooth(302, 220, dx) * smooth(142, 220, dx)
    brow = bell(y - 251 - (dx - 81) ** 2 * 0.006, 11) * bell(dx - 79, 48)
    flesh = texture * [0.85, 0.785, 0.745]
    flesh *= (1 - 0.28 * brow)[..., None]
    stubble = smooth(415, 467, y + 0.63 * dx - bell(dx, 46) * 12) * smooth(235, 162, dx)
    stubble *= smooth(584, 510, y + 0.089 * dx)
    stubble *= 1.0 - bell(y - 420, 34) * bell(dx, 62)
    moustache = bell(y - 398 - 0.003 * dx**2, 15) * bell(dx - 26, 40)
    beard = np.maximum(stubble, moustache * 0.73)
    grain = np.random.default_rng(237).standard_normal(dx.shape)
    beard *= np.clip(0.37 + 0.28 * grain + 0.13 * np.roll(grain, 1, axis=0), 0.09, 1)
    flesh = tint(flesh, rgb("392c24"), beard)
    scalp = texture * [0.475, 0.49, 0.54] + 0.26 * (texture - 91)
    result = tint(flesh, scalp, hair)
    eyes = (y > 856) & (x > 196) & (x < 360)
    iris = np.hypot(x - 269, y - 953)
    gaze = texture * [0.82, 0.80, 0.78]
    gaze = tint(gaze, texture * [0.68, 0.50, 0.35], smooth(23, 15, iris))
    glint = np.maximum(bell(np.hypot(x - 264, y - 948), 3.2), 0.4 * bell(np.hypot(x - 277, y - 955), 1.3))
    gaze = tint(gaze, rgb("fff9ef"), glint)
    result = np.where(eyes[..., None], gaze, result)
    height = y + 2.3 * grain
    nape = smooth(378, 463, height) * smooth(188, 291, dx)
    jaw = smooth(504, 570, height + (dx - 133) * 0.31)
    throat = smooth(555, 601, height)
    neck = np.maximum.reduce([jaw, nape, throat]) * smooth(628, 608, y)
    sideburn = bell(dx - 206, 18) * bell(y - 323, 45)
    result = tint(result, rgb("925f46") + 3.4 * grain[..., None], neck * (1 - sideburn))
    return Image.fromarray(np.clip(result, 0, 255).astype(np.uint8))


def groom(mesh, count=530):
    p, f = mesh.positions, mesh.faces
    triangles = p[f]
    cross = np.cross(triangles[:, 1] - triangles[:, 0], triangles[:, 2] - triangles[:, 0])
    x, y, z = triangles.mean(1).T
    mask = smooth(1.740, 1.759, y - 0.047 * z + 0.051 * abs(x))
    uv = mesh.uv[f].mean(1)
    tx = np.clip((uv[:, 0] * 1024 * 1024 / SKULL[2]).astype(int), 0, 1023)
    ty = np.clip(((uv[:, 1] * 1024 - BODY_ROWS - 8) * 620 / SKULL[3]).astype(int), 0, 1023)
    with Image.open(HERE / "rocketbox/head.png") as source:
        red = np.asarray(source)[ty, tx, 0].astype(float)
    mask *= smooth(175, 102, red)
    density = np.linalg.norm(cross, axis=1) * mask * (0.23 + 1.9 * smooth(-0.031, 0.109, z))
    rng = np.random.default_rng(1123)
    pick = rng.choice(len(f), count, p=density / density.sum())
    weights = rng.dirichlet([4.0, 4.0, 4.0], count)
    base = (triangles[pick] * weights[..., None]).sum(1)
    head_normals = normal(p, f)
    n = unit((head_normals[f[pick]] * weights[..., None]).sum(1))
    x, y, z = base.T
    top = smooth(1.742, 1.788, y)
    top *= 1 - 0.53 * smooth(0.044, 0.073, abs(x))
    hairline = smooth(0.024, 0.114, z)
    part = smooth(0.030, 0.062, x)
    along = np.column_stack([-0.57 + 0.29 * np.sin(43 * z) + 1.02 * part, 0.64 * hairline, -np.ones(count)])
    along = unit(along + rng.normal(0, 0.079, base.shape))
    tangent = unit(along - n * np.sum(along * n, axis=1, keepdims=True))
    side = unit(np.cross(tangent, n))
    length = (0.011 + top * 0.015 + hairline * 0.005) * rng.uniform(0.71, 1.15, count)
    height = (0.00115 + top * 0.0021 + 0.00171 * hairline) * rng.uniform(0.66, 1.16, count)
    width = rng.uniform(0.00028, 0.00096, count) * (0.82 + 0.35 * top)
    arc = 0.003 * rng.normal(0, 1, count)

    def section(u):
        curve = np.sin(np.pi * u)
        sag = length**2 * u * u * 5.3
        offset = curve * height - 0.00175 - sag + np.maximum(0, u - 0.65) * height
        return base + (length * u)[:, None] * tangent + offset[:, None] * n + (arc * curve)[:, None] * side

    sections = [section(0.0)[:, None, :]]
    for t, r in [(0.18, 0.78), (0.44, 1.0), (0.70, 0.81), (0.88, 0.41)]:
        center = section(t)
        h = 0.56 * r * width[:, None] * n
        w = r * width[:, None] * side
        sections.append(np.stack([center + w, center + h, center - w, center - h], axis=1))
    sections.append(section(1.0)[:, None, :])
    points = np.concatenate(sections, axis=1)
    faces = []
    for i in range(4):
        j = (i + 1) % 4
        faces.append([0, 1 + i, 1 + j])
        for k in (1, 5, 9):
            faces.extend([[k + i, k + i + 4, k + j], [k + j, k + i + 4, k + j + 4]])
        faces.append([13 + i, 17, 13 + j])
    faces = np.array(faces) + len(p) + (18 * np.arange(count))[:, None, None]
    uv = np.empty((count, 18, 2))
    uv[..., 0] = (817 + 187 * rng.beta(2, 3, (count, 1))) / 1024.0
    uv[..., 1] = np.array([996] + [1008, 1016, 1006, 998] * 4 + [996]) / 1024.0
    extra = points.reshape(-1, 3)
    normals = normal(extra, faces.reshape(-1, 3) - len(p))
    normals = unit(normals * 0.21 + 0.79 * np.repeat(n, 18, axis=0))
    x, y, z = p.T
    seam = smooth(1.631, 1.584, y) * smooth(0.099, 0.047, z) * smooth(0.078, 0.062, abs(x))
    jaw = unit(np.stack([x, -0.025 - 0.40 * z, z - 0.008], axis=1))
    head_normals = unit(tint(head_normals, jaw, 0.51 * seam))
    return Portrait(
        np.vstack([p, extra]),
        np.vstack([f, faces.reshape(-1, 3)]),
        np.vstack([mesh.uv, uv.reshape(-1, 2)]),
        np.vstack([mesh.blink, np.zeros((count * 18, 3))]),
        np.vstack([head_normals, normals]),
        mesh.bridge,
    )


def portrait_material(head, image):
    color = np.full_like(head.positions, 255)
    uv = head.uv.copy()
    coords = (uv[head.bridge, ::-1] * 1024 - 0.5).T
    channels = np.asarray(image).transpose(2, 0, 1)
    color[head.bridge] = np.stack([map_coordinates(channel, coords, order=1) for channel in channels], axis=1)
    uv[head.bridge] = [0.25, 0.544]
    return color, uv


def neck_ring(theta):
    return np.stack(
        [0.053 * np.sin(theta), 1.587 - 0.011 * np.cos(theta), 0.010 + 0.055 * np.cos(theta)], axis=-1
    )


def nape(mesh):
    p, ids, inverse = np.unique(mesh.positions.round(7), axis=0, return_index=True, return_inverse=True)
    f = inverse[mesh.faces]
    edges = np.stack([f, np.roll(f, -1, axis=1)], axis=-1).reshape(-1, 2)
    _, first, count = np.unique(np.sort(edges, axis=1), axis=0, return_index=True, return_counts=True)
    border = edges[first[count == 1]]
    border = border[p[border[:, 0], 1] < 1.65]
    chain = dict(border)
    loop = [border[np.argmax(p[border[:, 0], 2]), 0]]
    while len(loop) < len(border):
        loop.append(chain[loop[-1]])
    if len(set(loop)) != len(border) or chain[loop[-1]] != loop[0]:
        raise ValueError("The head must have a single neck opening")
    loop = np.array(loop)
    x, _, z = p[loop].T
    phase = np.unwrap(np.arctan2(x, z - 0.006))
    uniform = np.arange(len(phase)) * (2 * np.pi / len(phase))
    phase = uniform + gaussian_filter1d(phase - uniform, 1.6, mode="wrap")
    phase -= phase[0]
    if np.any(np.diff(phase) <= 0):
        raise ValueError("folded neck opening")
    target = neck_ring(phase)
    target[:, 0] *= 1.034
    target[:, 1] += 0.011 - 0.005 * np.cos(phase)
    target[:, 2] += (0.005 + 0.009 * smooth(0, 1, np.cos(phase))) * np.cos(phase)
    average = neighbours(len(p), edges)
    x, y, z = p.T.copy()
    rate = smooth(1.640, 1.608, y) * smooth(0.107, 0.083, z) * smooth(0.080, 0.061, abs(x))
    rate[loop] = 0
    p[loop] = target
    for _ in range(17):
        p += (0.64 * rate[:, None]) * (average @ p - p)
    level = neck_ring(np.arange(24) * np.pi / 12)
    start = len(inverse)
    high = start + len(loop)
    triangles = []
    a = b = 0
    while a < 24 or b < len(phase):
        i = start + b % len(phase)
        j = high + a % 24
        if a < 24 and (
            b == len(phase) or (a + 1) * np.pi / 12 < (phase[b + 1] if b + 1 < len(phase) else 2 * np.pi)
        ):
            triangles.append([j, high + (a + 1) % 24, i])
            a += 1
        else:
            triangles.append([j, start + (b + 1) % len(loop), i])
            b += 1
    triangles = np.array(triangles)
    faces = np.vstack([mesh.faces, triangles])
    weld = np.concatenate([inverse, loop, len(p) + np.arange(len(level))])
    all_points = np.vstack([p, level])
    v = weld[faces]
    links = np.stack([v, np.roll(v, 1, axis=1)], axis=2).reshape(-1, 2)
    mat = neighbours(len(all_points), links)
    x, y, z = all_points.T.copy()
    weight = 0.48 * smooth(1.641, 1.611, y) * smooth(0.107, 0.076, z) * smooth(0.078, 0.064, abs(x))
    weight[len(p) :] = 0
    for _ in range(7):
        all_points += weight[:, None] * (mat @ all_points - all_points)
    low = np.tile([640 / 1024, 486 * BODY_ROWS / 1024**2], (len(level), 1))
    coords = np.vstack([mesh.uv, mesh.uv[ids[loop]], low])
    blink = np.vstack([mesh.blink, np.zeros((len(weld) - start, 3))])
    return Portrait(all_points[weld], faces, coords, blink, bridge=slice(start, len(weld)))
