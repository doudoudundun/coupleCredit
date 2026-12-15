package com.example.couplecredit.activity;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.example.couplecredit.R;
import com.example.couplecredit.api.ApiError;
import com.example.couplecredit.api.DiaryApiClient;
import com.example.couplecredit.api.DiaryModels;
import com.example.couplecredit.diary.DiaryImageLoader;
import com.example.couplecredit.diary.DiaryQueryGate;
import com.example.couplecredit.utils.SystemBarUtils;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

public class DiaryAlbumActivity extends AppCompatActivity {
    private TextView tvMonth;
    private TextView tvState;
    private LinearLayout albumContainer;
    private int year;
    private int month;
    private boolean loading;
    private final DiaryQueryGate queryGate = new DiaryQueryGate();
    private boolean incomplete;
    private int snapshotRetries;
    private final List<DiaryModels.Post> posts = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_diary_album);
        SystemBarUtils.apply(this, findViewById(R.id.diary_root), true);
        tvMonth = findViewById(R.id.tv_month);
        tvState = findViewById(R.id.tv_state);
        albumContainer = findViewById(R.id.album_container);
        Calendar now = Calendar.getInstance();
        year = now.get(Calendar.YEAR);
        month = now.get(Calendar.MONTH) + 1;
        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_prev_month).setOnClickListener(v -> shiftMonth(-1));
        findViewById(R.id.btn_next_month).setOnClickListener(v -> shiftMonth(1));
        findViewById(R.id.btn_export).setOnClickListener(v -> openExport());
        updateMonth();
        loadMonth();
    }

    private void shiftMonth(int delta) {
        month += delta;
        if (month > 12) { month = 1; year++; }
        else if (month < 1) { month = 12; year--; }
        updateMonth();
        loadMonth();
    }

    private void updateMonth() {
        tvMonth.setText(year + "年" + month + "月");
    }

    private String monthQuery() {
        return year + "-" + (month < 10 ? "0" + month : String.valueOf(month));
    }

    private void loadMonth() {
        final DiaryQueryGate.Query query = queryGate.begin(monthQuery(), "all");
        loading = true;
        incomplete = false;
        snapshotRetries = 0;
        posts.clear();
        albumContainer.removeAllViews();
        tvState.setVisibility(View.VISIBLE);
        tvState.setText("正在装订这个月的小记…");
        loadPage("", query);
    }

    private boolean isCurrentLoad(DiaryQueryGate.Query query) {
        return queryGate.isCurrent(query) && !isFinishing() && !isDestroyed();
    }

    private void loadPage(String cursor, DiaryQueryGate.Query query) {
        DiaryApiClient.list(this, query.month, query.authorScope, cursor,
                new DiaryModels.Callback<DiaryModels.Page<DiaryModels.Post>>() {
                    @Override
                    public void onSuccess(DiaryModels.Page<DiaryModels.Post> page) {
                        if (!isCurrentLoad(query)) return;
                        posts.addAll(page.items);
                        if (posts.size() > 2000) {
                            incomplete = true;
                            finishLoading();
                            return;
                        }
                        if (page.hasMore && !page.nextCursor.isEmpty() && !page.nextCursor.equals(cursor)) {
                            loadPage(page.nextCursor, query);
                        } else {
                            if (page.hasMore) incomplete = true;
                            finishLoading();
                        }
                    }

                    @Override
                    public void onError(ApiError error) {
                        if (!isCurrentLoad(query)) return;
                        if (error.hasCode("SNAPSHOT_CHANGED" ) && snapshotRetries < 3) {
                            snapshotRetries++;
                            posts.clear();
                            loadPage("", query);
                        } else {
                            loading = false;
                            tvState.setVisibility(View.VISIBLE);
                            tvState.setText(error.legacyMessage());
                        }
                    }
                });
    }

    private void finishLoading() {
        loading = false;
        posts.sort((a, b) -> {
            int date = a.occurredOn.compareTo(b.occurredOn);
            if (date != 0) return date;
            int created = a.createdAt.compareTo(b.createdAt);
            return created != 0 ? created : a.id.compareTo(b.id);
        });
        renderAlbum();
    }

    private void renderAlbum() {
        albumContainer.removeAllViews();
        if (posts.isEmpty()) {
            tvState.setVisibility(View.VISIBLE);
            tvState.setText("这个月还没有小记");
            return;
        }
        if (incomplete) {
            tvState.setVisibility(View.VISIBLE);
            tvState.setText("内容较多，当前展示不完整，暂不能导出完整长图");
        } else {
            tvState.setVisibility(View.GONE);
        }
        LayoutInflater inflater = LayoutInflater.from(this);
        String currentDate = "";
        for (DiaryModels.Post post : posts) {
            if (!post.occurredOn.equals(currentDate)) {
                currentDate = post.occurredOn;
                TextView header = new TextView(this);
                header.setText(currentDate + " · 小记");
                header.setTextColor(getColor(R.color.text_title));
                header.setTextSize(16f);
                header.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                header.setPadding(0, dp(12), 0, dp(8));
                albumContainer.addView(header);
            }
            View card = inflater.inflate(R.layout.item_diary_post, albumContainer, false);
            ((TextView) card.findViewById(R.id.tv_author)).setText(post.author.nickname);
            ((TextView) card.findViewById(R.id.tv_time)).setText(displayTime(post.createdAt));
            TextView mood = card.findViewById(R.id.tv_mood);
            if (!post.moodCode.isEmpty() || !post.moodText.isEmpty()) {
                mood.setVisibility(View.VISIBLE);
                mood.setText(post.moodText.isEmpty() ? moodLabel(post.moodCode) : post.moodText);
            }
            String body = post.body;
            int count = body.codePointCount(0, body.length());
            if (count > 200) body = body.substring(0, body.offsetByCodePoints(0, 200)) + "…";
            ((TextView) card.findViewById(R.id.tv_body)).setText(body);
            card.findViewById(R.id.tv_last_comment).setVisibility(View.GONE);
            card.findViewById(R.id.tv_seen).setVisibility(View.GONE);
            LinearLayout media = card.findViewById(R.id.media_container);
            media.removeAllViews();
            for (DiaryModels.Media item : post.media) {
                android.widget.ImageView image = new android.widget.ImageView(this);
                image.setContentDescription("册页照片");
                image.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                image.setBackgroundResource(R.drawable.bg_diary_card);
                image.setClipToOutline(true);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(post.media.size() == 1 ? 170 : 100));
                params.bottomMargin = dp(6);
                media.addView(image, params);
                DiaryImageLoader.load(image, item.thumbnailUrl.isEmpty() ? item.url : item.thumbnailUrl);
            }
            card.setOnClickListener(v -> {
                Intent intent = new Intent(this, DiaryDetailActivity.class);
                intent.putExtra(DiaryDetailActivity.EXTRA_DIARY_ID, post.id);
                startActivity(intent);
            });
            albumContainer.addView(card);
        }
    }

    private void openExport() {
        if (loading || posts.isEmpty()) {
            return;
        }
        if (incomplete) {
            tvState.setVisibility(View.VISIBLE);
            tvState.setText("当前月份未完整加载，不能导出完整长图");
            return;
        }
        Intent intent = new Intent(this, DiaryAlbumExportActivity.class);
        intent.putExtra(DiaryAlbumExportActivity.EXTRA_MONTH, monthQuery());
        startActivity(intent);
    }

    private String displayTime(String value) {
        return value != null && value.length() >= 16 ? value.substring(11, 16) : "";
    }

    private String moodLabel(String code) {
        switch (code) {
            case "happy": return "开心";
            case "calm": return "平静";
            case "moved": return "感动";
            case "tired": return "疲惫";
            case "sad": return "低落";
            case "complex": return "复杂";
            default: return code;
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
