package com.example.couplecredit.utils;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 本地 JSON 缓存：按 key 分文件存放在应用 cacheDir（不进入云备份、不加载整张巨型 SharedPreferences XML），
 * 搭配有界内存 LRU 与磁盘文件数量上限；读取旧版 SharedPreferences 数据时自动向后兼容并迁移清理。
 */
public class DataLocalCache {
    private static final String TAG = "DataLocalCache";
    private static final String LEGACY_PREFS_NAME = "data_local_cache";
    private static final String CACHE_DIR_NAME = "data_local_cache";
    private static final int MEMORY_LRU_CAPACITY = 24;
    static final int DEFAULT_DISK_LRU_MAX_FILES = 64;

    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "CoupleCredit-CacheIO");
        thread.setDaemon(true);
        return thread;
    });

    private static final Object MEM_LOCK = new Object();
    private static final LinkedHashMap<String, String> MEMORY_LRU =
            new LinkedHashMap<String, String>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > MEMORY_LRU_CAPACITY;
                }
            };

    public static void put(Context context, String key, String json) {
        if (context == null || key == null || key.isEmpty()) return;
        if (json == null) {
            remove(context, key);
            return;
        }
        final Context appContext = context.getApplicationContext();
        synchronized (MEM_LOCK) {
            MEMORY_LRU.put(key, json);
        }
        IO_EXECUTOR.execute(() -> {
            try {
                FileCacheStore store = new FileCacheStore(cacheDir(appContext), DEFAULT_DISK_LRU_MAX_FILES);
                store.put(key, json);
                // 清理旧版 SharedPreferences 同 key，逐步瘦身旧 XML
                SharedPreferences legacy = appContext.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE);
                if (legacy.contains(key)) {
                    legacy.edit().remove(key).apply();
                }
            } catch (Exception e) {
                Log.e(TAG, "Failed to write cache: " + key, e);
            }
        });
    }

    public static String get(Context context, String key) {
        if (context == null || key == null || key.isEmpty()) return null;
        synchronized (MEM_LOCK) {
            String memHit = MEMORY_LRU.get(key);
            if (memHit != null) {
                return memHit;
            }
        }
        final Context appContext = context.getApplicationContext();
        try {
            FileCacheStore store = new FileCacheStore(cacheDir(appContext), DEFAULT_DISK_LRU_MAX_FILES);
            String diskHit = store.get(key);
            if (diskHit != null) {
                synchronized (MEM_LOCK) {
                    MEMORY_LRU.put(key, diskHit);
                }
                return diskHit;
            }
            // 向后兼容：老版本 SharedPreferences 中若有历史缓存，读出并异步迁移到分文件目录
            SharedPreferences legacy = appContext.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE);
            String legacyHit = legacy.getString(key, null);
            if (legacyHit != null) {
                put(appContext, key, legacyHit);
                return legacyHit;
            }
            return null;
        } catch (Exception e) {
            Log.e(TAG, "Failed to read cache: " + key, e);
            return null;
        }
    }

    public static void remove(Context context, String key) {
        if (context == null || key == null || key.isEmpty()) return;
        synchronized (MEM_LOCK) {
            MEMORY_LRU.remove(key);
        }
        final Context appContext = context.getApplicationContext();
        IO_EXECUTOR.execute(() -> {
            try {
                new FileCacheStore(cacheDir(appContext), DEFAULT_DISK_LRU_MAX_FILES).remove(key);
                SharedPreferences legacy = appContext.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE);
                if (legacy.contains(key)) {
                    legacy.edit().remove(key).apply();
                }
            } catch (Exception e) {
                Log.e(TAG, "Failed to remove cache: " + key, e);
            }
        });
    }

    public static void clearAll(Context context) {
        if (context == null) return;
        synchronized (MEM_LOCK) {
            MEMORY_LRU.clear();
        }
        final Context appContext = context.getApplicationContext();
        IO_EXECUTOR.execute(() -> {
            try {
                new FileCacheStore(cacheDir(appContext), DEFAULT_DISK_LRU_MAX_FILES).clearAll();
                appContext.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply();
            } catch (Exception e) {
                Log.e(TAG, "Failed to clear cache", e);
            }
        });
    }

    private static File cacheDir(Context appContext) {
        return new File(appContext.getCacheDir(), CACHE_DIR_NAME);
    }

    /**
     * 纯 Java 分文件 LRU 缓存存储（无 Android 依赖，便于 JVM 单测直接验证）。
     */
    static final class FileCacheStore {
        private final File dir;
        private final int maxFiles;

        FileCacheStore(File dir, int maxFiles) {
            this.dir = dir;
            this.maxFiles = Math.max(1, maxFiles);
        }

        void put(String key, String value) throws Exception {
            if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) {
                return;
            }
            File target = fileForKey(key);
            File tmp = new File(dir, target.getName() + ".tmp");
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(bytes);
                fos.flush();
            }
            if (!tmp.renameTo(target)) {
                try (FileOutputStream fos = new FileOutputStream(target)) {
                    fos.write(bytes);
                    fos.flush();
                } finally {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
            }
            //noinspection ResultOfMethodCallIgnored
            target.setLastModified(System.currentTimeMillis());
            evictIfNeeded();
        }

        String get(String key) throws Exception {
            File target = fileForKey(key);
            if (!target.isFile()) return null;
            byte[] buffer = new byte[4096];
            try (FileInputStream fis = new FileInputStream(target);
                 ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(target.length(), 1024 * 1024))) {
                int read;
                while ((read = fis.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                //noinspection ResultOfMethodCallIgnored
                target.setLastModified(System.currentTimeMillis());
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        }

        void remove(String key) {
            File target = fileForKey(key);
            if (target.exists()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
        }

        void clearAll() {
            File[] files = dir.listFiles();
            if (files == null) return;
            for (File file : files) {
                if (file.isFile()) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                }
            }
        }

        int fileCount() {
            File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
            return files == null ? 0 : files.length;
        }

        private void evictIfNeeded() {
            File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
            if (files == null || files.length <= maxFiles) return;
            Arrays.sort(files, Comparator.comparingLong(File::lastModified));
            int toDelete = files.length - maxFiles;
            for (int i = 0; i < toDelete; i++) {
                //noinspection ResultOfMethodCallIgnored
                files[i].delete();
            }
        }

        private File fileForKey(String key) {
            return new File(dir, sha256Hex(key) + ".json");
        }

        static String sha256Hex(String input) {
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
                StringBuilder hex = new StringBuilder(hash.length * 2);
                for (byte b : hash) {
                    hex.append(Character.forDigit((b >>> 4) & 0xF, 16));
                    hex.append(Character.forDigit(b & 0xF, 16));
                }
                return hex.toString();
            } catch (Exception e) {
                return Integer.toHexString(input.hashCode());
            }
        }
    }
}
