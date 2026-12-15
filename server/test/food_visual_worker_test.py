"""Synthetic contract tests only; real-photo quality evidence lives in output/food-visual-20261026."""
import argparse
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace

import cv2
import numpy as np
from PIL import Image

SERVER = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SERVER / "scripts"))
import food_visual_worker as worker


class FoodVisualWorkerTest(unittest.TestCase):
    def test_mask_geometry_uses_real_contour_and_interior_anchor(self):
        mask = np.zeros((100, 100), dtype=np.uint8)
        cv2.circle(mask, (50, 50), 22, 1, -1)
        cleaned, reason = worker.clean_mask(mask, [0.2, 0.2, 0.8, 0.8])
        self.assertIsNone(reason)
        contours, anchor = worker.mask_geometry(cleaned)
        self.assertTrue(contours)
        self.assertAlmostEqual(anchor["x"], 0.50505, places=3)
        self.assertAlmostEqual(anchor["y"], 0.50505, places=3)
        for polygon in contours:
            for point in polygon:
                self.assertGreaterEqual(point["x"], 0)
                self.assertLessEqual(point["x"], 1)
                self.assertGreaterEqual(point["y"], 0)
                self.assertLessEqual(point["y"], 1)

    def test_quality_rejects_mask_escaping_small_prompt(self):
        mask = np.ones((100, 100), dtype=np.uint8)
        cleaned, reason = worker.clean_mask(mask, [0.4, 0.4, 0.5, 0.5])
        self.assertIsNone(cleaned)
        self.assertIsNotNone(reason)

    def test_uncertain_hollow_mask_is_rejected_without_filling_or_reselecting(self):
        mask = np.zeros((100, 100), dtype=np.uint8)
        mask[10:90, 10:90] = 1
        mask[16:84, 16:84] = 0
        self.assertGreater(worker.largest_enclosed_hole_ratio(mask), 0.7)
        cleaned, reason = worker.clean_mask(mask, [0.1, 0.1, 0.9, 0.9], predicted_iou=0.69)
        self.assertIsNone(cleaned)
        self.assertEqual(reason, "UNCERTAIN_HOLLOW_MASK")

        # A confidently segmented ring may have a real hole (bagel/onion ring).
        cleaned, reason = worker.clean_mask(mask, [0.1, 0.1, 0.9, 0.9], predicted_iou=0.94)
        self.assertIsNone(reason)
        self.assertEqual(int(cleaned[50, 50]), 0)
        self.assertGreater(int(np.count_nonzero(cleaned)), 0)

    def test_low_confidence_solid_mask_and_edge_connected_background_are_retained(self):
        mask = np.zeros((100, 100), dtype=np.uint8)
        mask[10:90, 10:90] = 1
        cleaned, reason = worker.clean_mask(mask, [0.1, 0.1, 0.9, 0.9], predicted_iou=0.5)
        self.assertIsNone(reason)
        self.assertIsNotNone(cleaned)
        mask[10:84, 16:84] = 0  # Open at the top: this is background, not a hole.
        self.assertEqual(worker.largest_enclosed_hole_ratio(mask), 0)

    def test_box_decoder_preserves_best_iou_candidate_and_reports_score(self):
        masks = np.full((1, 1, 3, 20, 20), -1, dtype=np.float32)
        masks[0, 0, 0, 1:3, 1:3] = 1
        masks[0, 0, 2, 5:15, 5:15] = 1
        scores = np.asarray([[[0.1, 0.2, 0.93]]], dtype=np.float32)
        inputs_seen = {}

        def decode(_names, inputs):
            inputs_seen.update(inputs)
            return [masks, scores]

        model = SimpleNamespace(
            decoder_input_names={"image_embeddings", "batched_point_coords", "batched_point_labels", "orig_im_size"},
            decoder_session=SimpleNamespace(run=decode),
        )
        embedding = {"image_embedding": np.zeros((1, 2)), "original_size": (20, 20)}
        result, score = worker.predict_box_mask(model, embedding, [0.1, 0.2, 0.8, 0.9], 20, 20)
        self.assertAlmostEqual(score, 0.93, places=6)
        np.testing.assert_array_equal(result, masks[0, 0, 2] > 0)
        np.testing.assert_array_equal(inputs_seen["batched_point_labels"], [[[2, 3]]])
        np.testing.assert_allclose(inputs_seen["batched_point_coords"], [[[[2, 4], [16, 18]]]])

    def test_cutout_has_transparent_background_and_feathered_nonrectangular_alpha(self):
        rgb = np.arange(80 * 80 * 3, dtype=np.uint32).reshape(80, 80, 3)
        rgb = (rgb % 251 + 1).astype(np.uint8)
        mask = np.zeros((80, 80), dtype=np.uint8)
        cv2.circle(mask, (40, 40), 20, 1, -1)
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "cutout.png"
            worker.save_cutout(rgb, mask, output)
            rgba = np.asarray(Image.open(output).convert("RGBA"))
        alpha = rgba[:, :, 3]
        self.assertEqual(int(alpha[0, 0]), 0)
        self.assertGreater(int(alpha[40, 40]), 240)
        self.assertGreater(len(np.unique(alpha)), 2)
        self.assertEqual(int(np.count_nonzero(alpha[0])), 0)
        self.assertEqual(int(np.count_nonzero(rgba[alpha == 0, :3])), 0)
        np.testing.assert_array_equal(rgba[alpha > 0, :3], rgb[alpha > 0])

    def test_real_mask_overlap_rejects_near_duplicates_and_containment(self):
        large = np.zeros((100, 100), dtype=np.uint8)
        large[10:90, 10:90] = 1
        near = large.copy()
        near[10, 10:90] = 0
        near[89, 10:90] = 1
        small = np.zeros((100, 100), dtype=np.uint8)
        small[30:50, 30:50] = 1
        containment = worker.mask_overlap_metrics(large, small)
        self.assertAlmostEqual(containment["overlapOfSmaller"], 1.0)
        self.assertLess(containment["iou"], 0.1)
        self.assertEqual(worker.ambiguous_mask_indexes([large, near]), {0, 1})
        self.assertEqual(worker.ambiguous_mask_indexes([large, small]), {0, 1})
        disjoint = np.zeros((100, 100), dtype=np.uint8)
        disjoint[0:5, 0:5] = 1
        self.assertEqual(worker.ambiguous_mask_indexes([large, disjoint]), set())

    def test_worker_boxes_require_actual_numbers(self):
        valid = [0.1, 0.1, 0.6, 0.7]
        self.assertEqual(worker.valid_box(valid), valid)
        for bad in (None, False, "", "0.1"):
            self.assertIsNone(worker.valid_box([0.1, bad, 0.6, 0.7]))

    def test_duplicate_box_group_is_rejected_without_loading_model(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            image = root / "meal.jpg"
            Image.new("RGB", (64, 64), "white").save(image)
            args = argparse.Namespace(
                image=image,
                encoder=root / "missing-encoder.onnx",
                decoder=root / "missing-decoder.onnx",
                output_dir=root,
                annotated=None,
                font=None,
                keep_local_paths=False,
            )
            job = {
                "batchId": "0011223344556677",
                "items": [
                    {"itemId": "0123456789abcdef", "name": "芦笋", "box": [0.1, 0.1, 0.8, 0.8]},
                    {"itemId": "fedcba9876543210", "name": "西兰花", "box": [0.1, 0.1, 0.8, 0.8]},
                ],
            }
            result = worker.run(args, job)
        self.assertEqual(result["visual"]["status"], "unavailable")
        self.assertEqual([item["reason"] for item in result["items"]], ["AMBIGUOUS_SHARED_BOX"] * 2)
        self.assertEqual(list(root.glob("mealv_*.png")), [])

    def test_exif_orientation_is_applied_before_normalized_geometry(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            image = root / "rotated.jpg"
            exif = Image.Exif()
            exif[274] = 6
            Image.new("RGB", (40, 20), "white").save(image, exif=exif)
            args = argparse.Namespace(
                image=image,
                encoder=root / "missing-encoder.onnx",
                decoder=root / "missing-decoder.onnx",
                output_dir=root,
                annotated=None,
                font=None,
                keep_local_paths=False,
            )
            result = worker.run(args, {"batchId": "0011223344556677", "items": []})
        self.assertEqual((result["imageWidth"], result["imageHeight"]), (20, 40))


if __name__ == "__main__":
    unittest.main()
