package com.example.couplecredit.api;

import android.content.Context;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.Collections;

public final class DiaryMediaApiClient {
    private DiaryMediaApiClient() { }

    public static void upload(Context context, String purpose, String relationshipVersion,
                              byte[] bytes, String mime, DiaryModels.Callback<DiaryModels.Media> callback) {
        if (bytes == null || bytes.length == 0) {
            callback.onError(ApiError.plain(-1, "图片读取失败"));
            return;
        }
        JsonObject payload = new JsonObject();
        payload.addProperty("purpose", purpose);
        payload.addProperty("relationshipVersion", relationshipVersion);
        payload.addProperty("size", bytes.length);
        payload.addProperty("mime", mime);
        call(context, "POST", "/api/diary-media/uploads", payload.toString(), null, new AuthApiClient.RawCallback() {
            @Override
            public void onSuccess(String json) {
                try {
                    JsonObject data = dataObject(json);
                    String mediaId = text(data, "mediaId");
                    String uploadUrl = text(data, "uploadUrl");
                    raw(context, mediaId, uploadUrl, bytes, mime, callback);
                } catch (Exception error) {
                    callback.onError(ApiError.plain(200, "上传会话响应解析失败"));
                }
            }

            @Override
            public void onError(ApiError error) {
                callback.onError(error);
            }

            @Override
            public void onError(String message) {
                callback.onError(ApiError.plain(-1, message));
            }
        });
    }

    private static void raw(Context context, String mediaId, String uploadUrl, byte[] bytes,
                            String mime, DiaryModels.Callback<DiaryModels.Media> callback) {
        ApiCallChannel.Multipart multipart = new ApiCallChannel.Multipart(bytes, "file",
                "diary_" + System.currentTimeMillis() + suffix(mime), mime, Collections.emptyMap());
        call(context, "POST", uploadUrl, null, multipart, new AuthApiClient.RawCallback() {
            @Override
            public void onSuccess(String json) {
                complete(context, mediaId, callback);
            }

            @Override
            public void onError(ApiError error) {
                callback.onError(error);
            }

            @Override
            public void onError(String message) {
                callback.onError(ApiError.plain(-1, message));
            }
        });
    }

    private static void complete(Context context, String mediaId,
                                 DiaryModels.Callback<DiaryModels.Media> callback) {
        call(context, "POST", "/api/diary-media/" + ApiEncoding.query(mediaId) + "/complete",
                "{}", null, new AuthApiClient.RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        try {
                            JsonObject data = dataObject(json);
                            DiaryModels.Media media = new DiaryModels.Media();
                            media.mediaId = text(data, "mediaId");
                            media.url = text(data, "url");
                            media.thumbnailUrl = text(data, "thumbnailUrl");
                            media.width = data.has("width") && !data.get("width").isJsonNull()
                                    ? data.get("width").getAsInt() : 0;
                            media.height = data.has("height") && !data.get("height").isJsonNull()
                                    ? data.get("height").getAsInt() : 0;
                            callback.onSuccess(media);
                        } catch (Exception error) {
                            callback.onError(ApiError.plain(200, "图片确认响应解析失败"));
                        }
                    }

                    @Override
                    public void onError(ApiError error) {
                        callback.onError(error);
                    }

                    @Override
                    public void onError(String message) {
                        callback.onError(ApiError.plain(-1, message));
                    }
                });
    }

    private static void call(Context context, String method, String path, String body,
                             ApiCallChannel.Multipart multipart, AuthApiClient.RawCallback callback) {
        AuthApiClient.doRequestInContext(context, AuthApiClient.captureSessionContext(context),
                method, path, body, 120_000, null, multipart, callback);
    }

    private static JsonObject dataObject(String json) throws Exception {
        JsonObject envelope = JsonParser.parseString(ApiError.normalizePayload(json)).getAsJsonObject();
        if (envelope.has("ok") && !envelope.get("ok").isJsonNull()
                && !envelope.get("ok").getAsBoolean()) throw new IllegalStateException("upload failed");
        JsonElement data = envelope.get("data");
        if (data == null || !data.isJsonObject()) throw new IllegalStateException("missing data");
        return data.getAsJsonObject();
    }

    private static String text(JsonObject object, String name) {
        return object.has(name) && !object.get(name).isJsonNull()
                ? object.get(name).getAsString() : "";
    }

    private static String suffix(String mime) {
        if ("image/png".equals(mime)) return ".png";
        if ("image/webp".equals(mime)) return ".webp";
        return ".jpg";
    }
}
