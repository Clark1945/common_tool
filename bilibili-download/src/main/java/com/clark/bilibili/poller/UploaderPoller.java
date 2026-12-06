package com.clark.bilibili.poller;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.clark.bilibili.alert.Alert;
import com.clark.bilibili.alert.AlertService;
import com.clark.bilibili.api.SpaceVideoFetch;
import com.clark.bilibili.api.VideoSource;
import com.clark.bilibili.api.dto.SpaceVideoResponse.VideoItem;
import com.clark.bilibili.config.MonitorProperties;
import com.clark.bilibili.download.DownloadQueue;
import com.clark.bilibili.download.DownloadTask;
import com.clark.bilibili.guard.ApiHealth;
import com.clark.bilibili.state.KnownVideoStore;

/**
 * 單一 UP 主的輪詢任務。每個 UP 主一個實例，各自持有失敗計數與退避狀態，互不影響。
 * <p>
 * 不用 {@code @Scheduled} 固定週期，而是每輪結束後自行決定下次延遲，
 * 這樣才能同時做到「間隔加抖動」與「觸發風控後拉長間隔」。
 */
public class UploaderPoller implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(UploaderPoller.class);

    /** 退避間隔的抖動幅度（佔該次退避間隔的比例），見 {@link #nextDelay()}。 */
    private static final double BACKOFF_JITTER_RATIO = 0.2;

    private final MonitorProperties.Uploader uploader;
    private final MonitorProperties.Poll pollConfig;
    private final MonitorProperties.Backoff backoffConfig;
    private final VideoSource apiClient;
    private final KnownVideoStore store;
    private final DownloadQueue downloadQueue;
    private final AlertService alertService;

    private volatile int consecutiveFailures;
    private volatile Duration currentBackoff;

    // --- 以下純為觀測，不參與輪詢決策 ---
    // 全部由輪詢執行緒單獨寫入、儀表板執行緒讀取，因此 volatile 就夠：
    // 沒有「先讀再寫」的競態，讀到的每個值本身都是完整的。
    private volatile PollOutcome lastOutcome;
    private volatile Instant nextPollAt;
    private volatile long totalPolls;
    private volatile long totalFailures;
    private volatile long totalNewVideos;

    /** 最近一次輪詢的結果。三個欄位一起換掉，儀表板才不會讀到「新時間配舊原因」。 */
    public record PollOutcome(Instant at, ApiHealth health, String reason, int newVideos) {
    }

    public UploaderPoller(MonitorProperties.Uploader uploader,
                          MonitorProperties properties,
                          VideoSource apiClient,
                          KnownVideoStore store,
                          DownloadQueue downloadQueue,
                          AlertService alertService) {
        this.uploader = uploader;
        this.pollConfig = properties.poll();
        this.backoffConfig = properties.backoff();
        this.apiClient = apiClient;
        this.store = store;
        this.downloadQueue = downloadQueue;
        this.alertService = alertService;
    }

    public String displayName() {
        return uploader.name() != null ? uploader.name() : uploader.mid();
    }

    public String mid() {
        return uploader.mid();
    }

    @Override
    public void run() {
        totalPolls++;
        try {
            SpaceVideoFetch fetch = apiClient.fetchLatestVideos(uploader.mid());
            switch (fetch.validation().health()) {
                case OK -> onSuccess(fetch.videos());
                case RATE_LIMITED -> onRateLimited(fetch.validation().reason());
                case NEEDS_ATTENTION -> onNeedsAttention(fetch.validation().reason());
            }
        } catch (RuntimeException e) {
            // 排程任務一旦讓例外逸出就不會再被重排，這裡必須全部吃掉
            log.error("[{}] 輪詢發生未預期錯誤", displayName(), e);
            recordOutcome(ApiHealth.NEEDS_ATTENTION, "未預期錯誤：" + e, 0);
            registerFailure();
        }
    }

    private void onSuccess(List<VideoItem> videos) {
        resetBackoff();
        List<VideoItem> fresh = store.recordAndReturnNew(uploader.mid(), videos);
        recordOutcome(ApiHealth.OK, "正常", fresh.size());
        totalNewVideos += fresh.size();
        if (fresh.isEmpty()) {
            log.debug("[{}] 無新影片（已知 {} 部）", displayName(), store.knownCount(uploader.mid()));
            return;
        }
        for (VideoItem video : fresh) {
            log.info("[{}] 偵測到新影片 {} 《{}》 投稿於 {}",
                    displayName(), video.bvid(), video.title(), formatCreated(video.created()));
            // 只負責入列，下載的成敗與重試都由 DownloadWorker 處理 ——
            // 在輪詢執行緒裡等下載完成會直接讓監控停擺
            downloadQueue.submit(DownloadTask.of(
                    video.bvid(), video.title(), displayName(), Instant.ofEpochSecond(video.created())));
        }
    }

    private void onRateLimited(String reason) {
        recordOutcome(ApiHealth.RATE_LIMITED, reason, 0);
        registerFailure();
        log.warn("[{}] 疑似觸發風控（{}），下次輪詢延後至 {}", displayName(), reason, currentBackoff);
    }

    private void onNeedsAttention(String reason) {
        recordOutcome(ApiHealth.NEEDS_ATTENTION, reason, 0);
        registerFailure();
        // 退避解決不了憑證或 API 變動的問題，但仍要拉長間隔避免持續打空
        log.error("[{}] 需要人工介入：{}", displayName(), reason);
        // 這類問題不會自己好，因此不等連續失敗門檻就直接告警
        alertService.raise(Alert.critical(alertKey("attention"),
                "[%s] 監控需要人工介入".formatted(displayName()), reason));
    }

    private void recordOutcome(ApiHealth health, String reason, int newVideos) {
        lastOutcome = new PollOutcome(Instant.now(), health, reason, newVideos);
    }

    private void registerFailure() {
        totalFailures++;
        consecutiveFailures++;
        currentBackoff = nextBackoff();
        if (consecutiveFailures >= backoffConfig.failureThreshold()) {
            log.error("[{}] 已連續失敗 {} 次，請檢查服務狀態", displayName(), consecutiveFailures);
            alertService.raise(Alert.critical(alertKey("failures"),
                    "[%s] 連續 %d 次輪詢失敗".formatted(displayName(), consecutiveFailures),
                    "目前退避間隔 %s。若持續無法恢復，可能是風控加重或 API 變動。".formatted(currentBackoff)));
        }
    }

    private void resetBackoff() {
        if (consecutiveFailures > 0) {
            log.info("[{}] 已恢復正常（先前連續失敗 {} 次）", displayName(), consecutiveFailures);
            // 只在「曾經告警過」的門檻之後才通知恢復，否則每次短暫失敗都會發一則
            if (consecutiveFailures >= backoffConfig.failureThreshold()) {
                alertService.raise(Alert.recovery(alertKey("failures"),
                        "[%s] 監控已恢復正常".formatted(displayName()),
                        "先前連續失敗 %d 次。".formatted(consecutiveFailures)));
            }
        }
        consecutiveFailures = 0;
        currentBackoff = null;
    }

    /** 告警鍵帶上 mid，多個 UP 主的同類問題才不會互相把對方節流掉。 */
    private String alertKey(String kind) {
        return "poller:" + kind + ":" + uploader.mid();
    }

    private Duration nextBackoff() {
        if (currentBackoff == null) {
            return backoffConfig.initialInterval();
        }
        Duration scaled = Duration.ofMillis((long) (currentBackoff.toMillis() * backoffConfig.multiplier()));
        return scaled.compareTo(backoffConfig.maxInterval()) > 0 ? backoffConfig.maxInterval() : scaled;
    }

    /**
     * 下次輪詢的延遲：正常時為「基礎間隔 ± jitter」，退避中為「退避間隔 ± 20%」。
     * <p>
     * 退避也要抖動的理由：被擋之後恢復完全靠退避（不換裝置識別），若退避是精準的
     * 1 分、2 分、4 分…，等於在最需要低調的時候變成最規律的請求樣式，方向是反的。
     */
    public Duration nextDelay() {
        Duration backoff = currentBackoff;
        Duration delay = backoff != null
                ? jittered(backoff, Duration.ofMillis((long) (backoff.toMillis() * BACKOFF_JITTER_RATIO)))
                : jittered(pollConfig.baseInterval(), pollConfig.jitter());
        // 排程器拿到這個值後就照它排，所以這裡算出的時刻與實際執行時刻一致
        nextPollAt = Instant.now().plus(delay);
        return delay;
    }

    /**
     * 給儀表板的唯讀快照。
     * <p>
     * 回傳 record 而非讓外界直接讀欄位，是為了讓「一次讀到的東西彼此對得上」——
     * 逐個 getter 拿的話，讀到一半輪詢剛好跑完，畫面就會混著兩輪的狀態。
     */
    public Snapshot snapshot() {
        return new Snapshot(
                uploader.mid(),
                displayName(),
                lastOutcome,
                nextPollAt,
                consecutiveFailures,
                currentBackoff,
                totalPolls,
                totalFailures,
                totalNewVideos,
                store.knownCount(uploader.mid()));
    }

    /**
     * @param currentBackoff 為 null 代表不在退避中，下次輪詢用的是正常間隔
     */
    public record Snapshot(String mid,
                           String name,
                           PollOutcome lastOutcome,
                           Instant nextPollAt,
                           int consecutiveFailures,
                           Duration currentBackoff,
                           long totalPolls,
                           long totalFailures,
                           long totalNewVideos,
                           int knownVideoCount) {
    }

    /** 在 {@code base} 上下 {@code jitter} 範圍內隨機取一個延遲，最低 1 秒。 */
    private static Duration jittered(Duration base, Duration jitter) {
        long jitterMillis = jitter.toMillis();
        long offset = jitterMillis <= 0 ? 0 : ThreadLocalRandom.current().nextLong(-jitterMillis, jitterMillis + 1);
        return Duration.ofMillis(Math.max(1_000, base.toMillis() + offset));
    }

    private static String formatCreated(long epochSeconds) {
        return Instant.ofEpochSecond(epochSeconds).atZone(ZoneId.systemDefault()).toLocalDateTime().toString();
    }
}
