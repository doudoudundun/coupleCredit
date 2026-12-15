"use strict";
const fs = require("node:fs"), path = require("node:path");
const root = path.resolve(__dirname, "../../output/food-accuracy-20261030");
const schema = { type: "object", additionalProperties: false, required: ["staple", "meat", "staple_evidence", "meat_evidence"], properties: {
  staple: { type: "string", enum: ["rice", "noodles", "bread", "none_visible", "unclear"] },
  meat: { type: "string", enum: ["chicken", "pork", "beef", "duck", "fish", "none_visible", "unclear"] },
  staple_evidence: { type: "string" }, meat_evidence: { type: "string" }
} };
const prompt = "只观察局部图中的食物形态，不猜菜名、配方、营养和重量，不参考文字。staple：分离米粒=rice，连续长条主食=noodles，面包=bread，无可见主食=none_visible，无法辨别=unclear。meat：只有能从实际纹理区分才选鸡/猪/牛/鸭/鱼；仅有褐色表皮、熟肉块或炸肉排而无法区分肉种，必须unclear。evidence各用一句话描述实际可见形态，不用常见搭配作为理由。严格按JSON schema输出。";
(async () => {
  for (const id of ["wagamama_chicken_ramen", "wagamama_tantanmen_ramen", "dintaifung_pork_chop_egg_fried_rice"]) {
    const image = fs.readFileSync(path.join(root, "probe-inputs", id + ".focus.jpg"));
    const request = { model: "qwen3-vl-food:8b", temperature: 0, max_tokens: 350,
      response_format: { type: "json_schema", json_schema: { name: "food_observation", strict: true, schema } },
      messages: [{ role: "system", content: prompt }, { role: "user", content: [{ type: "text", text: "请观察形态并给出可见证据。" }, { type: "image_url", image_url: { url: "data:image/jpeg;base64," + image.toString("base64") } }] }] };
    const started = Date.now();
    const response = await fetch("http://127.0.0.1:11434/v1/chat/completions", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(request), signal: AbortSignal.timeout(45000) });
    const raw = await response.json();
    const output = { id, status: response.status, elapsedMs: Date.now() - started, schema, prompt, content: raw.choices?.[0]?.message?.content, finishReason: raw.choices?.[0]?.finish_reason, usage: raw.usage, error: raw.error || null };
    fs.writeFileSync(path.join(root, "probes", id + ".schema_focus.json"), JSON.stringify(output, null, 2));
    console.log(JSON.stringify(output));
  }
})().catch(e => { console.error(e.message); process.exitCode = 1; });
