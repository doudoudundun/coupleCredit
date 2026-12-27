package com.example.couplecredit.fragment;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.couplecredit.R;
import com.example.couplecredit.activity.MainActivity;
import com.example.couplecredit.adapter.BeadBulkReplenishAdapter;
import com.example.couplecredit.adapter.BeadColorAdapter;
import com.example.couplecredit.utils.BeadUtils;
import com.example.couplecredit.utils.DialogHelper;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.viewmodel.BeadInventoryViewModel;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

import java.util.List;
import java.util.Locale;

public class BeadInventoryFragment extends Fragment {

    private static final String[] COLOR_GROUPS = {"A", "B", "C", "D", "E", "F", "G", "H", "M"};

    private BeadInventoryViewModel viewModel;
    private BeadColorAdapter adapter;
    private TextView tvSummary;
    private TextView tvStatusBadge;
    private TextView tvKpiTotalColors;
    private TextView tvKpiLowStock;
    private TextView tvKpiConsumed;
    private EditText etSearch;
    private TextView btnAll;
    private TextView btnLowStock;
    private ProgressBar progressBar;
    private TextView tvError;
    private boolean lowStockOnly = false;
    private String selectedGroup = null;
    private LinearLayout groupChipContainer;
    private BeadConvertDialog convertDialog;
    private BeadRecognizeDialog recognizeDialog;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_bead_inventory, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        viewModel = new ViewModelProvider(requireActivity()).get(BeadInventoryViewModel.class);
        tvSummary = view.findViewById(R.id.tv_bead_summary);
        tvStatusBadge = view.findViewById(R.id.tv_bead_status_badge);
        tvKpiTotalColors = view.findViewById(R.id.tv_kpi_total_colors);
        tvKpiLowStock = view.findViewById(R.id.tv_kpi_low_stock);
        tvKpiConsumed = view.findViewById(R.id.tv_kpi_consumed);
        etSearch = view.findViewById(R.id.et_bead_search);
        btnAll = view.findViewById(R.id.btn_bead_all);
        btnLowStock = view.findViewById(R.id.btn_bead_low_stock);
        progressBar = view.findViewById(R.id.progress_bead_loading);
        tvError = view.findViewById(R.id.tv_bead_error);
        groupChipContainer = view.findViewById(R.id.ll_bead_group_chips);

        RecyclerView recyclerView = view.findViewById(R.id.rv_bead_colors);
        recyclerView.setLayoutManager(new GridLayoutManager(requireContext(), 2));
        adapter = new BeadColorAdapter();
        adapter.setOnBeadColorClickListener(this::showQuantityDialog);
        recyclerView.setAdapter(adapter);

        View btnBack = view.findViewById(R.id.btn_bead_back);
        View btnOpenBlueprints = view.findViewById(R.id.btn_bead_open_blueprints);
        View btnBulkReplenish = view.findViewById(R.id.btn_bead_bulk_replenish);

        btnBack.setOnClickListener(v -> navigateBack());
        if (btnOpenBlueprints != null) {
            btnOpenBlueprints.setOnClickListener(v -> openBlueprintList());
            LiquidWaterRippleDrawable.attachTapRipple(btnOpenBlueprints, 18f, 0xFF07C160);
        }
        btnBulkReplenish.setOnClickListener(v -> showBulkReplenishDialog());
        btnAll.setOnClickListener(v -> setLowStockOnly(false));
        btnLowStock.setOnClickListener(v -> setLowStockOnly(true));

        LiquidWaterRippleDrawable.attachTapRipple(btnBack, 19f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnAll, 16f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnLowStock, 16f, 0xFFC94A3F);
        LiquidWaterRippleDrawable.attachTapRipple(btnBulkReplenish, 18f, 0xFFFFFFFF);

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { applyFilters(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        buildGroupChips();
        buildFeatureCards(view);
        setLowStockOnly(false);

        viewModel.getDataVersion().observe(getViewLifecycleOwner(), version -> bindData());
        viewModel.getLoading().observe(getViewLifecycleOwner(), loading -> progressBar.setVisibility(Boolean.TRUE.equals(loading) ? View.VISIBLE : View.GONE));
        viewModel.getErrorMessage().observe(getViewLifecycleOwner(), error -> {
            if (error != null && !error.isEmpty()) {
                showInlineError(error);
                viewModel.clearError();
            }
        });

        if (!UserInfoManager.isUserLoggedIn(requireContext())) {
            Toast.makeText(requireContext(), "请先登录后查看拼豆库存", Toast.LENGTH_SHORT).show();
            navigateBack();
            return;
        }

        if (!viewModel.hasInventoryData()) {
            viewModel.loadInventory();
        } else {
            bindData();
        }
    }

    private void navigateBack() {
        if (requireActivity().getSupportFragmentManager().getBackStackEntryCount() > 0) {
            requireActivity().getSupportFragmentManager().popBackStack();
        } else if (requireActivity() instanceof MainActivity) {
            ((MainActivity) requireActivity()).navigateToLastTab();
        } else {
            requireActivity().getOnBackPressedDispatcher().onBackPressed();
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (convertDialog != null && convertDialog.handleActivityResult(requestCode, resultCode, data)) return;
        if (recognizeDialog != null && recognizeDialog.handleActivityResult(requestCode, resultCode, data)) return;
    }

    private void buildGroupChips() {
        groupChipContainer.removeAllViews();
        groupChipContainer.addView(createGroupChip("全部", null));
        for (String group : COLOR_GROUPS) {
            groupChipContainer.addView(createGroupChip(group + " 组", group));
        }
        updateGroupChipColors();
    }

    private TextView createGroupChip(String label, String groupValue) {
        TextView chip = new TextView(requireContext());
        chip.setText(label);
        chip.setTextSize(12.5f);
        int padH = dpToPx(13);
        int padV = dpToPx(6);
        chip.setPadding(padH, padV, padH, padV);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        params.setMarginEnd(dpToPx(6));
        chip.setLayoutParams(params);
        chip.setTag(groupValue);
        chip.setOnClickListener(v -> {
            selectedGroup = groupValue;
            updateGroupChipColors();
            applyFilters();
        });
        LiquidWaterRippleDrawable.attachTapRipple(chip, 16f, 0xFF07C160);
        return chip;
    }

    private void updateGroupChipColors() {
        for (int i = 0; i < groupChipContainer.getChildCount(); i++) {
            View child = groupChipContainer.getChildAt(i);
            if (child instanceof TextView) {
                TextView tv = (TextView) child;
                Object tag = child.getTag();
                boolean isSelected = (selectedGroup == null && tag == null) || (selectedGroup != null && selectedGroup.equals(tag));
                tv.setBackgroundResource(isSelected
                        ? R.drawable.bg_ceramic_chip_selected_emerald
                        : R.drawable.bg_ceramic_chip_unselected);
                tv.setTextColor(isSelected
                        ? Color.WHITE
                        : ContextCompat.getColor(requireContext(), R.color.text_muted));
                tv.setTypeface(null, isSelected ? Typeface.BOLD : Typeface.NORMAL);
            }
        }
    }

    private void buildFeatureCards(View rootView) {
        LinearLayout container = rootView.findViewById(R.id.ll_bead_features);
        container.removeAllViews();
        String[][] features = {
                {"图片转拼豆", "像素化配色", "convert"},
                {"图纸识图", "AI 读色号", "recognize"},
                {"我的图纸", "图库与制作", "blueprints"}
        };
        int[] iconRes = {R.drawable.ic_image, R.drawable.ic_ai, R.drawable.ic_grid_view};
        int[] iconBg = {R.drawable.bg_bead_icon_emerald, R.drawable.bg_bead_icon_indigo, R.drawable.bg_bead_icon_rose};
        int[] iconTint = {
                ContextCompat.getColor(requireContext(), R.color.brand_green_deep),
                0xFF4F5FD5,
                0xFFD95B7A
        };
        int[] rippleTint = {0xFF07C160, 0xFF4F5FD5, 0xFFD95B7A};

        for (int i = 0; i < features.length; i++) {
            View card = LayoutInflater.from(requireContext()).inflate(R.layout.item_bead_feature_card, container, false);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            );
            if (i < features.length - 1) {
                params.setMarginEnd(dpToPx(8));
            }
            card.setLayoutParams(params);

            View iconBox = card.findViewById(R.id.fl_feature_icon_box);
            ImageView ivIcon = card.findViewById(R.id.iv_feature_icon);
            TextView tvLabel = card.findViewById(R.id.tv_feature_label);
            TextView tvSub = card.findViewById(R.id.tv_feature_sub);

            if (iconBox != null) iconBox.setBackgroundResource(iconBg[i]);
            if (ivIcon != null) {
                ivIcon.setImageResource(iconRes[i]);
                ivIcon.setColorFilter(iconTint[i]);
            }
            tvLabel.setText(features[i][0]);
            if (tvSub != null) tvSub.setText(features[i][1]);

            String action = features[i][2];
            card.setOnClickListener(v -> onFeatureCardClick(action));
            LiquidWaterRippleDrawable.attachTapRipple(card, 18f, rippleTint[i]);
            container.addView(card);
        }
    }

    private void onFeatureCardClick(String action) {
        switch (action) {
            case "convert":
                convertDialog = new BeadConvertDialog(this, viewModel);
                convertDialog.show();
                break;
            case "recognize":
                recognizeDialog = new BeadRecognizeDialog(this, viewModel);
                recognizeDialog.show();
                break;
            case "blueprints":
                openBlueprintList();
                break;
        }
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private void setLowStockOnly(boolean enabled) {
        lowStockOnly = enabled;
        btnAll.setBackgroundResource(enabled ? 0 : R.drawable.bg_ceramic_segment_active);
        btnAll.setTextColor(ContextCompat.getColor(requireContext(),
                enabled ? R.color.text_muted : R.color.brand_green_deep));
        btnAll.setTypeface(null, enabled ? Typeface.NORMAL : Typeface.BOLD);

        btnLowStock.setBackgroundResource(enabled ? R.drawable.bg_ceramic_segment_active : 0);
        btnLowStock.setTextColor(enabled
                ? 0xFFC94A3F
                : ContextCompat.getColor(requireContext(), R.color.text_muted));
        btnLowStock.setTypeface(null, enabled ? Typeface.BOLD : Typeface.NORMAL);
        applyFilters();
    }

    private void bindData() {
        if (tvError != null) {
            tvError.setVisibility(View.GONE);
        }
        BeadInventoryViewModel.BeadSummary summary = viewModel.getSummary();
        tvSummary.setText(String.format(Locale.getDefault(), "%d 色 · %d 色告急 · 理论消耗 %d 颗",
                summary.totalColors, summary.lowStockCount, summary.totalConsumptionReference));
        if (tvKpiTotalColors != null) {
            tvKpiTotalColors.setText(String.valueOf(summary.totalColors));
        }
        if (tvKpiLowStock != null) {
            tvKpiLowStock.setText(String.valueOf(summary.lowStockCount));
            tvKpiLowStock.setTextColor(summary.lowStockCount > 0
                    ? 0xFFC94A3F
                    : ContextCompat.getColor(requireContext(), R.color.brand_green_deep));
        }
        if (tvKpiConsumed != null) {
            tvKpiConsumed.setText(String.format(Locale.getDefault(), "%d 颗", summary.totalConsumptionReference));
        }
        if (tvStatusBadge != null) {
            if (summary.lowStockCount > 0) {
                tvStatusBadge.setText(String.format(Locale.getDefault(), "%d 色告急", summary.lowStockCount));
                tvStatusBadge.setBackgroundResource(R.drawable.bg_diary_pill_coral_soft);
                tvStatusBadge.setTextColor(0xFFC94A3F);
            } else {
                tvStatusBadge.setText("库存平稳");
                tvStatusBadge.setBackgroundResource(R.drawable.bg_diary_pill_emerald_soft);
                tvStatusBadge.setTextColor(ContextCompat.getColor(requireContext(), R.color.brand_green_deep));
            }
        }
        applyFilters();
    }

    private void showInlineError(String error) {
        if (tvError == null) {
            return;
        }
        tvError.setText("拼豆库存加载失败：" + error);
        tvError.setVisibility(View.VISIBLE);
    }

    private void applyFilters() {
        if (adapter == null || etSearch == null) {
            return;
        }
        List<BeadColorAdapter.BeadColorDisplayItem> items = BeadColorAdapter.buildDisplayItems(
                viewModel.getInventoryList(), etSearch.getText().toString(), lowStockOnly, selectedGroup);
        adapter.submitList(items);
    }

    private void showQuantityDialog(BeadColorAdapter.BeadColorDisplayItem item) {
        View content = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_bead_quantity, null);
        AlertDialog dialog = new AlertDialog.Builder(requireContext(), R.style.CustomDialogStyle).setView(content).create();
        TextView title = content.findViewById(R.id.tv_bead_dialog_title);
        TextView sub = content.findViewById(R.id.tv_bead_dialog_sub);
        View swatchView = content.findViewById(R.id.view_bead_dialog_swatch);
        EditText etQuantity = content.findViewById(R.id.et_bead_quantity);
        EditText etThreshold = content.findViewById(R.id.et_bead_threshold);

        title.setText("更新 " + item.colorCode);
        if (sub != null) {
            sub.setText(String.format(Locale.getDefault(), "当前库存 %d 颗 · 告急线 %d",
                    item.quantity, item.getEffectiveThreshold()));
        }
        if (swatchView != null) {
            GradientDrawable swatch = new GradientDrawable();
            swatch.setShape(GradientDrawable.OVAL);
            swatch.setStroke(Math.max(2, dpToPx(1)), Color.parseColor("#D4D0C5"));
            swatch.setColor(BeadUtils.parseColorSafely(item.hexColor));
            swatchView.setBackground(swatch);
        }

        etQuantity.setText(String.valueOf(item.quantity));
        if (item.thresholdOverride != null) {
            etThreshold.setText(String.valueOf(item.thresholdOverride));
        }

        bindQuickDeltaChip(content.findViewById(R.id.btn_bead_delta_minus50), etQuantity, -50, 0xFFC94A3F);
        bindQuickDeltaChip(content.findViewById(R.id.btn_bead_delta_plus50), etQuantity, 50, 0xFF07C160);
        bindQuickDeltaChip(content.findViewById(R.id.btn_bead_delta_plus100), etQuantity, 100, 0xFF07C160);
        bindQuickDeltaChip(content.findViewById(R.id.btn_bead_delta_plus200), etQuantity, 200, 0xFF07C160);

        View btnCancel = content.findViewById(R.id.btn_bead_dialog_cancel);
        View btnSave = content.findViewById(R.id.btn_bead_dialog_save);
        LiquidWaterRippleDrawable.attachTapRipple(btnCancel, 22f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnSave, 22f, 0xFFFFFFFF);

        btnCancel.setOnClickListener(v -> dialog.dismiss());
        btnSave.setOnClickListener(v -> {
            Integer quantity = parseIntAllowNegative(etQuantity.getText().toString());
            if (quantity == null) {
                Toast.makeText(requireContext(), "请输入有效库存数量", Toast.LENGTH_SHORT).show();
                return;
            }
            Integer threshold = null;
            String thresholdText = etThreshold.getText().toString().trim();
            if (!thresholdText.isEmpty()) {
                threshold = parseNonNegativeInt(thresholdText);
                if (threshold == null) {
                    Toast.makeText(requireContext(), "请输入有效告急线", Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            BeadUtils.updateInventory(requireContext(), item.colorCode, quantity, threshold, new BeadUtils.BeadMutationCallback() {
                @Override public void onSuccess() {
                    dialog.dismiss();
                    viewModel.loadInventory();
                }
                @Override public void onError(String error) {
                    Toast.makeText(requireContext(), error, Toast.LENGTH_SHORT).show();
                }
            });
        });
        DialogHelper.showWide(dialog, requireContext());
    }

    private void bindQuickDeltaChip(@Nullable View chip, EditText target, int delta, int rippleColor) {
        if (chip == null) return;
        LiquidWaterRippleDrawable.attachTapRipple(chip, 16f, rippleColor);
        chip.setOnClickListener(v -> {
            Integer current = parseIntAllowNegative(target.getText().toString());
            int next = Math.max(0, (current == null ? 0 : current) + delta);
            target.setText(String.valueOf(next));
            target.setSelection(target.getText().length());
        });
    }

    // --- Bulk Replenish ---

    private void showBulkReplenishDialog() {
        View content = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_bead_bulk_replenish, null);
        AlertDialog dialog = new AlertDialog.Builder(requireContext(), R.style.CustomDialogStyle).setView(content).create();

        LinearLayout chipContainer = content.findViewById(R.id.ll_bulk_group_chips);
        TextView tvSummary = content.findViewById(R.id.tv_bulk_summary);
        EditText etQuantity = content.findViewById(R.id.et_bulk_quantity);
        TextView tvProgress = content.findViewById(R.id.tv_bulk_progress);
        RecyclerView rvColors = content.findViewById(R.id.rv_bulk_colors);
        rvColors.setLayoutManager(new GridLayoutManager(requireContext(), 3));

        BeadBulkReplenishAdapter bulkAdapter = new BeadBulkReplenishAdapter();
        rvColors.setAdapter(bulkAdapter);
        bulkAdapter.setOnSelectionChanged(() ->
                tvSummary.setText(String.format(Locale.getDefault(), "已选 %d 种颜色", bulkAdapter.getSelectedCount())));

        buildDialogGroupChips(chipContainer, group -> {
            List<BeadInventoryViewModel.BeadInventoryItem> filtered = filterByGroup(viewModel.getInventoryList(), group);
            bulkAdapter.submitList(filtered);
        });

        bulkAdapter.submitList(viewModel.getInventoryList());

        View btnCancel = content.findViewById(R.id.btn_bulk_cancel);
        View btnReplenish = content.findViewById(R.id.btn_bulk_replenish);
        LiquidWaterRippleDrawable.attachTapRipple(btnCancel, 22f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnReplenish, 22f, 0xFFFFFFFF);

        btnCancel.setOnClickListener(v -> dialog.dismiss());
        btnReplenish.setOnClickListener(v -> {
            List<String> codeList = bulkAdapter.getSelectedCodesInDisplayOrder();
            if (codeList.isEmpty()) {
                Toast.makeText(requireContext(), "请至少选择一种颜色", Toast.LENGTH_SHORT).show();
                return;
            }
            String qtyText = etQuantity.getText().toString().trim();
            if (TextUtils.isEmpty(qtyText)) {
                Toast.makeText(requireContext(), "请输入补货数量", Toast.LENGTH_SHORT).show();
                return;
            }
            int amount;
            try {
                amount = Integer.parseInt(qtyText);
                if (amount <= 0) throw new NumberFormatException();
            } catch (NumberFormatException e) {
                Toast.makeText(requireContext(), "数量必须为正整数", Toast.LENGTH_SHORT).show();
                return;
            }

            btnReplenish.setEnabled(false);
            executeBulkReplenish(codeList, amount, 0, bulkAdapter, tvProgress, btnReplenish);
        });

        DialogHelper.showWide(dialog, requireContext());
    }

    private void buildDialogGroupChips(LinearLayout container, OnGroupSelectedListener listener) {
        container.removeAllViews();
        String[] dialogGroup = {null};

        createDialogGroupChip(container, "全部", null, dialogGroup, listener);
        for (String group : COLOR_GROUPS) {
            createDialogGroupChip(container, group + " 组", group, dialogGroup, listener);
        }
        styleDialogGroupChips(container, null);
    }

    private TextView createDialogGroupChip(LinearLayout container, String label, String groupValue,
                                            String[] dialogGroup, OnGroupSelectedListener listener) {
        TextView chip = new TextView(requireContext());
        chip.setText(label);
        chip.setTextSize(12.5f);
        int padH = dpToPx(13);
        int padV = dpToPx(6);
        chip.setPadding(padH, padV, padH, padV);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        params.setMarginEnd(dpToPx(6));
        chip.setLayoutParams(params);
        chip.setTag(groupValue);
        chip.setOnClickListener(v -> {
            dialogGroup[0] = groupValue;
            styleDialogGroupChips(container, groupValue);
            listener.onGroupSelected(groupValue);
        });
        LiquidWaterRippleDrawable.attachTapRipple(chip, 16f, 0xFF07C160);
        container.addView(chip);
        return chip;
    }

    private void styleDialogGroupChips(LinearLayout container, String activeGroup) {
        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            if (child instanceof TextView) {
                TextView tv = (TextView) child;
                Object tag = child.getTag();
                boolean sel = (activeGroup == null && tag == null) || (activeGroup != null && activeGroup.equals(tag));
                tv.setBackgroundResource(sel
                        ? R.drawable.bg_ceramic_chip_selected_emerald
                        : R.drawable.bg_ceramic_chip_unselected);
                tv.setTextColor(sel
                        ? Color.WHITE
                        : ContextCompat.getColor(requireContext(), R.color.text_muted));
                tv.setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
            }
        }
    }

    private interface OnGroupSelectedListener {
        void onGroupSelected(String group);
    }

    private List<BeadInventoryViewModel.BeadInventoryItem> filterByGroup(
            List<BeadInventoryViewModel.BeadInventoryItem> items, String group) {
        if (group == null || items == null) {
            return items;
        }
        java.util.ArrayList<BeadInventoryViewModel.BeadInventoryItem> filtered = new java.util.ArrayList<>();
        for (BeadInventoryViewModel.BeadInventoryItem item : items) {
            if (group.equals(item.colorGroup)) {
                filtered.add(item);
            }
        }
        return filtered;
    }

    private void executeBulkReplenish(List<String> codes, int amount, int index,
                                      BeadBulkReplenishAdapter adapter,
                                      TextView tvProgress, View btnReplenish) {
        if (index >= codes.size()) {
            Toast.makeText(requireContext(),
                    String.format(Locale.getDefault(), "补货完成，共 %d 种颜色", codes.size()),
                    Toast.LENGTH_SHORT).show();
            viewModel.loadInventory();
            adapter.clearSelections();
            tvProgress.setVisibility(View.GONE);
            btnReplenish.setEnabled(true);
            return;
        }
        tvProgress.setVisibility(View.VISIBLE);
        tvProgress.setText(String.format(Locale.getDefault(), "正在补货 %d/%d...", index + 1, codes.size()));

        String code = codes.get(index);
        BeadUtils.replenishInventory(requireContext(), code, amount,
                new BeadUtils.BeadMutationCallback() {
                    @Override public void onSuccess() {
                        executeBulkReplenish(codes, amount, index + 1, adapter, tvProgress, btnReplenish);
                    }
                    @Override public void onError(String error) {
                        Toast.makeText(requireContext(), code + " 补货失败：" + error, Toast.LENGTH_SHORT).show();
                        executeBulkReplenish(codes, amount, index + 1, adapter, tvProgress, btnReplenish);
                    }
                });
    }

    private Integer parseNonNegativeInt(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            int parsed = Integer.parseInt(value.trim());
            return parsed < 0 ? null : parsed;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Integer parseIntAllowNegative(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void openBlueprintList() {
        requireActivity().getSupportFragmentManager()
                .beginTransaction()
                .replace(R.id.fragment_container, new BeadBlueprintListFragment())
                .addToBackStack("bead_blueprints")
                .commit();
    }
}
