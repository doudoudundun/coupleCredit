package com.example.couplecredit.activity;

import android.app.DatePickerDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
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
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.diary.DiaryDraftIdentity;
import com.example.couplecredit.diary.DiaryImageLoader;
import com.example.couplecredit.diary.DiaryUiHelper;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;
import com.example.couplecredit.widget.liquid.LiquidWindowStyler;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class DiaryEditActivity extends AppCompatActivity {
    public static final String EXTRA_DIARY_ID = "diary_id";
    private static final int MAX_IMAGES = 9;
    private static final int MAX_IMAGE_BYTES = 20 * 1024 * 1024;
    private static final String STATE_DRAFT_OWNER = "diary.draft_owner";

    private EditText bodyInput;
    private TextView bodyCount;
    private TextView occurredDate;
    private TextView draftHint;
    private TextView mediaCount;
    private LinearLayout photoContainer;
    private final List<MediaItem> mediaItems = new ArrayList<>();
    private DiaryModels.DiaryContext diaryContext;
    private String diaryId;
    private int expectedVersion = 1;
    private String moodCode = "";
    private String idempotencyKey;
    private String draftOwner;
    private boolean restoredOwnerMismatch;
    private boolean saving;
    private boolean completed;
    private ActivityResultLauncher<Intent> imagePicker;
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_diary_edit);
        SystemBarUtils.apply(this, findViewById(R.id.diary_root), true);
        draftOwner = currentDraftOwner();
        restoredOwnerMismatch = savedInstanceState != null && (draftOwner == null
                || !draftOwner.equals(savedInstanceState.getString(STATE_DRAFT_OWNER)));
        diaryId = getIntent().getStringExtra(EXTRA_DIARY_ID);
        bodyInput = findViewById(R.id.et_diary_body);
        bodyCount = findViewById(R.id.tv_body_count);
        occurredDate = findViewById(R.id.tv_occurred_date);
        draftHint = findViewById(R.id.tv_draft);
        mediaCount = findViewById(R.id.tv_media_count);
        photoContainer = findViewById(R.id.photo_container);
        ((TextView) findViewById(R.id.tv_title)).setText(diaryId == null ? "写小记" : "编辑小记");

        View btnBack = findViewById(R.id.btn_back);
        View btnDate = findViewById(R.id.btn_occurred_date);
        View btnAddPhoto = findViewById(R.id.btn_add_photo);
        View btnPublish = findViewById(R.id.btn_preview_publish);

        btnBack.setOnClickListener(v -> finish());
        btnDate.setOnClickListener(v -> pickDate());
        btnAddPhoto.setOnClickListener(v -> chooseImages());
        btnPublish.setOnClickListener(v -> previewPublish());

        LiquidWaterRippleDrawable.attachTapRipple(btnBack, 999f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnDate, 14f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnAddPhoto, 16f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnPublish, 999f, 0xFFFFFFFF);

        bindMoods();
        bindImagePicker();
        Calendar now = Calendar.getInstance();
        occurredDate.setText(String.format("%04d.%02d.%02d", now.get(Calendar.YEAR),
                now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH)));
        bodyInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                updateBodyCount();
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        updateBodyCount();
        if (restoredOwnerMismatch) return;
        loadContext();
        if (diaryId != null) loadExisting(diaryId);
        renderMedia();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (restoredOwnerMismatch || !java.util.Objects.equals(draftOwner, currentDraftOwner())) {
            closeForIdentityChange();
        }
        SystemBarUtils.refreshInsets(findViewById(R.id.diary_root));
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString(STATE_DRAFT_OWNER, draftOwner);
    }

    @Override
    protected void onRestoreInstanceState(Bundle state) {
        super.onRestoreInstanceState(state);
        // Android restores EditText contents after onCreate, so clear again after that pass.
        if (restoredOwnerMismatch) closeForIdentityChange();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (!completed) saveDraft();
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private void bindMoods() {
        int[] ids = {R.id.btn_mood_happy, R.id.btn_mood_calm, R.id.btn_mood_moved,
                R.id.btn_mood_tired, R.id.btn_mood_sad, R.id.btn_mood_complex};
        String[] codes = {"happy", "calm", "moved", "tired", "sad", "complex"};
        for (int i = 0; i < ids.length; i++) {
            final int id = ids[i];
            final String code = codes[i];
            View btn = findViewById(id);
            LiquidWaterRippleDrawable.attachTapRipple(btn, 14f, DiaryUiHelper.RIPPLE_EMERALD);
            btn.setOnClickListener(v -> {
                moodCode = moodCode.equals(code) ? "" : code;
                selectMood(ids, id);
            });
        }
    }

    private void selectMood(int[] ids, int selectedId) {
        for (int id : ids) {
            Button button = findViewById(id);
            boolean active = id == selectedId && !moodCode.isEmpty();
            button.setBackground(ContextCompat.getDrawable(this,
                    active ? R.drawable.bg_diary_selected : R.drawable.bg_diary_soft));
            button.setTextColor(getColor(active ? R.color.brand_green_deep : R.color.text_body));
        }
    }

    private void loadContext() {
        DiaryApiClient.getContext(this, new DiaryModels.Callback<DiaryModels.DiaryContext>() {
            @Override
            public void onSuccess(DiaryModels.DiaryContext value) {
                diaryContext = value;
                if (value == null) draftHint.setText("当前未绑定：可保存文字草稿，绑定后才能发布");
                restoreDraft();
            }

            @Override
            public void onError(ApiError error) {
                draftHint.setText("暂时无法确认共同空间，发布前请重试");
            }
        });
    }

    private void loadExisting(String id) {
        DiaryApiClient.detail(this, id, new DiaryModels.Callback<DiaryModels.Post>() {
            @Override
            public void onSuccess(DiaryModels.Post post) {
                expectedVersion = post.version;
                occurredDate.setText(post.occurredOn.replace('-', '.'));
                bodyInput.setText(post.body);
                moodCode = post.moodCode;
                int[] ids = {R.id.btn_mood_happy, R.id.btn_mood_calm, R.id.btn_mood_moved,
                        R.id.btn_mood_tired, R.id.btn_mood_sad, R.id.btn_mood_complex};
                String[] codes = {"happy", "calm", "moved", "tired", "sad", "complex"};
                int selected = -1;
                for (int i = 0; i < codes.length; i++) if (codes[i].equals(moodCode)) selected = ids[i];
                selectMood(ids, selected);
                for (DiaryModels.Media media : post.media) {
                    MediaItem item = new MediaItem();
                    item.media = media;
                    item.status = "已上传";
                    mediaItems.add(item);
                }
                renderMedia();
            }

            @Override
            public void onError(ApiError error) {
                Toast.makeText(DiaryEditActivity.this, error.legacyMessage(), Toast.LENGTH_LONG).show();
                finish();
            }
        });
    }

    private void pickDate() {
        Calendar now = Calendar.getInstance();
        DatePickerDialog dialog = new DatePickerDialog(this, (view, year, month, day) ->
                occurredDate.setText(String.format("%04d.%02d.%02d", year, month + 1, day)),
                now.get(Calendar.YEAR), now.get(Calendar.MONTH), now.get(Calendar.DAY_OF_MONTH));
        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog, DiaryUiHelper.RIPPLE_EMERALD);
    }

    private void bindImagePicker() {
        imagePicker = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() != RESULT_OK || result.getData() == null) return;
            List<Uri> uris = new ArrayList<>();
            Intent data = result.getData();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    uris.add(data.getClipData().getItemAt(i).getUri());
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            for (Uri uri : uris) {
                if (mediaItems.size() >= MAX_IMAGES) break;
                readImage(uri);
            }
        });
    }

    private void chooseImages() {
        if (diaryContext == null) {
            Toast.makeText(this, "绑定后才能添加图片", Toast.LENGTH_SHORT).show();
            return;
        }
        int remaining = MAX_IMAGES - mediaItems.size();
        if (remaining <= 0) {
            Toast.makeText(this, "最多 9 张图片", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("image/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        imagePicker.launch(intent);
    }

    private void readImage(Uri uri) {
        MediaItem item = new MediaItem();
        item.uri = uri;
        item.status = "读取中";
        mediaItems.add(item);
        renderMedia();
        io.execute(() -> {
            try {
                byte[] bytes = readBytes(uri);
                String mime = mimeOf(uri);
                if (!"image/jpeg".equals(mime) && !"image/png".equals(mime) && !"image/webp".equals(mime)) {
                    throw new IllegalArgumentException("仅支持 JPEG、PNG、WebP 图片");
                }
                item.bytes = bytes;
                item.mime = mime;
                item.status = "等待上传";
                runOnUiThread(() -> {
                    renderMedia();
                    uploadNext();
                });
            } catch (Exception error) {
                item.status = "读取失败";
                runOnUiThread(this::renderMedia);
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
                if (total > MAX_IMAGE_BYTES) throw new IllegalArgumentException("图片不能超过 20 MB");
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        }
    }

    private void uploadNext() {
        if (saving) return;
        for (MediaItem item : mediaItems) {
            if (!"等待上传".equals(item.status)) continue;
            item.status = "上传中";
            renderMedia();
            DiaryMediaApiClient.upload(this, "diary", diaryContext.cycleId,
                    item.bytes, item.mime, new DiaryModels.Callback<DiaryModels.Media>() {
                        @Override
                        public void onSuccess(DiaryModels.Media media) {
                            item.media = media;
                            item.status = "已上传";
                            renderMedia();
                            uploadNext();
                        }

                        @Override
                        public void onError(ApiError error) {
                            item.status = "上传失败 · 点击重试";
                            renderMedia();
                            uploadNext();
                        }
                    });
            return;
        }
    }

    private void renderMedia() {
        photoContainer.removeAllViews();
        mediaCount.setText(mediaItems.size() + " / 9");
        for (MediaItem item : mediaItems) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackgroundResource(R.drawable.bg_diary_comment_preview);
            row.setPadding(dp(8), dp(8), dp(12), dp(8));
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rowParams.bottomMargin = dp(8);

            ImageView image = new ImageView(this);
            image.setContentDescription("待发布图片");
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackgroundResource(R.drawable.bg_diary_photo_frame);
            image.setClipToOutline(true);
            row.addView(image, new LinearLayout.LayoutParams(dp(64), dp(64)));
            if (item.media != null && item.media.thumbnailUrl != null && !item.media.thumbnailUrl.isEmpty()) {
                DiaryImageLoader.load(image, item.media.thumbnailUrl);
            } else if (item.uri != null) {
                image.setImageURI(item.uri);
            } else {
                image.setImageResource(R.drawable.bg_image_placeholder);
            }

            TextView status = new TextView(this);
            status.setText(item.status);
            boolean failed = item.status.startsWith("上传失败") || item.status.equals("读取失败");
            status.setTextColor(getColor(failed ? R.color.expense_red : R.color.text_body));
            status.setTextSize(13f);
            status.setPadding(dp(12), 0, dp(10), 0);
            status.setOnClickListener(v -> {
                if (item.status.startsWith("上传失败")) {
                    item.status = "等待上传";
                    renderMedia();
                    uploadNext();
                }
            });
            row.addView(status, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView remove = new TextView(this);
            remove.setText("移除");
            remove.setBackgroundResource(R.drawable.bg_diary_pill_coral_soft);
            remove.setTextColor(getColor(R.color.expense_red));
            remove.setTextSize(12f);
            remove.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            remove.setPadding(dp(12), dp(6), dp(12), dp(6));
            remove.setOnClickListener(v -> {
                mediaItems.remove(item);
                renderMedia();
            });
            row.addView(remove);
            photoContainer.addView(row, rowParams);
        }
    }

    private void previewPublish() {
        if (!java.util.Objects.equals(draftOwner, currentDraftOwner())) {
            closeForIdentityChange();
            return;
        }
        if (saving) return;
        String body = bodyInput.getText().toString().trim();
        List<String> readyIds = readyMediaIds();
        if (body.isEmpty() && readyIds.isEmpty()) {
            Toast.makeText(this, "写点内容，或至少上传一张图片", Toast.LENGTH_SHORT).show();
            return;
        }
        if (diaryContext == null) {
            saveDraft();
            Toast.makeText(this, "绑定伴侣后才能发布，草稿已保存在本机", Toast.LENGTH_LONG).show();
            return;
        }
        if (hasUploading()) {
            Toast.makeText(this, "请等待图片处理完成", Toast.LENGTH_SHORT).show();
            return;
        }
        if (hasFailed()) {
            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setTitle("有图片未上传成功")
                    .setMessage("可以返回重试，或移除失败图片后仅发布其余内容")
                    .setNegativeButton("返回处理", null)
                    .setPositiveButton("移除失败图片", (d, which) -> {
                        mediaItems.removeIf(item -> item.status.startsWith("上传失败") || item.status.equals("读取失败"));
                        renderMedia();
                        previewPublish();
                    })
                    .create();
            dialog.show();
            LiquidWindowStyler.applyLiquidDialogStyle(dialog, DiaryUiHelper.RIPPLE_CORAL);
            return;
        }
        AlertDialog confirmDialog = new AlertDialog.Builder(this)
                .setTitle(diaryId == null ? "发布小记？" : "保存修改？")
                .setMessage("正文 " + bodyInput.getText().toString().codePointCount(0, bodyInput.getText().length())
                        + " 字，图片 " + readyIds.size() + " 张。发布后你们两人可见。")
                .setNegativeButton("继续编辑", null)
                .setPositiveButton("确认", (d, which) -> publish())
                .create();
        confirmDialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(confirmDialog, DiaryUiHelper.RIPPLE_EMERALD);
    }

    private void publish() {
        if (!java.util.Objects.equals(draftOwner, currentDraftOwner())) {
            closeForIdentityChange();
            return;
        }
        saving = true;
        String body = bodyInput.getText().toString().trim();
        List<String> mediaIds = readyMediaIds();
        DiaryModels.Callback<DiaryModels.Post> callback = new DiaryModels.Callback<DiaryModels.Post>() {
            @Override
            public void onSuccess(DiaryModels.Post post) {
                saving = false;
                completed = true;
                clearDraft();
                Toast.makeText(DiaryEditActivity.this, diaryId == null ? "已发布" : "已保存", Toast.LENGTH_SHORT).show();
                finish();
            }

            @Override
            public void onError(ApiError error) {
                saving = false;
                saveDraft();
                Toast.makeText(DiaryEditActivity.this, error.legacyMessage(), Toast.LENGTH_LONG).show();
            }
        };
        if (diaryId == null) {
            DiaryApiClient.create(this, body, occurredDate.getText().toString().replace('.', '-'),
                    moodCode, null, mediaIds, idempotencyKey, diaryContext.cycleId, callback);
        } else {
            DiaryApiClient.update(this, diaryId, body, occurredDate.getText().toString().replace('.', '-'),
                    moodCode, null, mediaIds, expectedVersion, callback);
        }
    }

    private List<String> readyMediaIds() {
        List<String> ids = new ArrayList<>();
        for (MediaItem item : mediaItems) {
            if (item.media != null && item.media.mediaId != null && !item.media.mediaId.isEmpty()) {
                ids.add(item.media.mediaId);
            }
        }
        return ids;
    }

    private boolean hasUploading() {
        for (MediaItem item : mediaItems) {
            if (item.status.equals("读取中") || item.status.equals("等待上传") || item.status.equals("上传中")) return true;
        }
        return false;
    }

    private boolean hasFailed() {
        for (MediaItem item : mediaItems) {
            if (item.status.startsWith("上传失败") || item.status.equals("读取失败")) return true;
        }
        return false;
    }

    private void updateBodyCount() {
        String text = bodyInput.getText().toString();
        bodyCount.setText(text.codePointCount(0, text.length()) + " / 5000");
    }

    private SharedPreferences drafts() {
        return getSharedPreferences("diary_drafts", MODE_PRIVATE);
    }

    private String draftKey() {
        return (diaryId == null ? "new" : "edit_" + diaryId) + "_" + occurredDate.getText().toString();
    }

    private String currentDraftOwner() {
        return DiaryDraftIdentity.ownerKey(UserInfoManager.getCurrentUserId(this), ApiConfigManager.getBaseUrl(this));
    }

    private String scopedDraftKey() {
        return DiaryDraftIdentity.draftKey(draftOwner, currentDraftOwner(), draftKey());
    }

    private void closeForIdentityChange() {
        if (isFinishing()) return;
        completed = true;
        bodyInput.setText("");
        mediaItems.clear();
        renderMedia();
        Toast.makeText(this, "账号或服务器已变化，请重新打开小记", Toast.LENGTH_LONG).show();
        finish();
    }

    private void saveDraft() {
        String scopedKey = scopedDraftKey();
        if (scopedKey == null) return;
        if (diaryId != null && bodyInput.getText().toString().isEmpty()) return;
        if (idempotencyKey == null) idempotencyKey = UUID.randomUUID().toString();
        drafts().edit()
                .putString("body_" + scopedKey, bodyInput.getText().toString())
                .putString("mood_" + scopedKey, moodCode)
                .putString("key_" + scopedKey, idempotencyKey)
                .apply();
    }

    private void restoreDraft() {
        if (diaryId != null) return;
        String scopedKey = scopedDraftKey();
        if (scopedKey == null) return;
        // Older unscoped keys are left untouched: their account/server owner is unknown.
        String body = drafts().getString("body_" + scopedKey, "");
        moodCode = drafts().getString("mood_" + scopedKey, "");
        idempotencyKey = drafts().getString("key_" + scopedKey, null);
        if (idempotencyKey == null) idempotencyKey = UUID.randomUUID().toString();
        if (!moodCode.isEmpty()) {
            int[] ids = {R.id.btn_mood_happy, R.id.btn_mood_calm, R.id.btn_mood_moved,
                    R.id.btn_mood_tired, R.id.btn_mood_sad, R.id.btn_mood_complex};
            String[] codes = {"happy", "calm", "moved", "tired", "sad", "complex"};
            int selected = -1;
            for (int i = 0; i < codes.length; i++) if (codes[i].equals(moodCode)) selected = ids[i];
            selectMood(ids, selected);
        }
        if (!body.isEmpty()) {
            bodyInput.setText(body);
            draftHint.setText("已恢复本机草稿 · 仅你可见");
        }
    }

    private void clearDraft() {
        String scopedKey = scopedDraftKey();
        if (scopedKey == null) return;
        drafts().edit()
                .remove("body_" + scopedKey)
                .remove("mood_" + scopedKey)
                .remove("key_" + scopedKey)
                .apply();
    }

    private int dp(int value) {
        return DiaryUiHelper.dp(this, value);
    }

    private static final class MediaItem {
        Uri uri;
        byte[] bytes;
        String mime;
        String status = "";
        DiaryModels.Media media;
    }
}
