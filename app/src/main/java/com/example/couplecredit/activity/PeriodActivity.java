package com.example.couplecredit.activity;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.couplecredit.R;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.utils.DataLocalCache;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;
import com.example.couplecredit.widget.liquid.LiquidWindowStyler;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class PeriodActivity extends AppCompatActivity {

    private static final String PREFS_NAME = "couple_period_prefs";
    private static final String KEY_DEFAULT_DAYS_PREFIX = "default_period_days_";
    private static final int DEFAULT_PERIOD_DAYS = 5;
    private static final int[] QUICK_DAY_OPTIONS = new int[]{3, 4, 5, 6, 7, 8};

    @ColorInt
    private static final int ROSE_ACCENT = 0xFFD95B7A;
    @ColorInt
    private static final int ROSE_DEEP = 0xFFB93F5F;

    private int currentUserId;
    private int defaultPeriodDays = DEFAULT_PERIOD_DAYS;

    private GridView gvCalendar;
    private LinearLayout llCalendarCard;
    private TextView tvMonthLabel;
    private TextView btnJumpToday;
    private LinearLayout llPredictionCard;
    private TextView tvStatusBadge;
    private TextView tvHeroHeadline;
    private TextView tvPredictionEmoji;
    private TextView tvPredictionInfo;
    private TextView tvMetricCycle;
    private TextView tvMetricNext;
    private TextView tvPartnerPrediction;
    private TextView tvDefaultDaysSummary;
    private TextView tvSelectedHint;
    private TextView tvRecordCountPill;
    private View emptyRecordsWrap;
    private RecyclerView rvRecords;
    private Button btnStartPeriod;
    private Button btnEndPeriod;
    private final TextView[] defaultDayChips = new TextView[QUICK_DAY_OPTIONS.length];
    @Nullable
    private LiquidWaterRippleDrawable calendarRipple;

    private YearMonth displayMonth;
    private CalendarGridAdapter calendarAdapter;
    private RecordAdapter recordAdapter;
    private final List<AuthApiModels.PeriodRecordData> records = new ArrayList<>();
    private Integer averageCycleDays;
    private String predictedNextStart;
    private Integer partnerAverageCycleDays;
    private String partnerPredictedNextStart;

    private LocalDate selectedDate = null;
    private final DateTimeFormatter isoFmt = DateTimeFormatter.ISO_LOCAL_DATE;
    private final DateTimeFormatter shortFmt = DateTimeFormatter.ofPattern("M/d", Locale.CHINA);
    private final DateTimeFormatter cnDayFmt = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA);
    private final DateTimeFormatter dotFmt = DateTimeFormatter.ofPattern("yyyy.MM.dd", Locale.CHINA);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_period);
        SystemBarUtils.apply(this, findViewById(R.id.period_root), true);

        currentUserId = UserInfoManager.getCurrentUserId(this);
        if (currentUserId == -1) {
            Toast.makeText(this, "请先登录", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        defaultPeriodDays = loadDefaultPeriodDays();
        displayMonth = YearMonth.now();

        initViews();
        setupListeners();
        updateDefaultDaysUi();
        loadCachedRecords();
        updatePredictionCard();
        updateButtons();
        calendarAdapter.refreshData();
        loadRecords();
    }

    private int loadDefaultPeriodDays() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        int saved = prefs.getInt(KEY_DEFAULT_DAYS_PREFIX + currentUserId, DEFAULT_PERIOD_DAYS);
        return clampPeriodDays(saved);
    }

    private void saveDefaultPeriodDays(int days) {
        int clamped = clampPeriodDays(days);
        defaultPeriodDays = clamped;
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putInt(KEY_DEFAULT_DAYS_PREFIX + currentUserId, clamped)
                .apply();
    }

    private static int clampPeriodDays(int days) {
        return Math.max(2, Math.min(10, days));
    }

    private void initViews() {
        ImageButton btnBack = findViewById(R.id.iv_back);
        btnBack.setOnClickListener(v -> finish());

        btnJumpToday = findViewById(R.id.btn_jump_today);
        llCalendarCard = findViewById(R.id.ll_calendar_card);
        gvCalendar = findViewById(R.id.gv_calendar);
        tvMonthLabel = findViewById(R.id.tv_month_label);
        llPredictionCard = findViewById(R.id.ll_prediction_card);
        tvStatusBadge = findViewById(R.id.tv_status_badge);
        tvHeroHeadline = findViewById(R.id.tv_hero_headline);
        tvPredictionEmoji = findViewById(R.id.tv_prediction_emoji);
        tvPredictionInfo = findViewById(R.id.tv_prediction_info);
        tvMetricCycle = findViewById(R.id.tv_metric_cycle);
        tvMetricNext = findViewById(R.id.tv_metric_next);
        tvPartnerPrediction = findViewById(R.id.tv_partner_prediction);
        tvDefaultDaysSummary = findViewById(R.id.tv_default_days_summary);
        tvSelectedHint = findViewById(R.id.tv_selected_hint);
        tvRecordCountPill = findViewById(R.id.tv_record_count_pill);
        emptyRecordsWrap = findViewById(R.id.tv_empty_records_wrap);
        btnStartPeriod = findViewById(R.id.btn_start_period);
        btnEndPeriod = findViewById(R.id.btn_end_period);

        defaultDayChips[0] = findViewById(R.id.chip_default_day_3);
        defaultDayChips[1] = findViewById(R.id.chip_default_day_4);
        defaultDayChips[2] = findViewById(R.id.chip_default_day_5);
        defaultDayChips[3] = findViewById(R.id.chip_default_day_6);
        defaultDayChips[4] = findViewById(R.id.chip_default_day_7);
        defaultDayChips[5] = findViewById(R.id.chip_default_day_8);

        // Attach crisp camellia-rose water ripples across interactive Period controls
        LiquidWaterRippleDrawable.attachTapRipple(btnJumpToday, 999f, ROSE_ACCENT);
        calendarRipple = LiquidWaterRippleDrawable.attachToView(llCalendarCard, 22f, ROSE_ACCENT);
        for (int i = 0; i < defaultDayChips.length; i++) {
            final int days = QUICK_DAY_OPTIONS[i];
            TextView chip = defaultDayChips[i];
            LiquidWaterRippleDrawable.attachTapRipple(chip, 11f, ROSE_ACCENT);
            chip.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                if (defaultPeriodDays != days) {
                    saveDefaultPeriodDays(days);
                    updateDefaultDaysUi();
                    updatePredictionCard();
                    updateButtons();
                    calendarAdapter.refreshData();
                }
            });
        }

        rvRecords = findViewById(R.id.rv_records);
        recordAdapter = new RecordAdapter(records, currentUserId, dotFmt, new RecordAdapter.Listener() {
            @Override
            public void onEdit(AuthApiModels.PeriodRecordData record) {
                if (record.userId == currentUserId) {
                    showRecordDialog(record, null);
                } else {
                    Toast.makeText(PeriodActivity.this, "伴侣记录仅供查看", Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onDelete(AuthApiModels.PeriodRecordData record) {
                confirmDeleteRecord(record);
            }
        });
        rvRecords.setLayoutManager(new LinearLayoutManager(this));
        rvRecords.setAdapter(recordAdapter);

        calendarAdapter = new CalendarGridAdapter(this);
        gvCalendar.setAdapter(calendarAdapter);

        updateMonthLabel();
    }

    private void setupListeners() {
        ImageButton btnPrev = findViewById(R.id.btn_prev_month);
        ImageButton btnNext = findViewById(R.id.btn_next_month);

        btnPrev.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            displayMonth = displayMonth.minusMonths(1);
            selectedDate = null;
            updateMonthLabel();
            calendarAdapter.refreshData();
            updateButtons();
        });

        btnNext.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            displayMonth = displayMonth.plusMonths(1);
            selectedDate = null;
            updateMonthLabel();
            calendarAdapter.refreshData();
            updateButtons();
        });

        btnJumpToday.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            displayMonth = YearMonth.now();
            selectedDate = LocalDate.now();
            updateMonthLabel();
            calendarAdapter.refreshData();
            updateButtons();
        });

        gvCalendar.setOnItemClickListener((parent, view, position, id) -> {
            LocalDate date = (LocalDate) parent.getItemAtPosition(position);
            if (date == null) return;
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            if (calendarRipple != null) {
                float cx = gvCalendar.getLeft() + view.getLeft() + view.getWidth() * 0.5f;
                float cy = gvCalendar.getTop() + view.getTop() + view.getHeight() * 0.5f;
                calendarRipple.triggerAt(cx, cy, 0.95f);
            }
            if (date.equals(selectedDate)) {
                selectedDate = null;
            } else {
                selectedDate = date;
            }
            calendarAdapter.refreshData();
            updateButtons();
        });

        btnStartPeriod.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            onStartButtonClicked();
        });
        btnEndPeriod.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            onEndButtonClicked();
        });
    }

    private void updateMonthLabel() {
        tvMonthLabel.setText(displayMonth.getYear() + "年" + displayMonth.getMonthValue() + "月");
        YearMonth nowMonth = YearMonth.now();
        boolean isCurrentMonth = displayMonth.equals(nowMonth);
        btnJumpToday.setVisibility(isCurrentMonth && selectedDate == null ? View.INVISIBLE : View.VISIBLE);
    }

    private void updateDefaultDaysUi() {
        tvDefaultDaysSummary.setText("已选 " + defaultPeriodDays + " 天 · 用于预测与快捷记录");
        for (int i = 0; i < defaultDayChips.length; i++) {
            boolean active = QUICK_DAY_OPTIONS[i] == defaultPeriodDays;
            TextView chip = defaultDayChips[i];
            if (active) {
                chip.setBackgroundResource(R.drawable.bg_period_day_option_active);
                chip.setTextColor(Color.WHITE);
                chip.setTypeface(null, Typeface.BOLD);
                chip.setElevation(2f * getResources().getDisplayMetrics().density);
            } else {
                chip.setBackground(null);
                chip.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.text_muted));
                chip.setTypeface(null, Typeface.NORMAL);
                chip.setElevation(0f);
            }
        }
    }

    private String periodCacheKey() {
        return "period_records_" + currentUserId;
    }

    private void applyPeriodResponse(@Nullable AuthApiModels.PeriodListResponse response) {
        if (response == null || response.data == null) return;
        records.clear();
        if (response.data.records != null) {
            records.addAll(response.data.records);
        }
        averageCycleDays = response.data.averageCycleDays;
        predictedNextStart = response.data.predictedNextStart;
        partnerAverageCycleDays = response.data.partnerAverageCycleDays;
        partnerPredictedNextStart = response.data.partnerPredictedNextStart;

        updatePredictionCard();
        updateRecordList();
        updateButtons();
        calendarAdapter.refreshData();
        com.example.couplecredit.utils.SmartReminderScheduler.syncPeriod(
                this, predictedNextStart, partnerPredictedNextStart);
        com.example.couplecredit.widget.WidgetSnapshotStore.updatePeriodPrediction(
                this, predictedNextStart);
    }

    private void loadCachedRecords() {
        String cached = DataLocalCache.get(this, periodCacheKey());
        if (cached == null || cached.isEmpty()) return;
        try {
            AuthApiModels.PeriodListResponse parsed =
                    AuthApiClient.GSON.fromJson(cached, AuthApiModels.PeriodListResponse.class);
            applyPeriodResponse(parsed);
        } catch (Exception ignored) {
        }
    }

    private void loadRecords() {
        AuthApiClient.getPeriodRecords(this, currentUserId, new AuthApiClient.PeriodListCallback() {
            @Override
            public void onSuccess(AuthApiModels.PeriodListResponse response) {
                if (response != null && response.data != null) {
                    DataLocalCache.put(PeriodActivity.this, periodCacheKey(), AuthApiClient.GSON.toJson(response));
                }
                runOnUiThread(() -> applyPeriodResponse(response));
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> Toast.makeText(PeriodActivity.this, "加载失败: " + message, Toast.LENGTH_SHORT).show());
            }
        });
    }

    @Nullable
    private AuthApiModels.PeriodRecordData findActiveOwnPeriodToday() {
        LocalDate today = LocalDate.now();
        for (AuthApiModels.PeriodRecordData r : records) {
            if (r.userId != currentUserId) continue;
            try {
                LocalDate start = LocalDate.parse(r.startDate, isoFmt);
                LocalDate end = r.endDate != null ? LocalDate.parse(r.endDate, isoFmt) : today;
                if (!today.isBefore(start) && !today.isAfter(end)) {
                    return r;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private void updatePredictionCard() {
        LocalDate today = LocalDate.now();
        AuthApiModels.PeriodRecordData activeToday = findActiveOwnPeriodToday();

        // Metrics row
        tvMetricCycle.setText(averageCycleDays != null ? (averageCycleDays + " 天") : "待计算");
        if (predictedNextStart != null) {
            try {
                LocalDate pred = LocalDate.parse(predictedNextStart, isoFmt);
                tvMetricNext.setText(pred.format(cnDayFmt));
            } catch (Exception e) {
                tvMetricNext.setText(predictedNextStart);
            }
        } else {
            tvMetricNext.setText("待记录");
        }

        if (activeToday != null) {
            long dayNum = 1;
            String subtitle;
            try {
                LocalDate start = LocalDate.parse(activeToday.startDate, isoFmt);
                dayNum = Math.max(1, ChronoUnit.DAYS.between(start, today) + 1);
                if (activeToday.endDate != null) {
                    LocalDate end = LocalDate.parse(activeToday.endDate, isoFmt);
                    long total = Math.max(1, ChronoUnit.DAYS.between(start, end) + 1);
                    subtitle = "始于 " + start.format(cnDayFmt) + " · 预计 " + end.format(cnDayFmt) + " 结束（共 " + total + " 天）";
                } else {
                    LocalDate estEnd = start.plusDays(defaultPeriodDays - 1L);
                    subtitle = "始于 " + start.format(cnDayFmt) + " · 按默认 " + defaultPeriodDays + " 天约至 " + estEnd.format(cnDayFmt);
                }
            } catch (Exception e) {
                subtitle = "本期经期记录中";
            }
            tvStatusBadge.setText(activeToday.endDate == null ? "经期进行中" : "本期经期");
            tvHeroHeadline.setText("经期第 " + dayNum + " 天");
            tvPredictionInfo.setText(subtitle);
            tvPredictionEmoji.setText("默认 " + defaultPeriodDays + " 天");
        } else if (averageCycleDays != null && predictedNextStart != null) {
            try {
                LocalDate predicted = LocalDate.parse(predictedNextStart, isoFmt);
                long daysUntil = ChronoUnit.DAYS.between(today, predicted);
                LocalDate predictedEnd = predicted.plusDays(defaultPeriodDays - 1L);
                tvStatusBadge.setText("周期预测");
                if (daysUntil > 0) {
                    tvHeroHeadline.setText("距下次还有 " + daysUntil + " 天");
                    tvPredictionInfo.setText("预计 " + predicted.format(cnDayFmt) + " ~ " + predictedEnd.format(cnDayFmt)
                            + "（按默认 " + defaultPeriodDays + " 天预测）");
                } else if (daysUntil == 0) {
                    tvHeroHeadline.setText("预计今日开始");
                    tvPredictionInfo.setText("预计区间 " + predicted.format(cnDayFmt) + " ~ " + predictedEnd.format(cnDayFmt)
                            + "，记得做好准备");
                } else {
                    tvHeroHeadline.setText("预计已推迟 " + Math.abs(daysUntil) + " 天");
                    tvPredictionInfo.setText("原预计 " + predicted.format(cnDayFmt) + " 开始，可直接记录本期");
                }
                tvPredictionEmoji.setText("周期约 " + averageCycleDays + " 天");
            } catch (Exception e) {
                tvStatusBadge.setText("周期预测");
                tvHeroHeadline.setText("预计 " + predictedNextStart);
                tvPredictionInfo.setText("平均周期 " + averageCycleDays + " 天");
                tvPredictionEmoji.setText("默认 " + defaultPeriodDays + " 天");
            }
        } else {
            tvStatusBadge.setText("周期概览");
            tvHeroHeadline.setText("记录你的节奏");
            tvPredictionInfo.setText("记录至少两次已完成经期，即可智能预测下次日期与区间");
            tvPredictionEmoji.setText("默认 " + defaultPeriodDays + " 天");
        }

        if (partnerAverageCycleDays != null && partnerPredictedNextStart != null) {
            tvPartnerPrediction.setVisibility(View.VISIBLE);
            String partnerNext = partnerPredictedNextStart;
            try {
                partnerNext = LocalDate.parse(partnerPredictedNextStart, isoFmt).format(cnDayFmt);
            } catch (Exception ignored) {
            }
            tvPartnerPrediction.setText("伴侣预测 · 平均周期 " + partnerAverageCycleDays + " 天 · 预计 " + partnerNext + " 开始");
        } else {
            tvPartnerPrediction.setVisibility(View.GONE);
        }
    }

    private void updateRecordList() {
        recordAdapter.submitRecords(records);
        tvRecordCountPill.setText(records.size() + " 次");
        emptyRecordsWrap.setVisibility(records.isEmpty() ? View.VISIBLE : View.GONE);
        rvRecords.setVisibility(records.isEmpty() ? View.GONE : View.VISIBLE);
    }

    @Nullable
    private AuthApiModels.PeriodRecordData findRecordAtDate(LocalDate date) {
        for (AuthApiModels.PeriodRecordData r : records) {
            try {
                LocalDate start = LocalDate.parse(r.startDate, isoFmt);
                LocalDate end = r.endDate != null ? LocalDate.parse(r.endDate, isoFmt) : LocalDate.now();
                if (!date.isBefore(start) && !date.isAfter(end)) return r;
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    @Nullable
    private AuthApiModels.PeriodRecordData findOpenPeriod() {
        for (AuthApiModels.PeriodRecordData r : records) {
            if (r.userId == currentUserId && r.endDate == null) return r;
        }
        return null;
    }

    private void updateButtons() {
        updateMonthLabel();
        if (selectedDate == null) {
            AuthApiModels.PeriodRecordData open = findOpenPeriod();
            tvSelectedHint.setVisibility(View.GONE);
            btnStartPeriod.setText("记录今日（" + defaultPeriodDays + "天）");
            btnStartPeriod.setEnabled(true);
            btnStartPeriod.setAlpha(1.0f);

            btnEndPeriod.setText("结束本期");
            btnEndPeriod.setEnabled(open != null);
            btnEndPeriod.setAlpha(open != null ? 1.0f : 0.45f);
        } else {
            AuthApiModels.PeriodRecordData r = findRecordAtDate(selectedDate);
            tvSelectedHint.setVisibility(View.VISIBLE);
            if (r == null) {
                LocalDate estEnd = selectedDate.plusDays(defaultPeriodDays - 1L);
                tvSelectedHint.setText("已选 " + selectedDate.format(cnDayFmt)
                        + " · 补录将默认设为 " + defaultPeriodDays + " 天（至 " + estEnd.format(cnDayFmt) + "）");
                btnStartPeriod.setText("从 " + selectedDate.format(shortFmt) + " 补录（" + defaultPeriodDays + "天）");
                btnStartPeriod.setEnabled(true);
                btnStartPeriod.setAlpha(1.0f);
                btnEndPeriod.setText("取消选中");
                btnEndPeriod.setEnabled(true);
                btnEndPeriod.setAlpha(1.0f);
            } else if (r.userId != currentUserId) {
                String name = r.userName != null ? r.userName : "伴侣";
                tvSelectedHint.setText("已选 " + selectedDate.format(cnDayFmt) + " · " + name + "的经期记录（只读）");
                btnStartPeriod.setText(name + "的记录");
                btnStartPeriod.setEnabled(false);
                btnStartPeriod.setAlpha(0.45f);
                btnEndPeriod.setText("取消选中");
                btnEndPeriod.setEnabled(true);
                btnEndPeriod.setAlpha(1.0f);
            } else {
                tvSelectedHint.setText("已选 " + selectedDate.format(cnDayFmt) + " · 本人记录（可编辑或删除）");
                btnStartPeriod.setText("编辑此段记录");
                btnStartPeriod.setEnabled(true);
                btnStartPeriod.setAlpha(1.0f);
                btnEndPeriod.setText("删除记录");
                btnEndPeriod.setEnabled(true);
                btnEndPeriod.setAlpha(1.0f);
            }
        }
    }

    private void onStartButtonClicked() {
        if (selectedDate == null) {
            showRecordDialog(null, LocalDate.now());
        } else {
            AuthApiModels.PeriodRecordData r = findRecordAtDate(selectedDate);
            if (r == null) {
                showRecordDialog(null, selectedDate);
            } else if (r.userId == currentUserId) {
                showRecordDialog(r, null);
            }
        }
    }

    private void onEndButtonClicked() {
        if (selectedDate == null) {
            AuthApiModels.PeriodRecordData open = findOpenPeriod();
            if (open == null) {
                Toast.makeText(this, "没有进行中的经期", Toast.LENGTH_SHORT).show();
                return;
            }
            endPeriod(open.id, LocalDate.now());
        } else {
            AuthApiModels.PeriodRecordData r = findRecordAtDate(selectedDate);
            if (r == null || r.userId != currentUserId) {
                selectedDate = null;
                calendarAdapter.refreshData();
                updateButtons();
            } else {
                confirmDeleteRecord(r);
            }
        }
    }

    private void confirmDeleteRecord(AuthApiModels.PeriodRecordData record) {
        com.example.couplecredit.utils.DialogHelper.showConfirm(
                this,
                "删除经期记录",
                "确定要删除 " + record.startDate + " 开始的经期记录吗？",
                "确认删除",
                "取消",
                com.example.couplecredit.utils.DialogHelper.SilkTone.DANGER,
                () -> deleteRecord(record.id));
    }

    // ---- Modern Silk & Ceramic Record / Edit Dialog with Default Days Selector ----

    private void showRecordDialog(@Nullable AuthApiModels.PeriodRecordData existing,
                                  @Nullable LocalDate initialDate) {
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_period_record, null);
        AlertDialog dialog = new AlertDialog.Builder(this, R.style.CustomDialogStyle)
                .setView(dialogView)
                .create();

        TextView tvTitle = dialogView.findViewById(R.id.tv_dialog_title);
        TextView tvSubtitle = dialogView.findViewById(R.id.tv_dialog_subtitle);
        View llStartRow = dialogView.findViewById(R.id.ll_start_date_row);
        TextView tvStart = dialogView.findViewById(R.id.tv_start_date_value);
        TextView tabModeDays = dialogView.findViewById(R.id.tab_mode_days);
        TextView tabModeOngoing = dialogView.findViewById(R.id.tab_mode_ongoing);
        View llDurationSection = dialogView.findViewById(R.id.ll_duration_section);
        View llEndRow = dialogView.findViewById(R.id.ll_end_date_row);
        TextView tvEnd = dialogView.findViewById(R.id.tv_end_date_value);
        EditText etNote = dialogView.findViewById(R.id.et_input);
        Button btnCancel = dialogView.findViewById(R.id.btn_dialog_cancel);
        Button btnSave = dialogView.findViewById(R.id.btn_dialog_save);

        TextView[] dlgDayChips = new TextView[]{
                dialogView.findViewById(R.id.dlg_day_3),
                dialogView.findViewById(R.id.dlg_day_4),
                dialogView.findViewById(R.id.dlg_day_5),
                dialogView.findViewById(R.id.dlg_day_6),
                dialogView.findViewById(R.id.dlg_day_7),
                dialogView.findViewById(R.id.dlg_day_8)
        };

        final LocalDate startInit;
        if (existing != null) {
            LocalDate parsed = LocalDate.now();
            try {
                parsed = LocalDate.parse(existing.startDate, isoFmt);
            } catch (Exception ignored) {
            }
            startInit = parsed;
        } else {
            startInit = initialDate != null ? initialDate : LocalDate.now();
        }

        final LocalDate[] startRef = new LocalDate[]{startInit};
        final boolean[] ongoingRef = new boolean[]{existing != null && existing.endDate == null};
        final int[] durationRef = new int[]{defaultPeriodDays};
        final LocalDate[] endRef = new LocalDate[]{startInit.plusDays(defaultPeriodDays - 1L)};

        if (existing != null && existing.endDate != null) {
            try {
                LocalDate parsedEnd = LocalDate.parse(existing.endDate, isoFmt);
                endRef[0] = parsedEnd.isBefore(startInit) ? startInit : parsedEnd;
                durationRef[0] = (int) Math.max(1, ChronoUnit.DAYS.between(startInit, endRef[0]) + 1);
            } catch (Exception ignored) {
            }
        }
        if (existing != null && existing.note != null) {
            etNote.setText(existing.note);
        }

        if (existing != null) {
            tvTitle.setText("编辑经期记录");
            tvSubtitle.setText("修改起止日期、持续天数或备注");
            btnSave.setText("保存修改");
        } else if (startInit.equals(LocalDate.now())) {
            tvTitle.setText("开始记录今日经期");
            tvSubtitle.setText("已按默认 " + defaultPeriodDays + " 天自动填充，也可切换为进行中");
            btnSave.setText("保存记录");
        } else {
            tvTitle.setText("补录经期");
            tvSubtitle.setText("已按默认 " + defaultPeriodDays + " 天推算结束日期，可按需调整");
            btnSave.setText("确认补录");
        }

        Runnable syncDialogUi = () -> {
            tvStart.setText(startRef[0].format(isoFmt));
            boolean isOngoing = ongoingRef[0];
            int colorTitle = androidx.core.content.ContextCompat.getColor(this, R.color.text_title);
            int colorMuted = androidx.core.content.ContextCompat.getColor(this, R.color.text_muted);
            if (isOngoing) {
                tabModeDays.setBackground(null);
                tabModeDays.setTextColor(colorMuted);
                tabModeDays.setTypeface(null, Typeface.NORMAL);
                tabModeOngoing.setBackgroundResource(R.drawable.bg_todo_segment_active);
                tabModeOngoing.setTextColor(colorTitle);
                tabModeOngoing.setTypeface(null, Typeface.BOLD);
                llDurationSection.setVisibility(View.GONE);
            } else {
                tabModeDays.setBackgroundResource(R.drawable.bg_todo_segment_active);
                tabModeDays.setTextColor(colorTitle);
                tabModeDays.setTypeface(null, Typeface.BOLD);
                tabModeOngoing.setBackground(null);
                tabModeOngoing.setTextColor(colorMuted);
                tabModeOngoing.setTypeface(null, Typeface.NORMAL);
                llDurationSection.setVisibility(View.VISIBLE);
                long computedDays = ChronoUnit.DAYS.between(startRef[0], endRef[0]) + 1;
                tvEnd.setText(endRef[0].format(isoFmt) + "（共 " + computedDays + " 天）");
                for (int i = 0; i < dlgDayChips.length; i++) {
                    boolean active = QUICK_DAY_OPTIONS[i] == computedDays;
                    TextView chip = dlgDayChips[i];
                    if (active) {
                        chip.setBackgroundResource(R.drawable.bg_period_day_option_active);
                        chip.setTextColor(Color.WHITE);
                        chip.setTypeface(null, Typeface.BOLD);
                    } else {
                        chip.setBackground(null);
                        chip.setTextColor(colorMuted);
                        chip.setTypeface(null, Typeface.NORMAL);
                    }
                }
            }
        };

        LiquidWaterRippleDrawable.attachTapRipple(tabModeDays, 10f, ROSE_ACCENT);
        LiquidWaterRippleDrawable.attachTapRipple(tabModeOngoing, 10f, ROSE_ACCENT);
        LiquidWaterRippleDrawable.attachTapRipple(llStartRow, 14f, ROSE_ACCENT);
        LiquidWaterRippleDrawable.attachTapRipple(llEndRow, 14f, ROSE_ACCENT);

        tabModeDays.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            ongoingRef[0] = false;
            if (endRef[0].isBefore(startRef[0])) {
                endRef[0] = startRef[0].plusDays(Math.max(1, durationRef[0]) - 1L);
            }
            syncDialogUi.run();
        });

        tabModeOngoing.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            ongoingRef[0] = true;
            syncDialogUi.run();
        });

        for (int i = 0; i < dlgDayChips.length; i++) {
            final int days = QUICK_DAY_OPTIONS[i];
            LiquidWaterRippleDrawable.attachTapRipple(dlgDayChips[i], 10f, ROSE_ACCENT);
            dlgDayChips[i].setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                ongoingRef[0] = false;
                durationRef[0] = days;
                endRef[0] = startRef[0].plusDays(days - 1L);
                syncDialogUi.run();
            });
        }

        llStartRow.setOnClickListener(v -> pickDate(startRef[0], picked -> {
            startRef[0] = picked;
            if (!ongoingRef[0]) {
                endRef[0] = picked.plusDays(Math.max(1, durationRef[0]) - 1L);
            }
            syncDialogUi.run();
        }));

        llEndRow.setOnClickListener(v -> pickDate(endRef[0], picked -> {
            if (picked.isBefore(startRef[0])) {
                Toast.makeText(this, "结束日期不能早于开始日期", Toast.LENGTH_SHORT).show();
                return;
            }
            endRef[0] = picked;
            durationRef[0] = (int) Math.max(1, ChronoUnit.DAYS.between(startRef[0], picked) + 1);
            syncDialogUi.run();
        }));

        btnCancel.setOnClickListener(v -> dialog.dismiss());

        btnSave.setOnClickListener(v -> {
            String startIso = startRef[0].format(isoFmt);
            String endIso = ongoingRef[0] ? null : endRef[0].format(isoFmt);
            String note = etNote.getText().toString().trim();
            btnSave.setEnabled(false);

            if (existing == null) {
                AuthApiModels.CreatePeriodRequest req = new AuthApiModels.CreatePeriodRequest(
                        currentUserId, startIso, endIso, note);
                AuthApiClient.createPeriodRecord(this, req, new AuthApiClient.PeriodCreateCallback() {
                    @Override
                    public void onSuccess(int createdId) {
                        if (endIso != null && createdId > 0) {
                            // 兼容尚未升级 POST endDate 的线上服务端：紧跟一次 PUT 确保结束日期准确落库
                            AuthApiModels.UpdatePeriodRequest patch = new AuthApiModels.UpdatePeriodRequest(
                                    currentUserId, startIso, endIso, note);
                            AuthApiClient.updatePeriodRecord(PeriodActivity.this, createdId, patch,
                                    new AuthApiClient.MutationCallback() {
                                        @Override
                                        public void onSuccess() {
                                            runOnUiThread(() -> {
                                                dialog.dismiss();
                                                Toast.makeText(PeriodActivity.this, "已记录", Toast.LENGTH_SHORT).show();
                                                selectedDate = null;
                                                loadRecords();
                                            });
                                        }

                                        @Override
                                        public void onError(String message) {
                                            runOnUiThread(() -> {
                                                dialog.dismiss();
                                                Toast.makeText(PeriodActivity.this, "已记录开始日期，结束日期同步失败: " + message, Toast.LENGTH_SHORT).show();
                                                selectedDate = null;
                                                loadRecords();
                                            });
                                        }
                                    });
                        } else {
                            runOnUiThread(() -> {
                                dialog.dismiss();
                                Toast.makeText(PeriodActivity.this, "已记录", Toast.LENGTH_SHORT).show();
                                selectedDate = null;
                                loadRecords();
                            });
                        }
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> {
                            btnSave.setEnabled(true);
                            Toast.makeText(PeriodActivity.this, "记录失败: " + message, Toast.LENGTH_SHORT).show();
                        });
                    }
                });
            } else {
                AuthApiModels.UpdatePeriodRequest req = new AuthApiModels.UpdatePeriodRequest(
                        currentUserId, startIso, endIso, note);
                AuthApiClient.updatePeriodRecord(this, existing.id, req, new AuthApiClient.MutationCallback() {
                    @Override
                    public void onSuccess() {
                        runOnUiThread(() -> {
                            dialog.dismiss();
                            Toast.makeText(PeriodActivity.this, "已更新", Toast.LENGTH_SHORT).show();
                            selectedDate = null;
                            loadRecords();
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> {
                            btnSave.setEnabled(true);
                            Toast.makeText(PeriodActivity.this, "更新失败: " + message, Toast.LENGTH_SHORT).show();
                        });
                    }
                });
            }
        });

        syncDialogUi.run();
        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog, ROSE_ACCENT);
        if (dialog.getWindow() != null) {
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.90f);
            dialog.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void pickDate(LocalDate current, OnDatePicked callback) {
        LocalDate cur = current != null ? current : LocalDate.now();
        new DatePickerDialog(this, (view, y, m, day) -> {
            callback.onPicked(LocalDate.of(y, m + 1, day));
        }, cur.getYear(), cur.getMonthValue() - 1, cur.getDayOfMonth()).show();
    }

    interface OnDatePicked {
        void onPicked(LocalDate date);
    }

    private void endPeriod(int recordId, LocalDate endDate) {
        AuthApiModels.UpdatePeriodRequest req = new AuthApiModels.UpdatePeriodRequest(
                currentUserId, null, endDate.format(isoFmt), null);
        AuthApiClient.updatePeriodRecord(this, recordId, req, new AuthApiClient.MutationCallback() {
            @Override
            public void onSuccess() {
                runOnUiThread(() -> {
                    Toast.makeText(PeriodActivity.this, "已结束本期经期", Toast.LENGTH_SHORT).show();
                    loadRecords();
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> Toast.makeText(PeriodActivity.this, "操作失败: " + message, Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void deleteRecord(int recordId) {
        AuthApiClient.deletePeriodRecord(this, recordId, currentUserId, new AuthApiClient.MutationCallback() {
            @Override
            public void onSuccess() {
                runOnUiThread(() -> {
                    Toast.makeText(PeriodActivity.this, "已删除", Toast.LENGTH_SHORT).show();
                    selectedDate = null;
                    loadRecords();
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> Toast.makeText(PeriodActivity.this, "删除失败: " + message, Toast.LENGTH_SHORT).show());
            }
        });
    }

    // ---- Calendar Grid Adapter (Connected Range Capsules + Zero-Alloc Drawables) ----

    class CalendarGridAdapter extends BaseAdapter {
        private final LayoutInflater inflater;
        private final float density;
        private final List<LocalDate> dayCells = new ArrayList<>();
        private final Set<LocalDate> periodDays = new HashSet<>();
        private final Set<LocalDate> partnerDays = new HashSet<>();
        private final Set<LocalDate> predictedDays = new HashSet<>();

        // Cached range drawables: 0=single, 1=start, 2=middle, 3=end
        private final GradientDrawable[] ownBands = new GradientDrawable[4];
        private final GradientDrawable[] partnerBands = new GradientDrawable[4];
        private final GradientDrawable[] predictedBands = new GradientDrawable[4];
        private final GradientDrawable selectedCircle;
        private final GradientDrawable todayRing;
        private final int colorRoseDeep;
        private final int colorRoseAccent;
        private final int colorLavenderDeep;
        private final int colorDayDefault;

        CalendarGridAdapter(Context context) {
            inflater = LayoutInflater.from(context);
            density = context.getResources().getDisplayMetrics().density;
            float pillR = 17f * density;
            colorRoseDeep = androidx.core.content.ContextCompat.getColor(context, R.color.period_rose_deep);
            colorRoseAccent = androidx.core.content.ContextCompat.getColor(context, R.color.period_rose_accent);
            colorLavenderDeep = androidx.core.content.ContextCompat.getColor(context, R.color.period_lavender_deep);
            colorDayDefault = androidx.core.content.ContextCompat.getColor(context, R.color.text_body);
            int bandOwn = androidx.core.content.ContextCompat.getColor(context, R.color.period_band_own);
            int bandPartner = androidx.core.content.ContextCompat.getColor(context, R.color.period_band_partner);
            int bandPredicted = androidx.core.content.ContextCompat.getColor(context, R.color.period_band_predicted);
            int bandPredictedStroke = androidx.core.content.ContextCompat.getColor(context, R.color.period_band_predicted_stroke);
            for (int kind = 0; kind < 4; kind++) {
                ownBands[kind] = buildBand(bandOwn, 0, false, pillR, kind);
                partnerBands[kind] = buildBand(bandPartner, 0, false, pillR, kind);
                predictedBands[kind] = buildBand(bandPredicted, bandPredictedStroke, true, pillR, kind);
            }
            selectedCircle = new GradientDrawable();
            selectedCircle.setShape(GradientDrawable.OVAL);
            selectedCircle.setColor(colorRoseAccent);

            todayRing = new GradientDrawable();
            todayRing.setShape(GradientDrawable.OVAL);
            todayRing.setColor(Color.TRANSPARENT);
            todayRing.setStroke(Math.round(1.6f * density), colorRoseAccent);
        }

        private GradientDrawable buildBand(@ColorInt int fillColor, @ColorInt int strokeColor,
                                           boolean dashed, float r, int kind) {
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.RECTANGLE);
            gd.setColor(fillColor);
            float[] radii;
            if (kind == 0) {
                radii = new float[]{r, r, r, r, r, r, r, r};
            } else if (kind == 1) {
                radii = new float[]{r, r, 0f, 0f, 0f, 0f, r, r};
            } else if (kind == 2) {
                radii = new float[]{0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f};
            } else {
                radii = new float[]{0f, 0f, r, r, r, r, 0f, 0f};
            }
            gd.setCornerRadii(radii);
            if (strokeColor != 0) {
                int w = Math.max(1, Math.round(1.1f * density));
                if (dashed) {
                    gd.setStroke(w, strokeColor, 3.5f * density, 2.5f * density);
                } else {
                    gd.setStroke(w, strokeColor);
                }
            }
            return gd;
        }

        void refreshData() {
            dayCells.clear();
            periodDays.clear();
            partnerDays.clear();
            predictedDays.clear();

            LocalDate firstOfMonth = displayMonth.atDay(1);
            int daysInMonth = displayMonth.lengthOfMonth();
            int startDayOfWeek = firstOfMonth.getDayOfWeek().getValue() % 7;

            for (int i = 0; i < startDayOfWeek; i++) {
                dayCells.add(null);
            }
            for (int day = 1; day <= daysInMonth; day++) {
                dayCells.add(firstOfMonth.withDayOfMonth(day));
            }

            LocalDate today = LocalDate.now();
            for (AuthApiModels.PeriodRecordData r : records) {
                try {
                    LocalDate start = LocalDate.parse(r.startDate, isoFmt);
                    LocalDate end = r.endDate != null ? LocalDate.parse(r.endDate, isoFmt) : today;
                    Set<LocalDate> target = r.userId == currentUserId ? periodDays : partnerDays;
                    for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
                        target.add(d);
                    }
                } catch (Exception ignored) {
                }
            }

            if (predictedNextStart != null && averageCycleDays != null) {
                try {
                    LocalDate predicted = LocalDate.parse(predictedNextStart, isoFmt);
                    for (int i = 0; i < defaultPeriodDays; i++) {
                        predictedDays.add(predicted.plusDays(i));
                    }
                } catch (Exception ignored) {
                }
            }
            notifyDataSetChanged();
        }

        private int rangeKind(Set<LocalDate> set, LocalDate date, int col) {
            boolean hasPrev = col > 0 && set.contains(date.minusDays(1));
            boolean hasNext = col < 6 && set.contains(date.plusDays(1));
            if (hasPrev && hasNext) return 2;
            if (hasPrev) return 3;
            if (hasNext) return 1;
            return 0;
        }

        @Override
        public int getCount() {
            return dayCells.size();
        }

        @Override
        public Object getItem(int position) {
            return dayCells.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                convertView = inflater.inflate(R.layout.item_calendar_day, parent, false);
            }

            View vBand = convertView.findViewById(R.id.v_range_band);
            TextView tvDay = convertView.findViewById(R.id.tv_day);
            View vIndicator = convertView.findViewById(R.id.v_indicator);

            LocalDate date = dayCells.get(position);
            if (date == null) {
                vBand.setVisibility(View.GONE);
                tvDay.setText("");
                tvDay.setBackground(null);
                tvDay.setTextColor(Color.TRANSPARENT);
                vIndicator.setVisibility(View.GONE);
                return convertView;
            }

            int col = position % 7;
            tvDay.setText(String.valueOf(date.getDayOfMonth()));

            LocalDate today = LocalDate.now();
            boolean isToday = date.equals(today);
            boolean isPeriod = periodDays.contains(date);
            boolean isPartner = partnerDays.contains(date);
            boolean isPredicted = predictedDays.contains(date);
            boolean isSelected = date.equals(selectedDate);

            // 1. Connected range strip behind number
            if (isPeriod) {
                vBand.setVisibility(View.VISIBLE);
                vBand.setBackground(ownBands[rangeKind(periodDays, date, col)]);
            } else if (isPartner) {
                vBand.setVisibility(View.VISIBLE);
                vBand.setBackground(partnerBands[rangeKind(partnerDays, date, col)]);
            } else if (isPredicted) {
                vBand.setVisibility(View.VISIBLE);
                vBand.setBackground(predictedBands[rangeKind(predictedDays, date, col)]);
            } else {
                vBand.setVisibility(View.GONE);
            }

            // 2. Day badge foreground & typography
            if (isSelected) {
                tvDay.setBackground(selectedCircle);
                tvDay.setTextColor(Color.WHITE);
                tvDay.setTypeface(null, Typeface.BOLD);
            } else if (isToday) {
                tvDay.setBackground(todayRing);
                tvDay.setTextColor(colorRoseDeep);
                tvDay.setTypeface(null, Typeface.BOLD);
            } else if (isPeriod) {
                tvDay.setBackground(null);
                tvDay.setTextColor(colorRoseDeep);
                tvDay.setTypeface(null, Typeface.BOLD);
            } else if (isPartner) {
                tvDay.setBackground(null);
                tvDay.setTextColor(colorLavenderDeep);
                tvDay.setTypeface(null, Typeface.BOLD);
            } else if (isPredicted) {
                tvDay.setBackground(null);
                tvDay.setTextColor(colorRoseAccent);
                tvDay.setTypeface(null, Typeface.NORMAL);
            } else {
                tvDay.setBackground(null);
                tvDay.setTextColor(colorDayDefault);
                tvDay.setTypeface(null, Typeface.NORMAL);
            }

            // 3. Minimal dot indicator (only when partner overlaps own period, avoiding ring clash on Today)
            if (isPeriod && isPartner) {
                vIndicator.setVisibility(View.VISIBLE);
                vIndicator.setBackgroundResource(R.drawable.bg_period_partner_dot);
            } else {
                vIndicator.setVisibility(View.GONE);
            }

            return convertView;
        }
    }

    // ---- Record List Adapter ----

    static class RecordAdapter extends RecyclerView.Adapter<RecordAdapter.ViewHolder> {
        private final List<AuthApiModels.PeriodRecordData> records = new ArrayList<>();
        private final List<String> fingerprints = new ArrayList<>();
        private final int currentUserId;
        private final DateTimeFormatter dotFmt;
        private final Listener listener;
        private final DateTimeFormatter isoFmt = DateTimeFormatter.ISO_LOCAL_DATE;

        interface Listener {
            void onEdit(AuthApiModels.PeriodRecordData record);
            void onDelete(AuthApiModels.PeriodRecordData record);
        }

        static class ViewHolder extends RecyclerView.ViewHolder {
            final View accent;
            final TextView tvDateRange;
            final TextView tvOwnerBadge;
            final TextView tvDuration;
            final TextView tvNote;
            final ImageButton btnDelete;

            ViewHolder(View v) {
                super(v);
                accent = v.findViewById(R.id.v_record_accent);
                tvDateRange = v.findViewById(R.id.tv_date_range);
                tvOwnerBadge = v.findViewById(R.id.tv_owner_badge);
                tvDuration = v.findViewById(R.id.tv_duration);
                tvNote = v.findViewById(R.id.tv_record_note);
                btnDelete = v.findViewById(R.id.btn_delete_record);
                LiquidWaterRippleDrawable.attachTapRipple(v, 22f, ROSE_ACCENT);
            }
        }

        RecordAdapter(List<AuthApiModels.PeriodRecordData> initialRecords, int currentUserId,
                      DateTimeFormatter dotFmt, Listener listener) {
            this.currentUserId = currentUserId;
            this.dotFmt = dotFmt;
            this.listener = listener;
            if (initialRecords != null) {
                for (AuthApiModels.PeriodRecordData item : initialRecords) {
                    this.records.add(item);
                    this.fingerprints.add(fingerprintOf(item));
                }
            }
        }

        void submitRecords(List<AuthApiModels.PeriodRecordData> nextRecords) {
            List<AuthApiModels.PeriodRecordData> oldItems = new ArrayList<>(records);
            List<String> oldPrints = new ArrayList<>(fingerprints);
            List<AuthApiModels.PeriodRecordData> newItems = nextRecords != null ? new ArrayList<>(nextRecords) : new ArrayList<>();
            List<String> newPrints = new ArrayList<>(newItems.size());
            for (AuthApiModels.PeriodRecordData item : newItems) {
                newPrints.add(fingerprintOf(item));
            }
            DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
                @Override public int getOldListSize() { return oldItems.size(); }
                @Override public int getNewListSize() { return newItems.size(); }
                @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                    return recordStableId(oldItems.get(oldPos)).equals(recordStableId(newItems.get(newPos)));
                }
                @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                    return oldPrints.get(oldPos).equals(newPrints.get(newPos));
                }
            });
            records.clear();
            records.addAll(newItems);
            fingerprints.clear();
            fingerprints.addAll(newPrints);
            diff.dispatchUpdatesTo(this);
        }

        private static String recordStableId(AuthApiModels.PeriodRecordData r) {
            if (r == null) return "";
            return r.id > 0 ? ("id:" + r.id) : (r.userId + ":" + r.startDate);
        }

        private static String fingerprintOf(AuthApiModels.PeriodRecordData r) {
            if (r == null) return "";
            return r.id + "|" + r.userId + "|" + r.startDate + "|" + r.endDate + "|" + r.note + "|" + r.userName;
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_period_record, parent, false);
            return new ViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder h, int pos) {
            AuthApiModels.PeriodRecordData r = records.get(pos);
            boolean isOwn = r.userId == currentUserId;

            String startLabel = r.startDate;
            try {
                startLabel = LocalDate.parse(r.startDate, isoFmt).format(dotFmt);
            } catch (Exception ignored) {
            }

            if (r.endDate != null) {
                String endLabel = r.endDate;
                try {
                    LocalDate start = LocalDate.parse(r.startDate, isoFmt);
                    LocalDate end = LocalDate.parse(r.endDate, isoFmt);
                    endLabel = end.format(dotFmt);
                    long days = Math.max(1, ChronoUnit.DAYS.between(start, end) + 1);
                    h.tvDuration.setText("持续 " + days + " 天");
                } catch (Exception e) {
                    h.tvDuration.setText("");
                }
                h.tvDateRange.setText(startLabel + " — " + endLabel);
            } else {
                h.tvDateRange.setText(startLabel + " — 进行中");
                try {
                    LocalDate start = LocalDate.parse(r.startDate, isoFmt);
                    long days = Math.max(1, ChronoUnit.DAYS.between(start, LocalDate.now()) + 1);
                    h.tvDuration.setText("进行中 · 第 " + days + " 天");
                } catch (Exception e) {
                    h.tvDuration.setText("进行中");
                }
            }

            if (isOwn) {
                h.accent.setBackgroundResource(R.drawable.bg_period_day);
                h.tvOwnerBadge.setBackgroundResource(R.drawable.bg_period_pill_soft_rose);
                h.tvOwnerBadge.setTextColor(androidx.core.content.ContextCompat.getColor(h.itemView.getContext(), R.color.period_rose_deep));
                h.tvOwnerBadge.setText("本人");
                h.btnDelete.setVisibility(View.VISIBLE);
                h.btnDelete.setOnClickListener(v -> listener.onDelete(r));
            } else {
                h.accent.setBackgroundResource(R.drawable.bg_period_partner_dot);
                h.tvOwnerBadge.setBackgroundResource(R.drawable.bg_period_pill_soft_lavender);
                h.tvOwnerBadge.setTextColor(androidx.core.content.ContextCompat.getColor(h.itemView.getContext(), R.color.period_lavender_deep));
                h.tvOwnerBadge.setText(r.userName != null ? r.userName : "伴侣");
                h.btnDelete.setVisibility(View.GONE);
            }

            h.itemView.setOnClickListener(v -> listener.onEdit(r));

            if (r.note != null && !r.note.isEmpty()) {
                h.tvNote.setVisibility(View.VISIBLE);
                h.tvNote.setText(r.note);
            } else {
                h.tvNote.setVisibility(View.GONE);
            }
        }

        @Override
        public int getItemCount() {
            return records.size();
        }
    }
}
