package com.example.couplecredit.activity;


import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.couplecredit.model.BillBean;
import com.example.couplecredit.R;
import com.example.couplecredit.adapter.BillAdapter;
import com.example.couplecredit.adapter.ReportBillAdapter;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.api.ApiError;
import com.example.couplecredit.api.BillCategoryAssignments;
import com.example.couplecredit.api.CategoryApiClient;
import com.example.couplecredit.api.FinanceModels;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.utils.BillUtils;
import com.example.couplecredit.utils.CategoryIconMapper;
import com.example.couplecredit.utils.DataRefreshBus;
import com.example.couplecredit.utils.ReportBillListLogic;
import com.example.couplecredit.utils.ReportMemberContext;
import com.example.couplecredit.view.BillImageStripView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

public class CategoriesBillViewActivity extends AppCompatActivity {
    public static final String EXTRA_REPORT_REDESIGN = "reportRedesign";
    public static final String EXTRA_REPORT_INCOME_TYPE = "reportIncomeType";
    public static final String EXTRA_REPORT_MEMBER_FILTER = "reportMemberFilter";
    public static final String EXTRA_REPORT_USER_ROLE = "reportUserRole";

    private RecyclerView rvBillList;
    private RecyclerView.Adapter<RecyclerView.ViewHolder> billAdapter;
    private List<Object> displayItems; // 混合数据：String(日期) 和 BillBean
    private List<BillBean> billItems;
    private AlertDialog mDialog;
    private View dialogView;
    private String categoryName;
    private int filterYear;
    private int filterMonth;
    private boolean reportRedesign;
    private int reportIncomeType;
    private int reportUserRole;
    private String reportMemberFilter;
    private ReportMemberContext reportMemberContext = ReportMemberContext.unresolved();
    private boolean reportRoleLookupFailed;
    private long reportLoadGeneration;
    private BillImageStripView dialogImageStrip;
    private Runnable reportDetailWindowCleanup;
    private int pendingImageType = BillImageStripView.TYPE_PHOTO;

    private final ActivityResultLauncher<Intent> imagePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null
                        && result.getData().getData() != null && dialogImageStrip != null) {
                    dialogImageStrip.onImagePicked(result.getData().getData(), pendingImageType);
                }
            });

    private final ActivityResultLauncher<String> mediaPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    launchImagePicker();
                } else {
                    Toast.makeText(this, "需要存储权限才能选择图片", Toast.LENGTH_SHORT).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        reportRedesign = getIntent().getBooleanExtra(EXTRA_REPORT_REDESIGN, false);
        reportIncomeType = getIntent().getIntExtra(EXTRA_REPORT_INCOME_TYPE, 0);
        reportUserRole = getIntent().getIntExtra(EXTRA_REPORT_USER_ROLE, -1);
        reportMemberContext = ReportMemberContext.forCoupleRole(reportUserRole);
        reportMemberFilter = getIntent().getStringExtra(EXTRA_REPORT_MEMBER_FILTER);
        if (reportMemberFilter == null) reportMemberFilter = ReportBillListLogic.FILTER_ALL;
        if (reportRedesign) {
            getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        setContentView(reportRedesign ? R.layout.report_redesign_activity_category_bills
                : R.layout.activity_categories_bill_view);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });
        categoryName = getIntent().getStringExtra("categoryName");
        if (categoryName == null) {
            categoryName = "全部"; // 默认值
        }
        filterYear = getIntent().getIntExtra("year", 0);
        filterMonth = getIntent().getIntExtra("month", 0);

        Log.d("CategoriesBillViewActivity", "接收到参数 - 分类: " + categoryName + ", 年份: "
                + filterYear + ", 月份: " + filterMonth + ", 报表筛选: " + reportMemberFilter);

        rvBillList = findViewById(R.id.rv_catebill_list);
        LinearLayoutManager layoutManager = new LinearLayoutManager(this);
        layoutManager.setOrientation(LinearLayoutManager.VERTICAL);
        rvBillList.setLayoutManager(layoutManager);
        displayItems = new ArrayList<>();
        if (reportRedesign) {
            billAdapter = new ReportBillAdapter(this, displayItems, reportMemberContext,
                    this::processDialog);
            setupReportHeader();
        } else {
            billAdapter = new BillAdapter(this, displayItems, (view, position, bill) -> processDialog(bill));
        }
        rvBillList.setAdapter(billAdapter);
        getCategoryBill();
    }

    private void setupReportHeader() {
        ImageView icon = findViewById(R.id.iv_report_category_icon);
        TextView name = findViewById(R.id.tv_report_category_name);
        TextView totalLabel = findViewById(R.id.tv_report_total_label);
        icon.setImageResource(getIconForCategory(categoryName));
        name.setText(categoryName);
        updateReportFilterCaption();
        totalLabel.setText(reportIncomeType == 1 ? "分类总收入" : "分类总支出");
        findViewById(R.id.btn_report_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_report_retry).setOnClickListener(v -> getCategoryBill());
    }

    private void updateReportFilterCaption() {
        TextView caption = findViewById(R.id.tv_report_filter_caption);
        String text = filterYear + "年" + filterMonth + "月 · "
                + (reportIncomeType == 1 ? "收入" : "支出") + " · "
                + ReportBillListLogic.memberLabel(reportMemberFilter);
        if (reportRoleLookupFailed) text += " · 成员身份未确认，点此重试";
        caption.setText(text);
        if (reportRoleLookupFailed) {
            caption.setOnClickListener(v -> getCategoryBill());
        } else {
            caption.setOnClickListener(null);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 旧入口保留原生命周期；报表选图/权限弹窗不能把编辑中的 Activity 结束。
        if (!reportRedesign) finish();
    }

    @Override
    protected void onDestroy() {
        reportLoadGeneration++;
        if (reportDetailWindowCleanup != null) {
            reportDetailWindowCleanup.run();
            reportDetailWindowCleanup = null;
        }
        if (reportRedesign && dialogImageStrip != null) {
            dialogImageStrip.invalidatePendingUploads();
            dialogImageStrip = null;
        }
        super.onDestroy();
    }
    
    private BillBean toBillBean(AuthApiModels.BillData bill) {
        String dateStr = bill.date;
        if (dateStr != null && dateStr.contains("T")) {
            dateStr = dateStr.substring(0, 10);
        }
        if (dateStr == null || dateStr.isEmpty()) {
            dateStr = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(new java.util.Date());
        }
        String[] dateParts = dateStr.split("-");
        int year = Integer.parseInt(dateParts[0]);
        int month = Integer.parseInt(dateParts[1]);
        int day = Integer.parseInt(dateParts[2]);
        String billCategoryName = bill.category != null && bill.category.name != null
                ? bill.category.name : bill.type;
        BillBean bean = new BillBean(
                bill.billId,
                bill.amount,
                year,
                month,
                day,
                bill.owner,
                bill.userId,
                billCategoryName,
                "",
                getIconForCategory(billCategoryName),
                bill.incomeType,
                bill.time,
                bill.title,
                bill.isHelp
        );
        bean.setSharedPlanName(bill.sharedPlanName);
        bean.setCategoryId(bill.categoryId);
        bean.setCategoryStatus(bill.category == null ? null : bill.category.status);
        bean.setRelationshipId(bill.relationshipId);
        bean.setPhotos(bill.photos);
        bean.setReceipts(bill.receipts);
        return bean;
    }

    private void getCategoryBill() {
        if (reportRedesign) showReportLoading();
        final long generation = ++reportLoadGeneration;
        UserInfoManager.getCurrentUserInfo(this, new UserInfoManager.UserInfoCallback() {
            @Override
            public void onUserInfoLoaded(int userId, String username, Integer relationshipId) {
                if (!isCurrentLoad(generation)) return;
                int queryYear = filterYear > 0 ? filterYear : new Date().getYear() + 1900;
                int queryMonth = filterMonth > 0 ? filterMonth : new Date().getMonth() + 1;
                if (reportRedesign && !reportMemberContext.isResolved()) {
                    resolveReportMemberContext(userId, queryYear, queryMonth, generation);
                } else {
                    queryCategoryBills(userId, queryYear, queryMonth, generation);
                }
            }

            @Override
            public void onError(String error) {
                runOnUiThread(() -> {
                    if (isCurrentLoad(generation)) handleLoadFailure("获取用户信息失败: " + error);
                });
            }
        });
    }

    private boolean isCurrentLoad(long generation) {
        return generation == reportLoadGeneration && !isFinishing() && !isDestroyed();
    }

    private void resolveReportMemberContext(int userId, int year, int month, long generation) {
        AuthApiClient.getCoupleRole(this, userId, new AuthApiClient.CoupleRoleCallback() {
            @Override
            public void onResult(boolean hasRelationship, int role, int relationshipId) {
                if (!isCurrentLoad(generation)) return;
                ReportMemberContext context = hasRelationship
                        ? ReportMemberContext.forCoupleRole(role)
                        : ReportMemberContext.withoutRelationship();
                if (!context.isResolved()) {
                    onError("成员角色无效");
                    return;
                }
                reportMemberContext = context;
                reportRoleLookupFailed = false;
                ((ReportBillAdapter) billAdapter).setMemberContext(context);
                updateReportFilterCaption();
                queryCategoryBills(userId, year, month, generation);
            }

            @Override
            public void onError(String error) {
                if (!isCurrentLoad(generation)) return;
                reportRoleLookupFailed = true;
                updateReportFilterCaption();
                if (reportMemberContext.canFilter(reportMemberFilter)) {
                    // All/shared do not require a self/partner identity. Use neutral labels,
                    // retain the requested scope, and expose a retry in the caption.
                    queryCategoryBills(userId, year, month, generation);
                } else {
                    handleLoadFailure("无法确认成员身份: " + error);
                    ((TextView) findViewById(R.id.tv_report_status))
                            .setText("暂时无法确认成员身份，请重试");
                    ((TextView) findViewById(R.id.tv_report_bill_count)).setText("成员身份未确认");
                }
            }
        });
    }

    private void queryCategoryBills(int userId, int queryYear, int queryMonth, long generation) {
        AuthApiClient.queryBills(this, userId, queryYear, queryMonth, new AuthApiClient.BillsQueryCallback() {
            @Override
            public void onSuccess(AuthApiModels.BillsQueryResponse response) {
                runOnUiThread(() -> {
                    if (!isCurrentLoad(generation)) return;
                    List<BillBean> bills = new ArrayList<>();
                    if (response != null && response.data != null && response.data.bills != null) {
                        for (AuthApiModels.BillData bill : response.data.bills) {
                            if (bill == null) continue;
                            if (reportRedesign) {
                                if (!ReportBillListLogic.matches(bill, categoryName, reportIncomeType,
                                        ReportBillListLogic.FILTER_ALL, -1)
                                        || !reportMemberContext.matches(bill.owner, reportMemberFilter)) {
                                    continue;
                                }
                            } else if (!"全部".equals(categoryName) && !categoryName.equals(bill.type)) {
                                continue;
                            }
                            try {
                                bills.add(toBillBean(bill));
                            } catch (Exception e) {
                                Log.e("CategoriesBillViewActivity", "解析账单失败: " + e.getMessage(), e);
                            }
                        }
                    }
                    processBillResults(bills);
                });
            }

            @Override
            public void onError(String error) {
                runOnUiThread(() -> {
                    if (isCurrentLoad(generation)) handleLoadFailure("查询账单失败: " + error);
                });
            }
        });
    }

    private void submitDisplayItems() {
        if (billAdapter instanceof ReportBillAdapter) {
            ((ReportBillAdapter) billAdapter).submitItems(displayItems);
        } else if (billAdapter instanceof BillAdapter) {
            ((BillAdapter) billAdapter).submitItems(displayItems);
        } else if (billAdapter != null) {
            billAdapter.notifyDataSetChanged();
        }
    }

    private void handleLoadFailure(String error) {
        Log.e("CategoriesBillViewActivity", error);
        displayItems.clear();
        submitDisplayItems();
        if (!reportRedesign) return;
        rvBillList.setVisibility(View.GONE);
        findViewById(R.id.report_status_group).setVisibility(View.VISIBLE);
        findViewById(R.id.report_loading).setVisibility(View.GONE);
        findViewById(R.id.btn_report_retry).setVisibility(View.VISIBLE);
        ((TextView) findViewById(R.id.tv_report_status)).setText("账单加载失败，请重试");
        ((TextView) findViewById(R.id.tv_report_total_amount)).setText("—");
        ((TextView) findViewById(R.id.tv_report_bill_count)).setText("加载失败");
    }

    private void showReportLoading() {
        rvBillList.setVisibility(View.GONE);
        findViewById(R.id.report_status_group).setVisibility(View.VISIBLE);
        findViewById(R.id.report_loading).setVisibility(View.VISIBLE);
        findViewById(R.id.btn_report_retry).setVisibility(View.GONE);
        ((TextView) findViewById(R.id.tv_report_status)).setText("正在加载账单…");
        ((TextView) findViewById(R.id.tv_report_total_amount)).setText("—");
        ((TextView) findViewById(R.id.tv_report_bill_count)).setText("正在加载");
    }

    private void processBillResults(List<BillBean> results) {
        displayItems.clear();
        billItems = new ArrayList<>();

        Map<String, List<BillBean>> dateGroups = new HashMap<>();

        for (BillBean bill : results) {
            billItems.add(bill);
            String date = String.format(Locale.getDefault(), "%04d-%02d-%02d", bill.getYear(), bill.getMonth(), bill.getDay());
            if (!dateGroups.containsKey(date)) {
                dateGroups.put(date, new ArrayList<>());
            }
            dateGroups.get(date).add(bill);
        }

        List<String> sortedDates = new ArrayList<>(dateGroups.keySet());
        sortedDates.sort((d1, d2) -> d2.compareTo(d1));

        for (String date : sortedDates) {
            List<BillBean> billsForDate = dateGroups.get(date);
            billsForDate.sort((b1, b2) -> Long.compare(b2.getBillId(), b1.getBillId()));
            Map<String, List<BillBean>> dateGroup = new HashMap<>();
            dateGroup.put(date, billsForDate);
            displayItems.add(dateGroup);
        }

        submitDisplayItems();
        if (reportRedesign) updateReportSummary();
    }

    private void updateReportSummary() {
        TextView total = findViewById(R.id.tv_report_total_amount);
        TextView count = findViewById(R.id.tv_report_bill_count);
        total.setText(ReportBillListLogic.formatMoney(ReportBillListLogic.sum(billItems)));
        count.setText("共 " + billItems.size() + " 笔账单");
        boolean empty = billItems.isEmpty();
        rvBillList.setVisibility(empty ? View.GONE : View.VISIBLE);
        findViewById(R.id.report_status_group).setVisibility(empty ? View.VISIBLE : View.GONE);
        findViewById(R.id.report_loading).setVisibility(View.GONE);
        findViewById(R.id.btn_report_retry).setVisibility(View.GONE);
        ((TextView) findViewById(R.id.tv_report_status)).setText("当前筛选暂无账单");
    }


    public void processDialog(BillBean bill){
        final int openedUserId = UserInfoManager.getCurrentUserId(this);
        final String openedBaseUrl = ApiConfigManager.getBaseUrl(this);
        double fare = bill.getFare();
        String incomeType = bill.getIncomeType() == 1 ? "收入" : "支出";
        String billCategoryName = bill.getCategoryName();
        String date = String.format(Locale.getDefault(), "%04d-%02d-%02d",
                bill.getYear(), bill.getMonth(), bill.getDay());

        dialogView = getLayoutInflater().inflate(reportRedesign
                ? R.layout.report_redesign_dialog_bill_detail : R.layout.dialog_layout, null);
        MaterialAlertDialogBuilder dialogBuilder;
        if (reportRedesign) {
            dialogBuilder = new MaterialAlertDialogBuilder(this, R.style.ReportRedesignDetailDialogTheme)
                    .setBackground(new ColorDrawable(Color.TRANSPARENT))
                    .setBackgroundInsetStart(0).setBackgroundInsetEnd(0)
                    .setBackgroundInsetTop(0).setBackgroundInsetBottom(0);
        } else {
            dialogBuilder = new MaterialAlertDialogBuilder(this);
        }
        dialogBuilder.setView(dialogView);
        if (!reportRedesign) dialogBuilder.setTitle("账单详情");
        mDialog = dialogBuilder.create();
        mDialog.show();
        if (!reportRedesign) {
            com.example.couplecredit.widget.liquid.LiquidWindowStyler.applyLiquidDialogStyle(mDialog);
        }
        final Runnable detailWindowCleanup = reportRedesign
                ? configureReportDetailDialogWindow(mDialog, dialogView) : null;
        if (reportRedesign) reportDetailWindowCleanup = detailWindowCleanup;

        ImageView ivCategoryIcon = dialogView.findViewById(R.id.iv_category_icon);
        TextView tvCategoryName = dialogView.findViewById(R.id.tv_category_name);
        TextView tvCategoryValue = reportRedesign
                ? dialogView.findViewById(R.id.tv_report_category_value) : null;
        TextView tvDate = dialogView.findViewById(R.id.tv_date);
        TextView tvFare = dialogView.findViewById(R.id.tv_fare);
        TextView tvNoteContent = dialogView.findViewById(R.id.tv_note_content);
        EditText etFare = dialogView.findViewById(R.id.et_fare);
        EditText etNoteContent = dialogView.findViewById(R.id.et_note_content);
        Spinner spinnerCategory = dialogView.findViewById(R.id.spinner_bill_category);
        Button btnDelete = dialogView.findViewById(R.id.btn_delete);
        Button btnEdit = dialogView.findViewById(R.id.btn_edit);
        View btnConfirm = dialogView.findViewById(R.id.btn_confirm);
        View btnCancel = dialogView.findViewById(R.id.btn_cancel);
        LinearLayout llNoteCard = dialogView.findViewById(R.id.ll_note_card);
        BillImageStripView imageStrip = dialogView.findViewById(R.id.bill_image_strip);
        TextView imagesEmpty = reportRedesign
                ? dialogView.findViewById(R.id.tv_report_images_empty) : null;

        dialogImageStrip = reportRedesign ? imageStrip : null;
        if (reportRedesign) {
            // Dismissal includes close, back, outside tap and Activity teardown. A completed
            // upload may remain on the server, but its late callback cannot revive this edit.
            mDialog.setOnDismissListener(dialog -> {
                detailWindowCleanup.run();
                if (reportDetailWindowCleanup == detailWindowCleanup) reportDetailWindowCleanup = null;
                if (imageStrip != null) imageStrip.invalidatePendingUploads();
                if (dialogImageStrip == imageStrip) dialogImageStrip = null;
            });
        }
        if (reportRedesign && imageStrip != null) {
            imageStrip.setEditMode(false);
            imageStrip.setImages(bill.getPhotos(), bill.getReceipts());
            imageStrip.setOnPickImageListener(type -> {
                pendingImageType = type;
                ensureMediaPermissionThenPick();
            });
            if (imagesEmpty != null) {
                imagesEmpty.setVisibility(bill.getImageCount() == 0 ? View.VISIBLE : View.GONE);
            }
            dialogView.findViewById(R.id.btn_report_dialog_close)
                    .setOnClickListener(v -> mDialog.dismiss());
        }

        // 历史字符串只作为保留项显示；只有用户明确选中当前范围内的稳定 ID 才能归入分类预算。
        List<BillCategoryAssignments.Option> initialCategoryOptions =
                BillCategoryAssignments.optionsFor(bill, null);
        ArrayAdapter<BillCategoryAssignments.Option> categoryAdapter =
                new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, initialCategoryOptions);
        categoryAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        if (spinnerCategory != null) {
            spinnerCategory.setAdapter(categoryAdapter);
            spinnerCategory.setSelection(0);
            spinnerCategory.setEnabled(false);
            loadWritableCategoryOptions(spinnerCategory, bill, categoryAdapter);
        }

        if (ivCategoryIcon != null) {
            ivCategoryIcon.setImageResource(getIconForCategory(billCategoryName));
            ivCategoryIcon.setBackground(null);
        }
        if (tvCategoryName != null) {
            tvCategoryName.setText(incomeType + (reportRedesign ? " · " : "-") + billCategoryName);
        }
        if (tvCategoryValue != null) tvCategoryValue.setText(billCategoryName);
        if (tvDate != null) tvDate.setText(date);
        if (tvFare != null) tvFare.setText("￥ " + String.format(Locale.CHINA, "%.2f", fare));
        if (etFare != null) etFare.setText("￥" + String.format(Locale.CHINA, "%.2f", fare));
        if (reportRedesign) {
            ((TextView) dialogView.findViewById(R.id.tv_report_hero_amount))
                    .setText("¥" + String.format(Locale.CHINA, "%.2f", fare));
        }

        String noteTitle = bill.getTitle();
        boolean hasNote = noteTitle != null && !noteTitle.trim().isEmpty()
                && !noteTitle.equals(billCategoryName);
        if (etNoteContent != null) etNoteContent.setText(hasNote ? noteTitle : "");
        if (reportRedesign) {
            llNoteCard.setVisibility(View.VISIBLE);
            tvNoteContent.setText(hasNote ? noteTitle : "暂无备注");
        } else if (hasNote) {
            llNoteCard.setVisibility(View.VISIBLE);
            tvNoteContent.setText(noteTitle);
        } else {
            llNoteCard.setVisibility(View.GONE);
        }

        if (btnDelete != null) btnDelete.setOnClickListener(v -> showWarningDialog(bill));
        if (btnEdit != null) {
            btnEdit.setOnClickListener(v -> {
                if (reportRedesign) {
                    setReportEditMode(true, tvDate, tvFare, tvNoteContent, etFare, etNoteContent,
                            tvCategoryValue, spinnerCategory, imageStrip, imagesEmpty);
                } else {
                    BillUtils.enterEditMode(this, mDialog, tvDate, tvFare, tvNoteContent,
                            etFare, etNoteContent, btnEdit, btnDelete, (ImageButton) btnConfirm,
                            (ImageButton) btnCancel, tvCategoryName, spinnerCategory);
                }
            });
        }
        if (btnConfirm != null) {
            btnConfirm.setOnClickListener(v -> {
                if (reportRedesign && imageStrip != null && imageStrip.isUploading()) {
                    Toast.makeText(this, "图片还在上传，请稍候再保存", Toast.LENGTH_SHORT).show();
                    return;
                }
                String currentDate = tvDate.getText().toString();
                String normalizedFare = etFare.getText().toString().trim();
                if (normalizedFare.startsWith("￥") || normalizedFare.startsWith("¥")) {
                    normalizedFare = normalizedFare.substring(1).trim();
                }
                if (TextUtils.isEmpty(normalizedFare)) {
                    Toast.makeText(this, "请输入金额", Toast.LENGTH_SHORT).show();
                    return;
                }
                final double currentFare;
                try {
                    currentFare = Double.parseDouble(normalizedFare);
                } catch (NumberFormatException e) {
                    Toast.makeText(this, "金额格式不正确", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (Double.isNaN(currentFare) || Double.isInfinite(currentFare) || currentFare <= 0) {
                    Toast.makeText(this, "金额必须大于 0", Toast.LENGTH_SHORT).show();
                    return;
                }
                String currentNoteContent = etNoteContent.getText().toString();
                String currentTime = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
                BillCategoryAssignments.Option selectedOption = spinnerCategory != null
                        && spinnerCategory.getSelectedItem() instanceof BillCategoryAssignments.Option
                        ? (BillCategoryAssignments.Option) spinnerCategory.getSelectedItem() : null;
                String categoryIdToAssign = selectedOption != null && !selectedOption.keepCurrent
                        ? selectedOption.categoryId : null;
                boolean categoryAssignmentChanged = selectedOption != null && !selectedOption.keepCurrent;
                boolean detailFieldsChanged = billDetailChanged(
                        bill, currentDate, currentFare, currentNoteContent);
                boolean imagesChanged = reportRedesign && imageStrip != null
                        && (!Objects.equals(bill.getPhotos(), imageStrip.getPhotos())
                        || !Objects.equals(bill.getReceipts(), imageStrip.getReceipts()));

                int currentUserId = UserInfoManager.getCurrentUserId(this);
                String currentBaseUrl = ApiConfigManager.getBaseUrl(this);
                if (categoryAssignmentChanged && !sameEditContext(openedUserId, openedBaseUrl,
                        currentUserId, currentBaseUrl)) {
                    Toast.makeText(this, "账号或服务器已切换，请重新打开账单再归类", Toast.LENGTH_LONG).show();
                    return;
                }

                BillUtils.UpdateBillCallback updateCallback = new BillUtils.UpdateBillCallback() {
                    @Override
                    public void onUpdateSuccess(int rowsAffected) {
                        runOnUiThread(() -> {
                            if (rowsAffected > 0) {
                                if (reportRedesign && imageStrip != null) {
                                    bill.setPhotos(imageStrip.getPhotos());
                                    bill.setReceipts(imageStrip.getReceipts());
                                }
                                refreshBillData();
                                notifyHomePageRefresh();
                                mDialog.dismiss();
                            }
                        });
                    }

                    @Override
                    public void onUpdateError(String error) {
                        runOnUiThread(() -> {
                            btnConfirm.setEnabled(true);
                            Toast.makeText(CategoriesBillViewActivity.this, "更新账单失败：" + error,
                                    Toast.LENGTH_LONG).show();
                        });
                    }
                };
                if (categoryAssignmentChanged && !detailFieldsChanged && !imagesChanged) {
                    BillUtils.updateBillCategory(this, bill, categoryIdToAssign, updateCallback);
                } else if (reportRedesign) {
                    BillUtils.updateBill(this, bill, currentDate, currentFare, currentNoteContent,
                            currentTime, bill.getCategoryName(), null,
                            imageStrip != null ? imageStrip.getPhotos() : null,
                            imageStrip != null ? imageStrip.getReceipts() : null,
                            categoryIdToAssign, updateCallback);
                } else {
                    BillUtils.updateBill(this, bill, currentDate, currentFare, currentNoteContent,
                            currentTime, bill.getCategoryName(), categoryIdToAssign, updateCallback);
                }
                if (reportRedesign) {
                    btnConfirm.setEnabled(false);
                } else {
                    BillUtils.exitEditMode(mDialog, tvDate, tvFare, tvNoteContent,
                            etFare, etNoteContent, btnEdit, btnDelete, (ImageButton) btnConfirm,
                            (ImageButton) btnCancel, tvCategoryName, spinnerCategory, incomeType);
                }
            });
        }
        if (btnCancel != null) {
            btnCancel.setOnClickListener(v -> {
                etFare.setText("￥" + String.format(Locale.CHINA, "%.2f", fare));
                etNoteContent.setText(hasNote ? noteTitle : "");
                tvFare.setText("￥ " + String.format(Locale.CHINA, "%.2f", fare));
                tvNoteContent.setText(hasNote ? noteTitle : reportRedesign ? "暂无备注" : "");
                if (spinnerCategory != null) spinnerCategory.setSelection(0);
                if (reportRedesign) {
                    tvDate.setText(date);
                    if (imageStrip != null) {
                        imageStrip.invalidatePendingUploads();
                        imageStrip.setImages(bill.getPhotos(), bill.getReceipts());
                    }
                    setReportEditMode(false, tvDate, tvFare, tvNoteContent, etFare, etNoteContent,
                            tvCategoryValue, spinnerCategory, imageStrip, imagesEmpty);
                } else {
                    BillUtils.exitEditMode(mDialog, tvDate, tvFare, tvNoteContent,
                            etFare, etNoteContent, btnEdit, btnDelete, (ImageButton) btnConfirm,
                            (ImageButton) btnCancel, tvCategoryName, spinnerCategory, incomeType);
                }
            });
        }
    }

    private void setReportEditMode(boolean editing, TextView tvDate, TextView tvFare,
            TextView tvNoteContent, EditText etFare, EditText etNoteContent,
            TextView tvCategoryValue, Spinner spinnerCategory,
            BillImageStripView imageStrip, TextView imagesEmpty) {
        ((TextView) dialogView.findViewById(R.id.tv_report_dialog_title))
                .setText(editing ? "修改账单" : "账单详情");
        dialogView.findViewById(R.id.report_view_actions).setVisibility(editing ? View.GONE : View.VISIBLE);
        dialogView.findViewById(R.id.report_edit_actions).setVisibility(editing ? View.VISIBLE : View.GONE);
        tvFare.setVisibility(editing ? View.GONE : View.VISIBLE);
        tvNoteContent.setVisibility(editing ? View.GONE : View.VISIBLE);
        tvCategoryValue.setVisibility(editing ? View.GONE : View.VISIBLE);
        etFare.setVisibility(editing ? View.VISIBLE : View.GONE);
        etNoteContent.setVisibility(editing ? View.VISIBLE : View.GONE);
        spinnerCategory.setVisibility(editing ? View.VISIBLE : View.GONE);
        dialogView.findViewById(R.id.ll_note_card).setVisibility(View.VISIBLE);
        dialogView.findViewById(R.id.btn_confirm).setEnabled(true);
        if (editing) {
            tvDate.setOnClickListener(v -> BillUtils.showDatePicker(this, tvDate.getText().toString(),
                    tvDate::setText));
        } else {
            tvDate.setOnClickListener(null);
        }
        if (imageStrip != null) {
            imageStrip.setEditMode(editing);
            if (imagesEmpty != null) {
                imagesEmpty.setVisibility(!editing && imageStrip.getPhotos().isEmpty()
                        && imageStrip.getReceipts().isEmpty() ? View.VISIBLE : View.GONE);
            }
        }
    }

    private void configureReportDeleteDialogWindow(AlertDialog dialog) {
        Window window = dialog.getWindow();
        if (window == null) return;
        com.example.couplecredit.widget.liquid.LiquidWindowStyler.applyLiquidDialogStyle(
                dialog, com.example.couplecredit.utils.DialogHelper.RIPPLE_CORAL);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int margin = Math.round(24 * getResources().getDisplayMetrics().density);
        int width = Math.min(Math.round(311 * getResources().getDisplayMetrics().density),
                screenWidth - margin * 2);
        window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        window.setGravity(android.view.Gravity.CENTER);
    }

    /** Transparent full-window host; only the bounded card is white and owns the form. */
    private Runnable configureReportDetailDialogWindow(android.app.Dialog dialog, View overlay) {
        Window window = dialog.getWindow();
        if (window == null) return () -> { };
        com.example.couplecredit.widget.liquid.LiquidWindowStyler.applyLiquidOverlayBlur(window);
        com.example.couplecredit.widget.liquid.LiquidWindowStyler.attachDialogWaterRipple(
                dialog, com.example.couplecredit.utils.DialogHelper.RIPPLE_EMERALD);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(com.example.couplecredit.widget.liquid.LiquidWindowStyler.isCrossWindowBlurAvailable(window)
                ? 0.22f : 0.32f);
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        overlay.setOnClickListener(v -> dialog.dismiss());

        View card = overlay.findViewById(R.id.report_dialog_root);
        int horizontalMargin = Math.round(24 * getResources().getDisplayMetrics().density);
        int verticalMargin = Math.round(12 * getResources().getDisplayMetrics().density);
        int maximumWidth = Math.round(311 * getResources().getDisplayMetrics().density);
        int fullHeight = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? window.getWindowManager().getCurrentWindowMetrics().getBounds().height()
                : getResources().getDisplayMetrics().heightPixels;
        int preferredHeight = Math.round(fullHeight * 0.86f);
        android.view.ViewGroup.LayoutParams initial = card.getLayoutParams();
        initial.width = Math.max(1, Math.min(maximumWidth,
                getResources().getDisplayMetrics().widthPixels - horizontalMargin * 2));
        initial.height = preferredHeight;
        card.setLayoutParams(initial);

        final WindowInsetsCompat[] latestInsets = {null};
        Runnable updateBounds = () -> {
            if (!dialog.isShowing() || overlay.getHeight() == 0) return;
            Rect available = new Rect();
            overlay.getWindowVisibleDisplayFrame(available);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && latestInsets[0] != null) {
                Rect bounds = window.getWindowManager().getCurrentWindowMetrics().getBounds();
                Insets bars = latestInsets[0].getInsets(WindowInsetsCompat.Type.systemBars()
                        | WindowInsetsCompat.Type.displayCutout());
                Insets ime = latestInsets[0].getInsets(WindowInsetsCompat.Type.ime());
                if (!available.intersect(bounds.left + Math.max(bars.left, ime.left),
                        bounds.top + Math.max(bars.top, ime.top),
                        bounds.right - Math.max(bars.right, ime.right),
                        bounds.bottom - Math.max(bars.bottom, ime.bottom))) return;
            }
            if (available.width() <= 0 || available.height() <= 0) return;
            int[] location = new int[2];
            overlay.getLocationOnScreen(location);
            // Padding covers only the overlap still inside this root. A root already
            // shortened by adjustResize must not lose the same IME height a second time.
            int left = Math.max(0, available.left - location[0]);
            int top = Math.max(0, available.top - location[1]);
            int right = Math.max(0, location[0] + overlay.getWidth() - available.right);
            int bottom = Math.max(0, location[1] + overlay.getHeight() - available.bottom);
            if (left != overlay.getPaddingLeft() || top != overlay.getPaddingTop()
                    || right != overlay.getPaddingRight() || bottom != overlay.getPaddingBottom()) {
                overlay.setPadding(left, top, right, bottom);
            }
            int width = Math.max(1, Math.min(maximumWidth,
                    overlay.getWidth() - left - right - horizontalMargin * 2));
            int height = Math.max(1, Math.min(preferredHeight,
                    overlay.getHeight() - top - bottom - verticalMargin * 2));
            android.view.ViewGroup.LayoutParams params = card.getLayoutParams();
            if (params.width != width || params.height != height) {
                params.width = width;
                params.height = height;
                card.setLayoutParams(params);
            }
        };
        View.OnLayoutChangeListener layoutListener = (v, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> updateBounds.run();
        overlay.addOnLayoutChangeListener(layoutListener);
        ViewCompat.setOnApplyWindowInsetsListener(overlay, (v, insets) -> {
            latestInsets[0] = insets;
            updateBounds.run();
            return insets;
        });
        ViewCompat.requestApplyInsets(overlay);
        overlay.post(updateBounds);
        return () -> {
            overlay.removeCallbacks(updateBounds);
            overlay.removeOnLayoutChangeListener(layoutListener);
            ViewCompat.setOnApplyWindowInsetsListener(overlay, null);
        };
    }

    private boolean billDetailChanged(BillBean bill, String date, double amount, String note) {
        String originalDate = String.format(Locale.ROOT, "%04d-%02d-%02d",
                bill.getYear(), bill.getMonth(), bill.getDay());
        if (!originalDate.equals(date)) return true;
        if (Math.abs(bill.getFare() - amount) >= 0.005d) return true;
        String originalNote = bill.getTitle() == null ? "" : bill.getTitle().trim();
        String editedNote = note == null ? "" : note.trim();
        if (editedNote.equals(originalNote)) return false;
        // Empty/categorized titles are the pre-existing presentation of “no note”.
        return !(editedNote.isEmpty() && (originalNote.isEmpty()
                || originalNote.equals(bill.getCategoryName())));
    }

    private void loadWritableCategoryOptions(Spinner spinner, BillBean bill,
            ArrayAdapter<BillCategoryAssignments.Option> adapter) {
        final int requestUserId = UserInfoManager.getCurrentUserId(this);
        final String requestBaseUrl = ApiConfigManager.getBaseUrl(this);
        if (requestUserId <= 0) return;
        final String direction = bill.getIncomeType() == 1
                ? FinanceModels.DIRECTION_INCOME : FinanceModels.DIRECTION_EXPENSE;
        final String scope = bill.getRelationshipId() == null
                ? FinanceModels.SCOPE_PERSONAL : FinanceModels.SCOPE_COUPLE;

        CategoryApiClient.listCollections(this, CategoryApiClient.DOMAIN_BILLS,
                new CategoryApiClient.CollectionsCallback() {
                    @Override public void onSuccess(List<FinanceModels.CategoryCollection> collections) {
                        runOnUiThread(() -> {
                            if (!sameEditContext(requestUserId, requestBaseUrl,
                                    UserInfoManager.getCurrentUserId(CategoriesBillViewActivity.this),
                                    ApiConfigManager.getBaseUrl(CategoriesBillViewActivity.this))) return;
                            FinanceModels.CategoryCollection collection = null;
                            if (collections != null) {
                                for (FinanceModels.CategoryCollection candidate : collections) {
                                    if (candidate != null && CategoryApiClient.DOMAIN_BILLS.equals(candidate.domain)
                                            && direction.equals(candidate.direction) && scope.equals(candidate.scope)
                                            && candidate.writable()) {
                                        collection = candidate;
                                        break;
                                    }
                                }
                            }
                            if (collection == null) {
                                spinner.setEnabled(false);
                                return;
                            }
                            loadCategoriesForBill(spinner, adapter, bill, collection.collectionId,
                                    requestUserId, requestBaseUrl);
                        });
                    }

                    @Override public void onError(ApiError error) {
                        runOnUiThread(() -> spinner.setEnabled(false));
                    }
                });
    }

    private void loadCategoriesForBill(Spinner spinner,
            ArrayAdapter<BillCategoryAssignments.Option> adapter, BillBean bill,
            String collectionId, int requestUserId, String requestBaseUrl) {
        loadCategoryPage(spinner, adapter, bill, collectionId, requestUserId, requestBaseUrl,
                null, new ArrayList<>(), new HashSet<>());
    }

    private void loadCategoryPage(Spinner spinner, ArrayAdapter<BillCategoryAssignments.Option> adapter,
            BillBean bill, String collectionId, int requestUserId, String requestBaseUrl,
            String cursor, List<FinanceModels.Category> accumulated,
            Set<String> requestedCursors) {
        CategoryApiClient.listCategories(this, collectionId, FinanceModels.STATUS_ACTIVE,
                cursor, new CategoryApiClient.CategoriesCallback() {
                    @Override public void onSuccess(FinanceModels.CategoryPage page) {
                        runOnUiThread(() -> {
                            if (!sameEditContext(requestUserId, requestBaseUrl,
                                    UserInfoManager.getCurrentUserId(CategoriesBillViewActivity.this),
                                    ApiConfigManager.getBaseUrl(CategoriesBillViewActivity.this))) return;
                            if (page == null || !page.canWrite) {
                                failCategoryOptions(spinner);
                                return;
                            }
                            accumulated.addAll(page.items);
                            String nextCursor = page.nextCursor;
                            if (nextCursor != null && !nextCursor.isEmpty()) {
                                if (!requestedCursors.add(nextCursor)) {
                                    failCategoryOptions(spinner);
                                    return;
                                }
                                loadCategoryPage(spinner, adapter, bill, collectionId, requestUserId,
                                        requestBaseUrl, nextCursor, accumulated, requestedCursors);
                                return;
                            }
                            FinanceModels.CategoryPage allCategories = new FinanceModels.CategoryPage(
                                    accumulated, null, page.collectionVersion, true);
                            List<BillCategoryAssignments.Option> options =
                                    BillCategoryAssignments.optionsFor(bill, allCategories);
                            adapter.clear();
                            adapter.addAll(options);
                            adapter.notifyDataSetChanged();
                            spinner.setSelection(0);
                            spinner.setEnabled(page != null && page.canWrite && options.size() > 1);
                        });
                    }

                    @Override public void onError(ApiError error) {
                        runOnUiThread(() -> failCategoryOptions(spinner));
                    }
                });
    }

    private void failCategoryOptions(Spinner spinner) {
        spinner.setEnabled(false);
        android.widget.Toast.makeText(this,
                "分类列表未能完整加载，当前账单分类未更改，请稍后重试",
                android.widget.Toast.LENGTH_LONG).show();
    }

    private boolean sameEditContext(int expectedUserId, String expectedBaseUrl,
                                    int currentUserId, String currentBaseUrl) {
        return expectedUserId > 0 && expectedUserId == currentUserId
                && normalizeBaseUrl(expectedBaseUrl).equals(normalizeBaseUrl(currentBaseUrl));
    }

    private String normalizeBaseUrl(String url) {
        if (url == null) return "";
        String value = url.trim();
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        return value;
    }
    
    private int getIconForCategory(String category) {
        // 处理一些历史数据的分类名称映射
        String mappedCategory = category;
        switch (category) {
            // 餐品已在CategoryIconMapper中直接映射，不需要转换
            case "社交":
                mappedCategory = "人情";
                break;
            case "育儿":
                mappedCategory = "亲子";
                break;
            case "生活":
                mappedCategory = "其他";
                break;
        }
        
        return CategoryIconMapper.getIconForCategory(mappedCategory);
    }
    
    private void showWarningDialog(BillBean bill) {
        if (reportRedesign) {
            View confirmView = getLayoutInflater().inflate(
                    R.layout.report_redesign_dialog_delete_confirm, null);
            AlertDialog confirmDialog = new MaterialAlertDialogBuilder(this)
                    .setView(confirmView)
                    .create();
            confirmView.findViewById(R.id.btn_report_delete_cancel)
                    .setOnClickListener(v -> confirmDialog.dismiss());
            confirmView.findViewById(R.id.btn_report_delete_confirm).setOnClickListener(v -> {
                confirmDialog.dismiss();
                deleteBill(bill);
            });
            confirmDialog.show();
            configureReportDeleteDialogWindow(confirmDialog);
            return;
        }
        com.example.couplecredit.utils.DialogHelper.showConfirm(
                this,
                "删除这条账单？",
                "确定要删除这条账单记录吗？删除后关联小钱包余额会自动回滚。",
                "确认删除",
                "取消",
                com.example.couplecredit.utils.DialogHelper.SilkTone.DANGER,
                () -> deleteBill(bill));
    }
    
    private void deleteBill(BillBean bill) {
        BillUtils.deleteBill(this, bill, new BillUtils.DeleteBillCallback() {
            @Override
            public void onDeleteSuccess(int rowsDeleted) {
                runOnUiThread(() -> {
                    if (rowsDeleted > 0) {
                        Log.d("CategoriesBillViewActivity", "删除账单成功");
                        refreshBillData();
                        notifyHomePageRefresh();
                        if (mDialog != null) {
                            mDialog.dismiss();
                        }
                    }
                });
            }

            @Override
            public void onDeleteError(String error) {
                runOnUiThread(() -> {
                    Log.e("CategoriesBillViewActivity", "删除账单失败: " + error);
                    if (reportRedesign) {
                        Toast.makeText(CategoriesBillViewActivity.this,
                                "删除账单失败：" + error, Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }
    
    private void refreshBillData() {
        getCategoryBill();
    }

    private void ensureMediaPermissionThenPick() {
        String permission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? android.Manifest.permission.READ_MEDIA_IMAGES
                : android.Manifest.permission.READ_EXTERNAL_STORAGE;
        if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
            mediaPermissionLauncher.launch(permission);
            return;
        }
        launchImagePicker();
    }

    private void launchImagePicker() {
        Intent intent = new Intent(Intent.ACTION_PICK,
                android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        intent.setType("image/*");
        if (intent.resolveActivity(getPackageManager()) != null) {
            imagePickerLauncher.launch(intent);
        } else {
            Toast.makeText(this, "没有找到可用的图片选择应用", Toast.LENGTH_SHORT).show();
        }
    }
    
    // 通知首页刷新数据
    private void notifyHomePageRefresh() {
        Intent resultIntent = new Intent();
        resultIntent.putExtra("refresh_needed", true);
        setResult(Activity.RESULT_OK, resultIntent);
        if (reportRedesign) DataRefreshBus.refreshAll();
    }
}
