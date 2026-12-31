package com.example.couplecredit.activity;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.RequestManager;
import com.example.couplecredit.R;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.api.FoodVisionModels;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.CalorieFormatUtils;
import com.example.couplecredit.utils.DataRefreshBus;
import com.example.couplecredit.utils.DialogHelper;
import com.example.couplecredit.utils.FoodImageRequest;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.widget.MealPhotoAnnotationView;
import com.example.couplecredit.widget.MealPhotoAnnotationLayout;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;
import com.example.couplecredit.widget.liquid.LiquidWindowStyler;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class CalorieActivity extends AppCompatActivity {

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.getDefault());

    private TextView tvDate;
    private TextView tvDateSubtitle;
    private TextView tvIntakeLabel;
    private TextView tvTotal;
    private TextView tvGoalSummary;
    private TextView tvSources;
    private TextView tvSourceCook;
    private TextView tvSourceEatOut;
    private TextView tvSourceManual;
    private TextView tvProgressLabel;
    private TextView tvRemaining;
    private TextView tvRecordsTitle;
    private TextView tvRecordsCount;
    private TextView tvMacros;
    private TextView tvEmpty;
    private LinearLayout llHomeAmounts;
    private ProgressBar progressBar;
    private RecyclerView rvRecords;
    private RecordAdapter adapter;
    private final List<AuthApiModels.MealRecord> records = new ArrayList<>();
    private final List<AuthApiModels.RestaurantItemData> restaurants = new ArrayList<>();
    private LocalDate selectedDate = LocalDate.now();
    private AuthApiModels.CalorieSummaryData currentSummary;
    private ActivityResultLauncher<Intent> foodAiLauncher;
    private int summaryRequestVersion;
    private int currentProgressDrawableRes = R.drawable.calorie_home_progress;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_calorie);
        SystemBarUtils.apply(this, findViewById(R.id.calorie_root), true);

        ImageButton btnBack = findViewById(R.id.btn_calorie_back);
        TextView btnGoal = findViewById(R.id.btn_calorie_goal);
        View btnPrev = findViewById(R.id.btn_prev_date);
        View btnNext = findViewById(R.id.btn_next_date);
        View btnAi = findViewById(R.id.btn_record_ai);
        View btnEatOut = findViewById(R.id.btn_record_eat_out);
        View btnManual = findViewById(R.id.btn_record_manual);
        tvDate = findViewById(R.id.tv_calorie_date);
        tvDateSubtitle = findViewById(R.id.tv_calorie_date_subtitle);
        tvIntakeLabel = findViewById(R.id.tv_calorie_intake_label);
        tvTotal = findViewById(R.id.tv_calorie_total);
        tvGoalSummary = findViewById(R.id.tv_calorie_goal_summary);
        tvSources = findViewById(R.id.tv_calorie_sources);
        tvSourceCook = findViewById(R.id.tv_calorie_source_cook);
        tvSourceEatOut = findViewById(R.id.tv_calorie_source_eat_out);
        tvSourceManual = findViewById(R.id.tv_calorie_source_manual);
        tvProgressLabel = findViewById(R.id.tv_calorie_progress_label);
        tvRemaining = findViewById(R.id.tv_calorie_remaining);
        tvRecordsTitle = findViewById(R.id.tv_calorie_records_title);
        tvRecordsCount = findViewById(R.id.tv_calorie_records_count);
        tvMacros = findViewById(R.id.tv_calorie_macros);
        tvEmpty = findViewById(R.id.tv_calorie_empty);
        llHomeAmounts = findViewById(R.id.ll_calorie_amounts);
        progressBar = findViewById(R.id.progress_calorie_total);
        rvRecords = findViewById(R.id.rv_calorie_records);

        rvRecords.setLayoutManager(new LinearLayoutManager(this));
        rvRecords.setNestedScrollingEnabled(false);
        adapter = new RecordAdapter();
        rvRecords.setAdapter(adapter);
        renderSummary(null);

        btnBack.setOnClickListener(v -> finish());
        btnGoal.setOnClickListener(v -> showGoalDialog());
        btnPrev.setOnClickListener(v -> {
            selectedDate = selectedDate.minusDays(1);
            renderSummary(null);
            loadSummary();
        });
        btnNext.setOnClickListener(v -> {
            selectedDate = selectedDate.plusDays(1);
            renderSummary(null);
            loadSummary();
        });
        btnEatOut.setOnClickListener(v -> showRecordDialog(true));
        btnManual.setOnClickListener(v -> showRecordDialog(false));

        LiquidWaterRippleDrawable.attachTapRipple(btnBack, 19f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnGoal, 18f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnPrev, 20f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnNext, 20f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnAi, 20f, 0xFFFFFFFF);
        LiquidWaterRippleDrawable.attachTapRipple(btnEatOut, 20f, 0xFFD97706);
        LiquidWaterRippleDrawable.attachTapRipple(btnManual, 20f, 0xFF07C160);

        // 拍照识别：草稿在 FoodAiActivity 里确认后才落库；返回时若用户选择「切到手动输入」则直接开弹窗
        foodAiLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null
                            && result.getData().getBooleanExtra(FoodAiActivity.EXTRA_OPEN_MANUAL, false)) {
                        showRecordDialog(false);
                    }
                });
        btnAi.setOnClickListener(v -> {
            Intent intent = new Intent(this, FoodAiActivity.class);
            intent.putExtra(FoodAiActivity.EXTRA_DATE, selectedDate.format(DATE_FORMATTER));
            foodAiLauncher.launch(intent);
        });

        loadRestaurants();
        loadSummary();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadSummary();
    }

    private void loadRestaurants() {
        int userId = UserInfoManager.getCurrentUserId(this);
        if (userId <= 0) return;
        AuthApiClient.queryRestaurants(this, userId, new AuthApiClient.RestaurantListCallback() {
            @Override public void onSuccess(AuthApiModels.RestaurantListResponse response) {
                runOnUiThread(() -> {
                    restaurants.clear();
                    if (response != null && response.data != null && response.data.items != null) {
                        restaurants.addAll(response.data.items);
                    }
                });
            }
            @Override public void onError(String message) { }
        });
    }

    private void loadSummary() {
        int userId = UserInfoManager.getCurrentUserId(this);
        if (userId <= 0) {
            finish();
            return;
        }
        String date = selectedDate.format(DATE_FORMATTER);
        int requestVersion = ++summaryRequestVersion;
        AuthApiClient.getCalorieHistory(this, userId, date, new AuthApiClient.CalorieSummaryCallback() {
            @Override
            public void onSuccess(AuthApiModels.CalorieSummaryResponse response) {
                runOnUiThread(() -> {
                    if (requestVersion != summaryRequestVersion || !date.equals(selectedDate.format(DATE_FORMATTER))) return;
                    AuthApiModels.CalorieSummaryData data = response != null ? response.data : null;
                    if (data != null && !TextUtils.isEmpty(data.date) && !date.equals(data.date)) return;
                    renderSummary(data);
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    if (requestVersion == summaryRequestVersion && date.equals(selectedDate.format(DATE_FORMATTER))) {
                        if (currentSummary == null) tvEmpty.setText("记录加载失败");
                        Toast.makeText(CalorieActivity.this, message, Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void renderSummary(AuthApiModels.CalorieSummaryData data) {
        currentSummary = data;
        LocalDate today = LocalDate.now();
        boolean isToday = selectedDate.equals(today);
        tvDate.setText(isToday ? "今天" : "当天");
        String datePattern = selectedDate.getYear() == today.getYear() ? "M月d日 · E" : "yyyy年M月d日 · E";
        tvDateSubtitle.setText(selectedDate.format(DateTimeFormatter.ofPattern(datePattern, Locale.CHINA)));
        tvIntakeLabel.setText(isToday ? "今日摄入" : "当天摄入");
        tvRecordsTitle.setText(isToday ? "今日记录" : "当天记录");
        if (data == null) {
            tvTotal.setText("— kcal");
            tvGoalSummary.setText("目标\n— kcal");
            configureHomeAmountLayout("— kcal", "— kcal");
            tvRemaining.setText("摄入和目标待加载");
            tvProgressLabel.setText("—");
            tvSourceCook.setText("— kcal");
            tvSourceEatOut.setText("— kcal");
            tvSourceManual.setText("— kcal");
            tvSources.setText("烹饪 —  外食 —  手动 —");
            adapter.submitRecords(java.util.Collections.emptyList());
            renderMacros(records);
            applyProgressDrawable(R.drawable.calorie_home_progress);
            progressBar.setProgress(0);
            tvRemaining.setTextColor(ContextCompat.getColor(this, R.color.text_muted));
            tvProgressLabel.setTextColor(ContextCompat.getColor(this, R.color.text_muted));
            updateEmptyState();
            return;
        }

        String totalCoverage = data.nutritionCoverage == null ? null : data.nutritionCoverage.calories;
        boolean hasTotal = !"unknown".equals(FoodVisionModels.coverageState(data.totalCalories, totalCoverage));
        boolean completeTotal = hasTotal && !"partial".equals(totalCoverage);
        boolean hasGoal = Double.isFinite(data.dailyGoal) && data.dailyGoal >= 0;
        String totalText = coveredCalories(data.totalCalories, totalCoverage);
        String goalText = hasGoal ? formatCalories(data.dailyGoal) : "— kcal";
        setHomeCalories(tvTotal, totalText);
        tvGoalSummary.setText("目标\n" + goalText);
        configureHomeAmountLayout(totalText, goalText);
        boolean overGoal = completeTotal && hasGoal && data.totalCalories > data.dailyGoal;
        boolean hasProgress = completeTotal && Double.isFinite(data.progress) && data.progress >= 0;
        boolean nearGoal = !overGoal && hasProgress && data.progress >= 85d;
        if (completeTotal && hasGoal) {
            double remaining = data.dailyGoal - data.totalCalories;
            tvRemaining.setText(remaining >= 0 ? "还可摄入 " + formatCalories(remaining)
                    : "已超出 " + formatCalories(-remaining));
        } else {
            tvRemaining.setText(hasTotal && "partial".equals(totalCoverage)
                    ? "摄入仅部分已知" : "摄入或目标暂不可用");
        }
        int statusColor = overGoal ? Color.parseColor("#C94A3F")
                : nearGoal ? Color.parseColor("#B26A00")
                : ContextCompat.getColor(this, R.color.text_muted);
        tvRemaining.setTextColor(statusColor);
        tvProgressLabel.setTextColor(overGoal ? Color.parseColor("#C94A3F")
                : nearGoal ? Color.parseColor("#B26A00")
                : ContextCompat.getColor(this, R.color.brand_green_deep));
        applyProgressDrawable(overGoal ? R.drawable.bg_calorie_progress_over
                : nearGoal ? R.drawable.bg_calorie_progress_warn
                : R.drawable.calorie_home_progress);
        progressBar.setProgress(hasProgress ? (int) Math.round(Math.min(100, data.progress)) : 0);
        tvProgressLabel.setText(hasProgress ? formatPlain(data.progress) + "%" : "—");
        AuthApiModels.SourceCalorieCoverage sourceCoverage = data.sourceCalorieCoverage;
        String cook = data.sourceTotals == null ? "— kcal" : coveredCalories(data.sourceTotals.cook,
                sourceCoverage == null ? null : sourceCoverage.cook);
        String eatOut = data.sourceTotals == null ? "— kcal" : coveredCalories(data.sourceTotals.eatOut,
                sourceCoverage == null ? null : sourceCoverage.eatOut);
        String manual = data.sourceTotals == null ? "— kcal" : coveredCalories(data.sourceTotals.manual,
                sourceCoverage == null ? null : sourceCoverage.manual);
        tvSourceCook.setText(cook);
        tvSourceEatOut.setText(eatOut);
        tvSourceManual.setText(manual);
        tvSources.setText("烹饪 " + cook + "  外食 " + eatOut + "  手动 " + manual);
        List<AuthApiModels.MealRecord> nextRecords = new ArrayList<>();
        if (data.records != null) {
            for (AuthApiModels.MealRecord record : data.records) if (record != null) nextRecords.add(record);
        }
        adapter.submitRecords(nextRecords);
        renderMacros(records);
        updateEmptyState();
    }

    private String coveredCalories(Double value, String coverage) {
        String state = FoodVisionModels.coverageState(value, coverage);
        return "unknown".equals(state) ? "— kcal" : formatCalories(value)
                + ("partial".equals(state) ? "（部分）" : "");
    }

    private void applyProgressDrawable(int drawableRes) {
        if (currentProgressDrawableRes == drawableRes) return;
        currentProgressDrawableRes = drawableRes;
        android.graphics.drawable.Drawable next = ContextCompat.getDrawable(this, drawableRes);
        if (next == null) return;
        android.graphics.drawable.Drawable current = progressBar.getProgressDrawable();
        if (current != null) {
            next.setBounds(current.getBounds());
        }
        progressBar.setProgressDrawable(next);
    }

    /** 大字或超长数值时改为纵排，避免把热量和 kcal 限制在不足的横向空间里。 */
    private void configureHomeAmountLayout(String total, String goal) {
        boolean stack = getResources().getConfiguration().fontScale >= 1.4f
                || total.length() > 11 || goal.length() > 11;
        llHomeAmounts.setOrientation(stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams totalParams = (LinearLayout.LayoutParams) tvTotal.getLayoutParams();
        totalParams.width = stack ? ViewGroup.LayoutParams.MATCH_PARENT : 0;
        totalParams.weight = stack ? 0 : 1;
        tvTotal.setLayoutParams(totalParams);
        LinearLayout.LayoutParams goalParams = (LinearLayout.LayoutParams) tvGoalSummary.getLayoutParams();
        goalParams.width = stack ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT;
        goalParams.setMarginStart(stack ? 0 : homeDp(10));
        goalParams.topMargin = stack ? homeDp(4) : 0;
        tvGoalSummary.setLayoutParams(goalParams);
        tvGoalSummary.setGravity(stack ? android.view.Gravity.START : android.view.Gravity.END);
        tvGoalSummary.setMaxWidth(stack ? Integer.MAX_VALUE : homeDp(130));
    }

    private void setHomeCalories(TextView view, String text) {
        SpannableString amount = new SpannableString(text);
        int unit = text.lastIndexOf(" kcal");
        if (unit >= 0) {
            amount.setSpan(new RelativeSizeSpan(0.5f), unit, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            amount.setSpan(new ForegroundColorSpan(Color.parseColor("#7A827E")),
                    unit, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        view.setText(amount);
    }

    private void updateEmptyState() {
        boolean empty = records.isEmpty();
        tvRecordsCount.setText(currentSummary == null ? "—" : records.size() + " 条");
        tvEmpty.setText(currentSummary == null ? "正在加载记录…" : "当天还没有热量记录");
        tvEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        rvRecords.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void showGoalDialog() {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_calorie_goal, null);
        AlertDialog dialog = new AlertDialog.Builder(this, R.style.CustomDialogStyle).setView(view).create();
        EditText etGoal = view.findViewById(R.id.et_calorie_goal);
        if (currentSummary != null && Double.isFinite(currentSummary.dailyGoal) && currentSummary.dailyGoal > 0) {
            etGoal.setText(formatPlain(currentSummary.dailyGoal));
            etGoal.setSelection(etGoal.getText().length());
        }
        int[] presetIds = {R.id.chip_goal_1500, R.id.chip_goal_1800, R.id.chip_goal_2000, R.id.chip_goal_2200};
        String[] presetVals = {"1500", "1800", "2000", "2200"};
        TextView[] presetChips = new TextView[presetIds.length];
        Runnable syncPresets = () -> {
            String cur = etGoal.getText().toString().trim();
            for (int i = 0; i < presetChips.length; i++) {
                TextView chip = presetChips[i];
                if (chip == null) continue;
                boolean active = presetVals[i].equals(cur);
                chip.setBackgroundResource(active ? R.drawable.bg_diary_pill_emerald_soft : R.drawable.bg_period_days_track);
                chip.setTextColor(ContextCompat.getColor(this, active ? R.color.brand_green_deep : R.color.text_title));
            }
        };
        for (int i = 0; i < presetIds.length; i++) {
            final int idx = i;
            TextView chip = view.findViewById(presetIds[i]);
            presetChips[i] = chip;
            if (chip != null) {
                LiquidWaterRippleDrawable.attachTapRipple(chip, 14f, 0xFF07C160);
                chip.setOnClickListener(v -> {
                    etGoal.setText(presetVals[idx]);
                    etGoal.setSelection(etGoal.getText().length());
                    syncPresets.run();
                });
            }
        }
        syncPresets.run();
        View btnCancel = view.findViewById(R.id.btn_cancel_calorie_goal);
        View btnSave = view.findViewById(R.id.btn_save_calorie_goal);
        if (btnCancel != null) {
            LiquidWaterRippleDrawable.attachTapRipple(btnCancel, 23f, 0xFF07C160);
            btnCancel.setOnClickListener(v -> dialog.dismiss());
        }
        LiquidWaterRippleDrawable.attachTapRipple(btnSave, 23f, 0xFFFFFFFF);
        btnSave.setOnClickListener(v -> {
            String input = etGoal.getText().toString().trim();
            if (TextUtils.isEmpty(input)) {
                Toast.makeText(this, "请输入目标", Toast.LENGTH_SHORT).show();
                return;
            }
            double value;
            try {
                value = Double.parseDouble(input);
            } catch (NumberFormatException e) {
                Toast.makeText(this, "目标格式不正确", Toast.LENGTH_SHORT).show();
                return;
            }
            AuthApiClient.updateCalorieGoal(this, UserInfoManager.getCurrentUserId(this), value, new AuthApiClient.CalorieMutationCallback() {
                @Override public void onSuccess() {
                    runOnUiThread(() -> {
                        dialog.dismiss();
                        DataRefreshBus.refreshAll();
                        loadSummary();
                    });
                }
                @Override public void onError(String message) {
                    runOnUiThread(() -> Toast.makeText(CalorieActivity.this, message, Toast.LENGTH_SHORT).show());
                }
            });
        });
        DialogHelper.showWide(dialog, this);
    }

    /** 删除前确认：删除按钮贴着卡片、点了不可撤销，误触就是一条记录没了 */
    private void confirmDelete(AuthApiModels.MealRecord item, int userId) {
        DialogHelper.showConfirm(
                this,
                "删除这条记录？",
                item.title + " · " + coveredCalories(item.calories,
                        item.nutritionCoverage == null ? null : item.nutritionCoverage.calories) + "\n删除后无法恢复",
                "确认删除",
                "取消",
                DialogHelper.SilkTone.DANGER,
                () -> deleteRecord(item, userId));
    }

    private void deleteRecord(AuthApiModels.MealRecord item, int userId) {
        AuthApiClient.deleteMealRecord(this, item.id, userId, new AuthApiClient.CalorieMutationCallback() {
            @Override public void onSuccess() {
                runOnUiThread(() -> {
                    DataRefreshBus.refreshAll();
                    loadSummary();
                });
            }
            @Override public void onError(String message) {
                runOnUiThread(() -> Toast.makeText(CalorieActivity.this, message, Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void showRecordDialog(boolean isEatOut) {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_eat_out_calorie, null);
        AlertDialog dialog = new AlertDialog.Builder(this, R.style.CustomDialogStyle).setView(view).create();
        TextView tvTitle = view.findViewById(R.id.tv_dialog_calorie_record_title);
        View tvRestaurantLabel = view.findViewById(R.id.tv_label_calorie_restaurant);
        Spinner spinnerRestaurant = view.findViewById(R.id.spinner_calorie_restaurant);
        EditText etTitle = view.findViewById(R.id.et_calorie_title);
        EditText etValue = view.findViewById(R.id.et_calorie_value);
        EditText etNote = view.findViewById(R.id.et_calorie_note);
        tvTitle.setText(isEatOut ? "记录外食" : "手动记录");
        spinnerRestaurant.setVisibility(isEatOut ? View.VISIBLE : View.GONE);
        if (tvRestaurantLabel != null) {
            tvRestaurantLabel.setVisibility(isEatOut ? View.VISIBLE : View.GONE);
        }
        View btnCancel = view.findViewById(R.id.btn_cancel_calorie_record);
        if (btnCancel != null) {
            LiquidWaterRippleDrawable.attachTapRipple(btnCancel, 23f, 0xFF07C160);
            btnCancel.setOnClickListener(v -> dialog.dismiss());
        }
        View btnSave = view.findViewById(R.id.btn_save_calorie_record);
        LiquidWaterRippleDrawable.attachTapRipple(btnSave, 23f, 0xFFFFFFFF);

        final List<String> names = new ArrayList<>();
        names.add("不关联商家");
        for (AuthApiModels.RestaurantItemData item : restaurants) {
            names.add(item.name);
        }
        spinnerRestaurant.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, names));
        if (isEatOut) {
            spinnerRestaurant.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view1, int position, long id) {
                    if (position > 0 && position - 1 < restaurants.size()) {
                        AuthApiModels.RestaurantItemData item = restaurants.get(position - 1);
                        if (TextUtils.isEmpty(etTitle.getText())) etTitle.setText(item.name);
                        if (item.defaultCalories != null) etValue.setText(formatPlain(item.defaultCalories));
                    }
                }
                @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
            });
        }

        view.findViewById(R.id.btn_save_calorie_record).setOnClickListener(v -> {
            String title = etTitle.getText().toString().trim();
            String valueText = etValue.getText().toString().trim();
            if (TextUtils.isEmpty(valueText)) {
                Toast.makeText(this, "请输入热量", Toast.LENGTH_SHORT).show();
                return;
            }
            double calories;
            try {
                calories = Double.parseDouble(valueText);
            } catch (NumberFormatException e) {
                Toast.makeText(this, "热量格式不正确", Toast.LENGTH_SHORT).show();
                return;
            }
            Integer restaurantId = null;
            if (isEatOut && spinnerRestaurant.getSelectedItemPosition() > 0) {
                restaurantId = restaurants.get(spinnerRestaurant.getSelectedItemPosition() - 1).restaurantId;
            }
            AuthApiModels.MealRecordRequest request = new AuthApiModels.MealRecordRequest(
                    UserInfoManager.getCurrentUserId(this),
                    isEatOut ? "eat_out" : CalorieFormatUtils.SOURCE_MANUAL,
                    null,
                    restaurantId,
                    title,
                    calories,
                    CalorieFormatUtils.SOURCE_MANUAL,
                    etNote.getText().toString().trim(),
                    selectedDate.atStartOfDay().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.getDefault()))
            );
            AuthApiClient.recordMeal(this, request, new AuthApiClient.CalorieMutationCallback() {
                @Override public void onSuccess() {
                    runOnUiThread(() -> {
                        dialog.dismiss();
                        DataRefreshBus.refreshAll();
                        loadSummary();
                    });
                }
                @Override public void onError(String message) {
                    runOnUiThread(() -> Toast.makeText(CalorieActivity.this, message, Toast.LENGTH_SHORT).show());
                }
            });
        });

        DialogHelper.showWide(dialog, this);
    }

    private String formatCalories(double value) {
        return formatPlain(value) + " kcal";
    }

    /** 接口汇总会把缺失宏量当 0，按记录的可空字段显示实际已知部分。 */
    private void renderMacros(List<AuthApiModels.MealRecord> source) {
        double[] sums = new double[3];
        int[] known = new int[3];
        boolean[] partial = new boolean[3];
        boolean hasExplicitUnknown = false;
        for (AuthApiModels.MealRecord record : source) {
            Double[] values = {record.proteinG, record.fatG, record.carbG};
            FoodVisionModels.NutritionCoverage coverage = record.nutritionCoverage;
            hasExplicitUnknown |= coverage != null && record.items != null && !record.items.isEmpty();
            String[] states = coverage == null ? new String[3]
                    : new String[]{coverage.protein, coverage.fat, coverage.carb};
            for (int i = 0; i < values.length; i++) {
                String state = FoodVisionModels.coverageState(values[i], states[i]);
                if (!"unknown".equals(state)) {
                    sums[i] += values[i];
                    known[i]++;
                    partial[i] |= "partial".equals(state);
                }
            }
        }
        if (known[0] + known[1] + known[2] == 0 && !hasExplicitUnknown) {
            tvMacros.setVisibility(View.GONE);
            return;
        }
        tvMacros.setVisibility(View.VISIBLE);
        tvMacros.setText("已记录营养：蛋白 " + homeMacro(sums[0], known[0], source.size(), partial[0])
                + "  脂肪 " + homeMacro(sums[1], known[1], source.size(), partial[1])
                + "  碳水 " + homeMacro(sums[2], known[2], source.size(), partial[2]));
    }

    private String homeMacro(double sum, int known, int recordCount, boolean partial) {
        if (known == 0) return "—";
        return formatPlain(sum) + "g" + (partial || known < recordCount ? "（部分）" : "");
    }

    /** 「 · 蛋白 18.5g 脂肪 9.4g 碳水 54.6g」；手动记录没有宏量时不追加 */
    private String macroSuffix(AuthApiModels.MealRecord item) {
        if (item.proteinG == null && item.fatG == null && item.carbG == null
                && (item.nutritionCoverage == null || item.items == null || item.items.isEmpty())) return "";
        StringBuilder builder = new StringBuilder(" · ");
        FoodVisionModels.NutritionCoverage coverage = item.nutritionCoverage;
        builder.append("蛋白 ").append(nullableMacro(item.proteinG, coverage == null ? null : coverage.protein));
        builder.append(" 脂肪 ").append(nullableMacro(item.fatG, coverage == null ? null : coverage.fat));
        builder.append(" 碳水 ").append(nullableMacro(item.carbG, coverage == null ? null : coverage.carb));
        return builder.toString();
    }

    private String formatPlain(double value) {
        if (value == (long) value) {
            return String.valueOf((long) value);
        }
        return String.format(Locale.getDefault(), "%.1f", value).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    /** 每次绑定都取消旧请求；迟到的结果须同时匹配记录和受控 URL。 */
    private void bindPhoto(RecordAdapter.RecordHolder holder, AuthApiModels.MealRecord record) {
        if (holder.photoRequest != null) holder.photoRequest.cancel();
        holder.photoRequest = null;
        holder.boundRecordId = record.id;
        holder.boundPhotoUrl = record.imageUrl;
        holder.ivPhoto.setImageDrawable(null);
        if (TextUtils.isEmpty(record.imageUrl)) {
            holder.photoContainer.setVisibility(View.GONE);
            return;
        }
        holder.photoContainer.setVisibility(View.VISIBLE);
        holder.tvPhotoStatus.setVisibility(View.VISIBLE);
        if (!isControlledRecordPhoto(record.imageUrl)) {
            holder.tvPhotoStatus.setText("照片暂不可用");
            return;
        }
        final int recordId = record.id;
        final String imageUrl = record.imageUrl;
        RequestManager manager = Glide.with(this);
        FoodImageRequest request = new FoodImageRequest(manager, manager.asBitmap()
                .load(ApiConfigManager.getBaseUrl(this) + imageUrl).override(1024)
                .disallowHardwareConfig(), (active, state, bitmap) -> {
            if (isDestroyed() || holder.photoRequest != active || holder.boundRecordId != recordId
                    || !TextUtils.equals(holder.boundPhotoUrl, imageUrl)) return;
            if (state == FoodImageRequest.State.LOADING) {
                holder.ivPhoto.setImageDrawable(null);
                holder.tvPhotoStatus.setText("正在加载照片…");
                holder.tvPhotoStatus.setVisibility(View.VISIBLE);
            } else if (state == FoodImageRequest.State.LOADED) {
                holder.ivPhoto.setImageBitmap(bitmap);
                holder.tvPhotoStatus.setVisibility(View.GONE);
            } else if (state == FoodImageRequest.State.FAILED) {
                holder.tvPhotoStatus.setText("照片加载失败");
                holder.tvPhotoStatus.setVisibility(View.VISIBLE);
            }
        });
        holder.photoRequest = request;
        request.start();
    }

    /** cook/eat_out/manual → 下厨/外食/手动：列表里直接显示枚举名对用户没有意义 */
    private String mealTypeLabel(String mealType) {
        if ("cook".equals(mealType)) return "下厨";
        if ("eat_out".equals(mealType)) return "外食";
        if ("manual".equals(mealType)) return "手动";
        return TextUtils.isEmpty(mealType) ? "记录" : mealType;
    }

    /** 记录时间：今天只显示时分，其他日子带月日 */
    private String recordTime(String eatenAt) {
        if (TextUtils.isEmpty(eatenAt) || eatenAt.length() < 16) return "";
        if (eatenAt.startsWith(selectedDate.format(DATE_FORMATTER))) return eatenAt.substring(11, 16);
        return eatenAt.substring(5, 10).replace('-', '/') + " " + eatenAt.substring(11, 16);
    }

    /** 全屏回看保留记录本身的总量，并以稳定 ID 关联每行与照片标注。 */
    private void showRecordDetail(AuthApiModels.MealRecord record) {
        if (record == null) return;
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_meal_detail, null);
        AlertDialog dialog = new AlertDialog.Builder(this, R.style.MealHistoryDialogStyle).setView(view).create();

        MealPhotoAnnotationView photo = view.findViewById(R.id.iv_meal_detail_photo);
        ScrollView scroll = view.findViewById(R.id.scroll_meal_detail);
        TextView tvVisualStatus = view.findViewById(R.id.tv_meal_detail_visual_status);
        TextView tvNoPhoto = view.findViewById(R.id.tv_meal_detail_no_photo);
        TextView tvTitle = view.findViewById(R.id.tv_meal_detail_title);
        TextView tvRecordTitle = view.findViewById(R.id.tv_meal_detail_record_title);
        TextView tvMeta = view.findViewById(R.id.tv_meal_detail_meta);
        TextView tvTotal = view.findViewById(R.id.tv_meal_detail_total);
        TextView tvSource = view.findViewById(R.id.tv_meal_detail_source);
        TextView tvMacros = view.findViewById(R.id.tv_meal_detail_macros);
        TextView tvItemsCount = view.findViewById(R.id.tv_meal_detail_items_count);
        TextView tvItemsEmpty = view.findViewById(R.id.tv_meal_detail_items_empty);
        LinearLayout llItems = view.findViewById(R.id.ll_meal_detail_items);
        TextView tvNote = view.findViewById(R.id.tv_meal_detail_note);

        tvTitle.setText("这一餐");
        tvRecordTitle.setText(TextUtils.isEmpty(record.title) ? "未命名记录" : record.title);
        List<String> metadata = new ArrayList<>();
        if (!TextUtils.isEmpty(record.userName)) metadata.add(record.userName);
        metadata.add(mealTypeLabel(record.mealType));
        String time = recordTime(record.eatenAt);
        if (!TextUtils.isEmpty(time)) metadata.add(time);
        tvMeta.setText(TextUtils.join(" · ", metadata));
        List<String> accessibleMetadata = new ArrayList<>();
        if (!TextUtils.isEmpty(record.userName)) accessibleMetadata.add(record.userName);
        accessibleMetadata.add(mealTypeLabel(record.mealType));
        if (!TextUtils.isEmpty(record.eatenAt)) accessibleMetadata.add(record.eatenAt);
        tvMeta.setContentDescription(TextUtils.join(" · ", accessibleMetadata));

        String totalText = coveredCalories(record.calories,
                record.nutritionCoverage == null ? null : record.nutritionCoverage.calories);
        SpannableString styledTotal = new SpannableString(totalText);
        int unitStart = totalText.lastIndexOf(" kcal");
        if (unitStart >= 0) {
            styledTotal.setSpan(new RelativeSizeSpan(0.5f), unitStart, totalText.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            styledTotal.setSpan(new ForegroundColorSpan(Color.parseColor("#7A827E")),
                    unitStart, totalText.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        tvTotal.setText(styledTotal);

        if (record.proteinG == null && record.fatG == null && record.carbG == null
                && (record.nutritionCoverage == null || record.items == null || record.items.isEmpty())) {
            tvMacros.setVisibility(View.GONE);
        } else {
            tvMacros.setVisibility(View.VISIBLE);
            FoodVisionModels.NutritionCoverage coverage = record.nutritionCoverage;
            tvMacros.setText("蛋白 " + nullableMacro(record.proteinG, coverage == null ? null : coverage.protein)
                    + "  脂肪 " + nullableMacro(record.fatG, coverage == null ? null : coverage.fat)
                    + "  碳水 " + nullableMacro(record.carbG, coverage == null ? null : coverage.carb));
        }

        List<FoodVisionModels.AnalysisItem> items = recordAnnotationItems(record.items);
        String sourceLabel = recordSourceLabel(record, !items.isEmpty());
        tvSource.setText(sourceLabel);
        TextView tvEstimateHint = view.findViewById(R.id.tv_meal_detail_estimate_hint);
        if (TextUtils.equals(sourceLabel, "来源未记录")) {
            tvEstimateHint.setText("热量来源未记录");
        } else if (TextUtils.equals(sourceLabel, "AI 估算")) {
            tvEstimateHint.setText("热量为 AI 估算，仅供参考");
        } else {
            tvEstimateHint.setText("热量为" + sourceLabel + "，仅供参考");
        }
        if (getResources().getConfiguration().fontScale >= 1.6f) {
            LinearLayout totalLine = view.findViewById(R.id.meal_detail_total_line);
            totalLine.setOrientation(LinearLayout.VERTICAL);
            totalLine.setGravity(android.view.Gravity.START);
            LinearLayout.LayoutParams sourceParams = (LinearLayout.LayoutParams) tvSource.getLayoutParams();
            sourceParams.setMarginStart(0);
            sourceParams.topMargin = Math.round(4 * getResources().getDisplayMetrics().density);
            tvSource.setLayoutParams(sourceParams);
        }
        photo.setItems(items);
        photo.setCutoutMode(false);
        View hero = view.findViewById(R.id.meal_detail_hero);
        View header = view.findViewById(R.id.meal_detail_header);
        int headerPadding = Math.round(8 * getResources().getDisplayMetrics().density);
        int headerTopPadding = header.getPaddingTop();
        int headerStartPadding = header.getPaddingStart();
        int headerEndPadding = header.getPaddingEnd();
        int headerBottomPadding = header.getPaddingBottom();
        int[] topInset = {0};
        boolean hasPhoto = !TextUtils.isEmpty(record.imageUrl);
        // Set the first measure before attaching. Updating LayoutParams only from onLayout can leave
        // the current frame at XML's height even though the params already say otherwise.
        resizeHistoryHero(hero, header, hasPhoto, topInset[0]);
        Runnable updateHero = () -> {
            photo.setHeaderInsetPx(header.getBottom() + headerPadding);
            resizeHistoryHero(hero, header, hasPhoto, topInset[0]);
        };
        header.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                hero.post(updateHero));
        hero.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                hero.post(updateHero));

        Map<String, View> rowsById = new LinkedHashMap<>();
        Map<String, ImageView> thumbnailsById = new LinkedHashMap<>();
        tvItemsCount.setText("共 " + items.size() + " 项");
        if (items.isEmpty()) {
            llItems.setVisibility(View.GONE);
            tvItemsEmpty.setVisibility(View.VISIBLE);
        } else {
            llItems.setVisibility(View.VISIBLE);
            tvItemsEmpty.setVisibility(View.GONE);
            llItems.removeAllViews();
            for (int index = 0; index < items.size(); index++) {
                FoodVisionModels.AnalysisItem item = items.get(index);
                String itemId = item.itemId;
                View row = LayoutInflater.from(this).inflate(R.layout.item_meal_detail_row, llItems, false);
                TextView tvName = row.findViewById(R.id.tv_detail_row_name);
                TextView tvRowMeta = row.findViewById(R.id.tv_detail_row_meta);
                TextView tvKcal = row.findViewById(R.id.tv_detail_row_kcal);
                TextView tvDetails = row.findViewById(R.id.tv_detail_row_details);
                ImageView thumbnail = row.findViewById(R.id.iv_detail_row_photo);
                View dot = row.findViewById(R.id.v_detail_row_dot);
                ProgressBar progress = row.findViewById(R.id.progress_detail_row);
                int color = photo.getItemColor(itemId);
                dot.getBackground().mutate().setTint(color);
                tvName.setText(item.label());
                tvRowMeta.setText(detailRowMeta(item));
                String rowCalories = coveredCalories(item.kcal,
                        item.nutritionCoverage == null ? null : item.nutritionCoverage.calories);
                String details = FoodVisionModels.detailText(item);
                tvDetails.setText(details);
                tvDetails.setVisibility(details.isEmpty() ? View.GONE : View.VISIBLE);
                SpannableString styledRowCalories = new SpannableString(rowCalories);
                int rowUnitStart = rowCalories.lastIndexOf(" kcal");
                if (rowUnitStart >= 0) {
                    styledRowCalories.setSpan(new RelativeSizeSpan(0.6f), rowUnitStart, rowCalories.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    styledRowCalories.setSpan(new ForegroundColorSpan(Color.parseColor("#7A827E")),
                            rowUnitStart, rowCalories.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                tvKcal.setText(styledRowCalories);
                tvKcal.setTextColor(color);
                if (item.hasKcal() && Double.isFinite(record.calories) && record.calories > 0
                        && (record.nutritionCoverage == null || "complete".equals(record.nutritionCoverage.calories))
                        && (item.nutritionCoverage == null || "complete".equals(item.nutritionCoverage.calories))) {
                    progress.setProgressTintList(ColorStateList.valueOf(color));
                    progress.setProgress((int) Math.round(Math.min(1d, item.kcal / record.calories) * 1000d));
                    progress.setVisibility(View.VISIBLE);
                } else {
                    progress.setVisibility(View.GONE);
                }
                row.findViewById(R.id.v_detail_row_divider).setVisibility(
                        index == items.size() - 1 ? View.GONE : View.VISIBLE);
                thumbnail.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                        updateHistoryThumbnailMatrix((ImageView) v));
                rowsById.put(itemId, row);
                thumbnailsById.put(itemId, thumbnail);
                row.setOnClickListener(v -> {
                    selectHistoryItem(itemId, photo, rowsById);
                    if (item.visual != null && item.visual.hasLocation()) scroll.smoothScrollTo(0, 0);
                });
                llItems.addView(row);
            }
        }
        photo.setListener(itemId -> {
            View row = rowsById.get(itemId);
            if (row == null) return;
            selectHistoryItem(itemId, photo, rowsById);
            Rect target = new Rect();
            row.getDrawingRect(target);
            scroll.offsetDescendantRectToMyCoords(row, target);
            scroll.smoothScrollTo(0, target.top);
        });

        tvNote.setVisibility(TextUtils.isEmpty(record.note) ? View.GONE : View.VISIBLE);
        tvNote.setText(record.note);

        List<FoodImageRequest> imageRequests = new ArrayList<>();
        boolean[] dismissed = {false};
        dialog.setOnDismissListener(ignored -> {
            dismissed[0] = true;
            for (FoodImageRequest request : imageRequests) request.cancel();
        });
        bindRecordAnnotation(photo, tvVisualStatus, tvNoPhoto, record, items,
                thumbnailsById, imageRequests, dismissed);

        View btnDetailBack = view.findViewById(R.id.btn_meal_detail_back);
        View btnDetailClose = view.findViewById(R.id.btn_meal_detail_close);
        LiquidWaterRippleDrawable.attachTapRipple(btnDetailBack, 24f, 0xFFFFFFFF);
        LiquidWaterRippleDrawable.attachTapRipple(btnDetailClose, 24f, 0xFFFFFFFF);
        btnDetailBack.setOnClickListener(v -> dialog.dismiss());
        btnDetailClose.setOnClickListener(v -> dialog.dismiss());
        ViewCompat.setOnApplyWindowInsetsListener(view, (root, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            root.setPadding(bars.left, 0, bars.right, bars.bottom);
            topInset[0] = bars.top;
            header.setPaddingRelative(headerStartPadding, headerTopPadding + bars.top,
                    headerEndPadding, headerBottomPadding);
            hero.post(updateHero);
            return insets;
        });
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowCompat.setDecorFitsSystemWindows(window, false);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, window.getDecorView());
            controller.setAppearanceLightStatusBars(false);
            controller.setAppearanceLightNavigationBars(true);
        }
        dialog.show();
        if (window != null) window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        ViewCompat.requestApplyInsets(view);
        view.post(updateHero);
    }

    /** 横向铺满照片；大字时增加可用标注空间并确保标题不被裁切。 */
    private void resizeHistoryHero(View hero, View header, boolean hasPhoto, int topInsetPx) {
        float density = getResources().getDisplayMetrics().density;
        if (density <= 0) return;
        int availableWidth = hero.getWidth();
        if (availableWidth <= 0) {
            View decor = getWindow().getDecorView();
            availableWidth = decor.getWidth() > 0 ? decor.getWidth()
                    : getResources().getDisplayMetrics().widthPixels;
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(decor);
            if (insets != null) {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                        | WindowInsetsCompat.Type.displayCutout());
                availableWidth -= bars.left + bars.right;
            }
        }
        if (availableWidth <= 0) return;
        float fontScale = Math.max(1f, getResources().getConfiguration().fontScale);
        float widthDp = availableWidth / density;
        // The entire photo, including the area behind the status bar, follows the reference.
        float baseHeightDp = widthDp * 792f / 851f;
        float desiredDp = hasPhoto
                ? baseHeightDp + Math.max(200f, 520f - baseHeightDp) * (fontScale - 1f)
                : 240f + 80f * (fontScale - 1f);
        // At larger text sizes keep extra vertical room for the taller safe header and labels.
        int largeTextInsetPx = hasPhoto
                ? Math.round(topInsetPx * Math.min(1f, fontScale - 1f)) : topInsetPx;
        int desiredPx = Math.max(Math.round(desiredDp * density) + largeTextInsetPx,
                header.getBottom() + Math.round(64 * density));
        ViewGroup.LayoutParams params = hero.getLayoutParams();
        if (params.height != desiredPx) {
            params.height = desiredPx;
            hero.setLayoutParams(params);
        } else if (hero.isLaidOut() && hero.getHeight() != desiredPx) {
            // A previous layout-time request may have been consumed; this posted correction must
            // compare the actual measurement too. A stable size schedules no further layout.
            hero.requestLayout();
        }
    }

    private void selectHistoryItem(String itemId, MealPhotoAnnotationView photo, Map<String, View> rowsById) {
        photo.setSelectedItemId(itemId);
        for (Map.Entry<String, View> entry : rowsById.entrySet()) {
            entry.getValue().setSelected(TextUtils.equals(itemId, entry.getKey()));
        }
    }

    /** 原图与逐项抠图独立加载，关闭详情时取消包括自动重试在内的全部请求。 */
    private void bindRecordAnnotation(MealPhotoAnnotationView photo, TextView status, TextView noPhoto,
                                      AuthApiModels.MealRecord record, List<FoodVisionModels.AnalysisItem> items,
                                      Map<String, ImageView> thumbnailsById, List<FoodImageRequest> requests,
                                      boolean[] dismissed) {
        if (TextUtils.isEmpty(record.imageUrl) || !isControlledRecordPhoto(record.imageUrl)) {
            photo.setVisibility(View.GONE);
            noPhoto.setText(TextUtils.isEmpty(record.imageUrl) ? "这条记录没有照片" : "照片暂不可用");
            noPhoto.setVisibility(View.VISIBLE);
            status.setVisibility(View.GONE);
            return;
        }
        photo.setVisibility(View.VISIBLE);
        noPhoto.setVisibility(View.GONE);
        final Bitmap[] baseBitmap = {null};
        RequestManager manager = Glide.with(this);
        FoodImageRequest base = new FoodImageRequest(manager, manager.asBitmap()
                .load(ApiConfigManager.getBaseUrl(this) + record.imageUrl)
                .override(1024).disallowHardwareConfig(), (request, state, bitmap) -> {
            if (dismissed[0] || isDestroyed()) return;
            if (state == FoodImageRequest.State.LOADING) {
                photo.setBaseLoadFailed(false);
                status.setText("正在加载照片…");
                status.setVisibility(View.VISIBLE);
                status.setOnClickListener(null);
                status.setFocusable(false);
            } else if (state == FoodImageRequest.State.LOADED) {
                baseBitmap[0] = bitmap;
                photo.setBaseBitmap(bitmap);
                int reliableCount = 0;
                for (FoodVisionModels.AnalysisItem item : items) {
                    if (isUsableHistoryLocation(item.visual, bitmap)) reliableCount++;
                    bindHistoryThumbnail(thumbnailsById.get(item.itemId), bitmap, item.visual);
                }
                status.setOnClickListener(null);
                status.setFocusable(false);
                if (!items.isEmpty() && reliableCount < items.size()) {
                    status.setText(reliableCount == 0
                            ? "此记录未保存可靠食物位置，仅显示原图"
                            : "部分食物没有可靠位置，已显示可用标注");
                    status.setVisibility(View.VISIBLE);
                } else {
                    status.setVisibility(View.GONE);
                }
            } else if (state == FoodImageRequest.State.FAILED) {
                photo.setBaseLoadFailed(true);
                status.setText("照片加载失败，轻点重试");
                status.setVisibility(View.VISIBLE);
                status.setFocusable(true);
                status.setOnClickListener(v -> request.retryFailed());
            }
        });
        requests.add(base);
        base.start();

        for (FoodVisionModels.AnalysisItem item : items) {
            if (item.visual == null || !item.visual.isReady()
                    || !isControlledRecordCutout(item.itemId, item.visual.cutoutUrl)) continue;
            String itemId = item.itemId;
            String url = item.visual.cutoutUrl;
            FoodImageRequest cutout = new FoodImageRequest(manager, manager.asBitmap()
                    .load(ApiConfigManager.getBaseUrl(this) + url)
                    .override(1024).disallowHardwareConfig(), (request, state, bitmap) -> {
                if (dismissed[0] || isDestroyed() || state != FoodImageRequest.State.LOADED) return;
                photo.setCutoutBitmap(itemId, url, bitmap);
                if (baseBitmap[0] == null) {
                    bindHistoryThumbnail(thumbnailsById.get(itemId), bitmap, item.visual);
                }
            });
            requests.add(cutout);
            cutout.start();
        }
    }

    private boolean isControlledRecordPhoto(String url) {
        return url != null && url.matches("(?i)/uploads/[a-z0-9_-]{1,80}\\.(jpg|jpeg|png|webp|gif)");
    }

    private static final class HistoryThumbnail {
        final Bitmap bitmap;
        final float[] box;
        HistoryThumbnail(Bitmap bitmap, float[] box) {
            this.bitmap = bitmap;
            this.box = box.clone();
        }
    }

    /** 只按可靠的归一化范围展示食物局部，不为缺少位置的旧记录猜测缩略图。 */
    private void bindHistoryThumbnail(ImageView thumbnail, Bitmap bitmap, FoodVisionModels.VisualInfo visual) {
        if (thumbnail == null || bitmap == null || bitmap.isRecycled() || visual == null
                || !isUsableHistoryLocation(visual, bitmap) || !isValidHistoryBox(visual.box)) return;
        thumbnail.setTag(new HistoryThumbnail(bitmap, visual.box));
        thumbnail.setImageTintList(null);
        thumbnail.setScaleType(ImageView.ScaleType.MATRIX);
        thumbnail.setImageBitmap(bitmap);
        updateHistoryThumbnailMatrix(thumbnail);
    }

    private boolean isUsableHistoryLocation(FoodVisionModels.VisualInfo visual, Bitmap bitmap) {
        if (visual == null || !visual.hasLocation() || bitmap == null || bitmap.isRecycled()
                || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0) return false;
        if (visual.imageWidth <= 0 || visual.imageHeight <= 0) return true;
        double recorded = (double) visual.imageWidth / visual.imageHeight;
        double actual = (double) bitmap.getWidth() / bitmap.getHeight();
        return Math.abs(recorded / actual - 1d) < 0.02d;
    }

    private boolean isValidHistoryBox(float[] box) {
        if (box == null || box.length < 4) return false;
        for (int i = 0; i < 4; i++) {
            if (Float.isNaN(box[i]) || Float.isInfinite(box[i]) || box[i] < 0 || box[i] > 1) return false;
        }
        return box[0] < box[2] && box[1] < box[3];
    }

    private void updateHistoryThumbnailMatrix(ImageView thumbnail) {
        Object tag = thumbnail.getTag();
        if (!(tag instanceof HistoryThumbnail) || thumbnail.getWidth() <= 0 || thumbnail.getHeight() <= 0) return;
        HistoryThumbnail data = (HistoryThumbnail) tag;
        if (data.bitmap.isRecycled()) return;
        float left = data.box[0] * data.bitmap.getWidth();
        float top = data.box[1] * data.bitmap.getHeight();
        float width = (data.box[2] - data.box[0]) * data.bitmap.getWidth();
        float height = (data.box[3] - data.box[1]) * data.bitmap.getHeight();
        float scale = Math.max(thumbnail.getWidth() / width, thumbnail.getHeight() / height);
        Matrix matrix = new Matrix();
        matrix.setScale(scale, scale);
        matrix.postTranslate((thumbnail.getWidth() - width * scale) / 2f - left * scale,
                (thumbnail.getHeight() - height * scale) / 2f - top * scale);
        thumbnail.setImageMatrix(matrix);
    }

    private List<FoodVisionModels.AnalysisItem> recordAnnotationItems(List<AuthApiModels.MealRecordItem> source) {
        List<FoodVisionModels.AnalysisItem> result = new ArrayList<>();
        if (source == null) return result;
        Set<String> usedIds = new HashSet<>();
        for (AuthApiModels.MealRecordItem raw : source) {
            if (raw == null) continue;
            FoodVisionModels.AnalysisItem item = new FoodVisionModels.AnalysisItem();
            boolean validId = raw.itemId != null && raw.itemId.matches("[a-f0-9]{16}")
                    && !usedIds.contains(raw.itemId);
            item.itemId = validId ? raw.itemId : null;
            while (!usedIds.add(item.ensureItemId())) item.itemId = null;
            item.name = raw.name;
            item.displayName = raw.name;
            item.grams = raw.grams;
            item.count = raw.count;
            item.unit = raw.unit;
            item.kcal = raw.kcal;
            item.protein = raw.protein;
            item.fat = raw.fat;
            item.carb = raw.carb;
            item.foodId = raw.foodId;
            item.components = raw.components;
            item.componentCoverage = raw.componentCoverage;
            item.componentWarning = raw.componentWarning;
            item.portion = raw.portion;
            item.nutritionSource = raw.nutritionSource;
            item.nutritionSources = raw.nutritionSources;
            item.nutritionCoverage = raw.nutritionCoverage;
            item.nutritionWarnings = raw.nutritionWarnings;
            item.estimated = raw.estimated;
            item.confidence = raw.confidence;
            if (raw.visual != null && validId) {
                item.visual = raw.visual.copy();
                // 抠图地址不可靠时仅舍弃抠图，不覆盖独立的原图和可靠定位。
                if (!isControlledRecordCutout(item.itemId, item.visual.cutoutUrl)) {
                    item.visual.cutoutUrl = null;
                }
            }
            result.add(item);
        }
        return result;
    }

    private boolean isControlledRecordCutout(String itemId, String url) {
        return itemId != null && itemId.matches("[a-f0-9]{16}") && url != null
                && url.matches("/uploads/mealv_[a-f0-9]{16}_[a-f0-9]{16}\\.png")
                && url.endsWith("_" + itemId + ".png");
    }

    private String nullableMacro(Double value, String coverage) {
        String state = FoodVisionModels.coverageState(value, coverage);
        return "unknown".equals(state) ? "—" : formatPlain(value) + "g"
                + ("partial".equals(state) ? "（部分）" : "");
    }

    /** 老记录没有克数字段时反序列化默认为 0，不能把未知值伪装成 0g。 */
    private String detailRowMeta(FoodVisionModels.AnalysisItem item) {
        String grams = Double.isFinite(item.grams) && item.grams > 0 ? formatPlain(item.grams) + " g" : null;
        String count = item.count != null && Double.isFinite(item.count) && item.count >= 0
                && !TextUtils.isEmpty(item.unit) ? formatPlain(item.count) + " " + item.unit : null;
        if (count != null && grams != null) return count + " · " + grams;
        if (count != null) return count;
        return grams != null ? grams : "份量待补";
    }

    private String recordSourceLabel(AuthApiModels.MealRecord record, boolean hasItems) {
        if (CalorieFormatUtils.SOURCE_MANUAL.equals(record.calorieSource)) return "手动估算";
        if (CalorieFormatUtils.SOURCE_AUTO.equals(record.calorieSource)) {
            return hasItems && record.recipeId == null ? "AI 估算" : "自动计算";
        }
        return "来源未记录";
    }

    /** 逐项按与历史详情一致的稳定 ID 和原始顺序分配颜色，屏幕大字时改为单列。 */
    private List<FoodVisionModels.AnalysisItem> bindHomeItemPreview(LinearLayout preview,
                                                                     AuthApiModels.MealRecord record) {
        List<FoodVisionModels.AnalysisItem> items = recordAnnotationItems(record.items);
        preview.removeAllViews();
        preview.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
        MealPhotoAnnotationLayout.ColorRegistry colors = new MealPhotoAnnotationLayout.ColorRegistry();
        int columns = getResources().getConfiguration().fontScale >= 1.3f ? 1 : 3;
        LinearLayout row = null;
        for (int i = 0; i < items.size(); i++) {
            if (i % columns == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) rowParams.topMargin = homeDp(10);
                preview.addView(row, rowParams);
            }
            FoodVisionModels.AnalysisItem item = items.get(i);
            int color = colors.colorFor(item.itemId);
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams cellParams = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i % columns > 0) cellParams.leftMargin = homeDp(8);
            row.addView(cell, cellParams);

            LinearLayout nameLine = new LinearLayout(this);
            nameLine.setGravity(android.view.Gravity.CENTER_VERTICAL);
            nameLine.setOrientation(LinearLayout.HORIZONTAL);
            View dot = new View(this);
            dot.setBackgroundResource(R.drawable.calorie_home_dot);
            dot.getBackground().mutate().setTint(color);
            nameLine.addView(dot, new LinearLayout.LayoutParams(homeDp(10), homeDp(10)));
            TextView name = new TextView(this);
            name.setText(item.label());
            name.setTextColor(Color.rgb(39, 48, 42));
            name.setTextSize(13);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            nameParams.leftMargin = homeDp(6);
            nameLine.addView(name, nameParams);
            cell.addView(nameLine);

            TextView kcal = new TextView(this);
            kcal.setText(coveredCalories(item.kcal,
                    item.nutritionCoverage == null ? null : item.nutritionCoverage.calories));
            kcal.setTextColor(color);
            kcal.setTextSize(15);
            kcal.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            LinearLayout.LayoutParams kcalParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            kcalParams.leftMargin = homeDp(16);
            kcalParams.topMargin = homeDp(2);
            cell.addView(kcal, kcalParams);
        }
        return items;
    }

    private int homeDp(float dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private class RecordAdapter extends RecyclerView.Adapter<RecordAdapter.RecordHolder> {
        void submitRecords(List<AuthApiModels.MealRecord> nextRecords) {
            List<AuthApiModels.MealRecord> oldList = new ArrayList<>(records);
            List<AuthApiModels.MealRecord> newList = nextRecords != null
                    ? new ArrayList<>(nextRecords) : new ArrayList<>();
            DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
                @Override public int getOldListSize() { return oldList.size(); }
                @Override public int getNewListSize() { return newList.size(); }
                @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                    return oldList.get(oldPos).id == newList.get(newPos).id;
                }
                @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                    AuthApiModels.MealRecord a = oldList.get(oldPos);
                    AuthApiModels.MealRecord b = newList.get(newPos);
                    int aItemCount = a.items != null ? a.items.size() : 0;
                    int bItemCount = b.items != null ? b.items.size() : 0;
                    return a.id == b.id
                            && Double.compare(a.calories, b.calories) == 0
                            && java.util.Objects.equals(a.title, b.title)
                            && java.util.Objects.equals(a.mealType, b.mealType)
                            && java.util.Objects.equals(a.eatenAt, b.eatenAt)
                            && java.util.Objects.equals(a.imageUrl, b.imageUrl)
                            && java.util.Objects.equals(a.note, b.note)
                            && java.util.Objects.equals(a.proteinG, b.proteinG)
                            && java.util.Objects.equals(a.fatG, b.fatG)
                            && java.util.Objects.equals(a.carbG, b.carbG)
                            && aItemCount == bItemCount;
                }
            });
            records.clear();
            records.addAll(newList);
            diff.dispatchUpdatesTo(this);
        }

        @NonNull
        @Override
        public RecordHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_meal_record, parent, false);
            return new RecordHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull RecordHolder holder, int position) {
            AuthApiModels.MealRecord item = records.get(position);
            holder.tvTitle.setText(TextUtils.isEmpty(item.title) ? "未命名记录" : item.title);
            setHomeCalories(holder.tvCalories, coveredCalories(item.calories,
                    item.nutritionCoverage == null ? null : item.nutritionCoverage.calories));
            List<String> metadata = new ArrayList<>();
            metadata.add(mealTypeLabel(item.mealType));
            String time = recordTime(item.eatenAt);
            if (!TextUtils.isEmpty(time)) metadata.add(time);
            if (!TextUtils.isEmpty(item.userName)) metadata.add(item.userName);
            holder.tvMeta.setText(TextUtils.join(" · ", metadata));
            List<FoodVisionModels.AnalysisItem> previewItems = bindHomeItemPreview(holder.llPreview, item);
            holder.tvSource.setText(recordSourceLabel(item, !previewItems.isEmpty()));
            holder.tvOpenDetail.setText(previewItems.isEmpty() ? "查看记录详情 ›" : "查看食材热量 ›");
            String macroText = macroSuffix(item);
            holder.tvMacros.setVisibility(macroText.isEmpty() ? View.GONE : View.VISIBLE);
            holder.tvMacros.setText(macroText.isEmpty() ? "" : macroText.substring(3));
            holder.tvNote.setVisibility(TextUtils.isEmpty(item.note) ? View.GONE : View.VISIBLE);
            holder.tvNote.setText(item.note);
            bindPhoto(holder, item);
            holder.itemView.setOnClickListener(v -> showRecordDetail(item));

            int color = 0xFF4F5FD5;
            if ("cook".equals(item.mealType)) color = 0xFF07C160;
            if ("eat_out".equals(item.mealType)) color = 0xFFD97706;
            if (holder.colorView.getBackground() != null) {
                holder.colorView.getBackground().mutate().setTint(color);
            } else {
                holder.colorView.setBackgroundColor(color);
            }

            int currentUserId = UserInfoManager.getCurrentUserId(CalorieActivity.this);
            holder.btnDelete.setVisibility(item.userId == currentUserId ? View.VISIBLE : View.GONE);
            holder.btnDelete.setOnClickListener(v -> confirmDelete(item, currentUserId));
        }

        @Override
        public void onViewRecycled(@NonNull RecordHolder holder) {
            if (holder.photoRequest != null) holder.photoRequest.cancel();
            holder.photoRequest = null;
            holder.boundRecordId = -1;
            holder.boundPhotoUrl = null;
            holder.ivPhoto.setImageDrawable(null);
            super.onViewRecycled(holder);
        }

        @Override
        public int getItemCount() {
            return records.size();
        }

        class RecordHolder extends RecyclerView.ViewHolder {
            View colorView;
            View photoContainer;
            ImageView ivPhoto;
            TextView tvPhotoStatus;
            TextView tvTitle;
            TextView tvMeta;
            TextView tvSource;
            TextView tvMacros;
            TextView tvNote;
            TextView tvCalories;
            TextView tvOpenDetail;
            TextView btnDelete;
            LinearLayout llPreview;
            FoodImageRequest photoRequest;
            int boundRecordId = -1;
            String boundPhotoUrl;

            RecordHolder(View itemView) {
                super(itemView);
                colorView = itemView.findViewById(R.id.view_meal_color);
                photoContainer = itemView.findViewById(R.id.meal_photo_container);
                ivPhoto = itemView.findViewById(R.id.iv_meal_photo);
                tvPhotoStatus = itemView.findViewById(R.id.tv_meal_photo_status);
                tvTitle = itemView.findViewById(R.id.tv_meal_title);
                tvMeta = itemView.findViewById(R.id.tv_meal_meta);
                tvSource = itemView.findViewById(R.id.tv_meal_source);
                if (getResources().getConfiguration().fontScale >= 1.4f) {
                    LinearLayout metaSource = itemView.findViewById(R.id.ll_meal_meta_source);
                    metaSource.setOrientation(LinearLayout.VERTICAL);
                    metaSource.setGravity(android.view.Gravity.START);
                    LinearLayout.LayoutParams metaParams = (LinearLayout.LayoutParams) tvMeta.getLayoutParams();
                    metaParams.width = ViewGroup.LayoutParams.MATCH_PARENT;
                    metaParams.weight = 0;
                    tvMeta.setLayoutParams(metaParams);
                    LinearLayout.LayoutParams sourceParams = (LinearLayout.LayoutParams) tvSource.getLayoutParams();
                    sourceParams.setMarginStart(0);
                    sourceParams.topMargin = homeDp(2);
                    tvSource.setLayoutParams(sourceParams);
                }
                tvMacros = itemView.findViewById(R.id.tv_meal_macros);
                tvNote = itemView.findViewById(R.id.tv_meal_note);
                tvCalories = itemView.findViewById(R.id.tv_meal_calories);
                tvOpenDetail = itemView.findViewById(R.id.tv_meal_open_detail);
                btnDelete = itemView.findViewById(R.id.btn_delete_meal);
                llPreview = itemView.findViewById(R.id.ll_meal_preview);
                LiquidWaterRippleDrawable.attachTapRipple(itemView, 20f, 0xFF07C160);
                LiquidWaterRippleDrawable.attachTapRipple(btnDelete, 16f, 0xFFC94A3F);
            }
        }
    }
}
