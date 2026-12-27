package com.example.couplecredit.activity;

import android.app.AlertDialog;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.couplecredit.R;
import com.example.couplecredit.api.ApiError;
import com.example.couplecredit.api.FoodVisionModels;
import com.example.couplecredit.api.NutritionAdminApi;
import com.example.couplecredit.utils.DialogHelper;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

import java.util.Objects;

import java.util.ArrayList;
import java.util.List;

/**
 * 营养库审核：AI 识别时库里没有、自动入库（verified=0）的食物在这里人工确认。
 *
 * <p>为什么值得单独做一个页面：这张表是全局共享的，一条估算错误的热量一旦被置成
 * 已校对，所有人的热量统计都会跟着错，所以必须有人能改、能拒。
 *
 * <p>权限由服务端收口（ADMIN_USER_IDS 白名单），这里不做本地判断——本地判断只是 UI 假象。
 * 403/503 分别对应「账号不在白名单」和「服务端没配白名单」，文案要说清楚，否则用户只会看到
 * 一句「请求失败」。
 */
public class NutritionReviewActivity extends AppCompatActivity {

    private RecyclerView rvPending;
    private TextView tvEmpty;
    private ProgressBar progress;
    private View skeletonView;
    private PendingAdapter adapter;
    private final List<FoodVisionModels.NutritionPendingItem> items = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_nutrition_review);
        SystemBarUtils.apply(this, findViewById(R.id.nutrition_review_root), true);

        rvPending = findViewById(R.id.rv_nutrition_pending);
        tvEmpty = findViewById(R.id.tv_nutrition_review_empty);
        progress = findViewById(R.id.progress_nutrition_review);
        skeletonView = findViewById(R.id.skeleton_nutrition_review);

        rvPending.setLayoutManager(new LinearLayoutManager(this));
        adapter = new PendingAdapter();
        rvPending.setAdapter(adapter);

        View btnBack = findViewById(R.id.btn_nutrition_review_back);
        View btnRefresh = findViewById(R.id.btn_nutrition_review_refresh);
        LiquidWaterRippleDrawable.attachTapRipple(btnBack, 19f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnRefresh, 999f, 0xFF07C160);
        btnBack.setOnClickListener(v -> finish());
        btnRefresh.setOnClickListener(v -> loadPending());
        loadPending();
    }

    private void loadPending() {
        if (skeletonView != null && items.isEmpty()) {
            skeletonView.setVisibility(View.VISIBLE);
            progress.setVisibility(View.GONE);
        } else {
            progress.setVisibility(View.VISIBLE);
        }
        tvEmpty.setVisibility(View.GONE);
        NutritionAdminApi.pending(this, new NutritionAdminApi.PendingCallback() {
            @Override
            public void onSuccess(List<FoodVisionModels.NutritionPendingItem> result) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    if (skeletonView != null) skeletonView.setVisibility(View.GONE);
                    submitItems(result);
                    updateEmpty("没有待审核的食物");
                });
            }

            @Override
            public void onError(ApiError error) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    if (skeletonView != null) skeletonView.setVisibility(View.GONE);
                    submitItems(null);
                    updateEmpty(permissionMessage(error));
                });
            }
        });
    }

    private void submitItems(List<FoodVisionModels.NutritionPendingItem> nextList) {
        List<FoodVisionModels.NutritionPendingItem> oldList = new ArrayList<>(items);
        List<FoodVisionModels.NutritionPendingItem> updated = nextList != null ? new ArrayList<>(nextList) : new ArrayList<>();
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return oldList.size(); }
            @Override public int getNewListSize() { return updated.size(); }
            @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                return Objects.equals(oldList.get(oldPos).id, updated.get(newPos).id);
            }
            @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                FoodVisionModels.NutritionPendingItem a = oldList.get(oldPos);
                FoodVisionModels.NutritionPendingItem b = updated.get(newPos);
                return Objects.equals(a.name, b.name)
                        && Objects.equals(a.caloriesPer100g, b.caloriesPer100g)
                        && Objects.equals(a.proteinPer100g, b.proteinPer100g)
                        && Objects.equals(a.fatPer100g, b.fatPer100g)
                        && Objects.equals(a.carbPer100g, b.carbPer100g);
            }
        });
        items.clear();
        items.addAll(updated);
        diff.dispatchUpdatesTo(adapter);
    }

    /** 把权限类错误翻译成能指导下一步的文案，而不是「请求失败」 */
    private String permissionMessage(ApiError error) {
        if (error == null) return "加载失败，请重试";
        if (error.hasCode("FORBIDDEN")) return "当前账号没有审核权限\n需在服务端 ADMIN_USER_IDS 里加上你的用户 ID";
        if (error.hasCode("ADMIN_NOT_CONFIGURED")) return "服务端未配置 ADMIN_USER_IDS，审核功能未开放";
        if (error.isUnauthorized()) return "登录已过期，请重新登录";
        return error.legacyMessage();
    }

    private void updateEmpty(String text) {
        boolean empty = items.isEmpty();
        tvEmpty.setText(text);
        tvEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        rvPending.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void approve(FoodVisionModels.NutritionPendingItem item) {
        if (item.caloriesPer100g == null || item.caloriesPer100g <= 0) {
            // 没有热量就「通过」会把一条空数据转正，比不审核更糟
            Toast.makeText(this, "这条没有热量数据，请点「改一下」补上", Toast.LENGTH_SHORT).show();
            return;
        }
        NutritionAdminApi.verify(this, item.id, item.name, item.caloriesPer100g,
                item.proteinPer100g, item.fatPer100g, item.carbPer100g,
                new NutritionAdminApi.VerifyCallback() {
                    @Override
                    public void onSuccess() {
                        runOnUiThread(() -> {
                            Toast.makeText(NutritionReviewActivity.this, "已通过：" + item.name,
                                    Toast.LENGTH_SHORT).show();
                            removeItem(item);
                        });
                    }

                    @Override
                    public void onError(ApiError error) {
                        runOnUiThread(() -> Toast.makeText(NutritionReviewActivity.this,
                                permissionMessage(error), Toast.LENGTH_SHORT).show());
                    }
                });
    }

    private void showEditDialog(FoodVisionModels.NutritionPendingItem item) {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_nutrition_verify, null);
        AlertDialog dialog = new AlertDialog.Builder(this, R.style.CustomDialogStyle).setView(view).create();
        EditText etName = view.findViewById(R.id.et_verify_name);
        EditText etKcal = view.findViewById(R.id.et_verify_kcal);
        EditText etProtein = view.findViewById(R.id.et_verify_protein);
        EditText etFat = view.findViewById(R.id.et_verify_fat);
        EditText etCarb = view.findViewById(R.id.et_verify_carb);

        etName.setText(item.name);
        fillIfPresent(etKcal, item.caloriesPer100g);
        fillIfPresent(etProtein, item.proteinPer100g);
        fillIfPresent(etFat, item.fatPer100g);
        fillIfPresent(etCarb, item.carbPer100g);

        view.findViewById(R.id.btn_verify_cancel).setOnClickListener(v -> dialog.dismiss());
        view.findViewById(R.id.btn_verify_save).setOnClickListener(v -> {
            String name = etName.getText().toString().trim();
            if (TextUtils.isEmpty(name)) {
                Toast.makeText(this, "名称不能为空", Toast.LENGTH_SHORT).show();
                return;
            }
            Double kcal = parseOptional(etKcal.getText().toString());
            if (kcal == null || kcal <= 0) {
                Toast.makeText(this, "请填写每 100g 的热量", Toast.LENGTH_SHORT).show();
                return;
            }
            NutritionAdminApi.verify(this, item.id, name, kcal,
                    parseOptional(etProtein.getText().toString()),
                    parseOptional(etFat.getText().toString()),
                    parseOptional(etCarb.getText().toString()),
                    new NutritionAdminApi.VerifyCallback() {
                        @Override
                        public void onSuccess() {
                            runOnUiThread(() -> {
                                dialog.dismiss();
                                Toast.makeText(NutritionReviewActivity.this, "已入库：" + name,
                                        Toast.LENGTH_SHORT).show();
                                removeItem(item);
                            });
                        }

                        @Override
                        public void onError(ApiError error) {
                            runOnUiThread(() -> Toast.makeText(NutritionReviewActivity.this,
                                    permissionMessage(error), Toast.LENGTH_SHORT).show());
                        }
                    });
        });
        DialogHelper.showWide(dialog, this);
    }

    private void removeItem(FoodVisionModels.NutritionPendingItem item) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id != null && items.get(i).id.equals(item.id)) {
                items.remove(i);
                adapter.notifyItemRemoved(i);
                break;
            }
        }
        updateEmpty("没有待审核的食物");
    }

    private static void fillIfPresent(EditText field, Double value) {
        if (value == null) return;
        field.setText(FoodVisionModels.formatNumber(value));
    }

    /** 留空 = 不修改（服务端 COALESCE 保留原值），返回 null */
    private static Double parseOptional(String raw) {
        if (TextUtils.isEmpty(raw) || raw.trim().isEmpty()) return null;
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private class PendingAdapter extends RecyclerView.Adapter<PendingAdapter.Holder> {
        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_nutrition_pending, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            FoodVisionModels.NutritionPendingItem item = items.get(position);
            holder.tvName.setText(item.name);
            holder.tvDate.setText(shortDate(item.createdAt));
            holder.tvKcal.setText(item.caloriesPer100g == null
                    ? "热量数据缺失，需要手填"
                    : "每 100g · " + FoodVisionModels.formatNumber(item.caloriesPer100g) + " kcal");
            holder.tvMacros.setText(macroLine(item));
            holder.btnApprove.setOnClickListener(v -> approve(item));
            holder.btnEdit.setOnClickListener(v -> showEditDialog(item));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        class Holder extends RecyclerView.ViewHolder {
            final TextView tvName;
            final TextView tvDate;
            final TextView tvKcal;
            final TextView tvMacros;
            final TextView btnApprove;
            final TextView btnEdit;

            Holder(View itemView) {
                super(itemView);
                tvName = itemView.findViewById(R.id.tv_pending_name);
                tvDate = itemView.findViewById(R.id.tv_pending_date);
                tvKcal = itemView.findViewById(R.id.tv_pending_kcal);
                tvMacros = itemView.findViewById(R.id.tv_pending_macros);
                btnApprove = itemView.findViewById(R.id.btn_pending_approve);
                btnEdit = itemView.findViewById(R.id.btn_pending_edit);
                LiquidWaterRippleDrawable.attachTapRipple(btnApprove, 999f, 0xFFFFFFFF);
                LiquidWaterRippleDrawable.attachTapRipple(btnEdit, 999f, 0xFF07C160);
            }
        }
    }

    /** 服务端 createdAt 是 ISO 字符串；只在列表里看个日期，容错优先 */
    private static String shortDate(String createdAt) {
        if (TextUtils.isEmpty(createdAt) || createdAt.length() < 10) return "";
        return createdAt.substring(5, 10).replace('-', '/');
    }

    private static String macroLine(FoodVisionModels.NutritionPendingItem item) {
        StringBuilder builder = new StringBuilder();
        appendMacro(builder, "蛋白", item.proteinPer100g);
        appendMacro(builder, "脂肪", item.fatPer100g);
        appendMacro(builder, "碳水", item.carbPer100g);
        return builder.length() == 0 ? "宏量未提供" : builder.toString();
    }

    private static void appendMacro(StringBuilder builder, String label, Double value) {
        if (value == null) return;
        if (builder.length() > 0) builder.append("  ");
        builder.append(label).append(' ').append(FoodVisionModels.formatNumber(value)).append('g');
    }
}
