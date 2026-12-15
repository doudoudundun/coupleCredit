#!/usr/bin/env python3
"""Asset-only SAM segmentation, keeping source alpha and full bounded resolution."""
import argparse
import json
import math
import re
import sys
import time
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageOps

from local_vision_sam import SamImage, mask_geometry, save_alpha_cutout

cv2.setNumThreads(1)
ID_PATTERN = re.compile(r"^[a-f0-9]{16}$")


def valid_box(value):
    if not isinstance(value, list) or len(value) != 4:
        return None
    if any(isinstance(v, bool) or not isinstance(v, (int, float)) or not math.isfinite(v) or v < 0 or v > 1 for v in value):
        return None
    x0, y0, x1, y1 = value
    if x1 - x0 < 0.008 or y1 - y0 < 0.008 or (x1 - x0) * (y1 - y0) < 0.00015:
        return None
    return [round(float(v), 5) for v in value]


def quality_reason(mask, box, score):
    """Reject empty, image-sized, escaped and low-confidence masks; never fill holes."""
    if not math.isfinite(score) or score < 0.75:
        return "LOW_CONFIDENCE"
    height, width = mask.shape
    area = int(np.count_nonzero(mask))
    ratio = area / (width * height)
    if ratio < 0.001:
        return "MASK_TOO_SMALL"
    if ratio > 0.985:
        return "MASK_COVERS_IMAGE"
    x0, y0, x1, y1 = box
    # A little padding accommodates a subject crossing a predicted box edge.
    px = (x1 - x0) * 0.08
    py = (y1 - y0) * 0.08
    left = max(0, int((x0 - px) * width))
    right = min(width, int(math.ceil((x1 + px) * width)))
    top = max(0, int((y0 - py) * height))
    bottom = min(height, int(math.ceil((y1 + py) * height)))
    inside = int(np.count_nonzero(mask[top:bottom, left:right]))
    coverage = area / max((x1 - x0) * (y1 - y0) * width * height, 1)
    if inside / area < 0.75 or coverage < 0.018 or coverage > 1.8:
        return "PROMPT_COVERAGE_MISMATCH"
    return None


def subject_alpha(raw_mask, source_alpha):
    """Upsample only the model mask, then intersect with the original PNG alpha."""
    height, width = source_alpha.shape
    mask = cv2.resize(np.asarray(raw_mask, dtype=np.float32), (width, height), interpolation=cv2.INTER_LINEAR)
    mask = np.clip(np.rint(mask * 255), 0, 255).astype(np.uint16)
    return ((mask * source_alpha.astype(np.uint16) + 127) // 255).astype(np.uint8)


def run(args, job):
    started = time.perf_counter()
    batch_id = str(job.get("batchId") or "")
    items = job.get("items")
    if not ID_PATTERN.fullmatch(batch_id) or not isinstance(items, list) or len(items) != 1:
        raise ValueError("INVALID_ASSET_JOB")
    item = items[0]
    if not isinstance(item, dict) or not ID_PATTERN.fullmatch(str(item.get("itemId") or "")):
        raise ValueError("INVALID_ITEM_ID")
    if not isinstance(item.get("name"), str) or not item["name"].strip() or item.get("kcal") is not None:
        raise ValueError("INVALID_ITEM")
    with Image.open(args.image) as source:
        if source.width * source.height > 32 * 1024 * 1024:
            raise ValueError("IMAGE_TOO_LARGE")
        image = ImageOps.exif_transpose(source).convert("RGBA")
        image.thumbnail((2048, 2048), Image.Resampling.LANCZOS)
        rgba = np.asarray(image).copy()
    height, width = rgba.shape[:2]
    if min(width, height) < 16:
        raise ValueError("IMAGE_TOO_SMALL")
    result = {"itemId": item["itemId"], "name": item["name"], "kcal": None}
    box = valid_box(item.get("box"))
    encode_ms = 0
    if box is None:
        result.update(status="unavailable", reason="BOX_MISSING_OR_INVALID")
    else:
        try:
            model = SamImage(args.image, args.encoder, args.decoder, max_dimension=1024)
            encode_ms = model.encode_ms
            decode_started = time.perf_counter()
            raw_mask, score = model.predict(box)
            alpha = subject_alpha(raw_mask, rgba[:, :, 3])
            mask = (alpha > 127).astype(np.uint8)
            reason = quality_reason(mask, box, score)
            # An almost uniformly colored opaque image has no observable subject
            # boundary, regardless of a confident-looking model score.
            if reason is None and np.all(rgba[:, :, 3] == 255):
                sample = rgba[::max(1, height // 128), ::max(1, width // 128), :3].astype(np.int16)
                if int(np.max(np.ptp(sample, axis=(0, 1)))) < 6:
                    reason = "LOW_CONTRAST"
            if reason:
                result.update(status="rejected", reason=reason)
            else:
                contours, anchor = mask_geometry(mask)
                if not contours or not anchor:
                    result.update(status="rejected", reason="CONTOUR_EMPTY")
                else:
                    filename = f"mealv_{batch_id}_{item['itemId']}.png"
                    args.output_dir.mkdir(parents=True, exist_ok=True)
                    save_alpha_cutout(rgba[:, :, :3], alpha, args.output_dir / filename)
                    result.update(status="ready", visual={
                        "version": 1, "status": "ready", "source": "efficientsam_ti",
                        "box": box, "anchor": anchor, "contours": contours,
                        "cutoutUrl": f"/uploads/{filename}", "imageWidth": width, "imageHeight": height,
                        "maskAreaRatio": round(float(np.count_nonzero(mask) / (width * height)), 6),
                    }, decodeMs=round((time.perf_counter() - decode_started) * 1000, 1))
        except Exception as error:
            result.update(status="rejected", reason="SEGMENTATION_FAILED", detail=str(error)[:160])
    ready = result.get("status") == "ready"
    return {"ok": True, "visual": {
        "status": "ready" if ready else "unavailable", "reason": None if ready else "NO_USABLE_LOCATION",
        "model": "efficientsam_ti" if box is not None else None, "encodeMs": encode_ms,
        "elapsedMs": round((time.perf_counter() - started) * 1000, 1),
    }, "items": [result], "imageWidth": width, "imageHeight": height}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--encoder", type=Path, required=True)
    parser.add_argument("--decoder", type=Path, required=True)
    parser.add_argument("--image", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    args = parser.parse_args()
    try:
        payload = run(args, json.load(sys.stdin))
        json.dump(payload, sys.stdout, ensure_ascii=False, separators=(",", ":"))
        sys.stdout.write("\n")
    except Exception as error:
        json.dump({"ok": False, "error": str(error)[:300]}, sys.stderr, ensure_ascii=False)
        sys.stderr.write("\n")
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
