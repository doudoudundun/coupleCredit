package com.example.couplecredit.activity;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.example.couplecredit.R;
import com.example.couplecredit.adapter.AssetAdapter;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class AssetsActivity extends AppCompatActivity implements AssetAdapter.OnAssetClickListener {

    private static final String PREFS_NAME = "assets_list_cache";
    private static final String KEY_LIST_CACHE = "list_cache";
    private static final String KEY_STATS_CACHE = "stats_cache";
    private static final int RIPPLE_EMERALD = 0xFF07C160;

    private SwipeRefreshLayout swipeRefresh;
    private RecyclerView rvAssets;
    private AssetAdapter adapter;
    private TextView tvTotalValue, tvTotalCount, tvDailyAvg, tvActiveRatioLabel, tvEmpty;
    private ProgressBar pbActiveRatio;
    private View llEmptyState;
    private LinearLayout llCategoryFilters;
    private EditText etSearch;
    private ImageButton ivClearSearch;
    private TextView tabStatusAll, tabStatusActive, tabStatusIdle, tabStatusDisposed;

    private int currentUserId;
    private String selectedCategory = null;
    private String selectedStatus = null;
    private String searchQuery = "";
    private final List<AuthApiModels.AssetItemData> loadedAssets = new ArrayList<>();
    private final List<AuthApiModels.AssetItemData> unfilteredSnapshot = new ArrayList<>();

    // 节流：防止 onResume / 筛选 chip 重建连锁触发导致 assets/stats 接口被反复请求
    private long lastLoadAssetsTs = 0;
    private long lastLoadStatsTs = 0;
    private static final long LOAD_THROTTLE_MS = 2000;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Runnable scheduledAssetsRequest;
    private long assetsRequestGeneration = 0;
    private String lastRequestCategory;
    private String lastRequestStatus;
    private static final long FILTER_DEBOUNCE_MS = 150;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_assets);
        SystemBarUtils.apply(this, findViewById(R.id.assets_root), true);

        currentUserId = UserInfoManager.getCurrentUserId(this);
        if (currentUserId == -1) {
            Toast.makeText(this, "请先登录", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        initViews();
        setupRecyclerView();
        setupStatusSegments();
        setupListeners();
        loadFromCache();
        loadCategories();
        loadStats();
        loadAssets();
    }

    private void initViews() {
        swipeRefresh = findViewById(R.id.swipe_refresh);
        rvAssets = findViewById(R.id.rv_assets);
        tvTotalValue = findViewById(R.id.tv_total_value);
        tvTotalCount = findViewById(R.id.tv_total_count);
        tvDailyAvg = findViewById(R.id.tv_daily_avg);
        tvActiveRatioLabel = findViewById(R.id.tv_active_ratio_label);
        pbActiveRatio = findViewById(R.id.pb_active_ratio);
        llCategoryFilters = findViewById(R.id.ll_category_filters);
        llEmptyState = findViewById(R.id.ll_empty_state);
        tvEmpty = findViewById(R.id.tv_empty);
        etSearch = findViewById(R.id.et_search);
        ivClearSearch = findViewById(R.id.iv_clear_search);
        tabStatusAll = findViewById(R.id.tab_status_all);
        tabStatusActive = findViewById(R.id.tab_status_active);
        tabStatusIdle = findViewById(R.id.tab_status_idle);
        tabStatusDisposed = findViewById(R.id.tab_status_disposed);

        View btnBack = findViewById(R.id.iv_back);
        btnBack.setOnClickListener(v -> finish());
        LiquidWaterRippleDrawable.attachTapRipple(btnBack, 999f, RIPPLE_EMERALD);

        View btnRefresh = findViewById(R.id.iv_refresh);
        LiquidWaterRippleDrawable.attachTapRipple(btnRefresh, 999f, RIPPLE_EMERALD);
    }

    private void setupRecyclerView() {
        adapter = new AssetAdapter(new ArrayList<>(), this);
        // 3 列瓷卡网格，保证高信息密度与稳定测量
        GridLayoutManager layoutManager = new GridLayoutManager(this, 3);
        rvAssets.setLayoutManager(layoutManager);
        rvAssets.setAdapter(adapter);
    }

    private void setupStatusSegments() {
        bindStatusTab(tabStatusAll, null);
        bindStatusTab(tabStatusActive, "active");
        bindStatusTab(tabStatusIdle, "idle");
        bindStatusTab(tabStatusDisposed, "disposed");
        updateStatusSegmentStyles();
    }

    private void bindStatusTab(TextView tab, String statusValue) {
        if (tab == null) return;
        LiquidWaterRippleDrawable.attachTapRipple(tab, 11f, RIPPLE_EMERALD);
        tab.setOnClickListener(v -> {
            if (isSameFilter(selectedStatus, statusValue)) {
                return;
            }
            selectedStatus = statusValue;
            updateStatusSegmentStyles();
            swipeRefresh.setRefreshing(true);
            loadAssets();
        });
    }

    private void updateStatusSegmentStyles() {
        styleStatusTab(tabStatusAll, selectedStatus == null);
        styleStatusTab(tabStatusActive, "active".equals(selectedStatus));
        styleStatusTab(tabStatusIdle, "idle".equals(selectedStatus));
        styleStatusTab(tabStatusDisposed, "disposed".equals(selectedStatus));
    }

    private void styleStatusTab(TextView tab, boolean selected) {
        if (tab == null) return;
        if (selected) {
            tab.setBackgroundResource(R.drawable.bg_ceramic_segment_active);
            tab.setTextColor(ContextCompat.getColor(this, R.color.brand_green_deep));
            tab.setTypeface(null, Typeface.BOLD);
        } else {
            tab.setBackground(null);
            tab.setTextColor(ContextCompat.getColor(this, R.color.text_muted));
            tab.setTypeface(null, Typeface.NORMAL);
        }
    }

    private void setupListeners() {
        swipeRefresh.setColorSchemeResources(R.color.brand_green);
        swipeRefresh.setOnRefreshListener(this::refreshData);

        findViewById(R.id.fab_add).setOnClickListener(v ->
                startActivity(new Intent(this, AddAssetActivity.class)));

        findViewById(R.id.iv_refresh).setOnClickListener(v -> refreshData());

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s == null ? "" : s.toString().trim();
                ivClearSearch.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                applySearchFilter();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        ivClearSearch.setOnClickListener(v -> etSearch.setText(""));
    }

    private void loadFromCache() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        String cachedStats = prefs.getString(KEY_STATS_CACHE, null);
        if (cachedStats != null) {
            try {
                AuthApiModels.AssetStatsResponse stats = AuthApiClient.GSON.fromJson(cachedStats, AuthApiModels.AssetStatsResponse.class);
                if (stats != null && stats.data != null) {
                    renderStats(stats.data);
                }
            } catch (Exception ignored) {}
        }

        String cachedList = prefs.getString(KEY_LIST_CACHE, null);
        if (cachedList != null) {
            try {
                AuthApiModels.AssetListResponse list = AuthApiClient.GSON.fromJson(cachedList, AuthApiModels.AssetListResponse.class);
                if (list != null && list.data != null && list.data.items != null) {
                    loadedAssets.clear();
                    loadedAssets.addAll(list.data.items);
                    unfilteredSnapshot.clear();
                    unfilteredSnapshot.addAll(list.data.items);
                    updateActiveRatioFromItems(unfilteredSnapshot);
                    applySearchFilter();
                }
            } catch (Exception ignored) {}
        }
    }

    private void renderStats(AuthApiModels.AssetStatsData data) {
        tvTotalValue.setText(String.format(Locale.CHINA, "¥ %.2f", data.totalValue));
        tvTotalCount.setText(data.totalCount + " 件物品");
        tvDailyAvg.setText(String.format(Locale.CHINA, "¥%.1f/天", data.dailyAvgCost));
    }

    private void updateActiveRatioFromItems(List<AuthApiModels.AssetItemData> items) {
        if (items == null || items.isEmpty()) {
            tvActiveRatioLabel.setText("在用 0 · 闲置 0");
            pbActiveRatio.setProgress(0);
            return;
        }
        int active = 0;
        int idle = 0;
        for (AuthApiModels.AssetItemData item : items) {
            if ("active".equals(item.status)) {
                active++;
            } else if ("idle".equals(item.status)) {
                idle++;
            }
        }
        int total = items.size();
        int ratio = Math.round((active * 100f) / total);
        tvActiveRatioLabel.setText("在用 " + active + " · 闲置 " + idle);
        pbActiveRatio.setProgress(ratio);
    }

    private void applySearchFilter() {
        List<AuthApiModels.AssetItemData> visible = new ArrayList<>();
        String q = searchQuery.toLowerCase(Locale.ROOT);
        for (AuthApiModels.AssetItemData item : loadedAssets) {
            if (q.isEmpty() || matchesSearch(item, q)) {
                visible.add(item);
            }
        }
        adapter.updateData(visible);
        boolean empty = visible.isEmpty();
        llEmptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
        rvAssets.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (empty) {
            if (!q.isEmpty() || selectedCategory != null || selectedStatus != null) {
                tvEmpty.setText("没有找到符合筛选条件的资产\n试试切换分类或清空搜索关键词");
            } else {
                tvEmpty.setText("还没有添加资产\n点击右下角 + 记录你的好物");
            }
        }
    }

    private boolean matchesSearch(AuthApiModels.AssetItemData item, String lowerQuery) {
        if (item == null) return false;
        if (item.name != null && item.name.toLowerCase(Locale.ROOT).contains(lowerQuery)) return true;
        if (item.category != null && item.category.toLowerCase(Locale.ROOT).contains(lowerQuery)) return true;
        return item.note != null && item.note.toLowerCase(Locale.ROOT).contains(lowerQuery);
    }

    private void saveListCache(AuthApiModels.AssetListResponse response) {
        try {
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit().putString(KEY_LIST_CACHE, AuthApiClient.GSON.toJson(response)).apply();
        } catch (Exception ignored) {}
    }

    private void saveStatsCache(AuthApiModels.AssetStatsResponse response) {
        try {
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit().putString(KEY_STATS_CACHE, AuthApiClient.GSON.toJson(response)).apply();
        } catch (Exception ignored) {}
    }

    private void refreshData() {
        swipeRefresh.setRefreshing(true);
        lastLoadAssetsTs = 0;
        lastLoadStatsTs = 0;
        loadCategories();
        loadStats();
        loadAssets();
    }

    private void loadCategories() {
        AuthApiClient.getAssetCategories(this, currentUserId, new AuthApiClient.AssetCategoryListCallback() {
            @Override
            public void onSuccess(AuthApiModels.AssetCategoryListResponse response) {
                runOnUiThread(() -> {
                    if (response.data != null && response.data.categories != null) {
                        setupCategoryFilters(response.data.categories);
                    }
                });
            }

            @Override
            public void onError(String message) {
                List<String> defaults = new ArrayList<>();
                defaults.add("电子设备");
                defaults.add("衣物");
                defaults.add("包包");
                defaults.add("鞋履");
                defaults.add("家具");
                runOnUiThread(() -> setupCategoryFilters(defaults));
            }
        });
    }

    private void setupCategoryFilters(List<String> categories) {
        llCategoryFilters.removeAllViews();
        addCategoryChip("全部", selectedCategory == null);
        if (categories != null) {
            for (String category : categories) {
                if (category != null && !category.isEmpty()) {
                    addCategoryChip(category, category.equals(selectedCategory));
                }
            }
        }
    }

    private void addCategoryChip(String text, boolean isSelected) {
        TextView chip = new TextView(this);
        chip.setText(text);
        chip.setTextSize(12);
        chip.setPadding(dpToPx(14), dpToPx(6), dpToPx(14), dpToPx(6));

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        params.setMargins(0, 0, dpToPx(8), 0);
        chip.setLayoutParams(params);

        applyChipStyle(chip, isSelected);
        LiquidWaterRippleDrawable.attachTapRipple(chip, 999f, RIPPLE_EMERALD);

        chip.setOnClickListener(v -> {
            selectedCategory = text.equals("全部") ? null : text;
            refreshCategorySelection();
            swipeRefresh.setRefreshing(true);
            loadAssets();
        });

        llCategoryFilters.addView(chip);
    }

    private void refreshCategorySelection() {
        for (int i = 0; i < llCategoryFilters.getChildCount(); i++) {
            View child = llCategoryFilters.getChildAt(i);
            if (child instanceof TextView) {
                TextView chip = (TextView) child;
                String chipText = chip.getText().toString();
                boolean isSelected = (selectedCategory == null && chipText.equals("全部")) ||
                        (selectedCategory != null && selectedCategory.equals(chipText));
                applyChipStyle(chip, isSelected);
            }
        }
    }

    private void applyChipStyle(TextView chip, boolean selected) {
        if (selected) {
            chip.setBackgroundResource(R.drawable.bg_ceramic_chip_selected_emerald);
            chip.setTextColor(Color.WHITE);
            chip.setTypeface(null, Typeface.BOLD);
        } else {
            chip.setBackgroundResource(R.drawable.bg_ceramic_chip_unselected);
            chip.setTextColor(ContextCompat.getColor(this, R.color.text_body));
            chip.setTypeface(null, Typeface.NORMAL);
        }
    }

    private void loadStats() {
        long now = System.currentTimeMillis();
        if (now - lastLoadStatsTs < LOAD_THROTTLE_MS) {
            return;
        }
        lastLoadStatsTs = now;
        AuthApiClient.getAssetStats(this, currentUserId, new AuthApiClient.AssetStatsCallback() {
            @Override
            public void onSuccess(AuthApiModels.AssetStatsResponse response) {
                runOnUiThread(() -> {
                    if (response.data != null) {
                        saveStatsCache(response);
                        renderStats(response.data);
                    }
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    if (!swipeRefresh.isRefreshing()) {
                        Toast.makeText(AssetsActivity.this, "加载统计失败", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void loadAssets() {
        final long requestGeneration = ++assetsRequestGeneration;
        final String requestCategory = selectedCategory;
        final String requestStatus = selectedStatus;
        if (scheduledAssetsRequest != null) {
            mainHandler.removeCallbacks(scheduledAssetsRequest);
        }

        long elapsed = lastLoadAssetsTs == 0 ? LOAD_THROTTLE_MS
                : System.currentTimeMillis() - lastLoadAssetsTs;
        boolean sameFilter = isSameFilter(requestCategory, lastRequestCategory)
                && isSameFilter(requestStatus, lastRequestStatus);
        long delay = lastLoadAssetsTs == 0
                ? 0
                : sameFilter
                        ? Math.max(0, LOAD_THROTTLE_MS - elapsed)
                        : FILTER_DEBOUNCE_MS;
        scheduledAssetsRequest = () -> {
            scheduledAssetsRequest = null;
            if (requestGeneration != assetsRequestGeneration) {
                return;
            }
            startAssetsRequest(requestGeneration, requestCategory, requestStatus);
        };
        if (delay == 0) {
            mainHandler.post(scheduledAssetsRequest);
        } else {
            mainHandler.postDelayed(scheduledAssetsRequest, delay);
        }
    }

    private void startAssetsRequest(long requestGeneration, String requestCategory, String requestStatus) {
        if (requestGeneration != assetsRequestGeneration) {
            return;
        }
        lastLoadAssetsTs = System.currentTimeMillis();
        lastRequestCategory = requestCategory;
        lastRequestStatus = requestStatus;
        AuthApiClient.getAssetsByFilter(this, currentUserId, requestCategory, requestStatus,
                new AuthApiClient.AssetListCallback() {
                    @Override
                    public void onSuccess(AuthApiModels.AssetListResponse response) {
                        runOnUiThread(() -> {
                            if (requestGeneration != assetsRequestGeneration
                                    || !isCurrentAssetFilter(requestCategory, requestStatus)) {
                                return;
                            }
                            swipeRefresh.setRefreshing(false);
                            loadedAssets.clear();
                            if (response != null && response.data != null && response.data.items != null) {
                                loadedAssets.addAll(response.data.items);
                                if (requestCategory == null && requestStatus == null) {
                                    saveListCache(response);
                                    unfilteredSnapshot.clear();
                                    unfilteredSnapshot.addAll(response.data.items);
                                    updateActiveRatioFromItems(unfilteredSnapshot);
                                } else if (unfilteredSnapshot.isEmpty()) {
                                    updateActiveRatioFromItems(loadedAssets);
                                }
                            }
                            applySearchFilter();
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> {
                            if (requestGeneration != assetsRequestGeneration
                                    || !isCurrentAssetFilter(requestCategory, requestStatus)) {
                                return;
                            }
                            swipeRefresh.setRefreshing(false);
                            Toast.makeText(AssetsActivity.this, "加载资产失败", Toast.LENGTH_SHORT).show();
                        });
                    }
                });
    }

    private boolean isCurrentAssetFilter(String requestCategory, String requestStatus) {
        return isSameFilter(requestCategory, selectedCategory)
                && isSameFilter(requestStatus, selectedStatus);
    }

    private boolean isSameFilter(String first, String second) {
        return first == null ? second == null : first.equals(second);
    }

    @Override
    public void onAssetClick(AuthApiModels.AssetItemData asset) {
        Intent intent = new Intent(this, AssetDetailActivity.class);
        intent.putExtra("assetId", asset.assetId);
        startActivity(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        SystemBarUtils.refreshInsets(findViewById(R.id.assets_root));
        updateStatusSegmentStyles();
        loadStats();
        loadAssets();
    }

    @Override
    protected void onDestroy() {
        assetsRequestGeneration++;
        if (scheduledAssetsRequest != null) {
            mainHandler.removeCallbacks(scheduledAssetsRequest);
            scheduledAssetsRequest = null;
        }
        super.onDestroy();
    }

    private int dpToPx(int dp) {
        return (int) (dp * getResources().getDisplayMetrics().density);
    }
}
