"""Lay out the panels, ribbed cuffs and stitched edges in the athlete's UV atlas."""

from dataclasses import dataclass

import numpy as np
from PIL import Image
from scipy.ndimage import distance_transform_edt

from avatar_material import glow_atlas, png
from geometry import smooth
from portrait import atlas, bell, rgb, tint
from sources import HERE


@dataclass
class Palette:
    shoulder: np.ndarray
    seam: np.ndarray
    waist: np.ndarray
    chest: np.ndarray
    accent: np.ndarray
    ink: np.ndarray
    cloth: np.ndarray


SCHEMES = {
    "lagoon": ("97a29e", "808a89", "a8afad", "bfc1bc", "28313b", "181e29", "383f4b"),
    "ember": ("883e32", "632e24", "904632", "b35638", "dbbb92", "212325", "424240"),
    "iris": ("304e47", "233b35", "2a433c", "416b5e", "c3d0bf", "50493e", "8e8373"),
}


def strip(distance, width=1.0):
    return smooth(width + 0.6, width - 0.6, abs(distance))


def seam(color, distance, width=1.0, amount=0.28):
    return (
        color
        * (1 - amount * bell(distance, width) + amount * 0.64 * bell(distance - 1.45 * width, width))[
            ..., None
        ]
    )


def fold(color, line, width, depth):
    x = line / width
    trough = np.exp(-(x**2))
    ridge = np.exp(-(((x + 1.25) / 1.4) ** 2))
    return color * (1 + depth * (0.56 * ridge - trough))[..., None]


def jersey(u, v, kit, left):
    theta = np.pi * u
    outer = np.sin(theta)
    lateral = outer * (1 if left else -1)
    base = tint(kit.waist, kit.chest, 0.18 + 0.68 * smooth(10, 277, v))
    base = tint(base, kit.shoulder, 0.20 * outer**5)
    for i, (level, width, slope, amplitude) in enumerate(
        [
            (35, 3.1, 7, 0.11),
            (51, 5.1, 23, 0.17),
            (69, 4.0, 39, 0.12),
            (84, 6.6, -20, 0.14),
            (103, 4.9, 30, 0.10),
            (138, 6.2, -34, 0.08),
        ]
    ):
        line = v - level - slope * lateral + 10 * np.sin((3 + i % 2) * theta + i)
        line += 5 * np.cos(6 * theta - i * 1.3)
        weight = (0.19 + 0.81 * outer) * (0.39 + 0.61 * np.sin(theta * 2.8 + i * 0.9) ** 2)
        base = fold(base, line, width, 1.44 * amplitude * weight)
    for i in range(3):
        c = 0.5 + (0.045 + i * 0.038) * (1 if i != 1 else -1)
        line = 236 * (u - c) + (0.09 - i * 0.125) * (v - 183) + 1.5 * np.cos(0.035 * v + 2 * i)
        base = fold(base, line, 4.5, bell(v - 162, 66) * 0.17)
    drape = np.abs(u - 0.5) * 235
    for i, level in enumerate((225, 235, 245)):
        line = v - level - drape * (0.7 + i * 0.6) + 0.009 * drape**2
        base = fold(base, line, 4.3 + i, 0.17 * bell(drape - 20, 32))
    base = seam(base, drape - 1, 1.7, 0.13)
    base = seam(base, v - 17, 1.0, 0.31)
    base = seam(base, v - 21, 0.95, 0.17)
    base *= (1 - 0.35 * smooth(15, 6, v))[..., None]
    for i in range(3):
        pull = 235 * (u - 0.4) - (v - 248) * (0.65 - 0.17 * i) * 0.83
        base = fold(base, pull + 13 * i, 4.8, 0.13 * bell(v - 263, 41) * bell(u - 0.35, 0.14))
    if left:
        x = 236 * u - 41
        y = v - 296
        strokes = np.maximum.reduce(
            [strip(x - i * 4 - 0.42 * y, 0.91) * strip(y, 4.9 - i * 1.15) for i in range(3)]
        )
        base = tint(base, kit.accent, 0.89 * strokes)
    collar = tint(kit.seam, kit.shoulder, 0.53 + 0.27 * np.sin((v - 394) / 4.5) + 0.045 * np.sin(366 * u))
    collar = seam(collar, v - 397, 0.95, 0.25)
    return tint(base, collar, smooth(389, 393, v))


def sleeve(u, v, kit):
    a = 2 * np.pi * u
    top = tint(kit.waist, kit.chest, 0.76 - 0.06 * smooth(695, 737, v))
    top = seam(top, v - 533 - 7 * np.cos(a), 1.2, 0.24)
    top = seam(top, v - 538 - 7 * np.cos(a), 1.05, 0.09)
    for i, level in enumerate([591, 624, 657, 684, 708]):
        pinch = (0.5 + 0.5 * np.cos(a + 0.58 * i)) ** 1.6
        line = v - level + 29 * np.sin(a + 0.66 * i) + 10 * np.cos(2 * a + i)
        top = fold(top, line, 6.3, 0.28 * pinch)
    ridge = np.sin(np.pi * u)
    top = fold(top, 235 * (u - 0.43) + 0.25 * (v - 697), 7, 0.14 * bell(v - 697, 60))
    top *= (0.84 + 0.16 * smooth(0, 0.43, ridge))[..., None]
    top = seam(top, v - 730, 1.15, 0.28)
    top = seam(top, v - 735, 1.25, 0.21)
    return top * (1 - 0.50 * smooth(744, 751, v))[..., None]


def pant(u, v, kit):
    a = np.where(v > 80, 2 * np.pi * u - np.pi * 0.125, np.pi * u)
    front = np.cos(a)
    fabric = tint(kit.ink, kit.cloth, 0.63 + 0.065 * front + 0.10 * smooth(530.0, 66.0, v))
    fabric *= (1 - 0.27 * smooth(32.0, 4.0, v))[..., None]
    seam_line = a - np.pi / 2 + 0.067 * np.sin(0.011 * v)
    fabric = seam(fabric, seam_line * 34, 1.18, 0.25 * smooth(74, 93, v))
    welt = 36 * seam_line + 3.0 + 13.5 * smooth(179, 86, v)
    along = smooth(98, 112, v) * smooth(183, 173, v)
    fabric = seam(fabric, welt, 1.76, 0.70 * along)
    fabric = seam(fabric, welt + 3, 1.12, 0.18 * along)
    fabric = seam(fabric, v - 36 + 13 * front**3, 1.24, 0.17 * np.maximum(0, -front))
    for i, h in enumerate(
        (110, 130, 172, 207, 274, 286, 307, 327, 345, 358, 382, 442, 463, 481, 493, 509, 518)
    ):
        z = 1.74 * i
        wave = 10 * np.sin(a + z) + 3 * np.sin(2 * a - z)
        strength = bell(h - 320, 67) * (0.75 - 0.30 * front) + bell(h - 502, 39) + 0.54 * bell(h - 141, 62)
        side_weight = np.maximum(0, 0.49 + 0.51 * np.sin(a + z * 0.27))
        fabric = fold(fabric, v - h - wave, 3.6 + 1.6 * (i % 2), 0.36 * side_weight * strength)
    creased = 0.66 + 0.34 * np.cos(5 * a + 0.018 * v)
    fabric = fold(fabric, 31 * (a - 1.7) + 0.061 * (v - 177), 5.6, 0.22 * bell(v - 195, 64) * creased)
    hem = tint(kit.ink, kit.cloth, 0.43 + 0.13 * np.sin(284 * u))
    fabric = tint(fabric, hem, smooth(525, 530, v))
    fabric = seam(fabric, v - 527, 1.75, 0.54)
    return fabric * (1 - 0.52 * smooth(541, 549, v))[..., None]


def sock(u, v):
    a = 2 * np.pi * u - np.pi * 0.125
    under = -np.cos(a)
    rib = (0.034 * np.sin(296 * u) + 0.025 * np.sin(148 * u)) * smooth(641, 602, v)
    fabric = tint(rgb("82888e"), rgb("b6b4aa"), 0.69 + 0.15 * np.sin(a))
    fabric = fabric * (1 + rib)[..., None]
    heel = smooth(569, 598, v) * smooth(688, 656, v) * smooth(0.10, 0.39, under)
    toe = smooth(794.0, 799.0, v - 9 * np.sin(a))
    sole = smooth(0.5, 0.81, under) * smooth(606, 682, v)
    fabric = tint(fabric, rgb("70777a"), 0.78 * np.maximum.reduce([sole, heel, toe]))
    band = (strip(v - 585, 2.3) + strip(v - 592, 1.3)) * (0.72 + 0.13 * np.cos(a))
    fabric = tint(fabric, rgb("49545b"), band)
    fabric = seam(fabric, v - 799 - 9 * np.sin(a), 0.96, 0.15)
    for i in range(3):
        fabric = fold(fabric, v - 576 - i * 12 + 4 * np.cos(3 * a + i), 2.2, 0.07)
    grip = np.hypot(((u * 236 + 4.5 * (v // 10 % 2)) % 9) - 4.5, v % 10 - 5)
    fabric = tint(fabric, rgb("5d6063"), smooth(2.4, 1.4, grip) * sole * smooth(849, 824, v) * 0.84)
    fabric *= (1.0 - 0.42 * smooth(574, 551, v))[..., None]
    return fabric


WRIST = rgb("b97f60")
PALM = rgb("d5a18a")


def hand_material(uv, parts, color):
    wrist = (np.char.startswith(parts, "arm") | np.char.startswith(parts, "wrist")) & (uv[:, 1] > 968)
    color[wrist] = 255 * WRIST / tint(WRIST, PALM, smooth(968, 991, uv[wrist, 1]))
    albedo = uv.copy()
    center = np.where(albedo[wrist, 0] < 767, 640, 895)
    albedo[wrist, 0] += (center - albedo[wrist, 0]) * smooth(968, 998, albedo[wrist, 1])
    return albedo


def hand_color(uv, distance):
    with Image.open(HERE / "rocketbox/body.png") as source:
        texels = np.asarray(source.convert("RGB"))
    x, y = np.clip((uv * 1024).astype(int), 0, 1023).T
    tone = texels[1023 - y, x].astype(float)
    variation = (tone - [203, 146, 124]) * [1.18, 1.12, 1.09]
    hue = tint(WRIST, WRIST + variation, smooth(0.006, 0.040, distance))
    return 255 * np.clip(hue / PALM, 0.45, 1)


def paint(name):
    kit = Palette(*map(rgb, SCHEMES[name]))
    image = np.full((1024, 1024, 3), 255, np.uint8)
    grain_field = np.random.default_rng(268)
    for left in (True, False):
        start = 10 if left else 262
        v, x = np.mgrid[:870, :252] + 0.5
        u = np.clip((x - 8) / 236, 0, 1)
        cloth = np.where((v < 549)[..., None], pant(u, v, kit), sock(u, v))
        grain = 0.95 * np.cos((x + v) * 2.01) + 0.75 * np.sin(2.7 * x - 1.1 * v)
        grain += grain_field.normal(0, 1.85, u.shape)
        image[:870, start - 8 : start + 244] = np.clip(cloth + grain[..., None], 0, 255)
        base = 522 if left else 777
        v, x = np.mgrid[:1024, :251] + 0.5
        u = np.clip((x - 8) / 235, 0, 1)
        shirt = jersey(u, v, kit, left)
        sleeve_zone = v > 502
        top = tint(shirt, sleeve(u, v, kit), sleeve_zone)
        grain = 1.4 * np.sin((x + v) * 1.59) + 1.26 * np.sin((x - v) * 1.88)
        fibre = grain_field.normal(0, 1, u.shape)
        grain += 4.8 * fibre + 2.8 * np.roll(fibre, 1, axis=1) + 1.2 * np.roll(fibre, 2, axis=1)
        top += grain[..., None]
        arm = tint(rgb("ae704f"), rgb("c89272"), 0.38 + 0.20 * np.sin(np.pi * u))
        arm = tint(arm, rgb("b87158"), 0.34 * bell(v - 845.0, 22.0))
        arm *= (1 - 0.32 * bell(v - 750.0, 19.0))[..., None]
        neck = tint(rgb("b47b5c"), rgb("915e45"), smooth(419, 457, v))
        tendon = 4 * np.pi * u + 0.013 * (v - 875)
        volume = 0.059 * np.cos(tendon) * bell(v - 917, 68)
        hollow = bell(v - 838 + 8 * np.sin(tendon), 5.0) * np.cos(np.pi * u) ** 4
        branch = 236 * u - 112 + 11 * np.cos(v * 0.026) + 7 * np.cos(v * 0.066)
        vein = (bell(branch, 2.7) + 0.73 * bell(branch + 36 + 0.21 * (v - 917), 1.5)) * bell(v - 931, 66)
        arm *= (1 + volume - 0.18 * hollow)[..., None]
        arm = tint(arm, rgb("806556"), 0.14 * vein)
        crease = 1.43 * np.cos(3 * tendon + 0.4) + 0.76 * np.cos(4 * tendon - 0.29)
        arm += (2.36 * crease * bell(v - 894, 66) + 4.86 * fibre)[..., None]
        arm = tint(arm, WRIST, smooth(966, 998, v))
        arm = tint(arm, PALM, smooth(968, 991, v))
        muscle = bell(3.14 * u - 0.36 - (v - 410) * 0.017, 0.18)
        neck *= (1 - 0.10 * muscle * bell(v - 442, 21) - 0.22 * smooth(426, 411, v))[..., None]
        neck += fibre[..., None] * 3.1
        body = np.where((v > 502)[..., None], arm, neck)
        skin = np.where(sleeve_zone, smooth(749.5, 752.5, v), smooth(406.0, 410.0, v))
        image[:, base - 8 : base + 243] = np.clip(tint(top, body, skin), 0, 255)
    image[1014:, 1014:] = 255
    return atlas(Image.fromarray(image))


def rasterize(points, faces, coords):
    atlas = np.zeros((1024, 1024, 3))
    valid = np.zeros((1024, 1024), bool)
    for ix in faces:
        triangle = points[ix]
        tile = coords[ix] * 1024 - 0.5
        lo = np.maximum(0, np.ceil(tile.min(0)).astype(int))
        hi = np.minimum(1023, np.floor(tile.max(0)).astype(int))
        if (hi < lo).any():
            continue
        rows, cols = np.mgrid[lo[1] : hi[1] + 1, lo[0] : hi[0] + 1]
        axes = (tile[1:] - tile[0]).T
        if abs(np.linalg.det(axes)) < 1e-7:
            continue
        a, b = np.linalg.inv(axes) @ [cols.ravel() - tile[0, 0], rows.ravel() - tile[0, 1]]
        inside = (a >= -1e-5) & (b >= -1e-5) & (a + b <= 1.00001)
        yy, xx = rows.ravel()[inside], cols.ravel()[inside]
        atlas[yy, xx] = (
            triangle[0]
            + a[inside, None] * (triangle[1] - triangle[0])
            + b[inside, None] * (triangle[2] - triangle[0])
        )
        valid[yy, xx] = True
    nearest = distance_transform_edt(~valid, return_distances=False, return_indices=True)
    return atlas[valid], valid, nearest


def clothes(points, faces, uv, folder):
    glow_atlas(*rasterize(points, faces, uv), folder / "glow")
    outfits = folder / "kits"
    outfits.mkdir(exist_ok=True)
    for name in ("ember", "iris"):
        (outfits / (name + ".png")).write_bytes(png(paint(name)))
    return paint("lagoon")
