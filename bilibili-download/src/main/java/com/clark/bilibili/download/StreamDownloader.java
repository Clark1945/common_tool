package com.clark.bilibili.download;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.clark.bilibili.config.MonitorProperties;

/**
 * 把一條影音流下載成檔案。
 * <p>
 * B站的 CDN 會檢查 {@code Referer}：2026-10-25 實測不帶時直接回 403，帶 {@code www.bilibili.com}
 * 則正常（支援 Range，回 200／206）。
 */
@Component
public class StreamDownloader {

    private static final Logger log = LoggerFactory.getLogger(StreamDownloader.class);

    private static final String REFERER = "https://www.bilibili.com/";

    /**
     * 單條流的總時限。必須自己包一層：{@code HttpRequest.timeout} 只管到收到回應標頭為止，
     * 對方開始傳資料後若卡住不動，它不會觸發，下載執行緒就會永遠等下去。
     */
    private static final Duration TIMEOUT = Duration.ofHours(2);

    private final HttpClient httpClient;
    private final String userAgent;
    private final Duration timeout;

    @Autowired
    public StreamDownloader(HttpClient bilibiliHttpClient, MonitorProperties properties) {
        this(bilibiliHttpClient, properties.api().userAgent(), TIMEOUT);
    }

    /** 測試用：可以指定較短的總時限。有兩個建構子時 Spring 需要上面的 {@code @Autowired} 才知道用哪個。 */
    StreamDownloader(HttpClient httpClient, String userAgent, Duration timeout) {
        this.httpClient = httpClient;
        this.userAgent = userAgent;
        this.timeout = timeout;
    }

    /**
     * 依序嘗試每個網址（主網址在前、備用在後），第一個成功就結束。
     *
     * @throws IOException 每個網址都失敗時，訊息帶上最後一個的原因
     */
    public void download(List<String> urls, Path target) throws IOException, InterruptedException {
        IOException last = null;
        for (String url : urls) {
            try {
                fetch(url, target);
                return;
            } catch (IOException e) {
                last = e;
                log.warn("下載 {} 失敗，嘗試下一個網址：{}", target.getFileName(), e.getMessage());
            }
        }
        throw new IOException("所有網址都下載失敗：" + (last == null ? "沒有可用網址" : last.getMessage()), last);
    }

    private void fetch(String url, Path target) throws IOException, InterruptedException {
        // ofFile 預設不截斷既有檔案，上一次失敗留下的殘檔若比較長，尾巴會被留在新檔裡
        Files.deleteIfExists(target);

        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", userAgent)
                .header("Referer", REFERER)
                .GET()
                .build();

        CompletableFuture<HttpResponse<Path>> future =
                httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofFile(target));
        HttpResponse<Path> response;
        try {
            response = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            Files.deleteIfExists(target);
            throw new IOException("下載超過 " + timeout.toSeconds() + " 秒仍未完成，已中止", e);
        } catch (InterruptedException e) {
            future.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            Files.deleteIfExists(target);
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new IOException("下載失敗：" + cause, cause);
        }

        if (response.statusCode() != 200) {
            Files.deleteIfExists(target);
            throw new IOException("HTTP " + response.statusCode());
        }

        // 連線中途被切斷時，部分實作只會給一個比較短的檔案而不報錯，因此用標頭宣告的長度再核對一次
        long expected = response.headers().firstValueAsLong("Content-Length").orElse(-1);
        long actual = Files.size(target);
        if (expected >= 0 && actual != expected) {
            Files.deleteIfExists(target);
            throw new IOException("下載不完整（應為 %d 位元組，實際 %d）".formatted(expected, actual));
        }
    }
}
