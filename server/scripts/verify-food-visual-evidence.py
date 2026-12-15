#!/usr/bin/env python3
"""Validate real demo artifacts without reading model weights or contacting any service."""
import argparse
import hashlib
import json
from pathlib import Path

import cv2
import numpy as np
from PIL import Image


def point_inside(anchor, contours):
    point = (float(anchor["x"]), float(anchor["y"]))
    for polygon in contours:
        if len(polygon) < 3:
            continue
        contour = np.array([[p["x"], p["y"]] for p in polygon], dtype=np.float32)
        if cv2.pointPolygonTest(contour, point, False) >= 0:
            return True
    return False


def verify(directory):
    directory = Path(directory).resolve()
    result_path = directory / "result.json"
    result = json.loads(result_path.read_text(encoding="utf-8"))
    evidence_kind = result.get("evidenceKind")
    assert evidence_kind in (
        "real-local-vlm-and-onnx", "cached-vlm-boxes-real-photo-real-onnx-replay"
    ), "not a declared real-ONNX result"
    if evidence_kind == "cached-vlm-boxes-real-photo-real-onnx-replay":
        assert result.get("vlmInvoked") is False, "cached boxes must not claim a new VLM invocation"
        cached = result.get("cachedResult") or {}
        digest = hashlib.sha256(Path(cached["path"]).read_bytes()).hexdigest()
        assert digest == cached.get("sha256"), "cached source has changed"
    assert not result.get("visualError"), "segmentation did not complete"
    original = Image.open(directory / "original.jpg").convert("RGB")
    original_rgb = np.asarray(original)
    expected_size = original.size
    items = []
    masks = []
    for item in result.get("items", []):
        visual = item.get("visual") or {}
        entry = {
            "itemId": item.get("itemId"),
            "name": item.get("name"),
            "status": visual.get("status"),
            "reason": visual.get("reason"),
        }
        if visual.get("status") == "ready":
            cutout_path = Path(visual["cutoutPath"])
            rgba = Image.open(cutout_path).convert("RGBA")
            assert rgba.size == expected_size, f"size mismatch: {cutout_path}"
            pixels = np.asarray(rgba)
            alpha = pixels[:, :, 3]
            assert int(alpha.min()) == 0 and int(alpha.max()) > 240, f"not a real alpha mask: {cutout_path}"
            assert np.count_nonzero(alpha == 0) > 0, f"opaque rectangle suspected: {cutout_path}"
            assert not np.any(pixels[alpha == 0, :3]), f"hidden background RGB: {cutout_path}"
            assert np.array_equal(pixels[alpha > 0, :3], original_rgb[alpha > 0]), f"foreground not from input photo: {cutout_path}"
            assert visual["cutoutUrl"].endswith(f"_{item['itemId']}.png")
            contours = visual.get("contours") or []
            assert contours and all(len(polygon) >= 3 for polygon in contours)
            assert all(0 <= p["x"] <= 1 and 0 <= p["y"] <= 1 for polygon in contours for p in polygon)
            assert point_inside(visual["anchor"], contours), f"anchor outside contour: {item['name']}"
            anchor_x = round(float(visual["anchor"]["x"]) * (expected_size[0] - 1))
            anchor_y = round(float(visual["anchor"]["y"]) * (expected_size[1] - 1))
            assert alpha[anchor_y, anchor_x] > 127, f"anchor outside actual alpha: {item['name']}"
            measured_ratio = float(np.count_nonzero(alpha > 127) / alpha.size)
            expected_ratio = float(visual["maskAreaRatio"])
            assert abs(measured_ratio - expected_ratio) < 0.01, (measured_ratio, expected_ratio)
            entry.update({
                "cutout": str(cutout_path),
                "alphaMin": int(alpha.min()),
                "alphaMax": int(alpha.max()),
                "transparentPixelRatio": round(float(np.count_nonzero(alpha == 0) / alpha.size), 6),
                "maskAreaRatio": expected_ratio,
                "contours": len(contours),
                "anchorInsideContour": True,
                "anchorInsideAlpha": True,
                "foregroundMatchesInput": True,
                "transparentRgbCleared": True,
            })
            masks.append((item["itemId"], alpha > 127))
        items.append(entry)
    overlap_checks = []
    for index, (first_id, first) in enumerate(masks):
        for second_id, second in masks[index + 1:]:
            intersection = int(np.count_nonzero(first & second))
            smaller = min(int(np.count_nonzero(first)), int(np.count_nonzero(second)))
            overlap = intersection / max(smaller, 1)
            assert overlap < 0.75, f"ambiguous masks passed as ready: {first_id}, {second_id}"
            overlap_checks.append({"itemIds": [first_id, second_id], "overlapOfSmaller": round(overlap, 6)})
    return {
        "directory": str(directory),
        "evidenceKind": result["evidenceKind"],
        "vlmInvoked": result.get("vlmInvoked", evidence_kind == "real-local-vlm-and-onnx"),
        "visionMs": result.get("visionMs"),
        "locationRetried": result.get("locationRetried"),
        "locationRetryFailed": result.get("locationRetryFailed"),
        "visual": result.get("visual"),
        "originalSize": list(expected_size),
        "items": items,
        "overlapChecks": overlap_checks,
        "readyCount": sum(item["status"] == "ready" for item in items),
        "degradedCount": sum(item["status"] != "ready" for item in items),
    }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("directories", nargs="+")
    parser.add_argument("--output", required=True)
    args = parser.parse_args()
    reports = [verify(directory) for directory in args.directories]
    payload = {
        "pixelContractPassed": True,
        "scope": "RGBA/geometry/timing only; semantic correctness still needs image review",
        "reports": reports,
        "readyItems": sum(report["readyCount"] for report in reports),
        "degradedItems": sum(report["degradedCount"] for report in reports),
    }
    output = Path(args.output)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({key: payload[key] for key in ["pixelContractPassed", "readyItems", "degradedItems"]}))


if __name__ == "__main__":
    main()
