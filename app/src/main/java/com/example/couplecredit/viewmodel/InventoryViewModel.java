package com.example.couplecredit.viewmodel;

import android.app.Application;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.utils.DataLocalCache;
import com.example.couplecredit.utils.InventoryUtils;
import com.example.couplecredit.utils.DateTimeUtils;
import com.example.couplecredit.utils.UserInfoManager;
import com.google.gson.Gson;

import java.util.ArrayList;
import java.util.List;

public class InventoryViewModel extends AndroidViewModel {

    public static class InventoryItem {
        public int id;
        public int userId;
        public Integer relationshipId;
        public String name;
        public String category;
        public String imageUrl;
        public double quantity;
        public String unit;
        public double threshold;
        public String expirationMode;
        public String expirationDate;
        public String productionDate;
        public Integer shelfLifeDays;
        public String createdAt;
        public String updatedAt;
        public String lastConsumedAt;
        public String note;
        public String aiImagePrompt;
        public boolean isLowStock;
        public boolean isExpiring;
        public boolean isExpired;
        public String lastActionLabel;

        public boolean isLowStock() {
            return isLowStock || quantity <= threshold;
        }
    }

    private final List<InventoryItem> inventoryList = new ArrayList<>();
    private final List<InventoryItem> lowStockList = new ArrayList<>();
    private final List<InventoryItem> recentActivityList = new ArrayList<>();
    private Integer cachedRelationshipId = null;

    private final MutableLiveData<Integer> dataVersion = new MutableLiveData<>(0);
    private final MutableLiveData<String> errorMessage = new MutableLiveData<>();
    private final MutableLiveData<Boolean> loading = new MutableLiveData<>(false);

    public InventoryViewModel(@NonNull Application application) {
        super(application);
    }

    public List<InventoryItem> getInventoryList() { return inventoryList; }
    public List<InventoryItem> getLowStockList() { return lowStockList; }
    public List<InventoryItem> getRecentActivityList() { return recentActivityList; }
    public Integer getCachedRelationshipId() { return cachedRelationshipId; }

    public LiveData<Integer> getDataVersion() { return dataVersion; }
    public LiveData<String> getErrorMessage() { return errorMessage; }
    public LiveData<Boolean> getLoading() { return loading; }

    public boolean hasData() { return !inventoryList.isEmpty(); }

    public void clearError() { errorMessage.setValue(null); }

    private static final String CACHE_KEY_PREFIX = "inventory_";
    private final Gson gson = new Gson();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    /** 服务端已经给出过权威结果（包括「确实没有物资」的空结果），缓存不再参与还原。 */
    private boolean serverResponseReceived;
    /** 已经发起过缓存还原的用户；同一用户的缓存只需读一次。 */
    private int cacheHydratedUserId = Integer.MIN_VALUE;
    /** 上一次加载所属的用户，用于识别账号切换。 */
    private int lastLoadedUserId = Integer.MIN_VALUE;

    public void loadData() {
        if (!UserInfoManager.isUserLoggedIn(getApplication())) {
            inventoryList.clear();
            lowStockList.clear();
            recentActivityList.clear();
            dataVersion.postValue(dataVersion.getValue() + 1);
            return;
        }

        int userId = UserInfoManager.getCurrentUserId(getApplication());

        if (userId != lastLoadedUserId) {
            // 换了账号：上一个账号的权威结果和缓存都不再属于当前用户。
            lastLoadedUserId = userId;
            serverResponseReceived = false;
            cacheHydratedUserId = Integer.MIN_VALUE;
        }

        if (inventoryList.isEmpty()) {
            hydrateCacheOffMainThread(userId);
        }

        loading.postValue(true);
        InventoryUtils.loadInventory(getApplication(), new InventoryUtils.InventoryLoadCallback() {
            @Override
            public void onSuccess(AuthApiModels.InventoryListResponse response) {
                serverResponseReceived = true;
                applyResponse(response);
                DataLocalCache.put(getApplication(), CACHE_KEY_PREFIX + userId, gson.toJson(response));
                loading.postValue(false);
                dataVersion.postValue(dataVersion.getValue() + 1);
            }

            @Override
            public void onError(String error) {
                loading.postValue(false);
                errorMessage.postValue(error);
            }
        });
    }

    /**
     * 缓存只是「这次进页面时本地还有一份旧清单」的兜底，服务端响应始终是权威结果，
     * 所以它从不单独渲染。它读的是整份 SharedPreferences XML 加整包 JSON，原先落在
     * 主线程、正好压住「记账 → 物资」那一帧，现在整体挪到工作线程，解析完再回主线程。
     *
     * <p>工作线程回来时界面状态可能已经变了，落库前必须再确认一次：期间服务端是否已经
     * 返回（哪怕是空结果）、账号是否已经切换、列表是否已经被填上。任何一条成立都丢弃
     * 这份迟到的缓存，否则空响应会被旧缓存复活、或把上一个账号的物资套到当前账号。</p>
     */
    private void hydrateCacheOffMainThread(final int userId) {
        if (cacheHydratedUserId == userId) return;
        cacheHydratedUserId = userId;

        final Context appContext = getApplication();
        final String key = CACHE_KEY_PREFIX + userId;
        new Thread(() -> {
            final AuthApiModels.InventoryListResponse cached;
            try {
                String json = DataLocalCache.get(appContext, key);
                cached = json == null
                        ? null : new Gson().fromJson(json, AuthApiModels.InventoryListResponse.class);
            } catch (Exception ignored) {
                return;
            }
            if (cached == null) return;
            mainHandler.post(() -> applyCachedResponseIfStillValid(userId, cached));
        }, "inventory-cache-hydrate").start();
    }

    private void applyCachedResponseIfStillValid(int userId, AuthApiModels.InventoryListResponse cached) {
        boolean applicable = isCachedResponseStillApplicable(serverResponseReceived,
                inventoryList.isEmpty(), userId,
                UserInfoManager.getCurrentUserId(getApplication()));
        if (!applicable) return;
        applyResponse(cached);
        // 缓存现在异步到达，必须显式通知视图；离线时不会再有网络成功回调来触发绘制。
        dataVersion.setValue(dataVersion.getValue() + 1);
    }

    /**
     * 迟到的缓存结果能否落到现在这份列表上。四个闸门任一不成立都必须丢弃：
     * 期间服务端已经返回（哪怕是空结果）、列表已经不空、或者账号已经不是发起时的账号。
     */
    static boolean isCachedResponseStillApplicable(boolean serverResponseReceived,
                                                   boolean listEmpty,
                                                   int cachedUserId,
                                                   int currentUserId) {
        return !serverResponseReceived && listEmpty && cachedUserId == currentUserId;
    }

    private void applyResponse(AuthApiModels.InventoryListResponse response) {
        inventoryList.clear();
        lowStockList.clear();
        recentActivityList.clear();

        if (response != null && response.data != null) {
            cachedRelationshipId = response.data.relationshipId;
            if (response.data.items != null) {
                for (AuthApiModels.InventoryItemData d : response.data.items) {
                    InventoryItem item = fromApi(d);
                    inventoryList.add(item);
                    if (item.isLowStock()) lowStockList.add(item);
                    recentActivityList.add(item);
                }
            }
        }

        if (recentActivityList.size() > 8) {
            recentActivityList.subList(8, recentActivityList.size()).clear();
        }
    }

    private InventoryItem fromApi(AuthApiModels.InventoryItemData d) {
        InventoryItem item = new InventoryItem();
        item.id = d.inventoryId;
        item.userId = d.userId;
        item.relationshipId = d.relationshipId;
        item.name = d.name;
        item.category = d.category;
        item.imageUrl = d.imageUrl;
        item.quantity = d.quantity;
        item.unit = d.unit;
        item.threshold = d.threshold;
        item.expirationMode = d.expirationMode;
        item.expirationDate = d.expirationDate;
        item.productionDate = d.productionDate;
        item.shelfLifeDays = d.shelfLifeDays;
        item.createdAt = normalizeDateTime(d.createdAt);
        item.updatedAt = normalizeDateTime(d.updatedAt);
        item.lastConsumedAt = normalizeDateTime(d.lastConsumedAt);
        item.note = d.note;
        item.aiImagePrompt = d.aiImagePrompt;
        item.isLowStock = item.quantity <= item.threshold;
        item.isExpiring = d.isExpiring;
        item.isExpired = d.isExpired;
        item.lastActionLabel = resolveActionLabel(item);
        return item;
    }

    private String normalizeDateTime(String value) {
        return DateTimeUtils.normalizeDateTimeToUtc8(value);
    }

    private String resolveActionLabel(InventoryItem item) {
        if (item.lastConsumedAt != null && !item.lastConsumedAt.isEmpty()) return "消耗";
        if (item.updatedAt != null && item.createdAt != null && !item.updatedAt.equals(item.createdAt)) return "更新";
        return "新增";
    }
}
