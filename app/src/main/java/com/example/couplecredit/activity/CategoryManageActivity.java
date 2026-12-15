package com.example.couplecredit.activity;

import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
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
import com.example.couplecredit.utils.SystemBarUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 分类管理：账单分类集合的查看与编辑（新增 / 改名 / 归档 / 恢复 / 排序）。
 *
 * <p>为什么不是重写记账表单的宫格：本页只负责「分类身份」这一层。记账表单保留原有固定宫格，
 * 保存时按名称映射到这里的分类 ID（见 BillCategoryCatalog），于是新账单进入分类预算统计，
 * 而历史字符串分类账单保持未映射、等待用户逐笔显式归入。
 *
 * <p>写入全部带 {@code clientMutationId} 与 {@code expectedVersion}：一次用户意图一个 ID，
 * 冲突按 {@link ApiError#hasCode} 分支处理，不回退成比较中文文案。
 */
public class CategoryManageActivity extends AppCompatActivity {

    private static final String STATE_DIRECTION = "cm_direction";
    private static final String STATE_SCOPE = "cm_scope";
    private static final String STATE_STATUS = "cm_status";

    /** 归档时用来提示「会影响哪些表单」的说明；服务端返回的计数会拼在后面 */
    private static final int MAX_NAME_LENGTH = 20;

    private SwipeRefreshLayout swipeRefresh;
    private LinearLayout llRows;
    private TextView tvEmpty;
    private TextView tvScopeHint;
    private TextView tvReadonlyBanner;
    private TextView chipExpense;
    private TextView chipIncome;
    private TextView chipPersonal;
    private TextView chipCouple;
    private TextView chipActive;
    private TextView chipArchived;
    private Button btnAdd;

    private List<FinanceModels.CategoryCollection> collections = Collections.emptyList();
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
            direction = savedInstanceState.getString(STATE_DIRECTION, direction);
            scope = savedInstanceState.getString(STATE_SCOPE, scope);
            status = savedInstanceState.getString(STATE_STATUS, status);
        }

        bindViews();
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
        llRows = findViewById(R.id.ll_category_rows);
        tvEmpty = findViewById(R.id.tv_empty);
        tvScopeHint = findViewById(R.id.tv_scope_hint);
        tvReadonlyBanner = findViewById(R.id.tv_readonly_banner);
        chipExpense = findViewById(R.id.chip_expense);
        chipIncome = findViewById(R.id.chip_income);
        chipPersonal = findViewById(R.id.chip_personal);
        chipCouple = findViewById(R.id.chip_couple);
        chipActive = findViewById(R.id.chip_active);
        chipArchived = findViewById(R.id.chip_archived);
        btnAdd = findViewById(R.id.btn_add);

        findViewById(R.id.iv_back).setOnClickListener(v -> finish());
        findViewById(R.id.iv_refresh).setOnClickListener(v -> {
            BillCategoryCatalog.invalidate();
            loadCollections();
        });
        chipExpense.setOnClickListener(v -> selectDirection(FinanceModels.DIRECTION_EXPENSE));
        chipIncome.setOnClickListener(v -> selectDirection(FinanceModels.DIRECTION_INCOME));
        chipPersonal.setOnClickListener(v -> selectScope(FinanceModels.SCOPE_PERSONAL));
        chipCouple.setOnClickListener(v -> selectScope(FinanceModels.SCOPE_COUPLE));
        chipActive.setOnClickListener(v -> selectStatus(FinanceModels.STATUS_ACTIVE));
        chipArchived.setOnClickListener(v -> selectStatus(FinanceModels.STATUS_ARCHIVED));
        btnAdd.setOnClickListener(v -> showNameDialog(null));
        swipeRefresh.setOnRefreshListener(this::loadCollections);
    }

    private void selectDirection(String value) {
        if (direction.equals(value)) return;
        direction = value;
        syncChips();
        loadCategories();
    }

    private void selectScope(String value) {
        if (scope.equals(value)) return;
        scope = value;
        syncChips();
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
        CategoryApiClient.listCollections(this, CategoryApiClient.DOMAIN_BILLS,
                new CategoryApiClient.CollectionsCallback() {
                    @Override
                    public void onSuccess(List<FinanceModels.CategoryCollection> loaded) {
                        collections = loaded == null ? Collections.emptyList() : loaded;
                        resolveCurrent();
                        loadCategories();
                    }

                    @Override
                    public void onError(ApiError error) {
                        loading = false;
                        swipeRefresh.setRefreshing(false);
                        toast("分类集合加载失败：" + error.legacyMessage());
                    }
                });
    }

    /** 在可用集合里挑出与当前筛选匹配的一条；没有共享集合时自动回落到个人 */
    private void resolveCurrent() {
        FinanceModels.CategoryCollection match = null;
        FinanceModels.CategoryCollection fallback = null;
        for (FinanceModels.CategoryCollection collection : collections) {
            if (!direction.equals(collection.direction)) continue;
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
            renderRows(Collections.emptyList());
            tvEmpty.setText("当前没有可用的分类集合");
            tvEmpty.setVisibility(View.VISIBLE);
            return;
        }
        CategoryApiClient.listCategories(this, current.collectionId, status,
                new CategoryApiClient.CategoriesCallback() {
                    @Override
                    public void onSuccess(FinanceModels.CategoryPage page) {
                        loading = false;
                        swipeRefresh.setRefreshing(false);
                        collectionVersion = page.collectionVersion;
                        canWrite = page.canWrite && current.writable();
                        renderRows(page.items);
                        // 可写状态来自分类响应，必须在拿到它之后重算筛选条与按钮状态；
                        // 只在 resolveCurrent 里算会停在初始的 canWrite=false，页面看起来永远只读。
                        syncChips();
                    }

                    @Override
                    public void onError(ApiError error) {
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
        chipExpense.setSelected(FinanceModels.DIRECTION_EXPENSE.equals(direction));
        chipIncome.setSelected(FinanceModels.DIRECTION_INCOME.equals(direction));
        boolean hasCouple = false;
        boolean hasPersonal = false;
        for (FinanceModels.CategoryCollection collection : collections) {
            if (!direction.equals(collection.direction)) continue;
            if (collection.isCouple()) hasCouple = true;
            if (FinanceModels.SCOPE_PERSONAL.equals(collection.scope)) hasPersonal = true;
        }
        chipCouple.setVisibility(hasCouple ? View.VISIBLE : View.GONE);
        chipPersonal.setVisibility(hasPersonal ? View.VISIBLE : View.GONE);
        chipPersonal.setSelected(FinanceModels.SCOPE_PERSONAL.equals(scope));
        chipCouple.setSelected(FinanceModels.SCOPE_COUPLE.equals(scope));
        chipActive.setSelected(FinanceModels.STATUS_ACTIVE.equals(status));
        chipArchived.setSelected(FinanceModels.STATUS_ARCHIVED.equals(status));

        String hint = "";
        if (current != null) {
            if (current.isCouple()) {
                hint = "与 TA 共享分类";
            } else if (current.status != null && !"active".equals(current.status)) {
                hint = "集合已关闭";
            } else {
                hint = "仅自己可见";
            }
        } else if (!hasCouple) {
            hint = "未绑定情侣，只有个人分类";
        }
        tvScopeHint.setText(hint);

        boolean readonly = current == null || !canWrite;
        tvReadonlyBanner.setVisibility(readonly && current != null ? View.VISIBLE : View.GONE);
        btnAdd.setEnabled(!readonly);
        btnAdd.setAlpha(readonly ? 0.5f : 1f);
    }

    private void renderRows(List<FinanceModels.Category> categories) {
        llRows.removeAllViews();
        if (categories == null || categories.isEmpty()) {
            tvEmpty.setText(FinanceModels.STATUS_ARCHIVED.equals(status)
                    ? "没有已归档的分类" : "还没有分类，点下方「新增分类」");
            tvEmpty.setVisibility(View.VISIBLE);
            return;
        }
        tvEmpty.setVisibility(View.GONE);
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < categories.size(); i++) {
            FinanceModels.Category category = categories.get(i);
            View item = inflater.inflate(R.layout.item_category_row, llRows, false);
            TextView glyph = item.findViewById(R.id.tv_glyph);
            TextView name = item.findViewById(R.id.tv_name);
            TextView meta = item.findViewById(R.id.tv_meta);
            TextView moveUp = item.findViewById(R.id.btn_move_up);
            TextView moveDown = item.findViewById(R.id.btn_move_down);
            TextView more = item.findViewById(R.id.btn_more);

            glyph.setText(category.glyph());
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
                moveUp.setAlpha(canMoveUp ? 1f : 0.3f);
                moveDown.setEnabled(canMoveDown);
                moveDown.setAlpha(canMoveDown ? 1f : 0.3f);
                final int index = i;
                moveUp.setOnClickListener(v -> move(index, -1, categories));
                moveDown.setOnClickListener(v -> move(index, 1, categories));
                more.setOnClickListener(v -> showRowMenu(v, category, archived));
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

    private void showRowMenu(View anchor, FinanceModels.Category category, boolean archived) {
        PopupMenu menu = new PopupMenu(this, anchor);
        // 服务端不允许修改已归档分类（409 STATE_CONFLICT），菜单里就不提供，避免必然失败的操作
        if (!archived) {
            menu.getMenu().add(0, 1, 0, "改名");
        }
        menu.getMenu().add(0, 2, archived ? 0 : 1, archived ? "恢复" : "归档");
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) {
                showNameDialog(category);
            } else {
                if (archived) confirmUnarchive(category);
                else confirmArchive(category);
                return true;
            }
            return true;
        });
        menu.show();
    }

    /** 新增（category == null）或改名 */
    private void showNameDialog(FinanceModels.Category category) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(20);
        container.setPadding(padding, dp(8), padding, 0);

        EditText nameInput = new EditText(this);
        nameInput.setHint("分类名称，最多 " + MAX_NAME_LENGTH + " 个字");
        nameInput.setInputType(InputType.TYPE_CLASS_TEXT);
        nameInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MAX_NAME_LENGTH)});
        if (category != null) nameInput.setText(category.name);
        container.addView(nameInput);

        EditText iconInput = new EditText(this);
        iconInput.setHint("图标（可选，填一个表情，如 🍜）");
        iconInput.setInputType(InputType.TYPE_CLASS_TEXT);
        iconInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2)});
        if (category != null && category.icon != null) {
            String emoji = category.icon.display("");
            if (!emoji.isEmpty()) iconInput.setText(emoji);
        }
        container.addView(iconInput);

        new AlertDialog.Builder(this)
                .setTitle(category == null ? "新增分类" : "修改分类")
                .setView(container)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (dialog, which) -> {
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
                .show();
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
        new AlertDialog.Builder(this)
                .setTitle("归档「" + category.name + "」？")
                .setMessage("归档后不再出现在记账与预算表单，历史账单仍可读；随时可以恢复。")
                .setNegativeButton("取消", null)
                .setPositiveButton("归档", (dialog, which) -> archive(category, null))
                .show();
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
        new AlertDialog.Builder(this)
                .setTitle("恢复「" + category.name + "」？")
                .setMessage("恢复后该分类会重新出现在记账与预算表单里。")
                .setNegativeButton("取消", null)
                .setPositiveButton("恢复", (dialog, which) -> unarchive(category, null))
                .show();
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
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint("新的分类名称");
        input.setText(category.name);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MAX_NAME_LENGTH)});
        int padding = dp(20);
        input.setPadding(padding, dp(8), padding, 0);
        new AlertDialog.Builder(this)
                .setTitle("恢复分类")
                .setMessage(message)
                .setView(input)
                .setNegativeButton("取消", null)
                .setPositiveButton("恢复", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        toast("分类名称不能为空");
                        return;
                    }
                    unarchive(category, name);
                })
                .show();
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
        outState.putString(STATE_DIRECTION, direction);
        outState.putString(STATE_SCOPE, scope);
        outState.putString(STATE_STATUS, status);
    }
}
