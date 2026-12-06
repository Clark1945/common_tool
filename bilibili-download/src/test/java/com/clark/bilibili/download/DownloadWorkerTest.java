package com.clark.bilibili.download;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.TaskScheduler;

import com.clark.bilibili.alert.Alert;
import com.clark.bilibili.alert.AlertService;

/**
 * 驗證兩段式下載：yt-dlp 試 3 次，全部失敗後改走 API 備援再試 2 次。
 * 用 {@code attempt}（第幾次嘗試）決定走哪一條，所以每個情境只要換掉任務的 attempt。
 */
class DownloadWorkerTest {

    private DownloadQueue queue;
    private VideoDownloader ytDlp;
    private ApiVideoDownloader api;
    private TaskScheduler scheduler;
    private AlertService alerts;
    private DownloadHistory history;
    private DownloadWorker worker;

    @BeforeEach
    void setUp() {
        queue = new DownloadQueue();
        ytDlp = mock(VideoDownloader.class);
        api = mock(ApiVideoDownloader.class);
        scheduler = mock(TaskScheduler.class);
        alerts = mock(AlertService.class);
        history = new DownloadHistory();
        worker = new DownloadWorker(queue, ytDlp, api, scheduler, alerts, history);
    }

    private static DownloadTask taskAtAttempt(int attempt) {
        DownloadTask task = DownloadTask.of("BV1abc", "標題", "UP", Instant.parse("2026-10-25T03:43:24Z"));
        for (int i = 0; i < attempt; i++) {
            task = task.nextAttempt();
        }
        return task;
    }

    private Instant scheduledAt() {
        ArgumentCaptor<Instant> captor = ArgumentCaptor.forClass(Instant.class);
        verify(scheduler).schedule(any(Runnable.class), captor.capture());
        return captor.getValue();
    }

    private void ytDlpReturns(DownloadResult result) {
        when(ytDlp.download(any())).thenReturn(result);
    }

    private void apiReturns(DownloadResult result) {
        when(api.download(any())).thenReturn(result);
    }

    // --- yt-dlp 階段 ---

    @Test
    void usesYtDlpFirstAndNeverTouchesTheApiOnSuccess() {
        ytDlpReturns(DownloadResult.success("ok"));

        worker.handle(taskAtAttempt(0));

        verify(api, never()).download(any());
        verify(scheduler, never()).schedule(any(Runnable.class), any(Instant.class));
        assertThat(history.recent().get(0).outcome()).isEqualTo(DownloadResult.Outcome.SUCCESS);
    }

    @Test
    void retriesYtDlpAfterAnEarlyFailure() {
        ytDlpReturns(DownloadResult.retryable("Unable to extract initial state"));

        worker.handle(taskAtAttempt(0));

        verify(api, never()).download(any());
        assertThat(Duration.between(Instant.now(), scheduledAt())).isBetween(Duration.ofSeconds(50), Duration.ofSeconds(70));
        assertThat(history.recent().get(0).outcome()).isEqualTo(DownloadResult.Outcome.RETRYABLE);
    }

    @Test
    void theSecondYtDlpFailureWaitsLongerBeforeRetrying() {
        ytDlpReturns(DownloadResult.retryable("boom"));

        worker.handle(taskAtAttempt(1));

        assertThat(Duration.between(Instant.now(), scheduledAt())).isBetween(Duration.ofSeconds(110), Duration.ofSeconds(130));
    }

    /** 第 3 次 yt-dlp 失敗：不是「將重試」，而是立刻轉 API。失敗原因多半是 yt-dlp 本身，再等沒有意義。 */
    @Test
    void switchesToTheApiImmediatelyAfterTheThirdYtDlpFailure() {
        ytDlpReturns(DownloadResult.retryable("Unable to extract initial state"));

        worker.handle(taskAtAttempt(2));

        verify(api, never()).download(any());
        assertThat(Duration.between(Instant.now(), scheduledAt())).isLessThan(Duration.ofSeconds(5));
        assertThat(history.recent().get(0).outcome()).isEqualTo(DownloadResult.Outcome.FALLBACK);
        // 還有 API 這條路，此時不能就說「放棄」
        verify(alerts, never()).raise(any());
    }

    @Test
    void theScheduledFollowUpIsTheNextAttempt() {
        ytDlpReturns(DownloadResult.retryable("boom"));
        worker.handle(taskAtAttempt(2));

        ArgumentCaptor<Runnable> captor = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).schedule(captor.capture(), any(Instant.class));
        captor.getValue().run();

        assertThat(queue.pending()).extracting(DownloadTask::attempt).containsExactly(3);
    }

    /** 環境問題（yt-dlp 沒裝）不走備援，維持原本「立即要人介入」的行為。 */
    @Test
    void aFatalYtDlpFailureDoesNotFallBack() {
        ytDlpReturns(DownloadResult.fatal("無法執行 yt-dlp"));

        worker.handle(taskAtAttempt(0));

        verify(api, never()).download(any());
        verify(scheduler, never()).schedule(any(Runnable.class), any(Instant.class));
        ArgumentCaptor<Alert> alert = ArgumentCaptor.forClass(Alert.class);
        verify(alerts).raise(alert.capture());
        assertThat(alert.getValue().key()).isEqualTo("download:fatal");
    }

    // --- API 備援階段 ---

    @Test
    void usesTheApiOnceYtDlpAttemptsAreExhausted() {
        apiReturns(DownloadResult.success("已存在或已下載"));

        worker.handle(taskAtAttempt(3));

        verify(ytDlp, never()).download(any());
        verify(api).download(any());
        verify(scheduler, never()).schedule(any(Runnable.class), any(Instant.class));
        verify(alerts, never()).raise(any());
        DownloadHistory.Entry entry = history.recent().get(0);
        assertThat(entry.outcome()).isEqualTo(DownloadResult.Outcome.SUCCESS);
        // 儀表板上要分得出這一筆是備援下載成功的
        assertThat(entry.detail()).startsWith("API 備援：");
    }

    @Test
    void retriesTheApiOnceAfterItsFirstFailure() {
        apiReturns(DownloadResult.retryable("HTTP 403"));

        worker.handle(taskAtAttempt(3));

        assertThat(Duration.between(Instant.now(), scheduledAt())).isBetween(Duration.ofSeconds(50), Duration.ofSeconds(70));
        verify(alerts, never()).raise(any());
        assertThat(history.recent().get(0).outcome()).isEqualTo(DownloadResult.Outcome.RETRYABLE);
    }

    @Test
    void givesUpAndAlertsOnceTheApiAttemptsAreExhaustedToo() {
        apiReturns(DownloadResult.retryable("HTTP 403"));

        worker.handle(taskAtAttempt(4));

        verify(scheduler, never()).schedule(any(Runnable.class), any(Instant.class));
        ArgumentCaptor<Alert> alert = ArgumentCaptor.forClass(Alert.class);
        verify(alerts).raise(alert.capture());
        assertThat(alert.getValue().severity()).isEqualTo(Alert.Severity.CRITICAL);
        // 告警鍵帶 bvid：放棄某一部是針對該片的事實，不該被另一部蓋掉
        assertThat(alert.getValue().key()).isEqualTo("download:gaveup:BV1abc");
        assertThat(alert.getValue().detail()).contains("yt-dlp").contains("API 備援").contains("HTTP 403");
        // 影片確實漏掉了，標成無法恢復，儀表板整體才會轉成需要處理
        assertThat(history.recent().get(0).outcome()).isEqualTo(DownloadResult.Outcome.FATAL);
    }

    @Test
    void aMissingFfmpegDuringApiDownloadIsFatalAndNotRetried() {
        apiReturns(DownloadResult.fatal("無法執行 ffmpeg"));

        worker.handle(taskAtAttempt(3));

        verify(scheduler, never()).schedule(any(Runnable.class), any(Instant.class));
        verify(alerts, times(1)).raise(any());
    }

    // --- 手動下載 ---

    private static DownloadTask manualTask(int attempt) {
        DownloadTask task = DownloadTask.manual("BV1abc", "標題", "UP", Instant.parse("2026-10-25T03:43:24Z"),
                MediaFormat.MP3);
        for (int i = 0; i < attempt; i++) {
            task = task.nextAttempt();
        }
        return task;
    }

    /** yt-dlp 先試 3 次是為了「自動偵測到的影片不能漏」；手動要的是現在就下載這一部。 */
    @Test
    void aManualDownloadGoesStraightToTheApiWithoutTryingYtDlp() {
        apiReturns(DownloadResult.success("done"));

        worker.handle(manualTask(0));

        verify(ytDlp, never()).download(any());
        verify(api).download(any());
        verify(scheduler, never()).schedule(any(Runnable.class), any(Instant.class));
        verify(alerts, never()).raise(any());
        assertThat(history.recent().get(0).outcome()).isEqualTo(DownloadResult.Outcome.SUCCESS);
        assertThat(history.recent().get(0).format()).isEqualTo(MediaFormat.MP3);
    }

    @Test
    void aFailedManualDownloadIsRetriedOnceAfterAMinuteAndNeverLabelledAsAFallback() {
        apiReturns(DownloadResult.retryable("HTTP 403"));

        worker.handle(manualTask(0));

        assertThat(Duration.between(Instant.now(), scheduledAt())).isBetween(Duration.ofSeconds(50), Duration.ofSeconds(70));
        // 手動下載沒有 yt-dlp 這一段，不存在「轉由備援接手」
        assertThat(history.recent().get(0).outcome()).isEqualTo(DownloadResult.Outcome.RETRYABLE);
        verify(alerts, never()).raise(any());
    }

    @Test
    void aManualDownloadGivesUpAfterTheApiAttemptsAndSaysSo() {
        apiReturns(DownloadResult.retryable("HTTP 403"));

        worker.handle(manualTask(1));

        verify(scheduler, never()).schedule(any(Runnable.class), any(Instant.class));
        ArgumentCaptor<Alert> alert = ArgumentCaptor.forClass(Alert.class);
        verify(alerts).raise(alert.capture());
        assertThat(alert.getValue().key()).isEqualTo("download:gaveup:BV1abc");
        // 不能說「yt-dlp 重試 3 次」—— 手動下載根本沒用過 yt-dlp
        assertThat(alert.getValue().detail()).contains("手動下載").contains("MP3").doesNotContain("yt-dlp");
        assertThat(history.recent().get(0).outcome()).isEqualTo(DownloadResult.Outcome.FATAL);
    }

    @Test
    void theScheduledFollowUpOfAManualDownloadStaysManualAndKeepsItsFormat() {
        apiReturns(DownloadResult.retryable("boom"));
        worker.handle(manualTask(0));

        ArgumentCaptor<Runnable> captor = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).schedule(captor.capture(), any(Instant.class));
        captor.getValue().run();

        DownloadTask next = queue.pending().get(0);
        assertThat(next.manual()).isTrue();
        assertThat(next.format()).isEqualTo(MediaFormat.MP3);
        assertThat(next.attempt()).isEqualTo(1);
    }

    // --- 狀態 ---

    @Test
    void clearsTheActiveDownloadEvenWhenTheDownloaderThrows() {
        when(ytDlp.download(any())).thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> worker.handle(taskAtAttempt(0))).isInstanceOf(IllegalStateException.class);

        // 下載器拋例外時，「正在下載」不能就這樣留在畫面上不動
        assertThat(worker.active()).isNull();
    }

    @Test
    void recordsEveryAttemptSoTheDashboardShowsTheWholeJourney() {
        ytDlpReturns(DownloadResult.retryable("boom"));
        apiReturns(DownloadResult.success("ok"));

        worker.handle(taskAtAttempt(0));
        worker.handle(taskAtAttempt(1));
        worker.handle(taskAtAttempt(2));
        worker.handle(taskAtAttempt(3));

        assertThat(history.recent()).extracting(DownloadHistory.Entry::outcome).containsExactly(
                DownloadResult.Outcome.SUCCESS, DownloadResult.Outcome.FALLBACK,
                DownloadResult.Outcome.RETRYABLE, DownloadResult.Outcome.RETRYABLE);
        assertThat(history.recent()).extracting(DownloadHistory.Entry::attempt).containsExactly(3, 2, 1, 0);
        assertThat(List.of(history.stats().successCount(), history.stats().retryableCount()))
                .containsExactly(1L, 3L);
    }
}
