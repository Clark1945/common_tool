package com.twitterhub.service;

import com.twitterhub.entity.MediaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/** 負責把 FetchedMedia 的來源網址下載到本地 media 目錄。 */
@Service
public class MediaDownloadService {

    private static final Logger log = LoggerFactory.getLogger(MediaDownloadService.class);

    // 固定用 HTTP/1.1，不用 Java HttpClient 預設的 HTTP/2。
    // 注意這不是「治本」：某一次量測 HTTP/2 下載 600 KB 要 2～31 秒、HTTP/1.1 只要 0.2～0.7 秒，
    // 但之後網路變慢時兩者一樣慢(約 10～25 KB/s)，所以速度主要取決於當時連圖片伺服器的網路，不是協定。
    // 選 HTTP/1.1 只是因為它沒有比較差、行為也較單純(曾遇到 HTTP/2 下讀 body 讀到一半停住)。
    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    @Value("${twitterhub.media.root-dir}")
    private String rootDir;

    @Value("${twitterhub.media.user-agent}")
    private String userAgent;

    /**
     * 下載一個媒體檔案到 {rootDir}/{accountScreenName}/{tweetId}/{fileName}。
     *
     * @return 相對於 rootDir 的路徑(用 / 分隔)，下載失敗則回傳 null。
     */
    public String download(String accountScreenName, String tweetId, String sourceUrl, String fileName) {
        String relative = accountScreenName + "/" + tweetId + "/" + fileName;
        return downloadToRelativePath(sourceUrl, relative);
    }

    /**
     * 下載帳號頭像到 {rootDir}/{accountScreenName}/_avatar.{ext}。
     * 用底線開頭的檔名，避免跟推文 ID(純數字)目錄撞名。
     *
     * @return 相對於 rootDir 的路徑，下載失敗則回傳 null。
     */
    public String downloadAvatar(String accountScreenName, String sourceUrl) {
        String ext = guessExtFromUrl(sourceUrl, "jpg");
        String relative = accountScreenName + "/_avatar." + ext;
        return downloadToRelativePath(sourceUrl, relative);
    }

    /** 下載到 {rootDir}/{relativePath}(相簿用，路徑由呼叫端決定)；失敗回傳 null。 */
    public String downloadTo(String relativePath, String sourceUrl) {
        return downloadToRelativePath(sourceUrl, relativePath);
    }

    /**
     * 下載影片到 {rootDir}/{relativePath}。影片動輒幾十 MB，邊收邊寫進磁碟(不像圖片整個讀進記憶體)，
     * 先寫成 .part 暫存檔，完整收完才改名，所以中途失敗不會留下半個影片；總時間上限比圖片寬鬆很多。
     *
     * @return 相對於 rootDir 的路徑(用 / 分隔)，失敗回傳 null。
     */
    public String downloadVideoTo(String relativePath, String sourceUrl) {
        Path target = Path.of(rootDir, relativePath);
        Path part = target.resolveSibling(target.getFileName() + ".part");
        HttpRequest request = HttpRequest.newBuilder(URI.create(sourceUrl))
                .timeout(Duration.ofSeconds(60))
                .header("User-Agent", userAgent)
                .GET()
                .build();
        java.util.concurrent.CompletableFuture<HttpResponse<Path>> future = null;
        try {
            Files.createDirectories(target.getParent());
            future = httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofFile(part));
            HttpResponse<Path> response = future.get(videoDownloadTimeoutSeconds, java.util.concurrent.TimeUnit.SECONDS);
            if (response.statusCode() != 200) {
                log.warn("影片下載失敗，狀態碼={} url={}", response.statusCode(), sourceUrl);
                Files.deleteIfExists(part);
                return null;
            }
            Files.move(part, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return relativePath.replace('\\', '/');
        } catch (java.util.concurrent.TimeoutException e) {
            future.cancel(true);
            log.warn("影片下載逾時({} 秒)，放棄，下次同步重試 url={}", videoDownloadTimeoutSeconds, sourceUrl);
            deleteQuietly(part);
            return null;
        } catch (java.util.concurrent.ExecutionException | IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("影片下載發生例外 url={} : {}", sourceUrl, e.toString());
            deleteQuietly(part);
            return null;
        }
    }

    private static void deleteQuietly(Path p) {
        try {
            Files.deleteIfExists(p);
        } catch (IOException ignored) {
            // 暫存檔刪不掉就算了，下次下載會覆蓋它
        }
    }

    private String downloadToRelativePath(String sourceUrl, String relativePath) {
        Path target = Path.of(rootDir, relativePath);

        HttpRequest request = HttpRequest.newBuilder(URI.create(sourceUrl))
                .timeout(Duration.ofSeconds(60))
                .header("User-Agent", userAgent)
                .GET()
                .build();

        // request.timeout() 只管「等到回應標頭」；標頭收到後讀 body 沒有逾時，伺服器停止送資料就會永遠卡住
        // (實測整條同步執行緒因此卡死 10 分鐘以上)。所以改成 sendAsync + 整個下載(含 body)的總時間上限，
        // 超時就取消並回傳 null(標為下載失敗，下次同步會重試)。
        java.util.concurrent.CompletableFuture<HttpResponse<byte[]>> future = null;
        try {
            Files.createDirectories(target.getParent());
            future = httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
            HttpResponse<byte[]> response = future.get(downloadTimeoutSeconds, java.util.concurrent.TimeUnit.SECONDS);
            if (response.statusCode() != 200) {
                log.warn("檔案下載失敗，狀態碼={} url={}", response.statusCode(), sourceUrl);
                return null;
            }
            Files.write(target, response.body());
            return relativePath.replace('\\', '/');
        } catch (java.util.concurrent.TimeoutException e) {
            future.cancel(true);
            log.warn("檔案下載逾時({} 秒)，放棄這張，下次同步重試 url={}", downloadTimeoutSeconds, sourceUrl);
            return null;
        } catch (java.util.concurrent.ExecutionException | IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("檔案下載發生例外 url={} : {}", sourceUrl, e.toString());
            return null;
        }
    }

    /** 單一影片下載的總時間上限(秒)；影片幾十 MB，網路慢的時候要幾分鐘。 */
    @Value("${twitterhub.media.video-download-timeout-seconds:900}")
    private long videoDownloadTimeoutSeconds = 900;

    /** 單一檔案下載(含讀完 body)的總時間上限(秒)。圖片通常不到 2 秒，預設給 120 秒。 */
    @Value("${twitterhub.media.download-timeout-seconds:120}")
    private long downloadTimeoutSeconds = 120;

    /** 刪除帳號時一併清掉 {rootDir}/{accountScreenName}/ 整個目錄(推文媒體+頭像)，失敗只記 log 不丟例外。 */
    /**
     * 刪除一個已下載的檔案(相對於 rootDir 的路徑)。路徑逃出 rootDir 或不是檔案就拒絕，最後一道防線避免誤刪。
     *
     * @return true = 檔案已刪掉；false = 不存在或被拒絕
     */
    public boolean deleteFile(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            return false;
        }
        Path root = Path.of(rootDir).toAbsolutePath().normalize();
        Path file = root.resolve(relativePath).normalize();
        if (!file.startsWith(root) || file.equals(root)) {
            log.warn("拒絕刪除可疑的媒體路徑: {}", relativePath);
            return false;
        }
        try {
            return Files.isRegularFile(file) && Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("刪除檔案失敗 {}: {}", file, e.getMessage());
            return false;
        }
    }

    public void deleteAccountDirectory(String accountScreenName) {
        Path dir = Path.of(rootDir, accountScreenName).normalize();
        Path root = Path.of(rootDir).normalize();
        if (!dir.startsWith(root) || dir.equals(root)) {
            // screenName 理論上已經在建立帳號時驗證過格式，這裡是最後一道防線，避免誤刪 media 根目錄
            log.warn("拒絕刪除可疑的媒體路徑: {}", dir);
            return;
        }
        if (!Files.exists(dir)) {
            return;
        }
        try (var paths = Files.walk(dir)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.delete(p);
                } catch (IOException e) {
                    log.warn("刪除檔案失敗: {} ({})", p, e.toString());
                }
            });
        } catch (IOException e) {
            log.warn("刪除帳號媒體目錄失敗: {} ({})", dir, e.toString());
        }
    }

    public long fileSize(String relativePath) {
        try {
            return Files.size(Path.of(rootDir, relativePath));
        } catch (IOException e) {
            return -1;
        }
    }

    /** 根據媒體類型與來源網址猜一個合理的副檔名。 */
    public String guessFileName(MediaType type, String sourceUrl, int index) {
        String ext = switch (type) {
            case PHOTO -> guessExtFromUrl(sourceUrl, "jpg");
            case VIDEO, ANIMATED_GIF -> guessExtFromUrl(sourceUrl, "mp4");
        };
        return index + "." + ext;
    }

    private String guessExtFromUrl(String url, String fallback) {
        if (url == null) return fallback;
        String path = url.split("\\?")[0];
        int dot = path.lastIndexOf('.');
        if (dot >= 0 && dot < path.length() - 1) {
            String ext = path.substring(dot + 1).toLowerCase();
            if (ext.matches("[a-z0-9]{2,4}")) {
                return ext;
            }
        }
        return fallback;
    }
}
