package com.example.couplecredit.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.media.ExifInterface;
import android.net.Uri;
import android.view.View;
import android.widget.ImageView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPoolAdapter;
import com.example.couplecredit.utils.AssetImageDisplay;
import java.io.File;
import java.io.FileOutputStream;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class AssetImagePreparationTest {
    @Test public void transparentPngRemainsPngInTheBytesSentToUpload() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File file = File.createTempFile("asset-alpha-", ".png", context.getCacheDir());
        Bitmap source = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888);
        source.eraseColor(Color.TRANSPARENT);
        for (int y = 20; y < 60; y++) for (int x = 20; x < 60; x++) source.setPixel(x, y, 0x80e04020);
        try (FileOutputStream output = new FileOutputStream(file)) { source.compress(Bitmap.CompressFormat.PNG, 100, output); }
        source.recycle();
        try {
            AddAssetActivity.PreparedImage upload = AddAssetActivity.prepareAssetImage(context, Uri.fromFile(file));
            assertEquals("image/png", upload.mime);
            assertTrue(upload.bytes.length > 8);
            assertEquals(0x89, upload.bytes[0] & 0xff);
            Bitmap decoded = BitmapFactory.decodeByteArray(upload.bytes, 0, upload.bytes.length);
            assertEquals(0, Color.alpha(decoded.getPixel(0, 0)));
            assertEquals(128, Color.alpha(decoded.getPixel(40, 40)));
            decoded.recycle();
        } finally { file.delete(); }
    }

    @Test public void transparentWebpAlsoPreservesAlphaInUploadBytes() throws Exception {
        org.junit.Assume.assumeTrue(android.os.Build.VERSION.SDK_INT >= 30);
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File file = File.createTempFile("asset-alpha-", ".webp", context.getCacheDir());
        Bitmap source = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888);
        source.eraseColor(Color.TRANSPARENT);
        for (int y = 20; y < 60; y++) for (int x = 20; x < 60; x++) source.setPixel(x, y, 0x80e04020);
        try (FileOutputStream output = new FileOutputStream(file)) {
            assertTrue(source.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, output));
        }
        source.recycle();
        try {
            AddAssetActivity.PreparedImage upload = AddAssetActivity.prepareAssetImage(context, Uri.fromFile(file));
            assertEquals("image/png", upload.mime);
            Bitmap decoded = BitmapFactory.decodeByteArray(upload.bytes, 0, upload.bytes.length);
            assertEquals(0, Color.alpha(decoded.getPixel(0, 0)));
            assertEquals(128, Color.alpha(decoded.getPixel(40, 40)));
            decoded.recycle();
        } finally { file.delete(); }
    }

    @Test public void jpegExifRotationIsAppliedBeforeUpload() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File file = File.createTempFile("asset-exif-", ".jpg", context.getCacheDir());
        Bitmap source = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888);
        source.eraseColor(Color.RED);
        try (FileOutputStream output = new FileOutputStream(file)) { source.compress(Bitmap.CompressFormat.JPEG, 90, output); }
        source.recycle();
        ExifInterface exif = new ExifInterface(file.getAbsolutePath());
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, String.valueOf(ExifInterface.ORIENTATION_ROTATE_90));
        exif.saveAttributes();
        try {
            AddAssetActivity.PreparedImage upload = AddAssetActivity.prepareAssetImage(context, Uri.fromFile(file));
            assertEquals("image/jpeg", upload.mime);
            Bitmap decoded = BitmapFactory.decodeByteArray(upload.bytes, 0, upload.bytes.length);
            assertEquals(80, decoded.getWidth());
            assertEquals(120, decoded.getHeight());
            decoded.recycle();
        } finally { file.delete(); }
    }

    @Test public void offCenterSmallAndTallCutoutsKeepRealAlphaBoundsAndFitInsideView() {
        BitmapPoolAdapter pool = new BitmapPoolAdapter();
        Bitmap small = Bitmap.createBitmap(240, 180, Bitmap.Config.ARGB_8888);
        small.eraseColor(Color.TRANSPARENT);
        for (int y = 35; y < 45; y++) for (int x = 195; x < 215; x++) small.setPixel(x, y, Color.RED);
        small.setPixel(194, 35, 0x01ff0000); // Feather pixels count as a real edge.
        Bitmap croppedSmall = AssetImageDisplay.cropTransparent(small, pool, false);
        assertEquals(23, croppedSmall.getWidth());
        assertEquals(12, croppedSmall.getHeight());
        assertEquals(1, Color.alpha(croppedSmall.getPixel(1, 1)));
        assertEquals(255, Color.alpha(croppedSmall.getPixel(21, 10)));
        assertEquals(0, Color.alpha(croppedSmall.getPixel(0, 0)));

        Bitmap tall = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        tall.eraseColor(Color.TRANSPARENT);
        for (int y = 25; y < 175; y++) for (int x = 165; x < 175; x++) tall.setPixel(x, y, Color.GREEN);
        tall.setPixel(170, 100, Color.TRANSPARENT); // A real hole must remain transparent.
        Bitmap croppedTall = AssetImageDisplay.cropTransparent(tall, pool, false);
        Bitmap card = AssetImageDisplay.cropTransparent(tall, pool, true);
        assertEquals(28, croppedTall.getWidth());
        assertEquals(168, croppedTall.getHeight());
        assertEquals(0, Color.alpha(croppedTall.getPixel(14, 84)));
        assertEquals(168, card.getWidth());
        assertEquals(168, card.getHeight());

        Bitmap rendered = Bitmap.createBitmap(320, 160, Bitmap.Config.ARGB_8888);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            ImageView view = new ImageView(InstrumentationRegistry.getInstrumentation().getTargetContext());
            view.setScaleType(ImageView.ScaleType.FIT_CENTER);
            view.setImageBitmap(croppedTall);
            view.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(160, View.MeasureSpec.EXACTLY));
            view.layout(0, 0, 320, 160);
            view.draw(new Canvas(rendered));
        });
        int minX = 320, maxX = -1, minY = 160, maxY = -1;
        for (int y = 0; y < 160; y++) for (int x = 0; x < 320; x++) {
            if (Color.alpha(rendered.getPixel(x, y)) == 0) continue;
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
        }
        assertTrue(minY > 0 && maxY < 159 && maxY - minY > 130);
        assertTrue(minX > 140 && maxX < 180);
        small.recycle(); croppedSmall.recycle(); tall.recycle(); croppedTall.recycle(); card.recycle(); rendered.recycle();
    }
}
