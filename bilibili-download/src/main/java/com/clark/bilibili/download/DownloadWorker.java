package com.clark.bilibili.download;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

import com.clark.bilibili.alert.Alert;
import com.clark.bilibili.alert.AlertService;

/**
 * 從 {@link DownloadQueue} 取出任務並執行下載。
 * <p>
 * <b>刻意單執行緒序列下載</b>：並行只會讓幾個下載互搶同一條上行頻寬，總時間不會變短，
 * 卻讓每一部都變慢 —— 而這個服務在意的是「搶救即將下架的影片」，先讓第一部完整落地
 * 比三部各下到一半有價值得多。
 * <p>
 * <b>兩段式下載</b>：每個任務先用 yt-dlp 試 {@value #YT_DLP_ATTEMPTS} 次，全部失敗後改走
 * {@link ApiVideoDownloader}（直接呼叫 B站 API）再試 {@value #API_ATTEMPTS} 次。
 * 用「第幾次嘗試」決定走哪一條，所以兩段共用同一套佇列、重試排程與歷史紀錄，不需要另一條流程。
 * <p>
 * 之所以要有備援：yt-dlp 對 B站的解析會因為網站改版而整批失效（2026-10 就發生過），
 * 那時每一部新投稿都會下載失敗，而偵測端仍然正常，等於影片一部一部地悄悄漏掉。
 */
@Component
public class DownloadWorker {

    private static final Logger log = LoggerFactory.getLogger(DownloadWorker.class);

    /** 佇列空時的等待間隔，同時也是檢查停止旗標的頻率。 */
    private static final Duration POLL_TIMEOUT = Duration.ofSeconds(5);

    /** yt-dlp 的嘗試次數。超過通常不是暫時性問題，繼續重試只會刷 log。 */
    static final int YT_DLP_ATTEMPTS = 3;

    /** API 備援的嘗試次數。 */
    static final int API_ATTEMPTS = 2;

    private static final int MAX_ATTEMPTS = YT_DLP_ATTEMPTS + API_ATTEMPTS;

    /** 重試的基礎延遲，實際延遲為此值乘以已嘗試次數。 */
    private static final Duration RETRY_DELAY = Duration.ofMinutes(1);

    private final DownloadQueue queue;
    private final VideoDownloader downloader;
    private final ApiVideoDownloader apiDownloader;
    private final TaskScheduler taskScheduler;
    private final AlertService alertService;
    private final DownloadHistory history;

    /** 正在下載的那一筆，閒置時為 null。純觀測用，只有 worker 執行緒會寫。 */
    private volatile Active active;

    /** 進行中的下載。帶開始時間，儀表板才看得出某一筆是不是卡住了。 */
    public record Active(DownloadTask task, Instant startedAt) {
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "downloader");
        // 設成 daemon，避免下載卡住時讓整個 JVM 關不掉
        thread.setDaemon(true);
        return thread;
    });

    private volatile boolean running = true;

    public DownloadWorker(DownloadQueue queue, VideoDownloader downloader, ApiVideoDownloader apiDownloader,
                          TaskScheduler taskScheduler, AlertService alertService, DownloadHistory history) {
        this.queue = queue;
        this.downloader = downloader;
        this.apiDownloader = apiDownloader;
        this.taskScheduler = taskScheduler;
        this.alertService = alertService;
        this.history = history;
    }

    /** 目前正在下載的任務，閒置時為 null。給儀表板用。 */
    public Active active() {
        return active;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        executor.submit(this::consume);
        log.info("下載工作執行緒已啟動");
    }

    private void consume() {
        while (running) {
            DownloadTask task;
            try {
                task = queue.poll(POLL_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (task == null) {
                continue;
            }
            try {
                handle(task);
            } catch (RuntimeException e) {
                // 這條執行緒死掉等於下載功能整個停擺，任何例外都必須吃掉
                log.error("處理下載任務 {} 時發生未預期錯誤", task.bvid(), e);
            }
        }
    }

    void handle(DownloadTask task) {
        // 手動下載從頭就走 API：yt-dlp 先試 3 次是為了「自動偵測到的影片不能漏」，
        // 手動要的是「現在就下載這一部」，而且 yt-dlp 對 B站失效時那 3 次只是白等好幾分鐘
        boolean viaApi = task.manual() || task.attempt() >= YT_DLP_ATTEMPTS;
        active = new Active(task, Instant.now());
        DownloadResult result;
        try {
            result = viaApi ? labelled(apiDownloader.download(task)) : downloader.download(task);
        } finally {
            // 放在 finally：下載器若拋例外，「正在下載」的狀態不能就這樣留在畫面上不動
            active = null;
        }

        int nextAttempt = task.attempt() + 1;
        boolean retryable = result.outcome() == DownloadResult.Outcome.RETRYABLE;
        // 最後一次 yt-dlp 失敗：不是「將重試」，而是轉由 API 備援接手（手動下載沒有 yt-dlp 這一段）
        boolean switchingToApi = !task.manual() && retryable && nextAttempt == YT_DLP_ATTEMPTS;
        // 最後一次 API 備援也失敗：標成無法恢復。這部影片確實漏掉了，需要人處理
        boolean exhausted = retryable && nextAttempt >= (task.manual() ? API_ATTEMPTS : MAX_ATTEMPTS);

        history.record(task, switchingToApi ? DownloadResult.fallback(result.detail())
                : exhausted ? DownloadResult.fatal(result.detail()) : result, Instant.now());

        switch (result.outcome()) {
            case SUCCESS -> log.info("已保存 {} 《{}》（{}），從偵測到完成耗時 {}",
                    task.bvid(), task.title(), viaApi ? "API 備援" : "yt-dlp",
                    Duration.between(task.detectedAt(), Instant.now()));
            case RETRYABLE -> {
                if (exhausted) {
                    giveUp(task, result);
                } else {
                    scheduleRetry(task, result, nextAttempt, switchingToApi);
                }
            }
            // 環境問題重試無用，直接要人介入
            case FATAL -> {
                log.error("下載 {} 失敗且無法自動恢復：{}", task.bvid(), result.detail());
                // 用固定的 key：環境問題會讓每一部影片都失敗，逐部通知等於洗版
                alertService.raise(Alert.critical("download:fatal",
                        "下載失敗且無法自動恢復：%s 《%s》".formatted(task.bvid(), task.title()),
                        result.detail()));
            }
            default -> {
            }
        }
    }

    /** 在說明前面標出是哪一條路徑失敗的，儀表板與告警才分得出來。 */
    private static DownloadResult labelled(DownloadResult result) {
        return new DownloadResult(result.outcome(), "API 備援：" + result.detail());
    }

    private void giveUp(DownloadTask task, DownloadResult result) {
        String summary = task.manual()
                ? "手動下載（%s）嘗試 %d 次都失敗".formatted(task.format(), API_ATTEMPTS)
                : "yt-dlp 重試 %d 次與 API 備援 %d 次都失敗".formatted(YT_DLP_ATTEMPTS, API_ATTEMPTS);
        log.error("下載 {} 放棄：{}。{}", task.bvid(), summary, result.detail());
        // 這裡的 key 帶上 bvid：放棄某一部是針對該片的事實，不該被另一部的失敗蓋掉
        alertService.raise(Alert.critical("download:gaveup:" + task.bvid(),
                "已放棄下載 %s 《%s》".formatted(task.bvid(), task.title()),
                "%s。最後一次的錯誤：\n%s".formatted(summary, result.detail())));
    }

    private void scheduleRetry(DownloadTask task, DownloadResult result, int nextAttempt, boolean switchingToApi) {
        // 剛用完 yt-dlp 的次數就立刻轉 API：失敗原因多半是 yt-dlp 本身，再等一分鐘沒有意義
        Duration delay = switchingToApi ? Duration.ZERO
                : RETRY_DELAY.multipliedBy(task.manual() || nextAttempt > YT_DLP_ATTEMPTS ? 1 : nextAttempt);
        if (switchingToApi) {
            log.warn("下載 {} 的 yt-dlp 已連續失敗 {} 次，改用 API 備援：{}",
                    task.bvid(), YT_DLP_ATTEMPTS, result.detail());
        } else {
            log.warn("下載 {} 失敗（第 {} 次），{} 後重試：{}", task.bvid(), nextAttempt, delay, result.detail());
        }
        // 排回佇列而非原地睡等，否則這段時間 worker 無法處理其他任務
        taskScheduler.schedule(() -> queue.submit(task.nextAttempt()), Instant.now().plus(delay));
    }

    @PreDestroy
    public void stop() {
        running = false;
        executor.shutdownNow();
    }
}
