package com.example.couplecredit;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 静态守护测试：防止高优先级安全与性能加固项在后续改动中回退。
 */
public class SecurityAndPerformanceGuardTest {

    private static Path resolveAppFile(String relativePath) {
        Path direct = Paths.get(relativePath);
        if (Files.exists(direct)) {
            return direct;
        }
        return Paths.get("app").resolve(relativePath);
    }

    private static String readUtf8(String relativePath) throws Exception {
        return new String(Files.readAllBytes(resolveAppFile(relativePath)), StandardCharsets.UTF_8);
    }

    @Test
    public void manifestDisablesGlobalCleartextAndUsesNetworkSecurityConfig() throws Exception {
        String manifest = readUtf8("src/main/AndroidManifest.xml");
        assertFalse("AndroidManifest must not enable global usesCleartextTraffic",
                manifest.contains("usesCleartextTraffic=\"true\""));
        assertTrue("AndroidManifest must reference network_security_config",
                manifest.contains("android:networkSecurityConfig=\"@xml/network_security_config\""));

        String mainNetSec = readUtf8("src/main/res/xml/network_security_config.xml");
        assertTrue("Main network_security_config must disable cleartext traffic",
                mainNetSec.contains("cleartextTrafficPermitted=\"false\""));
    }

    @Test
    public void backupRulesExcludeSensitivePreferenceStores() throws Exception {
        String backupRules = readUtf8("src/main/res/xml/backup_rules.xml");
        String dataRules = readUtf8("src/main/res/xml/data_extraction_rules.xml");
        for (String pref : new String[]{"user_prefs.xml", "data_local_cache.xml", "accounts_list_cache.xml", "auto_bill_store.xml"}) {
            assertTrue("backup_rules.xml must exclude " + pref, backupRules.contains(pref));
            assertTrue("data_extraction_rules.xml must exclude " + pref, dataRules.contains(pref));
        }
    }

    @Test
    public void authApiClientDoesNotLogRawJsonOrUseAsyncTask() throws Exception {
        String authApi = readUtf8("src/main/java/com/example/couplecredit/api/AuthApiClient.java");
        assertFalse("AuthApiClient must not use deprecated AsyncTask", authApi.contains("AsyncTask"));
        assertFalse("AuthApiClient must not log raw response json", authApi.contains("响应解析失败: \" + json"));
        assertFalse("AuthApiClient must not log request bodyJson", authApi.contains("body=\" + bodyJson"));
    }

    @Test
    public void passwordVaultScreensEnableFlagSecureAndSensitiveClipboard() throws Exception {
        String accounts = readUtf8("src/main/java/com/example/couplecredit/activity/AccountsActivity.java");
        String detail = readUtf8("src/main/java/com/example/couplecredit/activity/AccountDetailActivity.java");
        String form = readUtf8("src/main/java/com/example/couplecredit/activity/BaseAccountFormActivity.java");
        assertTrue(accounts.contains("FLAG_SECURE"));
        assertTrue(detail.contains("FLAG_SECURE"));
        assertTrue(form.contains("FLAG_SECURE"));
        assertTrue(detail.contains("EXTRA_IS_SENSITIVE"));
    }

    @Test
    public void chatViewModelCleanupDoesNotShutdownSharedChatRepository() throws Exception {
        String vm = readUtf8("src/main/java/com/example/couplecredit/viewmodel/ChatViewModel.java");
        assertFalse("ChatViewModel must not call chatRepository.cleanup()", vm.contains("chatRepository.cleanup()"));
    }

    @Test
    public void chatDatabaseGuardsDestructiveMigrationAndBuildRemovesMultiDexAndMismatchedRoom() throws Exception {
        String chatDb = readUtf8("src/main/java/com/example/couplecredit/database/ChatDatabase.java");
        assertTrue("ChatDatabase must guard fallbackToDestructiveMigration behind BuildConfig.DEBUG",
                chatDb.contains("if (BuildConfig.DEBUG)"));

        String gradle = readUtf8("build.gradle.kts");
        assertFalse("multiDexEnabled is redundant on minSdk 26", gradle.contains("multiDexEnabled = true"));
        assertFalse("androidx.multidex dependency is redundant on minSdk 26", gradle.contains("androidx.multidex"));
        assertFalse("mismatched room-common-jvm must be removed", gradle.contains("room.common.jvm"));

        String appClass = readUtf8("src/main/java/com/example/couplecredit/MyApplication.java");
        assertFalse("MyApplication should extend Application directly", appClass.contains("MultiDexApplication"));
    }
}
