package com.clark.bilibili.dashboard;

import java.time.Instant;
import java.util.List;

import com.clark.bilibili.alert.Alert;
import com.clark.bilibili.download.DownloadResult;
import com.clark.bilibili.download.MediaFormat;
import com.clark.bilibili.guard.ApiHealth;

/**
 * 儀表板要顯示的一切，一次組好。
 * <p>
 * <b>刻意做成單一端點的單一快照</b>：拆成多個端點的話，畫面上各區塊會來自不同時刻的請求，
 * 於是出現「佇列顯示 0 筆、但下方寫著正在下載」這種自相矛盾的畫面，讓人開始不信任儀表板。
 * <p>
 * <b>時間一律用 ISO-8601 字串，時間長度一律用毫秒</b>。前者 curl 出來直接看得懂，
 * 後者讓頁面不必解析 {@code PT4M30S} 這種格式就能算倒數。
 */
public record SystemStatus(Instant generatedAt,
                           Overall overall,
                           Jvm jvm,
                           Source source,
                           List<Uploader> uploaders,
                           Downloads downloads,
                           List<AlertEntry> alerts,
                           Config config) {

    /**
     * 全服務的一句話結論，讓人不必自己掃過每個欄位才知道要不要緊張。
     * <p>
     * 三級而非兩級的理由與 {@link ApiHealth} 一致：<b>「正在退避」與「要人來處理」的差別
     * 就是「等一下就好」與「不處理不會好」</b>，混成一個「異常」等於把兩種完全不同的
     * 反應要求壓成同一個顏色。
     */
    public enum Overall {
        /** 服務剛啟動，還沒有任何一輪輪詢結果可以判斷。 */
        STARTING,
        /** 一切正常。 */
        HEALTHY,
        /** 有東西在失敗，但機制設計上會自己恢復（退避中、下載重試中）。 */
        DEGRADED,
        /** 需要人介入，放著不會好。 */
        NEEDS_ATTENTION
    }

    public record Jvm(Instant startedAt, long uptimeMillis, long heapUsedBytes, long heapMaxBytes) {
    }

    /**
     * @param primaryCooldownUntil 非 null 表示主來源被判定憑證失效、正由備援頂著。
     *                             這是「服務看起來還活著，但其實已經在用備胎跑」的唯一線索
     */
    public record Source(String primaryName,
                         String backupName,
                         Instant primaryCooldownUntil,
                         String lastSucceededSource) {
    }

    /**
     * @param currentBackoffMillis null 代表不在退避中，用的是正常輪詢間隔
     */
    public record Uploader(String mid,
                           String name,
                           String spaceUrl,
                           Instant lastPolledAt,
                           ApiHealth lastHealth,
                           String lastReason,
                           int lastNewVideos,
                           Instant nextPollAt,
                           int consecutiveFailures,
                           Long currentBackoffMillis,
                           long totalPolls,
                           long totalFailures,
                           long totalNewVideos,
                           int knownVideoCount) {
    }

    public record Downloads(int queued,
                            int capacity,
                            ActiveDownload active,
                            List<QueuedTask> pending,
                            long successCount,
                            long retryableCount,
                            long fatalCount,
                            List<HistoryEntry> recent) {
    }

    public record ActiveDownload(String bvid, String title, String uploaderName, Instant startedAt, int attempt,
                                 MediaFormat format) {
    }

    public record QueuedTask(String bvid, String title, String uploaderName, Instant detectedAt, int attempt,
                             MediaFormat format) {
    }

    /**
     * @param elapsedSinceDetectionMillis 從偵測到這筆結束為止的總耗時，重試也從最初的偵測起算 ——
     *                                    那才是這個服務真正在意的「從發現到落地要多久」
     */
    public record HistoryEntry(String bvid,
                               String title,
                               String uploaderName,
                               DownloadResult.Outcome outcome,
                               String detail,
                               Instant finishedAt,
                               long elapsedSinceDetectionMillis,
                               int attempt,
                               MediaFormat format) {
    }

    public record AlertEntry(Alert.Severity severity, String key, String title, String detail, Instant raisedAt) {
    }

    /**
     * 目前生效的設定值。放進儀表板是因為看數字時常要回答「這是不是預期的」——
     * 例如下次輪詢還有 6 分鐘，究竟是退避中還是設定就是這樣。
     */
    public record Config(long pollBaseIntervalMillis,
                         long pollJitterMillis,
                         long backoffInitialMillis,
                         long backoffMaxMillis,
                         int backoffFailureThreshold,
                         long alertThrottleMillis,
                         String outputDir,
                         List<String> alertChannels) {
    }
}
