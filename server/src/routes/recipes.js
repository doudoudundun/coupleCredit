const express = require("express");
const { ApiError } = require("../errors");
const { cache, Keys, TTL } = require("../cache");
const {
  loadActiveRelationship,
  trimValue,
  parseRequiredInteger,
  buildCoupleOrPrivateScope,
  invalidateForUser
} = require("../utils/queryHelpers");
const { withTransaction } = require("../utils/transactions");
const { requireIdempotencyKey, withIdempotency } = require("../utils/idempotency");
const { convertQuantity, roundQuantity } = require("../utils/units");

const SOURCE_MANUAL = "manual";
const SOURCE_AUTO = "auto";
const MEAL_COOK = "cook";

function createRecipeRouter({ pool }) {
  const router = express.Router();

  async function invalidateRecipeCache(userId, relationship) {
    const ids = new Set([userId]);
    if (relationship) {
      ids.add(relationship.user_id_1);
      ids.add(relationship.user_id_2);
    }
    for (const id of ids) {
      cache.del(Keys.recipes(id));
      cache.del(Keys.recipeCategories(id));
      cache.delPrefix(Keys.recipeRecommend(id));
    }
    invalidateForUser(cache, Keys.calorieToday, userId, relationship || null);
    for (const id of ids) {
      cache.delPrefix(Keys.calorieHistoryByUser(id));
    }
  }

  function normalizeManualCalories(value) {
    if (value === undefined || value === null || value === "") return null;
    const number = Number(value);
    if (!Number.isFinite(number) || number < 0) {
      throw new ApiError(400, "INVALID_REQUEST", "热量参数格式不正确");
    }
    return number;
  }

  async function replaceRecipeIngredients(db, recipeId, ingredients) {
    if (ingredients.length === 0) return;
    const placeholders = ingredients.map(() => "(?, ?, ?, ?, ?)").join(", ");
    const params = [];
    for (const ing of ingredients) {
      params.push(recipeId, ing.inventoryId, ing.ingredientName, ing.quantity, ing.unit);
    }
    await db.execute(
      `INSERT INTO recipe_ingredients (recipe_id, inventory_id, ingredient_name, quantity, unit) VALUES ${placeholders}`,
      params
    );
  }

  async function calculateRecipeCalories(db, recipeId) {
    const [ingredients] = await db.execute(
      `SELECT ingredient_name, quantity, unit FROM recipe_ingredients WHERE recipe_id = ?`,
      [recipeId]
    );
    if (!ingredients.length) {
      return null;
    }

    const names = ingredients.map(i => i.ingredient_name);
    const placeholders = names.map(() => "?").join(",");
    const [nutritionRows] = await db.execute(
      `SELECT name, calories_per_unit, unit FROM ingredient_nutrition WHERE name IN (${placeholders})`,
      names
    );
    const nutritionByIngredient = {};
    for (const row of nutritionRows) {
      nutritionByIngredient[row.name] = row;
    }

    let total = 0;
    for (const ingredient of ingredients) {
      const nutrition = nutritionByIngredient[ingredient.ingredient_name];
      if (!nutrition) return null;
      if ((nutrition.unit || "").trim() !== (ingredient.unit || "").trim()) {
        return null;
      }
      total += (Number(ingredient.quantity) || 0) * Number(nutrition.calories_per_unit);
    }

    return {
      totalCalories: Number(total.toFixed(2)),
      calorieSource: SOURCE_AUTO
    };
  }

  async function applyRecipeCalories(db, recipeId, manualCalories) {
    if (manualCalories != null) {
      await db.execute(
        `UPDATE recipes SET total_calories = ?, calorie_source = '${SOURCE_MANUAL}' WHERE recipe_id = ?`,
        [manualCalories, recipeId]
      );
      return;
    }

    const autoCalories = await calculateRecipeCalories(db, recipeId);
    if (autoCalories) {
      await db.execute(
        `UPDATE recipes SET total_calories = ?, calorie_source = ? WHERE recipe_id = ?`,
        [autoCalories.totalCalories, autoCalories.calorieSource, recipeId]
      );
    } else {
      await db.execute(
        `UPDATE recipes SET total_calories = NULL, calorie_source = NULL WHERE recipe_id = ?`,
        [recipeId]
      );
    }
  }

  async function insertCookMealRecord(db, recipe, userId, relationshipId) {
    if (recipe.total_calories == null) return null;

    const [result] = await db.execute(
      `INSERT INTO meal_records (user_id, relationship_id, meal_type, recipe_id, restaurant_id, title, calories, calorie_source, note, eaten_at, created_at)
       VALUES (?, ?, '${MEAL_COOK}', ?, NULL, ?, ?, ?, NULL, NOW(), NOW())`,
      [userId, relationshipId, recipe.recipe_id, recipe.title, Number(recipe.total_calories), recipe.calorie_source || SOURCE_MANUAL]
    );
    return {
      recordId: result.insertId,
      title: recipe.title,
      calories: Number(recipe.total_calories),
      calorieSource: recipe.calorie_source || "manual"
    };
  }

  function normalizeRecipeText(value, fieldName, { required = false, maxLength = null } = {}) {
    if (value === undefined || value === null) {
      if (required) throw new ApiError(400, "INVALID_REQUEST", `${fieldName}不能为空`);
      return null;
    }
    if (typeof value !== "string") {
      throw new ApiError(400, "INVALID_REQUEST", `${fieldName}格式不正确`);
    }
    const trimmed = value.trim();
    if (required && !trimmed) {
      throw new ApiError(400, "INVALID_REQUEST", `${fieldName}不能为空`);
    }
    if (maxLength !== null && trimmed.length > maxLength) {
      throw new ApiError(400, "INVALID_REQUEST", `${fieldName}长度不能超过${maxLength}个字符`);
    }
    return trimmed || null;
  }

  function normalizeRecipeIngredients(value) {
    if (value === undefined || value === null) return [];
    if (!Array.isArray(value)) {
      throw new ApiError(400, "INVALID_REQUEST", "食材列表格式不正确");
    }

    return value.map((ingredient) => {
      if (!ingredient || typeof ingredient !== "object" || Array.isArray(ingredient)) {
        throw new ApiError(400, "INVALID_REQUEST", "食材格式不正确");
      }

      let inventoryId = null;
      if (ingredient.inventoryId !== undefined && ingredient.inventoryId !== null && ingredient.inventoryId !== "") {
        const parsedInventoryId = Number(ingredient.inventoryId);
        if (!Number.isInteger(parsedInventoryId) || parsedInventoryId <= 0) {
          throw new ApiError(400, "INVALID_REQUEST", "食材物资ID格式不正确");
        }
        inventoryId = parsedInventoryId;
      }

      const ingredientName = normalizeRecipeText(ingredient.ingredientName, "食材名称", { required: true, maxLength: 100 });
      const quantity = Number(ingredient.quantity ?? 0);
      if (!Number.isFinite(quantity) || quantity < 0) {
        throw new ApiError(400, "INVALID_REQUEST", "食材数量格式不正确");
      }
      const unit = normalizeRecipeText(ingredient.unit === undefined ? "个" : ingredient.unit, "食材单位", { required: true, maxLength: 20 });

      return { inventoryId, ingredientName, quantity, unit };
    });
  }

  /**
   * 物资名称的匹配口径：与 MySQL 的 utf8mb4_unicode_ci 对齐（忽略大小写与首尾空格）。
   * 否则「Tomato」和「tomato」在库里算同名、在 JS 里却匹配不上。
   */
  function inventoryNameKey(name) {
    return String(name === undefined || name === null ? "" : name).trim().toLowerCase();
  }

  /** 库存条目的可读描述，用在「同名多条，请选一条」的提示里 */
  function describeStock(row) {
    return `${row.name}（${Number(row.quantity) || 0} ${row.unit}）`;
  }

  /**
   * 同名多条物资时用户的选择：{ [recipe_ingredients.id]: inventory_id }。
   * 允许缺省（老请求/无需消歧的菜谱），格式不对则明确 400，
   * 绝不把脏数据静默丢掉——那会让用户以为「选了」，服务端却按名字又猜了一次。
   */
  function normalizeInventoryChoices(value) {
    if (value === undefined || value === null) return null;
    if (typeof value !== "object" || Array.isArray(value)) {
      throw new ApiError(400, "INVALID_REQUEST", "食材物资选择格式不正确");
    }
    const keys = Object.keys(value);
    if (keys.length === 0) return null;
    if (keys.length > 100) {
      throw new ApiError(400, "INVALID_REQUEST", "食材物资选择过多");
    }
    const choices = {};
    for (const key of keys) {
      const ingredientId = Number(key);
      const inventoryId = Number(value[key]);
      if (!Number.isInteger(ingredientId) || ingredientId <= 0) {
        throw new ApiError(400, "INVALID_REQUEST", "食材ID格式不正确");
      }
      if (!Number.isInteger(inventoryId) || inventoryId <= 0) {
        throw new ApiError(400, "INVALID_REQUEST", "物资ID格式不正确");
      }
      choices[ingredientId] = inventoryId;
    }
    return choices;
  }

  function normalizeRecipePayload(body) {
    return {
      title: normalizeRecipeText(body.title, "菜谱标题", { required: true, maxLength: 100 }),
      description: normalizeRecipeText(body.description, "菜谱描述"),
      imageUrl: normalizeRecipeText(body.imageUrl, "菜谱图片地址", { maxLength: 500 }),
      steps: normalizeRecipeText(body.steps, "菜谱步骤"),
      ingredients: normalizeRecipeIngredients(body.ingredients),
      totalCalories: normalizeManualCalories(body.totalCalories),
      categoryId: body.categoryId
    };
  }

  async function validateCategory(categoryId, relationship) {
    if (categoryId === undefined || categoryId === null || categoryId === "") return null;
    const parsedCategoryId = parseRequiredInteger(Number(categoryId));
    if (!relationship) {
      throw new ApiError(404, "NOT_FOUND", "菜谱分类不存在或无权使用");
    }
    const [rows] = await pool.execute(
      `SELECT category_id FROM recipe_categories
       WHERE category_id = ? AND relationship_id = ? LIMIT 1`,
      [parsedCategoryId, relationship.relationship_id]
    );
    if (!rows.length) {
      throw new ApiError(404, "NOT_FOUND", "菜谱分类不存在或无权使用");
    }
    return parsedCategoryId;
  }

  // GET /api/recipes?userId=
  router.get("/", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);

      const cached = cache.get(Keys.recipes(userId));
      if (cached) return res.json(cached);

      const relationship = await loadActiveRelationship(pool, userId);
      const relationshipId = relationship ? relationship.relationship_id : null;

      let query, params;
      if (relationshipId) {
        query = `SELECT r.recipe_id, r.user_id, r.category_id, r.title, r.description, r.image_url, r.steps,
                 r.total_calories, r.calorie_source,
                 r.created_at, r.updated_at,
                 COALESCE(ri_agg.cnt, 0) AS ingredientCount
                 FROM recipes r
                 LEFT JOIN (SELECT recipe_id, COUNT(*) AS cnt FROM recipe_ingredients GROUP BY recipe_id) ri_agg ON ri_agg.recipe_id = r.recipe_id
                 WHERE r.relationship_id = ? OR (r.user_id = ? AND r.relationship_id IS NULL)
                 ORDER BY r.updated_at DESC`;
        params = [relationshipId, userId];
      } else {
        query = `SELECT r.recipe_id, r.user_id, r.category_id, r.title, r.description, r.image_url, r.steps,
                 r.total_calories, r.calorie_source,
                 r.created_at, r.updated_at,
                 COALESCE(ri_agg.cnt, 0) AS ingredientCount
                 FROM recipes r
                 LEFT JOIN (SELECT recipe_id, COUNT(*) AS cnt FROM recipe_ingredients GROUP BY recipe_id) ri_agg ON ri_agg.recipe_id = r.recipe_id
                 WHERE r.user_id = ? AND r.relationship_id IS NULL
                 ORDER BY r.updated_at DESC`;
        params = [userId];
      }

      const [rows] = await pool.execute(query, params);
      const items = rows.map(r => ({
        recipeId: r.recipe_id,
        userId: r.user_id,
        categoryId: r.category_id,
        title: r.title,
        description: r.description,
        imageUrl: r.image_url,
        steps: r.steps,
        totalCalories: r.total_calories !== null ? Number(r.total_calories) : null,
        calorieSource: r.calorie_source,
        ingredientCount: r.ingredientCount,
        createdAt: r.created_at,
        updatedAt: r.updated_at
      }));

      const responseData = { ok: true, data: { items, relationshipId } };
      cache.set(Keys.recipes(userId), responseData, TTL.RECIPES);
      res.json(responseData);
    } catch (error) { next(error); }
  });

  // GET /api/recipes/recommend?userId=&mode=&ingredient=
  router.get("/recommend", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const mode = req.query.mode || "recommend";
      const ingredient = req.query.ingredient || null;

      const cacheKey = Keys.recipeRecommend(userId) + ":" + mode + ":" + (ingredient || "");
      const cached = cache.get(cacheKey);
      if (cached) return res.json(cached);

      const relationship = await loadActiveRelationship(pool, userId);
      const relationshipId = relationship ? relationship.relationship_id : null;

      let recipeQuery, recipeParams;
      if (relationshipId) {
        recipeQuery = `SELECT r.recipe_id, r.title, r.description, r.image_url, r.category_id, r.total_calories, r.calorie_source
                       FROM recipes r
                       WHERE r.relationship_id = ? OR (r.user_id = ? AND r.relationship_id IS NULL)`;
        recipeParams = [relationshipId, userId];
      } else {
        recipeQuery = `SELECT r.recipe_id, r.title, r.description, r.image_url, r.category_id, r.total_calories, r.calorie_source
                       FROM recipes r WHERE r.user_id = ? AND r.relationship_id IS NULL`;
        recipeParams = [userId];
      }
      const [recipes] = await pool.execute(recipeQuery, recipeParams);

      if (recipes.length === 0) {
        const emptyResult = { ok: true, data: { recipes: [], availableIngredients: [] } };
        cache.set(cacheKey, emptyResult, TTL.RECIPE_RECOMMEND);
        return res.json(emptyResult);
      }

      const recipeIds = recipes.map(r => r.recipe_id);
      const riPlaceholders = recipeIds.map(() => "?").join(",");
      const [riRows] = await pool.execute(
        `SELECT recipe_id, ingredient_name FROM recipe_ingredients WHERE recipe_id IN (${riPlaceholders})`,
        recipeIds
      );
      const ingredientsByRecipe = {};
      for (const ri of riRows) {
        if (!ingredientsByRecipe[ri.recipe_id]) ingredientsByRecipe[ri.recipe_id] = [];
        ingredientsByRecipe[ri.recipe_id].push(ri.ingredient_name);
      }

      let invQuery, invParams;
      if (relationshipId) {
        const inventoryScope = buildCoupleOrPrivateScope(userId, relationship);
        invQuery = `SELECT name FROM inventory WHERE ${inventoryScope.clause}`;
        invParams = inventoryScope.params;
      } else {
        const inventoryScope = buildCoupleOrPrivateScope(userId, relationship);
        invQuery = `SELECT name FROM inventory WHERE ${inventoryScope.clause}`;
        invParams = inventoryScope.params;
      }
      const [invRows] = await pool.execute(invQuery, invParams);
      const inventoryNames = new Set(invRows.map(r => r.name));

      const results = recipes.map(r => {
        const recipeIngredients = ingredientsByRecipe[r.recipe_id] || [];
        const matched = [];
        const missing = [];
        for (const name of recipeIngredients) {
          if (inventoryNames.has(name)) matched.push(name);
          else missing.push(name);
        }
        return {
          recipeId: r.recipe_id,
          title: r.title,
          description: r.description,
          imageUrl: r.image_url,
          categoryId: r.category_id,
          totalCalories: r.total_calories !== null ? Number(r.total_calories) : null,
          calorieSource: r.calorie_source,
          matchInfo: {
            total: recipeIngredients.length,
            matched: matched.length,
            matchedIngredients: matched,
            missingIngredients: missing
          }
        };
      });

      results.sort((a, b) => a.matchInfo.missingIngredients.length - b.matchInfo.missingIngredients.length);

      let filtered = results;
      if (mode === "ingredient" && ingredient) {
        filtered = results.filter(r =>
          r.matchInfo.matchedIngredients.includes(ingredient) ||
          r.matchInfo.missingIngredients.includes(ingredient)
        );
      }

      const availableIngredients = [...inventoryNames].sort();

      const responseData = { ok: true, data: { recipes: filtered, availableIngredients } };
      cache.set(cacheKey, responseData, TTL.RECIPE_RECOMMEND);
      res.json(responseData);
    } catch (error) { next(error); }
  });

  // GET /api/recipes/:id?userId=
  router.get("/:id", async (req, res, next) => {
    try {
      const userId = parseRequiredInteger(req.userId);
      const recipeId = parseRequiredInteger(Number(req.params.id));

      const relationship = await loadActiveRelationship(pool, userId);
      const scope = buildCoupleOrPrivateScope(userId, relationship);

      const [rows] = await pool.execute(
        `SELECT recipe_id, user_id, relationship_id, category_id, title, description, image_url, steps, total_calories, calorie_source, created_at, updated_at
         FROM recipes WHERE recipe_id = ? AND ${scope.clause}`,
        [recipeId, ...scope.params]
      );
      if (rows.length === 0) throw new ApiError(404, "NOT_FOUND", "菜谱不存在");

      const recipe = rows[0];
      const [ingredients] = await pool.execute(
        `SELECT id, recipe_id, inventory_id, ingredient_name, quantity, unit
         FROM recipe_ingredients WHERE recipe_id = ?`, [recipeId]);

      res.json({
        ok: true,
        data: {
          recipeId: recipe.recipe_id,
          userId: recipe.user_id,
          categoryId: recipe.category_id,
          title: recipe.title,
          description: recipe.description,
          imageUrl: recipe.image_url,
          steps: recipe.steps,
          totalCalories: recipe.total_calories !== null ? Number(recipe.total_calories) : null,
          calorieSource: recipe.calorie_source,
          createdAt: recipe.created_at,
          updatedAt: recipe.updated_at,
          ingredients: ingredients.map(i => ({
            id: i.id,
            inventoryId: i.inventory_id,
            ingredientName: i.ingredient_name,
            quantity: i.quantity,
            unit: i.unit
          }))
        }
      });
    } catch (error) { next(error); }
  });

  // POST /api/recipes
  router.post("/", async (req, res, next) => {
    try {
      const parsedUserId = parseRequiredInteger(req.userId);
      const payload = normalizeRecipePayload(req.body);

      const relationship = await loadActiveRelationship(pool, parsedUserId);
      const relationshipId = relationship ? relationship.relationship_id : null;
      const validatedCategoryId = await validateCategory(payload.categoryId, relationship);
      let recipeId;

      await withTransaction(pool, async (conn) => {
        const [result] = await conn.execute(
          `INSERT INTO recipes (user_id, relationship_id, category_id, title, description, image_url, steps)
           VALUES (?, ?, ?, ?, ?, ?, ?)`,
          [parsedUserId, relationshipId, validatedCategoryId, payload.title, payload.description, payload.imageUrl, payload.steps]
        );

        recipeId = result.insertId;
        await replaceRecipeIngredients(conn, recipeId, payload.ingredients);
        await applyRecipeCalories(conn, recipeId, payload.totalCalories);
      });

      await invalidateRecipeCache(parsedUserId, relationship);
      res.json({ ok: true, data: { recipeId } });
    } catch (error) { next(error); }
  });

  // PUT /api/recipes/:id
  router.put("/:id", async (req, res, next) => {
    try {
      const recipeId = parseRequiredInteger(Number(req.params.id));
      const parsedUserId = parseRequiredInteger(req.userId);
      const payload = normalizeRecipePayload(req.body);
      const relationship = await loadActiveRelationship(pool, parsedUserId);
      const validatedCategoryId = await validateCategory(payload.categoryId, relationship);
      const scope = buildCoupleOrPrivateScope(parsedUserId, relationship);

      await withTransaction(pool, async (conn) => {
        const [rows] = await conn.execute(
          `SELECT recipe_id FROM recipes WHERE recipe_id = ? AND ${scope.clause} LIMIT 1 FOR UPDATE`,
          [recipeId, ...scope.params]
        );
        if (rows.length === 0) {
          throw new ApiError(404, "NOT_FOUND", "菜谱不存在或无权修改");
        }

        await conn.execute(
          `UPDATE recipes SET title = ?, description = ?, image_url = ?, steps = ?, category_id = ?
           WHERE recipe_id = ? AND ${scope.clause}`,
          [payload.title, payload.description, payload.imageUrl, payload.steps, validatedCategoryId, recipeId, ...scope.params]
        );

        await conn.execute(`DELETE FROM recipe_ingredients WHERE recipe_id = ?`, [recipeId]);
        await replaceRecipeIngredients(conn, recipeId, payload.ingredients);
        await applyRecipeCalories(conn, recipeId, payload.totalCalories);
      });

      await invalidateRecipeCache(parsedUserId, relationship);
      res.json({ ok: true, message: "菜谱更新成功" });
    } catch (error) { next(error); }
  });

  // DELETE /api/recipes/:id?userId=
  router.delete("/:id", async (req, res, next) => {
    try {
      const recipeId = parseRequiredInteger(Number(req.params.id));
      const userId = parseRequiredInteger(req.userId);

      const relationship = await loadActiveRelationship(pool, userId);
      const scope = buildCoupleOrPrivateScope(userId, relationship);
      const [result] = await pool.execute(
        `DELETE FROM recipes WHERE recipe_id = ? AND ${scope.clause}`,
        [recipeId, ...scope.params]
      );
      if (result.affectedRows === 0) throw new ApiError(404, "NOT_FOUND", "菜谱不存在或无权删除");

      await invalidateRecipeCache(userId, relationship);
      res.json({ ok: true, message: "菜谱删除成功" });
    } catch (error) { next(error); }
  });

  // POST /api/recipes/:id/cook — consume inventory by ingredient matching
  //
  // 自检 P1-13：老实现有两处硬伤，叠加起来就是「响应丢了就多扣一次库存 + 多一条用餐记录」：
  //   ① 每次请求都无条件扣库存、写用餐记录，没有任何去重依据；
  //   ② 扣库存（pool）与写用餐记录（pool）是两条独立语句、不在同一事务 ——
  //      中途失败会留下「库存扣了、用餐记录没写」的半截状态。
  // 现在：一次烹饪意图 = 一个固定幂等键，扣库存与用餐记录在同一事务里，
  // 同键重试回放首次结果，不再重复执行。
  //
  // 自检 P1-12：老实现匹配库存时只认**名称**，无视 `inventory_id` 与单位 ——
  // 同名物资会扣到另一条，食谱写「2 个」而库存按「盒」记就扣 2 盒。
  // 现在按「绑定 → 用户选择 → 名称唯一命中」的优先级定位，单位不可换算时一律不扣。
  router.post("/:id/cook", async (req, res, next) => {
    try {
      const recipeId = parseRequiredInteger(Number(req.params.id));
      const userId = parseRequiredInteger(req.userId);
      // 幂等键由客户端随「这一次烹饪」一起生成并保管，重试时原样带上。
      // ⚠️ 保持**可选**：安卓端仍在用不带键的老请求，强制必填会直接把它的烹饪打成 422。
      // 不带键时不享受去重，但依旧走同一事务（扣库存与用餐记录原子化）；
      // 带了非法值（例如空串以外的脏数据）才明确 422，避免把错键静默当成没键。
      const rawKey = req.body ? req.body.idempotencyKey : undefined;
      const keyGiven = rawKey !== undefined && rawKey !== null;
      const idempotencyKey = keyGiven ? requireIdempotencyKey(rawKey) : '';
      // 同名多条物资时用户选的那一条（可选）；也说明调用方是能处理「让用户选」的新客户端
      const choices = normalizeInventoryChoices(req.body ? req.body.inventoryChoices : undefined);

      const relationship = await loadActiveRelationship(pool, userId);
      const recipeScope = buildCoupleOrPrivateScope(userId, relationship);
      const [recipeRows] = await pool.execute(
        `SELECT recipe_id, title, total_calories, calorie_source
         FROM recipes WHERE recipe_id = ? AND ${recipeScope.clause} LIMIT 1`,
        [recipeId, ...recipeScope.params]
      );
      if (!recipeRows.length) {
        throw new ApiError(404, "NOT_FOUND", "菜谱不存在或无权使用");
      }
      const recipe = recipeRows[0];

      // Get recipe ingredients（带出 id 与 inventory_id：id 用于回传选择，inventory_id 用于精确定位）
      const [ingredients] = await pool.execute(
        `SELECT ri.id, ri.inventory_id, ri.ingredient_name, ri.quantity, ri.unit
         FROM recipe_ingredients ri WHERE ri.recipe_id = ?`,
        [recipeId]);

      const relationshipId = relationship ? relationship.relationship_id : null;
      const txArgs = {
        recipe,
        ingredients,
        userId,
        relationshipId,
        relationship,
        choices,
        // 老客户端（不带键）没法弹出「选哪一条」，遇到同名多条时改为「跳过 + 提示」，
        // 保证它至少还能把菜做完；新客户端停下来让用户选，绝不替用户猜。
        allowAmbiguousSkip: !idempotencyKey
      };

      // 没带键（老客户端）：只保证原子性，不享受重试去重
      if (!idempotencyKey) {
        const result = await withTransaction(pool, (conn) => cookInTx(conn, txArgs));
        await invalidateRecipeCache(userId, relationship);
        invalidateForUser(cache, Keys.inventory, userId, relationship);
        res.json({ ok: true, data: result });
        return;
      }

      const { replayed, result } = await withIdempotency(pool, {
        userId,
        scope: "recipe.cook",
        key: idempotencyKey,
        // 选择不同 = 请求内容不同，不能和「按名称猜」的回执混为一谈
        payload: { recipeId, inventoryChoices: choices || null }
      }, (conn) => cookInTx(conn, txArgs));

      // 重放意味着这次没有任何写入，缓存无需失效（否则每次重试都白白清一遍）
      if (!replayed) {
        await invalidateRecipeCache(userId, relationship);
        invalidateForUser(cache, Keys.inventory, userId, relationship);
      }
      res.json({ ok: true, data: result });
    } catch (error) { next(error); }
  });

  /**
   * 烹饪的实际写入，**必须**全程使用传入的连接（与幂等占位同一事务）：
   * 库存先扣、用餐记录后写，任一步失败整体回滚，重试时占位也一并消失、可安全重跑。
   *
   * 物资定位顺序（P1-12）：
   *   ① 本次用户点选的 `choices[ingredient.id]`（最强意图，优先于历史绑定）；
   *   ② 食谱里保存的 `inventory_id`（编辑时点选过的物资）；
   *   ③ 名称唯一命中；
   *   ④ 以上都没有 / 名称命中多条 / 单位无法换算 → **不扣**，给出可执行的提示。
   */
  async function cookInTx(conn, { recipe, ingredients, userId, relationshipId, relationship, choices, allowAmbiguousSkip }) {
    const base = { results: [], warnings: [], mealRecord: null };
    // 自检 AUD-208：没有食材 ≠ 没有热量。手填热量的菜谱（无食材行）以前在这里直接
    // return，用餐记录也不写 —— 但客户端确认框写的是「记入今日热量」。
    // 现在只跳过「扣库存」，热量照记。
    if (!ingredients.length) {
      base.mealRecord = await insertCookMealRecord(conn, recipe, userId, relationshipId);
      return base;
    }

    // 事务内重新读库存并加锁：两次并发烹饪同菜谱时，后一个必须看到前一个扣完的余量，
    // 否则两边都按旧余量判断「够不够」，会双倍扣同一份库存。
    const inventoryScope = buildCoupleOrPrivateScope(userId, relationship);
    const [inventory] = await conn.execute(
      `SELECT inventory_id, name, quantity, unit FROM inventory WHERE ${inventoryScope.clause} FOR UPDATE`,
      inventoryScope.params
    );

    const byId = new Map();
    const byName = new Map();
    for (const row of inventory) {
      const inventoryId = Number(row.inventory_id);
      byId.set(inventoryId, row);
      const key = inventoryNameKey(row.name);
      if (!byName.has(key)) byName.set(key, []);
      byName.get(key).push(row);
    }

    const results = [];
    const warnings = [];
    const ambiguous = [];
    const demand = new Map();     // inventory_id → 本次累计扣减量（库存单位）
    const remaining = new Map();  // inventory_id → 扣到这一步还剩多少（同一物资出现两次时判断够不够）
    const bindings = [];          // 需要回写进 recipe_ingredients 的确定绑定

    for (const ing of ingredients) {
      const needed = parseFloat(ing.quantity) || 0;
      if (needed <= 0) continue;

      const label = ing.ingredient_name;
      const recipeUnit = ing.unit || "";
      const candidates = byName.get(inventoryNameKey(label)) || [];
      const boundId = ing.inventory_id === null || ing.inventory_id === undefined
        ? null : Number(ing.inventory_id);
      const chosenId = choices && choices[ing.id] !== undefined ? Number(choices[ing.id]) : null;

      let target = null;
      if (chosenId !== null) {
        target = byId.get(chosenId) || null;
        if (!target) {
          throw new ApiError(400, "INVALID_REQUEST", `「${label}」指定的物资不存在或无权使用`);
        }
      }
      if (!target && boundId !== null) {
        target = byId.get(boundId) || null;
      }
      if (!target) {
        if (candidates.length === 1) {
          target = candidates[0];
        } else if (candidates.length > 1) {
          // 同名多条：绝不替用户猜（老实现取第一条，会扣到另一条物资上）
          ambiguous.push({
            ingredientId: ing.id,
            ingredientName: label,
            quantity: needed,
            unit: recipeUnit,
            candidates: candidates.map((row) => ({
              inventoryId: Number(row.inventory_id),
              name: row.name,
              quantity: Number(row.quantity) || 0,
              unit: row.unit
            }))
          });
          continue;
        }
      }

      if (!target) {
        // 绑定过的物资被删除（FK 已置 NULL）或已移出共享范围，名称也找不到：
        // 说清楚为什么没扣，别让用户以为扣过了
        if (boundId !== null) {
          warnings.push(`${label}: 关联的物资已不存在，未扣减`);
          results.push({ name: label, consumed: 0, unit: recipeUnit, hadEnough: false, skipped: "missing" });
        }
        continue;
      }

      // 单位校验/换算：算不出来就不扣（过去会直接把「2 个」当「2 盒」扣掉）
      const converted = convertQuantity(needed, recipeUnit, target.unit);
      if (!converted) {
        warnings.push(`${label}: 食谱单位「${recipeUnit || "空"}」与库存单位「${target.unit}」无法换算，未扣减`);
        results.push({
          name: label,
          consumed: 0,
          unit: target.unit,
          hadEnough: false,
          inventoryId: Number(target.inventory_id),
          skipped: "unit_mismatch"
        });
        continue;
      }

      const amount = converted.quantity;
      const inventoryId = Number(target.inventory_id);
      const stockBefore = remaining.has(inventoryId)
        ? remaining.get(inventoryId)
        : (parseFloat(target.quantity) || 0);
      const hadEnough = stockBefore >= amount;
      if (!hadEnough) {
        warnings.push(`${label}: 需 ${amount} ${target.unit}，仅剩 ${stockBefore} ${target.unit}`);
      }
      remaining.set(inventoryId, roundQuantity(Math.max(stockBefore - amount, 0)));
      demand.set(inventoryId, roundQuantity((demand.get(inventoryId) || 0) + amount));
      results.push({
        name: label,
        consumed: amount,
        unit: target.unit,          // 以库存单位报账，跟实际扣减一致
        recipeUnit,
        converted: converted.factor !== 1,
        hadEnough,
        inventoryId
      });

      // 这次靠「用户选择」或「名称唯一命中」定下来的，回写食谱：同名多条只需选一次
      if (chosenId !== null || (boundId === null && candidates.length === 1)) {
        bindings.push([inventoryId, ing.id]);
      }
    }

    if (ambiguous.length > 0) {
      if (!allowAmbiguousSkip) {
        // 事务尚未写入任何业务数据：抛出去，占位随事务回滚消失，客户端带着选择重试即可
        throw new ApiError(409, "INGREDIENT_AMBIGUOUS",
          `「${ambiguous[0].ingredientName}」在库存中有多条同名物资，请先指定用哪一条`,
          { ambiguous });
      }
      for (const item of ambiguous) {
        const listed = item.candidates.map(describeStock).join(" / ");
        warnings.push(`${item.ingredientName}: 库存里有 ${item.candidates.length} 条同名物资（${listed}），未扣减；请在食谱里点选对应物资`);
        results.push({
          name: item.ingredientName,
          consumed: 0,
          unit: item.unit,
          hadEnough: false,
          skipped: "ambiguous"
        });
      }
    }

    if (demand.size > 0) {
      const ids = [...demand.keys()];
      const whens = [];
      const caseParams = [];
      for (const id of ids) {
        whens.push(`WHEN inventory_id = ? THEN GREATEST(quantity - ?, 0)`);
        caseParams.push(id, demand.get(id));
      }
      // 同一物资在食谱里出现两次时必须**合并**扣减：CASE 只认第一个命中的 WHEN，
      // 老实现逐条 push 会把前一条的量悄悄吞掉。
      await conn.execute(
        `UPDATE inventory SET quantity = CASE ${whens.join(" ")} END, last_consumed_at = NOW() WHERE inventory_id IN (${ids.map(() => "?").join(",")})`,
        [...caseParams, ...ids]
      );
    }

    // 把这次定下来的物资固化到食谱，下次不再反问（仍是同一道菜、同一个食材，只是绑定了具体物资）
    for (const [inventoryId, ingredientId] of bindings) {
      await conn.execute(
        `UPDATE recipe_ingredients SET inventory_id = ? WHERE id = ? AND recipe_id = ? AND (inventory_id IS NULL OR inventory_id <> ?)`,
        [inventoryId, ingredientId, recipe.recipe_id, inventoryId]
      );
    }

    const mealRecord = await insertCookMealRecord(conn, recipe, userId, relationshipId);
    return { results, warnings, mealRecord };
  }

  return router;
}

module.exports = { createRecipeRouter };
