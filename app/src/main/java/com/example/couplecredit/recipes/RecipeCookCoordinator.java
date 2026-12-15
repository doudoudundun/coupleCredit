package com.example.couplecredit.recipes;

import android.content.Context;

import com.example.couplecredit.api.ApiError;
import com.example.couplecredit.api.RecipeCookApiClient;
import com.example.couplecredit.api.RecipeCookModels;

/** Orders local durable transitions before HTTP and before delivering callbacks to any Activity. */
public final class RecipeCookCoordinator {
    private RecipeCookCoordinator() { }

    public interface Transport {
        void cook(RecipeCookScope scope, int recipeId, String key,
                  java.util.Map<String, Integer> choices, RecipeCookApiClient.Callback callback);
    }

    public static void submit(Context context, RecipeCookIntentStore store, RecipeCookScope scope,
                              int recipeId, RecipeCookApiClient.Callback callback) {
        if (context == null || scope == null || !scope.matchesCurrent(context)) {
            if (callback != null) callback.onError(ApiError.plain(409, "做饭范围已改变，请重新加载"));
            return;
        }
        Context app = context.getApplicationContext();
        submit(store, scope, recipeId,
                (owner, id, key, choices, receipt) -> RecipeCookApiClient.cook(app, owner, id, key, choices, receipt),
                callback);
    }

    /** Injectable transport is also the behavioral acceptance seam; tests never write to a server. */
    public static void submit(RecipeCookIntentStore store, RecipeCookScope scope, int recipeId,
                              Transport transport, RecipeCookApiClient.Callback callback) {
        final RecipeCookIntentStore.Intent intent;
        try {
            RecipeCookIntentStore.Intent existing = store.prepare(scope, recipeId);
            if (existing.state == RecipeCookIntentStore.State.SUCCEEDED) {
                if (callback != null) callback.onSuccess(existing.result);
                return;
            }
            intent = store.markSubmitting(scope, existing.key);
        } catch (RuntimeException invalid) {
            if (callback != null) callback.onError(ApiError.plain(422, invalid.getMessage()));
            return;
        }
        try {
            transport.cook(scope, recipeId, intent.key, intent.choices, new RecipeCookApiClient.Callback() {
                @Override public void onSuccess(RecipeCookModels.Result result) {
                    try {
                        store.markSucceeded(scope, intent.key, result);
                    } catch (RuntimeException persistenceFailure) {
                        if (callback != null) callback.onError(ApiError.transport(
                                "已收到完成回执，但本地记录保存失败；请保留原请求核对结果"));
                        return;
                    }
                    if (callback != null) callback.onSuccess(result);
                }

                @Override public void onError(ApiError error) {
                    try {
                        store.markFailed(scope, intent.key, error);
                    } catch (RuntimeException persistenceFailure) {
                        if (callback != null) callback.onError(ApiError.transport(
                                "烹饪状态无法保存，请保留原请求并核对库存和用餐记录"));
                        return;
                    }
                    if (callback != null) callback.onError(error);
                }
            });
        } catch (RuntimeException transportFailure) {
            ApiError error = ApiError.transport(transportFailure.getMessage());
            try { store.markFailed(scope, intent.key, error); } catch (RuntimeException ignored) { }
            if (callback != null) callback.onError(error);
        }
    }
}
