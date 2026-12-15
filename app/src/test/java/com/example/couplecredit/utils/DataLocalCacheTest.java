package com.example.couplecredit.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

public class DataLocalCacheTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void putGetOverwriteAndRemoveWorkAcrossArbitraryKeys() throws Exception {
        File dir = tempFolder.newFolder("cache_basic");
        DataLocalCache.FileCacheStore store = new DataLocalCache.FileCacheStore(dir, 10);

        String key = "bills/2026:12?user=42&special=true";
        store.put(key, "{\"ok\":true,\"items\":[1,2]}");
        assertEquals("{\"ok\":true,\"items\":[1,2]}", store.get(key));

        store.put(key, "{\"ok\":true,\"items\":[3]}");
        assertEquals("{\"ok\":true,\"items\":[3]}", store.get(key));
        assertEquals(1, store.fileCount());

        store.remove(key);
        assertNull(store.get(key));
        assertEquals(0, store.fileCount());
    }

    @Test
    public void diskLruEvictsOldestEntriesBeyondCapacity() throws Exception {
        File dir = tempFolder.newFolder("cache_lru");
        DataLocalCache.FileCacheStore store = new DataLocalCache.FileCacheStore(dir, 2);

        store.put("k1", "v1");
        Thread.sleep(15);
        store.put("k2", "v2");
        Thread.sleep(15);
        // 触发 k1 读取刷新 mtime，使 k2 成为最旧条目
        assertEquals("v1", store.get("k1"));
        Thread.sleep(15);
        store.put("k3", "v3");

        assertTrue(store.fileCount() <= 2);
        assertEquals("v1", store.get("k1"));
        assertEquals("v3", store.get("k3"));
        assertNull("Oldest unused key should be evicted", store.get("k2"));

        store.clearAll();
        assertEquals(0, store.fileCount());
    }
}
