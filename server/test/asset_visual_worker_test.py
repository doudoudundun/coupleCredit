"""Synthetic asset mask contracts; real photo evaluation is recorded separately."""
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import numpy as np
from PIL import Image
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import asset_visual_worker as worker


class FakeSam:
    def __init__(self, *_args, **_kwargs):
        self.encode_ms = 1.0

    def predict(self, _box):
        mask = np.zeros((64, 64), dtype=bool)
        mask[12:52, 12:52] = True
        mask[25:39, 25:39] = False
        return mask, 0.95


class AssetVisualWorkerTest(unittest.TestCase):
    def test_mask_upscaling_keeps_holes_and_intersects_source_alpha(self):
        mask = np.ones((16, 16), dtype=bool)
        mask[6:10, 6:10] = False
        original_alpha = np.full((32, 32), 128, dtype=np.uint8)
        original_alpha[0:4, 0:4] = 0
        alpha = worker.subject_alpha(mask, original_alpha)
        self.assertEqual(int(alpha[16, 16]), 0)
        self.assertEqual(int(alpha[1, 1]), 0)
        self.assertEqual(int(alpha[8, 8]), 128)
        self.assertTrue(np.all(alpha <= original_alpha))

    def test_quality_rejects_empty_full_escaped_and_low_confidence_masks(self):
        box = [0.2, 0.2, 0.8, 0.8]
        empty = np.zeros((100, 100), dtype=np.uint8)
        self.assertEqual(worker.quality_reason(empty, box, 0.99), "MASK_TOO_SMALL")
        self.assertEqual(worker.quality_reason(np.ones_like(empty), box, 0.99), "MASK_COVERS_IMAGE")
        empty[5:45, 5:45] = 1
        self.assertEqual(worker.quality_reason(empty, [0.7, 0.7, 0.9, 0.9], 0.99), "PROMPT_COVERAGE_MISMATCH")
        self.assertEqual(worker.quality_reason(empty, box, 0.2), "LOW_CONFIDENCE")

    def test_real_alpha_and_hole_survive_worker_without_filling_or_black_background(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            rgb = np.full((128, 128, 4), [255, 255, 255, 255], dtype=np.uint8)
            rgb[24:104, 24:104, :3] = [20, 100, 220]
            rgb[30:40, 30:40, 3] = 0
            rgb[40:50, 40:50, 3] = 160
            Image.fromarray(rgb, "RGBA").save(root / "source.png")
            args = SimpleNamespace(image=root / "source.png", encoder=root / "enc", decoder=root / "dec", output_dir=root)
            job = {"batchId": "0123456789abcdef", "items": [{"itemId": "fedcba9876543210", "name": "杯子", "kcal": None, "box": [0.1, 0.1, 0.9, 0.9]}]}
            with patch.object(worker, "SamImage", FakeSam):
                payload = worker.run(args, job)
            self.assertEqual(payload["items"][0]["status"], "ready")
            output = np.asarray(Image.open(root / "mealv_0123456789abcdef_fedcba9876543210.png"))
            self.assertEqual(output.shape, (128, 128, 4))
            self.assertEqual(int(output[64, 64, 3]), 0)  # genuine handle hole
            self.assertEqual(int(output[32, 32, 3]), 0)  # source's own transparency
            self.assertEqual(int(output[45, 45, 3]), 160)
            self.assertEqual(int(output[10, 10, 3]), 0)
            self.assertEqual(int(np.count_nonzero(output[output[:, :, 3] == 0, :3])), 0)

    def test_near_color_uniform_fixture_is_rejected_instead_of_fake_success(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            image = np.full((128, 128, 3), 128, dtype=np.uint8)
            image[30:98, 30:98] = 130
            Image.fromarray(image, "RGB").save(root / "source.png")
            args = SimpleNamespace(image=root / "source.png", encoder=root / "enc", decoder=root / "dec", output_dir=root)
            job = {"batchId": "0123456789abcdef", "items": [{"itemId": "fedcba9876543210", "name": "物品", "kcal": None, "box": [0.1, 0.1, 0.9, 0.9]}]}
            with patch.object(worker, "SamImage", FakeSam):
                payload = worker.run(args, job)
            self.assertEqual(payload["items"][0]["reason"], "LOW_CONTRAST")
            self.assertEqual(payload["visual"]["status"], "unavailable")
            self.assertFalse((root / "mealv_0123456789abcdef_fedcba9876543210.png").exists())

    def test_bad_box_returns_unavailable_without_loading_model(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            Image.new("RGB", (64, 64), "black").save(root / "source.png")
            args = SimpleNamespace(image=root / "source.png", encoder=root / "enc", decoder=root / "dec", output_dir=root)
            job = {"batchId": "0123456789abcdef", "items": [{"itemId": "fedcba9876543210", "name": "物品", "kcal": None, "box": None}]}
            with patch.object(worker, "SamImage", side_effect=AssertionError("should not encode")):
                payload = worker.run(args, job)
            self.assertEqual(payload["items"][0]["status"], "unavailable")


if __name__ == "__main__":
    unittest.main()
