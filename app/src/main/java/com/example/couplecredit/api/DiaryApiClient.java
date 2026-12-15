package com.example.couplecredit.api;

import android.content.Context;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.List;

public final class DiaryApiClient {
    private DiaryApiClient() { }

    private interface Parser<T> {
        T parse(JsonElement data) throws Exception;
    }

    public static void getContext(Context context, DiaryModels.Callback<DiaryModels.DiaryContext> callback) {
        request(context, "GET", "/api/spaces/current/diary-context", null, data -> {
            if (data == null || data.isJsonNull()) return null;
            JsonObject object = data.getAsJsonObject();
            DiaryModels.DiaryContext result = new DiaryModels.DiaryContext();
            result.spaceId = text(object, "spaceId");
            result.cycleId = text(object, "cycleId");
            result.relationshipVersion = text(object, "relationshipVersion");
            return result;
        }, callback);
    }

    public static void list(Context context, String month, String authorScope, String cursor,
                            DiaryModels.Callback<DiaryModels.Page<DiaryModels.Post>> callback) {
        StringBuilder path = new StringBuilder("/api/diary?limit=20");
        if (month != null && !month.isEmpty()) path.append("&month=").append(ApiEncoding.query(month));
        if (authorScope != null && !authorScope.isEmpty()) path.append("&authorScope=").append(ApiEncoding.query(authorScope));
        if (cursor != null && !cursor.isEmpty()) path.append("&cursor=").append(ApiEncoding.query(cursor));
        request(context, "GET", path.toString(), null, data -> {
            JsonObject object = data.getAsJsonObject();
            DiaryModels.Page<DiaryModels.Post> page = new DiaryModels.Page<>();
            page.nextCursor = text(object, "nextCursor");
            page.hasMore = bool(object, "hasMore");
            page.serverTime = text(object, "serverTime");
            if (object.has("items") && object.get("items").isJsonArray()) {
                for (JsonElement item : object.getAsJsonArray("items")) {
                    page.items.add(post(item.getAsJsonObject(), false));
                }
            }
            return page;
        }, callback);
    }

    public static void detail(Context context, String diaryId,
                              DiaryModels.Callback<DiaryModels.Post> callback) {
        request(context, "GET", "/api/diary/" + ApiEncoding.query(diaryId), null,
                data -> post(data.getAsJsonObject(), true), callback);
    }

    public static void create(Context context, String body, String occurredOn, String moodCode,
                              String moodText, List<String> mediaIds, String idempotencyKey,
                              String relationshipVersion, DiaryModels.Callback<DiaryModels.Post> callback) {
        JsonObject payload = new JsonObject();
        payload.addProperty("body", body);
        payload.addProperty("occurredOn", occurredOn);
        payload.addProperty("moodCode", emptyToNull(moodCode));
        payload.addProperty("moodText", emptyToNull(moodText));
        payload.add("mediaIds", stringArray(mediaIds));
        payload.addProperty("idempotencyKey", idempotencyKey);
        payload.addProperty("relationshipVersion", relationshipVersion);
        request(context, "POST", "/api/diary", payload.toString(),
                data -> post(data.getAsJsonObject(), true), callback);
    }

    public static void update(Context context, String diaryId, String body, String occurredOn,
                              String moodCode, String moodText, List<String> mediaIds, int expectedVersion,
                              DiaryModels.Callback<DiaryModels.Post> callback) {
        JsonObject payload = new JsonObject();
        payload.addProperty("body", body);
        payload.addProperty("occurredOn", occurredOn);
        payload.addProperty("moodCode", emptyToNull(moodCode));
        payload.addProperty("moodText", emptyToNull(moodText));
        payload.add("mediaIds", stringArray(mediaIds));
        payload.addProperty("expectedVersion", expectedVersion);
        request(context, "PATCH", "/api/diary/" + ApiEncoding.query(diaryId), payload.toString(),
                data -> post(data.getAsJsonObject(), true), callback);
    }

    public static void delete(Context context, String diaryId, int expectedVersion, String idempotencyKey,
                              DiaryModels.Callback<JsonElement> callback) {
        JsonObject payload = new JsonObject();
        payload.addProperty("expectedVersion", expectedVersion);
        payload.addProperty("idempotencyKey", idempotencyKey);
        request(context, "DELETE", "/api/diary/" + ApiEncoding.query(diaryId), payload.toString(),
                data -> data, callback);
    }

    public static void comments(Context context, String diaryId, String rootCommentId, String cursor,
                                DiaryModels.Callback<DiaryModels.Page<DiaryModels.Comment>> callback) {
        StringBuilder path = new StringBuilder("/api/diary/").append(ApiEncoding.query(diaryId))
                .append("/comments?limit=20");
        if (rootCommentId != null && !rootCommentId.isEmpty()) {
            path.append("&rootCommentId=").append(ApiEncoding.query(rootCommentId));
        }
        if (cursor != null && !cursor.isEmpty()) path.append("&cursor=").append(ApiEncoding.query(cursor));
        request(context, "GET", path.toString(), null, data -> {
            JsonObject object = data.getAsJsonObject();
            DiaryModels.Page<DiaryModels.Comment> page = new DiaryModels.Page<>();
            page.nextCursor = text(object, "nextCursor");
            page.hasMore = bool(object, "hasMore");
            page.total = integer(object, "total");
            if (object.has("items") && object.get("items").isJsonArray()) {
                for (JsonElement item : object.getAsJsonArray("items")) {
                    page.items.add(comment(item.getAsJsonObject()));
                }
            }
            return page;
        }, callback);
    }

    public static void createComment(Context context, String diaryId, String body, String rootCommentId,
                                     String replyToCommentId, Long replyToUserId, List<String> mediaIds,
                                     String idempotencyKey, DiaryModels.Callback<DiaryModels.Comment> callback) {
        JsonObject payload = new JsonObject();
        payload.addProperty("body", body);
        payload.addProperty("rootCommentId", rootCommentId);
        payload.addProperty("replyToCommentId", replyToCommentId);
        if (replyToUserId != null) payload.addProperty("replyToUserId", replyToUserId);
        payload.add("mediaIds", stringArray(mediaIds));
        payload.addProperty("idempotencyKey", idempotencyKey);
        request(context, "POST", "/api/diary/" + ApiEncoding.query(diaryId) + "/comments",
                payload.toString(), data -> comment(data.getAsJsonObject()), callback);
    }

    public static void setReaction(Context context, String diaryId, String emoji,
                                   DiaryModels.Callback<JsonElement> callback) {
        JsonObject payload = new JsonObject();
        payload.addProperty("emoji", emoji);
        request(context, "PUT", "/api/diary/" + ApiEncoding.query(diaryId) + "/reaction",
                payload.toString(), data -> data, callback);
    }

    public static void removeReaction(Context context, String diaryId,
                                      DiaryModels.Callback<JsonElement> callback) {
        request(context, "DELETE", "/api/diary/" + ApiEncoding.query(diaryId) + "/reaction",
                "{}", data -> data, callback);
    }

    private static <T> void request(Context context, String method, String path, String body,
                                    Parser<T> parser, DiaryModels.Callback<T> callback) {
        AuthApiClient.doRequestInContext(context, AuthApiClient.captureSessionContext(context),
                method, path, body, null, new AuthApiClient.RawCallback() {
                    @Override
                    public void onSuccess(String json) {
                        if (callback == null) return;
                        try {
                            JsonObject envelope = JsonParser.parseString(ApiError.normalizePayload(json)).getAsJsonObject();
                            if (envelope.has("ok") && !envelope.get("ok").isJsonNull()
                                    && !envelope.get("ok").getAsBoolean()) {
                                callback.onError(ApiError.parse(200, json));
                                return;
                            }
                            JsonElement data = envelope.has("data") ? envelope.get("data") : null;
                            callback.onSuccess(parser.parse(data));
                        } catch (Exception error) {
                            callback.onError(ApiError.plain(200, "小记响应解析失败"));
                        }
                    }

                    @Override
                    public void onError(ApiError error) {
                        if (callback != null) callback.onError(error);
                    }

                    @Override
                    public void onError(String message) {
                        if (callback != null) callback.onError(ApiError.plain(-1, message));
                    }
                });
    }

    private static DiaryModels.Post post(JsonObject object, boolean detail) {
        DiaryModels.Post post = new DiaryModels.Post();
        post.id = text(object, "id");
        post.body = text(object, "body");
        post.occurredOn = text(object, "occurredOn");
        post.moodCode = text(object, "moodCode");
        post.moodText = text(object, "moodText");
        post.createdAt = text(object, "createdAt");
        post.updatedAt = text(object, "updatedAt");
        post.edited = bool(object, "edited");
        post.version = integer(object, "version");
        if (post.version <= 0) post.version = 1;
        post.commentCount = integer(object, "commentCount");
        post.author = author(object.getAsJsonObject("author"));
        if (object.has("media") && object.get("media").isJsonArray()) {
            for (JsonElement item : object.getAsJsonArray("media")) post.media.add(media(item.getAsJsonObject()));
        }
        post.canEdit = bool(object, "canEdit");
        post.canDelete = bool(object, "canDelete");
        post.canComment = bool(object, "canComment");
        if (object.has("reaction") && object.get("reaction").isJsonObject()) {
            JsonObject reaction = object.getAsJsonObject("reaction");
            post.reactionMine = text(reaction, "mine");
            post.reactionPartner = text(reaction, "partner");
        }
        post.partnerSeenAt = text(object, "partnerSeenAt");
        if (object.has("lastComment") && object.get("lastComment").isJsonObject()) {
            JsonObject last = object.getAsJsonObject("lastComment");
            post.lastCommentNickname = text(last, "nickname");
            post.lastCommentPreview = text(last, "preview");
            post.lastCommentHasImage = bool(last, "hasImage");
        }
        return post;
    }

    private static DiaryModels.Comment comment(JsonObject object) {
        DiaryModels.Comment comment = new DiaryModels.Comment();
        comment.id = text(object, "id");
        comment.body = text(object, "body");
        comment.author = author(object.getAsJsonObject("author"));
        comment.createdAt = text(object, "createdAt");
        comment.version = integer(object, "version");
        if (comment.version <= 0) comment.version = 1;
        comment.rootCommentId = nullableText(object, "rootCommentId");
        comment.replyToCommentId = nullableText(object, "replyToCommentId");
        comment.replyToUserId = longValue(object, "replyToUserId");
        comment.deleted = "deleted".equals(text(object, "status")) || bool(object, "deleted");
        comment.replyCount = integer(object, "replyCount");
        if (object.has("replyTo") && object.get("replyTo").isJsonObject()) {
            comment.replyToName = text(object.getAsJsonObject("replyTo"), "nickname");
        }
        if (object.has("replies") && object.get("replies").isJsonArray()) {
            for (JsonElement item : object.getAsJsonArray("replies")) {
                comment.replies.add(comment(item.getAsJsonObject()));
            }
        }
        if (object.has("media") && object.get("media").isJsonArray()) {
            for (JsonElement item : object.getAsJsonArray("media")) comment.media.add(media(item.getAsJsonObject()));
        }
        return comment;
    }

    private static DiaryModels.Author author(JsonObject object) {
        DiaryModels.Author author = new DiaryModels.Author();
        if (object == null) return author;
        author.id = longValue(object, "id");
        author.nickname = text(object, "nickname");
        author.avatarUrl = text(object, "avatarUrl");
        return author;
    }

    private static DiaryModels.Media media(JsonObject object) {
        DiaryModels.Media media = new DiaryModels.Media();
        media.mediaId = text(object, "mediaId");
        if (media.mediaId.isEmpty()) media.mediaId = text(object, "id");
        media.url = text(object, "url");
        media.thumbnailUrl = text(object, "thumbnailUrl");
        media.width = integer(object, "width");
        media.height = integer(object, "height");
        return media;
    }

    private static JsonArray stringArray(List<String> values) {
        JsonArray array = new JsonArray();
        if (values != null) for (String value : values) if (value != null) array.add(value);
        return array;
    }

    private static String emptyToNull(String value) {
        return value == null || value.trim().isEmpty() ? null : value;
    }

    private static String text(JsonObject object, String name) {
        String value = nullableText(object, name);
        return value == null ? "" : value;
    }

    private static String nullableText(JsonObject object, String name) {
        if (object == null || !object.has(name) || object.get(name).isJsonNull()
                || !object.get(name).isJsonPrimitive()) return null;
        return object.get(name).getAsString();
    }

    private static boolean bool(JsonObject object, String name) {
        return object != null && object.has(name) && !object.get(name).isJsonNull()
                && object.get(name).isJsonPrimitive() && object.get(name).getAsBoolean();
    }

    private static int integer(JsonObject object, String name) {
        try {
            return object != null && object.has(name) && !object.get(name).isJsonNull()
                    ? object.get(name).getAsInt() : 0;
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static long longValue(JsonObject object, String name) {
        try {
            return object != null && object.has(name) && !object.get(name).isJsonNull()
                    ? object.get(name).getAsLong() : 0L;
        } catch (Exception ignored) {
            return 0L;
        }
    }
}
