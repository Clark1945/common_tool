package com.clark.bilibili.config;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 監控服務的可調參數，對應 application.yml 的 monitor.* 區塊。
 * 輪詢與退避參數保守起步，之後依實際觀察再調。
 */
@ConfigurationProperties(prefix = "monitor")
public record MonitorProperties(
        List<Uploader> uploaders,
        Api api,
        Poll poll,
        Backoff backoff,
        Download download,
        State state,
        Alert alert) {

    public MonitorProperties {
        // yml 未列出 uploaders 時會綁成 null，統一收斂成空清單省去各處判斷
        uploaders = uploaders == null ? List.of() : List.copyOf(uploaders);
    }

    /** 要監控的 UP 主。mid 為 B站空間 ID。 */
    public record Uploader(String mid, String name) {
    }

    /**
     * B站 API 存取設定。cookie 可留空（公開空間列表不強制登入），
     * 但帶上有效 cookie 能明顯降低觸發風控的機率。
     * <p>
     * {@code referer} 只用於 buvid 啟用階段（首頁情境），必須與指紋 payload 的 {@code 03bf}
     * 欄位同源。space 端點的 Referer 由發出請求的一方自行決定，不吃這個設定 ——
     * 那些請求發生在 space 頁上，與首頁不同源。
     * <p>
     * {@code userAgent} 除了標頭本身，還會被推導成 Client Hints 與指紋 payload 的 UA 欄位，
     * 三者永遠一致。
     */
    public record Api(String baseUrl, String userAgent, String referer, String cookie, Duration timeout) {
    }

    /**
     * 本地狀態的儲存位置。
     * <p>
     * buvid 之所以要落盤，是因為真實瀏覽器的裝置識別可以用上好幾年；
     * 每次重啟都註冊一組新的，長期下來本身就是可疑特徵。
     */
    public record State(String file, String buvidFile) {
    }

    /** 輪詢間隔採「基礎間隔 ± jitter」，避免固定週期被識別。 */
    public record Poll(Duration baseInterval, Duration jitter) {
    }

    /** 觸發風控後的指數退避策略。 */
    public record Backoff(Duration initialInterval, double multiplier, Duration maxInterval, int failureThreshold) {
    }

    /**
     * 告警設定。
     *
     * @param throttle 同一個問題的最短通知間隔。風控與下載失敗都會持續好幾輪，
     *                 每輪一則會讓收件匣被同一件事洗版，接著人就開始無視所有通知
     */
    public record Alert(Duration throttle, Telegram telegram) {
    }

    /** Telegram Bot 設定，留空即停用該管道。token 屬機密，應放在 application-local.yml。 */
    public record Telegram(String botToken, String chatId) {
    }

    /**
     * yt-dlp 下載設定。
     * <p>
     * {@code ffmpegPath} 可留空（讓 yt-dlp 自己從 PATH 找）。B站高畫質的影音是分離的流，
     * 沒有 ffmpeg 就只會留下兩個半成品檔案 —— 而且 yt-dlp 在這種情況仍回傳 0，
     * 因此 {@code VideoDownloader} 另外偵測這件事，不能只看結束碼。
     */
    public record Download(String ytDlpPath, String ffmpegPath, String outputDir) {
    }
}