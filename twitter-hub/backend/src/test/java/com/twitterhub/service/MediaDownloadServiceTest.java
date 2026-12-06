package com.twitterhub.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class MediaDownloadServiceTest {

    private HttpServer server;
    private MediaDownloadService service;

    @TempDir
    Path root;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        // 正常的檔案
        server.createContext("/ok", ex -> {
            byte[] body = "hello".getBytes();
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        // 送完標頭、只送一點 body 就不再傳資料(宣告 1000 位元組，實際只送 10)：
        // 重現「回應標頭收到了，但 body 永遠讀不完」讓下載卡死的狀況
        server.createContext("/stall", ex -> {
            ex.sendResponseHeaders(200, 1000);
            ex.getResponseBody().write(new byte[10]);
            ex.getResponseBody().flush();
            try {
                Thread.sleep(5_000);   // 比下載逾時(2 秒)長就夠了
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            ex.close();
        });
        server.start();

        service = new MediaDownloadService();
        ReflectionTestUtils.setField(service, "rootDir", root.toString());
        ReflectionTestUtils.setField(service, "userAgent", "test");
        ReflectionTestUtils.setField(service, "downloadTimeoutSeconds", 2L);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    @Test
    void 下載用HTTP_1_1_不用預設的HTTP_2() {
        // 固定用 HTTP/1.1(曾遇到 HTTP/2 下讀 body 讀到一半停住；速度主要取決於網路，不是協定)
        java.net.http.HttpClient client = (java.net.http.HttpClient) ReflectionTestUtils.getField(service, "httpClient");
        assertEquals(java.net.http.HttpClient.Version.HTTP_1_1, client.version());
    }

    @Test
    void 正常下載會存檔() throws IOException {
        String saved = service.downloadTo("a/b.jpg", url("/ok"));
        assertEquals("a/b.jpg", saved);
        assertEquals("hello", Files.readString(root.resolve("a/b.jpg")));
    }

    @Test
    void body讀到一半停住時會在逾時後放棄_不會永遠卡住() {
        // 修正前：send() 只在等「標頭」時有逾時，這種情況會一直等下去
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertNull(service.downloadTo("a/stall.jpg", url("/stall")));
        });
        assertFalse(Files.exists(root.resolve("a/stall.jpg")), "逾時的下載不能留下半個檔案");
    }
}
