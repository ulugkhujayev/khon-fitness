import io

import numpy as np
from PIL import Image


def png(image):
    data = io.BytesIO()
    image.save(data, format="PNG")
    return data.getvalue()


def muscles():
    hamstrings = [([sign * 0.105, 0.71, -0.075], [0.088, 0.24, 0.07]) for sign in [-1, 1]]
    back = [([0, 1.22, -0.105], [0.18, 0.23, 0.075])]
    hips = [([-0.095, 0.93, 0.088], [0.081, 0.12, 0.060])]
    return {
        "hipflexor": hips,
        "wgs": hips + [([0.11, 0.90, -0.07], [0.12, 0.14, 0.085])],
        "ninety": [([0.12, 0.90, -0.075], [0.11, 0.12, 0.08])],
        "catcow": [([0, 1.105, -0.085], [0.15, 0.165, 0.067])],
        "fold": hamstrings,
        "elephant": [
            ([sign * center, height, back], radii)
            for sign in (-1, 1)
            for center, height, back, radii in (
                (0.105, 0.68, -0.063, [0.077, 0.20, 0.064]),
                (0.112, 0.352, -0.056, [0.060, 0.13, 0.044]),
            )
        ],
        "plow": back + hamstrings,
        "needle": [([0.18, 1.41, -0.06], [0.14, 0.11, 0.09])],
        "shoulderir": [([0.205, 1.43, -0.04], [0.095, 0.10, 0.085])],
    }


def glow_atlas(samples, valid, nearest, folder):
    folder.mkdir(parents=True, exist_ok=True)
    for name, regions in muscles().items():
        strength = np.zeros(len(samples))
        for center, radii in regions:
            distance = np.sum(((samples - center) / radii) ** 2, axis=-1)
            strength = np.maximum(strength, np.exp(-1.5 * distance))
        mask = np.zeros((1024, 1024), dtype=np.uint8)
        mask[valid] = np.rint(238 * strength).astype(np.uint8)
        mask = mask[tuple(nearest)]
        mask[-10:, -10:] = 0
        (folder / (name + ".png")).write_bytes(png(Image.fromarray(mask)))
