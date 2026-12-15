package com.example.couplecredit.utils;

import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;

import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.RequestManager;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.transition.Transition;

/** One food image download; retrying it never repeats food analysis. Main-thread only. */
public final class FoodImageRequest {
    public static final int NETWORK_TIMEOUT_MS = 15000;
    public enum State { LOADING, LOADED, FAILED, CANCELLED }
    public interface Listener {
        void onStateChanged(FoodImageRequest request, State state, Bitmap bitmap);
    }

    private final RequestManager manager;
    private final RequestBuilder<Bitmap> builder;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable automaticRetry = this::startAttempt;
    private CustomTarget<Bitmap> target;
    private State state = State.CANCELLED;
    private boolean started;
    private boolean cancelled;
    private boolean automaticRetryUsed;

    public FoodImageRequest(RequestManager manager, RequestBuilder<Bitmap> builder, Listener listener) {
        this.manager = manager;
        this.builder = builder.clone().timeout(NETWORK_TIMEOUT_MS);
        this.listener = listener;
    }

    public State getState() { return state; }

    public void start() {
        if (started || cancelled) return;
        started = true;
        startAttempt();
    }

    /** A user action retries only a terminal failure, with no extra automatic retry. */
    public boolean retryFailed() {
        if (state != State.FAILED || cancelled) return false;
        startAttempt();
        return true;
    }

    private void startAttempt() {
        if (cancelled) return;
        CustomTarget<Bitmap> old = target;
        target = new CustomTarget<Bitmap>() {
            private boolean current() { return !cancelled && target == this; }
            @Override public void onResourceReady(Bitmap bitmap, Transition<? super Bitmap> transition) {
                if (!current()) return;
                state = State.LOADED;
                listener.onStateChanged(FoodImageRequest.this, state, bitmap);
            }
            @Override public void onLoadFailed(Drawable drawable) {
                if (!current()) return;
                if (!automaticRetryUsed) {
                    automaticRetryUsed = true;
                    // Glide forbids starting/clearing requests within a target callback.
                    handler.postDelayed(automaticRetry, 600);
                } else {
                    state = State.FAILED;
                }
                listener.onStateChanged(FoodImageRequest.this, state, null);
            }
            @Override public void onLoadCleared(Drawable drawable) { }
        };
        if (old != null) manager.clear(old);
        state = State.LOADING;
        listener.onStateChanged(this, state, null);
        if (!cancelled) builder.clone().into(target);
    }

    public void cancel() {
        if (cancelled) return;
        cancelled = true;
        state = State.CANCELLED;
        handler.removeCallbacks(automaticRetry);
        CustomTarget<Bitmap> old = target;
        target = null;
        // Also safe if the owner is removed during a Glide completion callback.
        if (old != null) handler.post(() -> manager.clear(old));
    }
}
