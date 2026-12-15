#!/usr/bin/env node
"use strict";
const fs = require("node:fs"), path = require("node:path");
const root = path.resolve(__dirname, "../../output/food-algorithm-20261030");
const manifest = JSON.parse(fs.readFileSync(path.join(root, "corpus/manifest.json")));
const review = JSON.parse(fs.readFileSync(path.join(root, "review-labels.json")));
const entries = new Map(manifest.items.map(item => [item.id, item]));
const escape = value => String(value ?? "").replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const known = value => typeof value === "number" && Number.isFinite(value);
const median = values => { const sorted = [...values].sort((a, b) => a - b); const mid = Math.floor(sorted.length / 2); return !sorted.length ? null : sorted.length % 2 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2; };
const directories = process.argv.slice(2).length ? process.argv.slice(2) : fs.readdirSync(root).filter(name => /^runs(?:-|$)/.test(name));
const rows = [];
for (const directory of directories) {
  const dir = path.resolve(root, directory);
  if (!fs.existsSync(dir)) continue;
  for (const filename of fs.readdirSync(dir).filter(name => name.endsWith(".json"))) {
    const file = path.join(dir, filename), run = JSON.parse(fs.readFileSync(file));
    if (!run.variant || !run.id) continue;
    const items = run.result?.items || [], label = review.labels[run.id];
    const leaves = items.flatMap(item => item.components?.length ? item.components : [item]);
    // Count explicit ingredient details, not ingredients implied by a compound dish name.
    const candidates = leaves.filter(item => !/(盖饭|捞饭|鸡排饭|牛肉饭|鸡肉饭|拉面|汤面|炒面|套餐)/.test(item.name));
    const names = candidates.map(item => item.name);
    const groups = Object.entries(label?.visibleGroups || {});
    const matched = groups.filter(([group, pattern]) => names.some(name => new RegExp(pattern).test(name)) ||
      (group === "小笼包" && items.some(item => new RegExp(pattern).test(item.name)))).map(([group]) => group);
    const allNames = [...items, ...leaves].map(item => item.name);
    const contradictions = label?.contradictoryNames ? [...new Set(allNames.filter(name => new RegExp(label.contradictoryNames).test(name)))] : [];
    const hiddenVisible = label?.mustNotClaimVisible ? leaves.filter(item => item.basis === "visible" && new RegExp(label.mustNotClaimVisible).test(item.name)).map(item => item.name) : [];
    const duplicateNames = [...new Set(items.map(item => item.name).filter((name, i, all) => all.indexOf(name) !== i))];
    const macrosKnown = items.filter(item => [item.protein, item.fat, item.carb].every(known)).length;
    rows.push({ id: run.id, dataset: entries.has(run.id) ? "merchant" : "user", revision: path.basename(dir), variant: run.variant,
      repeat: run.repeat, success: !run.error, error: run.error, elapsedMs: run.elapsedMs, inputContext: run.inputContext || null,
      sourcePage: entries.get(run.id)?.sourcePage || null, dish: entries.get(run.id)?.dish || run.id,
      topLevelNames: items.map(item => item.name), components: items.map(item => ({ name: item.name, grams: item.grams, coverage: item.componentCoverage,
        parts: (item.components || []).map(c => ({ name: c.name, grams: c.grams, basis: c.basis, confidence: c.confidence })) })),
      ingredientCount: items.reduce((sum, item) => sum + (item.components?.length || 0), 0),
      visibleCategoryCoverage: { matched, expected: groups.map(([group]) => group), hit: matched.length, total: groups.length },
      contradictionFlags: contradictions, hiddenVisibleFlags: hiddenVisible, duplicateNames,
      topLevelCompleteMacroCount: macrosKnown, topLevelCount: items.length,
      finishReasons: run.calls?.map(call => call.finishReason), modelCalls: run.modelAttemptCount ?? run.result?.recognitionMeta?.passes?.length ?? run.calls?.length,
      preprocessing: run.result?.recognitionMeta?.preprocessing, detail: run.result?.recognitionMeta?.detail,
      fallback: run.result?.recognitionMeta?.fallback,
      codeHashes: run.codeHashes || { recognizer: run.recognizerSha256 }, evidencePath: path.relative(root, file) });
  }
}
const groups = new Map();
for (const row of rows.filter(row => row.dataset === "merchant" && row.repeat === 1)) {
  const key = `${row.revision}/${row.variant}`;
  if (!groups.has(key)) groups.set(key, []);
  groups.get(key).push(row);
}
const summary = [...groups].map(([group, members]) => ({ group, samples: members.length,
  success: members.filter(row => row.success).length,
  explicitVisibleCategoryHits: members.reduce((sum, row) => sum + row.visibleCategoryCoverage.hit, 0),
  explicitVisibleCategoryTotal: members.reduce((sum, row) => sum + row.visibleCategoryCoverage.total, 0),
  imagesWithContradictionFlags: members.filter(row => row.contradictionFlags.length).length,
  imagesWithHiddenVisibleFlags: members.filter(row => row.hiddenVisibleFlags.length).length,
  imagesWithDuplicateNames: members.filter(row => row.duplicateNames.length).length,
  ingredientCount: members.reduce((sum, row) => sum + row.ingredientCount, 0),
  completeTopLevelMacroItems: members.reduce((sum, row) => sum + row.topLevelCompleteMacroCount, 0),
  topLevelItems: members.reduce((sum, row) => sum + row.topLevelCount, 0),
  medianSeconds: Math.round(median(members.map(row => row.elapsedMs)) / 100) / 10,
  maxSeconds: Math.round(Math.max(...members.map(row => row.elapsedMs)) / 100) / 10,
  actualCrops: members.filter(row => row.preprocessing?.applied).length,
  detailAccepted: members.filter(row => row.detail?.accepted).length,
  coarseFallbacks: members.filter(row => row.fallback?.used).length }));
const output = { generatedAt: new Date().toISOString(), method: review.method, summary, rows,
  limitations: ["Ten merchant images from three brands; not a representative population", "Explicit visible-category detail coverage uses a small, manually defined regex rubric, not calibrated precision/recall", "Contradiction flags are limited to explicitly reviewed merchant meat labels; absence of flags does not prove correctness", "Different named repetitions can be distinct dishes; duplicate names are a review flag only", "Merchant photos lack actual consumed portion weights and complete recipes, so no caloric accuracy percentage is justified", "Macro completeness measures available numbers, not nutritional accuracy", "User example excluded from merchant group aggregates", "Model-reported confidence is not independent evidence", "Raw latency is single-machine elapsed time and may include cold start/cache effects"] };
fs.writeFileSync(path.join(root, "comparison.json"), JSON.stringify(output, null, 2) + "\n");
const table = summary.map(s => `<tr><td>${escape(s.group)}</td><td>${s.success}/${s.samples}</td><td>${s.explicitVisibleCategoryHits}/${s.explicitVisibleCategoryTotal}</td><td>${s.ingredientCount}</td><td>${s.imagesWithContradictionFlags}</td><td>${s.imagesWithHiddenVisibleFlags}</td><td>${s.imagesWithDuplicateNames}</td><td>${s.completeTopLevelMacroItems}/${s.topLevelItems}</td><td>${s.medianSeconds}s / ${s.maxSeconds}s</td></tr>`).join("");
const acceptancePath = path.join(root, "acceptance.json");
const acceptance = fs.existsSync(acceptancePath) ? JSON.parse(fs.readFileSync(acceptancePath)) : null;
const delivery = acceptance ? `<article><h2>本地候选：精简食材识别 compact</h2><p>收集3家商家的10张菜图，累计 ${acceptance.evaluationRuns} 次识别运行（含不同版本、重复样例、菜名辅助和无食物对照）。${acceptance.successfulRuns} 次返回结果；一次早期版本超时也保留在报告中。</p><p>同批盲测：明确主料明细从14/29项到25/29项，中位耗时${acceptance.baseline.medianSeconds}秒到${acceptance.selected.medianSeconds}秒。<strong>这不代表总体识别准确率提高：已确认与商家菜品冲突的图片从1/10增加到3/10</strong>，包括把拉面叫米饭、认错排骨肉种。compact作为本地优化候选，供人工核对。</p><p>已修复未知营养变0、生熟库值混用、父菜/食材重复累计等问题。${acceptance.validation.server.pass}项后端测试、${acceptance.validation.androidTests}项Android单测及独立离线构建通过。<strong>未上线、未安装手机、未修改今天的饮食记录，也未进行GUI验收。</strong></p><p><a href="acceptance.json">完整选型及验收边界</a> · <a href="android-build-snapshot/verification-summary.json">Android构建证据</a> · <a href="server-selected-tests.tap">后端测试日志</a> · <a href="corpus/source-review.json">商家来源复核</a></p><p>版本说明：runs=原版；runs-v1=详细提示词；runs-final=第二轮谨慎提示词（历史目录名，并非交付版本）；runs-v3=增加安全回退；runs-compact=精简候选；runs-context=提供商家菜名的辅助实验，不能与盲测当作相同输入。</p></article>` : "";
const nutritionPath = path.join(root, "nutrition-comparison.json");
const nutritionResults = fs.existsSync(nutritionPath) ? JSON.parse(fs.readFileSync(nutritionPath)).results : [];
const userRuns = rows.filter(row => row.id === "user-haichang" && ["runs", "runs-selected"].includes(row.revision));
const valueText = value => value == null ? "未知" : escape(value);
const userPanel = `<article><h2>你的海肠捞饭样例</h2><img src="../food-recognition-review-20261030/meal-7.jpg" alt="用户海肠捞饭宣传图截图"><p>此样例独立于商家测试集。新候选两次识别出了4项和5项食材，数量与营养估计仍有波动。以下是算法输出，<strong>没有称重真值，也没有回写今天的750 kcal记录</strong>。</p><table><thead><tr><th>方案</th><th>食材</th><th>kcal / 蛋白 / 脂肪 / 碳水</th><th>证据</th></tr></thead><tbody>${userRuns.map(row => { const n = nutritionResults.find(n => n.id === row.id && n.variant === row.variant && n.revision === row.revision && n.repeat === row.repeat); const totals = n?.optimizedTotals; return `<tr><td>${escape(row.variant)} r${row.repeat}</td><td>${escape(row.components.flatMap(c => c.parts.map(p => p.name)).join("、") || "仅整道菜")}</td><td>${totals ? [totals.calories, totals.protein, totals.fat, totals.carb].map(valueText).join(" / ") : "见原始结果"}<br>${escape((n?.warnings || []).join("、"))}</td><td><a href="${escape(row.evidencePath)}">识别原始结果</a>${n ? `<br><a href="${escape(n.evidence)}">营养计算依据</a>` : ""}</td></tr>`; }).join("")}</tbody></table><p>旧识别结果仍为750 kcal时，新营养处理会把原来的三项假0改为未知。新识别中的整菜估计与食材估计来源会分别保留；生熟或质量不符会提示核对。</p></article>`;
const cards = manifest.items.map(item => {
  const imagePath = `corpus/${item.localPath}`;
  const results = rows.filter(row => row.id === item.id).map(row => `<tr><td>${escape(row.revision)}<br>${escape(row.variant)} r${row.repeat}${row.inputContext ? `<br><small>辅助菜名：${escape(row.inputContext)}</small>` : ""}${row.fallback?.used ? "<br><strong>粗识别回退</strong>" : ""}</td><td>${escape(row.topLevelNames.join("、"))}<ul>${row.components.filter(c => c.parts.length).map(c => `<li>${escape(c.name)}：${escape(c.parts.map(p => p.name + (p.basis === "inferred" ? "（推测）" : "")).join("、"))}</li>`).join("")}</ul></td><td>${row.visibleCategoryCoverage.hit}/${row.visibleCategoryCoverage.total}<br>${escape([...row.contradictionFlags, ...row.hiddenVisibleFlags].join("、"))}</td><td>${(row.elapsedMs / 1000).toFixed(1)}s<br><a href="${escape(row.evidencePath)}">原始结果</a></td></tr>`).join("");
  return `<article><h2>${escape(item.merchant)} · ${escape(item.dish)}</h2><img loading="lazy" src="${escape(imagePath)}" alt="${escape(item.dish)}"><p><a href="${escape(item.sourcePage)}">公开菜单来源</a> · <code>${escape(item.sha256.slice(0, 16))}</code></p><p>${escape(item.sourceIngredients || "来源未提供可核查配料列表")}</p><table><thead><tr><th>方案</th><th>输出</th><th>明细覆盖/复核项</th><th>耗时</th></tr></thead><tbody>${results}</tbody></table></article>`;
}).join("");
const html = `<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>餐食识别算法对比 · 2026-10-30</title><style>body{font:15px/1.65 system-ui,sans-serif;color:#21312b;background:#f5f7f5;margin:0;padding:32px;max-width:1500px}h1{font-size:28px}h2{font-size:21px}article{background:white;border:1px solid #d9e2db;border-radius:12px;padding:24px;margin:28px 0}img{max-width:380px;max-height:240px;object-fit:contain;background:#eee}table{border-collapse:collapse;width:100%;font-size:14px}th,td{text-align:left;vertical-align:top;padding:10px;border-bottom:1px solid #dce3de}th{background:#e7eee8}a{color:#216b4b}ul{padding-left:20px}.note{background:#fff7dd;padding:16px;border-radius:8px}code{font-size:12px}@media(max-width:800px){body{padding:16px}table{display:block;overflow-x:auto}}</style><h1>餐食识别算法对比</h1><p>2026-10-30 · 3家商家 / 10张公开菜图 · 本机 Qwen3-VL 8B · 图片和推理结果保存在本地</p><p class="note">这是小样本算法评估。明细覆盖率不等于识别准确率；营养字段齐全不等于热量准确。没有称重与完整配方，不报告热量误差百分比。具体推测、重复项与已发现错认均保留。</p><table><thead><tr><th>版本/方案</th><th>成功</th><th>明确主料明细覆盖</th><th>食材明细数</th><th>来源冲突图数</th><th>隐藏馅误标可见</th><th>重复名称图数</th><th>宏量全有值项目</th><th>中位/最长耗时</th></tr></thead><tbody>${table}</tbody></table>${delivery}${userPanel}${cards}<h2>方法与局限</h2><ul>${output.limitations.map(v => `<li>${escape(v)}</li>`).join("")}</ul><p><a href="comparison.json">完整机器可读结果</a> · <a href="corpus/manifest.json">图片来源清单</a> · <a href="backup-manifest.json">备份记录</a></p></html>`;
fs.writeFileSync(path.join(root, "comparison.html"), html);
console.log(JSON.stringify(summary, null, 2));
