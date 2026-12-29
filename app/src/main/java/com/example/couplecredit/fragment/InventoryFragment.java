package com.example.couplecredit.fragment;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Environment;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.example.couplecredit.R;
import com.example.couplecredit.activity.LoginActivity;
import com.example.couplecredit.adapter.InventoryAdapter;
import com.example.couplecredit.adapter.RecentActivityAdapter;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.DialogHelper;
import com.example.couplecredit.utils.ImageCompressor;
import com.example.couplecredit.utils.InventoryUtils;
import com.example.couplecredit.utils.DateTimeUtils;
import com.example.couplecredit.utils.DataLocalCache;
import com.example.couplecredit.utils.DataRefreshBus;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.viewmodel.BeadInventoryViewModel;
import com.example.couplecredit.viewmodel.InventoryRenderSignature;
import com.example.couplecredit.viewmodel.InventoryViewModel;
import com.example.couplecredit.view.InventoryDeckGeometry;
import com.example.couplecredit.view.InventoryDeckLayoutManager;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class InventoryFragment extends Fragment implements InventoryAdapter.InventoryActionListener {

    private EditText etSearch;
    private LinearLayout llCategoryTags;
    private LinearLayout llQuickFilters;
    private LinearLayout flexActiveFilters;
    private RecyclerView rvRecentActivity;
    private RecyclerView rvInventoryList;
    private LinearLayout llEmptyState;
    private LinearLayout layoutLoginPrompt;
    private LinearLayout layoutContent;
    private LinearLayout layoutRecentActivitySection;
    private LinearLayout layoutInventorySection;
    private TextView btnLoginPrompt;
    private TextView btnRecentActivity;
    private TextView tvInventoryListTitle;
    private TextView tvInventoryResultCount;
    private TextView tvInventoryEmptyTitle;
    private TextView tvInventoryEmptyDescription;
    private View cardTotal;
    private TextView tvTotalCount;
    private LinearLayout cardLowStock;
    private TextView tvLowStockCount;
    private LinearLayout cardExpiration;
    private TextView tvExpirationCount;
    private TextView btnBeadEntry;
    private View fabAddInventory;
    private View fabRefreshInventory;
    private android.view.ViewTreeObserver.OnGlobalLayoutListener inventoryActionLayout;

    private InventoryAdapter inventoryAdapter;
    private RecentActivityAdapter recentActivityAdapter;
    private AccessibilityManager inventoryAccessibility;
    private AccessibilityManager.TouchExplorationStateChangeListener explorationListener;
    private final List<InventoryItem> inventoryList = new ArrayList<>();
    private final List<InventoryItem> lowStockList = new ArrayList<>();
    private final List<InventoryItem> recentActivityList = new ArrayList<>();
    private final List<InventoryItem> filteredInventoryList = new ArrayList<>();
    private InventoryViewModel viewModel;
    private BeadInventoryViewModel beadViewModel;

    private enum ExpirationFilterMode {
        ALL,
        EXPIRING,
        EXPIRED
    }

    private ExpirationFilterMode expirationFilterMode = ExpirationFilterMode.ALL;

    // 筛选状态
    private final Set<String> activeCategories = new HashSet<>();
    private boolean filterLowStock = false;
    private boolean filterExpiring = false;
    private boolean filterExpired = false;
    private boolean showRecentActivity = false;

    private boolean isLoggedIn;

    // 上一次真正画到界面上的清单指纹；null 表示当前视图还没有渲染过（视图重建后必须重画）。
    private String lastRenderedSignature;
    // 上一次已经消费过的 dataVersion，用来跳过 observe() 的同步重放。
    private int lastAppliedDataVersion;

    private final String[] defaultCategories = {"食材", "日用品", "调料", "饮品", "药品", "其他"};
    private static final String CUSTOM_UNIT_OPTION = "+ 自定义单位";
    private final List<String> dynamicCategories = new ArrayList<>();
    private final String[] defaultUnits = {"个", "包", "瓶", "盒", "袋", "斤", "克", "升", "毫升"};

    private ImageView pendingImageView;
    private String pendingImageUrl;
    private Uri cameraImageUri;
    private String originalImageUrl;
    private boolean imageChanged = false;
    private AlertDialog currentDialog;

    private final ActivityResultLauncher<Intent> pickImageLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == android.app.Activity.RESULT_OK && result.getData() != null) {
                    Uri uri = result.getData().getData();
                    if (uri != null && pendingImageView != null) {
                        try {
                            requireContext().getContentResolver().takePersistableUriPermission(
                                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        } catch (Exception ignored) {}
                        Glide.with(this).load(uri).placeholder(R.drawable.ic_inventory_placeholder).into(pendingImageView);
                        pendingImageUrl = uri.toString();
                        imageChanged = true;
                    }
                }
            }
    );

    private final ActivityResultLauncher<String> requestPermissionLauncher = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(),
            granted -> {
                if (granted && pendingImageView != null) {
                    openImagePicker();
                } else {
                    Toast.makeText(getContext(), "需要存储权限才能选择图片", Toast.LENGTH_SHORT).show();
                }
            }
    );

    private final ActivityResultLauncher<Intent> captureImageLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == android.app.Activity.RESULT_OK) {
                    if (cameraImageUri != null && pendingImageView != null) {
                        Glide.with(this).load(cameraImageUri).placeholder(R.drawable.ic_inventory_placeholder).into(pendingImageView);
                        pendingImageUrl = cameraImageUri.toString();
                        imageChanged = true;
                    }
                }
            }
    );

    private final ActivityResultLauncher<String> requestCameraPermissionLauncher = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(),
            granted -> {
                if (granted) {
                    openCamera();
                } else {
                    Toast.makeText(getContext(), "需要相机权限才能拍照", Toast.LENGTH_SHORT).show();
                }
            }
    );

    private final DataRefreshBus.Listener refreshListener = () -> refreshInventoryData();

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_inventory, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        viewModel = new ViewModelProvider(requireActivity()).get(InventoryViewModel.class);
        beadViewModel = new ViewModelProvider(requireActivity()).get(BeadInventoryViewModel.class);
        initViews(view);
        keepInventoryActionAboveNavigation(view);
        setupRecyclerViews();
        setupFilters();
        setupActions();
        setupSummaryCards();

        lastAppliedDataVersion = viewModel.getDataVersion().getValue() == null
                ? 0 : viewModel.getDataVersion().getValue();
        viewModel.getDataVersion().observe(getViewLifecycleOwner(), version -> {
            // observe() 注册时会立刻同步重放当前版本。首帧数据由下面 hasData() 分支负责，
            // 这里跳过一次重放，避免同一份数据在同一帧里渲染两遍。
            int value = version == null ? 0 : version;
            if (value == lastAppliedDataVersion) return;
            lastAppliedDataVersion = value;
            // 空响应也代表服务端已确认没有库存；必须清掉旧列表和卡片，不能继续显示上一份数据。
            restoreFromViewModel();
        });

        viewModel.getErrorMessage().observe(getViewLifecycleOwner(), error -> {
            if (error != null && !error.isEmpty()) {
                Toast.makeText(requireContext(), "加载物资失败: " + error, Toast.LENGTH_SHORT).show();
                viewModel.clearError();
            }
        });

        beadViewModel.getErrorMessage().observe(getViewLifecycleOwner(), error -> {
            if (error != null && !error.isEmpty()) {
                beadViewModel.clearError();
            }
        });

        if (viewModel.hasData()) {
            restoreFromViewModel();
        } else {
            refreshInventoryData();
        }

        DataRefreshBus.subscribe(refreshListener);
    }

    @Override
    public void onDestroyView() {
        DataRefreshBus.unsubscribe(refreshListener);
        View root = getView();
        if (root != null && inventoryActionLayout != null && root.getViewTreeObserver().isAlive()) {
            root.getViewTreeObserver().removeOnGlobalLayoutListener(inventoryActionLayout);
        }
        inventoryActionLayout = null;
        // 视图销毁时适配器一起被清掉，下次重建必须完整重画一遍，不能沿用一个已经没画在屏幕上的指纹。
        lastRenderedSignature = null;
        if (inventoryAccessibility != null && explorationListener != null) {
            inventoryAccessibility.removeTouchExplorationStateChangeListener(explorationListener);
        }
        if (rvInventoryList != null) {
            rvInventoryList.stopScroll();
            rvInventoryList.setAdapter(null);
            rvInventoryList.setLayoutManager(null);
        }
        super.onDestroyView();
    }

    private void keepInventoryActionAboveNavigation(View root) {
        // Extended FABs need the same safe space as the page's original round action.
        int[] position = new int[2];
        inventoryActionLayout = () -> {
            if (!isAdded() || !root.isShown()) return;
            View navigation = requireActivity().findViewById(R.id.bottom_nav);
            float offset = 0f;
            if (navigation != null && navigation.isShown() && navigation.getHeight() > 0) {
                navigation.getLocationOnScreen(position);
                int safeBottom = position[1];
                root.getLocationOnScreen(position);
                offset = Math.max(0, position[1] + root.getHeight() - safeBottom);
            }
            fabAddInventory.setTranslationY(-offset);
        };
        root.getViewTreeObserver().addOnGlobalLayoutListener(inventoryActionLayout);
    }

    private void restoreFromViewModel() {
        inventoryList.clear();
        lowStockList.clear();
        recentActivityList.clear();
        for (InventoryViewModel.InventoryItem vi : viewModel.getInventoryList()) {
            InventoryItem converted = convertItem(vi);
            ensureDynamicCategory(converted.category);
            inventoryList.add(converted);
        }
        for (InventoryViewModel.InventoryItem vi : viewModel.getLowStockList()) {
            lowStockList.add(convertItem(vi));
        }
        for (InventoryViewModel.InventoryItem vi : viewModel.getRecentActivityList()) {
            recentActivityList.add(convertItem(vi));
        }
        isLoggedIn = UserInfoManager.isUserLoggedIn(requireContext());
        updateLoginStateUI();
        if (viewModel.getCachedRelationshipId() != null) {
            UserInfoManager.saveRelationshipId(requireContext(), viewModel.getCachedRelationshipId());
        }
        updateSummary();

        String signature = InventoryRenderSignature.of(viewModel.getInventoryList(), currentDayKey());
        if (signature.equals(lastRenderedSignature)) {
            // 服务端这次返回的内容与上一帧逐字段相同（返回物资 tab 会主动刷新一次，
            // 轮询每 30s 也会刷新）：清单不用重画，省掉 13 行卡片的重新 measure 和布局。
            // inventoryList 已经换成新对象，而适配器持有的 filteredInventoryList、最近动态
            // 都是同一份列表实例，内容同样一致，不必重复通知。
            return;
        }
        lastRenderedSignature = signature;
        recentActivityAdapter.updateData(recentActivityList);
        applyFilters();
    }

    /** 卡片上的到期文案按当天日期计算，跨天后即使数据没变也要重画一次。 */
    private String currentDayKey() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(new Date());
    }

    private InventoryItem convertItem(InventoryViewModel.InventoryItem vi) {
        InventoryItem item = new InventoryItem();
        item.id = vi.id;
        item.userId = vi.userId;
        item.relationshipId = vi.relationshipId;
        item.name = vi.name;
        item.category = vi.category;
        item.imageUrl = vi.imageUrl;
        item.quantity = vi.quantity;
        item.unit = vi.unit;
        item.threshold = vi.threshold;
        item.createdAt = vi.createdAt;
        item.updatedAt = vi.updatedAt;
        item.lastConsumedAt = vi.lastConsumedAt;
        item.expirationMode = vi.expirationMode;
        item.expirationDate = vi.expirationDate;
        item.productionDate = vi.productionDate;
        item.shelfLifeDays = vi.shelfLifeDays;
        item.note = vi.note;
        item.aiImagePrompt = vi.aiImagePrompt;
        item.isLowStock = vi.isLowStock;
        item.isExpiring = vi.isExpiring;
        item.isExpired = vi.isExpired;
        item.lastActionLabel = vi.lastActionLabel;
        return item;
    }

    private void initViews(View view) {
        etSearch = view.findViewById(R.id.et_search);
        llCategoryTags = view.findViewById(R.id.ll_category_tags);
        llQuickFilters = view.findViewById(R.id.ll_quick_filters);
        flexActiveFilters = view.findViewById(R.id.flex_active_filters);
        rvRecentActivity = view.findViewById(R.id.rv_recent_activity);
        rvInventoryList = view.findViewById(R.id.rv_inventory_list);
        llEmptyState = view.findViewById(R.id.ll_empty_state);
        layoutLoginPrompt = view.findViewById(R.id.layout_login_prompt);
        layoutContent = view.findViewById(R.id.layout_content);
        layoutRecentActivitySection = view.findViewById(R.id.layout_recent_activity_section);
        layoutInventorySection = view.findViewById(R.id.layout_inventory_section);
        btnLoginPrompt = view.findViewById(R.id.btn_login_prompt);
        btnRecentActivity = view.findViewById(R.id.btn_recent_activity);
        tvInventoryListTitle = view.findViewById(R.id.tv_inventory_list_title);
        tvInventoryResultCount = view.findViewById(R.id.tv_inventory_result_count);
        tvInventoryEmptyTitle = view.findViewById(R.id.tv_inventory_empty_title);
        tvInventoryEmptyDescription = view.findViewById(R.id.tv_inventory_empty_description);
        cardTotal = view.findViewById(R.id.card_total);
        tvTotalCount = view.findViewById(R.id.tv_total_count);
        cardLowStock = view.findViewById(R.id.card_low_stock);
        tvLowStockCount = view.findViewById(R.id.tv_low_stock_count);
        cardExpiration = view.findViewById(R.id.card_expiration);
        tvExpirationCount = view.findViewById(R.id.tv_expiration_count);
        btnBeadEntry = view.findViewById(R.id.btn_bead_entry);
        fabAddInventory = view.findViewById(R.id.fab_add_inventory);
        fabRefreshInventory = view.findViewById(R.id.fab_refresh_inventory);
    }

    private void setupRecyclerViews() {
        inventoryAccessibility = (AccessibilityManager) requireContext().getSystemService(Context.ACCESSIBILITY_SERVICE);
        configureInventoryLayout(inventoryAccessibility != null && inventoryAccessibility.isTouchExplorationEnabled());
        explorationListener = this::configureInventoryLayout;
        if (inventoryAccessibility != null) inventoryAccessibility.addTouchExplorationStateChangeListener(explorationListener);
        rvInventoryList.setItemAnimator(null);
        rvRecentActivity.setLayoutManager(new LinearLayoutManager(requireContext()));
        inventoryAdapter = new InventoryAdapter(requireContext(), filteredInventoryList, this);
        recentActivityAdapter = new RecentActivityAdapter(requireContext(), recentActivityList);
        recentActivityAdapter.setOnItemClickListener(this::showInventoryDialog);
        rvInventoryList.setAdapter(inventoryAdapter);
        rvRecentActivity.setAdapter(recentActivityAdapter);
    }

    private void configureInventoryLayout(boolean accessibleList) {
        if (!isAdded() || rvInventoryList == null) return;
        int position = RecyclerView.NO_POSITION;
        RecyclerView.LayoutManager previous = rvInventoryList.getLayoutManager();
        if (previous instanceof InventoryDeckLayoutManager) {
            InventoryDeckLayoutManager deck = (InventoryDeckLayoutManager) previous;
            position = Math.max(0, deck.getFocusedRow()) * deck.getSpanCount();
        } else if (previous != null && previous.getChildCount() > 0) {
            position = previous.getPosition(previous.getChildAt(0));
        }
        rvInventoryList.stopScroll();
        if (accessibleList) {
            rvInventoryList.setLayoutManager(new LinearLayoutManager(requireContext()));
        } else {
            InventoryDeckLayoutManager deck = new InventoryDeckLayoutManager(requireContext(), 1);
            rvInventoryList.setLayoutManager(deck);
            deck.attachToRecyclerView(rvInventoryList);
        }
        if (position >= 0) rvInventoryList.scrollToPosition(position);
    }

    private void setupFilters() {
        buildCategoryTags();
        buildQuickFilters();

        etSearch.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                applyFilters();
            }
        });
    }

    private List<String> getFilterCategories() {
        LinkedHashSet<String> all = new LinkedHashSet<>();
        all.add("全部");
        for (String category : defaultCategories) all.add(category);
        all.addAll(dynamicCategories);
        for (InventoryItem item : inventoryList) {
            if (item.category != null && !item.category.trim().isEmpty()) {
                all.add(item.category.trim());
            }
        }
        return new ArrayList<>(all);
    }

    private List<String> getDialogCategories() {
        LinkedHashSet<String> all = new LinkedHashSet<>();
        for (String category : defaultCategories) all.add(category);
        all.addAll(dynamicCategories);
        for (InventoryItem item : inventoryList) {
            if (item.category != null && !item.category.trim().isEmpty()) {
                all.add(item.category.trim());
            }
        }
        all.add("+ 自定义分类");
        return new ArrayList<>(all);
    }

    private void ensureDynamicCategory(String category) {
        if (category == null) return;
        String trimmed = category.trim();
        if (trimmed.isEmpty()) return;
        if (!dynamicCategories.contains(trimmed)) {
            dynamicCategories.add(trimmed);
        }
    }

    private void buildCategoryTags() {
        llCategoryTags.removeAllViews();
        for (String cat : getFilterCategories()) {
            boolean selected = "全部".equals(cat) ? activeCategories.isEmpty() : activeCategories.contains(cat);
            TextView tag = createCategoryTag(cat, selected);
            tag.setOnClickListener(v -> toggleCategoryFilter(cat));
            llCategoryTags.addView(tag);
        }
    }

    private void buildQuickFilters() {
        llQuickFilters.removeAllViews();
        llQuickFilters.addView(createQuickFilterTag("告急", filterLowStock, () -> {
            filterLowStock = !filterLowStock;
            showRecentActivity = false;
            applyFilters();
        }));
        llQuickFilters.addView(createQuickFilterTag("临期", filterExpiring, () -> {
            boolean next = !filterExpiring;
            filterExpiring = next;
            showRecentActivity = false;
            if (next) {
                filterExpired = false;
                expirationFilterMode = ExpirationFilterMode.EXPIRING;
            } else if (!filterExpired) {
                expirationFilterMode = ExpirationFilterMode.ALL;
            }
            applyFilters();
        }));
        llQuickFilters.addView(createQuickFilterTag("过期", filterExpired, () -> {
            boolean next = !filterExpired;
            filterExpired = next;
            showRecentActivity = false;
            if (next) {
                filterExpiring = false;
                expirationFilterMode = ExpirationFilterMode.EXPIRED;
            } else if (!filterExpiring) {
                expirationFilterMode = ExpirationFilterMode.ALL;
            }
            applyFilters();
        }));
    }

    private List<String> getDialogUnits(@Nullable String existingUnit) {
        LinkedHashSet<String> all = new LinkedHashSet<>(Arrays.asList(defaultUnits));
        for (InventoryItem item : inventoryList) {
            if (item.unit != null && !item.unit.trim().isEmpty()) {
                all.add(item.unit.trim());
            }
        }
        if (existingUnit != null && !existingUnit.trim().isEmpty()) {
            all.add(existingUnit.trim());
        }
        List<String> result = new ArrayList<>(all);
        result.add(CUSTOM_UNIT_OPTION);
        return result;
    }

    private TextView createCategoryTag(String text, boolean active) {
        return createFilterTag(text, active, 14);
    }

    private TextView createFilterTag(String text, boolean active, int textSizeSp) {
        TextView tag = new TextView(requireContext());
        tag.setText(text);
        tag.setTextSize(textSizeSp);
        tag.setGravity(Gravity.CENTER);
        tag.setMinWidth(dp(48));
        tag.setSelected(active);
        tag.setContentDescription(text + (active ? "，已选中" : "，未选中"));
        int visibleInset = textSizeSp >= 14 ? 4 : 9;
        android.graphics.Paint.FontMetricsInt metrics = tag.getPaint().getFontMetricsInt();
        int rowHeight = Math.max(dp(textSizeSp >= 14 ? 36 : 42),
                metrics.descent - metrics.ascent + dp(2 * visibleInset + 2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, rowHeight);
        lp.setMargins(0, 0, dp(4), 0);
        tag.setLayoutParams(lp);

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        if (active) {
            bg.setColor(Color.parseColor("#181C19"));
            tag.setTextColor(Color.WHITE);
        } else {
            bg.setColor(Color.WHITE);
            bg.setStroke(dp(1), Color.parseColor("#DDDAD1"));
            tag.setTextColor(Color.parseColor("#4D544F"));
        }
        // Keep the visible chip separate from its larger touch area.
        tag.setBackground(new InsetDrawable(bg, 0, dp(visibleInset), 0, dp(visibleInset)));
        tag.setPadding(dp(14), 0, dp(14), 0);
        return tag;
    }

    private TextView createQuickFilterTag(String text, boolean active, Runnable onClick) {
        TextView tag = createFilterTag(text, active, 12);
        boolean warning = "告急".equals(text);
        boolean expiring = "临期".equals(text);
        int foreground = Color.parseColor(warning ? "#D44A4A" : expiring ? "#B87A18" : "#697380");
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(14));
        background.setColor(Color.parseColor(warning ? (active ? "#FFE1E1" : "#FFF0F0")
                : expiring ? (active ? "#FFE8BB" : "#FFF5E4") : (active ? "#DDE3E8" : "#F1F2F4")));
        if (active) background.setStroke(dp(1), foreground);
        tag.setTextColor(foreground);
        tag.setBackground(new InsetDrawable(background, 0, dp(9), 0, dp(9)));
        tag.setOnClickListener(v -> onClick.run());
        return tag;
    }

    private void toggleCategoryFilter(String category) {
        showRecentActivity = false;
        if ("全部".equals(category)) {
            activeCategories.clear();
        } else {
            if (activeCategories.contains(category)) {
                activeCategories.remove(category);
            } else {
                activeCategories.add(category);
            }
        }
        applyFilters();
    }

    private void setupSummaryCards() {
        cardTotal.setOnClickListener(v -> {
            showRecentActivity = false;
            activeCategories.clear();
            filterLowStock = false;
            filterExpiring = false;
            filterExpired = false;
            expirationFilterMode = ExpirationFilterMode.ALL;
            // setText invokes the search watcher synchronously; update once either way.
            if (etSearch.length() > 0) {
                etSearch.setText("");
            } else {
                applyFilters();
            }
        });
        cardLowStock.setOnClickListener(v -> {
            showRecentActivity = false;
            filterLowStock = !filterLowStock;
            applyFilters();
        });

        cardExpiration.setOnClickListener(v -> {
            showRecentActivity = false;
            if (!filterExpiring && !filterExpired) {
                filterExpiring = true;
                expirationFilterMode = ExpirationFilterMode.EXPIRING;
            } else if (filterExpiring) {
                filterExpiring = false;
                filterExpired = true;
                expirationFilterMode = ExpirationFilterMode.EXPIRED;
            } else {
                filterExpired = false;
                expirationFilterMode = ExpirationFilterMode.ALL;
            }
            applyFilters();
        });
    }

    private void updateCardHighlight() {
        boolean totalSelected = !showRecentActivity && activeCategories.isEmpty()
                && !filterLowStock && !filterExpiring && !filterExpired
                && (etSearch.getText() == null || etSearch.getText().toString().trim().isEmpty());
        tintSummaryCard(cardTotal, totalSelected);
        tintSummaryCard(cardLowStock, filterLowStock && !showRecentActivity);
        tintSummaryCard(cardExpiration, expirationFilterMode != ExpirationFilterMode.ALL && !showRecentActivity);

        cardTotal.setContentDescription("全部物资，" + inventoryList.size() + " 项" + (totalSelected ? "，已选中" : ""));
        cardLowStock.setContentDescription("告急物资，" + lowStockList.size() + " 项" + (filterLowStock && !showRecentActivity ? "，已选中" : ""));
        String expirationSelection = !showRecentActivity && expirationFilterMode == ExpirationFilterMode.EXPIRING ? "，当前查看临期"
                : !showRecentActivity && expirationFilterMode == ExpirationFilterMode.EXPIRED ? "，当前查看过期" : "";
        cardExpiration.setContentDescription("临期或过期物资，" + getExpirationAlertCount() + " 项" + expirationSelection);
    }

    private void tintSummaryCard(View card, boolean selected) {
        card.setSelected(selected);
        card.setBackgroundTintList(card == cardTotal ? null
                : ColorStateList.valueOf(Color.parseColor(selected ? "#EAF7ED" : "#FFFFFF")));
    }

    private void updateRecentActivityButton() {
        btnRecentActivity.setSelected(showRecentActivity);
        btnRecentActivity.setBackgroundTintList(ColorStateList.valueOf(
                Color.parseColor(showRecentActivity ? "#E5F5E9" : "#EEF1EF")));
        btnRecentActivity.setTextColor(Color.parseColor(showRecentActivity ? "#246B40" : "#59645D"));
        btnRecentActivity.setContentDescription(showRecentActivity ? "最近动态，已选中，点击返回物资清单" : "查看最近动态");
    }


    private void setupActions() {
        fabAddInventory.setOnClickListener(v -> {
            if (!isLoggedIn) {
                openLoginPage();
                return;
            }
            showInventoryDialog(null);
        });
        fabRefreshInventory.setOnClickListener(v -> refreshInventoryData());
        btnRecentActivity.setOnClickListener(v -> {
            showRecentActivity = !showRecentActivity;
            applyFilters();
        });

        btnBeadEntry.setOnClickListener(v -> {
            if (getActivity() instanceof com.example.couplecredit.activity.MainActivity) {
                ((com.example.couplecredit.activity.MainActivity) getActivity()).navigateToBeads();
            } else if (!isLoggedIn) {
                openLoginPage();
            }
        });

        btnLoginPrompt.setOnClickListener(v -> openLoginPage());
    }

    public void refreshInventoryData() {
        if (!isAdded()) {
            return;
        }

        isLoggedIn = UserInfoManager.isUserLoggedIn(requireContext());
        updateLoginStateUI();
        if (!isLoggedIn) {
            clearInventoryData();
            updateSummary();
            applyFilters();
            return;
        }

        if (viewModel != null) {
            viewModel.loadData();
        }
    }

    private void bindInventoryData(AuthApiModels.InventoryListResponse response) {
        clearInventoryData();
        // 缓存关系状态到本地
        if (response != null && response.data != null && response.data.relationshipId != null) {
            UserInfoManager.saveRelationshipId(requireContext(), response.data.relationshipId);
        }
        if (response != null && response.data != null && response.data.items != null) {
            com.example.couplecredit.utils.SmartReminderScheduler.syncInventory(requireContext(), response.data.items);
            for (AuthApiModels.InventoryItemData itemData : response.data.items) {
                InventoryItem item = fromApiItem(itemData);
                ensureDynamicCategory(item.category);
                inventoryList.add(item);
                if (item.isLowStock()) {
                    lowStockList.add(item);
                }
                recentActivityList.add(item);
            }
        }

        if (recentActivityList.size() > 8) {
            recentActivityList.subList(8, recentActivityList.size()).clear();
        }

        updateSummary();
        recentActivityAdapter.updateData(recentActivityList);
        applyFilters();
    }

    private void updateLoginStateUI() {
        layoutLoginPrompt.setVisibility(isLoggedIn ? View.GONE : View.VISIBLE);
        layoutContent.setVisibility(isLoggedIn ? View.VISIBLE : View.GONE);
        fabAddInventory.setEnabled(isLoggedIn);
        fabAddInventory.setAlpha(isLoggedIn ? 1f : 0.5f);
        etSearch.setEnabled(isLoggedIn);
    }

    private void updateSummary() {
        tvTotalCount.setText(String.valueOf(inventoryList.size()));
        tvLowStockCount.setText(String.valueOf(lowStockList.size()));
        tvExpirationCount.setText(String.valueOf(getExpirationAlertCount()));

    }

    private int getExpirationAlertCount() {
        int count = 0;
        for (InventoryItem item : inventoryList) {
            if (item.isExpired || item.isExpiring) {
                count++;
            }
        }
        return count;
    }

    private void applyFilters() {
        List<Integer> previousIds = new ArrayList<>();
        for (InventoryItem item : filteredInventoryList) previousIds.add(item.id);
        filteredInventoryList.clear();
        String keyword = etSearch.getText() == null ? "" : etSearch.getText().toString().trim().toLowerCase(Locale.getDefault());

        for (InventoryItem item : inventoryList) {
            boolean matchKeyword = TextUtils.isEmpty(keyword)
                    || (item.name != null && item.name.toLowerCase(Locale.getDefault()).contains(keyword))
                    || (item.note != null && item.note.toLowerCase(Locale.getDefault()).contains(keyword));
            if (!matchKeyword) continue;

            boolean matchCategory = activeCategories.isEmpty()
                    || activeCategories.contains(item.category);
            if (!matchCategory) continue;

            if (filterLowStock && !item.isLowStock()) continue;
            if (filterExpiring && !item.isExpiring) continue;
            if (filterExpired && !item.isExpired) continue;

            filteredInventoryList.add(item);
        }

        inventoryAdapter.updateData(filteredInventoryList);
        List<Integer> currentIds = new ArrayList<>();
        for (InventoryItem item : filteredInventoryList) currentIds.add(item.id);
        if (!previousIds.equals(currentIds)) {
            // scrollToPosition 一定会 requestLayout；已经停在整个 roller 的第一行时归位位移为 0，
            // 只会白白再触发一次整屏 13 行布局。
            RecyclerView.LayoutManager manager = rvInventoryList.getLayoutManager();
            boolean alreadyAtFirstRow = manager instanceof InventoryDeckLayoutManager
                    && !InventoryDeckGeometry.needsScrollReset(
                    ((InventoryDeckLayoutManager) manager).getScrollRowOffset());
            if (!alreadyAtFirstRow) {
                rvInventoryList.stopScroll();
                rvInventoryList.scrollToPosition(0);
            }
        }
        layoutRecentActivitySection.setVisibility(showRecentActivity ? View.VISIBLE : View.GONE);
        layoutInventorySection.setVisibility(showRecentActivity ? View.GONE : View.VISIBLE);
        tvInventoryListTitle.setText(showRecentActivity ? "最近动态" : "物资清单");
        tvInventoryResultCount.setText(showRecentActivity
                ? recentActivityList.size() + " 条动态" : filteredInventoryList.size() + " 项物资");
        boolean hasInventoryFilters = !TextUtils.isEmpty(keyword) || !activeCategories.isEmpty()
                || filterLowStock || filterExpiring || filterExpired;
        if (showRecentActivity) {
            tvInventoryEmptyTitle.setText("暂无最近动态");
            tvInventoryEmptyDescription.setText("有新的物资变动后会显示在这里");
        } else if (inventoryList.isEmpty() && !hasInventoryFilters) {
            tvInventoryEmptyTitle.setText("还没有物资记录");
            tvInventoryEmptyDescription.setText("点击右下角按钮添加第一个物资");
        } else {
            tvInventoryEmptyTitle.setText("没有匹配的物资");
            tvInventoryEmptyDescription.setText("试试调整搜索或筛选条件");
        }
        boolean isCurrentListEmpty = showRecentActivity ? recentActivityList.isEmpty() : filteredInventoryList.isEmpty();
        llEmptyState.setVisibility(isCurrentListEmpty && isLoggedIn ? View.VISIBLE : View.GONE);
        rvInventoryList.setVisibility(filteredInventoryList.isEmpty() ? View.GONE : View.VISIBLE);
        rvRecentActivity.setVisibility(recentActivityList.isEmpty() ? View.GONE : View.VISIBLE);
        buildCategoryTags();
        buildQuickFilters();
        updateCardHighlight();
        updateRecentActivityButton();
        rebuildActiveFilterTags();
    }


    private void rebuildActiveFilterTags() {
        flexActiveFilters.removeAllViews();

        for (String cat : activeCategories) {
            flexActiveFilters.addView(createActiveFilterTag("分类: " + cat, () -> {
                activeCategories.remove(cat);
                applyFilters();
            }));
        }

        if (filterLowStock) {
            flexActiveFilters.addView(createActiveFilterTag("告急物资", () -> {
                filterLowStock = false;
                applyFilters();
            }));
        }

        if (filterExpiring) {
            flexActiveFilters.addView(createActiveFilterTag("即将到期", () -> {
                filterExpiring = false;
                expirationFilterMode = filterExpired ? ExpirationFilterMode.EXPIRED : ExpirationFilterMode.ALL;
                applyFilters();
            }));
        }

        if (filterExpired) {
            flexActiveFilters.addView(createActiveFilterTag("已过期", () -> {
                filterExpired = false;
                expirationFilterMode = filterExpiring ? ExpirationFilterMode.EXPIRING : ExpirationFilterMode.ALL;
                applyFilters();
            }));
        }

        if (showRecentActivity) {
            flexActiveFilters.addView(createActiveFilterTag("最近动态", () -> {
                showRecentActivity = false;
                applyFilters();
            }));
        }

        flexActiveFilters.setVisibility(flexActiveFilters.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    private LinearLayout createActiveFilterTag(String text, Runnable onRemove) {
        LinearLayout container = new LinearLayout(requireContext());
        container.setOrientation(LinearLayout.HORIZONTAL);
        container.setGravity(Gravity.CENTER_VERTICAL);
        container.setMinimumWidth(dp(48));
        container.setMinimumHeight(dp(48));

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(Color.parseColor("#E8F5E9"));
        container.setBackground(new InsetDrawable(bg, 0, dp(8), 0, dp(8)));
        container.setPadding(dp(10), 0, dp(10), 0);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(6), 0);
        container.setLayoutParams(lp);

        TextView label = new TextView(requireContext());
        label.setText(text);
        label.setTextSize(12);
        label.setTextColor(ContextCompat.getColor(requireContext(), R.color.primary_color));
        container.addView(label);

        TextView close = new TextView(requireContext());
        close.setText(" x");
        close.setTextSize(13);
        close.setTextColor(ContextCompat.getColor(requireContext(), R.color.primary_color));
        close.setPadding(dp(4), 0, 0, 0);
        container.addView(close);

        container.setContentDescription("移除筛选：" + text);
        container.setOnClickListener(v -> onRemove.run());
        return container;
    }

    private void showInventoryDialog(@Nullable InventoryItem existingItem) {
        AlertDialog.Builder builder = new AlertDialog.Builder(requireContext(), R.style.CustomDialogStyle);
        View dialogView = LayoutInflater.from(getContext()).inflate(R.layout.dialog_add_inventory, null);
        builder.setView(dialogView);
        AlertDialog dialog = builder.create();
        currentDialog = dialog;

        TextView tvDialogTitle = dialogView.findViewById(R.id.tv_dialog_title);
        EditText etName = dialogView.findViewById(R.id.et_inventory_name);
        Spinner spinnerCategoryDialog = dialogView.findViewById(R.id.spinner_add_category);
        EditText etQuantity = dialogView.findViewById(R.id.et_quantity);
        Spinner spinnerUnit = dialogView.findViewById(R.id.spinner_unit);
        EditText etThreshold = dialogView.findViewById(R.id.et_threshold);
        EditText etNote = dialogView.findViewById(R.id.et_note);
        EditText etAiPrompt = dialogView.findViewById(R.id.et_ai_prompt);
        ImageView ivAddImage = dialogView.findViewById(R.id.iv_add_image);
        View flAddImage = dialogView.findViewById(R.id.fl_add_image);
        TextView tvSelectImage = dialogView.findViewById(R.id.tv_select_image);
        TextView tvAiGenerate = dialogView.findViewById(R.id.tv_ai_generate);
        View btnAiGenerate = dialogView.findViewById(R.id.btn_ai_generate);
        ProgressBar pbAiGenerating = dialogView.findViewById(R.id.pb_ai_generating);
        View layoutImageLoading = dialogView.findViewById(R.id.layout_image_loading);
        TextView btnPickExpirationDate = dialogView.findViewById(R.id.btn_pick_expiration_date);
        TextView btnToggleAdvancedShelfLife = dialogView.findViewById(R.id.btn_toggle_advanced_shelf_life);
        LinearLayout layoutAdvancedShelfLife = dialogView.findViewById(R.id.layout_advanced_shelf_life);
        TextView btnPickProductionDate = dialogView.findViewById(R.id.btn_pick_production_date);
        EditText etShelfLifeDays = dialogView.findViewById(R.id.et_shelf_life_days);
        TextView tvDerivedExpirationPreview = dialogView.findViewById(R.id.tv_derived_expiration_preview);
        TextView btnSubmit = dialogView.findViewById(R.id.btn_add_inventory);

        final boolean[] useAdvancedShelfLife = {existingItem != null && "calc".equals(existingItem.expirationMode)};
        final String[] selectedExpirationDate = {normalizeDateOnly(existingItem != null ? existingItem.expirationDate : null)};
        final String[] selectedProductionDate = {normalizeDateOnly(existingItem != null ? existingItem.productionDate : null)};
        final String[] simpleExpirationDraft = {selectedExpirationDate[0]};
        final String[] advancedProductionDraft = {selectedProductionDate[0]};
        final Integer[] advancedShelfLifeDraft = {existingItem != null ? existingItem.shelfLifeDays : null};

        updateDateButtonText(btnPickExpirationDate, selectedExpirationDate[0], "选择到期日期（必填）");
        updateDateButtonText(btnPickProductionDate, selectedProductionDate[0], "选择生产日期");
        if (advancedShelfLifeDraft[0] != null) {
            etShelfLifeDays.setText(String.valueOf(advancedShelfLifeDraft[0]));
        }
        updateAdvancedShelfLifeState(btnToggleAdvancedShelfLife, layoutAdvancedShelfLife, useAdvancedShelfLife[0]);
        updateDerivedExpirationPreview(tvDerivedExpirationPreview, selectedProductionDate[0], parseShelfLifeDays(etShelfLifeDays.getText().toString()));

        List<String> unitOptions = getDialogUnits(existingItem != null ? existingItem.unit : null);
        ArrayAdapter<String> unitAdapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_item, unitOptions);
        unitAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerUnit.setAdapter(unitAdapter);

        List<String> dialogCategories = getDialogCategories();
        ArrayAdapter<String> categoryAdapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_item, dialogCategories);
        categoryAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerCategoryDialog.setAdapter(categoryAdapter);

        spinnerCategoryDialog.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                String selected = String.valueOf(parent.getItemAtPosition(position));
                if (!"+ 自定义分类".equals(selected)) return;

                EditText input = new EditText(requireContext());
                input.setHint("输入分类名称");
                input.setSingleLine(true);
                AlertDialog customCatDialog = new AlertDialog.Builder(requireContext(), R.style.CustomDialogStyle)
                        .setTitle("自定义分类")
                        .setView(input)
                        .setPositiveButton("确定", (d, w) -> {
                            String custom = input.getText().toString().trim();
                            if (custom.isEmpty()) {
                                Toast.makeText(requireContext(), "分类名称不能为空", Toast.LENGTH_SHORT).show();
                                spinnerCategoryDialog.setSelection(0);
                                return;
                            }
                            ensureDynamicCategory(custom);
                            List<String> updated = getDialogCategories();
                            ArrayAdapter<String> updatedAdapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_item, updated);
                            updatedAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                            spinnerCategoryDialog.setAdapter(updatedAdapter);
                            int idx = updated.indexOf(custom);
                            spinnerCategoryDialog.setSelection(Math.max(idx, 0));
                            buildCategoryTags();
                        })
                        .setNegativeButton("取消", (d, w) -> spinnerCategoryDialog.setSelection(0))
                        .create();
                DialogHelper.showLiquid(customCatDialog);
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        final int[] lastUnitSelection = {0};
        spinnerUnit.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                String selected = String.valueOf(parent.getItemAtPosition(position));
                if (!CUSTOM_UNIT_OPTION.equals(selected)) {
                    lastUnitSelection[0] = position;
                    return;
                }

                EditText input = new EditText(requireContext());
                input.setHint("输入单位名称");
                input.setSingleLine(true);
                AlertDialog customUnitDialog = new AlertDialog.Builder(requireContext(), R.style.CustomDialogStyle)
                        .setTitle("自定义单位")
                        .setView(input)
                        .setPositiveButton("确定", (d, w) -> {
                            String custom = input.getText().toString().trim();
                            if (custom.isEmpty()) {
                                Toast.makeText(requireContext(), "单位名称不能为空", Toast.LENGTH_SHORT).show();
                                spinnerUnit.setSelection(lastUnitSelection[0]);
                                return;
                            }
                            List<String> updatedUnits = getDialogUnits(custom);
                            ArrayAdapter<String> updatedUnitAdapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_item, updatedUnits);
                            updatedUnitAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                            spinnerUnit.setAdapter(updatedUnitAdapter);
                            int idx = updatedUnits.indexOf(custom);
                            spinnerUnit.setSelection(Math.max(idx, 0));
                        })
                        .setNegativeButton("取消", (d, w) -> spinnerUnit.setSelection(lastUnitSelection[0]))
                        .create();
                DialogHelper.showLiquid(customUnitDialog);
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        View.OnClickListener imageClickListener = v -> {
            pendingImageView = ivAddImage;
            showImageSourcePicker();
        };
        flAddImage.setOnClickListener(imageClickListener);
        tvSelectImage.setOnClickListener(imageClickListener);

        btnAiGenerate.setOnClickListener(v -> {
            etAiPrompt.setVisibility(View.VISIBLE);
            String promptText = etAiPrompt.getText().toString().trim();
            String itemName = etName.getText().toString().trim();
            String itemCategory = spinnerCategoryDialog.getSelectedItem() != null ? spinnerCategoryDialog.getSelectedItem().toString() : "";

            if (promptText.isEmpty() && itemName.isEmpty()) {
                Toast.makeText(requireContext(), "请先输入物品名称或提示词", Toast.LENGTH_SHORT).show();
                return;
            }

            btnAiGenerate.setEnabled(false);
            pbAiGenerating.setVisibility(View.VISIBLE);
            tvAiGenerate.setText("生成中...");
            tvAiGenerate.setTextColor(Color.parseColor("#999999"));
            layoutImageLoading.setVisibility(View.VISIBLE);
            flAddImage.setClickable(false);
            tvSelectImage.setEnabled(false);

            AuthApiClient.generateInventoryImage(requireContext(), promptText, itemCategory, itemName,
                    new AuthApiClient.GenerateImageCallback() {
                        @Override
                        public void onSuccess(String imageUrl) {
                            if (!isAdded()) return;
                            requireActivity().runOnUiThread(() -> {
                                if (!isAdded() || !dialog.isShowing()) return;
                                resetAiGenerateUi(btnAiGenerate, pbAiGenerating, tvAiGenerate, layoutImageLoading, flAddImage, tvSelectImage);
                                pendingImageUrl = imageUrl;
                                imageChanged = true;
                                if (ivAddImage != null) {
                                    Glide.with(requireContext()).load(resolveImageUrl(imageUrl)).into(ivAddImage);
                                }
                                Toast.makeText(requireContext(), "AI 生图成功", Toast.LENGTH_SHORT).show();
                            });
                        }
                        @Override
                        public void onError(String message) {
                            if (!isAdded()) return;
                            requireActivity().runOnUiThread(() -> {
                                if (!isAdded() || !dialog.isShowing()) return;
                                resetAiGenerateUi(btnAiGenerate, pbAiGenerating, tvAiGenerate, layoutImageLoading, flAddImage, tvSelectImage);
                                Toast.makeText(requireContext(), "AI 生图失败: " + message, Toast.LENGTH_SHORT).show();
                            });
                        }
                    });
        });

        btnPickExpirationDate.setOnClickListener(v -> showDatePicker(selectedExpirationDate[0], date -> {
            selectedExpirationDate[0] = date;
            simpleExpirationDraft[0] = date;
            updateDateButtonText(btnPickExpirationDate, date, "选择到期日期（必填）");
        }));

        btnPickProductionDate.setOnClickListener(v -> showDatePicker(selectedProductionDate[0], date -> {
            selectedProductionDate[0] = date;
            advancedProductionDraft[0] = date;
            updateDateButtonText(btnPickProductionDate, date, "选择生产日期");
            updateDerivedExpirationPreview(tvDerivedExpirationPreview, date, parseShelfLifeDays(etShelfLifeDays.getText().toString()));
        }));

        btnToggleAdvancedShelfLife.setOnClickListener(v -> {
            useAdvancedShelfLife[0] = !useAdvancedShelfLife[0];
            if (useAdvancedShelfLife[0]) {
                simpleExpirationDraft[0] = selectedExpirationDate[0];
                selectedExpirationDate[0] = null;
                selectedProductionDate[0] = advancedProductionDraft[0];
                Integer draftDays = advancedShelfLifeDraft[0];
                etShelfLifeDays.setText(draftDays == null ? "" : String.valueOf(draftDays));
            } else {
                advancedProductionDraft[0] = selectedProductionDate[0];
                advancedShelfLifeDraft[0] = parseShelfLifeDays(etShelfLifeDays.getText().toString());
                selectedProductionDate[0] = null;
                selectedExpirationDate[0] = simpleExpirationDraft[0];
            }
            updateAdvancedShelfLifeState(btnToggleAdvancedShelfLife, layoutAdvancedShelfLife, useAdvancedShelfLife[0]);
            updateDateButtonText(btnPickExpirationDate, selectedExpirationDate[0], "选择到期日期（必填）");
            updateDateButtonText(btnPickProductionDate, selectedProductionDate[0], "选择生产日期");
            updateDerivedExpirationPreview(tvDerivedExpirationPreview, selectedProductionDate[0], parseShelfLifeDays(etShelfLifeDays.getText().toString()));
        });

        etShelfLifeDays.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                Integer parsedDays = parseShelfLifeDays(s == null ? null : s.toString());
                advancedShelfLifeDraft[0] = parsedDays;
                updateDerivedExpirationPreview(tvDerivedExpirationPreview, selectedProductionDate[0], parsedDays);
            }
        });

        pendingImageUrl = null;
        originalImageUrl = null;
        imageChanged = false;
        if (existingItem != null) {
            tvDialogTitle.setText("编辑物资");
            btnSubmit.setText("保存修改");
            etName.setText(existingItem.name);
            etQuantity.setText(trimDecimal(existingItem.quantity));
            etThreshold.setText(trimDecimal(existingItem.threshold));
            etNote.setText(existingItem.note == null ? "" : existingItem.note);
            etAiPrompt.setVisibility(existingItem.aiImagePrompt != null && !existingItem.aiImagePrompt.isEmpty() ? View.VISIBLE : View.GONE);
            etAiPrompt.setText(existingItem.aiImagePrompt == null ? "" : existingItem.aiImagePrompt);
            pendingImageUrl = existingItem.imageUrl;
            originalImageUrl = existingItem.imageUrl;
            if (existingItem.imageUrl != null && !existingItem.imageUrl.isEmpty()) {
                Glide.with(this).load(resolveImageUrl(existingItem.imageUrl)).placeholder(R.drawable.ic_inventory_placeholder).into(ivAddImage);
            }
            ensureDynamicCategory(existingItem.category);
            List<String> updatedDialogCategories = getDialogCategories();
            ArrayAdapter<String> updatedCategoryAdapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_item, updatedDialogCategories);
            updatedCategoryAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spinnerCategoryDialog.setAdapter(updatedCategoryAdapter);
            setSpinnerSelection(spinnerCategoryDialog, updatedDialogCategories, existingItem.category);
            setSpinnerSelection(spinnerUnit, unitOptions, existingItem.unit);
        } else {
            spinnerUnit.setSelection(0);
            tvDialogTitle.setText("新增物资");
            btnSubmit.setText("添加物资");
        }

        btnSubmit.setOnClickListener(v -> {
            String name = etName.getText().toString().trim();
            String category = spinnerCategoryDialog.getSelectedItem().toString();
            String quantityText = etQuantity.getText().toString().trim();
            String unit = spinnerUnit.getSelectedItem().toString();
            String thresholdText = etThreshold.getText().toString().trim();
            String note = etNote.getText().toString().trim();
            String aiPrompt = etAiPrompt.getText().toString().trim();
            Integer shelfLifeDays = parseShelfLifeDays(etShelfLifeDays.getText().toString());
            String expirationMode = useAdvancedShelfLife[0] ? "calc" : "date";
            String expirationDate = useAdvancedShelfLife[0] ? null : selectedExpirationDate[0];
            String productionDate = useAdvancedShelfLife[0] ? selectedProductionDate[0] : null;

            if (!isExpirationInputValid(useAdvancedShelfLife[0], expirationDate, productionDate, shelfLifeDays)) {
                Toast.makeText(getContext(), useAdvancedShelfLife[0] ? "生产日期和保质期天数需要同时填写" : "请选择到期日期", Toast.LENGTH_SHORT).show();
                return;
            }

            if (useAdvancedShelfLife[0] && calculateDerivedExpirationDate(productionDate, shelfLifeDays) == null) {
                Toast.makeText(getContext(), "保质期设置无效，请重新选择", Toast.LENGTH_SHORT).show();
                return;
            }

            if (TextUtils.isEmpty(name)) {
                Toast.makeText(getContext(), "请输入物资名称", Toast.LENGTH_SHORT).show();
                return;
            }
            if (TextUtils.isEmpty(quantityText)) {
                Toast.makeText(getContext(), "请输入数量", Toast.LENGTH_SHORT).show();
                return;
            }

            double quantity;
            double threshold = 1;
            try {
                quantity = Double.parseDouble(quantityText);
                if (!TextUtils.isEmpty(thresholdText)) {
                    threshold = Double.parseDouble(thresholdText);
                }
            } catch (NumberFormatException e) {
                Toast.makeText(getContext(), "数量格式不正确", Toast.LENGTH_SHORT).show();
                return;
            }

            if (quantity < 0 || threshold < 0) {
                Toast.makeText(getContext(), "数量和阈值不能为负数", Toast.LENGTH_SHORT).show();
                return;
            }

            if (imageChanged && pendingImageUrl != null) {
                btnSubmit.setEnabled(false);
                if (isRemoteImageReference(pendingImageUrl)) {
                    // AI 生成图已经是服务端可访问的 URL，直接随库存变更保存，避免把 HTTP URL 当本地 Uri 压缩。
                    btnSubmit.setText("保存中...");
                    saveInventoryItem(dialog, name, category, quantity, unit, threshold, expirationMode, expirationDate,
                            productionDate, shelfLifeDays, pendingImageUrl, note, aiPrompt, existingItem);
                } else {
                    btnSubmit.setText("上传图片中...");
                    uploadAndSave(dialog, name, category, quantity, unit, threshold, expirationMode, expirationDate,
                            productionDate, shelfLifeDays, note, aiPrompt, existingItem);
                }
            } else {
                String finalImageUrl = imageChanged ? null : pendingImageUrl;
                saveInventoryItem(dialog, name, category, quantity, unit, threshold, expirationMode, expirationDate,
                        productionDate, shelfLifeDays, finalImageUrl, note, aiPrompt, existingItem);
            }
        });

        DialogHelper.showWide(dialog, requireContext());
    }

    private void uploadAndSave(AlertDialog dialog, String name, String category, double quantity,
                               String unit, double threshold, String expirationMode, String expirationDate,
                               String productionDate, Integer shelfLifeDays, String note, String aiPrompt,
                               @Nullable InventoryItem existingItem) {
        try {
            Context ctx = getContext();
            if (ctx == null) return;
            final Context appContext = ctx.getApplicationContext();
            Uri localUri = Uri.parse(pendingImageUrl);
            ImageCompressor.compressAsync(appContext, localUri, 1024, 80, compressedBytes -> {
                if (!isAdded()) return;
                InputStream compressed = compressedBytes != null ? new ByteArrayInputStream(compressedBytes) : null;
                if (compressed == null) {
                    Toast.makeText(appContext, "图片压缩失败", Toast.LENGTH_SHORT).show();
                    restoreSubmitButton(dialog, existingItem);
                    return;
                }
                String fileName = "inventory_" + System.currentTimeMillis() + ".jpg";

                AuthApiClient.uploadImage(appContext, compressed, fileName, new AuthApiClient.ImageUploadCallback() {
                    @Override
                    public void onSuccess(String serverImageUrl) {
                        if (!isAdded()) return;
                        saveInventoryItem(dialog, name, category, quantity, unit, threshold, expirationMode,
                                expirationDate, productionDate, shelfLifeDays, serverImageUrl, note, aiPrompt, existingItem);
                    }

                    @Override
                    public void onError(String error) {
                        if (!isAdded()) return;
                        Toast.makeText(appContext, "图片上传失败: " + error, Toast.LENGTH_SHORT).show();
                        restoreSubmitButton(dialog, existingItem);
                    }
                });
            });
        } catch (Exception e) {
            Toast.makeText(getContext(), "无法读取图片: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            restoreSubmitButton(dialog, existingItem);
        }
    }

    private void saveInventoryItem(AlertDialog dialog, String name, String category, double quantity,
                                   String unit, double threshold, String expirationMode, String expirationDate,
                                   String productionDate, Integer shelfLifeDays, String imageUrl, String note,
                                   String aiPrompt, @Nullable InventoryItem existingItem) {
        AuthApiClient.InventoryMutationCallback callback = new AuthApiClient.InventoryMutationCallback() {
            @Override
            public void onSuccess() {
                if (!isAdded()) return;
                requireActivity().runOnUiThread(() -> {
                    Toast.makeText(getContext(), existingItem == null ? "物资添加成功" : "物资更新成功", Toast.LENGTH_SHORT).show();
                    dialog.dismiss();
                    refreshInventoryData();
                });
            }

            @Override
            public void onError(String error) {
                if (!isAdded()) return;
                requireActivity().runOnUiThread(() -> {
                    Toast.makeText(getContext(), error, Toast.LENGTH_SHORT).show();
                    restoreSubmitButton(dialog, existingItem);
                });
            }
        };

        int userId = UserInfoManager.getCurrentUserId(requireContext());
        if (userId < 0) {
            Toast.makeText(getContext(), "用户未登录", Toast.LENGTH_SHORT).show();
            restoreSubmitButton(dialog, existingItem);
            return;
        }

        String normalizedExpirationMode = TextUtils.isEmpty(expirationMode) ? null : expirationMode;
        String normalizedExpirationDate = emptyToNull(expirationDate);
        String normalizedProductionDate = emptyToNull(productionDate);
        Integer normalizedShelfLifeDays = shelfLifeDays != null && shelfLifeDays > 0 ? shelfLifeDays : null;
        if ("date".equals(normalizedExpirationMode) && TextUtils.isEmpty(normalizedExpirationDate)) {
            normalizedExpirationMode = null;
        }
        if ("calc".equals(normalizedExpirationMode)
                && (TextUtils.isEmpty(normalizedProductionDate) || normalizedShelfLifeDays == null)) {
            normalizedExpirationMode = null;
            normalizedProductionDate = null;
            normalizedShelfLifeDays = null;
        }

        if (existingItem == null) {
            AuthApiModels.CreateInventoryRequest request = new AuthApiModels.CreateInventoryRequest(
                    userId,
                    name,
                    category,
                    quantity,
                    unit,
                    threshold,
                    normalizedExpirationMode,
                    normalizedExpirationDate,
                    normalizedProductionDate,
                    normalizedShelfLifeDays,
                    emptyToNull(imageUrl),
                    emptyToNull(note),
                    emptyToNull(aiPrompt)
            );
            AuthApiClient.createInventory(requireContext(), request, callback);
        } else {
            AuthApiModels.UpdateInventoryRequest request = new AuthApiModels.UpdateInventoryRequest(
                    userId,
                    name,
                    category,
                    quantity,
                    unit,
                    threshold,
                    normalizedExpirationMode,
                    normalizedExpirationDate,
                    normalizedProductionDate,
                    normalizedShelfLifeDays,
                    emptyToNullableString(imageUrl),
                    emptyToNullableString(note),
                    emptyToNullableString(aiPrompt)
            );
            AuthApiClient.updateInventory(requireContext(), existingItem.id, request, callback);
        }
    }

    private void restoreSubmitButton(AlertDialog dialog, @Nullable InventoryItem existingItem) {
        if (dialog != null) {
            TextView btnSubmit = dialog.findViewById(R.id.btn_add_inventory);
            if (btnSubmit != null) {
                btnSubmit.setEnabled(true);
                btnSubmit.setText(existingItem == null ? "添加物资" : "保存修改");
            }
        }
    }

    private void showLowStockDialog() {
        if (lowStockList.isEmpty()) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(getContext());
        builder.setTitle("告急物资列表");
        String[] items = new String[lowStockList.size()];
        for (int i = 0; i < lowStockList.size(); i++) {
            InventoryItem item = lowStockList.get(i);
            items[i] = item.name + " · 当前 " + trimDecimal(item.quantity) + " " + item.unit + " · 阈值 " + trimDecimal(item.threshold);
        }
        builder.setItems(items, (dialog, which) -> showReplenishDialog(lowStockList.get(which)));
        builder.setPositiveButton("关闭", null);
        DialogHelper.showLiquid(builder.create(), DialogHelper.RIPPLE_AMBER);
    }

    public void showConsumeDialog(InventoryItem item) {
        AlertDialog.Builder builder = new AlertDialog.Builder(requireContext(), R.style.CustomDialogStyle);
        View dialogView = LayoutInflater.from(getContext()).inflate(R.layout.dialog_amount_input, null);
        builder.setView(dialogView);
        AlertDialog dialog = builder.create();

        TextView tvTitle = dialogView.findViewById(R.id.tv_dialog_title);
        TextView tvInfo = dialogView.findViewById(R.id.tv_current_info);
        EditText etAmount = dialogView.findViewById(R.id.et_amount);
        TextView btnCancel = dialogView.findViewById(R.id.btn_cancel);
        TextView btnConfirm = dialogView.findViewById(R.id.btn_confirm);

        tvTitle.setText("消耗 " + item.name);
        tvInfo.setText("当前存量：" + trimDecimal(item.quantity) + " " + item.unit);
        etAmount.setHint("消耗数量");
        etAmount.setText("1");
        btnConfirm.setText("确认消耗");

        btnCancel.setOnClickListener(v -> dialog.dismiss());
        btnConfirm.setOnClickListener(v -> {
            String amountStr = etAmount.getText().toString().trim();
            if (TextUtils.isEmpty(amountStr)) {
                Toast.makeText(getContext(), "请输入消耗数量", Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                double amount = Double.parseDouble(amountStr);
                dialog.dismiss();
                final double prevQuantity = item.quantity;
                final String prevAction = item.lastActionLabel;
                item.quantity = Math.max(0d, prevQuantity - amount);
                item.lastActionLabel = "消耗";
                applyFilters();
                InventoryUtils.consumeInventory(requireContext(), item.id, amount,
                        new ToastMutationCallback("消耗记录成功", () -> {
                            item.quantity = prevQuantity;
                            item.lastActionLabel = prevAction;
                            applyFilters();
                        }));
            } catch (NumberFormatException e) {
                Toast.makeText(getContext(), "数量格式不正确", Toast.LENGTH_SHORT).show();
            }
        });

        DialogHelper.showWide(dialog, requireContext());
    }

    public void showReplenishDialog(InventoryItem item) {
        AlertDialog.Builder builder = new AlertDialog.Builder(requireContext(), R.style.CustomDialogStyle);
        View dialogView = LayoutInflater.from(getContext()).inflate(R.layout.dialog_amount_input, null);
        builder.setView(dialogView);
        AlertDialog dialog = builder.create();

        TextView tvTitle = dialogView.findViewById(R.id.tv_dialog_title);
        TextView tvInfo = dialogView.findViewById(R.id.tv_current_info);
        EditText etAmount = dialogView.findViewById(R.id.et_amount);
        TextView btnCancel = dialogView.findViewById(R.id.btn_cancel);
        TextView btnConfirm = dialogView.findViewById(R.id.btn_confirm);

        tvTitle.setText("补货 " + item.name);
        tvInfo.setText("当前存量：" + trimDecimal(item.quantity) + " " + item.unit);
        etAmount.setHint("补货数量");
        etAmount.setText("1");
        btnConfirm.setText("确认补货");

        btnCancel.setOnClickListener(v -> dialog.dismiss());
        btnConfirm.setOnClickListener(v -> {
            String amountStr = etAmount.getText().toString().trim();
            if (TextUtils.isEmpty(amountStr)) {
                Toast.makeText(getContext(), "请输入补货数量", Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                double amount = Double.parseDouble(amountStr);
                dialog.dismiss();
                final double prevQuantity = item.quantity;
                final String prevAction = item.lastActionLabel;
                item.quantity = prevQuantity + amount;
                item.lastActionLabel = "补货";
                applyFilters();
                InventoryUtils.replenishInventory(requireContext(), item.id, amount,
                        new ToastMutationCallback("补货成功", () -> {
                            item.quantity = prevQuantity;
                            item.lastActionLabel = prevAction;
                            applyFilters();
                        }));
            } catch (NumberFormatException e) {
                Toast.makeText(getContext(), "数量格式不正确", Toast.LENGTH_SHORT).show();
            }
        });

        DialogHelper.showWide(dialog, requireContext());
    }

    private void showDeleteDialog(InventoryItem item) {
        AlertDialog.Builder builder = new AlertDialog.Builder(requireContext(), R.style.CustomDialogStyle);
        View dialogView = LayoutInflater.from(getContext()).inflate(R.layout.dialog_amount_input, null);
        builder.setView(dialogView);
        AlertDialog dialog = builder.create();

        TextView tvTitle = dialogView.findViewById(R.id.tv_dialog_title);
        TextView tvInfo = dialogView.findViewById(R.id.tv_current_info);
        EditText etAmount = dialogView.findViewById(R.id.et_amount);
        TextView btnCancel = dialogView.findViewById(R.id.btn_cancel);
        TextView btnConfirm = dialogView.findViewById(R.id.btn_confirm);

        tvTitle.setText("删除物资");
        tvInfo.setText("确定删除\"" + item.name + "\"吗？此操作不可撤销。");
        etAmount.setVisibility(View.GONE);
        btnConfirm.setText("删除");
        btnConfirm.setBackgroundResource(R.drawable.bg_bead_danger_btn);

        btnCancel.setOnClickListener(v -> dialog.dismiss());
        btnConfirm.setOnClickListener(v -> {
            dialog.dismiss();
            InventoryUtils.deleteInventory(requireContext(), item.id, new ToastMutationCallback("删除成功"));
        });

        DialogHelper.showWide(dialog, requireContext(), DialogHelper.RIPPLE_CORAL);
    }

    private void openLoginPage() {
        startActivity(new Intent(requireContext(), LoginActivity.class));
    }

    private void checkAndRequestImagePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(requireContext(), android.Manifest.permission.READ_MEDIA_IMAGES)
                    == PackageManager.PERMISSION_GRANTED) {
                openImagePicker();
            } else {
                requestPermissionLauncher.launch(android.Manifest.permission.READ_MEDIA_IMAGES);
            }
        } else {
            if (ContextCompat.checkSelfPermission(requireContext(), android.Manifest.permission.READ_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED) {
                openImagePicker();
            } else {
                requestPermissionLauncher.launch(android.Manifest.permission.READ_EXTERNAL_STORAGE);
            }
        }
    }

    private void openImagePicker() {
        Intent intent = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        intent.setType("image/*");
        if (intent.resolveActivity(requireContext().getPackageManager()) != null) {
            pickImageLauncher.launch(intent);
        } else {
            Toast.makeText(getContext(), "没有找到可用的图片选择应用", Toast.LENGTH_SHORT).show();
        }
    }

    private void openCamera() {
        File photoFile = new File(requireContext().getExternalFilesDir(Environment.DIRECTORY_PICTURES),
                "inventory_photo_" + System.currentTimeMillis() + ".jpg");
        cameraImageUri = FileProvider.getUriForFile(requireContext(),
                "com.example.couplecredit.fileprovider", photoFile);

        Intent takePictureIntent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        takePictureIntent.putExtra(MediaStore.EXTRA_OUTPUT, cameraImageUri);
        takePictureIntent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (takePictureIntent.resolveActivity(requireContext().getPackageManager()) != null) {
            captureImageLauncher.launch(takePictureIntent);
        } else {
            Toast.makeText(getContext(), "没有找到可用的相机应用", Toast.LENGTH_SHORT).show();
        }
    }

    private void showImageSourcePicker() {
        String[] options = {"拍照", "从图库选择"};
        DialogHelper.showChoices(
                requireContext(),
                "选择图片来源",
                "为物资添加清晰实物照片",
                options,
                which -> {
                    if (which == 0) {
                        if (ContextCompat.checkSelfPermission(requireContext(), android.Manifest.permission.CAMERA)
                                == PackageManager.PERMISSION_GRANTED) {
                            openCamera();
                        } else {
                            requestCameraPermissionLauncher.launch(android.Manifest.permission.CAMERA);
                        }
                    } else {
                        checkAndRequestImagePermission();
                    }
                });
    }

    private String resolveImageUrl(String imageUrl) {
        if (imageUrl == null || imageUrl.isEmpty()) {
            return null;
        }
        if (imageUrl.startsWith("http://") || imageUrl.startsWith("https://") || imageUrl.startsWith("content://")
                || imageUrl.startsWith("file://") || imageUrl.startsWith("data:")) {
            return imageUrl;
        }
        return ApiConfigManager.getBaseUrl(requireContext()) + imageUrl;
    }

    private boolean isRemoteImageReference(String imageUrl) {
        if (imageUrl == null || imageUrl.trim().isEmpty()) {
            return false;
        }
        String normalized = imageUrl.trim().toLowerCase(java.util.Locale.ROOT);
        return normalized.startsWith("http://") || normalized.startsWith("https://")
                || normalized.startsWith("data:") || normalized.startsWith("/");
    }

    private void clearInventoryData() {
        inventoryList.clear();
        lowStockList.clear();
        recentActivityList.clear();
        filteredInventoryList.clear();
        recentActivityAdapter.updateData(recentActivityList);
        inventoryAdapter.updateData(filteredInventoryList);
        // 界面已经被清空（例如退出登录），指纹作废，否则下次同样的数据会被判定为「已画过」而不再显示。
        lastRenderedSignature = null;
    }

    private InventoryItem fromApiItem(AuthApiModels.InventoryItemData itemData) {
        InventoryItem item = new InventoryItem();
        item.id = itemData.inventoryId;
        item.userId = itemData.userId;
        item.relationshipId = itemData.relationshipId;
        item.name = itemData.name;
        item.category = itemData.category;
        item.imageUrl = resolveImageUrl(itemData.imageUrl);
        item.quantity = itemData.quantity;
        item.unit = itemData.unit;
        item.threshold = itemData.threshold;
        item.createdAt = normalizeDateTime(itemData.createdAt);
        item.updatedAt = normalizeDateTime(itemData.updatedAt);
        item.lastConsumedAt = normalizeDateTime(itemData.lastConsumedAt);
        item.expirationMode = itemData.expirationMode;
        item.expirationDate = normalizeDateOnly(itemData.expirationDate);
        item.productionDate = normalizeDateOnly(itemData.productionDate);
        item.shelfLifeDays = itemData.shelfLifeDays;
        item.note = itemData.note;
        item.aiImagePrompt = itemData.aiImagePrompt;
        item.isLowStock = item.quantity <= item.threshold;
        item.isExpiring = itemData.isExpiring;
        item.isExpired = itemData.isExpired;
        item.lastActionLabel = resolveActionLabel(item);
        return item;
    }

    private String resolveActionLabel(InventoryItem item) {
        if (item.lastConsumedAt != null && !item.lastConsumedAt.isEmpty()) {
            return "消耗";
        }
        if (item.updatedAt != null && item.createdAt != null && !item.updatedAt.equals(item.createdAt)) {
            return "更新";
        }
        return "新增";
    }

    private String normalizeDateTime(String value) {
        return DateTimeUtils.normalizeDateTimeToUtc8(value);
    }

    private String normalizeDateOnly(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        String normalized = value.trim().replace('T', ' ');
        int dotIndex = normalized.indexOf('.');
        if (dotIndex > 0) {
            normalized = normalized.substring(0, dotIndex);
        }
        if (normalized.length() >= 10) {
            return normalized.substring(0, 10);
        }
        return normalized;
    }

    static boolean isExpirationInputValid(boolean useAdvancedShelfLife, @Nullable String expirationDate,
                                          @Nullable String productionDate, @Nullable Integer shelfLifeDays) {
        if (useAdvancedShelfLife) {
            return !TextUtils.isEmpty(productionDate) && shelfLifeDays != null;
        }
        return true;
    }

    private void updateDateButtonText(TextView view, @Nullable String date, String placeholder) {
        boolean hasValue = !TextUtils.isEmpty(date);
        view.setText(hasValue ? date : placeholder);
        view.setTextColor(Color.parseColor(hasValue ? "#111827" : "#6B7280"));
    }

    private void updateAdvancedShelfLifeState(TextView toggleView, View advancedLayout, boolean expanded) {
        advancedLayout.setVisibility(expanded ? View.VISIBLE : View.GONE);
        toggleView.setText(expanded ? "收起高级设置" : "更多设置");
    }

    private Integer parseShelfLifeDays(@Nullable String value) {
        if (TextUtils.isEmpty(value)) {
            return null;
        }
        try {
            int days = Integer.parseInt(value.trim());
            return days > 0 ? days : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void updateDerivedExpirationPreview(TextView previewView, @Nullable String productionDate, @Nullable Integer shelfLifeDays) {
        String derivedDate = calculateDerivedExpirationDate(productionDate, shelfLifeDays);
        if (derivedDate == null) {
            previewView.setText("将自动计算到期日期");
            previewView.setTextColor(Color.parseColor("#6B7280"));
            return;
        }
        previewView.setText("预计到期日期：" + derivedDate);
        previewView.setTextColor(Color.parseColor("#111827"));
    }

    @Nullable
    private String calculateDerivedExpirationDate(@Nullable String productionDate, @Nullable Integer shelfLifeDays) {
        if (TextUtils.isEmpty(productionDate) || shelfLifeDays == null || shelfLifeDays <= 0) {
            return null;
        }
        Calendar calendar = parseDateToCalendar(productionDate);
        if (calendar == null) {
            return null;
        }
        calendar.add(Calendar.DAY_OF_YEAR, shelfLifeDays);
        return formatDate(calendar);
    }

    private void resetAiGenerateUi(View btnAiGenerate, ProgressBar pbAiGenerating,
                                    TextView tvAiGenerate, View layoutImageLoading, View flAddImage,
                                    TextView tvSelectImage) {
        btnAiGenerate.setEnabled(true);
        pbAiGenerating.setVisibility(View.GONE);
        tvAiGenerate.setText("✨ AI生成");
        tvAiGenerate.setTextColor(Color.parseColor("#6B7280"));
        layoutImageLoading.setVisibility(View.GONE);
        flAddImage.setClickable(true);
        tvSelectImage.setEnabled(true);
    }

    private void showDatePicker(@Nullable String initialDate, DateSelectionListener listener) {
        Calendar initial = parseDateToCalendar(initialDate);
        if (initial == null) {
            initial = Calendar.getInstance();
        }
        DatePickerDialog datePickerDialog = new DatePickerDialog(
                requireContext(),
                (view, year, month, dayOfMonth) -> {
                    Calendar selected = Calendar.getInstance();
                    selected.set(Calendar.YEAR, year);
                    selected.set(Calendar.MONTH, month);
                    selected.set(Calendar.DAY_OF_MONTH, dayOfMonth);
                    listener.onDateSelected(formatDate(selected));
                },
                initial.get(Calendar.YEAR),
                initial.get(Calendar.MONTH),
                initial.get(Calendar.DAY_OF_MONTH)
        );
        datePickerDialog.show();
    }

    @Nullable
    private Calendar parseDateToCalendar(@Nullable String value) {
        String normalized = normalizeDateOnly(value);
        if (TextUtils.isEmpty(normalized)) {
            return null;
        }
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault());
            format.setLenient(false);
            Calendar calendar = Calendar.getInstance();
            calendar.setTime(format.parse(normalized));
            return calendar;
        } catch (ParseException | NullPointerException e) {
            return null;
        }
    }

    private String formatDate(Calendar calendar) {
        return String.format(Locale.getDefault(), "%04d-%02d-%02d",
                calendar.get(Calendar.YEAR),
                calendar.get(Calendar.MONTH) + 1,
                calendar.get(Calendar.DAY_OF_MONTH));
    }

    private String emptyToNull(@Nullable String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String emptyToNullableString(@Nullable String value) {
        return value == null ? null : value.trim();
    }

    private String trimDecimal(double value) {
        if (value == (long) value) {
            return String.format(Locale.getDefault(), "%d", (long) value);
        }
        return String.format(Locale.getDefault(), "%.1f", value);
    }

    private void setSpinnerSelection(Spinner spinner, List<String> values, String target) {
        if (target == null) {
            return;
        }
        for (int i = 0; i < values.size(); i++) {
            if (target.equals(values.get(i))) {
                spinner.setSelection(i);
                return;
            }
        }
    }

    private int dp(int value) {
        return Math.round(value * requireContext().getResources().getDisplayMetrics().density);
    }

    @Override
    public void onConsume(InventoryItem item) {
        showConsumeDialog(item);
    }

    @Override
    public void onReplenish(InventoryItem item) {
        showReplenishDialog(item);
    }

    @Override
    public void onEdit(InventoryItem item) {
        showInventoryDialog(item);
    }

    @Override
    public void onDelete(InventoryItem item) {
        showDeleteDialog(item);
    }

    public static class InventoryItem {
        public int id;
        public int userId;
        public Integer relationshipId;
        public String name;
        public String category;
        public String imageUrl;
        public double quantity;
        public String unit;
        public double threshold;
        public String createdAt;
        public String updatedAt;
        public String lastConsumedAt;
        public String expirationMode;
        public String expirationDate;
        public String productionDate;
        public Integer shelfLifeDays;
        public boolean isExpiring;
        public boolean isExpired;
        public String note;
        public String aiImagePrompt;
        public boolean isLowStock;
        public String lastActionLabel;

        public boolean isLowStock() {
            return isLowStock || quantity <= threshold;
        }
    }

    private interface DateSelectionListener {
        void onDateSelected(String date);
    }

    private abstract static class SimpleTextWatcher implements TextWatcher {
        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }
    }

    private class ToastMutationCallback implements InventoryUtils.InventoryMutationCallback {
        private final String successMessage;
        @Nullable
        private final Runnable rollbackAction;

        ToastMutationCallback(String successMessage) {
            this(successMessage, null);
        }

        ToastMutationCallback(String successMessage, @Nullable Runnable rollbackAction) {
            this.successMessage = successMessage;
            this.rollbackAction = rollbackAction;
        }

        @Override
        public void onSuccess() {
            if (!isAdded()) {
                return;
            }
            requireActivity().runOnUiThread(() -> {
                Toast.makeText(getContext(), successMessage, Toast.LENGTH_SHORT).show();
                refreshInventoryData();
            });
        }

        @Override
        public void onError(String error) {
            if (!isAdded()) {
                return;
            }
            requireActivity().runOnUiThread(() -> {
                if (rollbackAction != null) {
                    rollbackAction.run();
                }
                Toast.makeText(getContext(), error, Toast.LENGTH_SHORT).show();
            });
        }
    }
}
