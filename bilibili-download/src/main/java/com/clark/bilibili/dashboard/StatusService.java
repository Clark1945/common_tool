package com.clark.bilibili.dashboard;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.springframework.stereotype.Service;

import com.clark.bilibili.alert.AlertHistoryNotifier;
import com.clark.bilibili.alert.AlertService;
import com.clark.bilibili.api.FallbackVideoSource;
import com.clark.bilibili.config.MonitorProperties;
import com.clark.bilibili.download.DownloadHistory;
import com.clark.bilibili.download.DownloadQueue;
import com.clark.bilibili.download.DownloadTask;
import com.clark.bilibili.download.DownloadWorker;
import com.clark.bilibili.guard.ApiHealth;
import com.clark.bilibili.poller.PollingScheduler;
import com.clark.bilibili.poller.UploaderPoller;

/**
 * 把散在各元件裡的狀態組成一份 {@link SystemStatus}。
 * <p>
 * <b>只讀不寫。</b> 儀表板不提供任何操作（暫停輪詢、手動觸發下載之類）—— 那些會需要一整套
 * 存取控制才敢開，而目前要回答的問題是「現在怎麼樣」，讀就夠了。
 */
@Service
public class StatusService {

    private final PollingScheduler scheduler;
    private final DownloadQueue queue;
    private final DownloadWorker worker;
    private final DownloadHistory downloadHistory;
    private final AlertHistoryNotifier alertHistory;
    private final AlertService alertService;
    private final FallbackVideoSource source;
    private final MonitorProperties properties;

    public StatusService(PollingScheduler scheduler,
                         DownloadQueue queue,
                         DownloadWorker worker,
                         DownloadHistory downloadHistory,
                         AlertHistoryNotifier alertHistory,
                         AlertService alertService,
                         FallbackVideoSource source,
                         MonitorProperties properties) {
        this.scheduler = scheduler;
        this.queue = queue;
        this.worker = worker;
        this.downloadHistory = downloadHistory;
        this.alertHistory = alertHistory;
        this.alertService = alertService;
        this.source = source;
        this.properties = properties;
    }

    public SystemStatus current() {
        List<SystemStatus.Uploader> uploaders = scheduler.snapshots().stream()
                .map(StatusService::toUploader)
                .toList();
        FallbackVideoSource.Status sourceStatus = source.status();
        SystemStatus.Downloads downloads = downloads();

        return new SystemStatus(
                Instant.now(),
                overall(uploaders, sourceStatus, downloads),
                jvm(),
                new SystemStatus.Source(
                        sourceStatus.primaryName(),
                        sourceStatus.backupName(),
                        sourceStatus.primaryCooldownUntil(),
                        sourceStatus.lastSucceededSource()),
                uploaders,
                downloads,
                alerts(),
                config());
    }

    /**
     * 全服務結論。順序即優先序：只要有任何一處需要人介入，整體就是需要人介入 ——
     * 那個訊號絕不能被其他地方的「正常」平均掉。
     */
    private static SystemStatus.Overall overall(List<SystemStatus.Uploader> uploaders,
                                                FallbackVideoSource.Status sourceStatus,
                                                SystemStatus.Downloads downloads) {
        boolean anyAttention = uploaders.stream().anyMatch(u -> u.lastHealth() == ApiHealth.NEEDS_ATTENTION)
                // 主來源冷卻中代表憑證疑似失效，備援頂著只是在拖時間，本身就是要人處理的事
                || sourceStatus.primaryCooldownUntil() != null
                || downloads.fatalCount() > 0;
        if (anyAttention) {
            return SystemStatus.Overall.NEEDS_ATTENTION;
        }
        if (uploaders.isEmpty() || uploaders.stream().allMatch(u -> u.lastHealth() == null)) {
            // 沒有 UP 主，或每個都還沒跑完第一輪 —— 都還不到可以說「正常」的程度
            return SystemStatus.Overall.STARTING;
        }
        boolean degraded = uploaders.stream().anyMatch(u -> u.consecutiveFailures() > 0)
                || downloads.retryableCount() > 0;
        return degraded ? SystemStatus.Overall.DEGRADED : SystemStatus.Overall.HEALTHY;
    }

    private static SystemStatus.Uploader toUploader(UploaderPoller.Snapshot snapshot) {
        UploaderPoller.PollOutcome last = snapshot.lastOutcome();
        return new SystemStatus.Uploader(
                snapshot.mid(),
                snapshot.name(),
                "https://space.bilibili.com/" + snapshot.mid(),
                last == null ? null : last.at(),
                last == null ? null : last.health(),
                last == null ? null : last.reason(),
                last == null ? 0 : last.newVideos(),
                snapshot.nextPollAt(),
                snapshot.consecutiveFailures(),
                millisOrNull(snapshot.currentBackoff()),
                snapshot.totalPolls(),
                snapshot.totalFailures(),
                snapshot.totalNewVideos(),
                snapshot.knownVideoCount());
    }

    private SystemStatus.Downloads downloads() {
        DownloadWorker.Active active = worker.active();
        DownloadHistory.Stats stats = downloadHistory.stats();
        return new SystemStatus.Downloads(
                queue.size(),
                queue.capacity(),
                active == null ? null : new SystemStatus.ActiveDownload(
                        active.task().bvid(),
                        active.task().title(),
                        active.task().uploaderName(),
                        active.startedAt(),
                        active.task().attempt(),
                        active.task().format()),
                queue.pending().stream().map(StatusService::toQueuedTask).toList(),
                stats.successCount(),
                stats.retryableCount(),
                stats.fatalCount(),
                downloadHistory.recent().stream().map(StatusService::toHistoryEntry).toList());
    }

    private static SystemStatus.QueuedTask toQueuedTask(DownloadTask task) {
        return new SystemStatus.QueuedTask(
                task.bvid(), task.title(), task.uploaderName(), task.detectedAt(), task.attempt(), task.format());
    }

    private static SystemStatus.HistoryEntry toHistoryEntry(DownloadHistory.Entry entry) {
        return new SystemStatus.HistoryEntry(
                entry.bvid(),
                entry.title(),
                entry.uploaderName(),
                entry.outcome(),
                entry.detail(),
                entry.finishedAt(),
                entry.elapsedSinceDetectionMillis(),
                entry.attempt(),
                entry.format());
    }

    private List<SystemStatus.AlertEntry> alerts() {
        return alertHistory.recent().stream()
                .map(entry -> new SystemStatus.AlertEntry(
                        entry.severity(), entry.key(), entry.title(), entry.detail(), entry.raisedAt()))
                .toList();
    }

    private static SystemStatus.Jvm jvm() {
        Runtime runtime = Runtime.getRuntime();
        long startMillis = ManagementFactory.getRuntimeMXBean().getStartTime();
        return new SystemStatus.Jvm(
                Instant.ofEpochMilli(startMillis),
                ManagementFactory.getRuntimeMXBean().getUptime(),
                runtime.totalMemory() - runtime.freeMemory(),
                runtime.maxMemory());
    }

    private SystemStatus.Config config() {
        MonitorProperties.Poll poll = properties.poll();
        MonitorProperties.Backoff backoff = properties.backoff();
        MonitorProperties.Alert alert = properties.alert();
        return new SystemStatus.Config(
                poll.baseInterval().toMillis(),
                poll.jitter().toMillis(),
                backoff.initialInterval().toMillis(),
                backoff.maxInterval().toMillis(),
                backoff.failureThreshold(),
                alert != null && alert.throttle() != null ? alert.throttle().toMillis() : 0,
                properties.download().outputDir(),
                alertService.channelNames());
    }

    private static Long millisOrNull(Duration duration) {
        return duration == null ? null : duration.toMillis();
    }
}
