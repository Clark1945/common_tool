package com.clark.bilibili.download;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

class StreamDownloaderTest {

    private static final byte[] PAYLOAD = "0123456789".repeat(1000).getBytes();

    @TempDir
    Path tempDir;

    private HttpServer server;
    private String base;
    private final List<String> referers = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        // 與 B站 CDN 相同的行為：沒帶 Referer 就是 403
        server.createContext("/ok", exchange -> {
            String referer = exchange.getRequestHeaders().getFirst("Referer");
            referers.add(String.valueOf(referer));
            if (referer == null || !referer.contains("bilibili.com")) {
                exchange.sendResponseHeaders(403, -1);
                exchange.close();
                return;
            }
            send(exchange, 200, PAYLOAD);
        });
        server.createContext("/broken", exchange -> {
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        server.createContext("/stall", exchange -> {
            exchange.sendResponseHeaders(200, PAYLOAD.length);
            try {
                // 送出標頭後就不再傳資料，模擬對方卡住
                Thread.sleep(5_000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private static void send(HttpExchange exchange, int status, byte[] body) throws IOException {
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private StreamDownloader downloader(Duration timeout) {
        return new StreamDownloader(HttpClient.newHttpClient(), "test-agent", timeout);
    }

    @Test
    void downloadsTheFileAndSendsTheBilibiliReferer() throws Exception {
        Path target = tempDir.resolve("video.m4s");

        downloader(Duration.ofSeconds(10)).download(List.of(base + "/ok"), target);

        assertThat(Files.readAllBytes(target)).isEqualTo(PAYLOAD);
        assertThat(referers).containsExactly("https://www.bilibili.com/");
    }

    @Test
    void triesTheNextUrlWhenTheFirstOneFails() throws Exception {
        Path target = tempDir.resolve("video.m4s");

        downloader(Duration.ofSeconds(10)).download(List.of(base + "/broken", base + "/ok"), target);

        assertThat(Files.readAllBytes(target)).isEqualTo(PAYLOAD);
    }

    @Test
    void reportsTheLastFailureWhenEveryUrlFails() {
        Path target = tempDir.resolve("video.m4s");

        assertThatThrownBy(() -> downloader(Duration.ofSeconds(10))
                .download(List.of(base + "/broken", base + "/missing"), target))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("所有網址都下載失敗").hasMessageContaining("HTTP 404");
        assertThat(Files.exists(target)).isFalse();
    }

    @Test
    void failsWithoutAnyUrl() {
        assertThatThrownBy(() -> downloader(Duration.ofSeconds(10)).download(List.of(), tempDir.resolve("x")))
                .isInstanceOf(IOException.class);
    }

    /** ofFile 預設不截斷既有檔案，上一次失敗留下的殘檔若比較長，尾巴會混進新檔。 */
    @Test
    void overwritesALongerLeftoverFileCompletely() throws Exception {
        Path target = tempDir.resolve("video.m4s");
        Files.write(target, "x".repeat(PAYLOAD.length * 3).getBytes());

        downloader(Duration.ofSeconds(10)).download(List.of(base + "/ok"), target);

        assertThat(Files.readAllBytes(target)).isEqualTo(PAYLOAD);
    }

    /** 對方送完標頭後卡住時，HttpRequest.timeout 不會觸發，必須靠自己包的總時限中止。 */
    @Test
    void abortsWhenTheServerStallsAfterSendingHeaders() {
        Path target = tempDir.resolve("video.m4s");

        assertThatThrownBy(() -> downloader(Duration.ofMillis(500)).download(List.of(base + "/stall"), target))
                .isInstanceOf(IOException.class).hasMessageContaining("已中止");
    }
}
