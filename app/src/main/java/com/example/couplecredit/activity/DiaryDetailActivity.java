package com.example.couplecredit.activity;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.couplecredit.R;
import com.example.couplecredit.api.ApiError;
import com.example.couplecredit.api.DiaryApiClient;
import com.example.couplecredit.api.DiaryMediaApiClient;
import com.example.couplecredit.api.DiaryModels;
import com.example.couplecredit.diary.DiaryImageLoader;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.utils.UserInfoManager;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class DiaryDetailActivity extends AppCompatActivity {
    public static final String EXTRA_DIARY_ID = "diary_id";
    private String diaryId;
    private DiaryModels.Post post;
    private DiaryModels.DiaryContext diaryContext;
    private TextView tvState;
    private TextView tvCommentsState;
    private LinearLayout commentsContainer;
    private TextView btnLoadMoreComments;
    private EditText commentInput;
    private final List<DiaryModels.Comment> comments = new ArrayList<>();
    private String commentsCursor = "";
    private boolean commentsLoading;
    private boolean sending;
    private String replyRootId;
    private String replyToId;
    private Long replyToUserId;
    private DiaryModels.Media pendingCommentMedia;
    private boolean commentImageUploading;
    private ActivityResultLauncher<Intent> imagePicker;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final String[] reactionEmoji = {"❤️", "😂", "🥰", "😢", "👍", "🔥"};
    private final int[] reactionIds = {R.id.btn_reaction_heart, R.id.btn_reaction_laugh, R.id.btn_reaction_love,
            R.id.btn_reaction_sad, R.id.btn_reaction_like, R.id.btn_reaction_fire};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_diary_detail);
        SystemBarUtils.apply(this, findViewById(R.id.diary_root), true);
        diaryId = getIntent().getStringExtra(EXTRA_DIARY_ID);
        if (diaryId == null || diaryId.isEmpty()) {
            finish();
            return;
        }
        tvState = findViewById(R.id.tv_state);
        tvCommentsState = findViewById(R.id.tv_comments_state);
        commentsContainer = findViewById(R.id.comments_container);
        btnLoadMoreComments = findViewById(R.id.btn_load_more_comments);
        commentInput = findViewById(R.id.et_comment);
        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_edit).setOnClickListener(v -> {
            Intent intent = new Intent(this, DiaryEditActivity.class);
            intent.putExtra(DiaryEditActivity.EXTRA_DIARY_ID, diaryId);
            startActivity(intent);
        });
        findViewById(R.id.btn_delete).setOnClickListener(v -> confirmDelete());
        btnLoadMoreComments.setOnClickListener(v -> loadComments(false));
        findViewById(R.id.btn_send_comment).setOnClickListener(v -> sendComment());
        findViewById(R.id.btn_comment_image).setOnClickListener(v -> chooseCommentImage());
        bindImagePicker();
        buildReactionButtons();
        loadContext();
        loadDetail();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (post != null) loadDetail();
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private void loadContext() {
        DiaryApiClient.getContext(this, new DiaryModels.Callback<DiaryModels.DiaryContext>() {
            @Override public void onSuccess(DiaryModels.DiaryContext value) { diaryContext = value; }
            @Override public void onError(ApiError error) { }
        });
    }

    private void loadDetail() {
        DiaryApiClient.detail(this, diaryId, new DiaryModels.Callback<DiaryModels.Post>() {
            @Override
            public void onSuccess(DiaryModels.Post value) {
                post = value;
                renderPost();
                loadComments(true);
            }

            @Override
            public void onError(ApiError error) {
                tvState.setVisibility(View.VISIBLE);
                tvState.setText(error.legacyMessage());
            }
        });
    }

    private void renderPost() {
        ((TextView) findViewById(R.id.tv_author)).setText(post.author.nickname);
        ((TextView) findViewById(R.id.tv_occurred)).setText("经历于 " + post.occurredOn);
        ((TextView) findViewById(R.id.tv_body)).setText(post.body);
        ((TextView) findViewById(R.id.tv_published)).setText("发布于 " + post.createdAt);
        TextView mood = findViewById(R.id.tv_mood);
        if (!post.moodCode.isEmpty() || !post.moodText.isEmpty()) {
            mood.setVisibility(View.VISIBLE);
            mood.setText(post.moodText.isEmpty() ? moodLabel(post.moodCode) : post.moodText);
        }
        findViewById(R.id.tv_edited).setVisibility(post.edited ? View.VISIBLE : View.GONE);
        TextView seen = findViewById(R.id.tv_seen);
        seen.setVisibility(post.partnerSeenAt.isEmpty() ? View.GONE : View.VISIBLE);
        seen.setText("✓ 对方已看");
        findViewById(R.id.btn_edit).setVisibility(post.canEdit ? View.VISIBLE : View.GONE);
        findViewById(R.id.btn_delete).setVisibility(post.canDelete ? View.VISIBLE : View.GONE);
        findViewById(R.id.reaction_section).setVisibility(
                post.author.id == UserInfoManager.getCurrentUserId(this) ? View.GONE : View.VISIBLE);
        renderMedia(post.media);
        updateReactionSelection();
        ((TextView) findViewById(R.id.tv_comment_title)).setText("评论 " + post.commentCount);
    }

    private void renderMedia(List<DiaryModels.Media> items) {
        LinearLayout container = findViewById(R.id.media_container);
        container.removeAllViews();
        int index = 0;
        for (DiaryModels.Media media : items) {
            ImageView image = new ImageView(this);
            image.setContentDescription("小记图片 " + (++index));
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackgroundResource(R.drawable.bg_diary_card);
            image.setClipToOutline(true);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(items.size() == 1 ? 220 : 130));
            params.bottomMargin = dp(8);
            container.addView(image, params);
            DiaryImageLoader.load(image, media.url);
        }
    }

    private void buildReactionButtons() {
        LinearLayout container = findViewById(R.id.reaction_container);
        for (int i = 0; i < reactionIds.length; i++) {
            final String emoji = reactionEmoji[i];
            TextView view = new TextView(this);
            view.setId(reactionIds[i]);
            view.setText(emoji);
            view.setTextSize(21f);
            view.setGravity(android.view.Gravity.CENTER);
            view.setBackgroundResource(R.drawable.bg_diary_card);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(48), dp(52));
            params.setMarginEnd(dp(6));
            container.addView(view, params);
            view.setOnClickListener(v -> toggleReaction(emoji));
        }
    }

    private void toggleReaction(String emoji) {
        if (post == null) return;
        final boolean remove = emoji.equals(post.reactionMine);
        DiaryModels.Callback<com.google.gson.JsonElement> callback = new DiaryModels.Callback<com.google.gson.JsonElement>() {
            @Override
            public void onSuccess(com.google.gson.JsonElement value) {
                post.reactionMine = remove ? "" : emoji;
                updateReactionSelection();
            }

            @Override
            public void onError(ApiError error) {
                Toast.makeText(DiaryDetailActivity.this, error.legacyMessage(), Toast.LENGTH_SHORT).show();
            }
        };
        if (remove) DiaryApiClient.removeReaction(this, diaryId, callback);
        else DiaryApiClient.setReaction(this, diaryId, emoji, callback);
    }

    private void updateReactionSelection() {
        if (post == null) return;
        for (int i = 0; i < reactionIds.length; i++) {
            TextView view = findViewById(reactionIds[i]);
            if (view == null) continue;
            view.setBackground(ContextCompat.getDrawable(this,
                    reactionEmoji[i].equals(post.reactionMine) ? R.drawable.bg_diary_selected : R.drawable.bg_diary_card));
        }
    }

    private void loadComments(boolean reset) {
        if (commentsLoading || post == null || !post.canComment) return;
        if (reset) commentsCursor = "";
        commentsLoading = true;
        final boolean replace = reset;
        DiaryApiClient.comments(this, diaryId, null, commentsCursor,
                new DiaryModels.Callback<DiaryModels.Page<DiaryModels.Comment>>() {
                    @Override
                    public void onSuccess(DiaryModels.Page<DiaryModels.Comment> page) {
                        commentsLoading = false;
                        if (replace) comments.clear();
                        comments.addAll(page.items);
                        commentsCursor = page.nextCursor;
                        renderComments(page.hasMore && !commentsCursor.isEmpty());
                    }

                    @Override
                    public void onError(ApiError error) {
                        commentsLoading = false;
                        tvCommentsState.setVisibility(View.VISIBLE);
                        tvCommentsState.setText("评论加载失败，请稍后重试");
                    }
                });
    }

    private void renderComments(boolean hasMore) {
        commentsContainer.removeAllViews();
        tvCommentsState.setVisibility(comments.isEmpty() ? View.VISIBLE : View.GONE);
        tvCommentsState.setText("还没有评论，说点什么吧");
        for (DiaryModels.Comment comment : comments) addCommentView(comment, false);
        btnLoadMoreComments.setVisibility(hasMore ? View.VISIBLE : View.GONE);
    }

    private void addCommentView(DiaryModels.Comment comment, boolean reply) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_diary_card);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(8);
        if (reply) params.setMarginStart(dp(22));
        commentsContainer.addView(card, params);
        TextView author = new TextView(this);
        author.setText(comment.author.nickname + (comment.replyToName.isEmpty() ? "" : " 回复 " + comment.replyToName));
        author.setTextColor(getColor(R.color.brand_green));
        author.setTextSize(13f);
        author.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        card.addView(author);
        TextView body = new TextView(this);
        body.setText(comment.deleted ? "评论已删除" : comment.body);
        body.setTextColor(getColor(R.color.text_body));
        body.setTextSize(14f);
        body.setPadding(0, dp(4), 0, dp(4));
        card.addView(body);
        if (!comment.media.isEmpty()) {
            ImageView image = new ImageView(this);
            image.setContentDescription("评论图片");
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackgroundResource(R.drawable.bg_diary_card);
            image.setClipToOutline(true);
            card.addView(image, new LinearLayout.LayoutParams(dp(120), dp(92)));
            DiaryImageLoader.load(image, comment.media.get(0).thumbnailUrl);
        }
        if (!reply && !comment.deleted) {
            TextView replyButton = new TextView(this);
            replyButton.setText("回复");
            replyButton.setTextColor(getColor(R.color.brand_green));
            replyButton.setTextSize(12f);
            replyButton.setPadding(0, dp(8), 0, dp(8));
            replyButton.setOnClickListener(v -> openReply(comment));
            card.addView(replyButton);
        }
        for (DiaryModels.Comment child : comment.replies) addCommentView(child, true);
    }

    private void openReply(DiaryModels.Comment comment) {
        replyRootId = comment.id;
        replyToId = comment.id;
        replyToUserId = comment.author.id;
        commentInput.setHint("回复 " + comment.author.nickname + "…");
        commentInput.requestFocus();
    }

    private void sendComment() {
        if (sending || post == null || !post.canComment) return;
        String text = commentInput.getText().toString().trim();
        if (text.isEmpty()) {
            Toast.makeText(this, "先写点内容再发送", Toast.LENGTH_SHORT).show();
            return;
        }
        if (commentImageUploading) {
            Toast.makeText(this, "评论图片还在上传中", Toast.LENGTH_SHORT).show();
            return;
        }
        sending = true;
        List<String> mediaIds = new ArrayList<>();
        if (pendingCommentMedia != null) mediaIds.add(pendingCommentMedia.mediaId);
        DiaryApiClient.createComment(this, diaryId, text, replyRootId, replyToId, replyToUserId,
                mediaIds, UUID.randomUUID().toString(), new DiaryModels.Callback<DiaryModels.Comment>() {
                    @Override
                    public void onSuccess(DiaryModels.Comment value) {
                        sending = false;
                        commentInput.setText("");
                        commentInput.setHint("说点什么…");
                        replyRootId = null;
                        replyToId = null;
                        replyToUserId = null;
                        pendingCommentMedia = null;
                        findViewById(R.id.tv_pending_comment_image).setVisibility(View.GONE);
                        loadDetail();
                    }

                    @Override
                    public void onError(ApiError error) {
                        sending = false;
                        Toast.makeText(DiaryDetailActivity.this, error.legacyMessage(), Toast.LENGTH_LONG).show();
                    }
                });
    }

    private void bindImagePicker() {
        imagePicker = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() != RESULT_OK || result.getData() == null || result.getData().getData() == null) return;
            uploadCommentImage(result.getData().getData());
        });
    }

    private void chooseCommentImage() {
        if (diaryContext == null) {
            Toast.makeText(this, "绑定伴侣后才能发图片评论", Toast.LENGTH_SHORT).show();
            return;
        }
        if (commentImageUploading) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("image/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        imagePicker.launch(intent);
    }

    private void uploadCommentImage(Uri uri) {
        commentImageUploading = true;
        TextView pending = findViewById(R.id.tv_pending_comment_image);
        pending.setVisibility(View.VISIBLE);
        pending.setText("评论图片上传中…");
        io.execute(() -> {
            try {
                byte[] bytes = readBytes(uri);
                String mime = mimeOf(uri);
                if (!"image/jpeg".equals(mime) && !"image/png".equals(mime) && !"image/webp".equals(mime)) {
                    throw new IllegalArgumentException("不支持的图片格式");
                }
                runOnUiThread(() -> DiaryMediaApiClient.upload(this, "comment", diaryContext.cycleId,
                        bytes, mime, new DiaryModels.Callback<DiaryModels.Media>() {
                            @Override
                            public void onSuccess(DiaryModels.Media media) {
                                commentImageUploading = false;
                                pendingCommentMedia = media;
                                pending.setText("已添加 1 张评论图片");
                            }

                            @Override
                            public void onError(ApiError error) {
                                commentImageUploading = false;
                                pending.setText(error.legacyMessage());
                            }
                        }));
            } catch (Exception error) {
                runOnUiThread(() -> {
                    commentImageUploading = false;
                    pending.setText(error.getMessage() == null ? "图片读取失败" : error.getMessage());
                });
            }
        });
    }

    private String mimeOf(Uri uri) {
        String mime = getContentResolver().getType(uri);
        if (mime != null) return mime;
        String name = uri.getLastPathSegment();
        if (name == null) return "";
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        return "";
    }

    private byte[] readBytes(Uri uri) throws Exception {
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IllegalArgumentException("无法读取图片");
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[16 * 1024];
            int total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > 20 * 1024 * 1024) throw new IllegalArgumentException("图片不能超过 20 MB");
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        }
    }

    private void confirmDelete() {
        if (post == null) return;
        new AlertDialog.Builder(this)
                .setTitle("删除小记？")
                .setMessage("删除后将对双方隐藏正文、图片和评论。30 天内可在回收站恢复。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> DiaryApiClient.delete(this, diaryId,
                        post.version, UUID.randomUUID().toString(), new DiaryModels.Callback<com.google.gson.JsonElement>() {
                            @Override
                            public void onSuccess(com.google.gson.JsonElement value) {
                                Toast.makeText(DiaryDetailActivity.this, "已删除", Toast.LENGTH_SHORT).show();
                                finish();
                            }

                            @Override
                            public void onError(ApiError error) {
                                Toast.makeText(DiaryDetailActivity.this, error.legacyMessage(), Toast.LENGTH_LONG).show();
                            }
                        })).show();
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
