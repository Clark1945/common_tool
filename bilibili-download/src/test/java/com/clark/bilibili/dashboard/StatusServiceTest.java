package com.clark.bilibili.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.clark.bilibili.alert.Alert;
import com.clark.bilibili.alert.AlertHistoryNotifier;
import com.clark.bilibili.alert.AlertService;
import com.clark.bilibili.api.FallbackVideoSource;
import com.clark.bilibili.config.MonitorProperties;
import com.clark.bilibili.download.DownloadHistory;
import com.clark.bilibili.download.DownloadQueue;
import com.clark.bilibili.download.DownloadResult;
import com.clark.bilibili.download.DownloadTask;
import com.clark.bilibili.download.DownloadWorker;
import com.clark.bilibili.guard.ApiHealth;
import com.clark.bilibili.poller.PollingScheduler;
import com.clark.bilibili.poller.UploaderPoller;

class StatusServiceTest {

    private PollingScheduler scheduler;
    private DownloadWorker worker;
    private FallbackVideoSource source;
    private DownloadQueue queue;
    private DownloadHistory downloadHistory;
    private AlertHistoryNotifier alertHistory;
    private StatusService statusService;

    @BeforeEach
    void setUp() {
        scheduler = mock(PollingScheduler.class);
        worker = mock(DownloadWorker.class);
        source = mock(FallbackVideoSource.class);
        queue = new DownloadQueue();
        downloadHistory = new DownloadHistory();
        alertHistory = new AlertHistoryNotifier();

        AlertService alertService = mock(AlertService.class);
        when(alertService.channelNames()).thenReturn(List.of("log"));
        when(scheduler.snapshots()).thenReturn(List.of());
        when(source.status()).thenReturn(healthySource());

        statusService = new StatusService(scheduler, queue, worker, downloadHistory, alertHistory,
                alertService, source, properties());
    }

    private static FallbackVideoSource.Status healthySource() {
        return new FallbackVideoSource.Status("app 端", "web 端", null, "app 端");
    }

    private static MonitorProperties properties() {
        return new MonitorProperties(
                List.of(),
                null,
                new MonitorProperties.Poll(Duration.ofSeconds(45), Duration.ofSeconds(15)),
                new MonitorProperties.Backoff(Duration.ofMinutes(1), 2, Duration.ofMinutes(30), 5),
                new MonitorProperties.Download("yt-dlp", "", "./downloads"),
                null,
                new MonitorProperties.Alert(Duration.ofMinutes(30), null));
    }

    private static UploaderPoller.Snapshot snapshot(ApiHealth health, int consecutiveFailures, Duration backoff) {
        UploaderPoller.PollOutcome outcome = health == null ? null
                : new UploaderPoller.PollOutcome(Instant.parse("2026-08-16T10:00:00Z"), health, "原因", 0);
        return new UploaderPoller.Snapshot("123", "測試頻道", outcome,
                Instant.parse("2026-08-16T10:00:45Z"), consecutiveFailures, backoff, 10, 2, 1, 42);
    }

    private static DownloadTask task(String bvid) {
        return DownloadTask.of(bvid, "《" + bvid + "》", "測試頻道", Instant.parse("2026-08-16T09:00:00Z"));
    }

    // --- 全服務結論 ---

    @Test
    void reportsStartingBeforeAnyUploaderIsConfigured() {
        assertThat(statusService.current().overall()).isEqualTo(SystemStatus.Overall.STARTING);
    }

    @Test
    void reportsStartingUntilTheFirstPollCompletes() {
        when(scheduler.snapshots()).thenReturn(List.of(snapshot(null, 0, null)));

        assertThat(statusService.current().overall()).isEqualTo(SystemStatus.Overall.STARTING);
    }

    @Test
    void reportsHealthyWhenEveryUploaderIsOk() {
        when(scheduler.snapshots()).thenReturn(List.of(snapshot(ApiHealth.OK, 0, null)));

        assertThat(statusService.current().overall()).isEqualTo(SystemStatus.Overall.HEALTHY);
    }

    /** 退避中屬於「等一下就好」，不該跟「不動手不會好」用同一個顏色。 */
    @Test
    void reportsDegradedWhileBackingOff() {
        when(scheduler.snapshots())
                .thenReturn(List.of(snapshot(ApiHealth.RATE_LIMITED, 2, Duration.ofMinutes(4))));

        assertThat(statusService.current().overall()).isEqualTo(SystemStatus.Overall.DEGRADED);
    }

    @Test
    void reportsNeedsAttentionWhenAnUploaderNeedsIt() {
        when(scheduler.snapshots())
                .thenReturn(List.of(snapshot(ApiHealth.OK, 0, null), snapshot(ApiHealth.NEEDS_ATTENTION, 1, null)));

        assertThat(statusService.current().overall()).isEqualTo(SystemStatus.Overall.NEEDS_ATTENTION);
    }

    /**
     * 主來源冷卻代表 appkey 疑似被停用，備援頂著只是在拖時間。
     * 這件事不會反映在任何一個 UP 主的健康狀態上（它們看起來都正常），
     * 所以整體結論必須自己看這個訊號，否則它就沉了。
     */
    @Test
    void reportsNeedsAttentionWhilePrimarySourceIsInCooldownEvenIfPollsLookFine() {
        when(scheduler.snapshots()).thenReturn(List.of(snapshot(ApiHealth.OK, 0, null)));
        when(source.status()).thenReturn(new FallbackVideoSource.Status(
                "app 端", "web 端", Instant.parse("2026-08-16T10:30:00Z"), "web 端"));

        assertThat(statusService.current().overall()).isEqualTo(SystemStatus.Overall.NEEDS_ATTENTION);
    }

    /** FATAL 是環境問題，重試無用 —— 輪詢再正常也不能說整體健康。 */
    @Test
    void reportsNeedsAttentionAfterAFatalDownload() {
        when(scheduler.snapshots()).thenReturn(List.of(snapshot(ApiHealth.OK, 0, null)));
        downloadHistory.record(task("BV1"), DownloadResult.fatal("缺 ffmpeg"), Instant.now());

        assertThat(statusService.current().overall()).isEqualTo(SystemStatus.Overall.NEEDS_ATTENTION);
    }

    // --- 欄位對應 ---

    @Test
    void exposesUploaderDetailIncludingBackoffAndSpaceUrl() {
        when(scheduler.snapshots())
                .thenReturn(List.of(snapshot(ApiHealth.RATE_LIMITED, 3, Duration.ofMinutes(4))));

        SystemStatus.Uploader uploader = statusService.current().uploaders().get(0);

        assertThat(uploader.name()).isEqualTo("測試頻道");
        assertThat(uploader.spaceUrl()).isEqualTo("https://space.bilibili.com/123");
        assertThat(uploader.lastHealth()).isEqualTo(ApiHealth.RATE_LIMITED);
        assertThat(uploader.lastReason()).isEqualTo("原因");
        assertThat(uploader.consecutiveFailures()).isEqualTo(3);
        assertThat(uploader.currentBackoffMillis()).isEqualTo(240_000);
        assertThat(uploader.knownVideoCount()).isEqualTo(42);
    }

    /** 沒有退避時要是 null 而非 0：0 會被讀成「退避 0 秒」，那是另一個意思。 */
    @Test
    void leavesBackoffNullWhenNotBackingOff() {
        when(scheduler.snapshots()).thenReturn(List.of(snapshot(ApiHealth.OK, 0, null)));

        assertThat(statusService.current().uploaders().get(0).currentBackoffMillis()).isNull();
    }

    @Test
    void exposesQueueContentsAndActiveDownload() {
        queue.submit(task("BV1"));
        queue.submit(task("BV2"));
        when(worker.active()).thenReturn(
                new DownloadWorker.Active(task("BV0"), Instant.parse("2026-08-16T10:00:00Z")));

        SystemStatus.Downloads downloads = statusService.current().downloads();

        assertThat(downloads.queued()).isEqualTo(2);
        assertThat(downloads.capacity()).isEqualTo(queue.capacity());
        assertThat(downloads.active().bvid()).isEqualTo("BV0");
        assertThat(downloads.pending()).extracting(SystemStatus.QueuedTask::bvid).containsExactly("BV1", "BV2");
    }

    /** 儀表板要標得出哪些是 MP3，格式必須一路傳到佇列、進行中與歷史紀錄。 */
    @Test
    void exposesTheFormatOfQueuedActiveAndFinishedDownloads() {
        DownloadTask mp3 = DownloadTask.manual("BV3", "音訊", "測試頻道", Instant.parse("2026-08-16T09:00:00Z"),
                com.clark.bilibili.download.MediaFormat.MP3);
        queue.submit(mp3);
        queue.submit(task("BV4"));
        when(worker.active()).thenReturn(new DownloadWorker.Active(mp3, Instant.parse("2026-08-16T10:00:00Z")));
        downloadHistory.record(mp3, DownloadResult.success("ok"), Instant.parse("2026-08-16T10:00:05Z"));

        SystemStatus.Downloads downloads = statusService.current().downloads();

        assertThat(downloads.pending()).extracting(SystemStatus.QueuedTask::format)
                .containsExactly(com.clark.bilibili.download.MediaFormat.MP3, com.clark.bilibili.download.MediaFormat.MP4);
        assertThat(downloads.active().format()).isEqualTo(com.clark.bilibili.download.MediaFormat.MP3);
        assertThat(downloads.recent().get(0).format()).isEqualTo(com.clark.bilibili.download.MediaFormat.MP3);
    }

    @Test
    void leavesActiveDownloadNullWhenIdle() {
        assertThat(statusService.current().downloads().active()).isNull();
    }

    @Test
    void exposesAlertsMostRecentFirst() {
        alertHistory.send(Alert.warning("k1", "先發生的", null));
        alertHistory.send(Alert.critical("k2", "後發生的", null));

        assertThat(statusService.current().alerts()).extracting(SystemStatus.AlertEntry::title)
                .containsExactly("後發生的", "先發生的");
    }

    /** 設定值放進儀表板，是為了讓人判斷「下次輪詢還有 6 分鐘」是退避還是本來就這樣。 */
    @Test
    void exposesEffectiveConfiguration() {
        SystemStatus.Config config = statusService.current().config();

        assertThat(config.pollBaseIntervalMillis()).isEqualTo(45_000);
        assertThat(config.pollJitterMillis()).isEqualTo(15_000);
        assertThat(config.backoffMaxMillis()).isEqualTo(1_800_000);
        assertThat(config.backoffFailureThreshold()).isEqualTo(5);
        assertThat(config.outputDir()).isEqualTo("./downloads");
        assertThat(config.alertChannels()).containsExactly("log");
    }
}
