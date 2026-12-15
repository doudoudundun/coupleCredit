"""Shared bounded SAM image session; domain-specific mask policy stays in workers."""
import os
from pathlib import Path
import time
import cv2
import numpy as np
from PIL import Image, ImageOps


class SamImage:
    def __init__(self, image_path, encoder_path, decoder_path, max_dimension=1024):
        from samexporter.efficient_sam_onnx import EfficientSAMONNX
        if max_dimension not in (1024, 2048):
            raise ValueError("UNSUPPORTED_IMAGE_BOUND")
        with Image.open(image_path) as source:
            if source.width * source.height > 32 * 1024 * 1024:
                raise ValueError("IMAGE_TOO_LARGE")
            image = ImageOps.exif_transpose(source).convert("RGBA")
            image.thumbnail((max_dimension, max_dimension), Image.Resampling.LANCZOS)
            self.rgb = np.asarray(image.convert("RGB")).copy()
            self.source_alpha = np.asarray(image.getchannel("A")).copy()
            background = Image.new("RGBA", image.size, (255, 255, 255, 255))
            background.alpha_composite(image)
            model_rgb = np.asarray(background.convert("RGB"))
        self.height, self.width = self.rgb.shape[:2]
        if min(self.width, self.height) < 16:
            raise ValueError("IMAGE_TOO_SMALL")
        self.model = EfficientSAMONNX(str(encoder_path), str(decoder_path), providers="cpu")
        started = time.perf_counter()
        # EfficientSAM's encoder internally uses 1024; original_size preserves this image's geometry.
        self.embedding = self.model.encode(cv2.cvtColor(model_rgb, cv2.COLOR_RGB2BGR))
        self.encode_ms = round((time.perf_counter() - started) * 1000, 1)

    def predict(self, box):
        if (not isinstance(box, (list, tuple)) or len(box) != 4
                or any(isinstance(x, bool) or not isinstance(x, (int, float)) or not np.isfinite(x) or x < 0 or x > 1 for x in box)
                or box[2] <= box[0] or box[3] <= box[1]):
            raise ValueError("INVALID_BOX")
        x0, y0, x1, y1 = box
        inputs = {
            "image_embeddings": self.embedding["image_embedding"],
            "batched_point_coords": np.asarray([[[[x0 * self.width, y0 * self.height], [x1 * self.width, y1 * self.height]]]], dtype=np.float32),
            "batched_point_labels": np.asarray([[[2, 3]]], dtype=np.float32),
            "orig_im_size": np.asarray(self.embedding["original_size"], dtype=np.int64),
        }
        if self.model.decoder_input_names - inputs.keys():
            raise ValueError("UNSUPPORTED_DECODER_INPUTS")
        masks, scores = self.model.decoder_session.run(None, {key: inputs[key] for key in self.model.decoder_input_names})[:2]
        if masks.ndim != 5 or scores.ndim != 3 or masks.shape[:3] != scores.shape or masks.shape[:2] != (1, 1) or not masks.shape[2] or not np.all(np.isfinite(scores)):
            raise ValueError("INVALID_DECODER_OUTPUT")
        best = int(np.argmax(scores[0, 0]))
        mask = masks[0, 0, best] > 0
        if mask.shape != (self.height, self.width):
            mask = cv2.resize(mask.astype(np.uint8), (self.width, self.height), interpolation=cv2.INTER_NEAREST) > 0
        return mask, float(scores[0, 0, best])


def mask_geometry(mask):
    mask = np.asarray(mask, dtype=np.uint8)
    height, width = mask.shape
    def point(x, y):
        return {"x": round(float(np.clip(x / max(width - 1, 1), 0, 1)), 5), "y": round(float(np.clip(y / max(height - 1, 1), 0, 1)), 5)}
    contours, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    polygons = []
    for contour in sorted(contours, key=cv2.contourArea, reverse=True)[:6]:
        if cv2.contourArea(contour) < 5:
            continue
        approx = cv2.approxPolyDP(contour, 1.2, True).reshape(-1, 2)
        if len(approx) > 80:
            approx = approx[np.linspace(0, len(approx) - 1, 80, dtype=int)]
        if len(approx) >= 3:
            polygons.append([point(int(p[0]), int(p[1])) for p in approx])
    if not polygons:
        return None, None
    _, _, _, anchor = cv2.minMaxLoc(cv2.distanceTransform(mask, cv2.DIST_L2, 3))
    return polygons, point(*anchor)


def save_alpha_cutout(rgb, alpha, path):
    rgb, alpha = np.asarray(rgb), np.asarray(alpha)
    if rgb.dtype != np.uint8 or alpha.dtype != np.uint8 or rgb.ndim != 3 or rgb.shape[2] != 3 or rgb.shape[:2] != alpha.shape:
        raise ValueError("INVALID_RGBA")
    rgba = np.dstack((rgb, alpha))
    rgba[alpha == 0, :3] = 0
    path = Path(path)
    temporary = path.with_name("." + path.name + "." + os.urandom(8).hex() + ".part.png")
    try:
        Image.fromarray(rgba, "RGBA").save(temporary, optimize=True)
        os.replace(temporary, path)
    finally:
        if temporary.exists():
            temporary.unlink()
