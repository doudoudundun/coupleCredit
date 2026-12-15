package com.example.couplecredit.diary;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

public class DiaryMediaHttpTest {
    @Test public void sameOriginSignedPathCarriesBearerAndQuery() throws Exception {
        try (ServerSocket server = localServer()) {
            AtomicReference<String> request = new AtomicReference<>();
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread worker = respondOnce(server, "HTTP/1.1 200 OK\r\nContent-Length: 5\r\nConnection: close\r\n\r\nimage",
                    request, failure);
            String base = "http://127.0.0.1:" + server.getLocalPort();
            HttpURLConnection connection = DiaryMediaHttp.open(base,
                    "/api/diary-media/test/content?variant=thumb&st=signed", "test-token");
            try (java.io.InputStream input = connection.getInputStream()) {
                assertEquals('i', input.read());
            } finally {
                connection.disconnect();
            }
            worker.join(3000);
            assertFalse("HTTP fixture should complete", worker.isAlive());
            assertNull(failure.get());
            assertTrue(request.get().contains("GET /api/diary-media/test/content?variant=thumb&st=signed HTTP/1.1"));
            assertTrue(request.get().toLowerCase(java.util.Locale.ROOT).contains("authorization: bearer test-token"));
        }
    }

    @Test public void redirectsAndOtherOriginsNeverReceiveBearer() throws Exception {
        try (ServerSocket origin = localServer(); ServerSocket other = localServer()) {
            String otherUrl = "http://127.0.0.1:" + other.getLocalPort() + "/capture";
            AtomicReference<String> request = new AtomicReference<>();
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread worker = respondOnce(origin, "HTTP/1.1 302 Found\r\nLocation: " + otherUrl
                    + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n", request, failure);
            String base = "http://127.0.0.1:" + origin.getLocalPort();
            assertThrows(IOException.class, () -> DiaryMediaHttp.open(base, otherUrl, "test-token"));
            assertThrows(IOException.class, () -> DiaryMediaHttp.open(base, "/redirect", "test-token"));
            worker.join(3000);
            assertFalse("HTTP fixture should complete", worker.isAlive());
            assertNull(failure.get());
            assertTrue(request.get().contains("GET /redirect HTTP/1.1"));
            other.setSoTimeout(250);
            assertThrows("No connection may reach the other origin", SocketTimeoutException.class, other::accept);
        }
    }

    @Test public void originChecksSchemeHostPortAndUserInfo() throws Exception {
        assertEquals("https://api.example.test:443/api/diary-media/1/content",
                DiaryMediaHttp.resolve("https://api.example.test", "https://api.example.test:443/api/diary-media/1/content").toString());
        assertThrows(IOException.class, () -> DiaryMediaHttp.resolve("https://api.example.test", "http://api.example.test/path"));
        assertThrows(IOException.class, () -> DiaryMediaHttp.resolve("https://api.example.test", "https://evil.test/path"));
        assertThrows(IOException.class, () -> DiaryMediaHttp.resolve("https://api.example.test", "https://api.example.test:444/path"));
        assertThrows(IOException.class, () -> DiaryMediaHttp.resolve("https://api.example.test", "https://user@api.example.test/path"));
        assertThrows(IOException.class, () -> DiaryMediaHttp.resolve("https://api.example.test", "//evil.test/path"));
    }

    private static ServerSocket localServer() throws IOException {
        return new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
    }

    private static Thread respondOnce(ServerSocket server, String response, AtomicReference<String> request,
                                      AtomicReference<Throwable> failure) {
        Thread worker = new Thread(() -> {
            try (Socket socket = server.accept()) {
                socket.setSoTimeout(3000);
                BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                StringBuilder headers = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null && !line.isEmpty()) headers.append(line).append('\n');
                request.set(headers.toString());
                socket.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
                socket.getOutputStream().flush();
            } catch (Throwable error) {
                failure.set(error);
            }
        }, "diary-media-test-server");
        worker.setDaemon(true);
        worker.start();
        return worker;
    }
}
