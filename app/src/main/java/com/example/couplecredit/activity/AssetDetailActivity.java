package com.example.couplecredit.activity;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.example.couplecredit.R;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.AssetImageDisplay;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;
import com.example.couplecredit.widget.liquid.LiquidWindowStyler;

import java.util.Locale;

public class AssetDetailActivity extends AppCompatActivity {

    private static final String PREFS_NAME = "assets_detail_cache";
    private static final String KEY_DETAIL_CACHE = "detail_cache_";
    private static final int RIPPLE_EMERALD = 0xFF07C160;
    private static final int RIPPLE_CORAL = 0xFFC94A3F;

    private int assetId;
    private int currentUserId;
    private AuthApiModels.AssetItemData currentAsset;
    private boolean loaded;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_asset_detail);
        SystemBarUtils.apply(this, findViewById(R.id.asset_detail_root), true);

        assetId = getIntent().getIntExtra("assetId", -1);
        currentUserId = UserInfoManager.getCurrentUserId(this);

        if (assetId == -1 || currentUserId == -1) {
            Toast.makeText(this, "参数错误", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        initViews();
        loadFromCache();
        loadAssetDetail();
    }

    private void initViews() {
        View btnBack = findViewById(R.id.iv_back);
        btnBack.setOnClickListener(v -> finish());
        LiquidWaterRippleDrawable.attachTapRipple(btnBack, 999f, RIPPLE_EMERALD);

        View btnDelete = findViewById(R.id.iv_delete);
        btnDelete.setOnClickListener(v -> confirmDelete());
        LiquidWaterRippleDrawable.attachTapRipple(btnDelete, 999f, RIPPLE_CORAL);

        View btnEdit = findViewById(R.id.btn_edit);
        btnEdit.setOnClickListener(v -> {
            Intent intent = new Intent(this, EditAssetActivity.class);
            intent.putExtra("assetId", assetId);
            startActivity(intent);
        });
        LiquidWaterRippleDrawable.attachTapRipple(btnEdit, 999f, RIPPLE_EMERALD);

        View btnStatus = findViewById(R.id.btn_status);
        btnStatus.setOnClickListener(v -> showStatusPicker());
        LiquidWaterRippleDrawable.attachTapRipple(btnStatus, 999f, 0xFFFFFFFF);
    }

    private void loadFromCache() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String cached = prefs.getString(KEY_DETAIL_CACHE + assetId, null);
        if (cached != null) {
            try {
                AuthApiModels.AssetItemData asset = AuthApiClient.GSON.fromJson(cached, AuthApiModels.AssetItemData.class);
                if (asset != null) {
                    currentAsset = asset;
                    runOnUiThread(this::displayAssetDetails);
                }
            } catch (Exception ignored) {}
        }
    }

    private void saveToCache() {
        if (currentAsset == null) return;
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        prefs.edit().putString(KEY_DETAIL_CACHE + assetId, AuthApiClient.GSON.toJson(currentAsset)).apply();
    }

    private void loadAssetDetail() {
        AuthApiClient.getAssetById(this, assetId, currentUserId, new AuthApiClient.AssetDetailCallback() {
            @Override
            public void onSuccess(AuthApiModels.AssetItemData asset) {
                runOnUiThread(() -> {
                    currentAsset = asset;
                    saveToCache();
                    displayAssetDetails();
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    if (currentAsset == null) {
                        Toast.makeText(AssetDetailActivity.this, "加载失败: " + message, Toast.LENGTH_SHORT).show();
                        finish();
                    }
                });
            }
        });

        AuthApiClient.getAssetStats(this, currentUserId, new AuthApiClient.AssetStatsCallback() {
            @Override
            public void onSuccess(AuthApiModels.AssetStatsResponse response) {
                runOnUiThread(() -> {
                    if (response.data != null) {
                        ((TextView) findViewById(R.id.tv_total_assets))
                                .setText(String.format(Locale.CHINA, "¥%.0f", response.data.totalValue));
                    }
                });
            }

            @Override
            public void onError(String message) {
            }
        });
    }

    private void displayAssetDetails() {
        if (currentAsset == null) return;

        ImageView ivImage = findViewById(R.id.iv_asset_image);
        String baseUrl = ApiConfigManager.getBaseUrl(this);
        AssetImageDisplay.load(ivImage, baseUrl, currentAsset.imageUrl,
                800, 1600, false, R.drawable.ic_asset_placeholder);

        ((TextView) findViewById(R.id.tv_hold_days)).setText(String.valueOf(currentAsset.holdDays));
        ((TextView) findViewById(R.id.tv_daily_cost)).setText(String.format(Locale.CHINA, "¥%.1f", currentAsset.dailyCost));

        ((TextView) findViewById(R.id.tv_asset_name)).setText(currentAsset.name);
        ((TextView) findViewById(R.id.tv_asset_category)).setText(
                currentAsset.category != null && !currentAsset.category.isEmpty() ? currentAsset.category : "未分类");
        ((TextView) findViewById(R.id.tv_purchase_price)).setText(currentAsset.purchasePrice != null ?
                String.format(Locale.CHINA, "¥%.2f", currentAsset.purchasePrice) : "未设置");
        ((TextView) findViewById(R.id.tv_purchase_date)).setText(
                currentAsset.purchaseDate != null && !currentAsset.purchaseDate.isEmpty() ? currentAsset.purchaseDate : "未设置");
        ((TextView) findViewById(R.id.tv_current_value)).setText(currentAsset.currentValue != null ?
                String.format(Locale.CHINA, "¥%.2f", currentAsset.currentValue) : "未设置");

        View noteSection = findViewById(R.id.ll_note_section);
        TextView tvNote = findViewById(R.id.tv_note);
        if (currentAsset.note != null && !currentAsset.note.trim().isEmpty()) {
            tvNote.setText(currentAsset.note);
            noteSection.setVisibility(View.VISIBLE);
        } else {
            noteSection.setVisibility(View.GONE);
        }

        updateStatusDisplay();
    }

    private void updateStatusDisplay() {
        if (currentAsset == null) return;

        TextView badge = findViewById(R.id.tv_status_badge);
        Button btnStatus = findViewById(R.id.btn_status);
        String status = currentAsset.status != null ? currentAsset.status : "active";
        switch (status) {
            case "idle":
                badge.setText("闲置");
                badge.setTextColor(0xFFB26A00);
                badge.setBackgroundResource(R.drawable.bg_asset_badge_idle);
                btnStatus.setText("变更状态（闲置）");
                break;
            case "disposed":
                badge.setText("已处置");
                badge.setTextColor(0xFF6B726D);
                badge.setBackgroundResource(R.drawable.bg_asset_badge_disposed);
                btnStatus.setText("变更状态（已处置）");
                break;
            default:
                badge.setText("在用");
                badge.setTextColor(0xFF067A43);
                badge.setBackgroundResource(R.drawable.bg_asset_badge_active);
                btnStatus.setText("变更状态（在用）");
                break;
        }
    }

    private void showStatusPicker() {
        if (currentAsset == null) return;
        final String[] labels = {"在用（计入在用统计）", "闲置（暂时收起）", "已处置（不再计入在用统计）"};
        final String[] values = {"active", "idle", "disposed"};

        AlertDialog dialog = new AlertDialog.Builder(this, R.style.CustomDialogStyle)
                .setTitle("变更资产状态")
                .setItems(labels, (d, which) -> {
                    String next = values[which];
                    if (next.equals(currentAsset.status)) {
                        return;
                    }
                    applyStatusChange(next);
                })
                .setNegativeButton("取消", null)
                .create();
        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog, RIPPLE_EMERALD);
    }

    private void applyStatusChange(String newStatus) {
        AuthApiClient.updateAssetStatus(this, assetId, currentUserId, newStatus,
                new AuthApiClient.SimpleCallback() {
                    @Override
                    public void onSuccess() {
                        runOnUiThread(() -> {
                            currentAsset.status = newStatus;
                            saveToCache();
                            updateStatusDisplay();
                            Toast.makeText(AssetDetailActivity.this, "状态更新成功", Toast.LENGTH_SHORT).show();
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() ->
                                Toast.makeText(AssetDetailActivity.this, "更新失败: " + message, Toast.LENGTH_SHORT).show()
                        );
                    }
                });
    }

    private void confirmDelete() {
        View view = getLayoutInflater().inflate(R.layout.dialog_confirm_delete, null);
        ((TextView) view.findViewById(R.id.tv_confirm_title)).setText("删除资产");
        ((TextView) view.findViewById(R.id.tv_confirm_message)).setText("确定要删除这个资产吗？删除后无法恢复。");

        AlertDialog dialog = new AlertDialog.Builder(this, R.style.CustomDialogStyle)
                .setView(view)
                .create();
        view.findViewById(R.id.btn_confirm_cancel).setOnClickListener(v -> dialog.dismiss());
        view.findViewById(R.id.btn_confirm_delete).setOnClickListener(v -> {
            dialog.dismiss();
            deleteAsset();
        });
        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog, RIPPLE_CORAL);
    }

    private void deleteAsset() {
        AuthApiClient.deleteAsset(this, assetId, currentUserId, new AuthApiClient.SimpleCallback() {
            @Override
            public void onSuccess() {
                runOnUiThread(() -> {
                    SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
                    prefs.edit().remove(KEY_DETAIL_CACHE + assetId).apply();
                    Toast.makeText(AssetDetailActivity.this, "删除成功", Toast.LENGTH_SHORT).show();
                    finish();
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() ->
                        Toast.makeText(AssetDetailActivity.this, "删除失败: " + message, Toast.LENGTH_SHORT).show()
                );
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        SystemBarUtils.refreshInsets(findViewById(R.id.asset_detail_root));
        if (loaded) loadAssetDetail();
        loaded = true;
    }
}
