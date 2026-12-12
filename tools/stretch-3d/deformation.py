"""Encode pose corrections in a shared glTF skin with sparse morph targets."""

import numpy as np

from cycle import COUNT


def components(local, rank, tolerance):
    data = local.reshape(len(local), -1)
    vertices = np.ones(local.shape[1])
    frames = np.ones(len(local))
    for _ in range(3):
        sample = data * np.repeat(vertices, 3)
        gram = (sample @ sample.T) * np.outer(frames, frames)
        _, vectors = np.linalg.eigh(gram)
        basis = vectors[:, -rank:][:, ::-1] / frames[:, None]
        peak = basis[abs(basis).argmax(0), np.arange(rank)]
        tracks = basis / peak
        modes = (np.linalg.pinv(tracks) @ data).reshape(rank, -1, 3)
        modes[np.linalg.norm(modes, axis=2) < tolerance] = 0.0
        recovered = (tracks @ modes.reshape(rank, -1)).reshape(local.shape)
        error = np.linalg.norm(recovered - local, axis=2)
        vertices *= np.clip((error.max(0) / 0.00032) ** 0.68, 0.73, 3.0)
        frames *= np.clip((error.max(1) / 0.00038) ** 0.36, 0.78, 2.0)
    used = np.any(modes != 0.0, axis=(1, 2))
    return modes[used], tracks[:, used]


def encode(poses, points, bones, parts, motions):
    _, representative, weld = np.unique(points[0].round(6), axis=0, return_index=True, return_inverse=True)
    canonical = representative[weld]
    joint = bones[canonical]
    patch = np.char.rstrip(parts[canonical], "LR")
    bind = points[0]
    displacement = points[1:] - poses.position[1:, joint]
    rotation = poses.rotation[1:, joint]
    local = np.einsum("tnji,tnj->tni", rotation, displacement) + poses.rig.rest[joint] - bind
    groups = [
        (("seat", "leg", "foot"), 52),
        (("torso", "chest", "neck"), 62),
        (("arm",), 84),
        (("wrist", "hand"), 47),
    ]
    output = []
    weights = []
    for regions, rank in groups:
        selected = np.isin(patch, regions)
        compressed, w = components(local[:, selected], rank, 0.000036)
        block = np.zeros((len(compressed), len(bind), 3), dtype="f4")
        block[:, selected] = compressed
        output.append(block)
        weights.append(w)
    tracks = np.concatenate(weights, axis=1).astype("f4")
    modes = np.concatenate(output, axis=0)
    error = (tracks @ modes.reshape(len(modes), -1)).reshape(local.shape) - local
    peak = np.linalg.norm(error, axis=2).max()
    print(f"Maximum surface error {1000 * peak:.3f} mm with {len(modes)} corrective shapes", flush=True)
    if peak > 0.00065:
        raise ValueError("The encoded pose exceeds the surface error budget")
    for motion, keys in zip(motions.values(), tracks.reshape(-1, COUNT, len(modes)), strict=True):
        motion["weights"] = keys
    joints = np.zeros((len(joint), 4), int)
    joints[:, 0] = joint
    influence = np.zeros_like(joints, dtype=float)
    influence[:, 0] = 1.0
    return joints, influence, modes
