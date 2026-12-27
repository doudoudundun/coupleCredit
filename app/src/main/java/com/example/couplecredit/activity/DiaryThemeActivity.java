package com.example.couplecredit.activity;

import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.couplecredit.R;
import com.example.couplecredit.diary.DiaryUiHelper;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

/**
 * v0.2 空间背景设置（空壳）：模板三选/自定义上传/柔化滑杆骨架。
 * 保存走 SpaceApiClient.saveDiaryTheme（乐观锁），后续迭代接线。
 * 暂不接入任何页面入口。
 */
public class DiaryThemeActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_diary_theme);
        SystemBarUtils.apply(this, findViewById(R.id.diary_theme_root), true);

        View btnBack = findViewById(R.id.btn_back);
        View btnUploadCustom = findViewById(R.id.btn_upload_custom_bg);
        View btnPreview = findViewById(R.id.btn_preview_theme);
        View btnSaveTheme = findViewById(R.id.btn_save_theme);

        btnBack.setOnClickListener(v -> finish());
        btnUploadCustom.setOnClickListener(v -> showWip());
        btnPreview.setOnClickListener(v -> showWip());
        btnSaveTheme.setOnClickListener(v -> showWip());

        LiquidWaterRippleDrawable.attachTapRipple(btnBack, 999f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnUploadCustom, 999f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnPreview, 999f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnSaveTheme, 999f, 0xFFFFFFFF);
    }

    private void showWip() {
        Toast.makeText(this, "v0.2 功能开发中，敬请期待", Toast.LENGTH_SHORT).show();
    }
}
