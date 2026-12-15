"use strict";
const sharp = require("sharp");

/** Remove only nearly uniform black edge bands; retain a transform back to the oriented original. */
async function prepareFoodImage({ imageBase64, imageMime, cropBlackBorders = false }) {
  const bytes = Buffer.from(imageBase64, "base64");
  const sourceInfo = await sharp(bytes, { limitInputPixels: 24e6 }).metadata();
  const orientationNormalized = sourceInfo.orientation != null && sourceInfo.orientation !== 1;
  // Keep a lossless intermediate when rotation is necessary; crop encoding must not compound JPEG loss.
  const oriented = orientationNormalized ? await sharp(bytes, { limitInputPixels: 24e6 }).rotate().png().toBuffer() : bytes;
  const info = await sharp(oriented).metadata();
  const originalWidth = info.width, originalHeight = info.height;
  let left = 0, top = 0, width = originalWidth, height = originalHeight;
  if (cropBlackBorders && originalWidth >= 64 && originalHeight >= 64) {
    const sample = await sharp(oriented).resize({ width: 128, height: 128, fit: "inside", withoutEnlargement: true }).removeAlpha().raw().toBuffer({ resolveWithObject: true });
    const { data, info: s } = sample;
    const black = (x, y) => {
      const p = (y * s.width + x) * s.channels;
      return data[p] <= 20 && data[p + 1] <= 20 && data[p + 2] <= 20;
    };
    const rows = Array.from({ length: s.height }, (_, y) => { let n = 0; for (let x = 0; x < s.width; x++) if (black(x, y)) n++; return n / s.width; });
    const columns = Array.from({ length: s.width }, (_, x) => { let n = 0; for (let y = 0; y < s.height; y++) if (black(x, y)) n++; return n / s.height; });
    function borderBand(shares) {
      // Phone status text, gallery counters and a thin navigation bar interrupt otherwise black bands.
      // Require a long dark run, a predominantly dark outer prefix, and an observed bright interior edge.
      const limit = Math.floor(shares.length * 0.35), minRun = Math.max(5, Math.floor(shares.length * 0.05));
      let run = 0, best = 0;
      for (let i = 0; i < limit; i++) {
        run = shares[i] >= 0.85 ? run + 1 : 0;
        if (run < minRun) continue;
        const end = i + 1, after = shares.slice(end, end + 3);
        if (after.length < 3 || after.filter(v => v < 0.7).length < 2) continue;
        const prefix = shares.slice(0, end);
        if (prefix.filter(v => v >= 0.85).length / end < 0.68 || prefix.reduce((a, b) => a + b, 0) / end < 0.88) continue;
        best = end;
      }
      return best;
    }
    const l = borderBand(columns), r = s.width - borderBand([...columns].reverse());
    const t = borderBand(rows), b = s.height - borderBand([...rows].reverse());
    // A completely dark photo is not a screenshot border; retain it intact.
    const interiorDark = (() => { let n = 0, total = 0; for (let y = t; y < b; y++) for (let x = l; x < r; x++) { total++; if (black(x, y)) n++; } return !total || n / total > 0.8; })();
    const fraction = (r - l) * (b - t) / (s.width * s.height);
    if (!interiorDark && fraction >= 0.4 && fraction <= 0.95) {
      // Keep one sample cell as a margin so JPEG/downsampling halos cannot cut food edges.
      left = Math.max(0, Math.floor((l - 1) * originalWidth / s.width));
      top = Math.max(0, Math.floor((t - 1) * originalHeight / s.height));
      const right = Math.min(originalWidth, Math.ceil((r + 1) * originalWidth / s.width));
      const bottom = Math.min(originalHeight, Math.ceil((b + 1) * originalHeight / s.height));
      width = right - left; height = bottom - top;
    }
  }
  const cropped = left !== 0 || top !== 0 || width !== originalWidth || height !== originalHeight;
  const inputPreserved = !cropped && !orientationNormalized && sourceInfo.format === "jpeg";
  const result = inputPreserved ? bytes : await sharp(oriented).extract({ left, top, width, height }).resize({ width: 1024, height: 1024, fit: "inside", withoutEnlargement: true }).jpeg({ quality: 90 }).toBuffer();
  return { imageBase64: result.toString("base64"), imageMime: inputPreserved ? imageMime || "image/jpeg" : "image/jpeg", oriented,
    transform: { left, top, width, height, originalWidth, originalHeight },
    metadata: { applied: cropped, originalWidth, originalHeight, crop: cropped ? { left, top, width, height } : null,
      inputPreserved, transcoded: !inputPreserved, orientationNormalized } };
}
function mapBoxToOriginal(box, transform) {
  if (!box || !transform) return box;
  const { left, top, width, height, originalWidth, originalHeight } = transform;
  const mapped = [(left + box[0] * width) / originalWidth, (top + box[1] * height) / originalHeight,
    (left + box[2] * width) / originalWidth, (top + box[3] * height) / originalHeight].map(v => Number(v.toFixed(5)));
  if (mapped[2] - mapped[0] < 0.008 || mapped[3] - mapped[1] < 0.008 || (mapped[2] - mapped[0]) * (mapped[3] - mapped[1]) < 0.00015) return null;
  return mapped;
}
async function cropFoodDetail(prepared, box) {
  const info = prepared.transform;
  if (!info || !Array.isArray(box) || box.length !== 4) return null;
  const pad = 0.025;
  const left = Math.max(0, Math.floor((box[0] - pad) * info.originalWidth));
  const top = Math.max(0, Math.floor((box[1] - pad) * info.originalHeight));
  const right = Math.min(info.originalWidth, Math.ceil((box[2] + pad) * info.originalWidth));
  const bottom = Math.min(info.originalHeight, Math.ceil((box[3] + pad) * info.originalHeight));
  if (right - left < 48 || bottom - top < 48) return null;
  const bytes = await sharp(prepared.oriented).extract({ left, top, width: right - left, height: bottom - top }).resize({ width: 768, height: 768, fit: "inside", withoutEnlargement: true }).jpeg({ quality: 92 }).toBuffer();
  return { imageBase64: bytes.toString("base64"), imageMime: "image/jpeg", crop: { left, top, width: right - left, height: bottom - top } };
}
module.exports = { prepareFoodImage, mapBoxToOriginal, cropFoodDetail };
