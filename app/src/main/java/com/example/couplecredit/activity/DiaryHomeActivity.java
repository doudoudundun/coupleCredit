package com.example.couplecredit.activity;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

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

public class DiaryHomeActivity extends AppCompatActivity {
    private SwipeRefreshLayout swipeRefresh;
    private TextView tvMonth;
    private TextView tvMonthSummary;
    private TextView tvState;
    private TextView btnLoadMore;
    private TextView btnAll;
    private TextView btnMine;
    private LinearLayout timelineContainer;
    private DiaryModels.DiaryContext diaryContext;
    private final List<DiaryModels.Post> posts = new ArrayList<>();
    private String nextCursor = "";
    private boolean hasMore;
    private boolean loading;
    private final DiaryQueryGate queryGate = new DiaryQueryGate();
    private String authorScope = "all";
    private int year;
    private int month;
    private boolean loadedOnce;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_diary_home);
        SystemBarUtils.apply(this, findViewById(R.id.diary_root), true);
        swipeRefresh = findViewById(R.id.swipe_refresh);
        swipeRefresh.setColorSchemeColors(getColor(R.color.brand_green));
        tvMonth = findViewById(R.id.tv_month);
        tvMonthSummary = findViewById(R.id.tv_month_summary);
        tvState = findViewById(R.id.tv_state);
        btnLoadMore = findViewById(R.id.btn_load_more);
        btnAll = findViewById(R.id.btn_all);
        btnMine = findViewById(R.id.btn_mine);
        timelineContainer = findViewById(R.id.timeline_container);

        Calendar now = Calendar.getInstance();
        year = now.get(Calendar.YEAR);
        month = now.get(Calendar.MONTH) + 1;

        View btnBack = findViewById(R.id.btn_back);
        View btnAlbum = findViewById(R.id.btn_album);
        View btnWrite = findViewById(R.id.btn_write_diary);
        View btnPrevMonth = findViewById(R.id.btn_prev_month);
        View btnNextMonth = findViewById(R.id.btn_next_month);

        btnBack.setOnClickListener(v -> finish());
        btnAlbum.setOnClickListener(v ->
                startActivity(new Intent(this, DiaryAlbumActivity.class)));
        btnWrite.setOnClickListener(v -> openEditor());
        btnPrevMonth.setOnClickListener(v -> shiftMonth(-1));
        btnNextMonth.setOnClickListener(v -> shiftMonth(1));
        btnAll.setOnClickListener(v -> setScope("all"));
        btnMine.setOnClickListener(v -> setScope("mine"));
        btnLoadMore.setOnClickListener(v -> loadPage(false));
        swipeRefresh.setOnRefreshListener(this::loadContextAndRefresh);

        LiquidWaterRippleDrawable.attachTapRipple(btnBack, 999f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnAlbum, 999f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnWrite, 999f, 0xFFFFFFFF);
        LiquidWaterRippleDrawable.attachTapRipple(btnPrevMonth, 999f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnNextMonth, 999f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnAll, 11f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnMine, 11f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnLoadMore, 999f, DiaryUiHelper.RIPPLE_EMERALD);

        updateScopeVisuals();
        updateMonth();
        loadContextAndRefresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (loadedOnce) loadContextAndRefresh();
        SystemBarUtils.refreshInsets(findViewById(R.id.diary_root));
    }

    private void openEditor() {
        if (diaryContext == null) {
            Toast.makeText(this, "绑定伴侣后才能发布共同小记", Toast.LENGTH_SHORT).show();
            return;
        }
        startActivity(new Intent(this, DiaryEditActivity.class));
    }

    private void setScope(String scope) {
        if (authorScope.equals(scope)) return;
        authorScope = scope;
        updateScopeVisuals();
        loadPage(true);
    }

    private void updateScopeVisuals() {
        boolean isAll = "all".equals(authorScope);
        btnAll.setSelected(isAll);
        btnMine.setSelected(!isAll);
        btnAll.setBackgroundResource(isAll ? R.drawable.bg_ceramic_segment_active : android.R.color.transparent);
        btnMine.setBackgroundResource(!isAll ? R.drawable.bg_ceramic_segment_active : android.R.color.transparent);
        btnAll.setTextColor(getColor(isAll ? R.color.brand_green_deep : R.color.text_muted));
        btnMine.setTextColor(getColor(!isAll ? R.color.brand_green_deep : R.color.text_muted));
        btnAll.setTypeface(Typeface.DEFAULT, isAll ? Typeface.BOLD : Typeface.NORMAL);
        btnMine.setTypeface(Typeface.DEFAULT, !isAll ? Typeface.BOLD : Typeface.NORMAL);
    }

    private void shiftMonth(int delta) {
        month += delta;
        if (month > 12) {
            month = 1;
            year++;
        } else if (month < 1) {
            month = 12;
            year--;
        }
        updateMonth();
        loadPage(true);
    }

    private void updateMonth() {
        tvMonth.setText(year + " 年 " + month + " 月");
    }

    private void updateSummary() {
        if (tvMonthSummary == null) return;
        if (diaryContext == null) {
            tvMonthSummary.setText("绑定伴侣后即可共同书写日常");
            return;
        }
        if (posts.isEmpty()) {
            tvMonthSummary.setText(year + " 年 " + month + " 月 · 等待记录第一篇");
        } else {
            int photoCount = 0;
            for (DiaryModels.Post post : posts) {
                photoCount += post.media.size();
            }
            String suffix = hasMore ? "+" : "";
            tvMonthSummary.setText(year + " 年 " + month + " 月 · 已收录 " + posts.size() + suffix + " 篇"
                    + (photoCount > 0 ? " · " + photoCount + " 张照片" : ""));
        }
    }

    private String monthQuery() {
        return year + "-" + (month < 10 ? "0" + month : String.valueOf(month));
    }

    private void loadContextAndRefresh() {
        final DiaryQueryGate.Query query = queryGate.begin(monthQuery(), authorScope);
        loading = true;
        diaryContext = null;
        posts.clear();
        nextCursor = "";
        hasMore = false;
        showState("正在加载小记…");
        swipeRefresh.setRefreshing(true);
        DiaryApiClient.getContext(this, new DiaryModels.Callback<DiaryModels.DiaryContext>() {
            @Override
            public void onSuccess(DiaryModels.DiaryContext value) {
                if (!isCurrentLoad(query)) return;
                diaryContext = value;
                loadedOnce = true;
                if (value == null) {
                    loading = false;
                    swipeRefresh.setRefreshing(false);
                    updateSummary();
                    showState("绑定伴侣后，就可以在这里记录两个人的日常");
                    return;
                }
                requestPage(true, query);
            }

            @Override
            public void onError(ApiError error) {
                if (!isCurrentLoad(query)) return;
                loading = false;
                loadedOnce = true;
                swipeRefresh.setRefreshing(false);
                showState("无法确认共同空间，请稍后重试");
            }
        });
    }

    private void loadPage(boolean reset) {
        if (reset) {
            // A newer filter/month always supersedes any pending context or list request.
            loadContextAndRefresh();
            return;
        }
        if (loading) return;
        if (diaryContext == null) {
            swipeRefresh.setRefreshing(false);
            showState("绑定伴侣后，就可以在这里记录两个人的日常");
            return;
        }
        if (!hasMore || nextCursor.isEmpty()) return;
        requestPage(false, queryGate.current());
    }

    private boolean isCurrentLoad(DiaryQueryGate.Query query) {
        return queryGate.isCurrent(query) && !isFinishing() && !isDestroyed();
    }

    private void requestPage(boolean replace, DiaryQueryGate.Query query) {
        loading = true;
        swipeRefresh.setRefreshing(true);
        DiaryApiClient.list(this, query.month, query.authorScope, nextCursor,
                new DiaryModels.Callback<DiaryModels.Page<DiaryModels.Post>>() {
                    @Override
                    public void onSuccess(DiaryModels.Page<DiaryModels.Post> page) {
                        if (!isCurrentLoad(query)) return;
                        loading = false;
                        loadedOnce = true;
                        swipeRefresh.setRefreshing(false);
                        if (replace) posts.clear();
                        posts.addAll(page.items);
                        nextCursor = page.nextCursor;
                        hasMore = page.hasMore && !nextCursor.isEmpty();
                        renderPosts();
                    }

                    @Override
                    public void onError(ApiError error) {
                        if (!isCurrentLoad(query)) return;
                        loading = false;
                        swipeRefresh.setRefreshing(false);
                        if (error.hasCode("SNAPSHOT_CHANGED")) {
                            Toast.makeText(DiaryHomeActivity.this, "列表已变化，正在刷新", Toast.LENGTH_SHORT).show();
                            loadPage(true);
                        } else {
                            showState(posts.isEmpty() ? "小记加载失败，请下拉重试" : "分页加载失败，请稍后重试");
                        }
                    }
                });
    }

    private void renderPosts() {
        timelineContainer.removeAllViews();
        updateSummary();
        if (posts.isEmpty()) {
            showState("这个月还没有小记，写下第一篇吧");
            return;
        }
        tvState.setVisibility(View.GONE);
        LayoutInflater inflater = LayoutInflater.from(this);
        long currentUserId = UserInfoManager.getCurrentUserId(this);

        for (DiaryModels.Post post : posts) {
            View card = inflater.inflate(R.layout.item_diary_post, timelineContainer, false);
            ImageView avatar = card.findViewById(R.id.iv_avatar);
            TextView author = card.findViewById(R.id.tv_author);
            TextView meBadge = card.findViewById(R.id.tv_author_me_badge);
            TextView time = card.findViewById(R.id.tv_time);
            TextView mood = card.findViewById(R.id.tv_mood);
            TextView body = card.findViewById(R.id.tv_body);
            TextView lastComment = card.findViewById(R.id.tv_last_comment);
            View footer = card.findViewById(R.id.post_meta_footer);
            TextView reactionSummary = card.findViewById(R.id.tv_reaction_summary);
            TextView seen = card.findViewById(R.id.tv_seen);
            LinearLayout media = card.findViewById(R.id.media_container);

            boolean isMine = post.author.id == currentUserId;
            avatar.setImageResource(DiaryUiHelper.avatarResForAuthor(post.author.id, currentUserId));
            author.setText(post.author.nickname);
            meBadge.setVisibility(isMine ? View.VISIBLE : View.GONE);
            time.setText(displayDate(post.occurredOn) + " · " + displayTime(post.createdAt));

            if (!post.moodCode.isEmpty() || !post.moodText.isEmpty()) {
                mood.setVisibility(View.VISIBLE);
                mood.setText(DiaryUiHelper.formatMood(post.moodCode, post.moodText));
            }
            body.setText(post.body);
            if (body.getText().length() == 0) body.setVisibility(View.GONE);

            DiaryUiHelper.renderPhotoGrid(this, media, post.media, false, 196, "小记图片");

            if (!post.lastCommentPreview.isEmpty() || post.lastCommentHasImage) {
                lastComment.setVisibility(View.VISIBLE);
                lastComment.setText(post.lastCommentNickname + "：" + post.lastCommentPreview
                        + (post.lastCommentHasImage ? " [图]" : ""));
            }

            boolean hasReaction = !post.reactionMine.isEmpty() || !post.reactionPartner.isEmpty();
            boolean hasSeen = !post.partnerSeenAt.isEmpty();
            if (hasReaction || hasSeen) {
                footer.setVisibility(View.VISIBLE);
                if (hasReaction) {
                    reactionSummary.setVisibility(View.VISIBLE);
                    StringBuilder sb = new StringBuilder("贴纸 ");
                    if (!post.reactionMine.isEmpty()) {
                        sb.append("我 ").append(post.reactionMine);
                    }
                    if (!post.reactionPartner.isEmpty()) {
                        if (!post.reactionMine.isEmpty()) sb.append(" · ");
                        sb.append("对方 ").append(post.reactionPartner);
                    }
                    reactionSummary.setText(sb.toString());
                }
                if (hasSeen) {
                    seen.setVisibility(View.VISIBLE);
                    seen.setText("✓✓ 对方已看");
                }
            }

            LiquidWaterRippleDrawable.attachTapRipple(card, 20f,
                    isMine ? DiaryUiHelper.RIPPLE_EMERALD : DiaryUiHelper.RIPPLE_ROSE);
            card.setOnClickListener(v -> {
                Intent intent = new Intent(this, DiaryDetailActivity.class);
                intent.putExtra(DiaryDetailActivity.EXTRA_DIARY_ID, post.id);
                startActivity(intent);
            });
            timelineContainer.addView(card);
        }
        btnLoadMore.setVisibility(hasMore ? View.VISIBLE : View.GONE);
    }

    private void showState(String message) {
        tvState.setVisibility(View.VISIBLE);
        tvState.setText(message);
        timelineContainer.removeAllViews();
        btnLoadMore.setVisibility(View.GONE);
    }

    private String displayDate(String value) {
        if (value == null || value.length() < 10) return value == null ? "" : value;
        return value.substring(5, 7) + "月" + value.substring(8, 10) + "日";
    }

    private String displayTime(String value) {
        return value != null && value.length() >= 16 ? value.substring(11, 16) : "";
    }
}
