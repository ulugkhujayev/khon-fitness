"""Fit the portrait, technical clothing and mat onto the solved motion."""

import numpy as np
from scipy.spatial.transform import Rotation

from anatomy import construct
from avatar_material import png
from binary_glb import Binary, mat
from cycle import COUNT
from deformation import encode
from geometry import normal, smooth
from kit import clothes, hand_material
from portrait import BODY_ROWS, portrait_material, rgb
from refine import refine
from stage import Stage


def linear(colors):
    c = np.clip(colors / 255, 0, 1)
    return np.where(c < 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def sparse(out, pos, count):
    keep = np.flatnonzero(np.any(pos != 0, axis=1))
    data = pos[keep].astype("<f4")
    return out.add(
        "accessors",
        {
            "componentType": 5126,
            "type": "VEC3",
            "count": count,
            "min": np.minimum(0, data.min(0)).tolist(),
            "max": np.maximum(0, data.max(0)).tolist(),
            "sparse": {
                "count": len(keep),
                "indices": {"bufferView": out.view(keep.astype("<u2").tobytes()), "componentType": 5123},
                "values": {"bufferView": out.view(data.tobytes())},
            },
        },
    )


def tracks(out, rig, motions, model, stage, inverse):
    clock = np.linspace(0.0, 1.0, COUNT)
    times = out.accessor(clock, "SCALAR", bounds=True)
    paths = sorted({target for data in motions.values() for target in data if target != "weights"})
    identity = np.broadcast_to([0.0, 0.0, 0.0, 1.0], (COUNT, 4))
    for key, motion in motions.items():
        channels = {
            (i, path): motion.get(
                (i, path), identity if path == "rotation" else np.broadcast_to(rig.delta[i], (COUNT, 3))
            )
            for i, path in paths
        }
        world = np.broadcast_to(np.eye(4), (COUNT, len(rig.names), 4, 4)).copy()
        world[:, :, :3, 3] = rig.delta
        for (i, path), values in channels.items():
            if path == "rotation":
                world[:, i, :3, :3] = Rotation.from_quat(values).as_matrix()
            else:
                world[:, i, :3, 3] = values
        for i, parent in enumerate(rig.parent):
            if parent >= 0:
                world[:, i] = world[:, parent] @ world[:, i]
        strengths = np.pad(motion["weights"], ((0, 0), (0, 2)))
        eye = motion[rig.index["LEye"], "rotation"]
        lids = np.rint(np.clip(50 + 2100 * eye[:, 0], 15, 210)).astype(int)
        strengths[:, -1] = lids * 0.001
        channels[model, "weights"] = strengths.ravel()
        result = {"name": key, "channels": [], "samplers": []}
        for (i, path), values in channels.items():
            acc = out.accessor(values, {"rotation": "VEC4", "translation": "VEC3", "weights": "SCALAR"}[path])
            result["channels"].append(
                {"sampler": len(result["samplers"]), "target": {"node": i, "path": path}}
            )
            result["samplers"].append({"input": times, "output": acc})
        result["extras"] = stage.metadata(key, world @ inverse, motion["weights"])
        result["extras"]["eyelids"] = lids.tolist()
        out.add("animations", result)


def finish(hands, rig, motions, head, folder):
    sample = [(key, i) for key in motions for i in range(COUNT)]
    poses, (points, faces, uv, bones, parts, color) = construct(hands, rig, motions, sample)
    points = refine(poses, points, faces, uv, parts)
    j, w, modes = encode(poses, points, bones, parts, motions)
    rest = points[0]
    albedo = hand_material(uv, parts, color)
    uv = uv / 1024
    atlas = clothes(rest, faces, uv, folder)
    shell = rest, normal(rest, faces), j, w, faces, albedo * [1 / 1024, BODY_ROWS / 1024**2], uv, color
    export(rig, motions, folder, shell, modes, atlas, head)


def export(rig, motions, folder, surface, modes, atlas, head):
    target = folder / "man.glb"
    p, n, j, w, f, uv, glow, body_color = surface
    hp, hf, blink = head.positions, head.faces, head.blink
    hc, portrait_coords = portrait_material(head, atlas)
    joint = rig.index["head"]
    offset = len(p)
    n = np.vstack([n, head.normals])
    join = np.flatnonzero((glow[:, 0] > 0.5) & (glow[:, 1] == 486 / 1024))
    p = np.vstack([p, hp])
    eye_skin = np.full(len(hp), joint)
    for name, mask in head.eyes():
        eye_skin[mask] = rig.index[name]
    if np.any(np.ptp(eye_skin[hf], axis=1)):
        raise ValueError("An eye shares a triangle with the face")
    hf = hf[np.argsort(eye_skin[hf[:, 0]], kind="stable")]
    f = np.vstack([f, hf + offset])
    matching = np.isclose(p[:, None, :], p[join], atol=1e-6, rtol=0).all(2).any(1)
    n[matching] = normal(p, f)[matching]
    tint = np.vstack([body_color, hc])
    color = np.column_stack([linear(tint), np.ones(len(p))])
    uv = np.vstack([uv, portrait_coords])
    glow = np.vstack([glow, np.full((len(hp), 2), 0.999)])
    j = np.vstack([j, np.pad(eye_skin[:, None], ((0, 0), (0, 3)))])
    w = np.vstack([w, np.tile([1.0, 0, 0, 0], (len(hp), 1))])
    j[w == 0] = 0
    out = Binary()
    for i, name in enumerate(rig.original):
        node = {"name": name, "translation": rig.delta[i].tolist()}
        children = np.flatnonzero(rig.parent == i).tolist()
        if children:
            node["children"] = children
        out.add("nodes", node)
    inv = np.tile(np.eye(4), (len(rig.names), 1, 1))
    inv[:, :3, 3] = -rig.rest
    out.add(
        "skins",
        dict(
            skeleton=0,
            joints=list(range(len(inv))),
            inverseBindMatrices=out.accessor(inv.transpose(0, 2, 1), "MAT4"),
        ),
    )
    model = out.add("nodes", dict(name="Sports_Male_01", mesh=0, skin=0))
    ground = out.add("nodes", dict(name="mat", mesh=1))
    out.doc["scenes"][0]["nodes"] = [0, model, ground]
    mask = out.texture("glow", (target.parent / "glow/hipflexor.png").read_bytes())
    albedo = out.texture("kit", png(atlas))
    material = dict(baseColorTexture=dict(index=albedo), metallicFactor=0.0, roughnessFactor=0.78)
    out.add(
        "materials",
        dict(
            name="Athlete",
            pbrMetallicRoughness=material,
            emissiveTexture=dict(index=mask, texCoord=1),
            emissiveFactor=linear(rgb("ff9f0a")).tolist(),
        ),
    )

    def attr(values, kind, component=5126, bounds=False, normalized=False):
        return out.accessor(values, kind, component, 34962, bounds, normalized)

    def indices(values):
        if values.max() >= 65535:
            raise ValueError("Mesh exceeds the index budget")
        return out.accessor(values.ravel(), "SCALAR", 5123, 34963)

    attributes = dict(
        POSITION=attr(p, "VEC3", bounds=True),
        NORMAL=attr(n, "VEC3"),
        TEXCOORD_0=attr(uv, "VEC2"),
        TEXCOORD_1=attr(glow, "VEC2"),
        COLOR_0=attr(np.rint(color * 65535), "VEC4", 5123, normalized=True),
        JOINTS_0=attr(j, "VEC4", 5121),
        WEIGHTS_0=attr(w, "VEC4"),
    )
    targets = [dict(POSITION=sparse(out, shape, len(p))) for shape in modes]
    x, y, z = p[:offset].T
    chest = smooth(1.03, 1.26, y) * (1 - smooth(1.36, 1.52, y)) * (1 - smooth(0.122, 0.176, abs(x)))
    chest *= smooth(-0.093, 0.02, z)
    breath = chest[:, None] * np.column_stack([x * 0.026, 0.0038 * np.ones_like(y), 0.043 * z])
    targets.append(dict(POSITION=sparse(out, breath, len(p))))
    targets.append(dict(POSITION=sparse(out, np.pad(blink, ((len(p) - len(hp), 0), (0, 0))), len(p))))
    names = [f"fit{i}" for i in range(len(modes))] + ["inhale", "blink"]
    primitive = dict(attributes=attributes, indices=indices(f), material=0, targets=targets)
    out.add(
        "meshes",
        dict(
            name="Sports_Male_01",
            primitives=[primitive],
            weights=[0.0] * len(targets),
            extras=dict(targetNames=names, portraitStart=offset, neckJoin=join.tolist()),
        ),
    )
    pad = mat()
    out.add(
        "materials",
        dict(
            name="Mat",
            pbrMetallicRoughness=dict(
                baseColorFactor=[*linear(rgb("344560")), 1.0], roughnessFactor=0.94, metallicFactor=0
            ),
        ),
    )
    ground = dict(POSITION=attr(pad.p, "VEC3", bounds=True), NORMAL=attr(pad.n, "VEC3"))
    out.add(
        "meshes", dict(name="mat", primitives=[dict(attributes=ground, indices=indices(pad.f), material=1)])
    )
    stage = Stage(p, j, w, modes, len(p) - len(hp), folder / "shade")
    tracks(out, rig, motions, model, stage, inv)
    out.write(target)
    print(f"{len(p)} vertices, {len(f)} triangles, {target.stat().st_size} bytes")
