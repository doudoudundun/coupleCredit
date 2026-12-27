package com.example.couplecredit.activity;

import android.Manifest;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import com.example.couplecredit.R;
import com.example.couplecredit.api.ApiError;
import com.example.couplecredit.api.DiaryApiClient;
import com.example.couplecredit.api.DiaryModels;
import com.example.couplecredit.diary.DiaryImageLoader;
import com.example.couplecredit.diary.DiaryUiHelper;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class DiaryAlbumExportActivity extends AppCompatActivity {
    public static final String EXTRA_MONTH = "month";
    private static final int WIDTH = 1080;
    private static final int MAX_SEGMENT_HEIGHT = 4096;
    private static final int REQUEST_SAVE = 42;

    private String month;
    private final List<DiaryModels.Post> posts = new ArrayList<>();
    private final List<File> outputFiles = new ArrayList<>();
    private final List<Bitmap> previewBitmaps = new ArrayList<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private TextView tvState;
    private TextView tvMissing;
    private int missingImages;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_diary_album_export);
        SystemBarUtils.apply(this, findViewById(R.id.diary_root), true);
        month = getIntent().getStringExtra(EXTRA_MONTH);
        if (month == null) month = "";
        tvState = findViewById(R.id.tv_state);
        tvMissing = findViewById(R.id.tv_missing);

        View btnBack = findViewById(R.id.btn_back);
        View btnSave = findViewById(R.id.btn_save_export);
        View btnShare = findViewById(R.id.btn_share_export);

        btnBack.setOnClickListener(v -> finish());
        btnSave.setOnClickListener(v -> saveToGallery());
        btnShare.setOnClickListener(v -> shareFiles());
        btnSave.setEnabled(false);
        btnShare.setEnabled(false);

        LiquidWaterRippleDrawable.attachTapRipple(btnBack, 999f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnSave, 999f, DiaryUiHelper.RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnShare, 999f, 0xFFFFFFFF);

        loadPage("");
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        for (Bitmap bitmap : previewBitmaps) if (!bitmap.isRecycled()) bitmap.recycle();
        super.onDestroy();
    }

    private void loadPage(String cursor) {
        DiaryApiClient.list(this, month, "all", cursor,
                new DiaryModels.Callback<DiaryModels.Page<DiaryModels.Post>>() {
                    @Override
                    public void onSuccess(DiaryModels.Page<DiaryModels.Post> page) {
                        posts.addAll(page.items);
                        if (posts.size() > 2000) {
                            tvState.setText("内容过多，未完整加载，不能导出");
                            return;
                        }
                        if (page.hasMore && !page.nextCursor.isEmpty() && !page.nextCursor.equals(cursor)) {
                            loadPage(page.nextCursor);
                        } else if (page.hasMore) {
                            tvState.setText("分页未完整，不能导出");
                        } else if (posts.isEmpty()) {
                            tvState.setText("这个月没有可导出的小记");
                        } else {
                            posts.sort((a, b) -> {
                                int date = a.occurredOn.compareTo(b.occurredOn);
                                if (date != 0) return date;
                                int created = a.createdAt.compareTo(b.createdAt);
                                return created != 0 ? created : a.id.compareTo(b.id);
                            });
                            io.execute(() -> generate());
                        }
                    }

                    @Override
                    public void onError(ApiError error) {
                        tvState.setText(error.legacyMessage());
                    }
                });
    }

    private void generate() {
        try {
            List<PosterEntry> entries = measureEntries();
            List<PosterSegment> segments = segment(entries);
            File directory = new File(getCacheDir(), "diary_exports");
            if (!directory.exists() && !directory.mkdirs()) throw new IllegalStateException("无法创建导出目录");
            for (int i = 0; i < segments.size(); i++) {
                PosterSegment segment = segments.get(i);
                Bitmap bitmap = Bitmap.createBitmap(WIDTH, segment.height, Bitmap.Config.ARGB_8888);
                renderSegment(bitmap, segment, i + 1, segments.size());
                File file = new File(directory, "diary_" + month + "_" + (i + 1) + "_of_" + segments.size() + ".png");
                try (FileOutputStream output = new FileOutputStream(file)) {
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                        throw new IllegalStateException("长图写入失败");
                    }
                } finally {
                    bitmap.recycle();
                }
                outputFiles.add(file);
            }
            runOnUiThread(this::showPreview);
        } catch (Exception error) {
            runOnUiThread(() -> tvState.setText(error.getMessage() == null ? "长图生成失败，请重试" : error.getMessage()));
        }
    }

    private List<PosterEntry> measureEntries() {
        TextPaint bodyPaint = textPaint(31, Color.rgb(46, 50, 47), false);
        List<PosterEntry> entries = new ArrayList<>();
        String currentDate = "";
        for (DiaryModels.Post post : posts) {
            PosterEntry entry = new PosterEntry();
            entry.post = post;
            entry.showDate = !post.occurredOn.equals(currentDate);
            currentDate = post.occurredOn;
            String body = post.body;
            if (body.codePointCount(0, body.length()) > 200) {
                body = body.substring(0, body.offsetByCodePoints(0, 200)) + "…";
            }
            entry.body = StaticLayout.Builder.obtain(body, 0, body.length(), bodyPaint, WIDTH - 144)
                    .setIncludePad(false).setLineSpacing(14, 1).build();
            int cardHeight = 84 + entry.body.getHeight() + 28;
            for (DiaryModels.Media media : post.media) cardHeight += imageHeight(media) + 18;
            entry.cardHeight = cardHeight;
            entry.height = cardHeight + 28 + (entry.showDate ? 68 : 0);
            entries.add(entry);
        }
        return entries;
    }

    private List<PosterSegment> segment(List<PosterEntry> entries) {
        List<PosterSegment> segments = new ArrayList<>();
        PosterSegment current = new PosterSegment();
        current.height = 196;
        for (PosterEntry entry : entries) {
            if (!current.entries.isEmpty() && current.height + entry.height > MAX_SEGMENT_HEIGHT - 56) {
                segments.add(current);
                current = new PosterSegment();
                current.height = 196;
            }
            current.entries.add(entry);
            current.height += entry.height;
        }
        if (!current.entries.isEmpty()) segments.add(current);
        return segments;
    }

    private void renderSegment(Bitmap bitmap, PosterSegment segment, int index, int total) {
        Canvas canvas = new Canvas(bitmap);
        // Warm Silk & Ceramic porcelain linen canvas
        canvas.drawColor(Color.parseColor("#ECEAE4"));

        Paint cardFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        cardFill.setColor(Color.WHITE);
        Paint cardStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        cardStroke.setStyle(Paint.Style.STROKE);
        cardStroke.setStrokeWidth(2f);
        cardStroke.setColor(Color.parseColor("#DDDAD1"));
        Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        dotPaint.setColor(Color.parseColor("#07C160"));
        Paint placeholderFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        placeholderFill.setColor(Color.parseColor("#F1EFE9"));

        TextPaint title = textPaint(44, Color.parseColor("#161816"), true);
        TextPaint meta = textPaint(26, Color.parseColor("#6B726D"), false);
        TextPaint author = textPaint(29, Color.parseColor("#161816"), true);
        TextPaint date = textPaint(32, Color.parseColor("#067A43"), true);
        TextPaint body = textPaint(31, Color.parseColor("#2E322F"), false);

        canvas.drawText("我们的小记 · " + month, 48, 76, title);
        canvas.drawText("第 " + index + "/" + total + " 张" + (index > 1 ? " · 续" : " · 月度回忆册"), 48, 122, meta);

        int y = 166;
        for (PosterEntry entry : segment.entries) {
            DiaryModels.Post post = entry.post;
            if (entry.showDate) {
                canvas.drawCircle(58, y + 32, 8f, dotPaint);
                canvas.drawText(post.occurredOn, 80, y + 42, date);
                y += 68;
            }
            RectF cardRect = new RectF(44, y, WIDTH - 44, y + entry.cardHeight);
            canvas.drawRoundRect(cardRect, 28f, 28f, cardFill);
            canvas.drawRoundRect(cardRect, 28f, 28f, cardStroke);

            int innerY = y + 54;
            String mood = DiaryUiHelper.formatMood(post.moodCode, post.moodText);
            canvas.drawText(post.author.nickname + (mood.isEmpty() ? "" : " · " + mood), 72, innerY, author);
            innerY += 28;
            canvas.save();
            canvas.translate(72, innerY);
            entry.body.draw(canvas);
            canvas.restore();
            innerY += entry.body.getHeight() + 20;

            for (DiaryModels.Media media : post.media) {
                int height = imageHeight(media);
                Rect destination = new Rect(72, innerY, WIDTH - 72, innerY + height);
                try {
                    Bitmap photo = DiaryImageLoader.getBitmap(this, media.url, WIDTH - 144, height);
                    canvas.drawBitmap(photo, null, destination, null);
                    photo.recycle();
                } catch (Exception error) {
                    missingImages++;
                    canvas.drawRoundRect(new RectF(destination), 16f, 16f, placeholderFill);
                    canvas.drawText("图片未能载入", 92, innerY + Math.min(height / 2, 60), body);
                }
                innerY += height + 18;
            }
            y += entry.cardHeight + 28;
        }
    }

    private int imageHeight(DiaryModels.Media media) {
        if (media.width > 0 && media.height > 0) {
            return Math.min(360, Math.max(160, Math.round((WIDTH - 144) * media.height / (float) media.width)));
        }
        return 240;
    }

    private TextPaint textPaint(int size, int color, boolean bold) {
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(size);
        paint.setColor(color);
        paint.setFakeBoldText(bold);
        return paint;
    }

    private void showPreview() {
        tvState.setText("正文超过200字时仅收录摘要 · 已生成 " + outputFiles.size() + " 张");
        ((TextView) findViewById(R.id.tv_segments)).setText("共 " + outputFiles.size() + " 张");
        if (missingImages > 0) {
            tvMissing.setVisibility(View.VISIBLE);
            tvMissing.setText("有 " + missingImages + " 张照片未能载入，长图中已用占位标记");
        }
        LinearLayout container = findViewById(R.id.preview_container);
        container.removeAllViews();
        for (File file : outputFiles) {
            ImageView image = new ImageView(this);
            image.setContentDescription("回忆册长图分段");
            image.setAdjustViewBounds(true);
            image.setBackgroundResource(R.drawable.bg_diary_card);
            image.setClipToOutline(true);
            image.setElevation(dp(2));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.bottomMargin = dp(12);
            container.addView(image, params);
            Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath());
            previewBitmaps.add(bitmap);
            image.setImageBitmap(bitmap);
        }
        findViewById(R.id.btn_save_export).setEnabled(true);
        findViewById(R.id.btn_share_export).setEnabled(true);
    }

    private void saveToGallery() {
        if (outputFiles.isEmpty()) return;
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_SAVE);
            return;
        }
        io.execute(() -> {
            int saved = 0;
            try {
                for (File file : outputFiles) if (saveFile(file)) saved++;
                final int count = saved;
                runOnUiThread(() -> Toast.makeText(this, "已保存 " + count + " 张到相册", Toast.LENGTH_SHORT).show());
            } catch (Exception error) {
                final int count = saved;
                runOnUiThread(() -> Toast.makeText(this, "已保存 " + count + " 张，其余保存失败", Toast.LENGTH_LONG).show());
            }
        });
    }

    private boolean saveFile(File file) throws Exception {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, file.getName());
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        if (Build.VERSION.SDK_INT >= 29) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CoupleCredit");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
        }
        Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) return false;
        try (InputStream input = new FileInputStream(file);
             OutputStream output = getContentResolver().openOutputStream(uri)) {
            if (output == null) return false;
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
        }
        if (Build.VERSION.SDK_INT >= 29) {
            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING, 0);
            getContentResolver().update(uri, values, null, null);
        }
        return true;
    }

    private void shareFiles() {
        if (outputFiles.isEmpty()) return;
        ArrayList<Uri> uris = new ArrayList<>();
        for (File file : outputFiles) {
            uris.add(FileProvider.getUriForFile(this, "com.example.couplecredit.fileprovider", file));
        }
        Intent intent = new Intent(uris.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
        intent.setType("image/png");
        if (uris.size() == 1) intent.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        else intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        intent.putExtra(Intent.EXTRA_TEXT, "我们的小记 · " + month
                + (missingImages > 0 ? "（缺 " + missingImages + " 张图片）" : ""));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(intent, "分享回忆册"));
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_SAVE && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) saveToGallery();
    }

    private int dp(int value) {
        return DiaryUiHelper.dp(this, value);
    }

    private static final class PosterEntry {
        DiaryModels.Post post;
        StaticLayout body;
        boolean showDate;
        int cardHeight;
        int height;
    }

    private static final class PosterSegment {
        final List<PosterEntry> entries = new ArrayList<>();
        int height;
    }
}
