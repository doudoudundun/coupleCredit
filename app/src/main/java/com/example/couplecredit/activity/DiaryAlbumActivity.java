package com.example.couplecredit.activity;

import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.example.couplecredit.R;
import com.example.couplecredit.api.ApiError;
import com.example.couplecredit.api.DiaryApiClient;
import com.example.couplecredit.api.DiaryModels;
import com.example.couplecredit.diary.DiaryQueryGate;
import com.example.couplecredit.diary.DiaryUiHelper;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

public class DiaryAlbumActivity extends AppCompatActivity {
    private TextView tvMonth;
    private TextView tvAlbumStats;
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
        tvAlbumStats = findViewById(R.id.tv_album_stats);
        tvState = findViewById(R.id.tv_state);
        albumContainer = findViewById(R.id.album_container);
        Calendar now = Calendar.getInstance();
        year = now.get(Calendar.YEAR);
        month = now.get(Calendar.MONTH) + 1;

        View btnBack = findViewById(R.id.btn_back);
        View btnPrev = findViewById(R.id.btn_prev_month);
        View btnNext = findViewById(R.id.btn_next_month);
        View btnExport = findViewById(R.id.btn_export);

        btnBack.setOnClickListener(v -> finish());
        btnPrev.setOnClickListener(v -> shiftMonth(-1));
        btnNext.setOnClickListener(v -> shiftMonth(1));
        btnExport.setOnClickListener(v -> openExport());

        LiquidWaterRippleDrawable.attachTapRipple(btnBack, 999f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnPrev, 999f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnNext, 999f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnExport, 999f, 0xFFFFFFFF);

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
        tvMonth.setText(year + " 年 " + month + " 月");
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
        if (tvAlbumStats != null) tvAlbumStats.setText("装订中…");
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
                        if (error.hasCode("SNAPSHOT_CHANGED") && snapshotRetries < 3) {
                            snapshotRetries++;
                            posts.clear();
                            loadPage("", query);
                        } else {
                            loading = false;
                            if (tvAlbumStats != null) tvAlbumStats.setText("加载失败");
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
        int photoCount = 0;
        for (DiaryModels.Post post : posts) photoCount += post.media.size();
        if (tvAlbumStats != null) {
            tvAlbumStats.setText(posts.size() + " 篇小记 · " + photoCount + " 张照片");
        }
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
        long currentUserId = UserInfoManager.getCurrentUserId(this);
        String currentDate = "";

        for (DiaryModels.Post post : posts) {
            if (!post.occurredOn.equals(currentDate)) {
                currentDate = post.occurredOn;
                albumContainer.addView(buildDateChapterHeader(currentDate));
            }
            View card = inflater.inflate(R.layout.item_diary_post, albumContainer, false);
            ImageView avatar = card.findViewById(R.id.iv_avatar);
            boolean isMine = post.author.id == currentUserId;
            avatar.setImageResource(DiaryUiHelper.avatarResForAuthor(post.author.id, currentUserId));
            ((TextView) card.findViewById(R.id.tv_author)).setText(post.author.nickname);
            card.findViewById(R.id.tv_author_me_badge).setVisibility(isMine ? View.VISIBLE : View.GONE);
            ((TextView) card.findViewById(R.id.tv_time)).setText(displayTime(post.createdAt));

            TextView mood = card.findViewById(R.id.tv_mood);
            if (!post.moodCode.isEmpty() || !post.moodText.isEmpty()) {
                mood.setVisibility(View.VISIBLE);
                mood.setText(DiaryUiHelper.formatMood(post.moodCode, post.moodText));
            }
            String body = post.body;
            int count = body.codePointCount(0, body.length());
            if (count > 200) body = body.substring(0, body.offsetByCodePoints(0, 200)) + "…";
            TextView tvBody = card.findViewById(R.id.tv_body);
            tvBody.setText(body);
            tvBody.setVisibility(body.isEmpty() ? View.GONE : View.VISIBLE);
            card.findViewById(R.id.tv_last_comment).setVisibility(View.GONE);
            card.findViewById(R.id.post_meta_footer).setVisibility(View.GONE);

            LinearLayout media = card.findViewById(R.id.media_container);
            DiaryUiHelper.renderPhotoGrid(this, media, post.media, false, 186, "册页照片");

            LiquidWaterRippleDrawable.attachTapRipple(card, 20f,
                    isMine ? DiaryUiHelper.RIPPLE_EMERALD : DiaryUiHelper.RIPPLE_ROSE);
            card.setOnClickListener(v -> {
                Intent intent = new Intent(this, DiaryDetailActivity.class);
                intent.putExtra(DiaryDetailActivity.EXTRA_DIARY_ID, post.id);
                startActivity(intent);
            });
            albumContainer.addView(card);
        }
    }

    private View buildDateChapterHeader(String occurredOn) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(14), dp(4), dp(8));

        View dot = new View(this);
        dot.setBackgroundResource(R.drawable.bg_diary_date_dot);
        row.addView(dot, new LinearLayout.LayoutParams(dp(8), dp(8)));

        TextView label = new TextView(this);
        label.setText(formatChapterDate(occurredOn));
        label.setTextColor(getColor(R.color.text_title));
        label.setTextSize(15f);
        label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        labelParams.setMarginStart(dp(8));
        labelParams.setMarginEnd(dp(10));
        row.addView(label, labelParams);

        View line = new View(this);
        line.setBackgroundColor(getColor(R.color.border_card));
        row.addView(line, new LinearLayout.LayoutParams(0, dp(1), 1f));
        return row;
    }

    private String formatChapterDate(String date) {
        if (date != null && date.length() >= 10) {
            return date.substring(5, 7) + "月" + date.substring(8, 10) + "日 · " + date.substring(0, 4);
        }
        return (date == null ? "" : date) + " · 小记";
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

    private int dp(int value) {
        return DiaryUiHelper.dp(this, value);
    }
}
