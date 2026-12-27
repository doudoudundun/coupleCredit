package com.example.couplecredit.activity;

import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.example.couplecredit.R;
import com.example.couplecredit.api.ApiError;
import com.example.couplecredit.api.BillCategoryCatalog;
import com.example.couplecredit.api.CategoryApiClient;
import com.example.couplecredit.api.FinanceModels;
import com.example.couplecredit.utils.CategoryIconMapper;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;
import com.example.couplecredit.widget.liquid.LiquidWindowStyler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 分类管理：Silk & Ceramic 柔瓷暖白分类集合管理（账单分类 & 物资分类：新增 / 改名 / 归档迁移 / 恢复 / 排序）。
 *
 * <p>写入全部带 {@code clientMutationId} 与 {@code expectedVersion}：一次用户意图一个 ID，
 * 冲突按 {@link ApiError#hasCode} 分支处理，不回退成比较中文文案。
 */
public class CategoryManageActivity extends AppCompatActivity {

    private static final String STATE_DOMAIN = "cm_domain";
    private static final String STATE_DIRECTION = "cm_direction";
    private static final String STATE_SCOPE = "cm_scope";
    private static final String STATE_STATUS = "cm_status";

    private static final int MAX_NAME_LENGTH = 20;
    private static final int EMERALD_RIPPLE = Color.parseColor("#07C160");
    private static final String[] QUICK_EMOJIS = {
            "🍜", "☕", "🛒", "🚗", "🏠", "🎬", "💊", "✈️", "🎁", "🐾", "📦", "🧴"
    };

    private SwipeRefreshLayout swipeRefresh;
    private LinearLayout llDirection;
    private LinearLayout llRows;
    private TextView tvEmpty;
    private TextView tvScopeHint;
    private TextView tvCategoryCount;
    private TextView tvReadonlyBanner;
    private TextView tabDomainBills;
    private TextView tabDomainInventory;
    private TextView chipExpense;
    private TextView chipIncome;
    private TextView chipPersonal;
    private TextView chipCouple;
    private TextView chipActive;
    private TextView chipArchived;
    private Button btnAdd;

    private List<FinanceModels.CategoryCollection> collections = Collections.emptyList();
    private List<FinanceModels.Category> activeCategoriesCache = Collections.emptyList();
    private String domain = CategoryApiClient.DOMAIN_BILLS;
    private String direction = FinanceModels.DIRECTION_EXPENSE;
    private String scope = FinanceModels.SCOPE_COUPLE;
    private String status = FinanceModels.STATUS_ACTIVE;

    private FinanceModels.CategoryCollection current;
    private int collectionVersion;
    private boolean canWrite;
    private boolean loading;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_category_manage);
        SystemBarUtils.apply(this, findViewById(R.id.category_root), true);

        if (savedInstanceState != null) {
            domain = savedInstanceState.getString(STATE_DOMAIN, domain);
            direction = savedInstanceState.getString(STATE_DIRECTION, direction);
            scope = savedInstanceState.getString(STATE_SCOPE, scope);
            status = savedInstanceState.getString(STATE_STATUS, status);
        }

        bindViews();
        syncChips();
        loadCollections();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 弹窗输入后回到本页时键盘正在收起，补一次 insets 分发，避免底部留白卡住
        SystemBarUtils.refreshInsets(findViewById(R.id.category_root));
    }

    private void bindViews() {
        swipeRefresh = findViewById(R.id.swipe_refresh);
        llDirection = findViewById(R.id.ll_direction);
        llRows = findViewById(R.id.ll_category_rows);
        tvEmpty = findViewById(R.id.tv_empty);
        tvScopeHint = findViewById(R.id.tv_scope_hint);
        tvCategoryCount = findViewById(R.id.tv_category_count);
        tvReadonlyBanner = findViewById(R.id.tv_readonly_banner);
        tabDomainBills = findViewById(R.id.tab_domain_bills);
        tabDomainInventory = findViewById(R.id.tab_domain_inventory);
        chipExpense = findViewById(R.id.chip_expense);
        chipIncome = findViewById(R.id.chip_income);
        chipPersonal = findViewById(R.id.chip_personal);
        chipCouple = findViewById(R.id.chip_couple);
        chipActive = findViewById(R.id.chip_active);
        chipArchived = findViewById(R.id.chip_archived);
        btnAdd = findViewById(R.id.btn_add);

        View ivBack = findViewById(R.id.iv_back);
        View ivRefresh = findViewById(R.id.iv_refresh);

        ivBack.setOnClickListener(v -> finish());
        ivRefresh.setOnClickListener(v -> {
            BillCategoryCatalog.invalidate();
            loadCollections();
        });
        tabDomainBills.setOnClickListener(v -> selectDomain(CategoryApiClient.DOMAIN_BILLS));
        tabDomainInventory.setOnClickListener(v -> selectDomain(CategoryApiClient.DOMAIN_INVENTORY));
        chipExpense.setOnClickListener(v -> selectDirection(FinanceModels.DIRECTION_EXPENSE));
        chipIncome.setOnClickListener(v -> selectDirection(FinanceModels.DIRECTION_INCOME));
        chipPersonal.setOnClickListener(v -> selectScope(FinanceModels.SCOPE_PERSONAL));
        chipCouple.setOnClickListener(v -> selectScope(FinanceModels.SCOPE_COUPLE));
        chipActive.setOnClickListener(v -> selectStatus(FinanceModels.STATUS_ACTIVE));
        chipArchived.setOnClickListener(v -> selectStatus(FinanceModels.STATUS_ARCHIVED));
        btnAdd.setOnClickListener(v -> showNameDialog(null));
        swipeRefresh.setColorSchemeColors(EMERALD_RIPPLE);
        swipeRefresh.setOnRefreshListener(this::loadCollections);

        LiquidWaterRippleDrawable.attachTapRipple(ivBack, 19f, EMERALD_RIPPLE);
        LiquidWaterRippleDrawable.attachTapRipple(ivRefresh, 19f, EMERALD_RIPPLE);
        LiquidWaterRippleDrawable.attachTapRipple(tabDomainBills, 11f, EMERALD_RIPPLE);
        LiquidWaterRippleDrawable.attachTapRipple(tabDomainInventory, 11f, EMERALD_RIPPLE);
        LiquidWaterRippleDrawable.attachTapRipple(chipExpense, 11f, EMERALD_RIPPLE);
        LiquidWaterRippleDrawable.attachTapRipple(chipIncome, 11f, EMERALD_RIPPLE);
        LiquidWaterRippleDrawable.attachTapRipple(chipCouple, 11f, EMERALD_RIPPLE);
        LiquidWaterRippleDrawable.attachTapRipple(chipPersonal, 11f, EMERALD_RIPPLE);
        LiquidWaterRippleDrawable.attachTapRipple(chipActive, 11f, EMERALD_RIPPLE);
        LiquidWaterRippleDrawable.attachTapRipple(chipArchived, 11f, EMERALD_RIPPLE);
        LiquidWaterRippleDrawable.attachTapRipple(btnAdd, 999f, Color.WHITE);
    }

    private void selectDomain(String value) {
        if (domain.equals(value)) return;
        domain = value;
        loading = false;
        syncChips();
        loadCollections();
    }

    private void selectDirection(String value) {
        if (direction.equals(value)) return;
        direction = value;
        resolveCurrent();
        loadCategories();
    }

    private void selectScope(String value) {
        if (scope.equals(value)) return;
        scope = value;
        resolveCurrent();
        loadCategories();
    }

    private void selectStatus(String value) {
        if (status.equals(value)) return;
        status = value;
        syncChips();
        loadCategories();
    }

    private void loadCollections() {
        if (loading) return;
        loading = true;
        swipeRefresh.setRefreshing(true);
        final String requestedDomain = domain;
        CategoryApiClient.listCollections(this, requestedDomain,
                new CategoryApiClient.CollectionsCallback() {
                    @Override
                    public void onSuccess(List<FinanceModels.CategoryCollection> loaded) {
                        if (!requestedDomain.equals(domain)) return;
                        collections = loaded == null ? Collections.emptyList() : loaded;
                        resolveCurrent();
                        loadCategories();
                    }

                    @Override
                    public void onError(ApiError error) {
                        if (!requestedDomain.equals(domain)) return;
                        loading = false;
                        swipeRefresh.setRefreshing(false);
                        toast("分类集合加载失败：" + error.legacyMessage());
                    }
                });
    }

    /** 在可用集合里挑出与当前筛选匹配的一条；没有共享集合时自动回落到个人 */
    private void resolveCurrent() {
        boolean isInventory = CategoryApiClient.DOMAIN_INVENTORY.equals(domain);
        FinanceModels.CategoryCollection match = null;
        FinanceModels.CategoryCollection fallback = null;
        for (FinanceModels.CategoryCollection collection : collections) {
            if (!isInventory && !direction.equals(collection.direction)) continue;
            if (scope.equals(collection.scope)) match = collection;
            if (fallback == null) fallback = collection;
        }
        if (match == null) {
            match = fallback;
            if (match != null && match.scope != null) scope = match.scope;
        }
        current = match;
        syncChips();
    }

    private void loadCategories() {
        if (current == null) {
            loading = false;
            swipeRefresh.setRefreshing(false);
            activeCategoriesCache = Collections.emptyList();
            renderRows(Collections.emptyList());
            tvEmpty.setText("当前没有可用的分类集合");
            tvEmpty.setVisibility(View.VISIBLE);
            return;
        }
        final String collectionId = current.collectionId;
        final String requestedStatus = status;
        swipeRefresh.setRefreshing(true);
        CategoryApiClient.listCategories(this, collectionId, requestedStatus,
                new CategoryApiClient.CategoriesCallback() {
                    @Override
                    public void onSuccess(FinanceModels.CategoryPage page) {
                        if (current == null || !collectionId.equals(current.collectionId)
                                || !requestedStatus.equals(status)) return;
                        loading = false;
                        swipeRefresh.setRefreshing(false);
                        collectionVersion = page.collectionVersion;
                        canWrite = page.canWrite && current.writable();
                        if (FinanceModels.STATUS_ACTIVE.equals(requestedStatus)) {
                            activeCategoriesCache = page.items != null ? page.items : Collections.emptyList();
                        }
                        renderRows(page.items);
                        // 可写状态来自分类响应，必须在拿到它之后重算筛选条与按钮状态
                        syncChips();
                    }

                    @Override
                    public void onError(ApiError error) {
                        if (current == null || !collectionId.equals(current.collectionId)) return;
                        loading = false;
                        swipeRefresh.setRefreshing(false);
                        renderRows(Collections.emptyList());
                        tvEmpty.setText("分类加载失败，下拉可重试");
                        tvEmpty.setVisibility(View.VISIBLE);
                        syncChips();
                        toast(error.legacyMessage());
                    }
                });
    }

    private void syncChips() {
        boolean isBills = CategoryApiClient.DOMAIN_BILLS.equals(domain);
        styleSegment(tabDomainBills, isBills);
        styleSegment(tabDomainInventory, !isBills);
        llDirection.setVisibility(isBills ? View.VISIBLE : View.GONE);

        styleSegment(chipExpense, FinanceModels.DIRECTION_EXPENSE.equals(direction));
        styleSegment(chipIncome, FinanceModels.DIRECTION_INCOME.equals(direction));

        boolean hasCouple = false;
        boolean hasPersonal = false;
        for (FinanceModels.CategoryCollection collection : collections) {
            if (isBills && !direction.equals(collection.direction)) continue;
            if (collection.isCouple()) hasCouple = true;
            if (FinanceModels.SCOPE_PERSONAL.equals(collection.scope)) hasPersonal = true;
        }
        chipCouple.setVisibility(hasCouple ? View.VISIBLE : View.GONE);
        chipPersonal.setVisibility(hasPersonal ? View.VISIBLE : View.GONE);
        styleSegment(chipPersonal, FinanceModels.SCOPE_PERSONAL.equals(scope));
        styleSegment(chipCouple, FinanceModels.SCOPE_COUPLE.equals(scope));

        styleSegment(chipActive, FinanceModels.STATUS_ACTIVE.equals(status));
        styleSegment(chipArchived, FinanceModels.STATUS_ARCHIVED.equals(status));

        String hint = "";
        boolean sharedStyle = false;
        if (current != null) {
            if (current.isCouple()) {
                hint = isBills ? "与 TA 共享分类" : "与 TA 共享物资分类";
                sharedStyle = true;
            } else if (current.status != null && !"active".equals(current.status)) {
                hint = "集合已关闭";
            } else {
                hint = isBills ? "仅自己可见" : "仅自己使用的物资分类";
            }
        } else if (!hasCouple) {
            hint = "未绑定情侣 · 仅个人分类";
        }
        tvScopeHint.setText(hint);
        tvScopeHint.setBackgroundResource(sharedStyle
                ? R.drawable.bg_diary_pill_emerald_soft : R.drawable.bg_fin_kpi_tile);
        tvScopeHint.setTextColor(getColor(sharedStyle ? R.color.brand_green_deep : R.color.text_body));

        boolean readonly = current == null || !canWrite;
        tvReadonlyBanner.setVisibility(readonly && current != null ? View.VISIBLE : View.GONE);
        boolean canAdd = !readonly && FinanceModels.STATUS_ACTIVE.equals(status);
        btnAdd.setVisibility(canAdd ? View.VISIBLE : View.GONE);
        btnAdd.setEnabled(canAdd);
    }

    private void styleSegment(TextView tab, boolean selected) {
        tab.setSelected(selected);
        if (selected) {
            tab.setBackgroundResource(R.drawable.bg_ceramic_segment_active);
            tab.setTextColor(getColor(R.color.brand_green_deep));
            tab.setTypeface(null, Typeface.BOLD);
        } else {
            tab.setBackground(null);
            tab.setTextColor(getColor(R.color.text_muted));
            tab.setTypeface(null, Typeface.NORMAL);
        }
    }

    private void renderRows(List<FinanceModels.Category> categories) {
        llRows.removeAllViews();
        int count = categories == null ? 0 : categories.size();
        tvCategoryCount.setText("共 " + count + " 项");

        if (categories == null || categories.isEmpty()) {
            tvEmpty.setText(FinanceModels.STATUS_ARCHIVED.equals(status)
                    ? "没有已归档的分类" : "还没有分类，点右下角「+ 新增分类」");
            tvEmpty.setVisibility(View.VISIBLE);
            return;
        }
        tvEmpty.setVisibility(View.GONE);
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < categories.size(); i++) {
            FinanceModels.Category category = categories.get(i);
            View item = inflater.inflate(R.layout.item_category_row, llRows, false);
            View divider = item.findViewById(R.id.v_row_divider);
            ImageView ivIcon = item.findViewById(R.id.iv_category_icon);
            TextView glyph = item.findViewById(R.id.tv_glyph);
            TextView name = item.findViewById(R.id.tv_name);
            TextView meta = item.findViewById(R.id.tv_meta);
            TextView moveUp = item.findViewById(R.id.btn_move_up);
            TextView moveDown = item.findViewById(R.id.btn_move_down);
            TextView more = item.findViewById(R.id.btn_more);

            divider.setVisibility(i == 0 ? View.GONE : View.VISIBLE);

            int iconRes = CategoryIconMapper.resolveIconDrawable(category.name, category.icon);
            if (iconRes != 0) {
                ivIcon.setImageResource(iconRes);
                ivIcon.setVisibility(View.VISIBLE);
                glyph.setVisibility(View.GONE);
            } else {
                glyph.setText(category.glyph());
                glyph.setVisibility(View.VISIBLE);
                ivIcon.setVisibility(View.GONE);
            }

            name.setText(category.name);
            boolean archived = category.isArchived();
            if (archived) {
                meta.setVisibility(View.VISIBLE);
                meta.setText("已归档 · 历史账单仍可读");
                name.setTextColor(getColor(R.color.text_disabled));
            }
            if (!canWrite) {
                moveUp.setVisibility(View.GONE);
                moveDown.setVisibility(View.GONE);
                more.setVisibility(View.GONE);
            } else {
                boolean canMoveUp = i > 0 && !archived;
                boolean canMoveDown = i < categories.size() - 1 && !archived;
                moveUp.setEnabled(canMoveUp);
                moveUp.setAlpha(canMoveUp ? 1f : 0.28f);
                moveDown.setEnabled(canMoveDown);
                moveDown.setAlpha(canMoveDown ? 1f : 0.28f);
                final int index = i;
                moveUp.setOnClickListener(v -> move(index, -1, categories));
                moveDown.setOnClickListener(v -> move(index, 1, categories));
                more.setOnClickListener(v -> showRowActionsDialog(category, archived));

                LiquidWaterRippleDrawable.attachTapRipple(moveUp, 17f, EMERALD_RIPPLE);
                LiquidWaterRippleDrawable.attachTapRipple(moveDown, 17f, EMERALD_RIPPLE);
                LiquidWaterRippleDrawable.attachTapRipple(more, 17f, EMERALD_RIPPLE);
            }
            llRows.addView(item);
        }
    }

    /** 上/下移：整体重排后一次性提交，避免逐条写入产生中间态 */
    private void move(int index, int delta, List<FinanceModels.Category> categories) {
        int target = index + delta;
        if (target < 0 || target >= categories.size()) return;
        List<String> ids = new ArrayList<>();
        for (FinanceModels.Category category : categories) ids.add(category.categoryId);
        Collections.swap(ids, index, target);
        CategoryApiClient.reorderCategories(this, current.collectionId, ids, collectionVersion,
                new CategoryApiClient.VersionCallback() {
                    @Override
                    public void onSuccess(int newVersion) {
                        collectionVersion = newVersion;
                        BillCategoryCatalog.invalidate();
                        loadCategories();
                    }

                    @Override
                    public void onError(ApiError error) {
                        handleWriteError(error, "排序失败");
                    }
                });
    }

    private void showRowActionsDialog(FinanceModels.Category category, boolean archived) {
        // 服务端不允许修改已归档分类（409 STATE_CONFLICT），不提供改名选项
        String[] options = archived
                ? new String[]{"恢复分类"}
                : new String[]{"改名与修改图标", "归档分类"};
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(category.name)
                .setItems(options, (d, which) -> {
                    if (archived) {
                        confirmUnarchive(category);
                    } else if (which == 0) {
                        showNameDialog(category);
                    } else {
                        confirmArchive(category);
                    }
                })
                .setNegativeButton("取消", null)
                .create();
        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog, EMERALD_RIPPLE);
    }

    /** 新增（category == null）或改名与图标编辑 */
    private void showNameDialog(FinanceModels.Category category) {
        View content = LayoutInflater.from(this).inflate(R.layout.dialog_category_editor, null, false);
        EditText nameInput = content.findViewById(R.id.et_category_name);
        EditText iconInput = content.findViewById(R.id.et_category_icon);
        LinearLayout emojiRow = content.findViewById(R.id.ll_emoji_presets);

        if (category != null) {
            nameInput.setText(category.name);
            nameInput.setSelection(category.name != null ? category.name.length() : 0);
            if (category.icon != null) {
                String emoji = category.icon.display("");
                if (!emoji.isEmpty()) iconInput.setText(emoji);
            }
        }

        // 1-tap quick emoji preset pills
        int size = dp(36);
        int gap = dp(7);
        for (int i = 0; i < QUICK_EMOJIS.length; i++) {
            final String emoji = QUICK_EMOJIS[i];
            TextView pill = new TextView(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            if (i > 0) lp.setMarginStart(gap);
            pill.setLayoutParams(lp);
            pill.setBackgroundResource(R.drawable.bg_fin_action_btn);
            pill.setGravity(Gravity.CENTER);
            pill.setText(emoji);
            pill.setTextSize(17f);
            pill.setOnClickListener(v -> {
                iconInput.setText(emoji);
                iconInput.setSelection(emoji.length());
            });
            LiquidWaterRippleDrawable.attachTapRipple(pill, 18f, EMERALD_RIPPLE);
            emojiRow.addView(pill);
        }

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(category == null ? "新增分类" : "修改分类")
                .setView(content)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, which) -> {
                    String name = nameInput.getText().toString().trim();
                    String icon = iconInput.getText().toString().trim();
                    if (name.isEmpty()) {
                        toast("分类名称不能为空");
                        return;
                    }
                    if (category == null) {
                        create(name, icon);
                    } else {
                        rename(category, name, icon);
                    }
                })
                .create();
        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog, EMERALD_RIPPLE);
    }

    private void create(String name, String icon) {
        CategoryApiClient.createCategory(this, current.collectionId, name,
                icon.isEmpty() ? null : "emoji", icon.isEmpty() ? null : icon, null,
                new CategoryApiClient.CategoryCallback() {
                    @Override
                    public void onSuccess(FinanceModels.Category created, int newVersion) {
                        collectionVersion = newVersion;
                        BillCategoryCatalog.invalidate();
                        toast("已新增「" + created.name + "」");
                        loading = false;
                        loadCategories();
                    }

                    @Override
                    public void onError(ApiError error) {
                        handleWriteError(error, "新增失败");
                    }
                });
    }

    private void rename(FinanceModels.Category category, String name, String icon) {
        CategoryApiClient.updateCategory(this, current.collectionId, category.categoryId, name,
                icon.isEmpty() ? null : "emoji", icon.isEmpty() ? null : icon, null,
                category.version, new CategoryApiClient.CategoryCallback() {
                    @Override
                    public void onSuccess(FinanceModels.Category updated, int newVersion) {
                        collectionVersion = newVersion;
                        BillCategoryCatalog.invalidate();
                        toast("已改为「" + updated.name + "」");
                        loading = false;
                        loadCategories();
                    }

                    @Override
                    public void onError(ApiError error) {
                        handleWriteError(error, "修改失败");
                    }
                });
    }

    private void confirmArchive(FinanceModels.Category category) {
        List<FinanceModels.Category> targets = new ArrayList<>();
        for (FinanceModels.Category item : activeCategoriesCache) {
            if (!item.isArchived() && !item.categoryId.equals(category.categoryId)) {
                targets.add(item);
            }
        }
        if (targets.isEmpty()) {
            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setTitle("归档「" + category.name + "」？")
                    .setMessage("归档后不再出现在记账与预算表单，历史账单仍可读；随时可以恢复。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("归档", (d, which) -> archive(category, null))
                    .create();
            dialog.show();
            LiquidWindowStyler.applyLiquidDialogStyle(dialog, Color.parseColor("#C94A3F"));
            return;
        }

        // Allow direct archive or choosing a migration target for recurring templates / inventory
        String[] labels = new String[targets.size() + 1];
        labels[0] = "直接归档（不迁移引用）";
        for (int i = 0; i < targets.size(); i++) {
            labels[i + 1] = "归档并迁移引用到「" + targets.get(i).name + "」";
        }
        final int[] selected = {0};
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("归档「" + category.name + "」")
                .setSingleChoiceItems(labels, 0, (d, which) -> selected[0] = which)
                .setNegativeButton("取消", null)
                .setPositiveButton("确认归档", (d, which) -> {
                    String moveToId = selected[0] == 0 ? null : targets.get(selected[0] - 1).categoryId;
                    archive(category, moveToId);
                })
                .create();
        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog, Color.parseColor("#C94A3F"));
    }

    private void archive(FinanceModels.Category category, String moveToCategoryId) {
        CategoryApiClient.archiveCategory(this, current.collectionId, category.categoryId,
                category.version, collectionVersion, moveToCategoryId,
                new CategoryApiClient.CategoryCallback() {
                    @Override
                    public void onSuccess(FinanceModels.Category archived, int newVersion) {
                        collectionVersion = newVersion;
                        BillCategoryCatalog.invalidate();
                        toast("已归档");
                        loading = false;
                        loadCategories();
                    }

                    @Override
                    public void onError(ApiError error) {
                        handleWriteError(error, "归档失败");
                    }
                });
    }

    private void confirmUnarchive(FinanceModels.Category category) {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("恢复「" + category.name + "」？")
                .setMessage("恢复后该分类会重新出现在记账与预算表单里。")
                .setNegativeButton("取消", null)
                .setPositiveButton("恢复", (d, which) -> unarchive(category, null))
                .create();
        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog, EMERALD_RIPPLE);
    }

    private void unarchive(FinanceModels.Category category, String rename) {
        CategoryApiClient.unarchiveCategory(this, current.collectionId, category.categoryId,
                category.version, collectionVersion, rename,
                new CategoryApiClient.CategoryCallback() {
                    @Override
                    public void onSuccess(FinanceModels.Category restored, int newVersion) {
                        collectionVersion = newVersion;
                        BillCategoryCatalog.invalidate();
                        toast("已恢复「" + restored.name + "」");
                        loading = false;
                        loadCategories();
                    }

                    @Override
                    public void onError(ApiError error) {
                        if (error.hasCode("NAME_CONFLICT")) {
                            // 启用分类里已有同名：让用户换个名字再恢复，不静默改名
                            promptRename(category, "启用分类里已有同名分类，请换个名字后恢复");
                            return;
                        }
                        handleWriteError(error, "恢复失败");
                    }
                });
    }

    private void promptRename(FinanceModels.Category category, String message) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(20), dp(10), dp(20), dp(4));

        EditText input = new EditText(this);
        input.setBackgroundResource(R.drawable.bg_period_input_field);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint("新的分类名称");
        input.setText(category.name);
        input.setTextSize(15f);
        input.setTextColor(getColor(R.color.text_title));
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MAX_NAME_LENGTH)});
        input.setPadding(dp(14), dp(11), dp(14), dp(11));
        container.addView(input);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("恢复分类")
                .setMessage(message)
                .setView(container)
                .setNegativeButton("取消", null)
                .setPositiveButton("恢复", (d, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        toast("分类名称不能为空");
                        return;
                    }
                    unarchive(category, name);
                })
                .create();
        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog, EMERALD_RIPPLE);
    }

    /**
     * 写入失败的统一分支：版本冲突必须重新读取，不能让用户以为改了；
     * 其余按服务端文案提示，但分支判断只看 code。
     */
    private void handleWriteError(ApiError error, String prefix) {
        loading = false;
        if (error.hasCode("VERSION_CONFLICT")) {
            toast("分类已被修改，已刷新最新数据，请重试");
            loadCollections();
            return;
        }
        toast(prefix + "：" + error.legacyMessage());
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_DOMAIN, domain);
        outState.putString(STATE_DIRECTION, direction);
        outState.putString(STATE_SCOPE, scope);
        outState.putString(STATE_STATUS, status);
    }
}
