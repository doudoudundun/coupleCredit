package com.example.couplecredit;

import android.os.Build;

import org.junit.Assume;

import java.net.URI;
import java.util.Locale;

/** Fail closed before a device test can modify an account or a fixture backend. */
final class IsolatedTestGuard {
    private IsolatedTestGuard() { }

    static void requireOptInEmulator(String value, String flag) {
        Assume.assumeTrue("Pass -e " + flag + " true for a dedicated emulator",
                "true".equals(value));
        String device = (Build.FINGERPRINT + " " + Build.HARDWARE + " " + Build.PRODUCT)
                .toLowerCase(Locale.ROOT);
        Assume.assumeTrue("A dedicated emulator is required", device.contains("generic")
                || device.contains("emulator") || device.contains("ranchu")
                || device.contains("goldfish") || device.contains("sdk_gphone"));
    }

    static boolean isLoopbackBase(String value) {
        if (value == null) return false;
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            int port = uri.getPort();
            return "http".equals(uri.getScheme())
                    && ("10.0.2.2".equals(host) || "127.0.0.1".equals(host))
                    && port > 0 && port <= 65535 && uri.getUserInfo() == null
                    && (uri.getPath() == null || uri.getPath().isEmpty())
                    && uri.getQuery() == null && uri.getFragment() == null;
        } catch (IllegalArgumentException error) {
            return false;
        }
    }
}
