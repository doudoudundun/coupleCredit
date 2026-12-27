package com.example.couplecredit.diary;

import android.content.Context;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;

import com.example.couplecredit.R;
import com.example.couplecredit.api.DiaryModels;

import java.util.List;

/**
 * Shared Silk & Ceramic UI helpers for Diary & Album screens.
 */
public final class DiaryUiHelper {
    public static final int RIPPLE_EMERALD = 0xFF07C160;
    public static final int RIPPLE_ROSE = 0xFFD95B7A;
    public static final int RIPPLE_CORAL = 0xFFC94A3F;

    private DiaryUiHelper() {
    }

    public static int avatarResForAuthor(long authorId, long currentUserId) {
        return authorId == currentUserId
                ? R.drawable.diary_avatar_green
                : R.drawable.diary_avatar_pink;
    }

    public static String formatMood(String moodCode, String moodText) {
        String code = moodCode == null ? "" : moodCode.trim();
        String text = moodText == null ? "" : moodText.trim();
        String symbol = moodSymbol(code);
        if (!text.isEmpty()) {
            return symbol.isEmpty() || text.startsWith(symbol) ? text : symbol + " " + text;
        }
        switch (code) {
            case "happy": return "☺ 开心";
            case "calm": return "～ 平静";
            case "moved": return "♡ 感动";
            case "tired": return "☾ 疲惫";
            case "sad": return "· 低落";
            case "complex": return "≈ 复杂";
            default: return code;
        }
    }

    private static String moodSymbol(String code) {
        switch (code) {
            case "happy": return "☺";
            case "calm": return "～";
            case "moved": return "♡";
            case "tired": return "☾";
            case "sad": return "·";
            case "complex": return "≈";
            default: return "";
        }
    }

    /**
     * Renders an editorial photo collage:
     * 1 photo -> wide rounded frame; 2 or 4 photos -> 2-column grid; 3 or 5..9 photos -> 3-column grid.
     */
    public static void renderPhotoGrid(
            Context context,
            LinearLayout container,
            List<DiaryModels.Media> mediaItems,
            boolean fullResolution,
            int singleHeightDp,
            String descPrefix) {
        container.removeAllViews();
        if (mediaItems == null || mediaItems.isEmpty()) {
            container.setVisibility(View.GONE);
            return;
        }
        container.setVisibility(View.VISIBLE);
        int count = mediaItems.size();
        int gap = dp(context, 6);

        if (count == 1) {
            DiaryModels.Media item = mediaItems.get(0);
            ImageView image = createPhotoTile(context, descPrefix + " 1");
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(context, singleHeightDp));
            container.addView(image, params);
            loadMedia(image, item, fullResolution);
            return;
        }

        int columns = (count == 2 || count == 4) ? 2 : 3;
        int tileHeight = dp(context, columns == 2 ? 136 : 102);

        for (int start = 0; start < count; start += columns) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (start + columns < count) {
                rowParams.bottomMargin = gap;
            }
            for (int col = 0; col < columns; col++) {
                int idx = start + col;
                LinearLayout.LayoutParams cellParams = new LinearLayout.LayoutParams(0, tileHeight, 1f);
                if (col > 0) {
                    cellParams.setMarginStart(gap);
                }
                if (idx < count) {
                    DiaryModels.Media item = mediaItems.get(idx);
                    ImageView image = createPhotoTile(context, descPrefix + " " + (idx + 1));
                    row.addView(image, cellParams);
                    loadMedia(image, item, fullResolution);
                } else {
                    View spacer = new View(context);
                    row.addView(spacer, cellParams);
                }
            }
            container.addView(row, rowParams);
        }
    }

    private static ImageView createPhotoTile(Context context, String contentDescription) {
        ImageView image = new ImageView(context);
        image.setContentDescription(contentDescription);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackgroundResource(R.drawable.bg_diary_photo_frame);
        image.setClipToOutline(true);
        return image;
    }

    private static void loadMedia(ImageView image, DiaryModels.Media item, boolean fullResolution) {
        String targetUrl = fullResolution
                ? (item.url != null && !item.url.isEmpty() ? item.url : item.thumbnailUrl)
                : (item.thumbnailUrl != null && !item.thumbnailUrl.isEmpty() ? item.thumbnailUrl : item.url);
        DiaryImageLoader.load(image, targetUrl);
    }

    public static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
