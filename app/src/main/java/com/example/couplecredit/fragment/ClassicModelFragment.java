package com.example.couplecredit.fragment;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import android.content.pm.PackageManager;

import com.example.couplecredit.model.BillBean;
import com.example.couplecredit.R;
import com.example.couplecredit.activity.BudgetActivity;
import com.example.couplecredit.activity.MainActivity;
import com.example.couplecredit.adapter.BillAdapter;
import com.example.couplecredit.api.ApiError;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.api.BudgetApiClient;
import com.example.couplecredit.api.FinanceModels;
import com.example.couplecredit.utils.BillUtils;
import com.example.couplecredit.utils.CategoryIconMapper;
import com.example.couplecredit.utils.CustomToast;
import com.example.couplecredit.utils.DataLocalCache;
import com.example.couplecredit.utils.DataRefreshBus;
import com.example.couplecredit.utils.DialogHelper;
import com.example.couplecredit.utils.HomeBudgetMath;
import com.example.couplecredit.utils.OfflineBillOutbox;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.viewmodel.ClassicViewModel;
import com.example.couplecredit.widget.WidgetSnapshotStore;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.gson.Gson;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class ClassicModelFragment extends Fragment implements BillAdapter.OnItemClickListener {
    private final DataRefreshBus.Listener refreshListener = () -> refreshBillData();
    private RecyclerView rvBillList;
    private BillAdapter billAdapter;
    private List<Object> displayItems;
    private TextView tvMonthTitle;
    private int currentYear;
    private int currentMonth;
    private TextView tvLoginPrompt;
    private LinearLayout llEmptyState;
    private View fabQuickAddBill;
    private TextView tvExpenseAmount;
    private TextView tvIncomeAmount;
    private TextView tvBalanceAmount;
    private TextView tvBillCount;
    private double latestIncome = 0.0;
    private double latestExpense = 0.0;
    private AlertDialog mDialog;
    private View dialogView;
    private ClassicViewModel viewModel;

    // 跨月账单搜索状态
    private ImageButton btnSearchBills;
    private LinearLayout llBillSearchContainer;
    private EditText etBillSearch;
    private ImageButton btnClearBillSearch;
    private TextView tvBillSearchClose;
    private TextView tvBillSearchSummary;
    private boolean isSearchMode = false;
    private String activeSearchQuery = "";
    private int searchSeq = 0;
    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private Runnable pendingSearchRunnable;
    private final List<Object> searchDisplayItems = new java.util.ArrayList<>();

    // 离线待同步账单队列条
    private View llBillOutboxCard;
    private TextView tvOutboxTitle;
    private TextView tvOutboxSubtitle;
    private TextView btnOutboxDetail;
    private TextView btnOutboxSync;
    private boolean outboxSyncing = false;
    private final Runnable outboxListener = () -> {
        if (isAdded() && getActivity() != null) {
            getActivity().runOnUiThread(this::renderOutboxBanner);
        }
    };

    // 首页月度预算紧凑进度卡
    private View llHomeBudgetCard;
    private TextView tvHomeBudgetScope;
    private TextView tvHomeBudgetStatus;
    private TextView tvHomeBudgetHeadline;
    private FrameLayout flHomeBudgetTrack;
    private View vHomeBudgetFill;
    private TextView tvHomeBudgetDetail;
    @Nullable
    private FinanceModels.BudgetSnapshot currentBudgetSnapshot;
    private int budgetLoadSeq = 0;
    private final Gson budgetGson = new Gson();

    // 账单图片（照片/小票）编辑条，绑定当前弹窗里的 bill_image_strip
    private com.example.couplecredit.view.BillImageStripView dialogImageStrip;
    private BillBean dialogBill;
    private int pendingImageType = com.example.couplecredit.view.BillImageStripView.TYPE_PHOTO;

    private final androidx.activity.result.ActivityResultLauncher<android.content.Intent> imagePickerLauncher =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null && result.getData().getData() != null) {
                    if (dialogImageStrip != null) {
                        dialogImageStrip.onImagePicked(result.getData().getData(), pendingImageType);
                    }
                }
            });

    private final androidx.activity.result.ActivityResultLauncher<String> mediaPermissionLauncher =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    launchImagePicker();
                } else {
                    Toast.makeText(requireContext(), "需要存储权限才能选择图片", Toast.LENGTH_SHORT).show();
                }
            });

    private void ensureMediaPermissionThenPick() {
        String permission = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
                ? android.Manifest.permission.READ_MEDIA_IMAGES
                : android.Manifest.permission.READ_EXTERNAL_STORAGE;
        if (ContextCompat.checkSelfPermission(requireContext(), permission)
                != PackageManager.PERMISSION_GRANTED) {
            mediaPermissionLauncher.launch(permission);
            return;
        }
        launchImagePicker();
    }

    private void launchImagePicker() {
        Intent intent = new Intent(Intent.ACTION_PICK, android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        intent.setType("image/*");
        if (intent.resolveActivity(requireActivity().getPackageManager()) != null) {
            imagePickerLauncher.launch(intent);
        } else {
            Toast.makeText(requireContext(), "没有找到可用的图片选择应用", Toast.LENGTH_SHORT).show();
        }
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.classic_model_fragment, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        Calendar calendar = Calendar.getInstance();
        currentYear = calendar.get(Calendar.YEAR);
        currentMonth = calendar.get(Calendar.MONTH) + 1;

        tvMonthTitle = view.findViewById(R.id.tv_month_title);
        rvBillList = view.findViewById(R.id.rv_bill_list);
        tvExpenseAmount = view.findViewById(R.id.tv_expense_amount);
        tvIncomeAmount = view.findViewById(R.id.tv_income_amount);
        tvBalanceAmount = view.findViewById(R.id.tv_balance_amount);
        tvBillCount = view.findViewById(R.id.tv_bill_count);
        tvLoginPrompt = view.findViewById(R.id.tv_login_prompt);
        llEmptyState = view.findViewById(R.id.ll_empty_state);
        fabQuickAddBill = view.findViewById(R.id.fab_quick_add_bill);
        btnSearchBills = view.findViewById(R.id.btn_search_bills);
        llBillSearchContainer = view.findViewById(R.id.ll_bill_search_container);
        etBillSearch = view.findViewById(R.id.et_bill_search);
        btnClearBillSearch = view.findViewById(R.id.btn_clear_bill_search);
        tvBillSearchClose = view.findViewById(R.id.tv_bill_search_close);
        tvBillSearchSummary = view.findViewById(R.id.tv_bill_search_summary);
        setupBillSearch();

        llBillOutboxCard = view.findViewById(R.id.ll_bill_outbox_card);
        tvOutboxTitle = view.findViewById(R.id.tv_outbox_title);
        tvOutboxSubtitle = view.findViewById(R.id.tv_outbox_subtitle);
        btnOutboxDetail = view.findViewById(R.id.btn_outbox_detail);
        btnOutboxSync = view.findViewById(R.id.btn_outbox_sync);
        setupOutboxBanner();

        llHomeBudgetCard = view.findViewById(R.id.ll_home_budget_card);
        tvHomeBudgetScope = view.findViewById(R.id.tv_home_budget_scope);
        tvHomeBudgetStatus = view.findViewById(R.id.tv_home_budget_status);
        tvHomeBudgetHeadline = view.findViewById(R.id.tv_home_budget_headline);
        flHomeBudgetTrack = view.findViewById(R.id.fl_home_budget_track);
        vHomeBudgetFill = view.findViewById(R.id.v_home_budget_fill);
        tvHomeBudgetDetail = view.findViewById(R.id.tv_home_budget_detail);
        if (llHomeBudgetCard != null) {
            LiquidWaterRippleDrawable.attachTapRipple(llHomeBudgetCard, 18f, DialogHelper.RIPPLE_EMERALD);
            llHomeBudgetCard.setOnClickListener(v -> {
                if (getContext() != null) {
                    startActivity(new Intent(getContext(), BudgetActivity.class));
                }
            });
        }

        LinearLayout llExpenseCard = view.findViewById(R.id.ll_expense_card);
        LinearLayout llIncomeCard = view.findViewById(R.id.ll_income_card);

        llExpenseCard.setOnClickListener(v -> openReportFragment("expense"));
        llIncomeCard.setOnClickListener(v -> openReportFragment("income"));
        if (fabQuickAddBill != null) {
            fabQuickAddBill.setOnClickListener(v -> openAddBillTab());
        }

        LinearLayoutManager layoutManager = new LinearLayoutManager(getContext());
        layoutManager.setOrientation(LinearLayoutManager.VERTICAL);
        rvBillList.setLayoutManager(layoutManager);
        rvBillList.setHasFixedSize(true);
        rvBillList.setItemViewCacheSize(6);

        viewModel = new ViewModelProvider(this).get(ClassicViewModel.class);
        displayItems = viewModel.getDisplayItemsRef();
        billAdapter = new BillAdapter(getContext(), displayItems, (v1, position, bill) -> processDialog(bill));
        rvBillList.setAdapter(billAdapter);

        viewModel.getDisplayVersion().observe(getViewLifecycleOwner(), v2 -> {
            if (!isSearchMode || TextUtils.isEmpty(activeSearchQuery)) {
                if (billAdapter != null) {
                    billAdapter.submitItems(displayItems);
                }
                updateBillCount();
                updateEmptyState();
            } else {
                executeBillSearch(activeSearchQuery);
            }
        });
        viewModel.getTotalIncome().observe(getViewLifecycleOwner(), income -> {
            if (income != null) {
                latestIncome = income;
                if (tvIncomeAmount != null) {
                    tvIncomeAmount.setText(formatSummaryAmount(income));
                }
                updateBalanceSummary();
            }
        });
        viewModel.getTotalExpense().observe(getViewLifecycleOwner(), expense -> {
            if (expense != null) {
                latestExpense = expense;
                if (tvExpenseAmount != null) {
                    tvExpenseAmount.setText(formatSummaryAmount(expense));
                }
                updateBalanceSummary();
            }
        });
        viewModel.getIsLoggedIn().observe(getViewLifecycleOwner(), loggedIn -> {
            if (Boolean.TRUE.equals(loggedIn)) {
                hideLoginPrompt();
                loadHomeBudget();
            } else {
                showLoginPrompt();
                currentBudgetSnapshot = null;
                renderHomeBudgetCard();
            }
            updateBillCount();
            updateEmptyState();
        });
        viewModel.getMonthTitle().observe(getViewLifecycleOwner(), title -> {
            if (tvMonthTitle != null && title != null) {
                tvMonthTitle.setText(title);
            }
        });

        viewModel.initialize();
        tvMonthTitle.setOnClickListener(v -> showDatePickerDialog());

        DataRefreshBus.subscribe(refreshListener);
        OfflineBillOutbox.subscribe(outboxListener);
        renderOutboxBanner();
        triggerOutboxSync(false);
        loadHomeBudget();
    }

    @Override
    public void onResume() {
        super.onResume();
        renderOutboxBanner();
        triggerOutboxSync(false);
        loadHomeBudget();
    }

    @Override
    public void onDestroyView() {
        DataRefreshBus.unsubscribe(refreshListener);
        OfflineBillOutbox.unsubscribe(outboxListener);
        if (pendingSearchRunnable != null) {
            searchHandler.removeCallbacks(pendingSearchRunnable);
            pendingSearchRunnable = null;
        }
        searchSeq++;
        super.onDestroyView();
    }

    private void setupOutboxBanner() {
        if (btnOutboxDetail != null) {
            LiquidWaterRippleDrawable.attachTapRipple(btnOutboxDetail, 999f, DialogHelper.RIPPLE_EMERALD);
            btnOutboxDetail.setOnClickListener(v -> showOutboxDetailDialog());
        }
        if (btnOutboxSync != null) {
            LiquidWaterRippleDrawable.attachTapRipple(btnOutboxSync, 999f, 0xFFFFFFFF);
            btnOutboxSync.setOnClickListener(v -> triggerOutboxSync(true));
        }
    }

    private void renderOutboxBanner() {
        if (llBillOutboxCard == null || getContext() == null) return;
        List<OfflineBillOutbox.PendingBill> pending = OfflineBillOutbox.list(getContext());
        if (pending.isEmpty()) {
            llBillOutboxCard.setVisibility(View.GONE);
            return;
        }
        OfflineBillOutbox.Summary summary = OfflineBillOutbox.summarize(pending);
        llBillOutboxCard.setVisibility(View.VISIBLE);
        if (tvOutboxTitle != null) {
            tvOutboxTitle.setText(String.format(Locale.US, "待同步账单 · %d 笔", summary.count));
        }
        if (tvOutboxSubtitle != null) {
            if (summary.permanentFailureCount > 0) {
                tvOutboxSubtitle.setText(String.format(Locale.US,
                        "有 %d 笔上传校验异常，可点“明细”查看或移除", summary.permanentFailureCount));
            } else {
                StringBuilder sb = new StringBuilder("联网后自动上传");
                if (summary.expenseTotal > 0.005) {
                    sb.append(String.format(Locale.US, " · 支出 ¥%.2f", summary.expenseTotal));
                }
                if (summary.incomeTotal > 0.005) {
                    sb.append(String.format(Locale.US, " · 收入 ¥%.2f", summary.incomeTotal));
                }
                tvOutboxSubtitle.setText(sb.toString());
            }
        }
        if (btnOutboxSync != null) {
            btnOutboxSync.setText(outboxSyncing ? "同步中…" : "立即同步");
            btnOutboxSync.setEnabled(!outboxSyncing);
        }
    }

    private void triggerOutboxSync(boolean includePermanent) {
        if (getContext() == null || outboxSyncing) return;
        if (OfflineBillOutbox.list(getContext()).isEmpty()) return;
        outboxSyncing = true;
        renderOutboxBanner();
        OfflineBillOutbox.flush(getContext(), includePermanent, (synced, remaining, permanentFailed) -> {
            outboxSyncing = false;
            if (!isAdded() || getActivity() == null) return;
            getActivity().runOnUiThread(() -> {
                renderOutboxBanner();
                if (synced > 0) {
                    CustomToast.show(getActivity(), String.format(Locale.US, "已自动同步 %d 笔离线账单", synced));
                } else if (includePermanent && remaining > 0) {
                    CustomToast.show(getActivity(), "仍有 " + remaining + " 笔待同步，请检查网络或明细");
                }
            });
        });
    }

    private void showOutboxDetailDialog() {
        if (getContext() == null) return;
        List<OfflineBillOutbox.PendingBill> pending = OfflineBillOutbox.list(getContext());
        if (pending.isEmpty()) {
            renderOutboxBanner();
            return;
        }
        CharSequence[] items = new CharSequence[pending.size()];
        for (int i = 0; i < pending.size(); i++) {
            items[i] = OfflineBillOutbox.formatEntryLabel(pending.get(i));
        }
        DialogHelper.showChoices(
                requireContext(),
                "待同步账单明细",
                "点击任意条目可选择丢弃，不会上传到服务器",
                items,
                -1,
                "关闭",
                DialogHelper.RIPPLE_EMERALD,
                index -> {
                    if (index < 0 || index >= pending.size() || getContext() == null) return;
                    OfflineBillOutbox.PendingBill target = pending.get(index);
                    String label = target.payload != null && target.payload.title != null && !target.payload.title.trim().isEmpty()
                            ? target.payload.title.trim()
                            : (target.payload != null && target.payload.type != null ? target.payload.type : "未命名账单");
                    DialogHelper.showConfirm(
                            requireContext(),
                            "移除待同步账单",
                            String.format(Locale.US, "确定丢弃“%s”（¥%.2f）吗？丢弃后将不会上传。", label,
                                    target.payload != null ? target.payload.amount : 0.0),
                            "移除",
                            "取消",
                            DialogHelper.SilkTone.DANGER,
                            () -> {
                                if (getContext() != null) {
                                    OfflineBillOutbox.remove(getContext(), target.idempotencyKey);
                                    renderOutboxBanner();
                                }
                            });
                });
    }

    private void setupBillSearch() {
        if (btnSearchBills == null || llBillSearchContainer == null || etBillSearch == null) {
            return;
        }
        btnSearchBills.setOnClickListener(v -> {
            if (isSearchMode) {
                closeBillSearch();
            } else {
                openBillSearch();
            }
        });
        if (tvBillSearchClose != null) {
            tvBillSearchClose.setOnClickListener(v -> closeBillSearch());
        }
        if (btnClearBillSearch != null) {
            btnClearBillSearch.setOnClickListener(v -> {
                etBillSearch.setText("");
                etBillSearch.requestFocus();
            });
        }
        etBillSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                String q = etBillSearch.getText() != null ? etBillSearch.getText().toString().trim() : "";
                if (!q.isEmpty()) {
                    executeBillSearch(q);
                }
                return true;
            }
            return false;
        });
        etBillSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                String q = s != null ? s.toString().trim() : "";
                activeSearchQuery = q;
                if (btnClearBillSearch != null) {
                    btnClearBillSearch.setVisibility(q.isEmpty() ? View.GONE : View.VISIBLE);
                }
                if (pendingSearchRunnable != null) {
                    searchHandler.removeCallbacks(pendingSearchRunnable);
                }
                if (q.isEmpty()) {
                    searchSeq++;
                    searchDisplayItems.clear();
                    if (tvBillSearchSummary != null) {
                        tvBillSearchSummary.setVisibility(View.GONE);
                    }
                    if (billAdapter != null) {
                        billAdapter.submitItems(displayItems);
                    }
                    updateBillCount();
                    updateEmptyState();
                    return;
                }
                pendingSearchRunnable = () -> executeBillSearch(q);
                searchHandler.postDelayed(pendingSearchRunnable, 280);
            }
        });
    }

    private void openBillSearch() {
        isSearchMode = true;
        llBillSearchContainer.setVisibility(View.VISIBLE);
        renderHomeBudgetCard();
        etBillSearch.requestFocus();
        if (getContext() != null) {
            InputMethodManager imm = (InputMethodManager) getContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(etBillSearch, InputMethodManager.SHOW_IMPLICIT);
            }
        }
    }

    private void closeBillSearch() {
        isSearchMode = false;
        activeSearchQuery = "";
        searchSeq++;
        if (pendingSearchRunnable != null) {
            searchHandler.removeCallbacks(pendingSearchRunnable);
        }
        searchDisplayItems.clear();
        if (etBillSearch != null) {
            etBillSearch.setText("");
            if (getContext() != null) {
                InputMethodManager imm = (InputMethodManager) getContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.hideSoftInputFromWindow(etBillSearch.getWindowToken(), 0);
                }
            }
        }
        if (tvBillSearchSummary != null) {
            tvBillSearchSummary.setVisibility(View.GONE);
        }
        if (llBillSearchContainer != null) {
            llBillSearchContainer.setVisibility(View.GONE);
        }
        if (billAdapter != null) {
            billAdapter.submitItems(displayItems);
        }
        updateBillCount();
        updateEmptyState();
        renderHomeBudgetCard();
    }

    private void executeBillSearch(String query) {
        if (getContext() == null || TextUtils.isEmpty(query)) return;
        final int seq = ++searchSeq;
        if (tvBillSearchSummary != null) {
            tvBillSearchSummary.setVisibility(View.VISIBLE);
            tvBillSearchSummary.setText("正在跨月搜索「" + query + "」…");
        }
        AuthApiClient.searchBills(getContext(), query, 80, new AuthApiClient.BillsQueryCallback() {
            @Override
            public void onSuccess(AuthApiModels.BillsQueryResponse response) {
                if (!isAdded() || !isSearchMode || seq != searchSeq) return;
                List<AuthApiModels.BillData> rows = (response != null && response.data != null && response.data.bills != null)
                        ? response.data.bills : java.util.Collections.emptyList();
                java.util.Map<String, List<BillBean>> grouped = new java.util.LinkedHashMap<>();
                double expense = 0.0;
                double income = 0.0;
                for (AuthApiModels.BillData b : rows) {
                    try {
                        String dateStr = b.date != null && b.date.contains("T") ? b.date.substring(0, 10) : (b.date != null ? b.date : "1970-01-01");
                        String[] parts = dateStr.split("-");
                        int y = Integer.parseInt(parts[0]);
                        int m = Integer.parseInt(parts[1]);
                        int d = Integer.parseInt(parts[2]);
                        int iconResId = CategoryIconMapper.getIconForCategory(b.type);
                        BillBean bean = new BillBean(
                                b.billId, b.amount, y, m, d, b.owner, b.userId,
                                b.type, b.title, iconResId, b.incomeType, b.time, b.title, b.isHelp
                        );
                        bean.setSharedPlanName(b.sharedPlanName);
                        bean.setPhotos(b.photos);
                        bean.setReceipts(b.receipts);
                        if (b.incomeType == 1) income += b.amount; else expense += b.amount;
                        String key = String.format(Locale.getDefault(), "%04d-%02d-%02d", y, m, d);
                        List<BillBean> bucket = grouped.get(key);
                        if (bucket == null) {
                            bucket = new java.util.ArrayList<>();
                            grouped.put(key, bucket);
                        }
                        bucket.add(bean);
                    } catch (Exception ignored) {}
                }
                searchDisplayItems.clear();
                for (java.util.Map.Entry<String, List<BillBean>> entry : grouped.entrySet()) {
                    java.util.Map<String, List<BillBean>> single = new java.util.LinkedHashMap<>();
                    single.put(entry.getKey(), entry.getValue());
                    searchDisplayItems.add(single);
                }
                if (billAdapter != null) {
                    billAdapter.submitItems(searchDisplayItems);
                }
                if (tvBillSearchSummary != null) {
                    tvBillSearchSummary.setVisibility(View.VISIBLE);
                    tvBillSearchSummary.setText(String.format(Locale.US,
                            "跨月找到 %d 笔 · 支出 ¥%.2f · 收入 ¥%.2f", rows.size(), expense, income));
                }
                if (llEmptyState != null) {
                    llEmptyState.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
                }
                if (rvBillList != null) {
                    rvBillList.setVisibility(rows.isEmpty() ? View.GONE : View.VISIBLE);
                }
            }

            @Override
            public void onError(String message) {
                if (!isAdded() || !isSearchMode || seq != searchSeq) return;
                if (tvBillSearchSummary != null) {
                    tvBillSearchSummary.setVisibility(View.VISIBLE);
                    tvBillSearchSummary.setText("搜索失败：" + (message != null ? message : "请稍后重试"));
                }
            }
        });
    }

    private void updateBalanceSummary() {
        if (tvBalanceAmount != null) {
            tvBalanceAmount.setText(formatSummaryAmount(latestIncome - latestExpense));
        }
        renderHomeBudgetCard();
        syncDesktopWidgetSnapshot();
    }

    private String homeBudgetCacheKey(int year, int month) {
        if (getContext() == null) return "";
        return "budget_snap_" + UserInfoManager.getCurrentUserId(getContext()) + "_" + year + "_" + month;
    }

    private void loadHomeBudget() {
        if (getContext() == null || !UserInfoManager.isUserLoggedIn(getContext())) {
            currentBudgetSnapshot = null;
            renderHomeBudgetCard();
            return;
        }
        final int reqYear = currentYear;
        final int reqMonth = currentMonth;
        final int seq = ++budgetLoadSeq;

        String cacheKey = homeBudgetCacheKey(reqYear, reqMonth);
        String cachedJson = DataLocalCache.get(getContext(), cacheKey);
        if (cachedJson != null && !cachedJson.isEmpty()) {
            try {
                FinanceModels.BudgetSnapshot cached = budgetGson.fromJson(cachedJson, FinanceModels.BudgetSnapshot.class);
                if (cached != null && cached.year == reqYear && cached.month == reqMonth) {
                    currentBudgetSnapshot = cached;
                    renderHomeBudgetCard();
                }
            } catch (Exception ignored) {
            }
        }

        BudgetApiClient.get(getContext(), reqYear, reqMonth, new BudgetApiClient.BudgetCallback() {
            @Override
            public void onSuccess(FinanceModels.BudgetSnapshot loaded) {
                if (!isAdded() || getContext() == null || seq != budgetLoadSeq) return;
                currentBudgetSnapshot = loaded;
                DataLocalCache.put(getContext(), cacheKey, budgetGson.toJson(loaded));
                double totalYuan = (loaded != null && loaded.total != null && loaded.total.amount > 0.0)
                        ? loaded.total.amount : 0.0;
                WidgetSnapshotStore.updateMonthlyBudget(getContext(), reqYear, reqMonth, totalYuan);
                renderHomeBudgetCard();
            }

            @Override
            public void onError(ApiError error) {
                // 静默保留本地缓存，避免首页弱网弹 Toast 打扰用户
            }
        });
    }

    private void renderHomeBudgetCard() {
        if (llHomeBudgetCard == null || getContext() == null) return;
        boolean loggedIn = UserInfoManager.isUserLoggedIn(getContext());
        if (!loggedIn || isSearchMode || currentBudgetSnapshot == null
                || currentBudgetSnapshot.year != currentYear
                || currentBudgetSnapshot.month != currentMonth
                || currentBudgetSnapshot.total == null
                || currentBudgetSnapshot.total.amountFen() <= 0L) {
            llHomeBudgetCard.setVisibility(View.GONE);
            return;
        }
        long limitFen = currentBudgetSnapshot.total.amountFen();
        long liveUsedFen = Math.round(Math.max(0.0, latestExpense) * 100.0);
        long usedFen = (displayItems != null && !displayItems.isEmpty())
                ? liveUsedFen : Math.max(liveUsedFen, currentBudgetSnapshot.total.usedFen);
        HomeBudgetMath.Summary summary = HomeBudgetMath.compute(
                limitFen, usedFen, currentBudgetSnapshot.isShared(), currentYear, currentMonth);
        if (summary == null) {
            llHomeBudgetCard.setVisibility(View.GONE);
            return;
        }
        llHomeBudgetCard.setVisibility(View.VISIBLE);

        if (tvHomeBudgetScope != null) {
            tvHomeBudgetScope.setText(summary.shared ? "共享" : "个人");
            tvHomeBudgetScope.setBackgroundResource(summary.shared
                    ? R.drawable.bg_diary_pill_emerald_soft : R.drawable.bg_fin_kpi_tile);
            tvHomeBudgetScope.setTextColor(ContextCompat.getColor(getContext(),
                    summary.shared ? R.color.brand_green_deep : R.color.text_muted));
        }
        int toneColorRes = summary.tone == HomeBudgetMath.Tone.OVER
                ? R.color.expense_red
                : (summary.tone == HomeBudgetMath.Tone.WARN ? R.color.income_orange : R.color.brand_green_deep);
        int toneColor = ContextCompat.getColor(getContext(), toneColorRes);
        if (tvHomeBudgetStatus != null) {
            tvHomeBudgetStatus.setText(summary.statusLabel);
            tvHomeBudgetStatus.setTextColor(toneColor);
            tvHomeBudgetStatus.setBackgroundResource(summary.tone == HomeBudgetMath.Tone.OVER
                    ? R.drawable.bg_fin_kpi_tile
                    : (summary.tone == HomeBudgetMath.Tone.WARN
                            ? R.drawable.bg_fin_kpi_tile
                            : R.drawable.bg_diary_pill_emerald_soft));
        }
        if (tvHomeBudgetHeadline != null) {
            tvHomeBudgetHeadline.setText(summary.headlineText);
            tvHomeBudgetHeadline.setTextColor(toneColor);
        }
        if (tvHomeBudgetDetail != null) {
            tvHomeBudgetDetail.setText(summary.detailText);
        }
        if (flHomeBudgetTrack != null && vHomeBudgetFill != null) {
            vHomeBudgetFill.setBackgroundResource(summary.tone == HomeBudgetMath.Tone.OVER
                    ? R.drawable.bg_fin_fill_over
                    : (summary.tone == HomeBudgetMath.Tone.WARN
                            ? R.drawable.bg_fin_fill_warn
                            : R.drawable.bg_fin_fill));
            final int barPct = summary.barPercent;
            flHomeBudgetTrack.post(() -> {
                if (flHomeBudgetTrack == null || vHomeBudgetFill == null) return;
                int w = flHomeBudgetTrack.getWidth();
                if (w <= 0) return;
                ViewGroup.LayoutParams lp = vHomeBudgetFill.getLayoutParams();
                lp.width = Math.max(0, w * barPct / 100);
                vHomeBudgetFill.setLayoutParams(lp);
            });
        }
    }

    private void syncDesktopWidgetSnapshot() {
        if (getContext() == null) return;
        int count = 0;
        java.util.List<BillBean> flatBills = new java.util.ArrayList<>();
        if (displayItems != null) {
            for (Object item : displayItems) {
                if (item instanceof java.util.Map<?, ?>) {
                    for (Object value : ((java.util.Map<?, ?>) item).values()) {
                        if (value instanceof List<?>) {
                            List<?> dayList = (List<?>) value;
                            count += dayList.size();
                            for (Object row : dayList) {
                                if (row instanceof BillBean) {
                                    flatBills.add((BillBean) row);
                                }
                            }
                        }
                    }
                }
            }
        }
        com.example.couplecredit.widget.WidgetSnapshotStore.updateMonthlyBills(
                getContext(), currentYear, currentMonth, latestExpense, latestIncome, count);
        if (!flatBills.isEmpty()) {
            int uid = com.example.couplecredit.utils.UserInfoManager.getCurrentUserId(getContext());
            com.example.couplecredit.utils.BillQuickTemplates.seedFromBills(getContext(), uid, flatBills);
        }
    }

    private void updateBillCount() {
        if (tvBillCount == null) {
            return;
        }
        if (viewModel != null && !Boolean.TRUE.equals(viewModel.getIsLoggedIn().getValue())) {
            tvBillCount.setVisibility(View.GONE);
            return;
        }
        int count = 0;
        if (displayItems != null) {
            for (Object item : displayItems) {
                if (item instanceof java.util.Map<?, ?>) {
                    for (Object value : ((java.util.Map<?, ?>) item).values()) {
                        if (value instanceof List<?>) {
                            count += ((List<?>) value).size();
                        }
                    }
                }
            }
        }
        tvBillCount.setVisibility(View.VISIBLE);
        tvBillCount.setText(count + " 笔账单");
        syncDesktopWidgetSnapshot();
    }

    private static CharSequence formatSummaryAmount(double amount) {
        boolean negative = amount < -0.005;
        double abs = Math.abs(amount) < 0.005 ? 0.0 : Math.abs(amount);
        String text = String.format(java.util.Locale.US, "%s%.2f", negative ? "-¥" : "¥", abs);
        android.text.SpannableString span = new android.text.SpannableString(text);
        int currencyIndex = negative ? 1 : 0;
        span.setSpan(new android.text.style.RelativeSizeSpan(0.74f), currencyIndex, currencyIndex + 1,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int dot = text.indexOf('.');
        if (dot > 0) {
            span.setSpan(new android.text.style.RelativeSizeSpan(0.78f), dot, text.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return span;
    }

    private void openAddBillTab() {
        MainActivity mainActivity = (MainActivity) getActivity();
        if (mainActivity == null) {
            return;
        }
        HeadFragment headFragment = mainActivity.getHeadFragment();
        if (headFragment != null) {
            headFragment.switchToAddBillTab();
        }
    }

    private void openReportFragment(String type) {
        MainActivity mainActivity = (MainActivity) getActivity();
        if (mainActivity == null) {
            return;
        }
        HeadFragment headFragment = mainActivity.getHeadFragment();
        if (headFragment == null) {
            return;
        }
        // switchToReportTab 内部会同步懒创建 ReportFragment，确保 getReportFragment() 非 null
        headFragment.switchToReportTab();
        com.example.couplecredit.fragment.ReportFragment reportFragment = headFragment.getReportFragment();
        if (reportFragment != null) {
            reportFragment.updateDisplay(currentYear, currentMonth, type);
        }
    }

    public void refreshBillData() {
        if (getContext() != null && viewModel != null) {
            viewModel.refreshCurrentMonth();
            currentYear = viewModel.getCurrentYear();
            currentMonth = viewModel.getCurrentMonth();
            loadHomeBudget();
        }
    }

    private void showDatePickerDialog() {
        if (viewModel != null) {
            BillUtils.showDatePickerDialog(getContext(), viewModel.getCurrentYear(), viewModel.getCurrentMonth(),
                    (selectedYear, selectedMonth) -> {
                        viewModel.setYearMonth(selectedYear, selectedMonth);
                        currentYear = selectedYear;
                        currentMonth = selectedMonth;
                        currentBudgetSnapshot = null;
                        renderHomeBudgetCard();
                        loadHomeBudget();
                    });
        }
    }

    public void processDialog(BillBean bill) {
        double fare = bill.getFare();
        String incomeType = bill.getIncomeType() == 1 ? "收入" : "支出";
        String categoryName = bill.getCategoryName();
        String date = String.format("%04d-%02d-%02d", bill.getYear(), bill.getMonth(), bill.getDay());

        dialogView = LayoutInflater.from(getContext()).inflate(R.layout.dialog_layout, null);
        mDialog = new MaterialAlertDialogBuilder(requireContext())
                .setTitle("账单详情")
                .setView(dialogView)
                .create();
        mDialog.show();
        com.example.couplecredit.widget.liquid.LiquidWindowStyler.applyLiquidDialogStyle(mDialog, 0xFF07C160);

        ImageView ivCategoryIcon = dialogView.findViewById(R.id.iv_category_icon);
        TextView tvCategoryName = dialogView.findViewById(R.id.tv_category_name);
        TextView tvDate = dialogView.findViewById(R.id.tv_date);
        TextView tvFare = dialogView.findViewById(R.id.tv_fare);
        TextView tvNoteContent = dialogView.findViewById(R.id.tv_note_content);
        EditText etFare = dialogView.findViewById(R.id.et_fare);
        EditText etNoteContent = dialogView.findViewById(R.id.et_note_content);
        Spinner spinnerCategory = dialogView.findViewById(R.id.spinner_bill_category);
        Button btnDelete = dialogView.findViewById(R.id.btn_delete);
        Button btnEdit = dialogView.findViewById(R.id.btn_edit);
        ImageButton btnConfirm = dialogView.findViewById(R.id.btn_confirm);
        ImageButton btnCancel = dialogView.findViewById(R.id.btn_cancel);
        LinearLayout llNoteCard = dialogView.findViewById(R.id.ll_note_card);
        com.example.couplecredit.view.BillImageStripView imageStrip = dialogView.findViewById(R.id.bill_image_strip);

        // 账单图片：弹窗初始为查看态，进入编辑后允许增删
        dialogImageStrip = imageStrip;
        dialogBill = bill;
        if (imageStrip != null) {
            imageStrip.setEditMode(false);
            imageStrip.setImages(bill.getPhotos(), bill.getReceipts());
            imageStrip.setOnPickImageListener(type -> {
                pendingImageType = type;
                ensureMediaPermissionThenPick();
            });
        }

        // 初始化种类 Spinner
        boolean isExpense = bill.getIncomeType() != 1;
        List<String> categories = CategoryIconMapper.getCategoriesByType(isExpense);
        ArrayAdapter<String> categoryAdapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_item, categories);
        categoryAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        if (spinnerCategory != null) {
            spinnerCategory.setAdapter(categoryAdapter);
            int idx = categories.indexOf(categoryName);
            spinnerCategory.setSelection(idx >= 0 ? idx : 0);
        }

        if (ivCategoryIcon != null) {
            int iconResId = CategoryIconMapper.getIconForCategory(categoryName);
            ivCategoryIcon.setImageResource(iconResId);
            ivCategoryIcon.setBackground(null);
        }
        if (tvCategoryName != null) {
            tvCategoryName.setText(incomeType + "-" + categoryName);
        }
        if (tvDate != null) {
            tvDate.setText(date);
        }
        if (tvFare != null) {
            tvFare.setText("￥ " + String.format("%.2f", fare));
        }
        if (etFare != null) {
            etFare.setText("￥" + String.format("%.2f", fare));
        }

        String noteTitle = bill.getTitle();
        if (noteTitle != null && !noteTitle.trim().isEmpty() && !noteTitle.equals(categoryName)) {
            if (llNoteCard != null) {
                llNoteCard.setVisibility(View.VISIBLE);
            }
            if (tvNoteContent != null) {
                tvNoteContent.setText(noteTitle);
            }
            if (etNoteContent != null) {
                etNoteContent.setText(noteTitle);
            }
        } else if (llNoteCard != null) {
            llNoteCard.setVisibility(View.GONE);
        }

        if (btnDelete != null) {
            btnDelete.setOnClickListener(v -> showWarningDialog(bill));
        }
        if (btnEdit != null) {
            btnEdit.setOnClickListener(v -> {
                BillUtils.enterEditMode(getContext(), mDialog, tvDate, tvFare, tvNoteContent,
                        etFare, etNoteContent, btnEdit, btnDelete, btnConfirm, btnCancel, tvCategoryName, spinnerCategory);
                if (imageStrip != null) {
                    imageStrip.setEditMode(true);
                }
            });
        }
        if (btnConfirm != null) {
            btnConfirm.setOnClickListener(v -> {
                if (imageStrip != null && imageStrip.isUploading()) {
                    Toast.makeText(requireContext(), "图片还在上传，请稍候再保存", Toast.LENGTH_SHORT).show();
                    return;
                }
                String currentDate = tvDate.getText().toString();
                String fareText = etFare.getText().toString();
                String normalizedFare = fareText == null ? "" : fareText.trim();
                if (normalizedFare.startsWith("￥") || normalizedFare.startsWith("¥")) {
                    normalizedFare = normalizedFare.substring(1).trim();
                }
                if (TextUtils.isEmpty(normalizedFare)) {
                    Toast.makeText(requireContext(), "请输入金额", Toast.LENGTH_SHORT).show();
                    return;
                }
                final double currentFare;
                try {
                    currentFare = Double.parseDouble(normalizedFare);
                } catch (NumberFormatException e) {
                    Toast.makeText(requireContext(), "金额格式不正确", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (Double.isNaN(currentFare) || Double.isInfinite(currentFare) || currentFare <= 0) {
                    Toast.makeText(requireContext(), "金额必须大于 0", Toast.LENGTH_SHORT).show();
                    return;
                }
                String currentNoteContent = etNoteContent.getText().toString();
                String currentTime = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
                String selectedCategory = (spinnerCategory != null && spinnerCategory.getSelectedItem() != null)
                        ? spinnerCategory.getSelectedItem().toString() : null;

                BillUtils.updateBill(getContext(), bill, currentDate, currentFare, currentNoteContent, currentTime, selectedCategory, null,
                        imageStrip != null ? imageStrip.getPhotos() : null,
                        imageStrip != null ? imageStrip.getReceipts() : null,
                        new BillUtils.UpdateBillCallback() {
                    @Override
                    public void onUpdateSuccess(int rowsAffected) {
                        if (getActivity() != null) {
                            getActivity().runOnUiThread(() -> {
                                if (rowsAffected > 0) {
                                    // 本地同步图片状态，避免等列表刷新前仍显示旧数据
                                    bill.setPhotos(imageStrip != null ? imageStrip.getPhotos() : null);
                                    bill.setReceipts(imageStrip != null ? imageStrip.getReceipts() : null);
                                    refreshBillData();
                                    if (getActivity() instanceof MainActivity) {
                                        HeadFragment hf = ((MainActivity) getActivity()).getHeadFragment();
                                        com.example.couplecredit.fragment.ReportFragment rf = hf != null ? hf.getReportFragment() : null;
                                        if (rf != null) { rf.refreshChartData(); }
                                    }
                                    BillUtils.exitEditMode(mDialog, tvDate, tvFare, tvNoteContent,
                                            etFare, etNoteContent, btnEdit, btnDelete, btnConfirm, btnCancel,
                                            tvCategoryName, spinnerCategory, incomeType);
                                    if (imageStrip != null) {
                                        imageStrip.setEditMode(false);
                                    }
                                    mDialog.dismiss();
                                }
                            });
                        }
                    }

                    @Override
                    public void onUpdateError(String error) {
                        if (getActivity() != null) {
                            getActivity().runOnUiThread(() -> Log.e("ClassicModelFragment", "更新账单失败: " + error));
                        }
                    }
                });
            });
        }
        if (btnCancel != null) {
            btnCancel.setOnClickListener(v -> {
                if (etFare != null) {
                    etFare.setText("￥" + String.format("%.2f", fare));
                }
                if (etNoteContent != null) {
                    etNoteContent.setText(noteTitle != null ? noteTitle : "");
                }
                if (tvFare != null) {
                    tvFare.setText("￥ " + String.format("%.2f", fare));
                }
                if (tvNoteContent != null) {
                    tvNoteContent.setText(noteTitle != null ? noteTitle : "");
                }
                if (spinnerCategory != null) {
                    int idx = categories.indexOf(categoryName);
                    spinnerCategory.setSelection(idx >= 0 ? idx : 0);
                }
                if (imageStrip != null) {
                    // 取消编辑：还原为该账单原有的图片并回到查看态
                    imageStrip.setImages(bill.getPhotos(), bill.getReceipts());
                    imageStrip.setEditMode(false);
                }
                BillUtils.exitEditMode(mDialog, tvDate, tvFare, tvNoteContent,
                        etFare, etNoteContent, btnEdit, btnDelete, btnConfirm, btnCancel, tvCategoryName, spinnerCategory, incomeType);
            });
        }
    }

    private void showWarningDialog(BillBean bill) {
        com.example.couplecredit.utils.DialogHelper.showConfirm(
                requireContext(),
                "删除这条账单？",
                "删除后将无法恢复，关联的小钱包余额会自动同步回滚。",
                "确认删除",
                "取消",
                com.example.couplecredit.utils.DialogHelper.SilkTone.DANGER,
                () -> BillUtils.deleteBill(getContext(), bill, new BillUtils.DeleteBillCallback() {
                    @Override
                    public void onDeleteSuccess(int rowsDeleted) {
                        if (getActivity() != null) {
                            getActivity().runOnUiThread(() -> {
                                if (rowsDeleted > 0) {
                                    refreshBillData();
                                    if (getActivity() instanceof MainActivity) {
                                        HeadFragment hf = ((MainActivity) getActivity()).getHeadFragment();
                                        com.example.couplecredit.fragment.ReportFragment rf = hf != null ? hf.getReportFragment() : null;
                                        if (rf != null) { rf.refreshChartData(); }
                                    }
                                    if (mDialog != null) {
                                        mDialog.dismiss();
                                    }
                                }
                            });
                        }
                    }

                    @Override
                    public void onDeleteError(String error) {
                        if (getActivity() != null) {
                            getActivity().runOnUiThread(() -> Log.e("ClassicModelFragment", "删除账单失败: " + error));
                        }
                    }
                }));
    }

    private void showLoginPrompt() {
        if (tvLoginPrompt != null) {
            tvLoginPrompt.setVisibility(View.VISIBLE);
        }
        if (rvBillList != null) {
            rvBillList.setVisibility(View.GONE);
        }
    }

    private void updateEmptyState() {
        if (llEmptyState == null || rvBillList == null || viewModel == null) {
            return;
        }
        boolean loggedIn = Boolean.TRUE.equals(viewModel.getIsLoggedIn().getValue());
        boolean empty = displayItems == null || displayItems.isEmpty();
        llEmptyState.setVisibility(loggedIn && empty ? View.VISIBLE : View.GONE);
        if (loggedIn) {
            rvBillList.setVisibility(empty ? View.GONE : View.VISIBLE);
        }
    }

    private void hideLoginPrompt() {
        if (tvLoginPrompt != null) {
            tvLoginPrompt.setVisibility(View.GONE);
        }
        if (rvBillList != null) {
            rvBillList.setVisibility(View.VISIBLE);
        }
    }

    @Override
    public void onItemClick(View view, int position, BillBean bill) {
        processDialog(bill);
    }
}
