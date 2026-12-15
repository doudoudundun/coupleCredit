#!/usr/bin/env python3
"""Prompted EfficientSAM food segmentation; local files only, JSON via stdin/stdout."""

import argparse
import json
import math
import os
import re
import sys
import time
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageEnhance, ImageFont, ImageOps
from local_vision_sam import SamImage, save_alpha_cutout

cv2.setNumThreads(1)

ID_PATTERN = re.compile(r"^[a-f0-9]{16}$")
PALETTE = ["#00A889", "#F06B4F", "#3478F6", "#A354D9", "#D89500", "#DB4777"]


def fail(message):
    raise ValueError(message)


def valid_box(raw):
    if not isinstance(raw, list) or len(raw) != 4:
        return None
    if any(isinstance(value, bool) or not isinstance(value, (int, float)) for value in raw):
        return None
    box = [float(value) for value in raw]
    if not all(math.isfinite(value) for value in box):
        return None
    if any(value < 0 or value > 1 for value in box):
        return None
    x0, y0, x1, y1 = box
    if x1 - x0 < 0.008 or y1 - y0 < 0.008:
        return None
    if (x1 - x0) * (y1 - y0) < 0.00015:
        return None
    return box


MASK_OVERLAP_OF_SMALLER_LIMIT = 0.75
# A low predicted IoU and a mask dominated by an enclosed hole together indicate
# uncertainty (for example, a meal box rim with its food omitted). Neither low
# confidence alone nor a genuine high-confidence ring is a reason to reject.
UNCERTAIN_MASK_IOU_LIMIT = 0.8
DOMINANT_HOLE_RATIO_LIMIT = 0.55


def largest_enclosed_hole_ratio(mask):
    """Measure missing interior, excluding background connected to an image edge."""
    foreground = int(np.count_nonzero(mask))
    height, width = mask.shape
    count, _, stats, _ = cv2.connectedComponentsWithStats((mask == 0).astype(np.uint8), 8)
    largest_hole = 0
    for label in range(1, count):
        x, y, component_width, component_height, area = stats[label]
        if x > 0 and y > 0 and x + component_width < width and y + component_height < height:
            largest_hole = max(largest_hole, int(area))
    return largest_hole / max(foreground + largest_hole, 1)


def predict_box_mask(model, embedding, box, width, height):
    """Keep the exporter's highest-IoU choice and expose its score from that decode."""
    x0, y0, x1, y1 = box
    inputs = {
        "image_embeddings": embedding["image_embedding"],
        "batched_point_coords": np.asarray([[[[x0 * width, y0 * height],
                                                [x1 * width, y1 * height]]]], dtype=np.float32),
        "batched_point_labels": np.asarray([[[2, 3]]], dtype=np.float32),
        "orig_im_size": np.asarray(embedding["original_size"], dtype=np.int64),
    }
    missing = model.decoder_input_names - inputs.keys()
    if missing:
        fail("UNSUPPORTED_DECODER_INPUTS: " + ", ".join(sorted(missing)))
    masks, scores = model.decoder_session.run(
        None, {name: inputs[name] for name in model.decoder_input_names}
    )[:2]
    if (masks.ndim != 5 or scores.ndim != 3 or masks.shape[:3] != scores.shape
            or masks.shape[0:2] != (1, 1) or masks.shape[2] == 0
            or not np.all(np.isfinite(scores))):
        fail("INVALID_DECODER_OUTPUT")
    chosen = int(np.argmax(scores[0, 0]))
    return masks[0, 0, chosen] > 0, float(scores[0, 0, chosen])


def mask_overlap_metrics(first, second):
    """IoU alone misses containment; also measure intersection over the smaller mask."""
    first_area = int(np.count_nonzero(first))
    second_area = int(np.count_nonzero(second))
    intersection = int(np.count_nonzero((first != 0) & (second != 0)))
    union = first_area + second_area - intersection
    smaller = min(first_area, second_area)
    return {
        "iou": intersection / union if union else 0.0,
        "overlapOfSmaller": intersection / smaller if smaller else 0.0,
    }


def ambiguous_mask_indexes(masks):
    """Reject every item whose real mask is mostly shared with another food."""
    ambiguous = set()
    for first in range(len(masks)):
        for second in range(first + 1, len(masks)):
            metrics = mask_overlap_metrics(masks[first], masks[second])
            if metrics["overlapOfSmaller"] >= MASK_OVERLAP_OF_SMALLER_LIMIT:
                ambiguous.update((first, second))
    return ambiguous


def normalized_point(x, y, width, height):
    return {
        "x": round(float(np.clip(x / max(width - 1, 1), 0, 1)), 5),
        "y": round(float(np.clip(y / max(height - 1, 1), 0, 1)), 5),
    }


def clean_mask(raw_mask, box, predicted_iou=None):
    mask = raw_mask.astype(np.uint8)
    kernel = np.ones((3, 3), dtype=np.uint8)
    mask = cv2.morphologyEx(mask, cv2.MORPH_OPEN, kernel)
    mask = cv2.morphologyEx(mask, cv2.MORPH_CLOSE, kernel)
    count, labels, stats, _ = cv2.connectedComponentsWithStats(mask, 8)
    if count <= 1:
        return None, "EMPTY_MASK"

    height, width = mask.shape
    x0, y0, x1, y1 = box
    prompt = np.zeros_like(mask)
    pad_x = (x1 - x0) * 0.04
    pad_y = (y1 - y0) * 0.04
    px0 = max(0, int((x0 - pad_x) * width))
    py0 = max(0, int((y0 - pad_y) * height))
    px1 = min(width, int(math.ceil((x1 + pad_x) * width)))
    py1 = min(height, int(math.ceil((y1 + pad_y) * height)))
    prompt[py0:py1, px0:px1] = 1

    candidates = []
    for label in range(1, count):
        area = int(stats[label, cv2.CC_STAT_AREA])
        if area < 16:
            continue
        inside = int(np.count_nonzero((labels == label) & (prompt == 1)))
        if inside / area >= 0.55:
            candidates.append((area, label))
    candidates.sort(reverse=True)
    if not candidates:
        return None, "OUTSIDE_PROMPT"

    # Keep disjoint pieces of one food group, but discard tiny remote fragments.
    largest = candidates[0][0]
    kept = [label for area, label in candidates[:6] if area >= largest * 0.012]
    cleaned = np.isin(labels, kept).astype(np.uint8)
    area = int(np.count_nonzero(cleaned))
    image_area = width * height
    area_ratio = area / image_area
    box_area = max((x1 - x0) * (y1 - y0) * image_area, 1)
    inside = int(np.count_nonzero(cleaned & prompt))
    outside_ratio = 1 - inside / max(area, 1)
    coverage = area / box_area
    touched_borders = sum(
        [
            bool(np.any(cleaned[0, :])),
            bool(np.any(cleaned[-1, :])),
            bool(np.any(cleaned[:, 0])),
            bool(np.any(cleaned[:, -1])),
        ]
    )
    if area_ratio < 0.00015:
        return None, "MASK_TOO_SMALL"
    if area_ratio > 0.985:
        return None, "MASK_COVERS_IMAGE"
    if coverage < 0.018 or coverage > 1.8:
        return None, "PROMPT_COVERAGE_MISMATCH"
    if outside_ratio > 0.35:
        return None, "MASK_ESCAPES_PROMPT"
    if touched_borders >= 3 and (x1 - x0) * (y1 - y0) < 0.55:
        return None, "BACKGROUND_LIKE_MASK"
    if (predicted_iou is not None and predicted_iou < UNCERTAIN_MASK_IOU_LIMIT
            and largest_enclosed_hole_ratio(cleaned) >= DOMINANT_HOLE_RATIO_LIMIT):
        # Do not fill holes or switch to a lower-scoring, larger region: there is
        # no evidence those pixels belong to the named food. Preserve the photo
        # and let the caller report unavailable localization for this item.
        return None, "UNCERTAIN_HOLLOW_MASK"
    return cleaned, None


def mask_geometry(mask):
    height, width = mask.shape
    contours, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    contours = sorted(contours, key=cv2.contourArea, reverse=True)
    polygons = []
    for contour in contours[:6]:
        if cv2.contourArea(contour) < 5:
            continue
        approx = cv2.approxPolyDP(contour, 1.2, True).reshape(-1, 2)
        if len(approx) > 80:
            indexes = np.linspace(0, len(approx) - 1, 80, dtype=int)
            approx = approx[indexes]
        if len(approx) < 3:
            continue
        polygons.append(
            [normalized_point(int(point[0]), int(point[1]), width, height) for point in approx]
        )
    if not polygons:
        return None, None
    distances = cv2.distanceTransform(mask, cv2.DIST_L2, 3)
    _, _, _, anchor = cv2.minMaxLoc(distances)
    return polygons, normalized_point(anchor[0], anchor[1], width, height)


def save_cutout(rgb, mask, path):
    alpha = cv2.GaussianBlur(mask.astype(np.float32), (3, 3), 0.55)
    alpha = np.clip(alpha * 255, 0, 255).astype(np.uint8)
    save_alpha_cutout(rgb, alpha, path)


def arrow(draw, start, end, color, width):
    draw.line([start, end], fill=color, width=width)
    dx, dy = end[0] - start[0], end[1] - start[1]
    length = max(math.hypot(dx, dy), 1)
    ux, uy = dx / length, dy / length
    size = width * 4 + 4
    px, py = -uy, ux
    base = (end[0] - ux * size, end[1] - uy * size)
    points = [
        end,
        (base[0] + px * size * 0.45, base[1] + py * size * 0.45),
        (base[0] - px * size * 0.45, base[1] - py * size * 0.45),
    ]
    draw.polygon(points, fill=color)
    radius = width + 2
    draw.ellipse([end[0] - radius, end[1] - radius, end[0] + radius, end[1] + radius], fill=color)


def render_annotation(rgb, results, output_path, font_path):
    height, width = rgb.shape[:2]
    visible = [result for result in results if result.get("visual", {}).get("status") in ("ready", "manual")][:4]
    rows = (len(visible) + 1) // 2
    label_height = max(58, round(width * 0.066))
    rail_height = rows * label_height + (rows + 1) * 12 + 20
    canvas = Image.new("RGB", (width, height + rail_height), "#F5F6F8")
    has_cutouts = any(
        result.get("visual", {}).get("status") == "ready" and result.get("visual", {}).get("cutoutPath")
        for result in results
    )
    base = ImageEnhance.Brightness(Image.fromarray(rgb, "RGB")).enhance(0.58 if has_cutouts else 1.0).convert("RGBA")
    for result in results:
        visual = result.get("visual", {})
        if visual.get("status") != "ready" or not visual.get("cutoutPath"):
            continue
        cutout = Image.open(visual["cutoutPath"]).convert("RGBA")
        if cutout.size == base.size:
            base.alpha_composite(cutout)
    canvas.paste(base.convert("RGB"), (0, 0))
    draw = ImageDraw.Draw(canvas)
    scale = width / 1024
    name_font = ImageFont.truetype(str(font_path), max(18, round(23 * scale)))
    kcal_font = ImageFont.truetype(str(font_path), max(16, round(20 * scale)))
    line_width = max(2, round(3 * scale))

    for result in results:
        visual = result.get("visual", {})
        if visual.get("status") != "ready":
            continue
        color = PALETTE[results.index(result) % len(PALETTE)]
        for polygon in visual.get("contours", []):
            points = [(point["x"] * (width - 1), point["y"] * (height - 1)) for point in polygon]
            if len(points) >= 3:
                draw.line(points + [points[0]], fill=color, width=line_width, joint="curve")

    for index, result in enumerate(visible):
        visual = result["visual"]
        color = PALETTE[results.index(result) % len(PALETTE)]
        row, column = divmod(index, 2)
        cell_width = (width - 36) / 2
        left = 12 + column * (cell_width + 12)
        top = height + 12 + row * (label_height + 12)
        right = left + cell_width
        bottom = top + label_height
        anchor = visual["anchor"]
        target = (anchor["x"] * (width - 1), anchor["y"] * (height - 1))
        start = ((left + right) / 2, top)
        arrow(draw, start, target, color, line_width)
        draw.rounded_rectangle([left, top, right, bottom], radius=10, fill="#FFFFFF", outline=color, width=line_width)
        name = str(result.get("name") or "未命名食物")
        while len(name) > 1 and draw.textlength(name, font=name_font) > cell_width - 24:
            name = name[:-2] + "…"
        kcal = result.get("kcal")
        kcal_text = "热量待补" if kcal is None else f"{round(float(kcal))} kcal"
        draw.text((left + 10, top + 4), name, fill="#202124", font=name_font)
        draw.text((left + 10, top + label_height * 0.52), kcal_text, fill=color, font=kcal_font)
    footer = ("EfficientSAM-Ti 像素抠图 · 箭头指向 mask 内锚点" if has_cutouts
              else "定位不可用 · 保留原图 · 未生成箭头或轮廓")
    draw.text((12, height + rail_height - 30), footer, fill="#666666", font=kcal_font)
    output_path.parent.mkdir(parents=True, exist_ok=True)
    canvas.save(output_path, optimize=True)


def run(args, job):
    started = time.perf_counter()
    with Image.open(args.image) as source:
        source = ImageOps.exif_transpose(source).convert("RGB")
        source.thumbnail((1024, 1024), Image.Resampling.LANCZOS)
        rgb = np.asarray(source).copy()
    if rgb.shape[0] < 16 or rgb.shape[1] < 16:
        fail("IMAGE_TOO_SMALL")
    height, width = rgb.shape[:2]
    bgr = cv2.cvtColor(rgb, cv2.COLOR_RGB2BGR)
    items = job.get("items")
    if not isinstance(items, list) or len(items) > 12:
        fail("ITEMS_MUST_BE_AN_ARRAY_OF_AT_MOST_12")
    batch_id = str(job.get("batchId") or "")
    if not ID_PATTERN.fullmatch(batch_id):
        fail("INVALID_BATCH_ID")

    results = []
    pending = []
    for item in items:
        item_id = str(item.get("itemId") or "")
        result = {"itemId": item_id, "name": item.get("name"), "kcal": item.get("kcal")}
        results.append(result)
        box = valid_box(item.get("box"))
        if not ID_PATTERN.fullmatch(item_id):
            result.update(status="rejected", reason="INVALID_ITEM_ID")
        elif box is None:
            result.update(status="unavailable", reason="BOX_MISSING_OR_INVALID")
        else:
            pending.append((result, item, box))

    # Identical prompts for different foods are ambiguous, not three valid segmentations.
    # Reject the whole group instead of attaching the same mixed-region mask to every name.
    box_groups = {}
    for entry in pending:
        key = tuple(entry[2])
        box_groups.setdefault(key, []).append(entry)
    pending = []
    for group in box_groups.values():
        if len(group) > 1:
            for result, _, _ in group:
                result.update(status="rejected", reason="AMBIGUOUS_SHARED_BOX")
        else:
            pending.extend(group)

    encode_ms = 0
    if pending:
        session = SamImage(args.image, args.encoder, args.decoder, max_dimension=1024)
        encode_ms = session.encode_ms
        args.output_dir.mkdir(parents=True, exist_ok=True)
        candidates = []
        for result, item, box in pending:
            decode_started = time.perf_counter()
            try:
                raw_mask, predicted_iou = session.predict(box)
                mask, reason = clean_mask(raw_mask, box, predicted_iou)
                if mask is None:
                    result.update(status="rejected", reason=reason)
                    continue
                contours, anchor = mask_geometry(mask)
                if not contours or not anchor:
                    result.update(status="rejected", reason="CONTOUR_EMPTY")
                    continue
                candidates.append({
                    "result": result,
                    "item": item,
                    "box": box,
                    "mask": mask,
                    "contours": contours,
                    "anchor": anchor,
                    "decodeMs": round((time.perf_counter() - decode_started) * 1000, 1),
                })
            except Exception as error:  # One bad prompt must not discard other foods.
                result.update(status="rejected", reason="SEGMENTATION_FAILED", detail=str(error)[:160])

        # Compare actual cleaned masks, not just prompt boxes. This catches both
        # near-duplicates and a large mixed-food mask containing a smaller one.
        ambiguous = ambiguous_mask_indexes([candidate["mask"] for candidate in candidates])
        for index, candidate in enumerate(candidates):
            result = candidate["result"]
            item = candidate["item"]
            if index in ambiguous:
                result.update(status="rejected", reason="AMBIGUOUS_MASK_OVERLAP")
                continue
            try:
                mask = candidate["mask"]
                box = candidate["box"]
                filename = f"mealv_{batch_id}_{item['itemId']}.png"
                output_path = args.output_dir / filename
                save_cutout(rgb, mask, output_path)
                visual = {
                    "version": 1,
                    "status": "ready",
                    "source": "efficientsam_ti",
                    "box": [round(value, 5) for value in box],
                    "anchor": candidate["anchor"],
                    "contours": candidate["contours"],
                    "cutoutUrl": f"/uploads/{filename}",
                    "imageWidth": width,
                    "imageHeight": height,
                    "maskAreaRatio": round(float(np.count_nonzero(mask) / (width * height)), 6),
                }
                result.update(status="ready", visual=visual, decodeMs=candidate["decodeMs"])
                if args.keep_local_paths:
                    result["visual"]["cutoutPath"] = str(output_path)
            except Exception as error:
                result.update(status="rejected", reason="SEGMENTATION_FAILED", detail=str(error)[:160])

    elapsed_ms = round((time.perf_counter() - started) * 1000, 1)
    ready = sum(result.get("status") == "ready" for result in results)
    located = sum(result.get("status") in ("ready", "manual") for result in results)
    status = "ready" if located == len(results) and results else ("partial" if located else "unavailable")
    payload = {
        "ok": True,
        "visual": {
            "status": status,
            "reason": None if located else "NO_USABLE_LOCATION",
            "model": "efficientsam_ti" if pending else None,
            "encodeMs": encode_ms,
            "elapsedMs": elapsed_ms,
        },
        "items": results,
        "imageWidth": width,
        "imageHeight": height,
    }
    if args.annotated:
        render_annotation(rgb, results, args.annotated, args.font)
        payload["annotatedPath"] = str(args.annotated)
    return payload


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--encoder", type=Path, required=True)
    parser.add_argument("--decoder", type=Path, required=True)
    parser.add_argument("--image", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--annotated", type=Path)
    parser.add_argument("--font", type=Path)
    parser.add_argument("--keep-local-paths", action="store_true")
    args = parser.parse_args()
    if args.annotated and not args.font:
        parser.error("--annotated requires --font")
    try:
        job = json.load(sys.stdin)
        payload = run(args, job)
        json.dump(payload, sys.stdout, ensure_ascii=False, separators=(",", ":"))
        sys.stdout.write("\n")
    except Exception as error:
        json.dump({"ok": False, "error": str(error)[:300]}, sys.stderr, ensure_ascii=False)
        sys.stderr.write("\n")
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
