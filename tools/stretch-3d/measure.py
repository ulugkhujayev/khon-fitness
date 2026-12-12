"""Evaluate the exported accessors, animation and inverse bind matrices."""

import numpy as np
from scipy.sparse import csr_matrix
from scipy.spatial.transform import Rotation

from check import GLB


def array(glb, acc, normalized=False):
    a = glb.doc["accessors"][acc]
    data = np.array(glb.values(acc))
    if normalized and a.get("normalized"):
        data = data / {5121: 255, 5123: 65535}[a["componentType"]]
    return data


def sparse_modes(glb, prim):
    n = glb.doc["accessors"][prim["attributes"]["POSITION"]]["count"]
    targets = prim.get("targets", [])
    vertices = []
    values = []
    columns = []
    for i, target in enumerate(targets):
        acc = glb.doc["accessors"][target["POSITION"]]
        if "sparse" in acc and "bufferView" not in acc:
            change = acc["sparse"]
            ix = change["indices"]
            offsets = change["values"]
            fmt = {5121: "u1", 5123: "<u2", 5125: "<u4"}[ix["componentType"]]
            idx = np.frombuffer(glb.view(ix["bufferView"]), fmt, change["count"], ix.get("byteOffset", 0))
            delta = np.frombuffer(
                glb.view(offsets["bufferView"]), "<f4", len(idx) * 3, offsets.get("byteOffset", 0)
            )
        else:
            idx = np.arange(n)
            delta = array(glb, target["POSITION"]).ravel()
        vertices.append((idx[:, None].astype(int) * 3 + np.arange(3)).ravel())
        columns.append(np.full(len(delta), i))
        values.append(delta)
    if not targets:
        return csr_matrix((n * 3, 0))
    return csr_matrix(
        (np.concatenate(values), (np.concatenate(vertices), np.concatenate(columns))),
        shape=(n * 3, len(targets)),
    )


class Clip:
    def __init__(self, path, name="hipflexor"):
        self.glb = g = GLB(path)
        self.doc = d = g.doc
        self.parents = np.full(len(d["nodes"]), -1)
        for j, n in enumerate(d["nodes"]):
            for c in n.get("children", []):
                self.parents[c] = j
        self.skin = d["skins"][0]
        self.inv = array(g, self.skin["inverseBindMatrices"]).reshape(-1, 4, 4).transpose(0, 2, 1)
        self.rest_p = np.array([n.get("translation", [0.0, 0.0, 0.0]) for n in d["nodes"]])
        self.rest_q = np.array([n.get("rotation", [0.0, 0.0, 0.0, 1.0]) for n in d["nodes"]])
        clip = next(a for a in d["animations"] if a["name"] == name)
        self.tracks = []
        for channel in clip["channels"]:
            s = clip["samplers"][channel["sampler"]]
            self.tracks.append((channel["target"], array(g, s["input"]).ravel(), array(g, s["output"])))
        self.shapes = {}
        self.indices = {}
        self.parts = {}
        for n in d["nodes"]:
            if "skin" not in n:
                continue
            prim = d["meshes"][n["mesh"]]["primitives"][0]
            indices = array(g, prim["indices"]).ravel() if "indices" in prim else slice(None)
            self.indices[n["name"]] = indices
            a = prim["attributes"]
            self.parts[n["name"]] = (
                array(g, a["POSITION"]),
                array(g, a["JOINTS_0"]),
                array(g, a["WEIGHTS_0"], True),
            )
            self.shapes[n["name"]] = sparse_modes(g, prim)

    def transforms(self, time):
        pos = self.rest_p.copy()
        quat = self.rest_q.copy()
        if time is not None:
            for target, ts, values in self.tracks:
                if target["path"] == "weights":
                    continue
                i = min(len(ts) - 2, max(0, int(np.searchsorted(ts, time) - 1)))
                t = np.clip((time - ts[i]) / (ts[i + 1] - ts[i]), 0, 1)
                a, b = values[i : i + 2]
                if target["path"] == "translation":
                    pos[target["node"]] = a + (b - a) * t
                elif target["path"] == "rotation":
                    if a @ b < 0:
                        b = -b
                    theta = np.arccos(np.clip(a @ b, -1, 1))
                    if theta < 0.001:
                        q = a + (b - a) * t
                    else:
                        q = (np.sin(theta * (1 - t)) * a + np.sin(theta * t) * b) / np.sin(theta)
                    quat[target["node"]] = q / np.linalg.norm(q)
        local = np.tile(np.eye(4), (len(pos), 1, 1))
        local[:, :3, :3] = Rotation.from_quat(quat).as_matrix()
        local[:, :3, 3] = pos
        global_matrices = {}

        def world(j):
            if j not in global_matrices:
                k = self.parents[j]
                global_matrices[j] = local[j] if k < 0 else world(k) @ local[j]
            return global_matrices[j]

        return np.stack([world(j) for j in self.skin["joints"]]) @ self.inv

    def points(self, mat, time=None):
        result = {}
        weights = {}
        if time is not None:
            for target, ts, values in self.tracks:
                if target["path"] == "weights":
                    name = self.doc["nodes"][target["node"]]["name"]
                    weights[name] = [np.interp(time, ts, column) for column in values.reshape(len(ts), -1).T]
        for name, (p, j, w) in self.parts.items():
            if name in weights:
                p = p + (self.shapes[name] @ weights[name]).reshape(p.shape)
            out = np.zeros_like(p)
            for slot in range(4):
                if not np.any(w[:, slot]):
                    continue
                xf = mat[j[:, slot]]
                out += w[:, slot, None] * (np.einsum("nij,nj->ni", xf[:, :3, :3], p) + xf[:, :3, 3])
            result[name] = out
        return result
