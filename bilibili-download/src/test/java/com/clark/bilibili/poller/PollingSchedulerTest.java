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
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.TaskScheduler;

import com.clark.bilibili.alert.AlertService;
import com.clark.bilibili.api.VideoSource;
import com.clark.bilibili.config.MonitorProperties;
import com.clark.bilibili.download.DownloadQueue;
import com.clark.bilibili.state.KnownVideoStore;
import com.clark.bilibili.state.UploaderStore;

/**
 * 這裡刻意不測「輪詢真的有跑起來」（那需要真的等排程觸發，UploaderPollerTest 已經
 * 涵蓋輪詢本身的行為），只驗證 addUploader / removeUploader 對追蹤名單與排程的影響 ——
 * 這是本輪新增的、UploaderPollerTest 沒有覆蓋到的部分。
 */
class PollingSchedulerTest {

    private TaskScheduler taskScheduler;
    private VideoSource apiClient;
    private KnownVideoStore store;
    private DownloadQueue downloadQueue;
    private AlertService alertService;
    private UploaderStore uploaderStore;
    private PollingScheduler scheduler;

    @BeforeEach
    void setUp() {
        taskScheduler = mock(TaskScheduler.class);
        apiClient = mock(VideoSource.class);
        store = mock(KnownVideoStore.class);
        downloadQueue = mock(DownloadQueue.class);
        alertService = mock(AlertService.class);
        uploaderStore = mock(UploaderStore.class);
        when(store.knownCount(anyString())).thenReturn(0);

        MonitorProperties properties = new MonitorProperties(
                List.of(),
                new MonitorProperties.Api("https://api.bilibili.com", "ua", "ref", "", Duration.ofSeconds(10)),
                new MonitorProperties.Poll(Duration.ofSeconds(45), Duration.ofSeconds(15)),
                new MonitorProperties.Backoff(Duration.ofMinutes(1), 2, Duration.ofMinutes(30), 5),
                new MonitorProperties.Download("yt-dlp", "", "./downloads"),
                new MonitorProperties.State("./data/known-videos.json", "./data/buvid.json"),
                new MonitorProperties.Alert(Duration.ofMinutes(30), null));

        scheduler = new PollingScheduler(properties, taskScheduler, apiClient, store, downloadQueue, alertService,
                uploaderStore);
    }

    @Test
    void startPollingSchedulesEveryUploaderFromTheStore() {
        when(uploaderStore.list()).thenReturn(List.of(
                new MonitorProperties.Uploader("1", "A"), new MonitorProperties.Uploader("2", "B")));

        scheduler.startPolling();

        verify(taskScheduler, times(2)).schedule(any(Runnable.class), any(Instant.class));
        assertThat(scheduler.snapshots()).extracting(UploaderPoller.Snapshot::mid).containsExactlyInAnyOrder("1", "2");
    }

    @Test
    void startPollingDoesNothingWhenStoreIsEmpty() {
        when(uploaderStore.list()).thenReturn(List.of());

        scheduler.startPolling();

        verify(taskScheduler, never()).schedule(any(Runnable.class), any(Instant.class));
        assertThat(scheduler.snapshots()).isEmpty();
    }

    @Test
    void addUploaderStartsPollingImmediatelyAndPersists() {
        when(uploaderStore.add(any())).thenReturn(true);

        boolean added = scheduler.addUploader("123", "新頻道");

        assertThat(added).isTrue();
        verify(uploaderStore).add(new MonitorProperties.Uploader("123", "新頻道"));
        verify(taskScheduler).schedule(any(Runnable.class), any(Instant.class));
        assertThat(scheduler.snapshots()).extracting(UploaderPoller.Snapshot::mid).containsExactly("123");
    }

    @Test
    void addUploaderRejectsDuplicateMidWithoutTouchingStoreAgain() {
        when(uploaderStore.add(any())).thenReturn(true);
        scheduler.addUploader("123", "A");

        boolean addedAgain = scheduler.addUploader("123", "改名了");

        assertThat(addedAgain).isFalse();
        verify(uploaderStore, times(1)).add(any());
        assertThat(scheduler.snapshots()).hasSize(1);
    }

    @Test
    void removeUploaderStopsTrackingAndPersists() {
        when(uploaderStore.add(any())).thenReturn(true);
        scheduler.addUploader("123", "A");

        boolean removed = scheduler.removeUploader("123");

        assertThat(removed).isTrue();
        verify(uploaderStore).remove("123");
        assertThat(scheduler.snapshots()).isEmpty();
    }

    @Test
    void removeUploaderReturnsFalseWhenMidIsNotTracked() {
        boolean removed = scheduler.removeUploader("does-not-exist");

        assertThat(removed).isFalse();
        verify(uploaderStore, never()).remove(anyString());
    }
}
