#!/usr/bin/env node
"use strict";
const fs = require("node:fs"), path = require("node:path"), Module = require("node:module"), crypto = require("node:crypto");
const repo = path.resolve(__dirname, "../..");
const evidence = path.join(repo, "output/food-algorithm-20261030");
// The baseline route is an immutable source snapshot. Expose its existing pure
// draft builder only in memory, with dependencies from this repository.
process.env.NODE_PATH = path.join(repo, "server/node_modules");
Module._initPaths();
const baselinePath = path.join(evidence, "baseline/server/src/routes/calorie.js");
const baselineSource = fs.readFileSync(baselinePath, "utf8");
const baselineModule = new Module(baselinePath, module);
baselineModule.filename = baselinePath;
baselineModule.paths = Module._nodeModulePaths(path.dirname(baselinePath));
baselineModule._compile(baselineSource + "\nmodule.exports.benchmarkBuildDraft = buildAnalyzeDraft;\n", baselinePath);
const baselineBuilder = baselineModule.exports.benchmarkBuildDraft;
const currentBuilder = require("../src/routes/calorie").buildAnalyzeDraft;
const fixture = JSON.parse(fs.readFileSync(path.join(evidence, "nutrition-fixture.json")));

function fixturePool() {
  const rows = structuredClone(fixture.rows);
  let insertId = 100000;
  return { async execute(sql, values = []) {
    // No database connection is ever created. Legacy AI INSERTs are simulated
    // per run and do not affect subsequent images or the frozen fixture.
    if (/^\s*INSERT\s+IGNORE\s+INTO\s+ingredient_nutrition/i.test(sql)) {
      if (rows.some(row => row.name === values[0])) return [{ insertId: 0 }, []];
      const id = ++insertId;
      rows.push({ id, name: values[0], calories_per_unit: values[1], unit: "100g", category: "AI识别",
        calories_per_100g: values[2], protein_per_100g: values[3], fat_per_100g: values[4], carb_per_100g: values[5], verified: 0, source: "ai" });
      return [{ insertId: id }, []];
    }
    if (!/^\s*SELECT\b/i.test(sql) || !/FROM\s+ingredient_nutrition\b/i.test(sql)) throw new Error("Unexpected SQL in offline benchmark");
    const name = String(values[0]);
    const fuzzy = /LIKE/i.test(sql);
    let matches = rows.filter(row => fuzzy ? row.name.includes(name) || String(row.aliases || "").includes(name)
      : row.name === name || String(row.aliases || "").split(",").includes(name));
    const complete = row => [row.calories_per_100g, row.protein_per_100g, row.fat_per_100g, row.carb_per_100g].filter(v => v != null).length;
    matches.sort((a, b) => {
      if (/ORDER BY verified DESC/i.test(sql)) {
        const priority = Number(b.verified) - Number(a.verified);
        if (priority) return priority;
      }
      if (/calories_per_100g IS NOT NULL/i.test(sql)) {
        const priority = complete(b) - complete(a);
        if (priority) return priority;
      }
      if (/\(name = \?\) DESC/i.test(sql)) {
        const priority = Number(b.name === name) - Number(a.name === name);
        if (priority) return priority;
      }
      return (/LENGTH\(name\)/i.test(sql) ? a.name.length - b.name.length : 0) || a.id - b.id;
    });
    const limit = Number(sql.match(/LIMIT\s+(\d+)/i)?.[1] || 1);
    return [matches.slice(0, limit), []];
  } };
}
async function main() {
  const directories = process.argv.slice(2).length ? process.argv.slice(2) : fs.readdirSync(evidence).filter(name => /^runs(?:-|$)/.test(name));
  const results = [];
  for (const dirName of directories) {
    const dir = path.join(evidence, dirName);
    if (!fs.existsSync(dir)) continue;
    for (const name of fs.readdirSync(dir).filter(name => name.endsWith(".json"))) {
      const run = JSON.parse(fs.readFileSync(path.join(dir, name)));
      if (!run.result || run.error) continue;
      const original = structuredClone(run.result);
      const baseline = await baselineBuilder(fixturePool(), structuredClone(original));
      const optimized = await currentBuilder(fixturePool(), structuredClone(original));
      const outputDir = path.join(evidence, "nutrition-runs", dirName);
      fs.mkdirSync(outputDir, { recursive: true });
      const output = { id: run.id, variant: run.variant, repeat: run.repeat, recognitionEvidence: path.join(dirName, name),
        nutritionFixture: "nutrition-fixture.json", fixtureSource: fixture.source,
        method: "Same recognition result through old and new draft builders; in-memory frozen lookup fixture; no DB writes. Not calorie ground truth.",
        baseline, optimized };
      fs.writeFileSync(path.join(outputDir, name), JSON.stringify(output, null, 2) + "\n");
      results.push({ id: run.id, variant: run.variant, repeat: run.repeat, revision: dirName, baselineTotals: baseline.totals, optimizedTotals: optimized.totals,
        warnings: [...new Set(optimized.items.flatMap(item => item.nutritionWarnings || []))], evidence: path.relative(evidence, path.join(outputDir, name)) });
    }
  }
  const codeFiles = ["server/src/routes/calorie.js", "server/src/services/foodNutrition.js"];
  fs.writeFileSync(path.join(evidence, "nutrition-comparison.json"), JSON.stringify({ generatedAt: new Date().toISOString(),
    codeHashes: Object.fromEntries(codeFiles.map(file => [file, crypto.createHash("sha256").update(fs.readFileSync(path.join(repo, file))).digest("hex")])),
    baselineRouteSha256: crypto.createHash("sha256").update(baselineSource).digest("hex"), results }, null, 2) + "\n");
  console.log(JSON.stringify({ compared: results.length, userSample: results.filter(result => result.id === "user-haichang"), output: path.join(evidence, "nutrition-comparison.json") }, null, 2));
}
main().catch(error => { console.error(error.stack); process.exitCode = 1; });
