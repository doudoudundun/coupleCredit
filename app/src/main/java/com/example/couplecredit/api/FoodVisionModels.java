package com.example.couplecredit.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 食物拍照/文字识别的领域模型（docs/FOOD_AI_RECOGNITION_SPEC_20261026.md §3）。
 *
 * <p>关键口径：
 * <ul>
 * <li>识别结果是<b>草稿</b>，营养数值由服务端按营养库计算；客户端只在「改克数」时做线性等比缩放
 * （new = old × 新克数 ÷ 旧克数），不重算库数据；</li>
 * <li>{@code unitBased=true} 表示克数由「份数 × 库内单位克重」得出（一个鸡蛋恒 50g），可信度高；</li>
 * <li>{@code kcal=null} 表示库外食物且模型没给出每百克热量——必须由用户手填，不能当 0 处理；</li>
 * <li>保存时服务端按 items 重算总量，客户端 totals 仅供展示，不要当权威值提交。</li>
 * </ul>
 */
public final class FoodVisionModels {

    /** 与 /api/calorie/record 的服务端单项边界一致。 */
    public static final double MAX_RECORD_GRAMS = 5000d;
    public static final double MAX_RECORD_KCAL = 20000d;

    private FoodVisionModels() {
    }

    /** analyze 响应 data */
    public static final class AnalysisResult {
        /** image / text / text-fallback */
        public String source;
        /** true = 模型不可用，结果来自营养库直查 */
        public boolean degraded;
        /** 仅 degraded 时：VISION_CALL_FAILED / VISION_TIMEOUT / ... */
        public String reason;
        /**
         * 服务端留存的那张 1024px 缩略图（/uploads/xxx.jpg）；文字识别与落盘失败时为 null。
         * 保存记录时原样带回 record，历史里才有图可看。
         */
        public String imageUrl;
        /** 可选像素视觉的总状态；与普通识别 degraded 相互独立。 */
        public VisualSummary visual;
        public List<AnalysisItem> items = new ArrayList<>();
        public Totals totals;
        /** 仅降级时：库内候选，供用户挑选 */
        public List<AnalysisItem> candidates = new ArrayList<>();

        public boolean isTextFallback() {
            return "text-fallback".equals(source);
        }
    }

    /** A nutrient's coverage is independent of its value and of estimate accuracy. */
    public static final class NutritionCoverage {
        public String calories;
        public String protein;
        public String fat;
        public String carb;

        public NutritionCoverage copy() {
            NutritionCoverage copy = new NutritionCoverage();
            copy.calories = calories;
            copy.protein = protein;
            copy.fat = fat;
            copy.carb = carb;
            return copy;
        }
    }

    public static final class NutritionSources {
        public String calories;
        public String protein;
        public String fat;
        public String carb;

        public NutritionSources copy() {
            NutritionSources copy = new NutritionSources();
            copy.calories = calories;
            copy.protein = protein;
            copy.fat = fat;
            copy.carb = carb;
            return copy;
        }
    }

    public static final class Portion {
        public String basis;
        public Double confidence;
        public Double[] rangeGrams;
        public String source;
        public String notes;

        public Portion copy() {
            Portion copy = new Portion();
            copy.basis = basis;
            copy.confidence = confidence;
            copy.rangeGrams = rangeGrams == null ? null : rangeGrams.clone();
            copy.source = source;
            copy.notes = notes;
            return copy;
        }

        Portion scaled(double ratio) {
            Portion result = copy();
            if (result.rangeGrams != null) {
                for (int i = 0; i < result.rangeGrams.length; i++) {
                    result.rangeGrams[i] = result.rangeGrams[i] == null ? null : result.rangeGrams[i] * ratio;
                }
            }
            return result;
        }

        void discardInvalidRange(double grams) {
            if (rangeGrams == null) return;
            if (rangeGrams.length == 2 && rangeGrams[0] != null && rangeGrams[1] != null
                    && isPositiveFinite(rangeGrams[0]) && isPositiveFinite(rangeGrams[1])
                    && rangeGrams[0] <= grams && rangeGrams[1] >= grams && rangeGrams[1] <= 100000d) return;
            rangeGrams = null;
            String prefix = notes == null ? "" : notes.trim();
            if (prefix.length() > 170) prefix = prefix.substring(0, 170);
            notes = (prefix.isEmpty() ? "" : prefix + "；") + "调整后估计范围不可用";
        }
    }

    /** Nutrients are totals for this component's estimated portion, not per 100 g. */
    public static final class Component {
        public String name;
        public String displayName;
        public Double grams;
        public Double confidence;
        public String basis;
        public Double kcal;
        public Double protein;
        public Double fat;
        public Double carb;
        public Integer foodId;
        public Boolean matched;
        public Boolean estimated;
        public String nutritionSource;
        public NutritionSources nutritionSources;
        public NutritionCoverage nutritionCoverage;
        public List<String> nutritionWarnings;

        public Component copy() {
            Component copy = new Component();
            copy.name = name;
            copy.displayName = displayName;
            copy.grams = grams;
            copy.confidence = confidence;
            copy.basis = basis;
            copy.kcal = kcal;
            copy.protein = protein;
            copy.fat = fat;
            copy.carb = carb;
            copy.foodId = foodId;
            copy.matched = matched;
            copy.estimated = estimated;
            copy.nutritionSource = nutritionSource;
            copy.nutritionSources = nutritionSources == null ? null : nutritionSources.copy();
            copy.nutritionCoverage = nutritionCoverage == null ? null : nutritionCoverage.copy();
            copy.nutritionWarnings = nutritionWarnings == null ? null : new ArrayList<>(nutritionWarnings);
            return copy;
        }

        Component scaled(double ratio) {
            Component copy = copy();
            // Keep small positive components positive; rounding here can turn them into 0 g
            // and makes the server reject an otherwise valid adjusted portion.
            copy.grams = grams == null ? null : grams * ratio;
            copy.kcal = scaleKcal(kcal, ratio);
            copy.protein = scaleNullable(protein, ratio);
            copy.fat = scaleNullable(fat, ratio);
            copy.carb = scaleNullable(carb, ratio);
            return copy;
        }
    }

    private static List<Component> copyComponents(List<Component> components, double ratio) {
        if (components == null) return null;
        List<Component> copies = new ArrayList<>();
        for (Component component : components) {
            if (component != null) copies.add(ratio == 1d ? component.copy() : component.scaled(ratio));
        }
        return copies;
    }

    public static final class VisualSummary {
        public String status;
        public String reason;
        public String model;
        public Double encodeMs;
        public Double elapsedMs;
    }

    /** 已转正、长边 1024 图片上的归一化点。 */
    public static final class VisualPoint {
        public float x;
        public float y;

        public VisualPoint() { }

        public VisualPoint(float x, float y) {
            this.x = x;
            this.y = y;
        }

        public VisualPoint copy() {
            return new VisualPoint(x, y);
        }
    }

    /** 一项食物自己的几何与派生图；绝不通过列表位置共享。 */
    public static final class VisualInfo {
        public int version = 1;
        /** ready / manual / unavailable / rejected */
        public String status;
        public String source;
        public String reason;
        public float[] box;
        public VisualPoint anchor;
        public List<List<VisualPoint>> contours = new ArrayList<>();
        public String cutoutUrl;
        public int imageWidth;
        public int imageHeight;
        public Double maskAreaRatio;

        public boolean hasLocation() {
            return anchor != null && isUnit(anchor.x) && isUnit(anchor.y)
                    && ("ready".equals(status) || "manual".equals(status));
        }

        public boolean isReady() {
            return "ready".equals(status);
        }

        public VisualInfo copy() {
            VisualInfo copy = new VisualInfo();
            copy.version = version;
            copy.status = status;
            copy.source = source;
            copy.reason = reason;
            copy.box = box == null ? null : box.clone();
            copy.anchor = anchor == null ? null : anchor.copy();
            if (contours != null) {
                for (List<VisualPoint> polygon : contours) {
                    List<VisualPoint> points = new ArrayList<>();
                    if (polygon != null) {
                        for (VisualPoint point : polygon) {
                            if (point != null) points.add(point.copy());
                        }
                    }
                    copy.contours.add(points);
                }
            }
            copy.cutoutUrl = cutoutUrl;
            copy.imageWidth = imageWidth;
            copy.imageHeight = imageHeight;
            copy.maskAreaRatio = maskAreaRatio;
            return copy;
        }

        public static VisualInfo manual(float x, float y) {
            VisualInfo visual = new VisualInfo();
            visual.status = "manual";
            visual.source = "manual";
            visual.anchor = new VisualPoint(x, y);
            return visual;
        }

        private static boolean isUnit(float value) {
            return !Float.isNaN(value) && !Float.isInfinite(value) && value >= 0 && value <= 1;
        }
    }

    /** 单项食物（识别草稿 / 确认页编辑态共用） */
    public static final class AnalysisItem {
        /** 与数组位置无关的稳定关联键。 */
        public String itemId;
        public VisualInfo visual;
        /** 模型原始名 */
        public String name;
        /** 营养库规范名（未命中时同 name） */
        public String displayName;
        public Double count;
        /** 个/碗/份… 可空 */
        public String unit;
        /** 当前克数（确认页可编辑） */
        public double grams;
        /** 克数是否由 count × 库内单位克重算出 */
        public boolean unitBased;
        public Double confidence;
        public Integer foodId;
        public boolean matched;
        /** 来自待审核的 AI 入库条目 */
        public boolean estimated;
        /** 本项热量；null = 未识别，需用户手填 */
        public Double kcal;
        public Double protein;
        public Double fat;
        public Double carb;
        public List<Component> components;
        public String componentCoverage;
        public String componentWarning;
        public Portion portion;
        public String nutritionSource;
        public NutritionSources nutritionSources;
        public NutritionCoverage nutritionCoverage;
        public List<String> nutritionWarnings;

        /**
         * 识别结果落地时的基准值，用于线性重算；不参与网络序列化。
         * 换食物（重新选库内条目）时会一并重置。
         */
        public transient double baseGrams;
        public transient Double baseKcal;
        public transient Double baseProtein;
        public transient Double baseFat;
        public transient Double baseCarb;
        public transient List<Component> baseComponents;
        public transient Portion basePortion;
        /** 用户改过克数后，原来的数量 / 标准克重已不再代表当前份量。 */
        public transient boolean gramsAdjusted;
        /** 热量是用户手填的，确认页可允许再次更正。 */
        public transient boolean userEnteredKcal;

        /**
         * 保存进程内/Activity 重建草稿时使用的轻量快照。明确复制 transient 缩放锚点，
         * 不让网络序列化或普通 Gson 默认规则决定本地恢复口径。
         */
        public SavedDraftItem snapshotForRestore() {
            SavedDraftItem snapshot = new SavedDraftItem();
            snapshot.itemId = itemId;
            snapshot.visual = visual == null ? null : visual.copy();
            snapshot.name = name;
            snapshot.displayName = displayName;
            snapshot.count = count;
            snapshot.unit = unit;
            snapshot.grams = grams;
            snapshot.unitBased = unitBased;
            snapshot.confidence = confidence;
            snapshot.foodId = foodId;
            snapshot.matched = matched;
            snapshot.estimated = estimated;
            snapshot.kcal = kcal;
            snapshot.protein = protein;
            snapshot.fat = fat;
            snapshot.carb = carb;
            snapshot.components = copyComponents(components, 1);
            snapshot.componentCoverage = componentCoverage;
            snapshot.componentWarning = componentWarning;
            snapshot.portion = portion == null ? null : portion.copy();
            snapshot.nutritionSource = nutritionSource;
            snapshot.nutritionSources = nutritionSources == null ? null : nutritionSources.copy();
            snapshot.nutritionCoverage = nutritionCoverage == null ? null : nutritionCoverage.copy();
            snapshot.nutritionWarnings = nutritionWarnings == null ? null : new ArrayList<>(nutritionWarnings);
            snapshot.baseGrams = baseGrams;
            snapshot.baseKcal = baseKcal;
            snapshot.baseProtein = baseProtein;
            snapshot.baseFat = baseFat;
            snapshot.baseCarb = baseCarb;
            snapshot.baseComponents = copyComponents(baseComponents, 1);
            snapshot.basePortion = basePortion == null ? null : basePortion.copy();
            snapshot.gramsAdjusted = gramsAdjusted;
            snapshot.userEnteredKcal = userEnteredKcal;
            return snapshot;
        }

        public static AnalysisItem restore(SavedDraftItem snapshot) {
            if (snapshot == null) return null;
            AnalysisItem item = new AnalysisItem();
            item.itemId = snapshot.itemId;
            item.ensureItemId();
            item.visual = snapshot.visual == null ? null : snapshot.visual.copy();
            item.name = snapshot.name;
            item.displayName = snapshot.displayName;
            item.count = snapshot.count;
            item.unit = snapshot.unit;
            item.grams = snapshot.grams;
            item.unitBased = snapshot.unitBased;
            item.confidence = snapshot.confidence;
            item.foodId = snapshot.foodId;
            item.matched = snapshot.matched;
            item.estimated = snapshot.estimated;
            item.kcal = snapshot.kcal;
            item.protein = snapshot.protein;
            item.fat = snapshot.fat;
            item.carb = snapshot.carb;
            item.components = copyComponents(snapshot.components, 1);
            item.componentCoverage = snapshot.componentCoverage;
            item.componentWarning = snapshot.componentWarning;
            item.portion = snapshot.portion == null ? null : snapshot.portion.copy();
            item.nutritionSource = snapshot.nutritionSource;
            item.nutritionSources = snapshot.nutritionSources == null ? null : snapshot.nutritionSources.copy();
            item.nutritionCoverage = snapshot.nutritionCoverage == null ? null : snapshot.nutritionCoverage.copy();
            item.nutritionWarnings = snapshot.nutritionWarnings == null ? null : new ArrayList<>(snapshot.nutritionWarnings);
            item.baseGrams = snapshot.baseGrams;
            item.baseKcal = snapshot.baseKcal;
            item.baseProtein = snapshot.baseProtein;
            item.baseFat = snapshot.baseFat;
            item.baseCarb = snapshot.baseCarb;
            item.baseComponents = copyComponents(snapshot.baseComponents, 1);
            item.basePortion = snapshot.basePortion == null ? null : snapshot.basePortion.copy();
            item.gramsAdjusted = snapshot.gramsAdjusted;
            item.userEnteredKcal = snapshot.userEnteredKcal;
            return item;
        }

        public String ensureItemId() {
            if (itemId == null || !itemId.matches("[a-f0-9]{16}")) {
                itemId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            }
            return itemId;
        }

        public String label() {
            String value = displayName != null && !displayName.trim().isEmpty() ? displayName : name;
            return value == null || value.trim().isEmpty() ? "未命名食物" : value.trim();
        }

        public boolean hasKcal() {
            return !"unknown".equals(coverageState(kcal,
                    nutritionCoverage == null ? null : nutritionCoverage.calories));
        }

        /** 把当前克数与营养值记为缩放基准（识别结果落地、换食物后调用） */
        public void rebase() {
            baseGrams = grams;
            baseKcal = kcal;
            baseProtein = protein;
            baseFat = fat;
            baseCarb = carb;
            baseComponents = copyComponents(components, 1);
            basePortion = portion == null ? null : portion.copy();
        }

        /**
         * 按克数等比重算热量与宏量。
         *
         * <p>基准是 {@link #baseKcal} 等原始识别值而不是当前值——否则「100g → 200g → 150g」
         * 会按 200g 的结果再乘 0.75，越改越偏。反复修改必须以原始识别值为锚点。
         *
         * @return false = 缺少基准克数（如手动新增项），调用方应改为重查营养库
         */
        public boolean rescale(double newGrams) {
            if (!isPositiveFinite(baseGrams) || !isValidRecordGrams(newGrams)) return false;
            double ratio = newGrams / baseGrams;
            if (!isFinite(ratio)) return false;
            if (baseComponents != null) for (Component component : baseComponents) {
                if (component != null && component.grams != null
                        && (!isPositiveFinite(component.grams * ratio) || component.grams * ratio > MAX_RECORD_GRAMS)) {
                    return false;
                }
            }
            boolean changed = Math.abs(newGrams - grams) > 0.000001d;
            grams = newGrams;
            kcal = scaleKcal(baseKcal, ratio);
            protein = scaleNullable(baseProtein, ratio);
            fat = scaleNullable(baseFat, ratio);
            carb = scaleNullable(baseCarb, ratio);
            components = copyComponents(baseComponents, ratio);
            portion = basePortion == null ? null : basePortion.scaled(ratio);
            if (portion != null) portion.discardInvalidRange(newGrams);
            syncComponentTotals();
            if (changed) {
                // 用户改了总克数后，旧 count / unitBased 已失真；保存时也只发送克数。
                count = null;
                unit = null;
                unitBased = false;
                gramsAdjusted = true;
            }
            return true;
        }

        /** Mirror record's per-component rounding when a nutrient comes from components. */
        private void syncComponentTotals() {
            if (components == null || components.isEmpty() || "invalid_weight".equals(componentWarning)) return;
            List<AnalysisItem> values = new ArrayList<>();
            for (Component component : components) {
                if (component == null) continue;
                AnalysisItem value = new AnalysisItem();
                value.kcal = component.kcal;
                value.protein = component.protein;
                value.fat = component.fat;
                value.carb = component.carb;
                value.nutritionCoverage = component.nutritionCoverage;
                values.add(value);
            }
            Totals sum = sum(values);
            boolean complete = "complete".equals(componentCoverage);
            if (nutritionCoverage == null) nutritionCoverage = coverageForValues(kcal, protein, fat, carb);
            if (nutritionSources == null) nutritionSources = new NutritionSources();
            if ("components".equals(nutritionSources.calories)
                    || (nutritionSources.calories == null && "components".equals(nutritionSource))) {
                kcal = sum.calories;
                nutritionCoverage.calories = componentFieldCoverage(sum.nutritionCoverage.calories, complete);
                nutritionSources.calories = kcal == null ? null : "components";
            }
            if ("components".equals(nutritionSources.protein)
                    || (nutritionSources.protein == null && "components".equals(nutritionSource))) {
                protein = sum.protein;
                nutritionCoverage.protein = componentFieldCoverage(sum.nutritionCoverage.protein, complete);
                nutritionSources.protein = protein == null ? null : "components";
            }
            if ("components".equals(nutritionSources.fat)
                    || (nutritionSources.fat == null && "components".equals(nutritionSource))) {
                fat = sum.fat;
                nutritionCoverage.fat = componentFieldCoverage(sum.nutritionCoverage.fat, complete);
                nutritionSources.fat = fat == null ? null : "components";
            }
            if ("components".equals(nutritionSources.carb)
                    || (nutritionSources.carb == null && "components".equals(nutritionSource))) {
                carb = sum.carb;
                nutritionCoverage.carb = componentFieldCoverage(sum.nutritionCoverage.carb, complete);
                nutritionSources.carb = carb == null ? null : "components";
            }
        }

        private static String componentFieldCoverage(String coverage, boolean complete) {
            return "unknown".equals(coverage) ? "unknown" : complete ? coverage : "partial";
        }

        /**
         * 只改名称，不动热量与宏量：数值是按原食物算的，用户只是纠正叫法。
         * 真要换成另一种食物请走 {@link #replaceWith}（会按库内 per-100g 重算）。
         *
         * <p>改名后清掉 foodId / matched：原匹配关系已经不成立，记录里不该再带
         * 「已命中营养库第 N 条」的错误引用。
         */
        public void rename(String newName) {
            String value = newName == null ? "" : newName.trim();
            if (value.isEmpty()) return;
            if (value.equals(label())) return;
            name = value;
            displayName = value;
            foodId = null;
            matched = false;
        }

        /**
         * 库外食物模型没给热量（{@code kcal == null}）时由用户手填：把当前克数与该热量
         * 锚定为新的缩放基准，之后改克数仍按比例换算。
         *
         * <p>宏量一律清空——用户只说了热量，蛋白/脂肪/碳水没有依据，不能编造。
         */
        public boolean applyManualKcal(double kcalValue, double gramsValue) {
            if (!isValidManualKcal(kcalValue) || !isValidRecordGrams(gramsValue)) return false;
            boolean changedGrams = Math.abs(gramsValue - grams) > 0.000001d;
            grams = gramsValue;
            if (changedGrams) {
                count = null;
                unit = null;
                unitBased = false;
                gramsAdjusted = true;
            }
            kcal = (double) Math.round(kcalValue);
            protein = null;
            fat = null;
            carb = null;
            clearRecognitionDetails();
            foodId = null;
            matched = false;
            estimated = false;
            nutritionSource = "manual";
            nutritionSources = new NutritionSources();
            nutritionSources.calories = "manual";
            nutritionCoverage = new NutritionCoverage();
            nutritionCoverage.calories = "complete";
            nutritionCoverage.protein = nutritionCoverage.fat = nutritionCoverage.carb = "unknown";
            rebase();
            userEnteredKcal = true;
            return true;
        }

        /** 用库内条目替换本项（换食物）：按新条目 per-100g 数据重算，基准克数保留 */
        public void replaceWith(NutritionOption option, double keepGrams) {
            if (option == null) return;
            name = option.name;
            displayName = option.name;
            foodId = option.id;
            matched = true;
            estimated = !option.verified;
            unit = option.unit;
            grams = keepGrams > 0 ? keepGrams : (option.gramsPerUnit != null ? option.gramsPerUnit : 100d);
            Nutrition nutrition = option.nutritionFor(grams);
            kcal = nutrition.kcal;
            protein = nutrition.protein;
            fat = nutrition.fat;
            carb = nutrition.carb;
            clearRecognitionDetails();
            nutritionSource = option.verified ? "verified_database" : "unverified_database";
            nutritionSources = new NutritionSources();
            nutritionSources.calories = kcal == null ? null : nutritionSource;
            nutritionSources.protein = protein == null ? null : nutritionSource;
            nutritionSources.fat = fat == null ? null : nutritionSource;
            nutritionSources.carb = carb == null ? null : nutritionSource;
            nutritionCoverage = coverageForValues(kcal, protein, fat, carb);
            count = null;
            unitBased = false;
            gramsAdjusted = false;
            userEnteredKcal = false;
            // 换成了另一种食物，旧区域绝不能沿用；itemId 保留用于定位这个编辑槽位。
            visual = null;
            rebase();
        }

        private void clearRecognitionDetails() {
            components = null;
            componentCoverage = null;
            componentWarning = null;
            portion = null;
            nutritionSource = null;
            nutritionSources = null;
            nutritionCoverage = null;
            nutritionWarnings = null;
            confidence = null;
            baseComponents = null;
            basePortion = null;
        }

        public AnalysisItem copy() {
            AnalysisItem copy = new AnalysisItem();
            copy.itemId = itemId;
            copy.visual = visual == null ? null : visual.copy();
            copy.name = name;
            copy.displayName = displayName;
            copy.count = count;
            copy.unit = unit;
            copy.grams = grams;
            copy.unitBased = unitBased;
            copy.confidence = confidence;
            copy.foodId = foodId;
            copy.matched = matched;
            copy.estimated = estimated;
            copy.kcal = kcal;
            copy.protein = protein;
            copy.fat = fat;
            copy.carb = carb;
            copy.components = copyComponents(components, 1);
            copy.componentCoverage = componentCoverage;
            copy.componentWarning = componentWarning;
            copy.portion = portion == null ? null : portion.copy();
            copy.nutritionSource = nutritionSource;
            copy.nutritionSources = nutritionSources == null ? null : nutritionSources.copy();
            copy.nutritionCoverage = nutritionCoverage == null ? null : nutritionCoverage.copy();
            copy.nutritionWarnings = nutritionWarnings == null ? null : new ArrayList<>(nutritionWarnings);
            copy.baseGrams = baseGrams;
            copy.baseKcal = baseKcal;
            copy.baseProtein = baseProtein;
            copy.baseFat = baseFat;
            copy.baseCarb = baseCarb;
            copy.baseComponents = copyComponents(baseComponents, 1);
            copy.basePortion = basePortion == null ? null : basePortion.copy();
            copy.gramsAdjusted = gramsAdjusted;
            copy.userEnteredKcal = userEnteredKcal;
            return copy;
        }

        /** 客户端求和，仅用于确认页展示 */
        public static Totals sum(List<AnalysisItem> items) {
            Totals totals = new Totals();
            double[] sums = new double[4];
            int[] known = new int[4];
            boolean[] partial = new boolean[4];
            int count = 0;
            if (items != null) for (AnalysisItem item : items) {
                if (item == null) continue;
                count++;
                Double[] values = {item.kcal, item.protein, item.fat, item.carb};
                NutritionCoverage c = item.nutritionCoverage;
                String[] states = c == null ? new String[4]
                        : new String[]{c.calories, c.protein, c.fat, c.carb};
                for (int i = 0; i < values.length; i++) {
                    String state = coverageState(values[i], states[i]);
                    if (!"unknown".equals(state)) {
                        sums[i] += values[i];
                        known[i]++;
                        partial[i] |= "partial".equals(state);
                    }
                }
            }
            totals.calories = known[0] == 0 ? null : sums[0];
            totals.protein = known[1] == 0 ? null : round1(sums[1]);
            totals.fat = known[2] == 0 ? null : round1(sums[2]);
            totals.carb = known[3] == 0 ? null : round1(sums[3]);
            totals.nutritionCoverage = new NutritionCoverage();
            totals.nutritionCoverage.calories = aggregateCoverage(known[0], count, partial[0]);
            totals.nutritionCoverage.protein = aggregateCoverage(known[1], count, partial[1]);
            totals.nutritionCoverage.fat = aggregateCoverage(known[2], count, partial[2]);
            totals.nutritionCoverage.carb = aggregateCoverage(known[3], count, partial[3]);
            return totals;
        }
    }

    /** DTO used only by the Android confirmation-draft snapshot. */
    public static final class SavedDraftItem {
        public String itemId;
        public VisualInfo visual;
        public String name;
        public String displayName;
        public Double count;
        public String unit;
        public double grams;
        public boolean unitBased;
        public Double confidence;
        public Integer foodId;
        public boolean matched;
        public boolean estimated;
        public Double kcal;
        public Double protein;
        public Double fat;
        public Double carb;
        public List<Component> components;
        public String componentCoverage;
        public String componentWarning;
        public Portion portion;
        public String nutritionSource;
        public NutritionSources nutritionSources;
        public NutritionCoverage nutritionCoverage;
        public List<String> nutritionWarnings;
        public double baseGrams;
        public Double baseKcal;
        public Double baseProtein;
        public Double baseFat;
        public Double baseCarb;
        public List<Component> baseComponents;
        public Portion basePortion;
        public boolean gramsAdjusted;
        public boolean userEnteredKcal;
    }

    /** 汇总值（识别返回的 totals，或客户端按 items 求和） */
    public static final class Totals {
        public Double calories;
        public Double protein;
        public Double fat;
        public Double carb;
        public NutritionCoverage nutritionCoverage;
    }

    /** 营养库条目（/api/nutrition/search） */
    public static final class NutritionOption {
        public Integer id;
        public String name;
        public String unit;
        public String category;
        public Double caloriesPer100g;
        public Double proteinPer100g;
        public Double fatPer100g;
        public Double carbPer100g;
        public Double gramsPerUnit;
        public Double caloriesPerUnit;
        public String source;
        public boolean verified;

        public String subtitle() {
            StringBuilder builder = new StringBuilder();
            if (caloriesPer100g != null) {
                builder.append("每 100g ").append(round0(caloriesPer100g)).append(" kcal");
            } else if (caloriesPerUnit != null) {
                builder.append("每").append(unit == null ? "份" : unit)
                        .append(' ').append(round0(caloriesPerUnit)).append(" kcal");
            } else {
                builder.append("库内无热量数据");
            }
            if (source != null && !source.isEmpty()) {
                builder.append(" · ").append(sourceLabel(source));
            } else if (!verified) {
                builder.append(" · 待审核");
            }
            return builder.toString();
        }

        private static String sourceLabel(String source) {
            if ("ai".equals(source)) return "AI 估算";
            if ("manual".equals(source)) return "已校对";
            if ("seed".equals(source)) return "标准库";
            return source;
        }

        /** 按指定克数换算热量与宏量；无 per-100g 时退回「单位热量 × 单位数」 */
        public Nutrition nutritionFor(double grams) {
            Nutrition nutrition = new Nutrition();
            if (grams > 0) {
                double ratio = grams / 100d;
                if (caloriesPer100g != null) nutrition.kcal = round0(caloriesPer100g * ratio);
                nutrition.protein = scaleNullable(proteinPer100g, ratio);
                nutrition.fat = scaleNullable(fatPer100g, ratio);
                nutrition.carb = scaleNullable(carbPer100g, ratio);
            }
            if (nutrition.kcal == null && caloriesPerUnit != null && gramsPerUnit != null && gramsPerUnit > 0) {
                nutrition.kcal = round0(caloriesPerUnit * (grams / gramsPerUnit));
            }
            return nutrition;
        }
    }

    /** 换算结果；kcal 为 null 表示库里也没有热量数据 */
    public static final class Nutrition {
        public Double kcal;
        public Double protein;
        public Double fat;
        public Double carb;
    }

    /** 保存请求（POST /api/calorie/record 的 AI 路径） */
    public static final class RecordDraft {
        /** cook / eat_out / manual */
        public String mealType = "manual";
        /** auto = AI 识别；manual = 全手填 */
        public String calorieSource = "auto";
        public String title;
        public String eatenAt;
        public String imageUrl;
        public final List<AnalysisItem> items = new ArrayList<>();

        /** 默认标题：前三项食物名拼接，与服务端回退规则一致 */
        public String resolveTitle() {
            if (title != null && !title.trim().isEmpty()) return title.trim();
            StringBuilder builder = new StringBuilder();
            int used = 0;
            for (AnalysisItem item : items) {
                if (item == null) continue;
                if (used >= 3) break;
                if (builder.length() > 0) builder.append('、');
                builder.append(item.label());
                used++;
            }
            return builder.length() == 0 ? "拍照记录" : builder.toString();
        }
    }

    /**
     * 待人工审核的营养条目（AI 识别时库里没有、自动入库的那批，verified=0）。
     *
     * <p>审核改的是全局共享表：一条 AI 估算错误的热量被置成已校对，所有人的热量计算都会跟着变。
     */
    public static final class NutritionPendingItem {
        public Integer id;
        public String name;
        public Double caloriesPer100g;
        public Double proteinPer100g;
        public Double fatPer100g;
        public Double carbPer100g;
        public String createdAt;
    }

    // ===== 数值工具（与确认页展示口径一致，避免各处四舍五入口径不一） =====

    public static String coverageState(Double value, String coverage) {
        if (value == null || !isFinite(value) || value < 0 || "unknown".equals(coverage)) return "unknown";
        return "partial".equals(coverage) ? "partial" : "complete";
    }

    private static String aggregateCoverage(int known, int count, boolean partial) {
        if (known == 0) return "unknown";
        return partial || known < count ? "partial" : "complete";
    }

    public static NutritionCoverage coverageForValues(Double calories, Double protein, Double fat, Double carb) {
        NutritionCoverage coverage = new NutritionCoverage();
        coverage.calories = coverageState(calories, null);
        coverage.protein = coverageState(protein, null);
        coverage.fat = coverageState(fat, null);
        coverage.carb = coverageState(carb, null);
        return coverage;
    }

    public static String nutrientText(Double value, String coverage, String unit) {
        String state = coverageState(value, coverage);
        if ("unknown".equals(state)) return "待补";
        return formatNumber(value) + unit + ("partial".equals(state) ? "（部分）" : "");
    }

    /** Short text shared by confirmation and history; details are estimates, never assertions of ingredients. */
    public static String detailText(AnalysisItem item) {
        if (item == null) return "";
        StringBuilder result = new StringBuilder();
        if (item.portion != null) {
            Portion p = item.portion;
            if (p.rangeGrams != null && p.rangeGrams.length == 2
                    && p.rangeGrams[0] != null && p.rangeGrams[1] != null) {
                result.append("份量估计范围 ").append(formatNumber(p.rangeGrams[0]))
                        .append("–").append(formatNumber(p.rangeGrams[1])).append(" g");
            }
            String portionSource = portionSourceLabel(p.source);
            if (!portionSource.isEmpty()) {
                if (result.length() > 0) result.append(" · ");
                result.append(portionSource);
            }
            if (p.notes != null && !p.notes.trim().isEmpty()) {
                if (result.length() > 0) result.append(" · ");
                result.append(p.notes.trim());
            }
        }
        String itemSource = sourceDetails(item.nutritionSource, item.nutritionSources);
        if (!itemSource.isEmpty()) {
            if (result.length() > 0) result.append('\n');
            result.append("营养来源：").append(itemSource);
        }
        if ("invalid_weight".equals(item.componentWarning)) {
            if (result.length() > 0) result.append('\n');
            result.append("食材克重与整菜不符，不能据此汇总，请核对");
        }
        if (item.nutritionWarnings != null && !item.nutritionWarnings.isEmpty()) {
            String warning = null;
            if (item.nutritionWarnings.contains("cooked_state_unverified")) {
                warning = "营养库食材生熟状态未确认，未采用该库值";
            } else if (item.nutritionWarnings.contains("component_weight_exceeds_parent")
                    && !"invalid_weight".equals(item.componentWarning)) {
                warning = "食材克重与整菜不符，不能据此汇总，请核对";
            } else if (!"invalid_weight".equals(item.componentWarning)) {
                warning = "营养估计需核对";
            }
            if (warning != null) {
                if (result.length() > 0) result.append('\n');
                result.append(warning);
            }
        }
        if (item.components != null && !item.components.isEmpty()) {
            if (result.length() > 0) result.append('\n');
            result.append("估计食材");
            if ("partial".equals(item.componentCoverage)) result.append("（部分）");
            result.append("：");
            for (Component component : item.components) {
                if (component == null) continue;
                String name = component.displayName != null && !component.displayName.trim().isEmpty()
                        ? component.displayName : component.name;
                result.append('\n').append(name == null || name.trim().isEmpty() ? "未命名食材" : name.trim());
                if (component.grams != null && isPositiveFinite(component.grams)) {
                    result.append(" · 约 ").append(component.grams < 0.1 ? "<0.1" : formatNumber(component.grams)).append(" g");
                } else result.append(" · 克重待补");
                result.append(" · ").append("visible".equals(component.basis) ? "可见"
                        : "inferred".equals(component.basis) ? "推测" : "依据未记录");
                NutritionCoverage coverage = component.nutritionCoverage;
                result.append(" · 热量 ").append(nutrientText(component.kcal,
                        coverage == null ? null : coverage.calories, " kcal"));
                String source = sourceDetails(component.nutritionSource, component.nutritionSources);
                result.append(" · 营养来源：").append(source.isEmpty() ? "未记录" : source);
                if (component.nutritionWarnings != null && !component.nutritionWarnings.isEmpty()) {
                    result.append(component.nutritionWarnings.contains("cooked_state_unverified")
                            ? " · 生熟状态未确认，未采用该库值" : " · 营养估计需核对");
                }
                result.append('\n').append("  蛋白 ").append(nutrientText(component.protein,
                        coverage == null ? null : coverage.protein, " g"))
                        .append(" · 脂肪 ").append(nutrientText(component.fat,
                                coverage == null ? null : coverage.fat, " g"))
                        .append(" · 碳水 ").append(nutrientText(component.carb,
                                coverage == null ? null : coverage.carb, " g"));
            }
        }
        return result.toString();
    }

    private static String portionSourceLabel(String source) {
        if ("visual_estimate".equals(source)) return "目测估计";
        if ("text_description".equals(source)) return "文字描述估计";
        if ("default_estimate".equals(source)) return "默认估计";
        if ("unit_reference".equals(source)) return "按单位参考克重换算";
        if ("user_adjusted".equals(source)) return "用户调整";
        return "";
    }

    private static String sourceLabel(String source) {
        if ("verified_database".equals(source)) return "已校验营养库";
        if ("unverified_database".equals(source)) return "未校验营养库";
        if ("model_estimate".equals(source)) return "模型估计";
        if ("components".equals(source)) return "食材估计汇总";
        if ("mixed".equals(source)) return "多种来源";
        if ("manual".equals(source)) return "手动填写";
        return "";
    }

    private static String sourceDetails(String source, NutritionSources sources) {
        if (sources == null) return sourceLabel(source);
        String[] values = {sources.calories, sources.protein, sources.fat, sources.carb};
        String[] names = {"热量", "蛋白", "脂肪", "碳水"};
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            String label = sourceLabel(values[i]);
            if (label.isEmpty()) continue;
            if (result.length() > 0) result.append("、");
            result.append(names[i]).append(' ').append(label);
        }
        return result.length() == 0 ? sourceLabel(source) : result.toString();
    }

    public static double round0(double value) {
        return Math.round(value);
    }

    public static double round1(double value) {
        return Math.round(value * 10d) / 10d;
    }

    public static boolean isValidRecordGrams(double grams) {
        return isFinite(grams) && grams > 0 && grams <= MAX_RECORD_GRAMS;
    }

    public static boolean isValidManualKcal(double kcal) {
        return isFinite(kcal) && kcal >= 0 && kcal <= MAX_RECORD_KCAL;
    }

    private static boolean isFinite(double value) {
        return !Double.isNaN(value) && !Double.isInfinite(value);
    }

    private static boolean isPositiveFinite(double value) {
        return isFinite(value) && value > 0;
    }

    static Double scaleNullable(Double value, double ratio) {
        return value == null ? null : round1(value * ratio);
    }

    static Double scaleKcal(Double value, double ratio) {
        return value == null ? null : round0(value * ratio);
    }

    /** 展示用：整数不带小数点，否则一位小数 */
    public static String formatNumber(double value) {
        if (Math.abs(value - Math.rint(value)) < 0.05) {
            return String.valueOf(Math.round(value));
        }
        return String.format(Locale.getDefault(), "%.1f", value);
    }
}
