package com.example.couplecredit.activity;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.View;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.bumptech.glide.Glide;
import com.example.couplecredit.R;
import com.example.couplecredit.adapter.BackgroundImageAdapter;
import com.example.couplecredit.utils.BackgroundUpdateManager;
import com.example.couplecredit.utils.CustomToast;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

import java.util.ArrayList;
import java.util.List;

/**
 * 聊天背景设置Activity（Silk & Ceramic 实时预览 + 柔和色板 + 精选壁纸 + 本机相册）
 */
public class ChatBackgroundActivity extends AppCompatActivity {

    private static final int REQUEST_GALLERY = 1001;
    private static final int REQUEST_PERMISSION = 1002;
    private static final int RIPPLE_EMERALD = 0xFF07C160;

    private LinearLayout llSelectFromGallery;
    private GridView gvBackgroundImages;
    private ImageView ivPreviewBg;
    private View viewPreviewTint;
    private TextView tvPreviewBadge;
    private BackgroundImageAdapter adapter;
    private List<Integer> backgroundImages;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_chat_background);
        SystemBarUtils.apply(this, findViewById(R.id.main), true);

        initViews();
        initData();
        setupListeners();
        refreshCurrentPreview();
    }

    private void initViews() {
        llSelectFromGallery = findViewById(R.id.ll_select_from_gallery);
        gvBackgroundImages = findViewById(R.id.gv_background_images);
        ivPreviewBg = findViewById(R.id.iv_preview_bg);
        viewPreviewTint = findViewById(R.id.view_preview_tint);
        tvPreviewBadge = findViewById(R.id.tv_preview_badge);

        View ivBack = findViewById(R.id.iv_back);
        ivBack.setOnClickListener(v -> finish());
        LiquidWaterRippleDrawable.attachTapRipple(ivBack, 999f, RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(llSelectFromGallery, 20f, RIPPLE_EMERALD);
    }

    private void initData() {
        backgroundImages = new ArrayList<>();
        backgroundImages.add(R.drawable.circle_bg_pink);
        backgroundImages.add(R.drawable.circle_bg_blue);
        backgroundImages.add(R.drawable.circle_bg_green);
        backgroundImages.add(R.drawable.circle_bg_purple);
        backgroundImages.add(R.drawable.circle_bg_orange);
        backgroundImages.add(R.drawable.circle_bg_teal);
        backgroundImages.add(R.drawable.img_chat_background1);
        backgroundImages.add(R.drawable.img_chat_background2);
        backgroundImages.add(R.drawable.img_chat_background3);
        backgroundImages.add(R.drawable.img_chat_background4);
        backgroundImages.add(R.drawable.img_chat_background5);

        adapter = new BackgroundImageAdapter(this, backgroundImages);
        gvBackgroundImages.setAdapter(adapter);
    }

    private void setupListeners() {
        llSelectFromGallery.setOnClickListener(v -> {
            if (checkPermission()) {
                openGallery();
            } else {
                requestPermission();
            }
        });

        gvBackgroundImages.setOnItemClickListener((parent, view, position, id) -> {
            try {
                if (position < 0 || position >= backgroundImages.size()) {
                    CustomToast.show(this, "选择的背景无效", Toast.LENGTH_SHORT);
                    return;
                }
                int selectedBackground = backgroundImages.get(position);
                saveChatBackground(selectedBackground);
                BackgroundUpdateManager.notifyBackgroundUpdated(this, selectedBackground);
                refreshCurrentPreview();
                CustomToast.show(this, "背景设置成功", Toast.LENGTH_SHORT);
            } catch (Exception e) {
                android.util.Log.e("ChatBackground", "Error setting background", e);
                CustomToast.show(this, "设置背景失败: " + e.getMessage(), Toast.LENGTH_LONG);
            }
        });
    }

    private void refreshCurrentPreview() {
        SharedPreferences prefs = getSharedPreferences("chat_settings", MODE_PRIVATE);
        String customUri = prefs.getString("chat_background_uri", null);
        if (customUri != null && !customUri.isEmpty()) {
            adapter.setSelectedResId(-1);
            viewPreviewTint.setVisibility(View.GONE);
            ivPreviewBg.setVisibility(View.VISIBLE);
            tvPreviewBadge.setText("当前预览 · 相册自定义");
            Glide.with(this)
                    .load(Uri.parse(customUri))
                    .centerCrop()
                    .into(ivPreviewBg);
            return;
        }

        int savedResId = prefs.getInt("chat_background", -1);
        adapter.setSelectedResId(savedResId);
        if (savedResId != -1) {
            BackgroundImageAdapter.SwatchMeta swatch = BackgroundImageAdapter.swatchFor(savedResId);
            if (swatch != null) {
                ivPreviewBg.setVisibility(View.GONE);
                viewPreviewTint.setVisibility(View.VISIBLE);
                viewPreviewTint.setBackgroundColor(swatch.surfaceColor);
                tvPreviewBadge.setText("当前预览 · " + swatch.label);
            } else {
                viewPreviewTint.setVisibility(View.GONE);
                ivPreviewBg.setVisibility(View.VISIBLE);
                ivPreviewBg.setImageResource(savedResId);
                tvPreviewBadge.setText("当前预览 · 精选壁纸");
            }
            return;
        }

        ivPreviewBg.setVisibility(View.GONE);
        viewPreviewTint.setVisibility(View.VISIBLE);
        viewPreviewTint.setBackgroundColor(0xFFF5F4EF);
        tvPreviewBadge.setText("当前预览 · 默认暖瓷");
    }

    private boolean checkPermission() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES)
                    == PackageManager.PERMISSION_GRANTED;
        } else {
            return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
        }
    }

    private void requestPermission() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.READ_MEDIA_IMAGES},
                    REQUEST_PERMISSION);
        } else {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.READ_EXTERNAL_STORAGE},
                    REQUEST_PERMISSION);
        }
    }

    private void openGallery() {
        Intent intent = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        startActivityForResult(intent, REQUEST_GALLERY);
    }

    private void saveChatBackground(int backgroundResId) {
        SharedPreferences prefs = getSharedPreferences("chat_settings", MODE_PRIVATE);
        prefs.edit()
                .putInt("chat_background", backgroundResId)
                .remove("chat_background_uri")
                .apply();
    }

    private void saveChatBackground(String backgroundUri) {
        SharedPreferences prefs = getSharedPreferences("chat_settings", MODE_PRIVATE);
        prefs.edit()
                .putString("chat_background_uri", backgroundUri)
                .remove("chat_background")
                .apply();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_GALLERY && resultCode == RESULT_OK && data != null) {
            Uri selectedImageUri = data.getData();
            if (selectedImageUri != null) {
                saveChatBackground(selectedImageUri.toString());
                BackgroundUpdateManager.notifyBackgroundUpdated(this, selectedImageUri.toString());
                refreshCurrentPreview();
                CustomToast.show(this, "背景设置成功", Toast.LENGTH_SHORT);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                openGallery();
            } else {
                CustomToast.show(this, "需要存储权限才能选择图片", Toast.LENGTH_SHORT);
            }
        }
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
