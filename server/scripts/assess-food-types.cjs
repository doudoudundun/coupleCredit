#!/usr/bin/env node
/** Offline, source-label comparison of explicit staple and main-meat claims. */
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const assert = require('node:assert/strict');

const ROOT = path.resolve(__dirname, '../..');
const LABEL_FILE = 'output/food-accuracy-20261030/type-labels.json';
const RUN_DIRS = [
  { path: 'output/food-algorithm-20261030/runs', dataset: 'previous', filter: '.baseline.' },
  { path: 'output/food-algorithm-20261030/runs-compact', dataset: 'previous', filter: '.compact.' },
  { path: 'output/food-accuracy-20261030/heldout-runs-8b', dataset: 'holdout', filter: null },
];

// These rules deliberately abstain on generic "meat", ribs, skin, soup, and
// unnamed grains. Source-menu labels are never consulted during extraction.
const STAPLE_PATTERNS = [
  ['rice', /(?:米饭|米飯|炒饭|炒飯|盖饭|蓋飯|捞饭|撈飯|烩饭|燴飯|饭团|飯團|丼|(?:鸡肉|雞肉|鸡排|雞排|鸡腿|雞腿|鸡蛋|雞蛋|牛肉|牛排|猪肉|豬肉|猪排|豬排|鸭肉|鴨肉|鸭排|鴨排|鱼肉|魚肉|鱼排|魚排|豆腐|排骨|肉排|烧肉|燒肉|烤肉|咖喱|炸鸡|炸雞|鸡块|雞塊|海肠|海腸)[饭飯]|\brice\b|^(?:米|白米|糙米)$)/i],
  ['noodles', /(?:面条|麵條|面條|麵条|拉面|拉麵|乌冬|烏冬|荞麦面|蕎麥麵|意大利面|義大利麵|意面|刀削面|米粉|米线|米線|河粉|凉面|涼麵|炒面|炒麵|拌面|拌麵|汤面|湯麵|(?:鸡肉|雞肉|牛肉|猪肉|豬肉|鸭肉|鴨肉|番茄|担担|擔擔|肉丝|肉絲|炸酱|炸醬|手擀|鸡汤|雞湯|味噌)[面麵](?!皮|粉|包|筋|糊|酱|醬)|\b(?:ramen|udon|noodles?)\b)/i],
  ['bread', /(?:面包|麵包|吐司|三明治|汉堡|漢堡|馒头|饅頭|花卷|\b(?:bread|toast|sandwich|burger)\b)/i],
];
const MEAT_PATTERNS = [
  ['chicken', /(?:鸡胸肉|雞胸肉|鸡腿肉|雞腿肉|鸡肉|雞肉|鸡排|雞排|鸡腿(?!菇)|雞腿(?!菇)|鸡翅|雞翅|鸡块|雞塊|鸡柳|雞柳|鸡丝|雞絲|鸡丁|雞丁|鸡扒|雞扒|烧鸡|燒雞|烤鸡|烤雞|炸鸡|炸雞|\bchicken\b(?!\s+(?:broth|stock|soup|egg)))/i],
  ['pork', /(?:猪肉|豬肉|猪排|豬排|猪里脊|豬里脊|猪颈|豬頸|猪腿|豬腿|猪五花|豬五花|豚肉|\bpork\b(?!\s+(?:broth|stock|soup)))/i],
  ['beef', /(?:牛肉|牛排|牛腩|牛里脊|牛肋|牛腱|牛筋|牛舌|牛丼|牛カルビ|\bbeef\b(?!\s+(?:broth|stock|soup)))/i],
  ['duck', /(?:鸭肉|鴨肉|鸭腿|鴨腿|鸭胸|鴨胸|鸭排|鴨排|烤鸭|烤鴨|烧鸭|燒鴨|\bduck\b(?!\s+(?:broth|stock|soup|egg)))/i],
  ['fish', /(?:鱼肉|魚肉|鱼片|魚片|鱼排|魚排|鱼柳|魚柳|鱼块|魚塊|三文鱼|三文魚|鲑鱼|鮭魚|鳕鱼|鱈魚|鲭鱼|鯖魚|鲈鱼|鱸魚|鲷鱼|鯛魚|金枪鱼|金槍魚|\b(?:fish|salmon|tuna)\b(?!\s+(?:broth|stock|soup))|^(?:清蒸|香煎|红烧|紅燒|烤|煎|炸|蒸|炖|燉)?(?:鱼|魚)$)/i],
];
const UNCERTAIN = /(?:可能|疑似|不明|待确认|待確認|待核实|待核實|不确定|不確定|不明确|不明確|无法确定|無法確定|未知|也许|也許|或许|或許|似乎|猜测|猜測|\b(?:maybe|possibly|uncertain|unknown|unconfirmed)\b)/i;
const NEGATED = /(?:不是|不含|没有|沒有|并非|並非|无(?=[鸡雞鸭鴨牛猪豬鱼魚米面麵])|無(?=[鸡雞鸭鴨牛猪豬鱼魚米面麵]))/;
const DISH_NAME = /(?:饭|飯|面|麵(?!皮)|丼|沙拉|盖浇|蓋澆|咖喱|\bramen\b|\brice\b|\bnoodles?\b|\bcurry\b)/i;
const SIDE_NAME = /(?:配菜|小菜|配料|点缀|點綴|少许|少許|\b(?:side|garnish|topping)\b)/i;
const BROTH_ONLY_NAME = /^(?:鸡肉|雞肉|牛肉|猪肉|豬肉|鱼肉|魚肉|鸭肉|鴨肉)(?:汤|湯|高汤|高湯)$/;

function hash(bytes) { return crypto.createHash('sha256').update(bytes).digest('hex'); }
function number(value) { return typeof value === 'number' && Number.isFinite(value) && value > 0 ? value : null; }
function matches(name, field) {
  const cleaned = field === 'meat' ? name.replace(/鱼香|魚香/g, '') : name;
  return (field === 'meat' ? MEAT_PATTERNS : STAPLE_PATTERNS)
    .filter(([, regex]) => regex.test(cleaned)).map(([kind]) => kind);
}
function noteText(node) {
  return [node.notes, node.note, node.description, node.uncertainty, node.portion?.notes]
    .filter(x => typeof x === 'string').join(' | ');
}
function noteUncertain(node, field) {
  const text = noteText(node);
  if (!UNCERTAIN.test(text)) return false;
  const meat = /(?:肉|鸡|雞|鸭|鴨|猪|豬|牛|鱼|魚|meat|chicken|pork|beef|duck|fish)/i.test(text);
  const staple = /(?:主食|米|饭|飯|面|麵|面包|麵包|staple|rice|noodle|bread)/i.test(text);
  return field === 'meat' ? meat || !staple : staple || !meat;
}
function readNames(items) {
  const names = [];
  const sourceItems = Array.isArray(items) ? items : [];
  sourceItems.forEach((item, index) => {
    if (!item || typeof item !== 'object') return;
    const parentName = typeof item.name === 'string' ? item.name : (typeof item.displayName === 'string' ? item.displayName : '');
    const parent = {
      path: `result.items[${index}]`, level: 'item', name: parentName,
      grams: number(item.grams), parentGrams: null,
      basis: item.basis ?? null, confidence: item.confidence ?? null,
      notes: noteText(item) || null, parentIndex: index,
      // Menu lists are not exhaustive, nor is matching a broad category proof
      // of a cut, cooking method, seasoning, or hidden ingredient.
      ingredientVerification: 'unverified',
    };
    names.push(parent);
    if (Array.isArray(item.components)) item.components.forEach((component, componentIndex) => {
      if (!component || typeof component !== 'object') return;
      names.push({
        path: `result.items[${index}].components[${componentIndex}]`, level: 'component',
        name: typeof component.name === 'string' ? component.name : (typeof component.displayName === 'string' ? component.displayName : ''),
        grams: number(component.grams), parentGrams: number(item.grams), parentName,
        basis: component.basis ?? null, confidence: component.confidence ?? null,
        notes: noteText(component) || null, parentNotes: noteText(item) || null,
        parentIndex: index, ingredientVerification: 'unverified',
      });
    });
  });
  return names;
}
function extract(items, field) {
  const names = readNames(items);
  const topItems = names.filter(n => n.level === 'item');
  const topTotal = topItems.reduce((s, n) => s + (n.grams || 0), 0);
  const topMax = Math.max(0, ...topItems.map(n => n.grams || 0));
  const allTopWeightsKnown = topItems.every(n => n.grams != null);
  const entries = names.map(n => {
    const kinds = matches(n.name, field);
    const node = {notes: n.notes, portion: {notes: n.parentNotes}};
    const tentative = UNCERTAIN.test(n.name) || NEGATED.test(n.name)
      || n.basis === 'inferred' || (field === 'meat' && BROTH_ONLY_NAME.test(n.name))
      || noteUncertain(node, field);
    let major = false;
    if (n.level === 'component') {
      major = n.grams != null && n.parentGrams != null && n.grams / n.parentGrams >= 0.2;
    } else {
      // A rice bowl or rice side in a set can be a principal dish despite
      // broth and several side dishes inflating the whole photo's weight.
      major = !SIDE_NAME.test(n.name) && (topItems.length === 1
        || (n.grams != null && allTopWeightsKnown &&
            ((DISH_NAME.test(n.name) && topMax > 0 && n.grams >= topMax * 0.5)
             || (topTotal > 0 && n.grams / topTotal >= 0.2))));
    }
    return {...n, kinds, certainty: tentative ? 'tentative' : 'explicit', major,
      namedDish: n.level === 'item' && DISH_NAME.test(n.name),
      decision: kinds.length === 0 ? 'no_explicit_class' : tentative ? 'tentative'
        : !major ? 'not_established_as_main' : 'candidate'};
  });
  const candidates = entries.filter(e => e.decision === 'candidate');
  // A main dish's explicit name outranks named components and independent
  // sides. Otherwise use explicitly named major items/components only.
  const namedDishes = candidates.filter(e => e.level === 'item' && e.namedDish);
  const chosen = namedDishes.length ? namedDishes : candidates;
  const unique = [...new Set(chosen.flatMap(e => e.kinds))];
  return {prediction: unique.length === 1 ? unique[0] : null,
    reason: unique.length > 1 ? 'conflicting_main_claims' : unique.length === 0
      ? (entries.some(e => e.decision === 'tentative') ? 'only_tentative_or_no_main_claim' : 'no_explicit_main_claim')
      : namedDishes.length ? 'explicit_top_level_dish_name' : 'explicit_major_item_or_component',
    selectedEvidence: chosen.map(e => e.path), rawEvidence: entries};
}

function assessField(label, result, field) {
  const reference = label.targets[field];
  const extracted = extract(result?.items, field);
  const outcome = reference.value === 'unknown' ? 'unscored'
    : extracted.prediction == null ? 'abstain'
      : extracted.prediction === reference.value ? 'correct' : 'wrong';
  return {reference: reference.value, referenceRationale: reference.rationale,
    outcome, ...extracted, manualReviewRequired: outcome !== 'correct',
    manualReviewReason: outcome === 'wrong' ? 'Compare the named primary claim with the cited menu; pixels and menu association may differ.'
      : outcome === 'abstain' ? 'Check visibility, tentative language, main-versus-side ranking, and omitted categories.'
        : outcome === 'unscored' ? 'Source lacks a supported target in this vocabulary; no correctness conclusion.' : null};
}

function ratio(a, b) { return b ? a / b : null; }
function median(values) {
  const sorted = [...values].sort((a, b) => a - b), middle = Math.floor(sorted.length / 2);
  return sorted.length ? (sorted.length % 2 ? sorted[middle] : (sorted[middle - 1] + sorted[middle]) / 2) : null;
}
function summarize(runs, field = null) {
  const judgments = runs.flatMap(r => field ? [r.fields[field]] : Object.values(r.fields));
  const count = status => judgments.filter(x => x.outcome === status).length;
  const correct = count('correct'), wrong = count('wrong'), abstain = count('abstain');
  const knownTargets = correct + wrong + abstain, validAssertions = correct + wrong;
  const times = runs.map(r => r.elapsedMs).filter(Number.isFinite);
  return {runs: runs.length, uniqueImages: new Set(runs.map(r => r.id)).size,
    knownTargets, correct, wrong, abstain, unknownTargetsUnscored: count('unscored'), validAssertions,
    wrongPerValidAssertions: ratio(wrong, validAssertions), answerCoverage: ratio(validAssertions, knownTargets),
    correctPerAllKnownTargets: ratio(correct, knownTargets),
    elapsedMs: {sampleCount: times.length, mean: times.length ? times.reduce((a,b)=>a+b,0)/times.length : null,
      median: median(times), min: times.length ? Math.min(...times) : null, max: times.length ? Math.max(...times) : null}};
}
function byFields(runs) { return {all: summarize(runs), staple: summarize(runs,'staple'), meat: summarize(runs,'meat')}; }

function selfTest() {
  const predict = (items, field) => extract(items, field).prediction;
  assert.equal(predict([{name:'鸡蛋炒饭',grams:100}], 'meat'), null);
  assert.equal(predict([{name:'鸭蛋',grams:100}], 'meat'), null);
  assert.equal(predict([{name:'小笼包',grams:100,components:[{name:'面皮',grams:60}]}], 'staple'), null);
  assert.equal(predict([{name:'鱼香肉丝盖饭',grams:200}], 'meat'), null);
  assert.equal(predict([{name:'猪肉待确认',grams:100}], 'meat'), null);
  assert.equal(predict([{name:'可能是鸡肉炒饭',grams:100}], 'staple'), null);
  assert.equal(predict([{name:'肉丝',grams:100}], 'meat'), null);
  assert.equal(predict([{name:'鸡胸肉',grams:200},{name:'洋葱',grams:30}], 'staple'), null);
  assert.equal(predict([{name:'鸡胸肉',grams:200},{name:'洋葱',grams:30}], 'meat'), 'chicken');
  assert.equal(predict([{name:'牛肉盖饭',grams:300,components:[{name:'鸡肉',grams:10},{name:'牛肉',grams:120}]}], 'meat'), 'beef');
  assert.equal(predict([{name:'肉排饭',grams:300,components:[{name:'猪肉',grams:130},{name:'鸡肉',grams:5}]}], 'meat'), 'pork');
  assert.equal(predict([{name:'肉排饭',grams:300,components:[{name:'猪肉',grams:130,basis:'inferred'}]}], 'meat'), null);
  assert.equal(predict([{name:'鸡肉饭',grams:300,notes:'肉种待确认'}], 'meat'), null);
  assert.equal(predict([{name:'鸡肉饭',grams:300,notes:'肉种待确认'}], 'staple'), 'rice');
  assert.equal(predict([{name:'牛肉汤',grams:250}], 'meat'), null);
  assert.equal(predict([{name:'面条',grams:150},{name:'米饭',grams:150}], 'staple'), null);
  assert.equal(predict([{name:'米饭',grams:150},{name:'鸡排',grams:300},{name:'汤',grams:200},{name:'配菜',grams:150}], 'staple'), 'rice');
  assert.equal(predict([{name:'牛肉盖饭',grams:200},{name:'米饭',grams:150},{name:'汤',grams:200},{name:'汤',grams:200},{name:'小菜',grams:200}], 'meat'), 'beef');
  assert.equal(predict([{name:'牛肉盖饭',grams:400},{name:'鸡肉沙拉',grams:20}], 'meat'), 'beef');
  assert.equal(predict([{name:'炸猪排饭',grams:350}], 'staple'), 'rice');
  assert.equal(assessField({targets:{staple:{value:'unknown',rationale:'not stated'}}},{items:[{name:'炒饭',grams:100}]},'staple').outcome, 'unscored');
  console.log('Self-test passed: 21 conservative extraction and scoring checks.');
}

function main() {
  if (process.argv.includes('--self-test')) return selfTest();
  const outputIndex = process.argv.indexOf('--output');
  const output = outputIndex >= 0 ? process.argv[outputIndex + 1] : 'output/food-accuracy-20261030/type-assessment.json';
  if (!output || !/^output\/food-accuracy-20261030\/type-assessment[^/]*\.json$/.test(output)) {
    throw new Error('Output must be output/food-accuracy-20261030/type-assessment*.json');
  }
  const labelBytes = fs.readFileSync(path.join(ROOT, LABEL_FILE));
  const doc = JSON.parse(labelBytes);
  const labels = new Map(doc.labels.map(item => [item.id, item]));
  if (labels.size !== doc.labels.length) throw new Error('Duplicate label IDs');
  const runs = [], unlabelled = [], invalid = [], seen = new Set();
  for (const dir of RUN_DIRS) {
    const absolute = path.join(ROOT, dir.path);
    if (!fs.existsSync(absolute)) continue;
    for (const file of fs.readdirSync(absolute).filter(x => x.endsWith('.json') && (!dir.filter || x.includes(dir.filter))).sort()) {
      const relative = `${dir.path}/${file}`, bytes = fs.readFileSync(path.join(ROOT, relative));
      let run;
      try { run = JSON.parse(bytes); } catch (error) { invalid.push({file: relative, error: error.message}); continue; }
      const label = labels.get(run.id);
      if (!label) { unlabelled.push({file: relative, id: run.id ?? null, sha256: hash(bytes)}); continue; }
      if (label.dataset !== dir.dataset || !['baseline','compact'].includes(run.variant)) {
        invalid.push({file: relative, id: run.id, error:'dataset or variant mismatch'}); continue;
      }
      if ((dir.filter && !dir.filter.includes(`.${run.variant}.`)) || !Number.isInteger(run.repeat) || run.repeat < 1) {
        invalid.push({file: relative, id: run.id, error:'directory variant or repeat mismatch'}); continue;
      }
      if (!run.image?.sha256 || run.image.sha256 !== label.imageSha256) {
        invalid.push({file: relative, id: run.id, error:'image SHA-256 differs from source manifest'}); continue;
      }
      const key = `${dir.dataset}:${run.id}:${run.variant}:${run.repeat}`;
      if (seen.has(key)) { invalid.push({file:relative,id:run.id,error:'duplicate run identity'}); continue; }
      seen.add(key);
      const result = run.result && typeof run.result === 'object' ? run.result : {items: []};
      runs.push({id:run.id, dataset:dir.dataset, variant:run.variant, repeat:run.repeat ?? null,
        sourceRun:relative, sourceRunSha256:hash(bytes), imageSha256:run.image?.sha256 ?? null,
        requestedModel:run.requestedModel ?? null, modelDigest:run.modelDigest ?? null,
        recognizerSha256:run.recognizerSha256 ?? null, codeHashes:run.codeHashes ?? null,
        modelNames:[...new Set((Array.isArray(run.calls) ? run.calls : []).map(c=>c?.model).filter(Boolean))],
        elapsedMs:typeof run.elapsedMs === 'number' && Number.isFinite(run.elapsedMs) ? run.elapsedMs : null,
        error:run.error ?? null, source:{merchant:label.merchant, dish:label.dish, page:label.sourcePage,
          ingredients:label.sourceIngredients, claimedStaple:label.sourceClaimedStaple,
          claimedMeat:label.sourceClaimedMeat, review:label.sourceReview, visualUncertainties:label.visualUncertainties},
        fields:{staple:assessField(label,result,'staple'),meat:assessField(label,result,'meat')}});
    }
  }
  const groups = {};
  for (const dataset of ['previous','holdout']) for (const variant of ['baseline','compact']) {
    const subset = runs.filter(r=>r.dataset===dataset && r.variant===variant);
    groups[`${dataset}.${variant}`] = byFields(subset);
  }
  const matched = {};
  for (const dataset of ['previous','holdout']) {
    const ids = [...new Set(runs.filter(r=>r.dataset===dataset && r.variant==='baseline' && r.repeat===1).map(r=>r.id))]
      .filter(id=>runs.some(r=>r.dataset===dataset && r.variant==='compact' && r.repeat===1 && r.id===id)).sort();
    matched[dataset] = {imageIds:ids, baseline:byFields(runs.filter(r=>r.dataset===dataset && r.variant==='baseline' && r.repeat===1 && ids.includes(r.id))),
      compact:byFields(runs.filter(r=>r.dataset===dataset && r.variant==='compact' && r.repeat===1 && ids.includes(r.id)))};
  }
  const missing = doc.labels.flatMap(label => ['baseline','compact'].filter(variant =>
    !runs.some(r=>r.id===label.id && r.dataset===label.dataset && r.variant===variant && r.repeat===1))
    .map(variant=>({id:label.id,dataset:label.dataset,variant,repeat:1})));
  const report = {schemaVersion:1, createdAt:new Date().toISOString(), labels:LABEL_FILE, labelsSha256:hash(labelBytes),
    evaluator:'server/scripts/assess-food-types.cjs', evaluatorSha256:hash(fs.readFileSync(__filename)),
    protocol:{targets:'Source-menu claims, not a full recipe or visual proof; unknown source targets are unscored.',
      claims:'Only explicit names count; uncertainty/inferred labels abstain. Components must be at least 20% of their reported parent weight; top-level items need 20% of total reported weight or a named dish at least half the largest item. Explicit named main dishes take priority. Conflicts abstain.',
      ingredientVerification:'All individual names remain unverified; absence from a non-exhaustive merchant list is never treated as false.',
      denominators:'validAssertions=correct+wrong; wrongPerValidAssertions=wrong/validAssertions; answerCoverage=validAssertions/knownTargets; correctPerAllKnownTargets=correct/knownTargets. Unknown targets are excluded.',
      repeats:'Group summaries count each run; matched summaries pair only r1 runs on the same labeled images.',
      limits:'Model grams and prominence are unverified; review every wrong/abstain/unscored result against original images and source. No caloric accuracy is assessed.'},
    groups, matchedR1:matched, missingR1:missing, unlabelledRuns:unlabelled, invalidRuns:invalid, runs};
  fs.writeFileSync(path.join(ROOT,output),JSON.stringify(report,null,2)+'\n');
  console.log(JSON.stringify({output,runs:runs.length,missing:missing.length,invalid:invalid.length,unlabelled:unlabelled.length,groups},null,2));
}
try { main(); } catch (error) { console.error(error.message); process.exitCode = 1; }
