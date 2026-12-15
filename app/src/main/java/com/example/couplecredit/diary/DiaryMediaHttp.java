package com.example.couplecredit.diary;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;

/** Same-origin authenticated media access. Redirects are refused before any second request. */
public final class DiaryMediaHttp {
    private DiaryMediaHttp() { }

    public static URL resolve(String baseUrl, String mediaUrl) throws IOException {
        if (baseUrl == null || mediaUrl == null || mediaUrl.trim().isEmpty()) throw new IOException("Invalid media URL");
        try {
            String baseText = baseUrl.trim();
            String mediaText = mediaUrl.trim();
            URI base = new URI(baseText);
            URI supplied = new URI(mediaText);
            if (supplied.getRawAuthority() != null && !supplied.isAbsolute()) throw new IOException("Invalid media URL");
            while (baseText.endsWith("/")) baseText = baseText.substring(0, baseText.length() - 1);
            URI target = supplied.isAbsolute() ? supplied : new URI(baseText
                    + (mediaText.startsWith("/") ? "" : "/") + mediaText);
            if (!isHttpOrigin(base) || !isHttpOrigin(target)
                    || !base.getScheme().equalsIgnoreCase(target.getScheme())
                    || !base.getHost().equalsIgnoreCase(target.getHost())
                    || effectivePort(base) != effectivePort(target)
                    || target.getRawUserInfo() != null || target.getRawFragment() != null) {
                throw new IOException("Media URL must use the API origin");
            }
            return target.toURL();
        } catch (URISyntaxException | IllegalArgumentException error) {
            throw new IOException("Invalid media URL", error);
        }
    }

    private static boolean isHttpOrigin(URI uri) {
        return uri.getHost() != null && uri.getRawUserInfo() == null
                && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()));
    }

    private static int effectivePort(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
    }

    /** Returns an open 2xx connection; the caller closes its stream and disconnects it. */
    public static HttpURLConnection open(String baseUrl, String mediaUrl, String token) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) resolve(baseUrl, mediaUrl).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(15000);
            connection.setUseCaches(false);
            if (token != null && !token.isEmpty()) connection.setRequestProperty("Authorization", "Bearer " + token);
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) throw new IOException("Media request failed: HTTP " + status);
            return connection;
        } catch (IOException | RuntimeException error) {
            connection.disconnect();
            throw error;
        }
    }
}
