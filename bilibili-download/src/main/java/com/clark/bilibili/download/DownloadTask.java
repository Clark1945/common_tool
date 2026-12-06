package com.clark.bilibili.download;

import java.time.Instant;

/**
 * 一筆待下載的影片。
 * <p>
 * 刻意帶上偵測時間與投稿時間兩個時間戳：前者用來看佇列積壓多久，後者決定檔名，
 * 兩者的差距則是「從投稿到我們發現」的實際延遲 —— 那正是這個服務要壓低的指標。
 *
 * @param bvid         稿件 bvid，也是下載時給 yt-dlp 的識別
 * @param title        影片標題，用於檔名
 * @param uploaderName UP 主名稱，用於歸檔目錄
 * @param publishedAt  投稿時間
 * @param detectedAt   被偵測到的時間
 * @param attempt      第幾次嘗試，從 0 起算
 * @param format       輸出格式。自動下載一律是 MP4，MP3 只會出現在手動下載
 * @param manual       是否為使用者在儀表板上手動加入的。手動下載直接走 API，不先試 yt-dlp
 *                     —— 那是為了搶救自動偵測到的影片而設計的流程，手動要的是「現在就下載這一部」
 */
public record DownloadTask(String bvid, String title, String uploaderName, Instant publishedAt, Instant detectedAt,
                           int attempt, MediaFormat format, boolean manual) {

    public DownloadTask {
        format = format == null ? MediaFormat.MP4 : format;
    }

    /** 自動下載用：MP4、非手動。 */
    public DownloadTask(String bvid, String title, String uploaderName, Instant publishedAt, Instant detectedAt,
                        int attempt) {
        this(bvid, title, uploaderName, publishedAt, detectedAt, attempt, MediaFormat.MP4, false);
    }

    public static DownloadTask of(String bvid, String title, String uploaderName, Instant publishedAt) {
        return new DownloadTask(bvid, title, uploaderName, publishedAt, Instant.now(), 0);
    }

    /** 使用者手動加入的下載。 */
    public static DownloadTask manual(String bvid, String title, String uploaderName, Instant publishedAt,
                                      MediaFormat format) {
        return new DownloadTask(bvid, title, uploaderName, publishedAt, Instant.now(), 0, format, true);
    }

    /** 重試時保留原本的偵測時間，才看得出這筆從發現到成功總共拖了多久。 */
    public DownloadTask nextAttempt() {
        return new DownloadTask(bvid, title, uploaderName, publishedAt, detectedAt, attempt + 1, format, manual);
    }

    /** 影片頁網址，yt-dlp 吃的是這個而非 bvid。 */
    public String videoUrl() {
        return "https://www.bilibili.com/video/" + bvid;
    }
}
