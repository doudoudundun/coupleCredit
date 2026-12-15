package com.example.couplecredit.diary;

import android.content.Context;
import android.graphics.Bitmap;
import android.text.TextUtils;
import android.widget.ImageView;

import androidx.annotation.NonNull;

import com.bumptech.glide.Glide;
import com.bumptech.glide.Priority;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.Options;
import com.bumptech.glide.load.data.DataFetcher;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.model.ModelLoader;
import com.bumptech.glide.load.model.ModelLoaderFactory;
import com.bumptech.glide.load.model.MultiModelLoaderFactory;
import com.bumptech.glide.signature.ObjectKey;
import com.example.couplecredit.R;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.UserInfoManager;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.Objects;

public final class DiaryImageLoader {
    private static boolean registered;
    private DiaryImageLoader() { }

    public static void load(ImageView view, String url) {
        if (view == null) return;
        if (TextUtils.isEmpty(url)) {
            Glide.with(view).clear(view);
            view.setImageResource(R.drawable.bg_image_placeholder);
            return;
        }
        Glide.with(view).load(model(view.getContext(), url))
                .placeholder(R.drawable.bg_image_placeholder)
                .error(R.drawable.bg_image_placeholder)
                .skipMemoryCache(true)
                .diskCacheStrategy(DiskCacheStrategy.NONE)
                .into(view);
    }

    public static Bitmap getBitmap(Context context, String url, int width, int height) throws Exception {
        return Glide.with(context.getApplicationContext()).asBitmap()
                .load(model(context, url))
                .skipMemoryCache(true)
                .diskCacheStrategy(DiskCacheStrategy.NONE)
                .submit(width, height)
                .get();
    }

    private static Model model(Context context, String url) {
        register(context);
        return new Model(ApiConfigManager.getBaseUrl(context), url, UserInfoManager.getAccessToken(context));
    }

    private static synchronized void register(Context context) {
        if (registered) return;
        Glide.get(context.getApplicationContext()).getRegistry().prepend(Model.class, InputStream.class, new Factory());
        registered = true;
    }

    private static final class Model {
        final String baseUrl;
        final String mediaUrl;
        final String token;
        Model(String baseUrl, String mediaUrl, String token) {
            this.baseUrl = baseUrl; this.mediaUrl = mediaUrl; this.token = token;
        }
        @Override public boolean equals(Object other) {
            if (!(other instanceof Model)) return false;
            Model that = (Model) other;
            return Objects.equals(baseUrl, that.baseUrl) && Objects.equals(mediaUrl, that.mediaUrl)
                    && Objects.equals(token, that.token);
        }
        @Override public int hashCode() { return Objects.hash(baseUrl, mediaUrl, token); }
        // Never put the bearer token into a cache key's string representation or a log.
        @Override public String toString() { return "DiaryMedia:" + Objects.hash(baseUrl, mediaUrl); }
    }

    private static final class Factory implements ModelLoaderFactory<Model, InputStream> {
        @NonNull @Override public ModelLoader<Model, InputStream> build(@NonNull MultiModelLoaderFactory multiFactory) {
            return new ModelLoader<Model, InputStream>() {
                @Override public boolean handles(@NonNull Model model) { return true; }
                @Override public LoadData<InputStream> buildLoadData(@NonNull Model model, int width,
                        int height, @NonNull Options options) {
                    return new LoadData<>(new ObjectKey(model), new Fetcher(model));
                }
            };
        }
        @Override public void teardown() { }
    }

    private static final class Fetcher implements DataFetcher<InputStream> {
        private final Model model;
        private volatile boolean cancelled;
        private volatile HttpURLConnection connection;
        private InputStream input;
        Fetcher(Model model) { this.model = model; }
        @Override public void loadData(@NonNull Priority priority, @NonNull DataCallback<? super InputStream> callback) {
            try {
                connection = DiaryMediaHttp.open(model.baseUrl, model.mediaUrl, model.token);
                if (cancelled) { cleanup(); callback.onDataReady(null); return; }
                input = connection.getInputStream();
                callback.onDataReady(input);
            } catch (Exception error) {
                cleanup();
                callback.onLoadFailed(error);
            }
        }
        @Override public void cleanup() {
            if (input != null) try { input.close(); } catch (Exception ignored) { }
            if (connection != null) connection.disconnect();
        }
        @Override public void cancel() { cancelled = true; if (connection != null) connection.disconnect(); }
        @NonNull @Override public Class<InputStream> getDataClass() { return InputStream.class; }
        @NonNull @Override public DataSource getDataSource() { return DataSource.REMOTE; }
    }
}
