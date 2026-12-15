package com.example.couplecredit.api;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import com.example.couplecredit.utils.ImageCompressor;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class AvatarUploadApi {
    private static final String TAG = "AvatarUploadApi";
    private static final AtomicInteger THREAD_COUNTER = new AtomicInteger(1);
    private static final ExecutorService executor = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "CoupleCredit-Avatar-" + THREAD_COUNTER.getAndIncrement());
        thread.setDaemon(true);
        return thread;
    });

    public interface AvatarUploadCallback {
        void onUploadSuccess(String avatarUrl, String avatarStatus);
        void onUploadError(String error);
    }

    public interface UploadCallback {
        void onSuccess(String avatarUrl, String avatarStatus);
        void onError(String error);
    }

    public interface AvatarUrlCallback {
        void onSuccess(String avatarUrl);
        void onError(String error);
    }

    public static void uploadAvatar(Context context, int userId, Uri imageUri, AvatarUploadCallback callback) {
        final Context appContext = context.getApplicationContext();
        executor.execute(() -> {
            try {
                byte[] compressedBytes = ImageCompressor.compress(appContext, imageUri, 512, 80);
                InputStream compressed = compressedBytes != null ? new ByteArrayInputStream(compressedBytes) : null;
                if (compressed == null) {
                    if (callback != null) callback.onUploadError("图片压缩失败");
                    return;
                }

                String fileName = "avatar_" + userId + "_" + System.currentTimeMillis() + ".jpg";
                AuthApiClient.uploadImage(appContext, compressed, fileName, new AuthApiClient.ImageUploadCallback() {
                    @Override public void onSuccess(String imageUrl) {
                        AuthApiClient.updateAvatar(appContext, userId, imageUrl, new AuthApiClient.AvatarUpdateCallback() {
                            @Override public void onSuccess(String avatarStatus, String message) {
                                Log.d(TAG, "Avatar uploaded and saved: " + imageUrl + " status=" + avatarStatus);
                                if (callback != null) callback.onUploadSuccess(imageUrl, avatarStatus);
                            }
                            @Override public void onError(String e) {
                                Log.w(TAG, "Avatar uploaded but profile update failed: " + e);
                                if (callback != null) callback.onUploadError("头像资料保存失败: " + e);
                            }
                        });
                    }
                    @Override public void onError(String e) {
                        Log.e(TAG, "Avatar upload failed: " + e);
                        if (callback != null) callback.onUploadError(e);
                    }
                });
            } catch (Exception e) {
                Log.e(TAG, "Failed to upload avatar", e);
                if (callback != null) callback.onUploadError("上传失败: " + e.getMessage());
            }
        });
    }

    public static void uploadAvatar(Context context, int userId, Uri imageUri, UploadCallback callback) {
        uploadAvatar(context, userId, imageUri, new AvatarUploadCallback() {
            @Override public void onUploadSuccess(String avatarUrl, String avatarStatus) {
                if (callback != null) callback.onSuccess(avatarUrl, avatarStatus);
            }
            @Override public void onUploadError(String error) {
                if (callback != null) callback.onError(error);
            }
        });
    }

    public void getAvatarUrl(Context context, int userId, AvatarUrlCallback callback) {
        AuthApiClient.getUserProfile(context, userId, new AuthApiClient.ProfileCallback() {
            @Override
            public void onSuccess(AuthApiModels.UserProfileData profile) {
                if (callback != null) callback.onSuccess(profile != null ? profile.avatarUrl : null);
            }

            @Override
            public void onError(String e) {
                if (callback != null) callback.onError(e);
            }
        });
    }

}
