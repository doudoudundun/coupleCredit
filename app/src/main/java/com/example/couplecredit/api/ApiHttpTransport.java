package com.example.couplecredit.api;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 生产 HTTP 传输：HttpURLConnection 单次请求。
 * body 仅在 Java null 或 JSON 字面 null 时不发送；{}、[]、显式/嵌套 null、
 * 文本中含 “:null” 一律按原样发送（BASE-01）。
 */
public final class ApiHttpTransport implements ApiCallChannel.Transport {
    public static final ApiHttpTransport INSTANCE = new ApiHttpTransport();

    private ApiHttpTransport() {
    }

    @Override
    public ApiCallChannel.RawResponse transmit(SessionRefreshCoordinator.Session session,
            ApiCallChannel.Config config) throws Exception {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(session.baseUrl + config.path);
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod(config.method);
            connection.setRequestProperty("Connection", "keep-alive");
            if (session.accessToken != null) {
                connection.setRequestProperty("Authorization", "Bearer " + session.accessToken);
            }
            connection.setConnectTimeout(config.connectTimeoutMs);
            connection.setReadTimeout(config.readTimeoutMs);

            ApiCallChannel.Multipart multipart = config.multipart;
            if (multipart != null) {
                writeMultipart(connection, multipart);
            } else {
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                if (shouldSendBody(config.bodyJson)) {
                    connection.setDoOutput(true);
                    try (OutputStream os = connection.getOutputStream();
                         BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(os, StandardCharsets.UTF_8))) {
                        writer.write(config.bodyJson);
                        writer.flush();
                    }
                }
            }

            int status = connection.getResponseCode();
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            return new ApiCallChannel.RawResponse(status, readText(stream));
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** 仅“不传 body”（Java null）与 JSON 字面 null 不发送 */
    static boolean shouldSendBody(String bodyJson) {
        return bodyJson != null && !bodyJson.trim().equals("null");
    }

    /**
     * 写 multipart/form-data：先文本字段后文件字段。
     * 文本值必须按 UTF-8 字节写入（DataOutputStream.writeBytes 只取低 8 位，会毁掉中文补充说明）。
     * 显式声明 Content-Length 而不用 chunked：图片体本来就在内存里，定长对 nginx/express 更稳妥。
     */
    static void writeMultipart(HttpURLConnection connection, ApiCallChannel.Multipart multipart)
            throws Exception {
        String boundary = "----CoupleCreditBoundary" + java.util.UUID.randomUUID().toString().replace("-", "");
        java.nio.charset.Charset utf8 = StandardCharsets.UTF_8;
        java.util.List<byte[]> parts = new java.util.ArrayList<>();
        long total = 0;

        if (multipart.textFields != null) {
            for (java.util.Map.Entry<String, String> entry : multipart.textFields.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) continue;
                byte[] head = ("--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"" + entry.getKey() + "\"\r\n"
                        + "Content-Type: text/plain; charset=UTF-8\r\n\r\n").getBytes(utf8);
                byte[] value = entry.getValue().getBytes(utf8);
                byte[] tail = "\r\n".getBytes(utf8);
                parts.add(head);
                parts.add(value);
                parts.add(tail);
                total += head.length + value.length + tail.length;
            }
        }
        if (multipart.fileBytes != null) {
            String field = multipart.fileField == null ? "file" : multipart.fileField;
            String mime = multipart.mimeType == null ? "application/octet-stream" : multipart.mimeType;
            byte[] head = ("--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"" + field
                    + "\"; filename=\"" + sanitizeFileName(multipart.fileName) + "\"\r\n"
                    + "Content-Type: " + mime + "\r\n\r\n").getBytes(utf8);
            byte[] tail = "\r\n".getBytes(utf8);
            parts.add(head);
            parts.add(multipart.fileBytes);
            parts.add(tail);
            total += head.length + multipart.fileBytes.length + tail.length;
        }
        byte[] closing = ("--" + boundary + "--\r\n").getBytes(utf8);
        parts.add(closing);
        total += closing.length;

        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        connection.setFixedLengthStreamingMode(total);
        try (java.io.DataOutputStream output = new java.io.DataOutputStream(connection.getOutputStream())) {
            for (byte[] part : parts) {
                output.write(part);
            }
            output.flush();
        }
    }

    /** 头部只能放 ASCII：非 ASCII 字符替换为下划线，扩展名保留 */
    static String sanitizeFileName(String fileName) {
        if (fileName == null || fileName.trim().isEmpty()) return "upload.bin";
        String cleaned = fileName.replaceAll("[^a-zA-Z0-9._-]", "_");
        return cleaned.isEmpty() ? "upload.bin" : cleaned;
    }

    static String readText(InputStream stream) throws Exception {
        if (stream == null) return "";
        StringBuilder builder = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                builder.append(line);
            }
        }
        return builder.toString();
    }
}
