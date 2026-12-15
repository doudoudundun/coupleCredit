package com.example.couplecredit.activity;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.example.couplecredit.R;
import com.example.couplecredit.api.ApiError;
import com.example.couplecredit.api.BillCategoryCatalog;
import com.example.couplecredit.api.BudgetApiClient;
import com.example.couplecredit.api.BudgetMath;
import com.example.couplecredit.api.CategoryApiClient;
import com.example.couplecredit.api.FinanceModels;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.utils.UserInfoManager;
import com.google.gson.Gson;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 预算页：月度总预算 + 分类预算，含已用/超支进度。
 *
 * <p>行为约定（与小程序 pages/budget 及服务端口径一致）：
 * <ul>
 * <li>预算按月<b>常设</b>；顶部年月只决定「已用支出」的统计窗口，不是每月一份独立预算，
 * 所以切月不需要重新保存；</li>
 * <li>输入留空 = 清空该条预算（服务端 null/0 都是删除，界面不提出「0 元预算」）；</li>
 * <li>保存成功后不使用本地输入当结果，而是重新读服务端有效预算——自己的设置被清空时
 * 可能露出伴侣的另一条有效预算；</li>
 * <li>历史字符串分类账单计入总预算、不计入分类预算，页面用固定说明告知，不静默处理。</li>
 * </ul>
 */
public class BudgetActivity extends AppCompatActivity {

    private static final String STATE_YEAR = "budget_year";
    private static final String STATE_MONTH = "budget_month";
    private static final String STATE_DRAFT = "budget_draft";

    private SwipeRefreshLayout swipeRefresh;
    private TextView tvMonth;
    private TextView tvScope;
    private TextView tvTotalProgress;
    private TextView tvSaveHint;
    private TextView tvCategoryEmpty;
    private TextView tvManageCategories;
    private EditText etTotal;
    private FrameLayout flTotalTrack;
    private View vTotalFill;
    private LinearLayout llCategoryRows;
    private Button btnSave;

    private int year;
    private int month;

    /** 当前渲染的分类行（顺序即展示顺序） */
    private final List<RowBinding> rows = new ArrayList<>();
    /** categoryId → 服务端返回的预算行（含归档分类） */
    private final Map<String, FinanceModels.BudgetLine> budgetByCategory = new LinkedHashMap<>();
    private FinanceModels.BudgetSnapshot snapshot;
    private FinanceModels.CategoryCollection displayedCollection;
    private FinanceModels.CategoryPage displayedPage;
    private final BudgetEditGuard editGuard = new BudgetEditGuard();

    /** 一行分类预算的视图引用 */
    private static final class RowBinding {
        final String categoryId;
        final String name;
        final boolean archived;
        final EditText input;
        final TextView used;
        final FrameLayout track;
        final View fill;

        RowBinding(String categoryId, String name, boolean archived, EditText input,
                   TextView used, FrameLayout track, View fill) {
            this.categoryId = categoryId;
            this.name = name;
            this.archived = archived;
            this.input = input;
            this.used = used;
            this.track = track;
            this.fill = fill;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_budget);
        SystemBarUtils.apply(this, findViewById(R.id.budget_root), true);

        Calendar now = Calendar.getInstance();
        if (savedInstanceState != null) {
            year = savedInstanceState.getInt(STATE_YEAR, now.get(Calendar.YEAR));
            month = savedInstanceState.getInt(STATE_MONTH, now.get(Calendar.MONTH) + 1);
        } else {
            year = now.get(Calendar.YEAR);
            month = now.get(Calendar.MONTH) + 1;
        }

        bindViews();
        tvMonth.setText(year + "年" + month + "月");
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { handleBack(); }
        });
        if (!restoreDraft(savedInstanceState)) refresh();
    }

    private void bindViews() {
        swipeRefresh = findViewById(R.id.swipe_refresh);
        tvMonth = findViewById(R.id.tv_month);
        tvScope = findViewById(R.id.tv_scope);
        tvTotalProgress = findViewById(R.id.tv_total_progress);
        tvSaveHint = findViewById(R.id.tv_save_hint);
        tvCategoryEmpty = findViewById(R.id.tv_category_empty);
        tvManageCategories = findViewById(R.id.tv_manage_categories);
        etTotal = findViewById(R.id.et_total);
        etTotal.setSaveEnabled(false); // Drafts are restored together with their category identities.
        flTotalTrack = findViewById(R.id.fl_total_track);
        vTotalFill = findViewById(R.id.v_total_fill);
        llCategoryRows = findViewById(R.id.ll_category_rows);
        btnSave = findViewById(R.id.btn_save);

        findViewById(R.id.iv_back).setOnClickListener(v -> handleBack());
        findViewById(R.id.iv_refresh).setOnClickListener(v -> refresh());
        findViewById(R.id.btn_prev_month).setOnClickListener(v -> shiftMonth(-1));
        findViewById(R.id.btn_next_month).setOnClickListener(v -> shiftMonth(1));
        btnSave.setOnClickListener(v -> save());
        tvManageCategories.setOnClickListener(v ->
                startActivity(new android.content.Intent(this, CategoryManageActivity.class)));
        swipeRefresh.setOnRefreshListener(this::refresh);

        etTotal.addTextChangedListener(new SimpleWatcher(() -> markDirty(true)));
    }

    private void shiftMonth(int delta) {
        if (!editGuard.canShiftMonth()) {
            Toast.makeText(this, editGuard.isDirty() ? "已修改的预算还没保存" : "请等待预算加载完成",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        month += delta;
        if (month > 12) {
            month = 1;
            year += 1;
        } else if (month < 1) {
            month = 12;
            year -= 1;
        }
        refresh();
    }

    private void refresh() {
        if (!editGuard.beginLoad()) {
            if (!editGuard.isLoading()) swipeRefresh.setRefreshing(false);
            if (editGuard.isDirty())
                Toast.makeText(this, "已修改的预算还没保存", Toast.LENGTH_SHORT).show();
            return;
        }
        updateInteractionState();
        tvMonth.setText(year + "年" + month + "月");
        swipeRefresh.setRefreshing(true);
        loadBudgetAndCategories();
    }

    private void loadBudgetAndCategories() {
        BudgetApiClient.get(this, year, month, new BudgetApiClient.BudgetCallback() {
            @Override
            public void onSuccess(FinanceModels.BudgetSnapshot loaded) {
                snapshot = loaded;
                budgetByCategory.clear();
                budgetByCategory.putAll(loaded.byCategoryId());
                CategoryApiClient.listCollections(BudgetActivity.this, CategoryApiClient.DOMAIN_BILLS,
                        collectionsCallback);
            }

            @Override
            public void onError(ApiError error) {
                finishLoad();
                Toast.makeText(BudgetActivity.this, error.legacyMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private final CategoryApiClient.CollectionsCallback collectionsCallback =
            new CategoryApiClient.CollectionsCallback() {
                @Override
                public void onSuccess(List<FinanceModels.CategoryCollection> collections) {
                    FinanceModels.CategoryCollection expense = pickExpense(collections);
                    if (expense == null) {
                        render(null, null);
                        finishLoad();
                        return;
                    }
                    CategoryApiClient.listCategories(BudgetActivity.this, expense.collectionId,
                            FinanceModels.STATUS_ACTIVE, new CategoryApiClient.CategoriesCallback() {
                                @Override
                                public void onSuccess(FinanceModels.CategoryPage page) {
                                    render(expense, page);
                                    finishLoad();
                                }

                                @Override
                                public void onError(ApiError error) {
                                    // 分类拉不到时仍展示已有预算，避免把「加载失败」显示成「没有分类」
                                    render(expense, null);
                                    finishLoad();
                                    Toast.makeText(BudgetActivity.this,
                                            "分类加载失败：" + error.legacyMessage(), Toast.LENGTH_LONG).show();
                                }
                            });
                }

                @Override
                public void onError(ApiError error) {
                    render(null, null);
                    finishLoad();
                    Toast.makeText(BudgetActivity.this,
                            "分类加载失败：" + error.legacyMessage(), Toast.LENGTH_LONG).show();
                }
            };

    /** 当前写入范围：有共享集合优先共享（与账单归属一致），否则个人 */
    private static FinanceModels.CategoryCollection pickExpense(
            List<FinanceModels.CategoryCollection> collections) {
        FinanceModels.CategoryCollection fallback = null;
        for (FinanceModels.CategoryCollection collection : collections) {
            if (!FinanceModels.DIRECTION_EXPENSE.equals(collection.direction)) continue;
            if (collection.isCouple() && collection.writable()) return collection;
            if (fallback == null && collection.writable()) fallback = collection;
        }
        return fallback;
    }

    private void render(FinanceModels.CategoryCollection collection, FinanceModels.CategoryPage page) {
        displayedCollection = collection;
        displayedPage = page;
        FinanceModels.BudgetSnapshot data = snapshot != null
                ? snapshot : FinanceModels.BudgetSnapshot.empty(year, month);
        tvScope.setText(data.isShared() ? "与 TA 共享的预算 · 按月常设" : "个人预算 · 按月常设");

        FinanceModels.BudgetLine total = data.total;
        // Loading is only entered without a draft; inputs remain disabled until rendering ends.
        etTotal.setText(total != null ? BudgetMath.editText(total.amountFen()) : "");
        etTotal.setTag(Boolean.TRUE);
        if (total != null) {
            long amountFen = total.amountFen();
            boolean over = BudgetMath.isOver(total.usedFen, amountFen);
            tvTotalProgress.setVisibility(View.VISIBLE);
            tvTotalProgress.setTextColor(getColor(over ? R.color.expense_red : R.color.text_muted));
            tvTotalProgress.setText(buildProgressText(total.usedFen, amountFen));
            applyProgress(flTotalTrack, vTotalFill, total.usedFen, amountFen);
        } else {
            tvTotalProgress.setVisibility(View.GONE);
            flTotalTrack.setVisibility(View.GONE);
        }

        llCategoryRows.removeAllViews();
        rows.clear();
        if (page == null) {
            tvCategoryEmpty.setVisibility(View.VISIBLE);
            tvCategoryEmpty.setText(collection == null
                    ? "还没有可用的支出分类" : "分类加载失败，下拉可重试");
            markDirty(false);
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(this);
        for (FinanceModels.Category category : page.items) {
            if (category.isArchived()) continue;
            addRow(inflater, category.categoryId, category.name, category.glyph(), false);
        }
        // 归档分类仍有预算时也要显示，否则用户会以为预算丢了
        for (FinanceModels.BudgetLine line : budgetByCategory.values()) {
            if (line.categoryId == null) continue;
            if (findRow(line.categoryId) != null) continue;
            addRow(inflater, line.categoryId,
                    line.name != null ? line.name : "已归档分类",
                    line.icon != null ? line.icon.display("🏷") : "🏷", true);
        }
        tvCategoryEmpty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
        if (rows.isEmpty()) tvCategoryEmpty.setText("还没有可用的支出分类");
        markDirty(false);
    }

    private RowBinding findRow(String categoryId) {
        for (RowBinding row : rows) {
            if (row.categoryId.equals(categoryId)) return row;
        }
        return null;
    }

    private void addRow(LayoutInflater inflater, String categoryId, String name, String glyph,
                        boolean archived) {
        View item = inflater.inflate(R.layout.item_budget_category, llCategoryRows, false);
        TextView tvGlyph = item.findViewById(R.id.tv_glyph);
        TextView tvName = item.findViewById(R.id.tv_name);
        EditText input = item.findViewById(R.id.et_amount);
        input.setSaveEnabled(false);
        TextView usedText = item.findViewById(R.id.tv_used);
        FrameLayout track = item.findViewById(R.id.fl_track);
        View fill = item.findViewById(R.id.v_fill);

        tvGlyph.setText(glyph);
        tvName.setText(archived ? name + "（已归档）" : name);
        if (archived) tvName.setTextColor(getColor(R.color.text_disabled));

        FinanceModels.BudgetLine line = budgetByCategory.get(categoryId);
        if (line != null && line.amount > 0) {
            input.setText(BudgetMath.editText(line.amountFen()));
            long amountFen = line.amountFen();
            boolean over = BudgetMath.isOver(line.usedFen, amountFen);
            usedText.setVisibility(View.VISIBLE);
            usedText.setTextColor(getColor(over ? R.color.expense_red : R.color.text_disabled));
            usedText.setText(buildProgressText(line.usedFen, amountFen));
            applyProgress(track, fill, line.usedFen, amountFen);
        }
        if (archived) {
            // 归档分类只读：改金额需要先恢复分类，避免把预算写到不可写分类上
            input.setEnabled(false);
            input.setTextColor(getColor(R.color.text_disabled));
        } else {
            final String id = categoryId;
            input.addTextChangedListener(new SimpleWatcher(() -> markDirty(true)));
            input.setOnFocusChangeListener((v, hasFocus) -> {
                if (!hasFocus) updateRowProgress(id);
            });
        }

        llCategoryRows.addView(item);
        rows.add(new RowBinding(categoryId, name, archived, input, usedText, track, fill));
    }

    /** 输入金额变化后即时刷新该行进度（不请求服务端，只按已有 used 重算） */
    private void updateRowProgress(String categoryId) {
        RowBinding row = findRow(categoryId);
        FinanceModels.BudgetLine line = budgetByCategory.get(categoryId);
        if (row == null || line == null) return;
        BudgetMath.Amount amount = BudgetMath.parse(row.input.getText().toString());
        if (!amount.isOk()) {
            row.used.setVisibility(View.GONE);
            row.track.setVisibility(View.GONE);
            return;
        }
        boolean over = BudgetMath.isOver(line.usedFen, amount.fen);
        row.used.setVisibility(View.VISIBLE);
        row.used.setTextColor(getColor(over ? R.color.expense_red : R.color.text_disabled));
        row.used.setText(buildProgressText(line.usedFen, amount.fen));
        applyProgress(row.track, row.fill, line.usedFen, amount.fen);
    }

    private String buildProgressText(long usedFen, long amountFen) {
        String used = BudgetMath.display(usedFen);
        String amount = BudgetMath.display(amountFen);
        if (BudgetMath.isOver(usedFen, amountFen)) {
            return "已用 ¥" + used + " / ¥" + amount + " · 已超支 ¥"
                    + BudgetMath.display(BudgetMath.overFen(usedFen, amountFen));
        }
        return "已用 ¥" + used + " / ¥" + amount + " · " + BudgetMath.percent(usedFen, amountFen) + "%";
    }

    /**
     * 进度条按像素宽度绘制：FrameLayout 没有 weight 语义，用布局回调在测量后按比例设置。
     * 比例封顶 100，超支只靠颜色和文案表达，不让填充条溢出。
     */
    private void applyProgress(FrameLayout track, View fill, long usedFen, long amountFen) {
        final int percent = BudgetMath.barPercent(usedFen, amountFen);
        final boolean over = BudgetMath.isOver(usedFen, amountFen);
        track.setVisibility(View.VISIBLE);
        fill.setBackgroundResource(over ? R.drawable.bg_fin_fill_over : R.drawable.bg_fin_fill);
        track.post(() -> applyFillWidth(track, fill, percent));
    }

    private void applyFillWidth(FrameLayout track, View fill, int percent) {
        int width = track.getWidth();
        if (width <= 0) return;
        ViewGroup.LayoutParams params = fill.getLayoutParams();
        params.width = Math.max(0, width * percent / 100);
        fill.setLayoutParams(params);
    }

    private void save() {
        if (editGuard.isBusy()) return;
        BudgetMath.Amount total = BudgetMath.parse(etTotal.getText().toString());
        if (total.status == BudgetMath.Status.INVALID) {
            Toast.makeText(this, "总预算金额" + BudgetMath.RANGE_HINT, Toast.LENGTH_SHORT).show();
            return;
        }
        List<BudgetApiClient.CategoryAmount> payload = new ArrayList<>();
        for (RowBinding row : rows) {
            if (row.archived) continue;
            BudgetMath.Amount amount = BudgetMath.parse(row.input.getText().toString());
            if (amount.status == BudgetMath.Status.INVALID) {
                Toast.makeText(this, "「" + row.name + "」金额" + BudgetMath.RANGE_HINT,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            payload.add(new BudgetApiClient.CategoryAmount(row.categoryId, amount.isOk() ? amount.fen : null));
        }
        if (!editGuard.beginSave()) return;
        updateInteractionState();
        btnSave.setText("保存中…");
        BudgetApiClient.save(this, year, month, total.isOk() ? total.fen : null, payload,
                new BudgetApiClient.BudgetCallback() {
                    @Override
                    public void onSuccess(FinanceModels.BudgetSnapshot saved) {
                        editGuard.beginSavedReload();
                        updateInteractionState();
                        btnSave.setText("保存预算");
                        snapshot = saved;
                        budgetByCategory.clear();
                        budgetByCategory.putAll(saved.byCategoryId());
                        // 以服务端权威结果重新回填（清空自己的设置可能露出伴侣的有效预算）
                        reloadCategoriesForRender();
                        showSaveHint("预算已保存，已按最新结果刷新");
                        BillCategoryCatalog.invalidate();
                    }

                    @Override
                    public void onError(ApiError error) {
                        editGuard.finishSave();
                        updateInteractionState();
                        btnSave.setText("保存预算");
                        Toast.makeText(BudgetActivity.this,
                                "保存失败：" + error.legacyMessage(), Toast.LENGTH_LONG).show();
                    }
                });
    }

    private void reloadCategoriesForRender() {
        CategoryApiClient.listCollections(this, CategoryApiClient.DOMAIN_BILLS,
                new CategoryApiClient.CollectionsCallback() {
                    @Override
                    public void onSuccess(List<FinanceModels.CategoryCollection> collections) {
                        FinanceModels.CategoryCollection expense = pickExpense(collections);
                        if (expense == null) {
                            render(null, null);
                            finishLoad();
                            return;
                        }
                        CategoryApiClient.listCategories(BudgetActivity.this, expense.collectionId,
                                FinanceModels.STATUS_ACTIVE, new CategoryApiClient.CategoriesCallback() {
                                    @Override
                                    public void onSuccess(FinanceModels.CategoryPage page) {
                                        render(expense, page);
                                        finishLoad();
                                    }

                                    @Override
                                    public void onError(ApiError error) {
                                        render(expense, null);
                                        finishLoad();
                                    }
                                });
                    }

                    @Override
                    public void onError(ApiError error) {
                        render(null, null);
                        finishLoad();
                    }
                });
    }

    private void showSaveHint(String text) {
        tvSaveHint.setText(text);
        tvSaveHint.setVisibility(View.VISIBLE);
        tvSaveHint.removeCallbacks(hideHint);
        tvSaveHint.postDelayed(hideHint, 2600);
    }

    private final Runnable hideHint = () -> tvSaveHint.setVisibility(View.GONE);

    private void updateInteractionState() {
        boolean enabled = !editGuard.isBusy();
        etTotal.setEnabled(enabled);
        for (RowBinding row : rows) row.input.setEnabled(enabled && !row.archived);
        btnSave.setEnabled(enabled);
        findViewById(R.id.iv_refresh).setEnabled(enabled);
        findViewById(R.id.btn_prev_month).setEnabled(enabled);
        findViewById(R.id.btn_next_month).setEnabled(enabled);
        tvManageCategories.setEnabled(enabled);
        swipeRefresh.setEnabled(enabled);
    }

    private void finishLoad() {
        editGuard.finishLoad();
        swipeRefresh.setRefreshing(false);
        updateInteractionState();
    }

    private void markDirty(boolean value) {
        editGuard.markDirty(value);
        if (value) tvSaveHint.setVisibility(View.GONE);
    }

    private void handleBack() {
        if (editGuard.isSaving() || (editGuard.isLoading() && editGuard.isDirty())) {
            Toast.makeText(this, "预算正在保存或刷新，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!editGuard.isDirty()) {
            finish();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("放弃未保存的预算？")
                .setMessage("离开后本次修改不会生效。")
                .setNegativeButton("继续编辑", null)
                .setPositiveButton("放弃离开", (dialog, which) -> finish())
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从分类管理页返回时，分类集合可能已变动：重新拉一次分类（预算数值不丢）
        if (etTotal.getTag() != null && !editGuard.isDirty() && !editGuard.isBusy()) refresh();
        // 返回时键盘往往正在收起，补一次 insets 分发，避免底部被旧键盘高度撑住
        SystemBarUtils.refreshInsets(findViewById(R.id.budget_root));
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_YEAR, year);
        outState.putInt(STATE_MONTH, month);
        if (editGuard.isDirty()) {
            Bundle draft = new Bundle();
            draft.putInt("userId", UserInfoManager.getCurrentUserId(this));
            draft.putString("username", UserInfoManager.getCurrentUsername(this));
            draft.putString("baseUrl", ApiConfigManager.getBaseUrl(this));
            draft.putInt("relationshipId", getSharedPreferences("user_prefs", MODE_PRIVATE)
                    .getInt("relationshipId", -1));
            Gson gson = new Gson();
            draft.putString("snapshot", gson.toJson(snapshot));
            draft.putString("collection", gson.toJson(displayedCollection));
            draft.putString("categories", gson.toJson(displayedPage));
            draft.putString("total", etTotal.getText().toString());
            Bundle amounts = new Bundle();
            for (RowBinding row : rows) {
                if (!row.archived) amounts.putString(row.categoryId, row.input.getText().toString());
            }
            draft.putBundle("amounts", amounts);
            outState.putBundle(STATE_DRAFT, draft);
        }
    }

    private boolean restoreDraft(Bundle savedState) {
        if (savedState == null) return false;
        Bundle draft = savedState.getBundle(STATE_DRAFT);
        if (draft == null || draft.getInt("userId", -1) != UserInfoManager.getCurrentUserId(this)
                || !java.util.Objects.equals(draft.getString("username"), UserInfoManager.getCurrentUsername(this))
                || !java.util.Objects.equals(draft.getString("baseUrl"), ApiConfigManager.getBaseUrl(this))
                || draft.getInt("relationshipId", -1) != getSharedPreferences("user_prefs", MODE_PRIVATE)
                    .getInt("relationshipId", -1)) return false;
        try {
            Gson gson = new Gson();
            snapshot = gson.fromJson(draft.getString("snapshot"), FinanceModels.BudgetSnapshot.class);
            if (snapshot == null) return false;
            budgetByCategory.clear();
            budgetByCategory.putAll(snapshot.byCategoryId());
            FinanceModels.CategoryCollection collection = gson.fromJson(draft.getString("collection"),
                    FinanceModels.CategoryCollection.class);
            FinanceModels.CategoryPage page = gson.fromJson(draft.getString("categories"),
                    FinanceModels.CategoryPage.class);
            render(collection, page);
            etTotal.setText(draft.getString("total", ""));
            Bundle amounts = draft.getBundle("amounts");
            if (amounts != null) for (RowBinding row : rows) {
                if (!row.archived && amounts.containsKey(row.categoryId)) {
                    row.input.setText(amounts.getString(row.categoryId));
                    updateRowProgress(row.categoryId);
                }
            }
            markDirty(true);
            return true;
        } catch (RuntimeException error) {
            markDirty(false);
            etTotal.setTag(null);
            return false;
        }
    }

    /** 只关心「有变化」的 TextWatcher */
    private static final class SimpleWatcher implements TextWatcher {
        private final Runnable onChanged;

        SimpleWatcher(Runnable onChanged) {
            this.onChanged = onChanged;
        }

        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }

        @Override
        public void afterTextChanged(Editable s) {
            onChanged.run();
        }
    }
}
