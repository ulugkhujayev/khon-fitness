"""Exercise the player checks on modified copies of the packaged model."""

import shutil
import struct
import tempfile
import unittest
from pathlib import Path

import numpy as np

from binary_glb import Binary
from check import GLB, check_player
from measure import Clip
from sources import OUTPUT, WORK, disk_guard
from surface_check import Playback, check_topology, crossing_probe, interpolate
from verify_poses import check_pose


class PlayerTest(unittest.TestCase):
    def setUp(self):
        disk_guard()
        WORK.mkdir(exist_ok=True, parents=True)
        folder = tempfile.TemporaryDirectory(dir=WORK)
        self.addCleanup(folder.cleanup)
        self.copy = Path(folder.name)
        self.glb = GLB(OUTPUT / "man.glb")
        self.clips = {a["name"]: a for a in self.glb.doc["animations"]}

    def test_each_release_has_its_own_path_and_closes_the_loop(self):
        for name, clip in self.clips.items():
            with self.subTest(name=name):
                times = clip["extras"]["keyTimes"]
                self.assertEqual(61, len(times))
                model = Clip(OUTPUT / "man.glb", name)
                joints = np.stack(
                    [model.transforms(t) @ np.linalg.inv(model.inv) for t in np.arange(61) / 60]
                )
                np.testing.assert_allclose(joints[0], joints[-1], atol=1e-6)
                delta = joints[:30, :, :3, 3] - joints[:30:-1, :, :3, 3]
                separation = np.linalg.norm(delta, axis=2).max(axis=1)
                self.assertGreater(np.median(separation), 0.008, name)
                self.assertGreater(separation.max(), 0.020, name)

    def test_changing_tempo_does_not_disguise_a_reversed_entry(self):
        clip = self.clips["hipflexor"]
        times = clip["extras"]["keyTimes"]
        times[45] = (times[44] + times[45]) // 2
        data = bytearray(self.glb.bin)
        for track in clip["channels"]:
            out = clip["samplers"][track["sampler"]]["output"]
            index = self.glb.doc["accessors"][out]["bufferView"]
            view = self.glb.doc["bufferViews"][index]
            stride = view["byteLength"] // 61
            offset = view.get("byteOffset", 0)
            for frame in range(31, 61):
                start = offset + (60 - frame) * stride
                end = offset + frame * stride
                data[end : end + stride] = data[start : start + stride]
        self.glb.bin = memoryview(data)
        with self.assertRaisesRegex(ValueError, "release repeats the entry: hipflexor"):
            check_player(self.glb, OUTPUT)

    def test_reordered_channels_cannot_hide_a_duplicate(self):
        source = self.clips["hipflexor"]
        duplicate = self.clips["wgs"]
        duplicate["channels"] = source["channels"][::-1]
        duplicate["samplers"] = source["samplers"]
        with self.assertRaisesRegex(ValueError, "duplicate motion: wgs"):
            check_player(self.glb, OUTPUT)

    def test_distinct_shirts(self):
        shutil.copytree(OUTPUT / "kits", self.copy / "kits")
        shutil.copyfile(self.copy / "kits/ember.png", self.copy / "kits/iris.png")
        with self.assertRaisesRegex(ValueError, "duplicate outfit"):
            check_player(self.glb, self.copy)

    def test_repeated_key_time(self):
        keys = self.clips["plow"]["extras"]["keyTimes"]
        keys[15] = keys[14]
        with self.assertRaisesRegex(ValueError, "invalid pacing: plow"):
            check_player(self.glb, OUTPUT)

    def test_a_wrong_eyelid_track_is_rejected(self):
        self.clips["hipflexor"]["extras"]["eyelids"][45] += 1
        with self.assertRaisesRegex(ValueError, "inconsistent eyelids: hipflexor"):
            check_player(self.glb, OUTPUT)

    def test_a_shadow_cannot_replace_the_three_light_channels(self):
        first = next(iter(self.clips))
        (self.copy / "light").mkdir()
        (self.copy / "kits").symlink_to(OUTPUT / "kits")
        wrong_image = OUTPUT / "shade" / (first + ".png")
        shutil.copyfile(wrong_image, self.copy / "light" / wrong_image.name)
        with self.assertRaisesRegex(ValueError, "invalid vertex lighting"):
            check_player(self.glb, self.copy)

    def test_skip_one_duplicate_at_the_neck_is_rejected(self):
        mesh = self.glb.doc["meshes"][0]
        mesh["extras"]["neckJoin"].pop(0)
        with self.assertRaisesRegex(ValueError, "neck attachment"):
            check_player(self.glb, OUTPUT)

    def test_glow_coordinates_cannot_replace_the_face(self):
        attrs = self.glb.doc["meshes"][0]["primitives"][0]["attributes"]
        attrs["TEXCOORD_0"] = attrs["TEXCOORD_1"]
        with self.assertRaisesRegex(ValueError, "portrait texture"):
            check_player(self.glb, OUTPUT)

    def test_an_open_neck_at_the_head_is_rejected(self):
        mesh = self.glb.doc["meshes"][0]
        index = mesh["extras"]["neckJoin"][4]
        attrs = mesh["primitives"][0]["attributes"]
        acc = self.glb.doc["accessors"][attrs["POSITION"]]
        offset = self.glb.doc["bufferViews"][acc["bufferView"]].get("byteOffset", 0) + 12 * index
        data = bytearray(self.glb.bin)
        struct.pack_into("<f", data, offset, 0.074)
        self.glb.bin = memoryview(data)
        with self.assertRaisesRegex(ValueError, "open neck"):
            check_player(self.glb, OUTPUT)

    def test_corrective_cannot_move_a_neck_anchor(self):
        mesh = self.glb.doc["meshes"][0]
        pin = mesh["extras"]["neckJoin"][0]
        target = mesh["primitives"][0]["targets"][0]["POSITION"]
        sparse = self.glb.doc["accessors"][target]["sparse"]
        view = self.glb.doc["bufferViews"][sparse["indices"]["bufferView"]]
        data = bytearray(self.glb.bin)
        struct.pack_into("<H", data, view.get("byteOffset", 0), pin)
        self.glb.bin = memoryview(data)
        with self.assertRaisesRegex(ValueError, "moving neck attachment"):
            check_player(self.glb, OUTPUT)

    def test_shadow_matches_its_clip(self):
        for directory in ("kits", "light"):
            (self.copy / directory).symlink_to(OUTPUT / directory)
        (self.copy / "shade").mkdir()
        first, other = list(self.clips)[:2]
        shutil.copyfile(OUTPUT / "shade" / f"{other}.png", self.copy / "shade" / f"{first}.png")
        with self.assertRaisesRegex(ValueError, "invalid mat shadow"):
            check_player(self.glb, self.copy)

    def test_a_torn_body_is_rejected(self):
        surface = Playback(OUTPUT / "man.glb", "fold")
        with self.assertRaisesRegex(ValueError, "neck opening"):
            check_topology(surface.body[0], surface.faces[1 : surface.head_start])

    def test_a_collapsed_sleeve_crosses_the_upper_arm(self):
        surface = Playback(OUTPUT / "man.glb", "hipflexor")
        probe = crossing_probe(self.copy)
        points = next(surface.sample(14, 0.5))
        self.assertIsNone(surface.crossing(probe, points))
        sleeve = surface.rings[surface.labels.index("sleeveR at 746")]
        arm = surface.rings[surface.labels.index("armR at 781")]
        points[sleeve[3]] = points[arm].mean(0)
        self.assertIn("cross near", surface.crossing(probe, points))

    def test_interpolated_surface_stays_between_neighboring_keys(self):
        keys = np.array([[0.0, 1.0], [1.0, 2.0], [1.001, 1.99], [9.0, -8.0]])
        values = np.stack([interpolate(keys, 1, t) for t in np.linspace(0, 1, 33)])
        np.testing.assert_equal(values[[0, -1]], keys[1:3])
        self.assertTrue((np.diff(values[:, 0]) >= 0).all())
        self.assertTrue((np.diff(values[:, 1]) <= 0).all())

    def sliding_root(self, frames):
        clip = self.clips["hipflexor"]
        root = self.glb.doc["skins"][0]["skeleton"]
        target = {"node": root, "path": "translation"}
        track = next(c for c in clip["channels"] if c["target"] == target)
        output = clip["samplers"][track["sampler"]]["output"]
        index = self.glb.doc["accessors"][output]["bufferView"]
        start = self.glb.doc["bufferViews"][index].get("byteOffset", 0)
        model = Binary()
        model.doc = self.glb.doc
        model.buf = bytearray(self.glb.bin)
        for frame, distance in frames:
            offset = start + frame * 12
            (x,) = struct.unpack_from("<f", model.buf, offset)
            struct.pack_into("<f", model.buf, offset, x + 0.001 * distance)
        path = self.copy / "sliding.glb"
        model.write(path)
        return path

    def test_slide_on_a_planted_foot(self):
        path = self.sliding_root((i, i) for i in range(31))
        self.assertIn("L_Foot drift 30.0 mm", check_pose(path, "hipflexor"))

    def test_slide_during_the_return_only(self):
        path = self.sliding_root((i, 15 - abs(i - 45)) for i in range(31, 60))
        errors = check_pose(path, "hipflexor")
        self.assertIn("return L_Foot drift 15.0 mm", errors)
        self.assertTrue(all(message.startswith("return ") for message in errors))

    def test_a_jump_between_loops_is_rejected(self):
        path = self.sliding_root([(60, 7)])
        with self.assertRaisesRegex(ValueError, "open cycle: hipflexor"):
            check_player(GLB(path), OUTPUT)


if __name__ == "__main__":
    unittest.main()
