package com.example.couplecredit.fragment;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.TouchDelegate;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.couplecredit.R;
import com.example.couplecredit.activity.CategoriesBillViewActivity;
import com.example.couplecredit.adapter.ReportCategoryDetailAdapter;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.utils.DataLocalCache;
import com.example.couplecredit.utils.DataRefreshBus;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.view.ReportMonthPickerDialog;
import com.example.couplecredit.view.ReportRedesignMarkerView;
import com.github.mikephil.charting.charts.LineChart;
import com.github.mikephil.charting.charts.PieChart;
import com.github.mikephil.charting.components.XAxis;
import com.github.mikephil.charting.components.YAxis;
import com.github.mikephil.charting.data.Entry;
import com.github.mikephil.charting.data.LineData;
import com.github.mikephil.charting.data.LineDataSet;
import com.github.mikephil.charting.data.PieData;
import com.github.mikephil.charting.data.PieDataSet;
import com.github.mikephil.charting.data.PieEntry;
import com.github.mikephil.charting.formatter.ValueFormatter;
import com.google.gson.Gson;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class ReportFragment extends Fragment {
    private static final int COLOR_PRIMARY = Color.rgb(7, 193, 96);
    private static final int COLOR_PRIMARY_DARK = Color.rgb(0, 156, 102);
    private static final int COLOR_SECONDARY = Color.rgb(123, 133, 142);
    private static final int COLOR_GRID = Color.rgb(233, 238, 235);
    private static final int[] CATEGORY_PALETTE = {
            Color.rgb(7, 193, 96), Color.rgb(154, 230, 160),
            Color.rgb(102, 178, 233), Color.rgb(230, 196, 137),
            Color.rgb(199, 209, 203), Color.rgb(93, 195, 181),
            Color.rgb(246, 166, 151), Color.rgb(166, 148, 214),
            Color.rgb(238, 198, 87), Color.rgb(109, 157, 204),
            Color.rgb(190, 147, 116), Color.rgb(130, 145, 137)
    };

    private final DataRefreshBus.Listener refreshListener = this::refreshChartData;
    private final List<Map<String, Object>> monthlyBills = new ArrayList<>();
    private final List<MonthlyDataCallback> monthlyDataCallbacks = new ArrayList<>();
    private final Gson gson = new Gson();
    private final List<ExpandedTouchTargetsRegistration> touchTargetRegistrations = new ArrayList<>();

    private int currentYear;
    private int currentMonth;
    private int incomeType = 0;
    private int currentUserRole = -1;
    private String currentChartFilter = "all";
    private String currentPieFilter = "all";

    private TextView tvMonthChoose;
    private TextView tvRemainer;
    private TextView tvIncomeAmount;
    private TextView tvExpenseAmount;
    private TextView tvTypeExpense;
    private TextView tvTypeIncome;
    private TextView tvTrendTitle;
    private TextView tvTotalAmount;
    private TextView tvAdditionalTitle;
    private TextView tvCategoryCount;
    private TextView tvPieCenterLabel;
    private TextView tvPieCenterTotal;
    private TextView tvCategoryEmpty;
    private TextView tvCategoryDetailEmpty;
    private TextView tvFilterAll;
    private TextView tvFilterSelf;
    private TextView tvFilterPartner;
    private TextView tvFilterShared;
    private TextView tvFilterAllPie;
    private TextView tvFilterSelfPie;
    private TextView tvFilterPartnerPie;
    private TextView tvFilterSharedPie;
    private TextView tvReportStatus;
    private LineChart trendChart;
    private PieChart currentPieChart;
    private LinearLayout llCategoryLegend;
    private View llCategoryVisualization;
    private View reportContentGroup;
    private View llEmptyState;
    private ProgressBar reportLoading;
    private Button btnReportRetry;
    private RecyclerView rvCategoryList;
    private ReportCategoryDetailAdapter categoryDetailAdapter;

    private String loadedMonthlyBillsKey;
    private boolean monthlyBillsRequestInFlight;
    private String monthlyBillsRequestKey;
    private long monthlyBillsRequestGeneration;

    private interface MonthlyDataCallback {
        void onDataLoaded();

        void onError(String error);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_report, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Calendar calendar = Calendar.getInstance();
        currentYear = calendar.get(Calendar.YEAR);
        currentMonth = calendar.get(Calendar.MONTH) + 1;

        Bundle args = getArguments();
        if (args != null) {
            currentYear = args.getInt("year", currentYear);
            currentMonth = args.getInt("month", currentMonth);
        }

        bindViews(view);
        setupMonthSelector(view);
        setupTypeSelector();
        setupFilterButtons();
        setupExpandedTouchTargets(view);
        setupTrendChart();
        setupPieChart();
        setupCategoryList();
        updateMonthLabel();
        updateReportTypeLabels();
        updateTypeSelector();
        updateFilterButtons();

        initUserInfo();
        DataRefreshBus.subscribe(refreshListener);
        refreshChartData();
    }

    private void bindViews(View view) {
        tvMonthChoose = view.findViewById(R.id.tv_month_choose);
        tvRemainer = view.findViewById(R.id.tv_remainer);
        tvIncomeAmount = view.findViewById(R.id.tv_income_amount);
        tvExpenseAmount = view.findViewById(R.id.tv_expense_amount);
        tvTypeExpense = view.findViewById(R.id.tv_type_expense);
        tvTypeIncome = view.findViewById(R.id.tv_type_income);
        tvTrendTitle = view.findViewById(R.id.tv_trend_title);
        tvTotalAmount = view.findViewById(R.id.tv_total_amount);
        tvAdditionalTitle = view.findViewById(R.id.tv_additional_title);
        tvCategoryCount = view.findViewById(R.id.tv_category_count);
        tvPieCenterLabel = view.findViewById(R.id.tv_pie_center_label);
        tvPieCenterTotal = view.findViewById(R.id.tv_pie_center_total);
        tvCategoryEmpty = view.findViewById(R.id.tv_category_empty);
        tvCategoryDetailEmpty = view.findViewById(R.id.tv_category_detail_empty);
        tvFilterAll = view.findViewById(R.id.tv_filter_all);
        tvFilterSelf = view.findViewById(R.id.tv_filter_self);
        tvFilterPartner = view.findViewById(R.id.tv_filter_partner);
        tvFilterShared = view.findViewById(R.id.tv_filter_shared);
        tvFilterAllPie = view.findViewById(R.id.tv_filter_all_pie);
        tvFilterSelfPie = view.findViewById(R.id.tv_filter_self_pie);
        tvFilterPartnerPie = view.findViewById(R.id.tv_filter_partner_pie);
        tvFilterSharedPie = view.findViewById(R.id.tv_filter_shared_pie);
        tvReportStatus = view.findViewById(R.id.tv_report_status);
        trendChart = view.findViewById(R.id.trend_chart);
        currentPieChart = view.findViewById(R.id.pie_chart_category);
        llCategoryLegend = view.findViewById(R.id.ll_category_legend);
        llCategoryVisualization = view.findViewById(R.id.ll_category_visualization);
        reportContentGroup = view.findViewById(R.id.report_content_group);
        llEmptyState = view.findViewById(R.id.ll_empty_state);
        reportLoading = view.findViewById(R.id.report_loading);
        btnReportRetry = view.findViewById(R.id.btn_report_retry);
        rvCategoryList = view.findViewById(R.id.rv_category_list);

        ImageButton refreshButton = view.findViewById(R.id.fab_refresh_report);
        refreshButton.setOnClickListener(v -> refreshChartData());
        View exportCsvBtn = view.findViewById(R.id.btn_export_csv);
        if (exportCsvBtn != null) {
            exportCsvBtn.setOnClickListener(v -> exportCurrentMonthCsv(exportCsvBtn));
        }
        btnReportRetry.setOnClickListener(v -> refreshChartData());
    }

    private void exportCurrentMonthCsv(View triggerView) {
        Context ctx = getContext();
        if (ctx == null) return;
        if (!UserInfoManager.isUserLoggedIn(ctx)) {
            android.widget.Toast.makeText(ctx, "请先登录后再导出账单", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        triggerView.setEnabled(false);
        android.widget.Toast.makeText(ctx, "正在生成 " + currentYear + "年" + currentMonth + "月 CSV…", android.widget.Toast.LENGTH_SHORT).show();
        final int year = currentYear;
        final int month = currentMonth;
        AuthApiClient.exportBillsCsv(ctx, year, month, new AuthApiClient.CsvExportCallback() {
            @Override
            public void onSuccess(String csvContent) {
                if (!isAdded() || getContext() == null) return;
                triggerView.setEnabled(true);
                try {
                    java.io.File dir = new java.io.File(getContext().getCacheDir(), "bill_exports");
                    if (!dir.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        dir.mkdirs();
                    }
                    String fileName = String.format(Locale.US, "bills-%04d-%02d.csv", year, month);
                    java.io.File outFile = new java.io.File(dir, fileName);
                    try (java.io.FileOutputStream fos = new java.io.FileOutputStream(outFile)) {
                        fos.write(csvContent.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                    android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(
                            getContext(),
                            getContext().getPackageName() + ".fileprovider",
                            outFile
                    );
                    Intent shareIntent = new Intent(Intent.ACTION_SEND);
                    shareIntent.setType("text/csv");
                    shareIntent.putExtra(Intent.EXTRA_STREAM, uri);
                    shareIntent.putExtra(Intent.EXTRA_SUBJECT, fileName);
                    shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(shareIntent, "导出本月账单 CSV"));
                } catch (Exception e) {
                    android.widget.Toast.makeText(getContext(), "导出失败：" + e.getMessage(), android.widget.Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onError(String message) {
                if (!isAdded() || getContext() == null) return;
                triggerView.setEnabled(true);
                android.widget.Toast.makeText(getContext(), "导出失败：" + (message != null ? message : "网络异常"), android.widget.Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override
    public void onDestroyView() {
        DataRefreshBus.unsubscribe(refreshListener);
        disposeExpandedTouchTargets();
        monthlyBillsRequestGeneration++;
        monthlyDataCallbacks.clear();
        monthlyBillsRequestInFlight = false;
        monthlyBillsRequestKey = null;
        super.onDestroyView();
    }

    private void setupMonthSelector(View view) {
        ImageButton previousButton = view.findViewById(R.id.btn_month_previous);
        ImageButton nextButton = view.findViewById(R.id.btn_month_next);
        previousButton.setOnClickListener(v -> changeMonth(-1));
        nextButton.setOnClickListener(v -> changeMonth(1));
        tvMonthChoose.setOnClickListener(v -> {
            if (getActivity() == null) return;
            ReportMonthPickerDialog.show(getActivity(), currentYear, currentMonth,
                    (selectedYear, selectedMonth) -> updateSelectedMonth(selectedYear, selectedMonth));
        });
    }

    private void changeMonth(int offset) {
        Calendar calendar = Calendar.getInstance();
        calendar.set(currentYear, currentMonth - 1, 1);
        calendar.add(Calendar.MONTH, offset);
        updateSelectedMonth(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH) + 1);
    }

    private void updateSelectedMonth(int year, int month) {
        currentYear = year;
        currentMonth = month;
        updateMonthLabel();
        if (categoryDetailAdapter != null) {
            categoryDetailAdapter.updateYearMonth(currentYear, currentMonth);
        }
        refreshChartData();
    }

    private void updateMonthLabel() {
        if (tvMonthChoose != null) {
            tvMonthChoose.setText(currentYear + "年" + currentMonth + "月");
            tvMonthChoose.setContentDescription("当前" + currentYear + "年" + currentMonth + "月，点击选择月份");
        }
    }

    private void setupTypeSelector() {
        tvTypeExpense.setOnClickListener(v -> selectIncomeType(0));
        tvTypeIncome.setOnClickListener(v -> selectIncomeType(1));
    }

    private void selectIncomeType(int type) {
        if (incomeType == type) return;
        incomeType = type;
        updateReportTypeLabels();
        updateTypeSelector();
        refreshChartData();
    }

    private void updateTypeSelector() {
        if (tvTypeExpense == null || tvTypeIncome == null) return;
        applyTypeState(tvTypeExpense, incomeType == 0);
        applyTypeState(tvTypeIncome, incomeType == 1);
    }

    private void applyTypeState(TextView view, boolean selected) {
        view.setBackgroundResource(selected ? R.drawable.report_redesign_type_selected : 0);
        view.setTextColor(selected ? 0xFF161816 : 0xFF6B726D);
        view.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        view.setSelected(selected);
    }

    /** 首页收入/支出卡片仍通过此入口切换报表类型和月份。 */
    public void updateDisplay(int year, int month, String type) {
        currentYear = year;
        currentMonth = month;
        incomeType = "income".equals(type) ? 1 : 0;
        updateMonthLabel();
        updateReportTypeLabels();
        updateTypeSelector();
        if (categoryDetailAdapter != null) {
            categoryDetailAdapter.updateYearMonth(currentYear, currentMonth);
        }
        refreshChartData();
    }

    private void setupFilterButtons() {
        tvFilterAll.setOnClickListener(v -> selectChartFilter("all"));
        tvFilterSelf.setOnClickListener(v -> selectChartFilter("self"));
        tvFilterPartner.setOnClickListener(v -> selectChartFilter("partner"));
        tvFilterShared.setOnClickListener(v -> selectChartFilter("shared"));
        tvFilterAllPie.setOnClickListener(v -> selectPieFilter("all"));
        tvFilterSelfPie.setOnClickListener(v -> selectPieFilter("self"));
        tvFilterPartnerPie.setOnClickListener(v -> selectPieFilter("partner"));
        tvFilterSharedPie.setOnClickListener(v -> selectPieFilter("shared"));
    }

    private void selectChartFilter(String filterType) {
        currentChartFilter = filterType;
        updateFilterButtons();
        renderTrendData();
    }

    private void selectPieFilter(String filterType) {
        currentPieFilter = filterType;
        updateFilterButtons();
        renderCategoryData();
    }

    private void updateFilterButtons() {
        applyFilterStates(currentChartFilter,
                new TextView[]{tvFilterAll, tvFilterSelf, tvFilterPartner, tvFilterShared});
        applyFilterStates(currentPieFilter,
                new TextView[]{tvFilterAllPie, tvFilterSelfPie, tvFilterPartnerPie, tvFilterSharedPie});
    }

    private void applyFilterStates(String selectedFilter, TextView[] buttons) {
        String[] filters = {"all", "self", "partner", "shared"};
        for (int i = 0; i < buttons.length; i++) {
            TextView button = buttons[i];
            if (button == null) continue;
            boolean selected = filters[i].equals(selectedFilter);
            button.setBackgroundResource(selected ? R.drawable.report_redesign_filter_selected : 0);
            button.setTextColor(selected ? COLOR_PRIMARY_DARK : COLOR_SECONDARY);
            button.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
            button.setSelected(selected);
            button.setContentDescription((selected ? "已选择，" : "筛选") + button.getText());
        }
    }

    private void setupExpandedTouchTargets(View view) {
        disposeExpandedTouchTargets();
        ViewGroup mainContent = view.findViewById(R.id.report_main_content);
        installExpandedTouchTargets(mainContent,
                view.findViewById(R.id.fab_refresh_report),
                view.findViewById(R.id.btn_month_previous), tvMonthChoose,
                view.findViewById(R.id.btn_month_next), tvTypeExpense, tvTypeIncome);

        ViewGroup trendContainer = view.findViewById(R.id.ll_trend_container);
        installExpandedTouchTargets(trendContainer,
                tvFilterAll, tvFilterSelf, tvFilterPartner, tvFilterShared);
        ViewGroup additionalContainer = view.findViewById(R.id.ll_additional_container);
        installExpandedTouchTargets(additionalContainer,
                tvFilterAllPie, tvFilterSelfPie, tvFilterPartnerPie, tvFilterSharedPie);
    }

    /** 报表专属：小视觉控件扩到48dp，实际子视图和图表仍优先处理自己的触控。 */
    private void installExpandedTouchTargets(ViewGroup parent, View... targets) {
        if (parent == null) return;
        touchTargetRegistrations.add(new ExpandedTouchTargetsRegistration(parent, targets));
    }

    private void disposeExpandedTouchTargets() {
        for (ExpandedTouchTargetsRegistration registration : touchTargetRegistrations) {
            registration.dispose();
        }
        touchTargetRegistrations.clear();
    }

    private static final class ExpandedTouchTargetsRegistration
            implements View.OnAttachStateChangeListener, ViewTreeObserver.OnGlobalLayoutListener {
        private final ViewGroup parent;
        private final View[] targets;
        private ViewTreeObserver registeredObserver;
        private List<View> installedTargets = new ArrayList<>();
        private List<Rect> installedBounds = new ArrayList<>();
        private ReportCompositeTouchDelegate installedDelegate;
        private boolean disposed;

        ExpandedTouchTargetsRegistration(ViewGroup parent, View[] targets) {
            this.parent = parent;
            this.targets = targets.clone();
            parent.addOnAttachStateChangeListener(this);
            if (parent.isAttachedToWindow()) onViewAttachedToWindow(parent);
        }

        @Override
        public void onViewAttachedToWindow(View view) {
            if (disposed) return;
            unregisterObserver();
            // An unattached View's observer may later be merged into the window observer.
            // Register only after attach, and retain the actual observer for removal.
            registeredObserver = parent.getViewTreeObserver();
            registeredObserver.addOnGlobalLayoutListener(this);
            onGlobalLayout();
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            unregisterObserver();
            clearDelegate();
        }

        @Override
        public void onGlobalLayout() {
            if (disposed || !parent.isAttachedToWindow()) return;
            int minimumSize = Math.round(48f * parent.getResources().getDisplayMetrics().density);
            List<View> visibleTargets = new ArrayList<>();
            List<Rect> boundsList = new ArrayList<>();
            if (parent.isShown()) {
                for (View target : targets) {
                    if (target == null || !target.isShown() || !target.isEnabled()
                            || !target.isClickable() || target.getWidth() <= 0 || target.getHeight() <= 0) {
                        continue;
                    }
                    Rect bounds = new Rect();
                    target.getDrawingRect(bounds);
                    parent.offsetDescendantRectToMyCoords(target, bounds);
                    int horizontalExpansion = Math.max(0, (minimumSize - target.getWidth() + 1) / 2);
                    int verticalExpansion = Math.max(0, (minimumSize - target.getHeight() + 1) / 2);
                    bounds.inset(-horizontalExpansion, -verticalExpansion);
                    visibleTargets.add(target);
                    boundsList.add(bounds);
                }
            }
            if (visibleTargets.equals(installedTargets) && boundsList.equals(installedBounds)) return;
            // If geometry changes during an expanded-area gesture, cancel that gesture.
            // Its MOVE/UP must never be handed to a different control in the replacement.
            if (installedDelegate != null) installedDelegate.cancelActiveTarget();
            installedTargets = visibleTargets;
            installedBounds = boundsList;
            installedDelegate = visibleTargets.isEmpty() ? null
                    : new ReportCompositeTouchDelegate(parent, visibleTargets, boundsList);
            parent.setTouchDelegate(installedDelegate);
        }

        private void unregisterObserver() {
            if (registeredObserver != null && registeredObserver.isAlive()) {
                registeredObserver.removeOnGlobalLayoutListener(this);
            }
            registeredObserver = null;
        }

        private void clearDelegate() {
            if (installedDelegate != null) installedDelegate.cancelActiveTarget();
            parent.setTouchDelegate(null);
            installedDelegate = null;
            installedTargets.clear();
            installedBounds.clear();
        }

        void dispose() {
            disposed = true;
            parent.removeOnAttachStateChangeListener(this);
            unregisterObserver();
            clearDelegate();
        }
    }

    private static class ReportCompositeTouchDelegate extends TouchDelegate {
        private final List<View> targets;
        private final List<TouchDelegate> delegates = new ArrayList<>();
        private int activeIndex = -1;

        ReportCompositeTouchDelegate(ViewGroup parent, List<View> targets, List<Rect> bounds) {
            super(new Rect(), parent);
            this.targets = new ArrayList<>(targets);
            for (int index = 0; index < targets.size(); index++) {
                delegates.add(new TouchDelegate(bounds.get(index), targets.get(index)));
            }
        }

        private boolean dispatchTo(int index, MotionEvent event) {
            // TouchDelegate rewrites coordinates even when a target declines the event.
            // Each candidate receives a copy so another candidate sees the original point.
            MotionEvent copy = MotionEvent.obtain(event);
            try {
                return delegates.get(index).onTouchEvent(copy);
            } finally {
                copy.recycle();
            }
        }

        void cancelActiveTarget() {
            if (activeIndex < 0) return;
            long now = SystemClock.uptimeMillis();
            MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0);
            try {
                dispatchTo(activeIndex, cancel);
            } finally {
                cancel.recycle();
                activeIndex = -1;
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                cancelActiveTarget();
                for (int index = 0; index < delegates.size(); index++) {
                    if (!targets.get(index).isShown() || !targets.get(index).isEnabled()) continue;
                    if (dispatchTo(index, event)) {
                        activeIndex = index;
                        return true;
                    }
                }
                return false;
            }
            if (activeIndex < 0) return false;
            if (!targets.get(activeIndex).isShown() || !targets.get(activeIndex).isEnabled()) {
                cancelActiveTarget();
                return false;
            }
            boolean handled = dispatchTo(activeIndex, event);
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                activeIndex = -1;
            }
            return handled;
        }
    }

    private void initUserInfo() {
        Context context = getContext();
        if (context == null) return;
        Context appContext = context.getApplicationContext();
        UserInfoManager.getCurrentUserInfo(context, new UserInfoManager.UserInfoCallback() {
            @Override
            public void onUserInfoLoaded(int userId, String username, Integer relationshipId) {
                AuthApiClient.getCoupleRole(appContext, userId, new AuthApiClient.CoupleRoleCallback() {
                    @Override
                    public void onResult(boolean hasRelationship, int role, int relationshipId) {
                        currentUserRole = hasRelationship ? role : 1;
                        renderTrendData();
                        renderCategoryData();
                    }

                    @Override
                    public void onError(String error) {
                        currentUserRole = 1;
                        renderTrendData();
                        renderCategoryData();
                    }
                });
            }

            @Override
            public void onError(String error) {
                currentUserRole = 1;
            }
        });
    }

    private void setupTrendChart() {
        if (trendChart == null || getContext() == null) return;
        trendChart.getDescription().setEnabled(false);
        trendChart.getLegend().setEnabled(false);
        trendChart.setTouchEnabled(true);
        // 纵向手势交给页面滚动，点按仍通过 Marker 读取每日金额。
        trendChart.setDragEnabled(false);
        trendChart.setScaleEnabled(false);
        trendChart.setPinchZoom(false);
        trendChart.setHighlightPerTapEnabled(true);
        trendChart.setMarker(new ReportRedesignMarkerView(getContext()));
        trendChart.setNoDataText("当前筛选暂无账单");
        trendChart.setNoDataTextColor(COLOR_SECONDARY);
        trendChart.setExtraOffsets(4f, 6f, 4f, 4f);

        XAxis xAxis = trendChart.getXAxis();
        xAxis.setPosition(XAxis.XAxisPosition.BOTTOM);
        xAxis.setAxisMinimum(1f);
        xAxis.setGranularity(1f);
        xAxis.setTextColor(COLOR_SECONDARY);
        xAxis.setTextSize(12f);
        xAxis.setGridColor(COLOR_GRID);
        xAxis.setDrawAxisLine(false);
        xAxis.setAvoidFirstLastClipping(true);
        xAxis.setValueFormatter(new ValueFormatter() {
            @Override
            public String getFormattedValue(float value) {
                return ((int) value) + "日";
            }
        });

        YAxis leftAxis = trendChart.getAxisLeft();
        leftAxis.setAxisMinimum(0f);
        leftAxis.setLabelCount(3, false);
        leftAxis.setTextColor(COLOR_SECONDARY);
        leftAxis.setTextSize(12f);
        leftAxis.setGridColor(COLOR_GRID);
        leftAxis.setDrawAxisLine(false);
        leftAxis.setValueFormatter(new ValueFormatter() {
            @Override
            public String getFormattedValue(float value) {
                NumberFormat formatter = NumberFormat.getNumberInstance(Locale.CHINA);
                formatter.setMaximumFractionDigits(0);
                return formatter.format(value);
            }
        });
        trendChart.getAxisRight().setEnabled(false);
    }

    private void renderTrendData() {
        if (trendChart == null || getView() == null) return;
        Calendar calendar = Calendar.getInstance();
        calendar.set(currentYear, currentMonth - 1, 1);
        int daysInMonth = calendar.getActualMaximum(Calendar.DAY_OF_MONTH);
        float[] dailyAmounts = new float[daysInMonth + 1];
        int matchingBillCount = 0;
        double totalAmount = 0;

        for (Map<String, Object> bill : monthlyBills) {
            if (!isBillOfCurrentType(bill) || !shouldIncludeBillWithFilter(bill, currentChartFilter)) {
                continue;
            }
            String dateStr = (String) bill.get("date");
            Number amount = (Number) bill.get("amount");
            if (dateStr == null || amount == null) continue;
            try {
                String[] dateParts = dateStr.split("-");
                if (dateParts.length >= 3) {
                    int day = Integer.parseInt(dateParts[2]);
                    if (day >= 1 && day <= daysInMonth) {
                        dailyAmounts[day] += amount.floatValue();
                        matchingBillCount++;
                        totalAmount += amount.doubleValue();
                    }
                }
            } catch (NumberFormatException ignored) {
                // 与旧实现一致，忽略无法解析日期的账单点。
            }
        }

        tvTotalAmount.setText("按日 · " + formatMoney(totalAmount, true));
        trendChart.getXAxis().setAxisMaximum(daysInMonth);
        trendChart.getXAxis().setLabelCount(Math.min(5, daysInMonth), false);
        if (matchingBillCount == 0) {
            clearTrendChart();
            return;
        }

        List<Entry> entries = new ArrayList<>();
        for (int day = 1; day <= daysInMonth; day++) {
            entries.add(new Entry(day, dailyAmounts[day]));
        }
        LineDataSet dataSet = new LineDataSet(entries, incomeType == 1 ? "收入金额" : "支出金额");
        dataSet.setColor(COLOR_PRIMARY);
        dataSet.setCircleColor(COLOR_PRIMARY);
        dataSet.setFillColor(COLOR_PRIMARY);
        dataSet.setFillAlpha(32);
        dataSet.setLineWidth(2f);
        dataSet.setCircleRadius(2.5f);
        dataSet.setCircleHoleRadius(1.5f);
        dataSet.setDrawCircleHole(false);
        dataSet.setDrawFilled(true);
        dataSet.setDrawValues(false);
        dataSet.setHighLightColor(COLOR_PRIMARY_DARK);
        dataSet.setHighlightLineWidth(1f);
        dataSet.setDrawHighlightIndicators(true);

        trendChart.setData(new LineData(dataSet));
        trendChart.highlightValues(null);
        trendChart.fitScreen();
        trendChart.animateY(350);
        trendChart.invalidate();
    }

    private void clearTrendChart() {
        trendChart.clear();
        trendChart.setNoDataText("当前筛选暂无账单");
        trendChart.invalidate();
    }

    private void updateReportTypeLabels() {
        if (tvTrendTitle != null) {
            tvTrendTitle.setText(incomeType == 0 ? "支出趋势" : "收入趋势");
        }
        if (tvAdditionalTitle != null) {
            tvAdditionalTitle.setText("分类占比");
        }
        if (tvPieCenterLabel != null) {
            tvPieCenterLabel.setText(incomeType == 0 ? "总支出" : "总收入");
        }
    }

    private void setupPieChart() {
        if (currentPieChart == null) return;
        currentPieChart.getDescription().setEnabled(false);
        currentPieChart.setUsePercentValues(false);
        currentPieChart.setDrawHoleEnabled(true);
        currentPieChart.setHoleRadius(70f);
        currentPieChart.setTransparentCircleRadius(0f);
        currentPieChart.setHoleColor(Color.WHITE);
        currentPieChart.setExtraOffsets(4f, 4f, 4f, 4f);
        currentPieChart.setDrawEntryLabels(false);
        currentPieChart.getLegend().setEnabled(false);
        currentPieChart.setRotationEnabled(false);
        currentPieChart.setHighlightPerTapEnabled(true);
        currentPieChart.setNoDataText("当前筛选暂无分类账单");
        currentPieChart.setNoDataTextColor(COLOR_SECONDARY);
    }

    private void setupCategoryList() {
        if (rvCategoryList == null || getContext() == null) return;
        rvCategoryList.setLayoutManager(new LinearLayoutManager(getContext()));
        categoryDetailAdapter = new ReportCategoryDetailAdapter(new ArrayList<>(), currentYear, currentMonth);
        rvCategoryList.setAdapter(categoryDetailAdapter);
    }

    private void renderCategoryData() {
        if (currentPieChart == null || getView() == null) return;
        if (categoryDetailAdapter != null) {
            categoryDetailAdapter.updateDrillDownContext(currentYear, currentMonth,
                    incomeType, currentPieFilter, currentUserRole);
        }
        Map<String, CategoryAggregate> aggregates = new HashMap<>();
        double totalAmount = 0;

        for (Map<String, Object> bill : monthlyBills) {
            if (!isBillOfCurrentType(bill) || !shouldIncludeBillWithFilter(bill, currentPieFilter)) {
                continue;
            }
            String category = (String) bill.get("type");
            Number amount = (Number) bill.get("amount");
            if (category == null || amount == null) continue;
            CategoryAggregate aggregate = aggregates.get(category);
            if (aggregate == null) {
                aggregate = new CategoryAggregate();
                aggregates.put(category, aggregate);
            }
            aggregate.amount += amount.floatValue();
            aggregate.count++;
            totalAmount += amount.doubleValue();
        }

        List<String> categoryNames = new ArrayList<>(aggregates.keySet());
        Collections.sort(categoryNames, (first, second) -> {
            CategoryAggregate firstAggregate = aggregates.get(first);
            CategoryAggregate secondAggregate = aggregates.get(second);
            int amountComparison = Float.compare(secondAggregate.amount, firstAggregate.amount);
            return amountComparison != 0 ? amountComparison : first.compareTo(second);
        });

        List<PieEntry> entries = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        List<ReportCategoryDetailAdapter.CategoryDetail> details = new ArrayList<>();
        for (int i = 0; i < categoryNames.size(); i++) {
            String category = categoryNames.get(i);
            CategoryAggregate aggregate = aggregates.get(category);
            float percentage = totalAmount == 0 ? 0 : (float) (aggregate.amount / totalAmount * 100f);
            int color = CATEGORY_PALETTE[i % CATEGORY_PALETTE.length];
            entries.add(new PieEntry(aggregate.amount, category));
            colors.add(color);
            details.add(new ReportCategoryDetailAdapter.CategoryDetail(
                    category, aggregate.count, aggregate.amount, percentage, color));
        }

        tvCategoryCount.setText("共 " + details.size() + " 类");
        tvPieCenterTotal.setText(formatMoney(totalAmount, true));
        categoryDetailAdapter.updateData(details);
        bindCategoryLegend(details);

        if (details.isEmpty()) {
            currentPieChart.clear();
            currentPieChart.invalidate();
            llCategoryVisualization.setVisibility(View.GONE);
            tvCategoryEmpty.setVisibility(View.VISIBLE);
            rvCategoryList.setVisibility(View.GONE);
            tvCategoryDetailEmpty.setVisibility(View.VISIBLE);
            return;
        }

        llCategoryVisualization.setVisibility(View.VISIBLE);
        tvCategoryEmpty.setVisibility(View.GONE);
        rvCategoryList.setVisibility(View.VISIBLE);
        tvCategoryDetailEmpty.setVisibility(View.GONE);

        PieDataSet dataSet = new PieDataSet(entries, "分类统计");
        dataSet.setColors(colors);
        dataSet.setSliceSpace(2f);
        dataSet.setDrawValues(false);
        PieData pieData = new PieData(dataSet);
        pieData.setDrawValues(false);
        currentPieChart.setData(pieData);
        currentPieChart.setContentDescription((incomeType == 0 ? "支出" : "收入") + "分类占比，共"
                + details.size() + "类，右侧为紧凑摘要，完整分类见下方明细");
        currentPieChart.highlightValues(null);
        currentPieChart.animateY(350);
        currentPieChart.invalidate();
    }

    private void bindCategoryLegend(List<ReportCategoryDetailAdapter.CategoryDetail> details) {
        llCategoryLegend.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(getContext());
        int summaryCount = Math.min(details.size(), 4);
        for (int i = 0; i < summaryCount; i++) {
            ReportCategoryDetailAdapter.CategoryDetail detail = details.get(i);
            View row = inflater.inflate(R.layout.report_redesign_item_legend, llCategoryLegend, false);
            View colorView = row.findViewById(R.id.view_legend_color);
            TextView nameView = row.findViewById(R.id.tv_legend_name);
            TextView percentageView = row.findViewById(R.id.tv_legend_percentage);
            colorView.setBackgroundTintList(ColorStateList.valueOf(detail.getColor()));
            nameView.setText(detail.getCategoryName());
            String percentage = formatLegendPercentage(detail.getPercentage());
            percentageView.setText(percentage);
            row.setContentDescription(detail.getCategoryName() + "，占比" + percentage);
            llCategoryLegend.addView(row);
        }
    }

    private String formatLegendPercentage(float percentage) {
        if (Math.abs(percentage - Math.round(percentage)) < 0.05f) {
            return String.format(Locale.CHINA, "%.0f%%", percentage);
        }
        return String.format(Locale.CHINA, "%.1f%%", percentage);
    }

    private void openCategoryBills(ReportCategoryDetailAdapter.CategoryDetail detail) {
        Context context = getContext();
        if (context == null) return;
        Intent intent = new Intent(context, CategoriesBillViewActivity.class);
        intent.putExtra("categoryName", detail.getCategoryName());
        intent.putExtra("year", currentYear);
        intent.putExtra("month", currentMonth);
        intent.putExtra(CategoriesBillViewActivity.EXTRA_REPORT_REDESIGN, true);
        intent.putExtra(CategoriesBillViewActivity.EXTRA_REPORT_INCOME_TYPE, incomeType);
        intent.putExtra(CategoriesBillViewActivity.EXTRA_REPORT_MEMBER_FILTER, currentPieFilter);
        intent.putExtra(CategoriesBillViewActivity.EXTRA_REPORT_USER_ROLE, currentUserRole);
        context.startActivity(intent);
    }

    public void refreshChartData() {
        if (getView() == null) return;
        loadedMonthlyBillsKey = null;
        monthlyBillsRequestGeneration++;
        monthlyDataCallbacks.clear();
        monthlyBillsRequestInFlight = false;
        monthlyBillsRequestKey = null;
        monthlyBills.clear();
        renderAllReportData();
        showLoadingState();

        Context context = getContext();
        if (context == null) return;
        if (!UserInfoManager.isUserLoggedIn(context)) {
            showEmptyState("登录后查看报表");
            return;
        }

        final long refreshGeneration = monthlyBillsRequestGeneration;
        UserInfoManager.getCurrentUserInfo(context, new UserInfoManager.UserInfoCallback() {
            @Override
            public void onUserInfoLoaded(int userId, String username, Integer relationshipId) {
                if (refreshGeneration != monthlyBillsRequestGeneration || getView() == null) return;
                loadMonthlyBillsData(userId, new MonthlyDataCallback() {
                    @Override
                    public void onDataLoaded() {
                        final long callbackGeneration = monthlyBillsRequestGeneration;
                        runOnUiThread(() -> {
                            if (callbackGeneration != monthlyBillsRequestGeneration) return;
                            renderAllReportData();
                            if (monthlyBills.isEmpty()) {
                                showEmptyState("本月暂无数据");
                            } else {
                                showContentState();
                            }
                        });
                    }

                    @Override
                    public void onError(String error) {
                        final long callbackGeneration = monthlyBillsRequestGeneration;
                        runOnUiThread(() -> {
                            if (callbackGeneration != monthlyBillsRequestGeneration) return;
                            monthlyBills.clear();
                            renderAllReportData();
                            showErrorState();
                        });
                    }
                });
            }

            @Override
            public void onError(String error) {
                runOnUiThread(() -> {
                    if (refreshGeneration != monthlyBillsRequestGeneration) return;
                    monthlyBills.clear();
                    renderAllReportData();
                    showErrorState();
                });
            }
        });
    }

    private void renderAllReportData() {
        updateReportTypeLabels();
        updateRemainingFromLoadedBills();
        renderTrendData();
        renderCategoryData();
    }

    private void updateRemainingFromLoadedBills() {
        double income = 0;
        double expense = 0;
        for (Map<String, Object> bill : monthlyBills) {
            Number amount = (Number) bill.get("amount");
            Integer type = (Integer) bill.get("incomeType");
            if (amount == null || type == null) continue;
            if (type == 1) income += amount.doubleValue();
            else expense += amount.doubleValue();
        }
        if (tvRemainer != null) {
            tvRemainer.setText(formatMoney(income - expense, true));
            tvIncomeAmount.setText(formatMoney(income, true));
            tvExpenseAmount.setText(formatMoney(expense, true));
        }
    }

    private void showLoadingState() {
        llEmptyState.setVisibility(View.VISIBLE);
        reportLoading.setVisibility(View.VISIBLE);
        btnReportRetry.setVisibility(View.GONE);
        tvReportStatus.setText("正在加载报表…");
        reportContentGroup.setVisibility(View.GONE);
    }

    private void showEmptyState(String message) {
        llEmptyState.setVisibility(View.VISIBLE);
        reportLoading.setVisibility(View.GONE);
        btnReportRetry.setVisibility(View.GONE);
        tvReportStatus.setText(message);
        reportContentGroup.setVisibility(View.GONE);
    }

    private void showErrorState() {
        llEmptyState.setVisibility(View.VISIBLE);
        reportLoading.setVisibility(View.GONE);
        btnReportRetry.setVisibility(View.VISIBLE);
        tvReportStatus.setText("报表加载失败，请重试");
        reportContentGroup.setVisibility(View.GONE);
    }

    private void showContentState() {
        llEmptyState.setVisibility(View.GONE);
        reportLoading.setVisibility(View.GONE);
        btnReportRetry.setVisibility(View.GONE);
        reportContentGroup.setVisibility(View.VISIBLE);
    }

    private void runOnUiThread(Runnable action) {
        if (getActivity() == null) return;
        getActivity().runOnUiThread(() -> {
            if (getView() != null) action.run();
        });
    }

    private boolean shouldIncludeBillWithFilter(Map<String, Object> bill, String filterType) {
        Integer owner = (Integer) bill.get("owner");
        if (owner == null || "all".equals(filterType)) return true;
        if ("shared".equals(filterType)) return owner == 3;
        if ("self".equals(filterType)) return owner == currentUserRole;
        if ("partner".equals(filterType)) return currentUserRole == 1 ? owner == 2 : owner == 1;
        return true;
    }

    private boolean isBillOfCurrentType(Map<String, Object> bill) {
        Integer type = (Integer) bill.get("incomeType");
        return type == null || type == incomeType;
    }

    private Map<String, Object> toBillMap(AuthApiModels.BillData bill) {
        Map<String, Object> map = new HashMap<>();
        String normalizedDate = bill.date;
        if (normalizedDate != null && normalizedDate.contains("T")) {
            normalizedDate = normalizedDate.substring(0, 10);
        }
        map.put("_id", bill.billId);
        map.put("billId", bill.billId);
        map.put("relationship_id", bill.relationshipId);
        map.put("relationshipId", bill.relationshipId);
        map.put("owner", bill.owner);
        map.put("userId", bill.userId);
        map.put("user_id", bill.userId);
        map.put("title", bill.title);
        map.put("type", bill.type);
        map.put("amount", bill.amount);
        map.put("date", normalizedDate);
        map.put("time", bill.time);
        map.put("incomeType", bill.incomeType);
        map.put("income_type", bill.incomeType);
        map.put("isHelp", bill.isHelp);
        map.put("is_help", bill.isHelp);
        return map;
    }

    private void loadMonthlyBillsData(int userId, MonthlyDataCallback callback) {
        String cacheKey = "report_bills_v2_" + userId + "_" + currentYear + "_" + currentMonth;
        if (cacheKey.equals(loadedMonthlyBillsKey) && !monthlyBillsRequestInFlight) {
            if (callback != null) callback.onDataLoaded();
            return;
        }

        if (monthlyBillsRequestInFlight) {
            if (cacheKey.equals(monthlyBillsRequestKey)) {
                if (callback != null) monthlyDataCallbacks.add(callback);
                return;
            }
            monthlyDataCallbacks.clear();
            monthlyBillsRequestInFlight = false;
        }

        if (callback != null) monthlyDataCallbacks.add(callback);
        monthlyBillsRequestInFlight = true;
        monthlyBillsRequestKey = cacheKey;
        final long requestGeneration = ++monthlyBillsRequestGeneration;
        final int requestYear = currentYear;
        final int requestMonth = currentMonth;
        final Context appContext = requireContext().getApplicationContext();
        monthlyBills.clear();

        String cached = DataLocalCache.get(appContext, cacheKey);
        if (cached != null) {
            try {
                AuthApiModels.BillsQueryResponse cachedResponse =
                        gson.fromJson(cached, AuthApiModels.BillsQueryResponse.class);
                if (cachedResponse != null && cachedResponse.data != null && cachedResponse.data.bills != null) {
                    for (AuthApiModels.BillData bill : cachedResponse.data.bills) {
                        if (bill != null) monthlyBills.add(toBillMap(bill));
                    }
                }
            } catch (Exception ignored) {
                monthlyBills.clear();
            }
        }

        AuthApiClient.queryBills(appContext, userId, requestYear, requestMonth,
                new AuthApiClient.BillsQueryCallback() {
                    @Override
                    public void onSuccess(AuthApiModels.BillsQueryResponse response) {
                        if (requestGeneration != monthlyBillsRequestGeneration
                                || !cacheKey.equals(monthlyBillsRequestKey)) {
                            return;
                        }
                        monthlyBills.clear();
                        if (response != null && response.data != null && response.data.bills != null) {
                            for (AuthApiModels.BillData bill : response.data.bills) {
                                if (bill != null) monthlyBills.add(toBillMap(bill));
                            }
                        }
                        DataLocalCache.put(appContext, cacheKey, gson.toJson(response));
                        loadedMonthlyBillsKey = cacheKey;
                        monthlyBillsRequestInFlight = false;
                        notifyMonthlyDataCallbacks(null);
                    }

                    @Override
                    public void onError(String message) {
                        if (requestGeneration != monthlyBillsRequestGeneration
                                || !cacheKey.equals(monthlyBillsRequestKey)) {
                            return;
                        }
                        loadedMonthlyBillsKey = monthlyBills.isEmpty() ? null : cacheKey;
                        monthlyBillsRequestInFlight = false;
                        notifyMonthlyDataCallbacks(monthlyBills.isEmpty() ? message : null);
                    }
                });
    }

    private void notifyMonthlyDataCallbacks(String error) {
        List<MonthlyDataCallback> callbacks = new ArrayList<>(monthlyDataCallbacks);
        monthlyDataCallbacks.clear();
        for (MonthlyDataCallback dataCallback : callbacks) {
            if (error == null) dataCallback.onDataLoaded();
            else dataCallback.onError(error);
        }
    }

    private static String formatMoney(double amount, boolean withDecimals) {
        NumberFormat formatter = NumberFormat.getNumberInstance(Locale.CHINA);
        formatter.setGroupingUsed(true);
        formatter.setMinimumFractionDigits(withDecimals ? 2 : 0);
        formatter.setMaximumFractionDigits(withDecimals ? 2 : 0);
        return "¥" + formatter.format(amount);
    }

    private static class CategoryAggregate {
        float amount;
        int count;
    }
}
