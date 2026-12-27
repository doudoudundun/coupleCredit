package com.example.couplecredit.activity;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;

import com.example.couplecredit.R;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.api.BillCategoryCatalog;
import com.example.couplecredit.autobill.AutoBillDeviceProfile;
import com.example.couplecredit.autobill.AutoBillLocalStore;
import com.example.couplecredit.autobill.PaymentNotificationListenerService;
import com.example.couplecredit.utils.CategoryIconMapper;
import com.example.couplecredit.utils.DataRefreshBus;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 自动记账设置页（纯前端本地草稿箱）：
 * OPPO/ColorOS 与小米/HyperOS 权限体检、监听开关、本机待确认草稿确认入账（直接走 POST /api/bills）及探针日志。
 */
public class AutoBillSettingsActivity extends AppCompatActivity {

    private static final String EMPTY_DRAFTS_TEXT =
            "暂无待确认草稿。开启监听后，微信/支付宝付款通知会暂存在本机，确认后直接写入正式账单。";

    private TextView tvPermissionSectionTitle, tvPermissionGuide;
    private TextView tvStatusListener, tvStatusBattery, tvStatusNotif;
    private Button btnBattery, btnAutostart, btnAppDetails;
    private SwitchCompat switchEnabled, switchProbeOnly;
    private LinearLayout llDrafts, llLogs;
    private TextView tvDraftsEmpty, tvLogsEmpty;

    private AutoBillLocalStore store;
    private AutoBillDeviceProfile deviceProfile;
    private boolean updatingSwitches;
    private final Set<String> confirmingDraftIds = new HashSet<>();

    private final Runnable connectionStateObserver = () ->
            runOnUiThread(() -> {
                if (!isUiGone()) {
                    updatePermissionViews();
                }
            });

    private final Runnable draftsChangedObserver = () ->
            runOnUiThread(() -> {
                if (!isUiGone()) {
                    loadDrafts();
                    loadLogs();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_auto_bill_settings);
        SystemBarUtils.apply(this, findViewById(R.id.auto_bill_root), true);
        store = AutoBillLocalStore.from(this);
        deviceProfile = PaymentNotificationListenerService.detectCurrentDeviceProfile();
        BillCategoryCatalog.preload(this);

        initViews();
        LiquidWaterRippleDrawable.attachTapRipple(findViewById(R.id.iv_auto_bill_back), 19f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(findViewById(R.id.iv_auto_bill_refresh), 19f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(findViewById(R.id.btn_battery), 999f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(findViewById(R.id.btn_autostart), 999f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(findViewById(R.id.btn_app_details), 999f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(findViewById(R.id.btn_copy_logs), 999f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(findViewById(R.id.btn_clear_logs), 999f, 0xFFC94A3F);
        applyDeviceProfile();
        setupListeners();
        refreshAll();
    }

    @Override
    protected void onStart() {
        super.onStart();
        PaymentNotificationListenerService.addConnectionStateListener(connectionStateObserver);
        PaymentNotificationListenerService.addDraftsChangedListener(draftsChangedObserver);
    }

    @Override
    protected void onStop() {
        PaymentNotificationListenerService.removeConnectionStateListener(connectionStateObserver);
        PaymentNotificationListenerService.removeDraftsChangedListener(draftsChangedObserver);
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        store = AutoBillLocalStore.from(this);
        BillCategoryCatalog.preload(this);
        syncSwitchViews();
        refreshAll();
        int droppedCount = store.getDroppedDraftCount();
        if (droppedCount > 0) {
            Toast.makeText(this, "本地草稿箱曾满，已淘汰最旧 " + droppedCount + " 条草稿", Toast.LENGTH_LONG).show();
            store.resetDroppedDraftCount();
        }
    }

    private boolean isUiGone() {
        return isFinishing() || isDestroyed();
    }

    private void syncSwitchViews() {
        updatingSwitches = true;
        switchEnabled.setChecked(store.isEnabled());
        switchProbeOnly.setChecked(store.isProbeOnly());
        updatingSwitches = false;
    }

    private void initViews() {
        tvPermissionSectionTitle = findViewById(R.id.tv_permission_section_title);
        tvPermissionGuide = findViewById(R.id.tv_permission_guide);
        tvStatusListener = findViewById(R.id.tv_status_listener);
        tvStatusBattery = findViewById(R.id.tv_status_battery);
        tvStatusNotif = findViewById(R.id.tv_status_notif);
        btnBattery = findViewById(R.id.btn_battery);
        btnAutostart = findViewById(R.id.btn_autostart);
        btnAppDetails = findViewById(R.id.btn_app_details);
        switchEnabled = findViewById(R.id.switch_enabled);
        switchProbeOnly = findViewById(R.id.switch_probe_only);
        llDrafts = findViewById(R.id.ll_drafts);
        llLogs = findViewById(R.id.ll_logs);
        tvDraftsEmpty = findViewById(R.id.tv_drafts_empty);
        tvLogsEmpty = findViewById(R.id.tv_logs_empty);
    }

    private void applyDeviceProfile() {
        tvPermissionSectionTitle.setText(deviceProfile.sectionTitle);
        btnBattery.setText(deviceProfile.batteryButtonText);
        btnAutostart.setText(deviceProfile.autostartButtonText);
        btnAppDetails.setText(deviceProfile.restrictedButtonText);
        tvPermissionGuide.setText(deviceProfile.guideStepsText);
    }

    private void setupListeners() {
        ImageButton back = findViewById(R.id.iv_auto_bill_back);
        back.setOnClickListener(v -> finish());

        ImageButton refresh = findViewById(R.id.iv_auto_bill_refresh);
        refresh.setOnClickListener(v -> {
            store = AutoBillLocalStore.from(this);
            BillCategoryCatalog.preload(this);
            syncSwitchViews();
            refreshAll();
        });

        Button btnOpenListener = findViewById(R.id.btn_open_listener);
        btnOpenListener.setOnClickListener(v -> {
            PaymentNotificationListenerService.SettingsLaunchResult result =
                    PaymentNotificationListenerService.openNotificationListenerSettings(this);
            if (result == PaymentNotificationListenerService.SettingsLaunchResult.FALLBACK_APP_DETAILS) {
                Toast.makeText(this, "未找到通知使用权直达页，请在系统设置中搜索「通知使用权 / 设备与应用通知」",
                        Toast.LENGTH_LONG).show();
            } else if (result == PaymentNotificationListenerService.SettingsLaunchResult.FAILED) {
                Toast.makeText(this, "无法自动打开设置，请手动进入「系统设置 → 通知使用权 / 设备与应用通知」开启授权",
                        Toast.LENGTH_LONG).show();
            }
        });

        btnBattery.setOnClickListener(v -> {
            PaymentNotificationListenerService.SettingsLaunchResult result =
                    PaymentNotificationListenerService.openBatteryOptimizationSettings(this);
            if (result == PaymentNotificationListenerService.SettingsLaunchResult.FALLBACK_APP_DETAILS) {
                Toast.makeText(this, deviceProfile.batteryFallbackToast(), Toast.LENGTH_LONG).show();
            } else if (result == PaymentNotificationListenerService.SettingsLaunchResult.FAILED) {
                Toast.makeText(this, deviceProfile.batteryManualGuideToast(), Toast.LENGTH_LONG).show();
            }
        });

        btnAutostart.setOnClickListener(v -> {
            PaymentNotificationListenerService.SettingsLaunchResult result =
                    PaymentNotificationListenerService.openAutoStartSettings(this);
            if (result == PaymentNotificationListenerService.SettingsLaunchResult.FALLBACK_APP_DETAILS) {
                Toast.makeText(this, deviceProfile.autostartFallbackToast(), Toast.LENGTH_LONG).show();
            } else if (result == PaymentNotificationListenerService.SettingsLaunchResult.FAILED) {
                Toast.makeText(this, deviceProfile.autostartManualGuideToast(), Toast.LENGTH_LONG).show();
            }
        });

        btnAppDetails.setOnClickListener(v -> {
            if (!PaymentNotificationListenerService.openAppDetailsSettings(this)) {
                Toast.makeText(this, "无法自动打开应用详情，请长按桌面应用图标 → 应用详情",
                        Toast.LENGTH_LONG).show();
            }
        });

        syncSwitchViews();
        switchEnabled.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (updatingSwitches) {
                return;
            }
            store.setEnabled(isChecked);
            if (isChecked && !PaymentNotificationListenerService.isNotificationListenerEnabled(this)) {
                Toast.makeText(this, "请先开启「通知使用权」", Toast.LENGTH_SHORT).show();
            }
        });

        switchProbeOnly.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (updatingSwitches) {
                return;
            }
            store.setProbeOnly(isChecked);
        });

        Button btnCopyLogs = findViewById(R.id.btn_copy_logs);
        btnCopyLogs.setOnClickListener(v -> copyToClipboard("探针日志", store.exportProbeLogsText()));

        Button btnClearLogs = findViewById(R.id.btn_clear_logs);
        btnClearLogs.setOnClickListener(v -> {
            store.clearProbeLogs();
            loadLogs();
        });
    }

    private void refreshAll() {
        refreshPermissionStatus();
        loadDrafts();
        loadLogs();
    }

    // ===== 权限体检 =====

    private void refreshPermissionStatus() {
        boolean listenerEnabled = updatePermissionViews();
        if (listenerEnabled && !PaymentNotificationListenerService.isListenerConnected()) {
            PaymentNotificationListenerService.requestRebindSafely(this);
        }
    }

    private boolean updatePermissionViews() {
        boolean listenerEnabled = PaymentNotificationListenerService.isNotificationListenerEnabled(this);
        boolean listenerConnected = PaymentNotificationListenerService.isListenerConnected();
        boolean battery = PaymentNotificationListenerService.isIgnoringBatteryOptimizations(this);
        boolean notif = PaymentNotificationListenerService.areAppNotificationsEnabled(this);
        if (listenerEnabled && listenerConnected) {
            tvStatusListener.setText("通知使用权: 已开启（服务运行中）");
            tvStatusListener.setTextColor(getResources().getColor(R.color.brand_green));
        } else if (listenerEnabled) {
            tvStatusListener.setText("通知使用权: 已开启（等待系统绑定；若长时间未连可点下方「去开启通知使用权」先关再开）");
            tvStatusListener.setTextColor(getResources().getColor(R.color.income_orange));
        } else {
            tvStatusListener.setText("通知使用权: 未开启");
            tvStatusListener.setTextColor(getResources().getColor(R.color.income_orange));
        }
        setStatus(tvStatusBattery, "后台省电无限制", battery);
        setStatus(tvStatusNotif, "通知提醒权限", notif);
        return listenerEnabled;
    }

    private void setStatus(TextView tv, String label, boolean ok) {
        tv.setText(label + ": " + (ok ? "已开启" : "未开启"));
        tv.setTextColor(getResources().getColor(ok ? R.color.brand_green : R.color.income_orange));
    }

    // ===== 本地草稿箱 =====

    private void loadDrafts() {
        renderDrafts(store.getPendingDrafts());
    }

    private void renderDrafts(List<AutoBillLocalStore.LocalDraft> drafts) {
        llDrafts.removeAllViews();
        if (drafts == null || drafts.isEmpty()) {
            tvDraftsEmpty.setText(EMPTY_DRAFTS_TEXT);
            tvDraftsEmpty.setVisibility(View.VISIBLE);
            return;
        }
        tvDraftsEmpty.setVisibility(View.GONE);
        LayoutInflater inflater = LayoutInflater.from(this);
        for (AutoBillLocalStore.LocalDraft draft : drafts) {
            if (draft == null) {
                continue;
            }
            View item = inflater.inflate(R.layout.item_auto_bill_draft, llDrafts, false);
            TextView tvTitle = item.findViewById(R.id.tv_draft_title);
            TextView tvAmount = item.findViewById(R.id.tv_draft_amount);
            TextView tvMeta = item.findViewById(R.id.tv_draft_meta);
            TextView tvReview = item.findViewById(R.id.tv_draft_review);
            Button btnConfirm = item.findViewById(R.id.btn_draft_confirm);
            Button btnDismiss = item.findViewById(R.id.btn_draft_dismiss);

            String displayTitle = firstNonEmpty(draft.merchant, draft.title, draft.rawExcerpt, "未知账单");
            tvTitle.setText(displayTitle);
            String sign = draft.incomeType == 1 ? "+" : "";
            tvAmount.setText(draft.amountCents > 0
                    ? sign + String.format(Locale.CHINA, "¥%.2f", draft.amount()) : "");

            StringBuilder meta = new StringBuilder();
            meta.append(channelLabel(draft.payChannel));
            if (draft.occurredDate != null && !draft.occurredDate.isEmpty()) {
                meta.append(" · ").append(draft.occurredDate);
                if (draft.occurredTime != null && !draft.occurredTime.isEmpty()) {
                    meta.append(" ").append(draft.occurredTime);
                }
            }
            if (draft.suggestedType != null && !draft.suggestedType.isEmpty()) {
                meta.append(" · 建议分类: ").append(draft.suggestedType);
            }
            tvMeta.setText(meta.toString());

            if (draft.needsReviewReason != null && !draft.needsReviewReason.trim().isEmpty()) {
                tvReview.setText("需留意: " + draft.needsReviewReason.trim());
                tvReview.setVisibility(View.VISIBLE);
            }

            boolean confirming = draft.id != null && confirmingDraftIds.contains(draft.id);
            btnConfirm.setEnabled(!confirming);
            btnDismiss.setEnabled(!confirming);
            btnConfirm.setText(confirming ? "入账中..." : "确认入账");

            btnConfirm.setOnClickListener(v -> showConfirmDialog(draft));
            btnDismiss.setOnClickListener(v -> dismissDraft(draft.id));

            llDrafts.addView(item);
        }
    }

    private void showConfirmDialog(AutoBillLocalStore.LocalDraft draft) {
        if (draft == null) {
            return;
        }
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, 0);

        final EditText etAmount = new EditText(this);
        etAmount.setHint("金额（元）");
        etAmount.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        etAmount.setText(draft.amountCents > 0 ? String.format(Locale.ROOT, "%.2f", draft.amount()) : "");
        container.addView(etAmount);

        final EditText etNote = new EditText(this);
        etNote.setHint("备注 / 标题");
        etNote.setText(firstNonEmpty(draft.merchant, draft.title, ""));
        container.addView(etNote);

        final int draftIncomeType = draft.incomeType == 1 ? 1 : 0;
        final RadioGroup typeGroup = new RadioGroup(this);
        typeGroup.setOrientation(RadioGroup.HORIZONTAL);
        final RadioButton rbExpense = new RadioButton(this);
        rbExpense.setText("支出");
        rbExpense.setId(View.generateViewId());
        final RadioButton rbIncome = new RadioButton(this);
        rbIncome.setText("收入");
        rbIncome.setId(View.generateViewId());
        typeGroup.addView(rbExpense);
        typeGroup.addView(rbIncome);
        if (draftIncomeType == 1) {
            rbIncome.setChecked(true);
        } else {
            rbExpense.setChecked(true);
        }
        container.addView(typeGroup);

        final Spinner spinner = new Spinner(this);
        final java.util.List<String> currentCategories = new java.util.ArrayList<>(
                CategoryIconMapper.getCategoriesByType(draftIncomeType == 0));
        final ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, currentCategories);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        int selected = currentCategories.indexOf(draft.suggestedType);
        if (selected >= 0) {
            spinner.setSelection(selected);
        }
        typeGroup.setOnCheckedChangeListener((group, checkedId) -> {
            boolean expenseSelected = checkedId == rbExpense.getId();
            currentCategories.clear();
            currentCategories.addAll(CategoryIconMapper.getCategoriesByType(expenseSelected));
            adapter.notifyDataSetChanged();
            int nextIndex = currentCategories.indexOf(draft.suggestedType);
            spinner.setSelection(nextIndex >= 0 ? nextIndex : 0);
        });
        container.addView(spinner);

        final RadioGroup ownerGroup = new RadioGroup(this);
        ownerGroup.setOrientation(RadioGroup.HORIZONTAL);
        String[] owners = {"自己", "对方", "共同"};
        for (int i = 0; i < owners.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(owners[i]);
            rb.setId(View.generateViewId());
            ownerGroup.addView(rb);
            if (i == 0) {
                rb.setChecked(true);
            }
        }
        container.addView(ownerGroup);

        final boolean hasMerchant = draft.merchant != null && !draft.merchant.trim().isEmpty();
        final CheckBox cbRememberCategory = new CheckBox(this);
        cbRememberCategory.setText("记住该商户的默认分类");
        cbRememberCategory.setChecked(hasMerchant);
        cbRememberCategory.setVisibility(hasMerchant ? View.VISIBLE : View.GONE);
        container.addView(cbRememberCategory);

        final Date nowDate = new Date();
        final String date = !firstNonEmpty(draft.occurredDate).isEmpty()
                ? draft.occurredDate
                : new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(nowDate);
        final String time = !firstNonEmpty(draft.occurredTime).isEmpty()
                ? draft.occurredTime
                : new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(nowDate);

        AlertDialog confirmDialog = new AlertDialog.Builder(this)
                .setTitle("确认入账")
                .setView(container)
                .setPositiveButton("确认", (dialog, which) -> {
                    String amountText = etAmount.getText().toString().trim();
                    double amount;
                    try {
                        amount = Double.parseDouble(amountText);
                    } catch (NumberFormatException e) {
                        Toast.makeText(this, "金额格式不正确", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (!(amount > 0)) {
                        Toast.makeText(this, "金额必须大于 0", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    int pos = spinner.getSelectedItemPosition();
                    String type = (pos >= 0 && pos < currentCategories.size())
                            ? currentCategories.get(pos)
                            : "其他";
                    String note = etNote.getText().toString().trim();
                    if (note.isEmpty()) {
                        note = type;
                    }
                    int checkedId = ownerGroup.getCheckedRadioButtonId();
                    String billOwner = "自己";
                    if (checkedId != -1) {
                        RadioButton checked = ownerGroup.findViewById(checkedId);
                        billOwner = checked.getText().toString();
                    }
                    int incomeType = rbIncome.isChecked() ? 1 : 0;
                    confirmDraft(draft, note, amount, type, date, time, incomeType, billOwner,
                            hasMerchant && cbRememberCategory.isChecked());
                })
                .setNegativeButton("取消", null)
                .create();
        com.example.couplecredit.utils.DialogHelper.showLiquid(confirmDialog);
    }

    private void confirmDraft(AutoBillLocalStore.LocalDraft draft,
                              String note,
                              double amount,
                              String type,
                              String date,
                              String time,
                              int incomeType,
                              String billOwner,
                              boolean rememberMerchantCategory) {
        if (isUiGone() || draft == null || draft.id == null) {
            return;
        }
        final AutoBillLocalStore.SessionScope capturedScope = AutoBillLocalStore.captureSessionScope(this);
        if (capturedScope == null || !capturedScope.isValid()
                || !capturedScope.scopePrefix.equals(store.getScopePrefix())) {
            Toast.makeText(this, "账号或服务器配置已切换，已刷新当前账号草稿", Toast.LENGTH_SHORT).show();
            store = AutoBillLocalStore.from(this);
            syncSwitchViews();
            refreshAll();
            return;
        }
        if (confirmingDraftIds.contains(draft.id)) {
            return;
        }
        confirmingDraftIds.add(draft.id);
        loadDrafts();

        AuthApiClient.createBill(this, capturedScope.userId, billOwner, null,
                note, type, amount, date, time, incomeType, new AuthApiClient.BillCallback() {
                    @Override
                    public void onSuccess(AuthApiModels.BillResponse response) {
                        if (response == null || !response.ok) {
                            String errMsg = (response != null && response.error != null
                                    && response.error.message != null)
                                    ? response.error.message : "服务器返回异常";
                            onError(errMsg);
                            return;
                        }
                        AutoBillLocalStore scopedStore =
                                AutoBillLocalStore.forScope(getApplicationContext(), capturedScope.scopePrefix);
                        scopedStore.removeDraft(draft.id);
                        if (rememberMerchantCategory && draft.merchant != null && !draft.merchant.trim().isEmpty()) {
                            scopedStore.saveMerchantCategory(draft.merchant, incomeType, type);
                        }
                        DataRefreshBus.refreshAll();
                        runOnUiThread(() -> {
                            confirmingDraftIds.remove(draft.id);
                            if (isUiGone()) return;
                            Toast.makeText(AutoBillSettingsActivity.this, "已入账", Toast.LENGTH_SHORT).show();
                            loadDrafts();
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> {
                            confirmingDraftIds.remove(draft.id);
                            if (isUiGone()) return;
                            loadDrafts();
                            Toast.makeText(AutoBillSettingsActivity.this,
                                    "入账失败: " + message, Toast.LENGTH_SHORT).show();
                        });
                    }
                });
    }

    private void dismissDraft(String draftId) {
        if (draftId == null) {
            return;
        }
        if (confirmingDraftIds.contains(draftId)) {
            Toast.makeText(this, "该草稿正在入账中，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        store.removeDraft(draftId);
        Toast.makeText(this, "已忽略", Toast.LENGTH_SHORT).show();
        loadDrafts();
    }

    // ===== 探针日志 =====

    private void loadLogs() {
        List<String> logs = store.getProbeLogs();
        llLogs.removeAllViews();
        if (logs == null || logs.isEmpty()) {
            tvLogsEmpty.setText("暂无日志");
            tvLogsEmpty.setVisibility(View.VISIBLE);
            return;
        }
        tvLogsEmpty.setVisibility(View.GONE);
        for (String line : logs) {
            TextView tv = new TextView(this);
            tv.setText(line);
            tv.setTextColor(getResources().getColor(R.color.text_muted));
            tv.setTextSize(11);
            tv.setTypeface(android.graphics.Typeface.MONOSPACE);
            tv.setPadding(0, 4, 0, 4);
            llLogs.addView(tv);
        }
    }

    // ===== 工具 =====

    private void copyToClipboard(String label, String text) {
        if (text == null || text.isEmpty()) {
            Toast.makeText(this, "没有可复制的内容", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text));
            Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
        }
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
        }
        return "";
    }

    private static String channelLabel(String payChannel) {
        if (payChannel == null) {
            return "未知渠道";
        }
        switch (payChannel) {
            case "wechat":
                return "微信";
            case "alipay":
                return "支付宝";
            case "bank":
                return "银行卡";
            case "apple_pay":
                return "Apple Pay";
            default:
                return "未知渠道";
        }
    }
}
