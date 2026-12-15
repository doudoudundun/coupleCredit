package com.example.couplecredit.activity;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.couplecredit.R;
import com.example.couplecredit.utils.SystemBarUtils;

/**
 * Native visual restoration of the five approved concept screens.
 * All displayed records are synthetic and confined to this preview; no business writes or formal feature route.
 */
public class DiaryConceptPreviewActivity extends AppCompatActivity {
    public static final String EXTRA_SCREEN = "diary_concept_screen";
    public static final String HOME = "home";
    public static final String EDIT = "edit";
    public static final String DETAIL = "detail";
    public static final String ALBUM = "album";
    public static final String EXPORT = "export";

    private String screen;

    public static Intent intent(Context context, String screen) {
        Intent intent = new Intent(context, DiaryConceptPreviewActivity.class);
        intent.putExtra(EXTRA_SCREEN, screen);
        return intent;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        screen = getIntent().getStringExtra(EXTRA_SCREEN);
        if (screen == null) screen = HOME;
        render(screen);
    }

    private void render(String target) {
        screen = target;
        switch (target) {
            case EDIT:
                setContentView(R.layout.activity_diary_concept_edit);
                bindEditor();
                break;
            case DETAIL:
                setContentView(R.layout.activity_diary_concept_detail);
                bindDetail();
                break;
            case ALBUM:
                setContentView(R.layout.activity_diary_concept_album);
                bindAlbum();
                break;
            case EXPORT:
                setContentView(R.layout.activity_diary_concept_export);
                bindExport();
                break;
            case HOME:
            default:
                setContentView(R.layout.activity_diary_concept_home);
                bindHome();
                break;
        }
        SystemBarUtils.apply(this, findViewById(R.id.diary_root), true);
    }

    private void bindHome() {
        findViewById(R.id.btn_album).setOnClickListener(v -> navigate(ALBUM));
        findViewById(R.id.btn_write_diary).setOnClickListener(v -> navigate(EDIT));
        findViewById(R.id.btn_all).setOnClickListener(v -> selectScope(true));
        findViewById(R.id.btn_mine).setOnClickListener(v -> selectScope(false));
    }

    private void selectScope(boolean all) {
        Button allButton = findViewById(R.id.btn_all);
        Button mineButton = findViewById(R.id.btn_mine);
        allButton.setBackground(ContextCompat.getDrawable(this,
                all ? R.drawable.bg_diary_card : R.drawable.bg_diary_soft));
        mineButton.setBackground(ContextCompat.getDrawable(this,
                all ? R.drawable.bg_diary_soft : R.drawable.bg_diary_card));
        allButton.setTextColor(ContextCompat.getColor(this,
                all ? R.color.brand_green : R.color.diary_muted));
        mineButton.setTextColor(ContextCompat.getColor(this,
                all ? R.color.diary_muted : R.color.brand_green));
    }

    private void bindEditor() {
        findViewById(R.id.btn_back).setOnClickListener(v -> navigate(HOME));
        findViewById(R.id.btn_preview_publish).setOnClickListener(v -> navigate(DETAIL));
        int[] moodIds = {R.id.btn_mood_happy, R.id.btn_mood_calm, R.id.btn_mood_moved,
                R.id.btn_mood_tired, R.id.btn_mood_sad, R.id.btn_mood_complex};
        for (int id : moodIds) {
            findViewById(id).setOnClickListener(v -> selectMood(moodIds, id));
        }
        findViewById(R.id.btn_add_photo).setOnClickListener(v ->
                previewOnly("当前为视觉预览，未选择或上传图片"));
        findViewById(R.id.btn_retry_image).setOnClickListener(v ->
                previewOnly("当前为视觉预览，未实际上传图片"));
    }

    private void selectMood(int[] ids, int selectedId) {
        for (int id : ids) {
            Button button = findViewById(id);
            button.setBackground(ContextCompat.getDrawable(this,
                    id == selectedId ? R.drawable.bg_diary_selected : R.drawable.bg_diary_card));
            button.setTextColor(id == selectedId ? Color.rgb(84, 120, 95) : Color.rgb(98, 108, 100));
        }
    }

    private void bindDetail() {
        findViewById(R.id.btn_back).setOnClickListener(v -> navigate(HOME));
        int[] reactions = {R.id.btn_reaction_heart, R.id.btn_reaction_laugh, R.id.btn_reaction_love,
                R.id.btn_reaction_sad, R.id.btn_reaction_like, R.id.btn_reaction_fire};
        for (int id : reactions) {
            findViewById(id).setOnClickListener(v -> selectReaction(reactions, id));
        }
        findViewById(R.id.btn_send_comment).setOnClickListener(v ->
                previewOnly("概念预览不会发送评论"));
        findViewById(R.id.btn_comment_image).setOnClickListener(v ->
                previewOnly("当前为视觉预览，未选择评论图片"));
    }

    private void selectReaction(int[] ids, int selectedId) {
        for (int id : ids) {
            TextView view = findViewById(id);
            view.setBackground(ContextCompat.getDrawable(this,
                    id == selectedId ? R.drawable.bg_diary_selected : R.drawable.bg_diary_card));
        }
    }

    private void bindAlbum() {
        findViewById(R.id.btn_back).setOnClickListener(v -> navigate(HOME));
        findViewById(R.id.btn_generate_export).setOnClickListener(v -> navigate(EXPORT));
        findViewById(R.id.btn_prev_month).setOnClickListener(v ->
                previewOnly("概念预览使用固定的 2026 年 10 月"));
        findViewById(R.id.btn_next_month).setOnClickListener(v ->
                previewOnly("概念预览使用固定的 2026 年 10 月"));
    }

    private void bindExport() {
        findViewById(R.id.btn_back).setOnClickListener(v -> navigate(ALBUM));
        findViewById(R.id.btn_retry_export).setOnClickListener(v ->
                previewOnly("当前为视觉预览，未执行图片下载"));
        findViewById(R.id.btn_save_export).setOnClickListener(v ->
                previewOnly("当前为视觉预览，未保存到相册"));
        findViewById(R.id.btn_share_export).setOnClickListener(v ->
                previewOnly("当前为视觉预览，未发起系统分享"));
    }

    private void navigate(String target) {
        startActivity(intent(this, target));
        finish();
    }

    private void previewOnly(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
