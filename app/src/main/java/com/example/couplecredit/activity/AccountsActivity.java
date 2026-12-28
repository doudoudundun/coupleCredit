package com.example.couplecredit.activity;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.example.couplecredit.R;
import com.example.couplecredit.adapter.AccountAdapter;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.utils.VaultSecurityManager;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class AccountsActivity extends AppCompatActivity implements AccountAdapter.OnAccountClickListener {

    private static final String LEGACY_PREFS_NAME = "accounts_list_cache";
    private static final int RIPPLE_INDIGO = 0xFF4F5FD5;

    private SwipeRefreshLayout swipeRefresh;
    private RecyclerView rvAccounts;
    private AccountAdapter adapter;
    private TextView tvTotalCount, tvCategoryCount, tvSecurityTip, tvEmpty, tvVaultLockStatus;
    private View llEmptyState, vaultLockOverlay, btnVaultUnlock;
    private ImageButton ivLockVault;
    private LinearLayout llCategoryFilters;
    private EditText etSearch;
    private ImageButton ivClearSearch;

    private int currentUserId;
    private String selectedCategory = null;
    private String searchQuery = "";
    private List<String> allCategories = new ArrayList<>();
    private final List<AuthApiModels.PasswordAccountItemData> loadedAccounts = new ArrayList<>();
    private boolean promptRequestedThisLockCycle = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(R.layout.activity_accounts);
        SystemBarUtils.apply(this, findViewById(R.id.accounts_root), true);

        currentUserId = UserInfoManager.getCurrentUserId(this);
        if (currentUserId == -1) {
            Toast.makeText(this, "请先登录", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        // 清理旧版明文账号列表缓存，确保保险箱元数据与凭据不以明文落盘
        getSharedPreferences(LEGACY_PREFS_NAME, MODE_PRIVATE).edit().clear().apply();

        initViews();
        setupRecyclerView();
        setupListeners();
        syncLockGateState(false);
    }

    private void initViews() {
        swipeRefresh = findViewById(R.id.swipe_refresh);
        rvAccounts = findViewById(R.id.rv_accounts);
        tvTotalCount = findViewById(R.id.tv_total_count);
        tvCategoryCount = findViewById(R.id.tv_category_count);
        tvSecurityTip = findViewById(R.id.tv_security_tip);
        llCategoryFilters = findViewById(R.id.ll_category_filters);
        llEmptyState = findViewById(R.id.ll_empty_state);
        tvEmpty = findViewById(R.id.tv_empty);
        etSearch = findViewById(R.id.et_search);
        ivClearSearch = findViewById(R.id.iv_clear_search);
        ivLockVault = findViewById(R.id.iv_lock_vault);
        vaultLockOverlay = findViewById(R.id.vault_lock_overlay);
        tvVaultLockStatus = findViewById(R.id.tv_vault_lock_status);
        btnVaultUnlock = findViewById(R.id.btn_vault_unlock);

        ImageButton ivBack = findViewById(R.id.iv_back);
        ivBack.setOnClickListener(v -> finish());
        LiquidWaterRippleDrawable.attachTapRipple(ivBack, 999f, RIPPLE_INDIGO);

        ImageButton ivRefresh = findViewById(R.id.iv_refresh);
        LiquidWaterRippleDrawable.attachTapRipple(ivRefresh, 999f, RIPPLE_INDIGO);

        LiquidWaterRippleDrawable.attachTapRipple(ivLockVault, 999f, RIPPLE_INDIGO);
        ivLockVault.setOnClickListener(v -> lockManually());

        ImageButton ivLockBack = findViewById(R.id.iv_lock_back);
        ivLockBack.setOnClickListener(v -> finish());
        LiquidWaterRippleDrawable.attachTapRipple(ivLockBack, 999f, RIPPLE_INDIGO);

        LiquidWaterRippleDrawable.attachTapRipple(btnVaultUnlock, 999f, Color.WHITE);
        btnVaultUnlock.setOnClickListener(v -> {
            tvVaultLockStatus.setVisibility(View.GONE);
            triggerBiometricUnlock();
        });
    }

    private void setupRecyclerView() {
        adapter = new AccountAdapter(new ArrayList<>(), this);
        rvAccounts.setLayoutManager(new LinearLayoutManager(this));
        rvAccounts.setAdapter(adapter);
    }

    private void setupListeners() {
        swipeRefresh.setColorSchemeResources(R.color.vault_indigo);
        swipeRefresh.setOnRefreshListener(this::refreshData);

        findViewById(R.id.fab_add).setOnClickListener(v ->
                startActivity(new Intent(this, AddAccountActivity.class)));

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

    private void syncLockGateState(boolean allowAutoPrompt) {
        boolean lockEnabled = VaultSecurityManager.isVaultLockEnabled(this);
        if (tvSecurityTip != null) {
            tvSecurityTip.setText(lockEnabled ? "生物识别 · 防截屏" : "防截屏 · 敏感剪贴板");
        }
        if (ivLockVault != null) {
            ivLockVault.setVisibility(lockEnabled ? View.VISIBLE : View.GONE);
        }

        if (VaultSecurityManager.isVaultUnlocked(this)) {
            promptRequestedThisLockCycle = false;
            if (vaultLockOverlay.getVisibility() == View.VISIBLE) {
                vaultLockOverlay.animate()
                        .alpha(0f)
                        .setDuration(160)
                        .withEndAction(() -> {
                            vaultLockOverlay.setVisibility(View.GONE);
                            vaultLockOverlay.setAlpha(1f);
                        })
                        .start();
            }
            loadCategories();
            loadAccounts();
            return;
        }

        // 未解锁：立即清空内存列表展示并覆盖柔瓷锁屏层
        loadedAccounts.clear();
        adapter.updateData(new ArrayList<>());
        updateOverview(0);
        vaultLockOverlay.animate().cancel();
        vaultLockOverlay.setAlpha(1f);
        vaultLockOverlay.setVisibility(View.VISIBLE);

        if (allowAutoPrompt && !promptRequestedThisLockCycle) {
            promptRequestedThisLockCycle = true;
            vaultLockOverlay.post(this::triggerBiometricUnlock);
        }
    }

    private void triggerBiometricUnlock() {
        VaultSecurityManager.authenticate(
                this,
                "解锁账号保险箱",
                "验证指纹、面容或锁屏密码以查看凭据",
                new VaultSecurityManager.AuthCallback() {
                    @Override
                    public void onUnlocked() {
                        tvVaultLockStatus.setVisibility(View.GONE);
                        syncLockGateState(false);
                    }

                    @Override
                    public void onCancelled() {
                        tvVaultLockStatus.setText("已取消验证，点击下方按钮重试解锁");
                        tvVaultLockStatus.setVisibility(View.VISIBLE);
                    }

                    @Override
                    public void onError(@NonNull String message) {
                        tvVaultLockStatus.setText(message);
                        tvVaultLockStatus.setVisibility(View.VISIBLE);
                    }

                    @Override
                    public void onUnavailable() {
                        Toast.makeText(AccountsActivity.this,
                                "设备未设置锁屏密码，建议开启以加强保险箱保护",
                                Toast.LENGTH_SHORT).show();
                        syncLockGateState(false);
                    }
                });
    }

    private void lockManually() {
        VaultSecurityManager.lockVault();
        promptRequestedThisLockCycle = true; // 手动锁定后不立即再次弹窗，等用户主动点解锁
        tvVaultLockStatus.setText("已手动锁定保险箱");
        tvVaultLockStatus.setVisibility(View.VISIBLE);
        syncLockGateState(false);
    }

    private void refreshData() {
        if (!VaultSecurityManager.isVaultUnlocked(this)) {
            swipeRefresh.setRefreshing(false);
            return;
        }
        swipeRefresh.setRefreshing(true);
        loadCategories();
        loadAccounts();
    }

    private void loadCategories() {
        AuthApiClient.getPasswordAccountCategories(this, currentUserId,
                new AuthApiClient.PasswordAccountCategoryListCallback() {
                    @Override
                    public void onSuccess(AuthApiModels.PasswordAccountCategoryListResponse response) {
                        runOnUiThread(() -> {
                            if (!VaultSecurityManager.isVaultUnlocked(AccountsActivity.this)) return;
                            if (response.data != null && response.data.categories != null) {
                                allCategories = response.data.categories;
                                setupCategoryFilters();
                                tvCategoryCount.setText(allCategories.size() + " 个分类");
                            }
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> setupCategoryFilters());
                    }
                });
    }

    private void setupCategoryFilters() {
        llCategoryFilters.removeAllViews();
        addCategoryChip("全部", selectedCategory == null);
        for (String category : allCategories) {
            if (category != null && !category.isEmpty()) {
                addCategoryChip(category, category.equals(selectedCategory));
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
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, dpToPx(8), 0);
        chip.setLayoutParams(params);

        applyChipStyle(chip, isSelected);
        LiquidWaterRippleDrawable.attachTapRipple(chip, 999f, RIPPLE_INDIGO);

        chip.setOnClickListener(v -> {
            selectedCategory = text.equals("全部") ? null : text;
            refreshCategorySelection();
            loadAccounts();
        });

        llCategoryFilters.addView(chip);
    }

    private void refreshCategorySelection() {
        for (int i = 0; i < llCategoryFilters.getChildCount(); i++) {
            View child = llCategoryFilters.getChildAt(i);
            if (child instanceof TextView) {
                TextView chip = (TextView) child;
                String chipText = chip.getText().toString();
                boolean selected = (selectedCategory == null && chipText.equals("全部")) ||
                        (selectedCategory != null && selectedCategory.equals(chipText));
                applyChipStyle(chip, selected);
            }
        }
    }

    private void applyChipStyle(TextView chip, boolean selected) {
        if (selected) {
            chip.setBackgroundResource(R.drawable.bg_ceramic_chip_selected_indigo);
            chip.setTextColor(Color.WHITE);
            chip.setTypeface(null, Typeface.BOLD);
        } else {
            chip.setBackgroundResource(R.drawable.bg_ceramic_chip_unselected);
            chip.setTextColor(ContextCompat.getColor(this, R.color.text_body));
            chip.setTypeface(null, Typeface.NORMAL);
        }
    }

    private void loadAccounts() {
        AuthApiClient.getPasswordAccounts(this, currentUserId, selectedCategory,
                new AuthApiClient.PasswordAccountListCallback() {
                    @Override
                    public void onSuccess(AuthApiModels.PasswordAccountListResponse response) {
                        runOnUiThread(() -> {
                            swipeRefresh.setRefreshing(false);
                            if (!VaultSecurityManager.isVaultUnlocked(AccountsActivity.this)) return;
                            loadedAccounts.clear();
                            if (response.data != null && response.data.items != null) {
                                loadedAccounts.addAll(response.data.items);
                            }
                            updateOverview(loadedAccounts.size());
                            applySearchFilter();
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> {
                            swipeRefresh.setRefreshing(false);
                            Toast.makeText(AccountsActivity.this, "加载账号失败", Toast.LENGTH_SHORT).show();
                        });
                    }
                });
    }

    private void applySearchFilter() {
        List<AuthApiModels.PasswordAccountItemData> visible = new ArrayList<>();
        String q = searchQuery.toLowerCase(Locale.ROOT);
        for (AuthApiModels.PasswordAccountItemData item : loadedAccounts) {
            if (q.isEmpty() || matchesSearch(item, q)) {
                visible.add(item);
            }
        }
        adapter.updateData(visible);
        boolean empty = visible.isEmpty();
        llEmptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
        rvAccounts.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (empty) {
            if (!q.isEmpty() || selectedCategory != null) {
                tvEmpty.setText("没有找到匹配的账号记录\n试试切换分类或清空搜索关键词");
            } else {
                tvEmpty.setText("还没有保存任何账号\n点击右下角 + 安全添加凭据");
            }
        }
    }

    private boolean matchesSearch(AuthApiModels.PasswordAccountItemData item, String lowerQuery) {
        if (item == null) return false;
        if (item.platformName != null && item.platformName.toLowerCase(Locale.ROOT).contains(lowerQuery)) return true;
        if (item.accountIdentifier != null && item.accountIdentifier.toLowerCase(Locale.ROOT).contains(lowerQuery)) return true;
        if (item.category != null && item.category.toLowerCase(Locale.ROOT).contains(lowerQuery)) return true;
        if (item.phone != null && item.phone.toLowerCase(Locale.ROOT).contains(lowerQuery)) return true;
        if (item.email != null && item.email.toLowerCase(Locale.ROOT).contains(lowerQuery)) return true;
        return item.note != null && item.note.toLowerCase(Locale.ROOT).contains(lowerQuery);
    }

    private void updateOverview(int count) {
        tvTotalCount.setText(count + " 个账号");
    }

    @Override
    public void onAccountClick(AuthApiModels.PasswordAccountItemData account) {
        Intent intent = new Intent(this, AccountDetailActivity.class);
        intent.putExtra("accountId", account.accountId);
        startActivity(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        // 在界面首帧可见前同步覆盖锁屏层，避免从后台切回时闪现旧列表
        if (vaultLockOverlay != null && !VaultSecurityManager.isVaultUnlocked(this)) {
            loadedAccounts.clear();
            if (adapter != null) {
                adapter.updateData(new ArrayList<>());
            }
            vaultLockOverlay.animate().cancel();
            vaultLockOverlay.setAlpha(1f);
            vaultLockOverlay.setVisibility(View.VISIBLE);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        SystemBarUtils.refreshInsets(findViewById(R.id.accounts_root));
        syncLockGateState(true);
    }

    @Override
    public void finish() {
        if (!isChangingConfigurations()) {
            VaultSecurityManager.lockVault();
        }
        super.finish();
    }

    private int dpToPx(int dp) {
        return (int) (dp * getResources().getDisplayMetrics().density);
    }
}
