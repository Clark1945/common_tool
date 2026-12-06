package com.clark.bilibili.poller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.clark.bilibili.alert.Alert;
import com.clark.bilibili.alert.AlertService;
import com.clark.bilibili.api.BilibiliApiClient;
import com.clark.bilibili.api.SpaceVideoFetch;
import com.clark.bilibili.api.dto.SpaceVideoResponse.VideoItem;
import com.clark.bilibili.config.MonitorProperties;
import com.clark.bilibili.download.DownloadQueue;
import com.clark.bilibili.download.DownloadTask;
import com.clark.bilibili.guard.ValidationResult;
import com.clark.bilibili.state.KnownVideoStore;

class UploaderPollerTest {

    private BilibiliApiClient apiClient;
    private KnownVideoStore store;
    private DownloadQueue downloadQueue;
    private AlertService alertService;
    private UploaderPoller poller;

    private static final Duration BASE = Duration.ofSeconds(45);
    private static final Duration JITTER = Duration.ofSeconds(15);

    @BeforeEach
    void setUp() {
        apiClient = mock(BilibiliApiClient.class);
        store = mock(KnownVideoStore.class);
        downloadQueue = mock(DownloadQueue.class);
        alertService = mock(AlertService.class);
        when(store.recordAndReturnNew(anyString(), any())).thenReturn(List.of());

        MonitorProperties properties = new MonitorProperties(
                List.of(),
                new MonitorProperties.Api("https://api.bilibili.com", "ua", "ref", "", Duration.ofSeconds(10)),
                new MonitorProperties.Poll(BASE, JITTER),
                new MonitorProperties.Backoff(Duration.ofMinutes(1), 2, Duration.ofMinutes(30), 5),
                new MonitorProperties.Download("yt-dlp", "", "./downloads"),
                new MonitorProperties.State("./data/state.json", "./data/buvid.json"),
                new MonitorProperties.Alert(Duration.ofMinutes(30), null));

        poller = new UploaderPoller(new MonitorProperties.Uploader("1", "測試UP"), properties, apiClient, store,
                downloadQueue, alertService);
    }

    /**
     * 退避間隔帶 ±20% 抖動，所以只能驗落在區間內。
     * 區間本身仍夠窄，足以區分 1 分、2 分、4 分這幾階（互不重疊）。
     */
    private void assertBackoffAbout(Duration expected) {
        Duration slack = Duration.ofMillis((long) (expected.toMillis() * 0.2));
        assertThat(poller.nextDelay()).isBetween(expected.minus(slack), expected.plus(slack));
    }

    private void respondOk() {
        when(apiClient.fetchLatestVideos("1"))
                .thenReturn(new SpaceVideoFetch(ValidationResult.ok(), List.of()));
    }

    private void respondRateLimited() {
        when(apiClient.fetchLatestVideos("1"))
                .thenReturn(SpaceVideoFetch.failed(ValidationResult.rateLimited("業務碼 -352")));
    }

    @Test
    void usesBaseIntervalWithJitterWhenHealthy() {
        respondOk();
        poller.run();

        assertThat(poller.nextDelay()).isBetween(BASE.minus(JITTER), BASE.plus(JITTER));
    }

    @Test
    void backsOffToInitialIntervalOnFirstRateLimit() {
        respondRateLimited();
        poller.run();

        assertBackoffAbout(Duration.ofMinutes(1));
    }

    @Test
    void backsOffExponentiallyOnRepeatedRateLimits() {
        respondRateLimited();

        poller.run();
        assertBackoffAbout(Duration.ofMinutes(1));
        poller.run();
        assertBackoffAbout(Duration.ofMinutes(2));
        poller.run();
        assertBackoffAbout(Duration.ofMinutes(4));
    }

    @Test
    void capsBackoffAtConfiguredMaximum() {
        respondRateLimited();
        for (int i = 0; i < 20; i++) {
            poller.run();
        }

        // 沒有上限的話這裡會是 1 分 × 2^20，區間比對足以擋住那種失控
        assertBackoffAbout(Duration.ofMinutes(30));
    }

    /** 退避期間若是精準的固定週期，反而成為風控最好認的特徵。 */
    @Test
    void backoffDelayIsNotAFixedPeriod() {
        respondRateLimited();
        poller.run();

        // 只要求「不是每次都同一個值」；比對兩兩相異會有極小機率的抽樣碰撞，那種偶發紅燈不值得
        assertThat(new HashSet<>(List.of(poller.nextDelay(), poller.nextDelay(), poller.nextDelay(),
                poller.nextDelay(), poller.nextDelay(), poller.nextDelay())))
                .hasSizeGreaterThan(1);
    }

    @Test
    void returnsToNormalIntervalAfterRecovery() {
        respondRateLimited();
        poller.run();
        poller.run();
        respondOk();
        poller.run();

        assertThat(poller.nextDelay()).isBetween(BASE.minus(JITTER), BASE.plus(JITTER));
    }

    @Test
    void backsOffWhenResponseNeedsAttention() {
        when(apiClient.fetchLatestVideos("1"))
                .thenReturn(SpaceVideoFetch.failed(ValidationResult.needsAttention("業務碼 -101")));

        poller.run();

        assertBackoffAbout(Duration.ofMinutes(1));
    }

    @Test
    void keepsSchedulingWhenApiClientThrows() {
        when(apiClient.fetchLatestVideos("1")).thenThrow(new IllegalStateException("boom"));

        poller.run();

        // 例外不可逸出，否則排程鏈會直接斷掉
        assertBackoffAbout(Duration.ofMinutes(1));
    }

    @Test
    void recordsFetchedVideosIntoStore() {
        VideoItem newVideo = new VideoItem("BV9", 9L, "新片", 1700000000L, "02:00", "up");
        when(apiClient.fetchLatestVideos("1"))
                .thenReturn(new SpaceVideoFetch(ValidationResult.ok(), List.of(newVideo)));
        when(store.recordAndReturnNew("1", List.of(newVideo))).thenReturn(List.of(newVideo));

        poller.run();

        assertThat(poller.nextDelay()).isBetween(BASE.minus(JITTER), BASE.plus(JITTER));
    }

    @Test
    void enqueuesNewVideosForDownload() {
        VideoItem newVideo = new VideoItem("BV9", 9L, "新片", 1700000000L, "02:00", "up");
        when(apiClient.fetchLatestVideos("1"))
                .thenReturn(new SpaceVideoFetch(ValidationResult.ok(), List.of(newVideo)));
        when(store.recordAndReturnNew("1", List.of(newVideo))).thenReturn(List.of(newVideo));

        poller.run();

        ArgumentCaptor<DownloadTask> captor = ArgumentCaptor.forClass(DownloadTask.class);
        verify(downloadQueue).submit(captor.capture());
        DownloadTask task = captor.getValue();

        assertThat(task.bvid()).isEqualTo("BV9");
        assertThat(task.title()).isEqualTo("新片");
        // 用 displayName 而非 mid，這個值會變成歸檔目錄名
        assertThat(task.uploaderName()).isEqualTo("測試UP");
        assertThat(task.publishedAt()).isEqualTo(Instant.ofEpochSecond(1700000000L));
        assertThat(task.attempt()).isZero();
    }

    /** 只有「新」影片才該入列，否則每輪都會把整頁舊片重下一次。 */
    @Test
    void doesNotEnqueueWhenNothingIsNew() {
        respondOk();

        poller.run();

        verify(downloadQueue, never()).submit(any());
    }

    /** 連續失敗達門檻要告警，否則異常只留在沒人看的 log 裡。 */
    @Test
    void alertsAfterReachingFailureThreshold() {
        respondRateLimited();

        for (int i = 0; i < 4; i++) {
            poller.run();
        }
        verify(alertService, never()).raise(any());

        // 門檻是 5
        poller.run();

        ArgumentCaptor<Alert> captor = ArgumentCaptor.forClass(Alert.class);
        verify(alertService).raise(captor.capture());
        assertThat(captor.getValue().severity()).isEqualTo(Alert.Severity.CRITICAL);
        assertThat(captor.getValue().title()).contains("測試UP").contains("5");
    }

    /** 需人工介入的問題不會自己好，不必等到連續失敗門檻。 */
    @Test
    void alertsImmediatelyWhenResponseNeedsAttention() {
        when(apiClient.fetchLatestVideos("1"))
                .thenReturn(SpaceVideoFetch.failed(ValidationResult.needsAttention("業務碼 -3：签名错误")));

        poller.run();

        ArgumentCaptor<Alert> captor = ArgumentCaptor.forClass(Alert.class);
        verify(alertService).raise(captor.capture());
        assertThat(captor.getValue().severity()).isEqualTo(Alert.Severity.CRITICAL);
        assertThat(captor.getValue().detail()).contains("-3");
    }

    /** 恢復也要通知，否則人會停在「還在故障」的印象裡。 */
    @Test
    void alertsRecoveryOnlyIfItHadAlerted() {
        respondRateLimited();
        for (int i = 0; i < 5; i++) {
            poller.run();
        }
        respondOk();
        poller.run();

        ArgumentCaptor<Alert> captor = ArgumentCaptor.forClass(Alert.class);
        verify(alertService, times(2)).raise(captor.capture());
        assertThat(captor.getAllValues().get(1).severity()).isEqualTo(Alert.Severity.RECOVERY);
    }

    /** 短暫失敗後恢復不該發通知，那只是退避機制正常運作。 */
    @Test
    void staysSilentForBriefFailures() {
        respondRateLimited();
        poller.run();
        respondOk();
        poller.run();

        verify(alertService, never()).raise(any());
    }

    /**
     * 入列失敗（佇列滿）不能讓輪詢中斷 —— 監控停擺比漏一次下載嚴重得多。
     */
    @Test
    void keepsPollingWhenQueueRejectsTask() {
        VideoItem newVideo = new VideoItem("BV9", 9L, "新片", 1700000000L, "02:00", "up");
        when(apiClient.fetchLatestVideos("1"))
                .thenReturn(new SpaceVideoFetch(ValidationResult.ok(), List.of(newVideo)));
        when(store.recordAndReturnNew("1", List.of(newVideo))).thenReturn(List.of(newVideo));
        when(downloadQueue.submit(any())).thenReturn(false);

        poller.run();

        // 沒有進入退避，表示這一輪仍算成功
        assertThat(poller.nextDelay()).isBetween(BASE.minus(JITTER), BASE.plus(JITTER));
    }
}
