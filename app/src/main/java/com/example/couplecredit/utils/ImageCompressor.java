package com.example.couplecredit.utils;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class ImageCompressor {

    public interface CompressCallback {
        void onComplete(byte[] compressedBytes);
    }

    private static final AtomicInteger THREAD_COUNTER = new AtomicInteger(1);
    private static final ExecutorService COMPRESS_EXECUTOR = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "CoupleCredit-ImgCompress-" + THREAD_COUNTER.getAndIncrement());
        thread.setDaemon(true);
        return thread;
    });
    private static volatile Handler mainHandler;

    private static Handler mainHandler() {
        Handler handler = mainHandler;
        if (handler == null) {
            handler = new Handler(Looper.getMainLooper());
            mainHandler = handler;
        }
        return handler;
    }

    /**
     * 在后台 IO 线程执行图片降采样、EXIF 方向校正与 JPEG 压缩，并在主线程回调结果。
     */
    public static void compressAsync(Context context, Uri imageUri, int maxDimension, int quality, CompressCallback callback) {
        if (context == null || imageUri == null) {
            if (callback != null) {
                mainHandler().post(() -> callback.onComplete(null));
            }
            return;
        }
        final Context appContext = context.getApplicationContext();
        COMPRESS_EXECUTOR.execute(() -> {
            byte[] bytes = compress(appContext, imageUri, maxDimension, quality);
            if (callback != null) {
                mainHandler().post(() -> callback.onComplete(bytes));
            }
        });
    }

    public static byte[] compress(Context context, Uri imageUri, int maxDimension, int quality) {
        if (context == null || imageUri == null) return null;
        try (InputStream is = context.getContentResolver().openInputStream(imageUri)) {
            if (is == null) return null;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(is, null, options);
            if (options.outWidth <= 0 || options.outHeight <= 0) return null;

            int inSampleSize = 1;
            if (options.outHeight > maxDimension || options.outWidth > maxDimension) {
                int halfHeight = options.outHeight / 2;
                int halfWidth = options.outWidth / 2;
                while ((halfHeight / inSampleSize) >= maxDimension
                        && (halfWidth / inSampleSize) >= maxDimension) {
                    inSampleSize *= 2;
                }
            }

            Bitmap bitmap;
            try (InputStream is2 = context.getContentResolver().openInputStream(imageUri)) {
                if (is2 == null) return null;
                options.inJustDecodeBounds = false;
                options.inSampleSize = inSampleSize;
                bitmap = BitmapFactory.decodeStream(is2, null, options);
            }
            if (bitmap == null) return null;

            try {
                int orientation = readExifOrientation(context, imageUri);
                Matrix matrix = buildExifMatrix(orientation);
                float widthScale = (float) maxDimension / bitmap.getWidth();
                float heightScale = (float) maxDimension / bitmap.getHeight();
                float scale = Math.min(1f, Math.min(widthScale, heightScale));
                if (scale < 1f) {
                    matrix.postScale(scale, scale);
                }
                if (!matrix.isIdentity()) {
                    Bitmap transformed = Bitmap.createBitmap(
                            bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
                    if (transformed != bitmap) {
                        bitmap.recycle();
                        bitmap = transformed;
                    }
                }

                ByteArrayOutputStream baos = new ByteArrayOutputStream(
                        Math.max(16 * 1024, bitmap.getWidth() * bitmap.getHeight() / 4));
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, baos);
                return baos.toByteArray();
            } finally {
                if (!bitmap.isRecycled()) {
                    bitmap.recycle();
                }
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static int readExifOrientation(Context context, Uri imageUri) {
        try (InputStream stream = context.getContentResolver().openInputStream(imageUri)) {
            if (stream != null) {
                return new ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            }
        } catch (Exception ignored) {
            // 无 EXIF 信息或格式不支持时保持原方向
        }
        return ExifInterface.ORIENTATION_NORMAL;
    }

    private static Matrix buildExifMatrix(int orientation) {
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                matrix.setScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                matrix.setRotate(180f);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                matrix.setScale(1f, -1f);
                break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                matrix.setRotate(90f);
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_90:
                matrix.setRotate(90f);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                matrix.setRotate(-90f);
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                matrix.setRotate(-90f);
                break;
            default:
                break;
        }
        return matrix;
    }
}
