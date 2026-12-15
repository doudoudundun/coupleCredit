"""Focused pixel-contract tests for the local food-visual evidence verifier."""
import hashlib
import importlib.util
import json
import tempfile
import unittest
from pathlib import Path

import numpy as np
from PIL import Image


SCRIPT = Path(__file__).resolve().parents[1] / "scripts" / "verify-food-visual-evidence.py"
SPEC = importlib.util.spec_from_file_location("verify_food_visual_evidence", SCRIPT)
verifier = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(verifier)


class FoodVisualEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)

    def tearDown(self):
        self.temp.cleanup()

    def make_fixture(self, *, item_count=1):
        """Write a tiny JPEG and valid cached-box ONNX replay result."""
        height = width = 64
        yy, xx = np.mgrid[:height, :width]
        rgb = np.stack((xx * 3, yy * 3, (xx + yy) * 2), axis=-1).clip(0, 255).astype(np.uint8)
        Image.fromarray(rgb, "RGB").save(self.root / "original.jpg", quality=95)
        # Use the pixels read back from JPEG: the verifier compares against these exact bytes.
        original = np.asarray(Image.open(self.root / "original.jpg").convert("RGB"))

        cached_path = self.root / "cached.json"
        cached_path.write_text('{"items": []}\n', encoding="utf-8")
        cached_sha = hashlib.sha256(cached_path.read_bytes()).hexdigest()

        cutout = self.root / "cutout.png"
        rgba = np.zeros((height, width, 4), dtype=np.uint8)
        rgba[16:48, 16:48, :3] = original[16:48, 16:48]
        rgba[16:48, 16:48, 3] = 255
        Image.fromarray(rgba, "RGBA").save(cutout)

        polygon = [
            {"x": 16 / (width - 1), "y": 16 / (height - 1)},
            {"x": 47 / (width - 1), "y": 16 / (height - 1)},
            {"x": 47 / (width - 1), "y": 47 / (height - 1)},
            {"x": 16 / (width - 1), "y": 47 / (height - 1)},
        ]
        items = []
        for index in range(item_count):
            item_id = f"item-{index}"
            items.append({
                "itemId": item_id,
                "name": f"food-{index}",
                "visual": {
                    "status": "ready",
                    "cutoutPath": str(cutout),
                    "cutoutUrl": f"/uploads/batch_{item_id}.png",
                    "contours": [polygon],
                    "anchor": {"x": 0.5, "y": 0.5},
                    "maskAreaRatio": (32 * 32) / (width * height),
                },
            })
        result = {
            "evidenceKind": "cached-vlm-boxes-real-photo-real-onnx-replay",
            "vlmInvoked": False,
            "cachedResult": {"path": str(cached_path), "sha256": cached_sha},
            "visual": {"status": "ready"},
            "items": items,
        }
        (self.root / "result.json").write_text(json.dumps(result), encoding="utf-8")
        return cached_path, cutout

    def read_result(self):
        path = self.root / "result.json"
        return json.loads(path.read_text(encoding="utf-8")), path

    def write_result(self, result, path):
        path.write_text(json.dumps(result), encoding="utf-8")

    def test_valid_cached_replay_passes_without_claiming_new_vlm(self):
        self.make_fixture()
        report = verifier.verify(self.root)
        self.assertFalse(report["vlmInvoked"])
        self.assertEqual(report["readyCount"], 1)
        self.assertTrue(report["items"][0]["foregroundMatchesInput"])
        self.assertTrue(report["items"][0]["transparentRgbCleared"])

    def test_changed_cached_source_hash_is_rejected(self):
        cached_path, _ = self.make_fixture()
        cached_path.write_text('{"items": ["changed"]}\n', encoding="utf-8")
        with self.assertRaisesRegex(AssertionError, "cached source has changed"):
            verifier.verify(self.root)

    def test_nonzero_rgb_in_transparent_pixel_is_rejected(self):
        _, cutout = self.make_fixture()
        rgba = np.asarray(Image.open(cutout).convert("RGBA")).copy()
        rgba[0, 0, :3] = (1, 2, 3)
        Image.fromarray(rgba, "RGBA").save(cutout)
        with self.assertRaisesRegex(AssertionError, "hidden background RGB"):
            verifier.verify(self.root)

    def test_foreground_rgb_different_from_jpeg_is_rejected(self):
        _, cutout = self.make_fixture()
        rgba = np.asarray(Image.open(cutout).convert("RGBA")).copy()
        rgba[32, 32, 0] ^= 1
        Image.fromarray(rgba, "RGBA").save(cutout)
        with self.assertRaisesRegex(AssertionError, "foreground not from input photo"):
            verifier.verify(self.root)

    def test_identical_ready_masks_are_rejected_as_ambiguous(self):
        self.make_fixture(item_count=2)
        with self.assertRaisesRegex(AssertionError, "ambiguous masks passed as ready"):
            verifier.verify(self.root)


if __name__ == "__main__":
    unittest.main()
