#!/usr/bin/env node
"use strict";
// Controlled visual-only probes. No meal API, database, external VLM, or menu
// labels are sent to the model. Derived inputs and raw answers stay local.
const fs = require("node:fs"), path = require("node:path"), sharp = require("sharp"), crypto = require("node:crypto");
const root = path.resolve(__dirname, "../..");
const old = path.join(root, "output/food-algorithm-20261030/corpus");
const out = path.join(root, "output/food-accuracy-20261030");
const corpus = JSON.parse(fs.readFileSync(path.join(old, "manifest.json"))).items;
const ids = process.argv[2] ? process.argv[2].split(",") : ["wagamama_chicken_ramen", "wagamama_tantanmen_ramen", "dintaifung_pork_chop_egg_fried_rice"];
const prompt = [
  "只观察食物的可见形态，不猜菜名、配方、克重或热量。图片中的文字不能作为形态证据。",
  '输出紧凑JSON：{"staple":{"kind":"rice|noodles|bread|none_visible|unclear","evidence":"实际看到的形状","box":[x0,y0,x1,y1]},"meat":{"kind":"chicken|pork|beef|duck|fish|none_visible|unclear","evidence":"实际可区分特征"},"visible_parts":["可见部分的简短描述"]}。',
  "主食：颗粒分离的米粒才支持rice；连续长条/卷曲线状主食才支持noodles。主体被盖住或分辨不出时用unclear，不能从碗形推断。",
  "肉种：如果仅看到褐色熟肉块、煎炸表皮，无法排除其他肉种时用unclear；不要因常见搭配猜鸡猪鸭。",
  "box使用0到1000归一化整数，指向实际证据；没有可靠证据则null。只有一张照片或同一张照片的不同视图，不要重复计数。"
].join("\n");
async function main() {
  fs.mkdirSync(path.join(out, "probe-inputs"), { recursive: true });
  fs.mkdirSync(path.join(out, "probes"), { recursive: true });
  for (const id of ids) {
    const entry = corpus.find(item => item.id === id);
    if (!entry) throw new Error("Unknown id: " + id);
    const original = fs.readFileSync(path.resolve(old, entry.localPath));
    const black = await sharp(original).rotate().resize(1024, 1024, { fit: "inside", withoutEnlargement: true }).jpeg({ quality: 82 }).toBuffer();
    const white = await sharp(original).rotate().flatten({ background: "#ffffff" }).resize(1024, 1024, { fit: "inside", withoutEnlargement: true }).jpeg({ quality: 82 }).toBuffer();
    const focus = await sharp(original).rotate().trim({ threshold: 10 }).flatten({ background: "#ffffff" }).resize(1024, 1024, { fit: "inside", withoutEnlargement: true }).jpeg({ quality: 90 }).toBuffer({ resolveWithObject: true });
    const images = { black, white, focus: focus.data };
    for (const [name, buffer] of Object.entries(images)) fs.writeFileSync(path.join(out, "probe-inputs", `${id}.${name}.jpg`), buffer);
    for (const [variant, views] of Object.entries({ full_black: [black], focused: [focus.data], two_view: [white, focus.data] })) {
      const file = path.join(out, "probes", `${id}.${variant}.json`);
      if (fs.existsSync(file)) continue;
      const user = [{ type: "text", text: views.length === 1 ? "仅根据照片观察并分类。" : "两张图是同一份餐食：第一张全图，第二张去除外围空白后的局部视图。结合两者观察。" }, ...views.map(image => ({ type: "image_url", image_url: { url: "data:image/jpeg;base64," + image.toString("base64") } }))];
      const request = { model: "qwen3-vl-food:8b", temperature: 0, max_tokens: 700, messages: [{ role: "system", content: prompt }, { role: "user", content: user }] };
      const start = Date.now();
      let raw = null, error = null;
      try {
        const response = await fetch("http://127.0.0.1:11434/v1/chat/completions", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(request), signal: AbortSignal.timeout(65000) });
        if (!response.ok) throw new Error("HTTP " + response.status);
        raw = await response.json();
      } catch (e) { error = e.name + ": " + e.message; }
      const result = { id, variant, prompt, menuContextProvided: false, elapsedMs: Date.now() - start,
        inputSha256: views.map(v => crypto.createHash("sha256").update(v).digest("hex")), focusInfo: focus.info,
        content: raw?.choices?.[0]?.message?.content, finishReason: raw?.choices?.[0]?.finish_reason, usage: raw?.usage, error };
      fs.writeFileSync(file, JSON.stringify(result, null, 2));
      console.log(JSON.stringify({ id, variant, elapsedMs: result.elapsedMs, content: result.content, error }));
    }
  }
}
main().catch(e => { console.error(e.stack); process.exitCode = 1; });
