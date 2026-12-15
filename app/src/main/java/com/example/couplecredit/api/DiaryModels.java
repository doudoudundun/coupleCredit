package com.example.couplecredit.api;

import java.util.ArrayList;
import java.util.List;

public final class DiaryModels {
    private DiaryModels() { }

    public static final class DiaryContext {
        public String spaceId;
        public String cycleId;
        public String relationshipVersion;
    }

    public static final class Author {
        public long id;
        public String nickname = "";
        public String avatarUrl = "";
    }

    public static final class Media {
        public String mediaId = "";
        public String url = "";
        public String thumbnailUrl = "";
        public int width;
        public int height;
    }

    public static final class Comment {
        public String id = "";
        public String body = "";
        public Author author = new Author();
        public String createdAt = "";
        public int version = 1;
        public String rootCommentId;
        public String replyToCommentId;
        public long replyToUserId;
        public String replyToName = "";
        public boolean deleted;
        public int replyCount;
        public final List<Comment> replies = new ArrayList<>();
        public final List<Media> media = new ArrayList<>();
    }

    public static final class Post {
        public String id = "";
        public String body = "";
        public String occurredOn = "";
        public String moodCode = "";
        public String moodText = "";
        public String createdAt = "";
        public String updatedAt = "";
        public boolean edited;
        public int version = 1;
        public int commentCount;
        public Author author = new Author();
        public final List<Media> media = new ArrayList<>();
        public boolean canEdit;
        public boolean canDelete;
        public boolean canComment;
        public String reactionMine = "";
        public String reactionPartner = "";
        public String partnerSeenAt = "";
        public String lastCommentNickname = "";
        public String lastCommentPreview = "";
        public boolean lastCommentHasImage;
    }

    public static final class Page<T> {
        public final List<T> items = new ArrayList<>();
        public String nextCursor = "";
        public boolean hasMore;
        public String serverTime = "";
        public int total;
    }

    public interface Callback<T> {
        void onSuccess(T value);
        void onError(ApiError error);
    }
}
