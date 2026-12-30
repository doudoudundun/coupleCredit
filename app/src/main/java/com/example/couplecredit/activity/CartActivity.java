package com.example.couplecredit.activity;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Base64;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.example.couplecredit.R;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.api.ApiError;
import com.example.couplecredit.api.RecipeCookApiClient;
import com.example.couplecredit.api.RecipeCookModels;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.recipes.RecipeCookCoordinator;
import com.example.couplecredit.recipes.RecipeCookIntentStore;
import com.example.couplecredit.recipes.RecipeCookScope;
import com.example.couplecredit.utils.CalorieFormatUtils;
import com.example.couplecredit.utils.DataRefreshBus;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;
import com.example.couplecredit.widget.liquid.LiquidWindowStyler;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public class CartActivity extends AppCompatActivity {


    private static final String PREFS_NAME = "recipe_cart";
    private static final String KEY_CART = "cart_items";
    private static final String SCOPED_CART_PREFIX = "cart_scope_v1_";
    private static final String PENDING_CART_PREFIX = "cart_pending_v1_";
    private static final Object CART_LOCK = new Object();
    private static final Gson GSON = new Gson();

    private RecyclerView rvCartList;
    private LinearLayout llCartEmpty;
    private TextView tvMealCalories;
    private TextView tvTodayCalories;
    private TextView tvCartCountPill;
    private TextView btnCookAll;
    private TextView btnAddMore;
    private TextView tvScopeStatus;
    private TextView btnReviewLegacy;
    private CartAdapter cartAdapter;
    private final List<AuthApiModels.RecipeItemData> cartItems = new ArrayList<>();
    private final List<Integer> cookQueue = new ArrayList<>();
    private final List<String> cookSummary = new ArrayList<>();
    private RecipeCookIntentStore intentStore;
    private RecipeCookScope activeScope;
    private String activeRequestIdentity;
    private AlertDialog scopedDialog;
    private boolean scopeReady;
    private boolean loginRequired;
    private boolean batchRunning;
    private boolean verifyingPending;
    private int scopeRequest;
    private int calorieRequest;
    private int queueIndex;
    private final SharedPreferences.OnSharedPreferenceChangeListener intentListener = (preferences, key) -> {
        if (!"intents".equals(key)) return;
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || !isCurrentScope()) return;
            cartAdapter.submitItems();
            updateControls();
        });
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener sessionListener = (preferences, key) ->
            runOnUiThread(() -> {
                if (!scopeReady || isFinishing() || isDestroyed() || isCurrentScope()) return;
                batchRunning = false;
                verifyingPending = false;
                loginRequired = !UserInfoManager.isUserLoggedIn(this);
                scopeFailed(loginRequired ? "登录后确认本餐，点击登录" : "当前空间已变化，点此重新确认");
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_cart);
        SystemBarUtils.apply(this, findViewById(R.id.cart_root), true);
        intentStore = new RecipeCookIntentStore(getApplicationContext());

        View btnBack = findViewById(R.id.btn_back);
        rvCartList = findViewById(R.id.rv_cart_list);
        llCartEmpty = findViewById(R.id.ll_cart_empty);
        btnAddMore = findViewById(R.id.btn_add_more);
        btnCookAll = findViewById(R.id.btn_cook_all);
        tvScopeStatus = findViewById(R.id.tv_cart_scope_status);
        btnReviewLegacy = findViewById(R.id.btn_review_legacy_cart);
        TextView tvDate = findViewById(R.id.tv_cart_date);
        tvMealCalories = findViewById(R.id.tv_cart_meal_calories);
        tvTodayCalories = findViewById(R.id.tv_cart_today_calories);
        tvCartCountPill = findViewById(R.id.tv_cart_count_pill);

        SimpleDateFormat sdf = new SimpleDateFormat("M月d日 EEEE", Locale.CHINESE);
        tvDate.setText(sdf.format(new Date()));

        btnBack.setOnClickListener(v -> finish());
        LiquidWaterRippleDrawable.attachTapRipple(btnBack, 19f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnAddMore, 24f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnCookAll, 24f, 0xFFFFFFFF);
        LiquidWaterRippleDrawable.attachTapRipple(btnReviewLegacy, 22f, 0xFFD97706);

        rvCartList.setLayoutManager(new LinearLayoutManager(this));
        cartAdapter = new CartAdapter();
        rvCartList.setAdapter(cartAdapter);

        btnAddMore.setOnClickListener(v -> {
            setResult(RESULT_OK);
            finish();
        });

        btnCookAll.setOnClickListener(v -> cookAll());
        tvScopeStatus.setOnClickListener(v -> {
            if (loginRequired) startActivity(new android.content.Intent(this, LoginActivity.class));
            else resolveScope();
        });
        btnReviewLegacy.setOnClickListener(v -> reviewLegacyCart());
        updateLegacyEntry();
        updateControls();
    }

    @Override
    protected void onResume() {
        super.onResume();
        getSharedPreferences("recipe_cook_intents_v1", MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(intentListener);
        getSharedPreferences("user_prefs", MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(sessionListener);
        SystemBarUtils.refreshInsets(findViewById(R.id.cart_root));
        if (!isCurrentScope()) {
            batchRunning = false;
            verifyingPending = false;
            dismissScopedDialog();
        }
        if (!batchRunning) resolveScope();
    }

    @Override
    protected void onPause() {
        getSharedPreferences("recipe_cook_intents_v1", MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(intentListener);
        getSharedPreferences("user_prefs", MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(sessionListener);
        super.onPause();
    }

    private void resolveScope() {
        if (batchRunning || verifyingPending) return;
        final int request = ++scopeRequest;
        scopeReady = false;
        loginRequired = false;
        tvScopeStatus.setVisibility(View.VISIBLE);
        tvScopeStatus.setText("正在确认当前空间…");
        updateControls();
        RecipeCookApiClient.resolveScope(this, new RecipeCookApiClient.ScopeCallback() {
            @Override public void onSuccess(RecipeCookScope scope) {
                if (request != scopeRequest || isFinishing() || isDestroyed()) return;
                if (scope == null || !scope.matchesCurrent(CartActivity.this)) {
                    scopeFailed("当前空间已变化，点此重试");
                    return;
                }
                activeScope = scope;
                activeRequestIdentity = RecipeCookScope.requestIdentity(CartActivity.this);
                scopeReady = true;
                tvScopeStatus.setVisibility(View.GONE);
                loadCart();
            }

            @Override public void onError(ApiError error) {
                if (request != scopeRequest || isFinishing() || isDestroyed()) return;
                if (error.isUnauthorized()) {
                    loginRequired = true;
                    scopeFailed("登录后确认本餐，点击登录");
                } else scopeFailed("当前空间确认失败，点此重试：" + error.legacyMessage());
            }
        });
    }

    private void scopeFailed(String message) {
        scopeReady = false;
        batchRunning = false;
        verifyingPending = false;
        dismissScopedDialog();
        activeScope = null;
        activeRequestIdentity = null;
        cartItems.clear();
        cartAdapter.submitItems();
        updateEmptyState();
        tvScopeStatus.setVisibility(View.VISIBLE);
        tvScopeStatus.setText(message);
        tvMealCalories.setText("本餐热量待确认");
        tvTodayCalories.setText("今日热量待确认");
        updateControls();
    }

    private boolean isCurrentScope() {
        return scopeReady && activeScope != null && activeScope.matchesCurrent(this)
                && java.util.Objects.equals(activeRequestIdentity, RecipeCookScope.requestIdentity(this));
    }

    private boolean sameScope(RecipeCookScope scope, String requestIdentity) {
        return isCurrentScope() && scope != null && scope.equals(activeScope)
                && java.util.Objects.equals(requestIdentity, activeRequestIdentity);
    }

    private void dismissScopedDialog() {
        AlertDialog previous = scopedDialog;
        scopedDialog = null;
        if (previous != null && previous.isShowing()) previous.dismiss();
    }

    private void showScopedDialog(AlertDialog dialog) {
        showScopedDialog(dialog, 0xFF07C160);
    }

    private void showScopedDialog(AlertDialog dialog, int rippleTintColor) {
        trackScopedDialog(dialog);
        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog, rippleTintColor);
    }

    private void trackScopedDialog(AlertDialog dialog) {
        if (dialog == null) return;
        scopedDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (scopedDialog == dialog) scopedDialog = null;
        });
    }

    private void loadCart() {
        if (!isCurrentScope()) return;
        List<AuthApiModels.RecipeItemData> loaded = readCart(this, scopeKey(activeScope));
        if (loaded == null) {
            scopeFailed("本餐选菜数据不可读取，原数据已保留；点此重试");
            return;
        }
        cartItems.clear();
        for (AuthApiModels.RecipeItemData item : loaded) if (item != null) cartItems.add(item);
        cartAdapter.submitItems();
        updateEmptyState();
        updateCaloriePreview();
        updateLegacyEntry();
        updateControls();
    }

    private void updateEmptyState() {
        llCartEmpty.setVisibility(cartItems.isEmpty() ? View.VISIBLE : View.GONE);
        rvCartList.setVisibility(cartItems.isEmpty() ? View.GONE : View.VISIBLE);
        if (tvCartCountPill != null) {
            tvCartCountPill.setText(cartItems.size() + " 道菜");
        }
    }

    private void removeFromCart(int position) {
        if (batchRunning || verifyingPending || !isCurrentScope() || position < 0 || position >= cartItems.size()) return;
        RecipeCookIntentStore.Intent intent;
        try {
            intent = intentStore.get(activeScope, cartItems.get(position).recipeId);
        } catch (RuntimeException error) {
            Toast.makeText(this, "烹饪状态无法读取，请先核对库存和用餐记录", Toast.LENGTH_LONG).show();
            return;
        }
        if (intent != null && (intent.state == RecipeCookIntentStore.State.SUBMITTING
                || intent.state == RecipeCookIntentStore.State.UNKNOWN)) {
            Toast.makeText(this, "这道菜的结果待核对，请先核对上次结果", Toast.LENGTH_LONG).show();
            return;
        }
        int recipeId = cartItems.get(position).recipeId;
        synchronized (CART_LOCK) {
            List<AuthApiModels.RecipeItemData> latest = readCart(this, scopeKey(activeScope));
            if (latest == null) {
                Toast.makeText(this, "选菜数据不可读取，原数据未改变", Toast.LENGTH_LONG).show();
                return;
            }
            latest.removeIf(item -> item.recipeId == recipeId);
            if (!getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .putString(scopeKey(activeScope), GSON.toJson(latest)).commit()) {
                Toast.makeText(this, "保存选菜失败，请重试", Toast.LENGTH_LONG).show();
                return;
            }
            cartItems.clear();
            cartItems.addAll(latest);
        }
        cartAdapter.submitItems();
        updateEmptyState();
        updateCaloriePreview();
        updateControls();
    }

    private void cookAll() {
        if (batchRunning || verifyingPending || !isCurrentScope()) return;
        if (cartItems.isEmpty()) {
            Toast.makeText(this, "本餐还没有选菜", Toast.LENGTH_SHORT).show();
            return;
        }
        List<Integer> ids = new ArrayList<>();
        for (AuthApiModels.RecipeItemData item : cartItems) ids.add(item.recipeId);
        startQueue(ids);
    }

    private void startQueue(List<Integer> ids) {
        if (batchRunning || verifyingPending || !isCurrentScope()) return;
        cookQueue.clear();
        cookQueue.addAll(ids);
        cookSummary.clear();
        queueIndex = 0;
        batchRunning = true;
        updateControls();
        cartAdapter.submitItems();
        cookNext();
    }

    private void cookNext() {
        if (!batchRunning || isFinishing() || isDestroyed()) return;
        if (!isCurrentScope()) {
            batchRunning = false;
            scopeFailed("当前空间已变化，点此重新确认");
            return;
        }
        if (queueIndex >= cookQueue.size()) {
            batchRunning = false;
            updateControls();
            cartAdapter.submitItems();
            updateCaloriePreview();
            trackScopedDialog(com.example.couplecredit.utils.DialogHelper.showInfo(
                    this,
                    "本餐烹饪结果",
                    cookSummary.isEmpty() ? "没有新的烹饪请求。" : joinLines(cookSummary, "\n\n"),
                    "好的",
                    com.example.couplecredit.utils.DialogHelper.SilkTone.EMERALD));
            return;
        }
        int recipeId = cookQueue.get(queueIndex++);
        AuthApiModels.RecipeItemData item = findCartItem(recipeId);
        if (item == null) { cookNext(); return; }
        try {
            RecipeCookIntentStore.Intent intent = intentStore.prepare(activeScope, recipeId);
            if (intent.state == RecipeCookIntentStore.State.SUCCEEDED) {
                cookSummary.add(item.title + "：已完成，本次未重复烹饪");
                cookNext();
            } else if (intent.state == RecipeCookIntentStore.State.NEEDS_CHOICES) {
                showChoices(item, intent);
            } else if (intent.state == RecipeCookIntentStore.State.FAILED
                    || intent.state == RecipeCookIntentStore.State.CANCELLED) {
                cookSummary.add(item.title + "：未执行，请在该菜中选择重试");
                cookNext();
            } else if (intent.state == RecipeCookIntentStore.State.SUBMITTING) {
                cookSummary.add(item.title + "：处理中，请稍后查看");
                cookNext();
            } else {
                submitCook(item);
            }
        } catch (RuntimeException error) {
            cookSummary.add(item.title + "：无法准备请求，请稍后重试");
            cookNext();
        }
    }

    private void submitCook(AuthApiModels.RecipeItemData item) {
        final RecipeCookScope submittedScope = activeScope;
        try {
            RecipeCookCoordinator.submit(getApplicationContext(), intentStore, submittedScope, item.recipeId,
                    new RecipeCookApiClient.Callback() {
                        @Override public void onSuccess(RecipeCookModels.Result result) {
                            runOnUiThread(() -> {
                                if (submittedScope.matchesCurrent(CartActivity.this)) DataRefreshBus.refreshAll();
                                if (isFinishing() || isDestroyed() || !batchRunning) return;
                                if (!isCurrentScope() || !submittedScope.matchesCurrent(CartActivity.this)) {
                                    batchRunning = false;
                                    scopeFailed("当前空间已变化，点此重新确认");
                                    return;
                                }
                                cookSummary.add(formatResult(item.title, result));
                                cartAdapter.submitItems();
                                cookNext();
                            });
                        }

                        @Override public void onError(ApiError error) {
                            runOnUiThread(() -> {
                                if (isFinishing() || isDestroyed() || !batchRunning) return;
                                if (!isCurrentScope() || !submittedScope.matchesCurrent(CartActivity.this)) {
                                    batchRunning = false;
                                    scopeFailed("当前空间已变化，点此重新确认");
                                    return;
                                }
                                RecipeCookIntentStore.Intent stored;
                                try {
                                    stored = intentStore.get(submittedScope, item.recipeId);
                                } catch (RuntimeException unavailable) {
                                    cookSummary.add(item.title + "：本地状态无法读取，请核对库存和用餐记录");
                                    cookNext();
                                    return;
                                }
                                cartAdapter.submitItems();
                                if (stored != null && stored.state == RecipeCookIntentStore.State.NEEDS_CHOICES) {
                                    showChoices(item, stored);
                                } else {
                                    String state = stored != null && stored.state == RecipeCookIntentStore.State.UNKNOWN
                                            ? "结果待核对，请核对上次结果" : "失败";
                                    cookSummary.add(item.title + "：" + state + "（" + error.legacyMessage() + "）");
                                    cookNext();
                                }
                            });
                        }
                    });
            cartAdapter.submitItems();
        } catch (RuntimeException error) {
            cookSummary.add(item.title + "：请求未发出或暂不可重试，请稍后核对");
            cookNext();
        }
    }

    private void showChoices(AuthApiModels.RecipeItemData item, RecipeCookIntentStore.Intent intent) {
        final RecipeCookScope shownScope = activeScope;
        final String shownIdentity = activeRequestIdentity;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        content.setPadding(pad, dp(8), pad, dp(8));
        Map<Integer, RadioGroup> groups = new LinkedHashMap<>();
        Map<RadioButton, Integer> selectedIds = new LinkedHashMap<>();
        for (RecipeCookModels.AmbiguousIngredient ingredient : intent.ambiguities) {
            TextView label = new TextView(this);
            label.setText(ingredient.ingredientName + " · 需要 "
                    + CalorieFormatUtils.formatDecimal(ingredient.quantity) + " " + safe(ingredient.unit));
            label.setTextSize(15);
            content.addView(label);
            RadioGroup group = new RadioGroup(this);
            for (RecipeCookModels.Candidate candidate : ingredient.candidates) {
                RadioButton option = new RadioButton(this);
                option.setId(View.generateViewId());
                option.setMinHeight(dp(48));
                option.setText(safe(candidate.name) + " · 库存 "
                        + CalorieFormatUtils.formatDecimal(candidate.quantity) + " " + safe(candidate.unit));
                group.addView(option);
                selectedIds.put(option, candidate.inventoryId);
            }
            groups.put(ingredient.ingredientId, group);
            content.addView(group);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        final boolean[] submitted = {false};
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("选择「" + item.title + "」的库存")
                .setMessage("同名物资有多条，请逐项选择；取消可继续处理其他菜。")
                .setView(scroll).setNegativeButton("暂不选择", (d, w) -> { })
                .setPositiveButton("确认并烹饪", null).create();
        dialog.setOnDismissListener(d -> {
            if (scopedDialog == dialog) scopedDialog = null;
            if (!submitted[0] && batchRunning && !isFinishing() && !isDestroyed()) {
                cookSummary.add(item.title + "：待选择库存，本次未烹饪");
                cookNext();
            }
        });
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            // The store merges these newly requested choices with previously frozen choices.
            Map<String, Integer> choices = new LinkedHashMap<>();
            for (Map.Entry<Integer, RadioGroup> entry : groups.entrySet()) {
                View selected = entry.getValue().findViewById(entry.getValue().getCheckedRadioButtonId());
                if (!(selected instanceof RadioButton) || !selectedIds.containsKey(selected)) {
                    Toast.makeText(this, "请为每项食材选择库存", Toast.LENGTH_SHORT).show();
                    return;
                }
                choices.put(String.valueOf(entry.getKey()), selectedIds.get(selected));
            }
            if (groups.isEmpty() || !sameScope(shownScope, shownIdentity)) {
                Toast.makeText(this, "选择信息不可用，请重新确认当前空间", Toast.LENGTH_LONG).show();
                return;
            }
            try {
                intentStore.choose(shownScope, intent.key, choices);
                submitted[0] = true;
                dialog.dismiss();
                submitCook(item);
            } catch (RuntimeException error) {
                Toast.makeText(this, "未能保存选择，请重试", Toast.LENGTH_LONG).show();
            }
        }));
        scopedDialog = dialog;
        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog);
    }

    private void actOnRecipe(AuthApiModels.RecipeItemData item) {
        if (batchRunning || verifyingPending || !isCurrentScope()) return;
        RecipeCookIntentStore.Intent intent;
        try {
            intent = intentStore.get(activeScope, item.recipeId);
        } catch (RuntimeException error) {
            Toast.makeText(this, "烹饪状态无法读取，请先核对库存和用餐记录", Toast.LENGTH_LONG).show();
            return;
        }
        if (intent != null && intent.state == RecipeCookIntentStore.State.SUCCEEDED) {
            RecipeCookScope shownScope = activeScope;
            String shownIdentity = activeRequestIdentity;
            trackScopedDialog(com.example.couplecredit.utils.DialogHelper.showConfirm(
                    this,
                    "烹饪结果",
                    formatResult(item.title, intent.result),
                    "再次烹饪",
                    "关闭",
                    com.example.couplecredit.utils.DialogHelper.SilkTone.EMERALD,
                    () -> {
                        if (sameScope(shownScope, shownIdentity)) confirmNewAttempt(item);
                    }));
        } else if (intent != null && (intent.state == RecipeCookIntentStore.State.FAILED
                || intent.state == RecipeCookIntentStore.State.CANCELLED)) {
            confirmNewAttempt(item);
        } else if (intent != null && intent.state == RecipeCookIntentStore.State.UNKNOWN) {
            showUnknownOptions(item, intent);
        } else {
            List<Integer> single = new ArrayList<>();
            single.add(item.recipeId);
            startQueue(single);
        }
    }

    private void showUnknownOptions(AuthApiModels.RecipeItemData item, RecipeCookIntentStore.Intent intent) {
        RecipeCookScope shownScope = activeScope;
        String shownIdentity = activeRequestIdentity;
        trackScopedDialog(com.example.couplecredit.utils.DialogHelper.showChoices(
                this,
                "「" + item.title + "」待核对",
                "上次烹饪结果尚未确认，请选择处理方式",
                new CharSequence[]{"核对上次结果", "已检查，放弃核对"},
                1,
                "取消",
                com.example.couplecredit.utils.DialogHelper.RIPPLE_AMBER,
                which -> {
                    if (!sameScope(shownScope, shownIdentity) || batchRunning) return;
                    if (which == 0) {
                        List<Integer> single = new ArrayList<>();
                        single.add(item.recipeId);
                        startQueue(single);
                    } else {
                        confirmAbandonReview(item, intent, shownScope, shownIdentity);
                    }
                }));
    }

    private void confirmAbandonReview(AuthApiModels.RecipeItemData item, RecipeCookIntentStore.Intent intent,
                                      RecipeCookScope shownScope, String shownIdentity) {
        trackScopedDialog(com.example.couplecredit.utils.DialogHelper.showConfirm(
                this,
                "放弃核对「" + item.title + "」？",
                "请先检查物资和用餐记录。此操作只清除待核对标记，不会撤销可能已扣减的库存，也不会自动再次烹饪。",
                "已检查，放弃核对",
                "继续核对",
                com.example.couplecredit.utils.DialogHelper.SilkTone.DANGER,
                () -> {
                    if (!sameScope(shownScope, shownIdentity) || batchRunning) return;
                    try {
                        intentStore.abandonAfterReview(shownScope, intent.key);
                        cartAdapter.submitItems();
                        updateControls();
                    } catch (RuntimeException error) {
                        Toast.makeText(this, "状态已变化，请重新核对", Toast.LENGTH_LONG).show();
                    }
                }));
    }

    private void confirmNewAttempt(AuthApiModels.RecipeItemData item) {
        RecipeCookScope shownScope = activeScope;
        String shownIdentity = activeRequestIdentity;
        RecipeCookIntentStore.Intent prior;
        try {
            prior = intentStore.get(shownScope, item.recipeId);
        } catch (RuntimeException error) {
            Toast.makeText(this, "烹饪状态无法读取，请先核对库存和用餐记录", Toast.LENGTH_LONG).show();
            return;
        }
        String message = prior != null && prior.state == RecipeCookIntentStore.State.CANCELLED
                ? "上次结果可能仍未确认。新烹饪可能再次扣减库存，请先核对物资和用餐记录。"
                : "将为这道菜发起一次新的烹饪请求。";
        trackScopedDialog(com.example.couplecredit.utils.DialogHelper.showConfirm(
                this,
                "再次烹饪「" + item.title + "」？",
                message,
                "确认",
                "取消",
                com.example.couplecredit.utils.DialogHelper.SilkTone.EMERALD,
                () -> {
                    if (!sameScope(shownScope, shownIdentity) || batchRunning) return;
                    try {
                        intentStore.startNew(shownScope, item.recipeId);
                        List<Integer> single = new ArrayList<>();
                        single.add(item.recipeId);
                        startQueue(single);
                    } catch (RuntimeException error) {
                        Toast.makeText(this, "无法开始新的烹饪，请先核对状态", Toast.LENGTH_LONG).show();
                    }
                }));
    }

    private String formatResult(String title, RecipeCookModels.Result result) {
        StringBuilder text = new StringBuilder(safe(title)).append("：完成");
        if (result == null) return text.append("（结果明细暂不可用）").toString();
        if (result.results == null || result.results.isEmpty()) text.append("\n没有返回食材扣减项");
        else for (RecipeCookModels.Consumption consumption : result.results) {
            text.append("\n• ").append(safe(consumption.name)).append("：");
            if (consumption.skipped != null && !consumption.skipped.isEmpty()) {
                text.append("未扣减（").append(skipReason(consumption.skipped)).append("）");
            } else if (!consumption.hadEnough) {
                text.append("需求 ").append(CalorieFormatUtils.formatDecimal(consumption.consumed))
                        .append(" ").append(safe(consumption.unit)).append("，库存不足；实际扣减请核对物资");
            } else {
                text.append("消耗 ").append(CalorieFormatUtils.formatDecimal(consumption.consumed))
                        .append(" ").append(safe(consumption.unit));
            }
        }
        if (result.warnings != null) for (String warning : result.warnings) text.append("\n注意：").append(warning);
        return text.toString();
    }

    private static String skipReason(String reason) {
        if ("missing".equals(reason)) return "关联物资不存在";
        if ("unit_mismatch".equals(reason)) return "单位无法换算";
        if ("ambiguous".equals(reason)) return "同名物资待选择";
        return reason;
    }

    private static String safe(String value) { return value == null ? "" : value; }

    private static String joinLines(List<String> lines, String separator) {
        StringBuilder text = new StringBuilder();
        for (String line : lines) {
            if (text.length() > 0) text.append(separator);
            text.append(line);
        }
        return text.toString();
    }

    private int dp(int value) { return Math.round(getResources().getDisplayMetrics().density * value); }

    private AuthApiModels.RecipeItemData findCartItem(int id) {
        for (AuthApiModels.RecipeItemData item : cartItems) if (item.recipeId == id) return item;
        return null;
    }

    private void updateControls() {
        boolean available = isCurrentScope() && !batchRunning && !verifyingPending;
        boolean actionable = false;
        boolean started = false;
        if (available) {
            try {
                for (AuthApiModels.RecipeItemData item : cartItems) {
                    RecipeCookIntentStore.Intent intent = intentStore.get(activeScope, item.recipeId);
                    if (intent != null) started = true;
                    if (intent == null || intent.state == RecipeCookIntentStore.State.READY
                            || intent.state == RecipeCookIntentStore.State.UNKNOWN
                            || intent.state == RecipeCookIntentStore.State.NEEDS_CHOICES) actionable = true;
                }
            } catch (RuntimeException corrupt) {
                actionable = false;
            }
        }
        btnCookAll.setText(batchRunning ? "处理中…" : started ? "继续处理" : "开始烹饪");
        btnCookAll.setEnabled(available && actionable);
        btnCookAll.setAlpha(available && actionable ? 1f : .5f);
        btnAddMore.setEnabled(!batchRunning && !verifyingPending);
        btnAddMore.setAlpha(batchRunning || verifyingPending ? .5f : 1f);
        btnReviewLegacy.setEnabled(available);
    }

    private static String scopeIdentity(RecipeCookScope scope) {
        return scope.userId + "_" + Base64.encodeToString(scope.baseUrl.getBytes(StandardCharsets.UTF_8),
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING) + "_r_";
    }

    private static String scopeKey(RecipeCookScope scope) {
        return SCOPED_CART_PREFIX + scopeIdentity(scope) + scope.relationshipId;
    }

    private static String pendingPrefix(RecipeCookScope scope) {
        return PENDING_CART_PREFIX + scopeIdentity(scope);
    }

    private static String pendingKey(RecipeCookScope scope) {
        return pendingPrefix(scope) + scope.relationshipId;
    }

    private static boolean usableScope(RecipeCookScope scope) {
        return scope != null && scope.userId > 0 && scope.baseUrl != null && !scope.baseUrl.isEmpty();
    }

    /** A malformed stored list is never overwritten by a read or an add. */
    private static List<AuthApiModels.RecipeItemData> readCart(Context context, String key) {
        try {
            String json = context.getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(key, "[]");
            if (!com.google.gson.JsonParser.parseString(json).isJsonArray()) return null;
            Type type = new TypeToken<List<AuthApiModels.RecipeItemData>>() { }.getType();
            List<AuthApiModels.RecipeItemData> items = GSON.fromJson(json, type);
            if (items == null) return null;
            for (AuthApiModels.RecipeItemData item : items) if (item == null) return null;
            return new ArrayList<>(items);
        } catch (RuntimeException error) {
            return null;
        }
    }

    public static void addToCart(Context context, AuthApiModels.RecipeItemData recipe) {
        if (context == null || recipe == null) return;
        RecipeCookScope scope = RecipeCookScope.resolvedForCurrentSession(context);
        boolean pending = scope == null;
        try {
            if (pending) scope = RecipeCookScope.capture(context);
        } catch (RuntimeException invalidSession) {
            Toast.makeText(context, "请先登录后加入本餐", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!usableScope(scope)) {
            Toast.makeText(context, "请先登录后加入本餐", Toast.LENGTH_SHORT).show();
            return;
        }
        String key = pending ? pendingKey(scope) : scopeKey(scope);
        synchronized (CART_LOCK) {
            List<AuthApiModels.RecipeItemData> cart = readCart(context, key);
            if (cart == null) {
                Toast.makeText(context, "选菜数据暂不可读取，未覆盖原数据", Toast.LENGTH_LONG).show();
                return;
            }
            for (AuthApiModels.RecipeItemData existing : cart) {
                if (existing != null && existing.recipeId == recipe.recipeId) {
                    Toast.makeText(context, "\"" + recipe.title + "\" 已加入本餐", Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            cart.add(recipe);
            if (!context.getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .putString(key, GSON.toJson(cart)).commit()) {
                Toast.makeText(context, "加入本餐失败，请重试", Toast.LENGTH_LONG).show();
                return;
            }
        }
        Toast.makeText(context, pending ? "已加入待确认选菜，请在本餐确认当前空间"
                : "\"" + recipe.title + "\" 已加入本餐", Toast.LENGTH_SHORT).show();
    }

    public static int getCartSize(Context context) { return getCartItems(context).size(); }

    public static List<AuthApiModels.RecipeItemData> getCartItems(Context context) {
        List<AuthApiModels.RecipeItemData> combined = new ArrayList<>();
        if (context == null) return combined;
        RecipeCookScope scope = RecipeCookScope.resolvedForCurrentSession(context);
        boolean resolved = scope != null;
        try {
            if (!resolved) scope = RecipeCookScope.capture(context);
        } catch (RuntimeException invalidSession) {
            return combined;
        }
        if (!usableScope(scope)) return combined;
        if (resolved) {
            List<AuthApiModels.RecipeItemData> scoped = readCart(context, scopeKey(scope));
            if (scoped != null) combined.addAll(scoped);
        }
        List<AuthApiModels.RecipeItemData> pending = readCart(context, pendingKey(scope));
        if (pending != null) for (AuthApiModels.RecipeItemData item : pending) {
            boolean exists = false;
            for (AuthApiModels.RecipeItemData present : combined)
                if (item != null && present != null && item.recipeId == present.recipeId) exists = true;
            if (!exists && item != null) combined.add(item);
        }
        return combined;
    }

    private static final class PendingEntry {
        final String sourceKey;
        final AuthApiModels.RecipeItemData original;
        AuthApiModels.RecipeItemData verified;
        String failure;
        PendingEntry(String sourceKey, AuthApiModels.RecipeItemData original) {
            this.sourceKey = sourceKey;
            this.original = original;
        }
    }

    private List<PendingEntry> pendingEntries() {
        List<PendingEntry> entries = new ArrayList<>();
        if (!usableScope(activeScope)) return entries;
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        for (String key : prefs.getAll().keySet()) {
            if (!KEY_CART.equals(key) && !key.startsWith(pendingPrefix(activeScope))) continue;
            List<AuthApiModels.RecipeItemData> list = readCart(this, key);
            if (list != null) for (AuthApiModels.RecipeItemData item : list)
                if (item != null) entries.add(new PendingEntry(key, item));
        }
        return entries;
    }

    private void updateLegacyEntry() {
        boolean rawLegacy = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).contains(KEY_CART);
        List<AuthApiModels.RecipeItemData> legacy = readCart(this, KEY_CART);
        int count = legacy == null ? 0 : legacy.size();
        boolean broken = rawLegacy && legacy == null;
        if (usableScope(activeScope)) {
            count = pendingEntries().size();
            for (String key : getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getAll().keySet()) {
                if (key.startsWith(pendingPrefix(activeScope)) && readCart(this, key) == null) broken = true;
            }
        }
        btnReviewLegacy.setVisibility(count > 0 || broken ? View.VISIBLE : View.GONE);
        btnReviewLegacy.setText(broken ? "待确认选菜（部分数据无法读取）" : "待确认选菜（" + count + "） ›");
    }

    private void reviewLegacyCart() {
        if (!isCurrentScope() || batchRunning || verifyingPending) return;
        List<PendingEntry> entries = pendingEntries();
        if (entries.isEmpty()) {
            Toast.makeText(this, "没有可核验的选菜，原数据仍保留", Toast.LENGTH_LONG).show();
            return;
        }
        verifyingPending = true;
        updateControls();
        tvScopeStatus.setVisibility(View.VISIBLE);
        tvScopeStatus.setText("正在核验待确认选菜…");
        verifyPending(entries, 0, activeScope, activeRequestIdentity);
    }

    private void verifyPending(List<PendingEntry> entries, int index, RecipeCookScope checkedScope,
                               String checkedIdentity) {
        if (isFinishing() || isDestroyed()) return;
        if (!sameScope(checkedScope, checkedIdentity)) {
            verifyingPending = false;
            scopeFailed("当前空间已变化，点此重新确认");
            return;
        }
        if (index >= entries.size()) {
            verifyingPending = false;
            tvScopeStatus.setVisibility(View.GONE);
            updateControls();
            showPendingConfirmation(entries, checkedScope, checkedIdentity);
            return;
        }
        PendingEntry entry = entries.get(index);
        AuthApiClient.getRecipeDetail(this, entry.original.recipeId, checkedScope.userId,
                new AuthApiClient.RecipeDetailCallback() {
                    @Override public void onSuccess(AuthApiModels.RecipeDetailResponse response) {
                        if (response == null || response.data == null
                                || response.data.recipeId != entry.original.recipeId) {
                            entry.failure = "菜谱详情不可用";
                        } else {
                            AuthApiModels.RecipeDetailData data = response.data;
                            AuthApiModels.RecipeItemData verified = new AuthApiModels.RecipeItemData();
                            verified.recipeId = data.recipeId;
                            verified.userId = data.userId;
                            verified.categoryId = data.categoryId;
                            verified.title = data.title;
                            verified.description = data.description;
                            verified.imageUrl = data.imageUrl;
                            verified.steps = data.steps;
                            verified.totalCalories = data.totalCalories;
                            verified.calorieSource = data.calorieSource;
                            verified.ingredientCount = data.ingredients == null ? 0 : data.ingredients.size();
                            verified.createdAt = data.createdAt;
                            verified.updatedAt = data.updatedAt;
                            entry.verified = verified;
                        }
                        verifyPending(entries, index + 1, checkedScope, checkedIdentity);
                    }
                    @Override public void onError(String error) {
                        entry.failure = error;
                        verifyPending(entries, index + 1, checkedScope, checkedIdentity);
                    }
                });
    }

    private void showPendingConfirmation(List<PendingEntry> entries, RecipeCookScope checkedScope,
                                         String checkedIdentity) {
        StringBuilder text = new StringBuilder("以下是当前账号和空间可访问的菜谱，请核对名称后一次确认加入本餐。旧版未绑定的数据不会自动执行。\n");
        int valid = 0;
        for (PendingEntry entry : entries) {
            text.append("\n• ").append(safe(entry.original.title));
            if (entry.verified == null) text.append("：未能核验，保留原数据");
            else {
                valid++;
                text.append(" → 当前菜谱：").append(safe(entry.verified.title));
                if (KEY_CART.equals(entry.sourceKey)) text.append("（旧版未绑定）");
            }
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(this).setTitle("确认待选菜")
                .setMessage(text.toString()).setNegativeButton("取消", null);
        if (valid > 0) builder.setPositiveButton("确认加入", (d, w) -> {
            if (!sameScope(checkedScope, checkedIdentity)) {
                Toast.makeText(this, "当前空间已变化，请重新核验", Toast.LENGTH_LONG).show();
                return;
            }
            synchronized (CART_LOCK) {
                List<AuthApiModels.RecipeItemData> destination = readCart(this, scopeKey(checkedScope));
                if (destination == null) {
                    Toast.makeText(this, "本餐数据不可读取，原数据未改变", Toast.LENGTH_LONG).show();
                    return;
                }
                Map<String, List<AuthApiModels.RecipeItemData>> sources = new LinkedHashMap<>();
                for (PendingEntry entry : entries) {
                    if (entry.verified == null) continue;
                    if (!sources.containsKey(entry.sourceKey)) {
                        List<AuthApiModels.RecipeItemData> source = readCart(this, entry.sourceKey);
                        if (source == null) {
                            Toast.makeText(this, "待确认数据不可读取，原数据未改变", Toast.LENGTH_LONG).show();
                            return;
                        }
                        sources.put(entry.sourceKey, source);
                    }
                    boolean exists = false;
                    for (AuthApiModels.RecipeItemData item : destination)
                        if (item != null && item.recipeId == entry.verified.recipeId) exists = true;
                    if (!exists) destination.add(entry.verified);
                    List<AuthApiModels.RecipeItemData> source = sources.get(entry.sourceKey);
                    for (int i = 0; i < source.size(); i++) {
                        AuthApiModels.RecipeItemData old = source.get(i);
                        if (old.recipeId == entry.original.recipeId
                                && java.util.Objects.equals(old.title, entry.original.title)) {
                            source.remove(i);
                            break;
                        }
                    }
                }
                SharedPreferences.Editor editor = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                        .putString(scopeKey(checkedScope), GSON.toJson(destination));
                for (Map.Entry<String, List<AuthApiModels.RecipeItemData>> source : sources.entrySet())
                    editor.putString(source.getKey(), GSON.toJson(source.getValue()));
                if (!editor.commit()) {
                    Toast.makeText(this, "保存失败，请重新核对", Toast.LENGTH_LONG).show();
                    return;
                }
            }
            loadCart();
        });
        showScopedDialog(builder.create());
    }

    private void updateCaloriePreview() {
        double mealCalories = 0;
        boolean missing = false;
        for (AuthApiModels.RecipeItemData item : cartItems) {
            if (item.totalCalories != null) {
                mealCalories += item.totalCalories;
            } else missing = true;
        }
        if (cartItems.isEmpty()) tvMealCalories.setText("本餐还没有选菜");
        else if (missing && mealCalories == 0) tvMealCalories.setText("本餐热量待补");
        else tvMealCalories.setText((missing ? "本餐已知 " : "本餐预估 ")
                + CalorieFormatUtils.formatDecimal(mealCalories) + " kcal" + (missing ? " · 部分待补" : ""));

        if (!isCurrentScope()) { tvTodayCalories.setText("今日热量待确认"); return; }
        int userId = activeScope.userId;
        final RecipeCookScope requestedScope = activeScope;
        final int request = ++calorieRequest;
        tvTodayCalories.setText("今日热量加载中…");
        AuthApiClient.getTodayCalories(this, userId, new AuthApiClient.CalorieSummaryCallback() {
            @Override
            public void onSuccess(AuthApiModels.CalorieSummaryResponse response) {
                runOnUiThread(() -> {
                    if (request != calorieRequest || !isCurrentScope() || !requestedScope.matchesCurrent(CartActivity.this)) return;
                    if (response == null || response.data == null) {
                        tvTodayCalories.setText("今日热量暂无数据");
                        return;
                    }
                    tvTodayCalories.setText("今日已吃 " + CalorieFormatUtils.formatDecimal(response.data.totalCalories)
                            + " / " + CalorieFormatUtils.formatDecimal(response.data.dailyGoal) + " kcal");
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    if (request == calorieRequest && isCurrentScope() && requestedScope.matchesCurrent(CartActivity.this))
                        tvTodayCalories.setText("今日热量加载失败");
                });
            }
        });
    }

    private void showRecipeDetail(AuthApiModels.RecipeItemData item) {
        AlertDialog.Builder builder = new AlertDialog.Builder(this, R.style.CustomDialogStyle);
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_recipe_detail, null);
        builder.setView(dialogView);
        AlertDialog dialog = builder.create();

        TextView tvName = dialogView.findViewById(R.id.tv_detail_name);
        TextView tvDesc = dialogView.findViewById(R.id.tv_detail_desc);
        ImageView ivImage = dialogView.findViewById(R.id.iv_detail_image);
        LinearLayout llIngredients = dialogView.findViewById(R.id.ll_detail_ingredients);
        TextView tvStepsLabel = dialogView.findViewById(R.id.tv_detail_steps_label);
        LinearLayout llSteps = dialogView.findViewById(R.id.ll_detail_steps);
        TextView btnClose = dialogView.findViewById(R.id.btn_detail_close);
        View btnDetailEdit = dialogView.findViewById(R.id.btn_detail_edit);
        View btnDetailDelete = dialogView.findViewById(R.id.btn_detail_delete);
        if (btnDetailEdit != null) btnDetailEdit.setVisibility(View.GONE);
        if (btnDetailDelete != null) btnDetailDelete.setVisibility(View.GONE);
        if (btnClose != null) LiquidWaterRippleDrawable.attachTapRipple(btnClose, 17f, 0xFF07C160);

        tvName.setText(item.title != null ? item.title : "");
        tvDesc.setText(item.description != null ? item.description : "");

        if (item.imageUrl != null && !item.imageUrl.isEmpty()) {
            Glide.with(this).load(ApiConfigManager.resolveResourceUrl(this, item.imageUrl))
                    .placeholder(R.drawable.ic_inventory_placeholder).into(ivImage);
        } else {
            ivImage.setVisibility(View.GONE);
        }

        int dp = (int) (getResources().getDisplayMetrics().density);

        // Show loading hint for ingredients
        TextView tvLoading = new TextView(this);
        tvLoading.setText("加载食材中...");
        tvLoading.setTextSize(13);
        tvLoading.setTextColor(0xFF999999);
        llIngredients.addView(tvLoading);

        // Steps from list data
        if (item.steps != null && !item.steps.isEmpty()) {
            String stepsStr = item.steps.replace("[\"", "").replace("\"]", "").replace("\",\"", "\n");
            String[] stepLines = stepsStr.split("\n");
            if (stepLines.length > 0 && !(stepLines.length == 1 && stepLines[0].trim().isEmpty())) {
                tvStepsLabel.setVisibility(View.VISIBLE);
                for (int i = 0; i < stepLines.length; i++) {
                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setPadding(0, dp * 6, 0, dp * 6);
                    row.setGravity(Gravity.TOP);

                    TextView tvNum = new TextView(this);
                    tvNum.setText("  " + (i + 1) + ". ");
                    tvNum.setTextSize(14);
                    tvNum.setTextColor(0xFF07C160);
                    tvNum.setTypeface(null, android.graphics.Typeface.BOLD);
                    row.addView(tvNum);

                    TextView tvStep = new TextView(this);
                    tvStep.setText(stepLines[i].trim());
                    tvStep.setTextSize(14);
                    tvStep.setTextColor(0xFF333333);
                    tvStep.setLineSpacing(dp * 4, 1f);
                    LinearLayout.LayoutParams lpStep = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                    tvStep.setLayoutParams(lpStep);
                    row.addView(tvStep);

                    llSteps.addView(row);

                    if (i < stepLines.length - 1) {
                        View divider = new View(this);
                        divider.setBackgroundColor(0xFFEEEEEE);
                        llSteps.addView(divider, new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp)));
                    }
                }
            }
        }

        btnClose.setOnClickListener(v -> dialog.dismiss());
        showScopedDialog(dialog);
        if (dialog.getWindow() != null) {
            int w = (int) (getResources().getDisplayMetrics().widthPixels * 0.9);
            int h = (int) (getResources().getDisplayMetrics().heightPixels * 0.85);
            dialog.getWindow().setLayout(w, h);
        }

        // Load ingredients async
        int userId = UserInfoManager.getCurrentUserId(this);
        AuthApiClient.getRecipeDetail(this, item.recipeId, userId, new AuthApiClient.RecipeDetailCallback() {
            @Override
            public void onSuccess(AuthApiModels.RecipeDetailResponse response) {
                if (response == null || response.data == null || response.data.ingredients == null) return;
                runOnUiThread(() -> {
                    llIngredients.removeAllViews();
                    if (response.data.ingredients.isEmpty()) {
                        TextView tvNone = new TextView(CartActivity.this);
                        tvNone.setText("暂无食材信息");
                        tvNone.setTextSize(13);
                        tvNone.setTextColor(0xFF999999);
                        llIngredients.addView(tvNone);
                    } else {
                        for (AuthApiModels.IngredientData ing : response.data.ingredients) {
                            LinearLayout row = new LinearLayout(CartActivity.this);
                            row.setOrientation(LinearLayout.HORIZONTAL);
                            row.setPadding(0, dp * 4, 0, dp * 4);

                            TextView tvDot = new TextView(CartActivity.this);
                            tvDot.setText("• ");
                            tvDot.setTextSize(14);
                            tvDot.setTextColor(0xFF333333);
                            row.addView(tvDot);

                            TextView tvIngName = new TextView(CartActivity.this);
                            tvIngName.setText(ing.ingredientName);
                            tvIngName.setTextSize(14);
                            tvIngName.setTextColor(0xFF333333);
                            LinearLayout.LayoutParams lpName = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                            tvIngName.setLayoutParams(lpName);
                            row.addView(tvIngName);

                            TextView tvQty = new TextView(CartActivity.this);
                            tvQty.setText(CalorieFormatUtils.formatDecimal(ing.quantity) + " " + ing.unit);
                            tvQty.setTextSize(14);
                            tvQty.setTextColor(0xFF666666);
                            row.addView(tvQty);

                            llIngredients.addView(row);
                        }
                    }
                });
            }
            @Override public void onError(String e) {
                runOnUiThread(() -> {
                    llIngredients.removeAllViews();
                    TextView tvErr = new TextView(CartActivity.this);
                    tvErr.setText("食材加载失败");
                    tvErr.setTextSize(13);
                    tvErr.setTextColor(0xFF999999);
                    llIngredients.addView(tvErr);
                });
            }
        });
    }

    class CartAdapter extends RecyclerView.Adapter<CartAdapter.CartHolder> {

        private final List<AuthApiModels.RecipeItemData> displayedItems = new ArrayList<>();
        private final List<String> displayedFingerprints = new ArrayList<>();

        void submitItems() {
            List<AuthApiModels.RecipeItemData> oldItems = new ArrayList<>(displayedItems);
            List<String> oldPrints = new ArrayList<>(displayedFingerprints);
            List<AuthApiModels.RecipeItemData> nextItems = new ArrayList<>(cartItems);
            List<String> nextPrints = new ArrayList<>(nextItems.size());
            for (AuthApiModels.RecipeItemData item : nextItems) {
                nextPrints.add(rowFingerprint(item));
            }
            DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
                @Override public int getOldListSize() { return oldItems.size(); }
                @Override public int getNewListSize() { return nextItems.size(); }
                @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                    return oldItems.get(oldPos).recipeId == nextItems.get(newPos).recipeId;
                }
                @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                    return oldPrints.get(oldPos).equals(nextPrints.get(newPos));
                }
            });
            displayedItems.clear();
            displayedItems.addAll(nextItems);
            displayedFingerprints.clear();
            displayedFingerprints.addAll(nextPrints);
            diff.dispatchUpdatesTo(this);
        }

        private String rowFingerprint(AuthApiModels.RecipeItemData item) {
            String intentState = "none";
            String intentErr = "";
            if (isCurrentScope()) {
                try {
                    RecipeCookIntentStore.Intent intent = intentStore.get(activeScope, item.recipeId);
                    if (intent != null) {
                        intentState = String.valueOf(intent.state);
                        intentErr = intent.errorMessage == null ? "" : intent.errorMessage;
                    }
                } catch (RuntimeException error) {
                    intentState = "unreadable";
                }
            }
            return item.recipeId + "|" + item.title + "|" + item.ingredientCount + "|"
                    + item.totalCalories + "|" + item.calorieSource + "|" + item.imageUrl + "|"
                    + isCurrentScope() + "|" + batchRunning + "|" + verifyingPending + "|"
                    + intentState + "|" + intentErr;
        }

        @NonNull
        @Override
        public CartHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_cart_recipe, parent, false);
            return new CartHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull CartHolder holder, int position) {
            AuthApiModels.RecipeItemData item = displayedItems.get(position);
            holder.tvTitle.setText(item.title);
            holder.tvIngredients.setText(item.ingredientCount + " 种食材");
            holder.tvCalories.setText(item.totalCalories != null ? CalorieFormatUtils.formatCalories(item.totalCalories, item.calorieSource) : "热量待补");
            holder.tvCalories.setTextColor(CalorieFormatUtils.resolveCalorieColor(item.totalCalories, item.calorieSource));

            RecipeCookIntentStore.Intent intent = null;
            boolean unreadable = false;
            if (isCurrentScope()) {
                try {
                    intent = intentStore.get(activeScope, item.recipeId);
                } catch (RuntimeException error) {
                    unreadable = true;
                }
            }
            String status = "未开始";
            String action = "做这道";
            boolean unresolved = false;
            if (unreadable) {
                status = "待核对：本地状态无法读取";
                action = "请核对";
                unresolved = true;
            } else if (intent != null) {
                switch (intent.state) {
                    case SUBMITTING:
                        status = "处理中";
                        action = "处理中";
                        unresolved = true;
                        break;
                    case UNKNOWN:
                        status = "待核对：结果未确认";
                        action = "核对上次结果";
                        unresolved = true;
                        break;
                    case NEEDS_CHOICES:
                        status = "待核对：请选择库存";
                        action = "选择库存";
                        break;
                    case SUCCEEDED:
                        status = "完成";
                        action = "查看结果";
                        break;
                    case FAILED:
                        status = "失败" + (intent.errorMessage == null ? "" : "：" + intent.errorMessage);
                        action = "重试";
                        break;
                    case CANCELLED:
                        status = "结果未知 · 已放弃核对";
                        action = "重新开始";
                        break;
                    default:
                        break;
                }
            }
            holder.tvStatus.setText(status);
            int statusBg = R.drawable.bg_period_days_track;
            int statusTextColor = ContextCompat.getColor(CartActivity.this, R.color.text_muted);
            if (unreadable || (intent != null && (intent.state == RecipeCookIntentStore.State.SUBMITTING
                    || intent.state == RecipeCookIntentStore.State.UNKNOWN
                    || intent.state == RecipeCookIntentStore.State.NEEDS_CHOICES))) {
                statusBg = R.drawable.bg_fin_pill_warn;
                statusTextColor = 0xFFB26A00;
            } else if (intent != null && intent.state == RecipeCookIntentStore.State.SUCCEEDED) {
                statusBg = R.drawable.bg_diary_pill_emerald_soft;
                statusTextColor = ContextCompat.getColor(CartActivity.this, R.color.brand_green_deep);
            } else if (intent != null && (intent.state == RecipeCookIntentStore.State.FAILED
                    || intent.state == RecipeCookIntentStore.State.CANCELLED)) {
                statusBg = R.drawable.bg_diary_pill_coral_soft;
                statusTextColor = ContextCompat.getColor(CartActivity.this, R.color.expense_red);
            }
            holder.tvStatus.setBackgroundResource(statusBg);
            holder.tvStatus.setTextColor(statusTextColor);
            holder.btnAction.setText(action);
            boolean canAct = isCurrentScope() && !batchRunning && !verifyingPending
                    && !unreadable && (intent == null || intent.state != RecipeCookIntentStore.State.SUBMITTING);
            holder.btnAction.setEnabled(canAct);
            holder.btnAction.setAlpha(canAct ? 1f : .5f);
            boolean canRemove = isCurrentScope() && !batchRunning && !verifyingPending && !unresolved;
            holder.btnRemove.setEnabled(canRemove);
            holder.btnRemove.setAlpha(canRemove ? 1f : .5f);
            holder.btnAction.setOnClickListener(v -> actOnRecipe(item));

            if (item.imageUrl != null && !item.imageUrl.isEmpty()) {
                Glide.with(holder.ivImage.getContext())
                        .load(ApiConfigManager.resolveResourceUrl(CartActivity.this, item.imageUrl))
                        .placeholder(R.drawable.ic_inventory_placeholder)
                        .error(R.drawable.ic_inventory_placeholder)
                        .centerCrop()
                        .into(holder.ivImage);
            } else {
                holder.ivImage.setImageResource(R.drawable.ic_inventory_placeholder);
            }

            holder.btnRemove.setOnClickListener(v -> {
                int pos = holder.getAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) removeFromCart(pos);
            });

            holder.itemView.setOnClickListener(v -> showRecipeDetail(item));
        }

        @Override
        public int getItemCount() { return displayedItems.size(); }

        class CartHolder extends RecyclerView.ViewHolder {
            ImageView ivImage;
            TextView tvTitle;
            TextView tvIngredients;
            TextView tvCalories;
            TextView tvStatus;
            TextView btnAction;
            TextView btnRemove;

            CartHolder(View itemView) {
                super(itemView);
                ivImage = itemView.findViewById(R.id.iv_cart_image);
                tvTitle = itemView.findViewById(R.id.tv_cart_title);
                tvIngredients = itemView.findViewById(R.id.tv_cart_ingredients);
                tvCalories = itemView.findViewById(R.id.tv_cart_calories);
                tvStatus = itemView.findViewById(R.id.tv_cart_status);
                btnAction = itemView.findViewById(R.id.btn_cart_action);
                btnRemove = itemView.findViewById(R.id.btn_cart_remove);
                LiquidWaterRippleDrawable.attachTapRipple(itemView, 20f, 0xFF07C160);
                LiquidWaterRippleDrawable.attachTapRipple(btnAction, 19f, 0xFF07C160);
                LiquidWaterRippleDrawable.attachTapRipple(btnRemove, 19f, 0xFFC94A3F);
            }
        }
    }
}
