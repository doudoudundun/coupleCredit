"""Shared runtime geometry/alpha fixtures; real SAM evidence is separate."""
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch
import numpy as np
from PIL import Image
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'scripts'))
from local_vision_sam import SamImage, mask_geometry, save_alpha_cutout


class SharedSamTest(unittest.TestCase):
    def test_alpha_holes_original_rgb_and_atomic_write(self):
        with tempfile.TemporaryDirectory() as directory:
            rgb = np.full((64, 64, 3), 137, dtype=np.uint8)
            alpha = np.zeros((64, 64), dtype=np.uint8)
            alpha[8:56, 8:56] = 255
            alpha[24:40, 24:40] = 0
            alpha[8, 8:56] = 128
            path = Path(directory) / 'cutout.png'
            save_alpha_cutout(rgb, alpha, path)
            result = np.asarray(Image.open(path))
            self.assertEqual(int(result[30, 30, 3]), 0)
            self.assertEqual(int(result[10, 10, 0]), 137)
            self.assertTrue(np.all(result[result[:, :, 3] == 0, :3] == 0))
            self.assertEqual(int(result[8, 20, 3]), 128)
            self.assertEqual(len(list(Path(directory).iterdir())), 1)
            contours, anchor = mask_geometry((alpha > 127).astype(np.uint8))
            self.assertTrue(contours)
            x, y = round(anchor['x'] * 63), round(anchor['y'] * 63)
            self.assertGreater(int(alpha[y, x]), 127)

    def test_asset_original_size_and_alpha_survive_single_encode(self):
        encoded = []
        class Model:
            decoder_input_names = {'image_embeddings', 'batched_point_coords', 'batched_point_labels', 'orig_im_size'}
            def __init__(self, *args, **kwargs):
                self.decoder_session = SimpleNamespace(run=lambda *_: [np.ones((1, 1, 1, 32, 32)), np.ones((1, 1, 1))])
            def encode(self, image):
                encoded.append(image.copy())
                return {'image_embedding': np.zeros((1, 1)), 'original_size': np.asarray(image.shape[:2])}
        with tempfile.TemporaryDirectory() as directory, patch.dict(sys.modules, {'samexporter.efficient_sam_onnx': SimpleNamespace(EfficientSAMONNX=Model)}):
            rgba = np.full((1200, 1800, 4), 80, dtype=np.uint8)
            rgba[:, :, 3] = 255
            rgba[0:100, 0:100, 3] = 0
            path = Path(directory) / 'asset.png'
            Image.fromarray(rgba).save(path)
            image = SamImage(path, '/encoder', '/decoder', max_dimension=2048)
            first, score = image.predict([.1, .1, .9, .9])
            image.predict([.2, .2, .8, .8])
            self.assertEqual((image.width, image.height), (1800, 1200))
            self.assertEqual(first.shape, (1200, 1800))
            self.assertEqual(score, 1)
            self.assertEqual(len(encoded), 1)
            self.assertTrue(np.all(encoded[0][0, 0] == 255))
            self.assertEqual(int(image.source_alpha[0, 0]), 0)
            self.assertEqual(int(image.rgb[0, 0, 0]), 80)

    def test_invalid_alpha_shape_is_rejected_without_artifact(self):
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaises(ValueError):
                save_alpha_cutout(np.zeros((16, 16, 3), dtype=np.uint8), np.zeros((8, 8), dtype=np.uint8), Path(directory) / 'bad.png')
            self.assertEqual(list(Path(directory).iterdir()), [])


if __name__ == '__main__':
    unittest.main()
