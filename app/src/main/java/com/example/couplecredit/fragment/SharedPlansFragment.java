package com.example.couplecredit.fragment;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.couplecredit.R;
import com.example.couplecredit.activity.LoginActivity;
import com.example.couplecredit.adapter.SharedPlanAdapter;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.utils.DataRefreshBus;
import com.example.couplecredit.utils.UserInfoManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class SharedPlansFragment extends Fragment implements SharedPlanAdapter.SharedPlanActionListener {
    private final DataRefreshBus.Listener refreshListener = () -> refreshData();

    private TextView tvPlanCount;
    private TextView tvTotalBalance;
    private RecyclerView rvSharedPlans;
    private View llEmptyState;
    private LinearLayout layoutLoginPrompt;
    private LinearLayout layoutContent;
    private TextView btnLoginPrompt;
    private View fabAddPlan;
    private View fabRefreshPlan;
    private View planRoot;
    private View planHeaderScroll;
    private View planHeaderContent;
    private final ViewTreeObserver.OnGlobalLayoutListener planLayoutListener = this::updateHeaderBounds;

    private final List<AuthApiModels.SharedPlanData> plans = new ArrayList<>();
    private SharedPlanAdapter adapter;
    private boolean isLoggedIn;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_shared_plans, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        tvPlanCount = view.findViewById(R.id.tv_plan_count);
        tvTotalBalance = view.findViewById(R.id.tv_total_balance);
        rvSharedPlans = view.findViewById(R.id.rv_shared_plans);
        llEmptyState = view.findViewById(R.id.ll_empty_state);
        layoutLoginPrompt = view.findViewById(R.id.layout_login_prompt);
        layoutContent = view.findViewById(R.id.layout_content);
        btnLoginPrompt = view.findViewById(R.id.btn_login_prompt);
        fabAddPlan = view.findViewById(R.id.fab_add_plan);
        fabRefreshPlan = view.findViewById(R.id.fab_refresh_plan);
        planRoot = view.findViewById(R.id.plan_root);
        planHeaderScroll = view.findViewById(R.id.plan_header_scroll);
        planHeaderContent = view.findViewById(R.id.plan_header_content);
        view.getViewTreeObserver().addOnGlobalLayoutListener(planLayoutListener);

        rvSharedPlans.setLayoutManager(new LinearLayoutManager(requireContext()));
        adapter = new SharedPlanAdapter(plans, this);
        rvSharedPlans.setAdapter(adapter);

        btnLoginPrompt.setOnClickListener(v -> startActivity(new Intent(requireContext(), LoginActivity.class)));
        fabAddPlan.setOnClickListener(v -> {
            if (!isLoggedIn) {
                startActivity(new Intent(requireContext(), LoginActivity.class));
                return;
            }
            showCreateDialog();
        });
        fabRefreshPlan.setOnClickListener(v -> refreshData());

        refreshData();
        DataRefreshBus.subscribe(refreshListener);
    }

    @Override
    public void onDestroyView() {
        DataRefreshBus.unsubscribe(refreshListener);
        if (planRoot != null) {
            ViewTreeObserver observer = planRoot.getViewTreeObserver();
            if (observer.isAlive()) observer.removeOnGlobalLayoutListener(planLayoutListener);
        }
        planRoot = null;
        planHeaderScroll = null;
        planHeaderContent = null;
        super.onDestroyView();
    }

    public void refreshData() {
        if (!isAdded()) return;
        isLoggedIn = UserInfoManager.isUserLoggedIn(requireContext());
        updateLoginUi();
        if (!isLoggedIn) {
            plans.clear();
            updateSummary();
            adapter.updateData(plans);
            return;
        }
        int userId = UserInfoManager.getCurrentUserId(requireContext());
        AuthApiClient.querySharedPlans(requireContext(), userId, new AuthApiClient.SharedPlanListCallback() {
            @Override
            public void onSuccess(AuthApiModels.SharedPlanListResponse response) {
                if (!isAdded()) return;
                requireActivity().runOnUiThread(() -> {
                    plans.clear();
                    if (response != null && response.data != null && response.data.items != null) {
                        plans.addAll(response.data.items);
                    }
                    adapter.updateData(plans);
                    updateSummary();
                });
            }

            @Override
            public void onError(String message) {
                if (!isAdded()) return;
                requireActivity().runOnUiThread(() -> Toast.makeText(requireContext(), "共同计划加载失败: " + message, Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void updateHeaderBounds() {
        if (planRoot == null || planHeaderScroll == null || planHeaderContent == null
                || planRoot.getHeight() == 0 || planHeaderContent.getHeight() == 0) return;
        int reservedContentHeight = isLoggedIn ? dp(184) : 0;
        int available = planRoot.getHeight() - planRoot.getPaddingTop()
                - planRoot.getPaddingBottom() - reservedContentHeight;
        int headerHeight = Math.min(planHeaderContent.getHeight(), Math.max(0, available));
        ViewGroup.LayoutParams params = planHeaderScroll.getLayoutParams();
        if (params.height != headerHeight) {
            // Only oversized headers scroll; the section action and list keep their space.
            params.height = headerHeight;
            planHeaderScroll.setLayoutParams(params);
        }
    }

    private void updateLoginUi() {
        layoutLoginPrompt.setVisibility(isLoggedIn ? View.GONE : View.VISIBLE);
        layoutContent.setVisibility(isLoggedIn ? View.VISIBLE : View.GONE);
        fabAddPlan.setEnabled(isLoggedIn);
        fabAddPlan.setAlpha(isLoggedIn ? 1f : 0.5f);
    }

    private void updateSummary() {
        tvPlanCount.setText(plans.size() + " 个计划");
        double total = 0;
        for (AuthApiModels.SharedPlanData plan : plans) total += plan.currentBalance;
        tvTotalBalance.setText("¥ " + String.format(Locale.getDefault(), "%,.2f", total));
        llEmptyState.setVisibility(plans.isEmpty() && isLoggedIn ? View.VISIBLE : View.GONE);
        rvSharedPlans.setVisibility(plans.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void showCreateDialog() {
        View dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_create_plan, null);
        AlertDialog dialog = new AlertDialog.Builder(requireContext(), R.style.CustomDialogStyle)
                .setView(dialogView)
                .create();

        EditText etName = dialogView.findViewById(R.id.et_plan_name);
        EditText etAmount = dialogView.findViewById(R.id.et_plan_amount);
        TextView btnVisBoth = dialogView.findViewById(R.id.btn_vis_both);
        TextView btnVisSelf = dialogView.findViewById(R.id.btn_vis_self);
        TextView btnCancel = dialogView.findViewById(R.id.btn_cancel);
        TextView btnConfirm = dialogView.findViewById(R.id.btn_confirm);
        View btnClose = dialogView.findViewById(R.id.btn_close);

        final String[] visibility = {"both"};
        updateVisibilitySelection(btnVisBoth, btnVisSelf, true);
        btnVisBoth.setOnClickListener(v -> {
            visibility[0] = "both";
            updateVisibilitySelection(btnVisBoth, btnVisSelf, true);
        });
        btnVisSelf.setOnClickListener(v -> {
            visibility[0] = "self";
            updateVisibilitySelection(btnVisBoth, btnVisSelf, false);
        });

        btnClose.setOnClickListener(v -> dialog.dismiss());
        btnCancel.setOnClickListener(v -> dialog.dismiss());
        btnConfirm.setOnClickListener(v -> {
            String name = etName.getText().toString().trim();
            if (TextUtils.isEmpty(name)) {
                Toast.makeText(requireContext(), "请输入计划名称", Toast.LENGTH_SHORT).show();
                return;
            }
            Double amount = parseAmount(etAmount, true);
            if (amount == null) return;
            dialog.dismiss();
            createPlan(name, amount, visibility[0]);
        });

        showDialogWide(dialog);
    }

    private void updateVisibilitySelection(TextView both, TextView self, boolean bothSelected) {
        both.setSelected(bothSelected);
        self.setSelected(!bothSelected);
        both.setText(bothSelected ? "✓  双方可见" : "双方可见");
        self.setText(bothSelected ? "仅自己" : "✓  仅自己");
        both.setBackgroundResource(bothSelected
                ? R.drawable.plan_redesign_visibility_selected_background
                : R.drawable.plan_redesign_input_background);
        self.setBackgroundResource(bothSelected
                ? R.drawable.plan_redesign_input_background
                : R.drawable.plan_redesign_visibility_selected_background);
        both.setTextColor(bothSelected ? 0xFF009C66 : 0xFF7B858E);
        self.setTextColor(bothSelected ? 0xFF7B858E : 0xFF009C66);
    }

    private Double parseAmount(EditText field, boolean allowEmpty) {
        String text = field.getText().toString().trim();
        if (text.isEmpty()) {
            if (allowEmpty) return 0d;
            Toast.makeText(requireContext(), "请输入金额", Toast.LENGTH_SHORT).show();
            return null;
        }
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException error) {
            Toast.makeText(requireContext(), "请输入有效金额", Toast.LENGTH_SHORT).show();
            return null;
        }
    }

    private void createPlan(String name, double amount, String visibility) {
        int userId = UserInfoManager.getCurrentUserId(requireContext());
        AuthApiModels.CreateSharedPlanRequest request = new AuthApiModels.CreateSharedPlanRequest(userId, name, amount, visibility);
        AuthApiClient.createSharedPlan(requireContext(), request, new AuthApiClient.SharedPlanMutationCallback() {
            @Override public void onSuccess() {
                if (!isAdded()) return;
                requireActivity().runOnUiThread(() -> {
                    Toast.makeText(requireContext(), "计划已创建", Toast.LENGTH_SHORT).show();
                    refreshData();
                    DataRefreshBus.refreshAll();
                });
            }
            @Override public void onError(String message) {
                if (!isAdded()) return;
                requireActivity().runOnUiThread(() -> Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show());
            }
        });
    }

    @Override
    public void onAddMoney(AuthApiModels.SharedPlanData item) {
        View dialogView = LayoutInflater.from(requireContext())
                .inflate(R.layout.plan_redesign_dialog_deposit, null);
        Dialog dialog = new Dialog(requireContext(), R.style.PlanRedesignDepositDialog);
        dialog.setContentView(dialogView);

        TextView tvPlanName = dialogView.findViewById(R.id.tv_plan_name);
        TextView tvCurrentBalance = dialogView.findViewById(R.id.tv_current_balance);
        EditText etAmount = dialogView.findViewById(R.id.et_amount);
        TextView btnCancel = dialogView.findViewById(R.id.btn_cancel);
        TextView btnConfirm = dialogView.findViewById(R.id.btn_confirm);
        dialogView.findViewById(R.id.btn_close).setOnClickListener(v -> dialog.dismiss());

        tvPlanName.setText(item.name);
        tvCurrentBalance.setText("¥ " + String.format(Locale.getDefault(), "%,.2f", item.currentBalance));

        btnCancel.setOnClickListener(v -> dialog.dismiss());
        btnConfirm.setOnClickListener(v -> {
            Double amount = parseAmount(etAmount, false);
            if (amount == null) return;
            dialog.dismiss();
            adjustPlan(item.planId, amount, "in");
        });

        showDepositDialog(dialog, dialogView);
    }

    @Override
    public void onDelete(AuthApiModels.SharedPlanData item) {
        View dialogView = LayoutInflater.from(requireContext())
                .inflate(R.layout.plan_redesign_dialog_delete, null);
        AlertDialog dialog = new AlertDialog.Builder(requireContext(), R.style.CustomDialogStyle)
                .setView(dialogView)
                .create();
        TextView tvPlanName = dialogView.findViewById(R.id.tv_plan_name);
        TextView btnCancel = dialogView.findViewById(R.id.btn_cancel);
        TextView btnConfirm = dialogView.findViewById(R.id.btn_confirm);

        tvPlanName.setText(item.name);
        btnCancel.setOnClickListener(v -> dialog.dismiss());
        btnConfirm.setOnClickListener(v -> {
            dialog.dismiss();
            deletePlan(item.planId);
        });
        showDialogWide(dialog);
    }

    private void adjustPlan(int planId, double amount, String direction) {
        int userId = UserInfoManager.getCurrentUserId(requireContext());
        AuthApiModels.AdjustSharedPlanRequest request = new AuthApiModels.AdjustSharedPlanRequest(userId, amount, direction);
        AuthApiClient.adjustSharedPlan(requireContext(), planId, request, new AuthApiClient.SharedPlanMutationCallback() {
            @Override public void onSuccess() {
                if (isAdded()) requireActivity().runOnUiThread(() -> {
                    refreshData();
                    DataRefreshBus.refreshAll();
                });
            }
            @Override public void onError(String message) {
                if (isAdded()) requireActivity().runOnUiThread(() -> Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void deletePlan(int planId) {
        int userId = UserInfoManager.getCurrentUserId(requireContext());
        AuthApiClient.deleteSharedPlan(requireContext(), planId, userId, new AuthApiClient.SharedPlanMutationCallback() {
            @Override public void onSuccess() {
                if (isAdded()) requireActivity().runOnUiThread(() -> {
                    refreshData();
                    DataRefreshBus.refreshAll();
                });
            }
            @Override public void onError(String message) {
                if (isAdded()) requireActivity().runOnUiThread(() -> Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void showDialogWide(AlertDialog dialog) {
        dialog.show();
        com.example.couplecredit.widget.liquid.LiquidWindowStyler.applyLiquidDialogStyle(dialog, 0xFF07C160);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            int screenWidth = requireContext().getResources().getDisplayMetrics().widthPixels;
            window.setLayout(screenWidth - dp(48), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    /** Full-window host, bounded card: a floating AlertDialog can overlap the IME. */
    private void showDepositDialog(Dialog dialog, View overlay) {
        dialog.show();
        Window window = dialog.getWindow();
        if (window == null) return;
        com.example.couplecredit.widget.liquid.LiquidWindowStyler.applyLiquidOverlayBlur(window);
        com.example.couplecredit.widget.liquid.LiquidWindowStyler.attachDialogWaterRipple(dialog, 0xFF07C160);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(com.example.couplecredit.widget.liquid.LiquidWindowStyler.isCrossWindowBlurAvailable(window)
                ? 0.22f : 0.32f);
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        overlay.setOnClickListener(v -> dialog.dismiss());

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
                available.intersect(bounds.left + Math.max(bars.left, ime.left),
                        bounds.top + Math.max(bars.top, ime.top),
                        bounds.right - Math.max(bars.right, ime.right),
                        bounds.bottom - Math.max(bars.bottom, ime.bottom));
            }
            if (available.width() <= 0 || available.height() <= 0) return;
            int[] location = new int[2];
            overlay.getLocationOnScreen(location);
            // Convert screen bounds into this root's coordinates. If adjustResize already
            // shortened the root, subtract only the remaining overlap, not the IME twice.
            int left = Math.max(0, available.left - location[0]);
            int top = Math.max(0, available.top - location[1]);
            int right = Math.max(0, location[0] + overlay.getWidth() - available.right);
            int bottom = Math.max(0, location[1] + overlay.getHeight() - available.bottom);
            if (left != overlay.getPaddingLeft() || top != overlay.getPaddingTop()
                    || right != overlay.getPaddingRight() || bottom != overlay.getPaddingBottom()) {
                overlay.setPadding(left, top, right, bottom);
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
        dialog.setOnDismissListener(ignored -> {
            overlay.removeOnLayoutChangeListener(layoutListener);
            ViewCompat.setOnApplyWindowInsetsListener(overlay, null);
        });
        ViewCompat.requestApplyInsets(overlay);
        overlay.post(updateBounds);
    }

    private int dp(int value) {
        return (int) (value * requireContext().getResources().getDisplayMetrics().density);
    }
}
