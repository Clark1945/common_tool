package com.clark.bilibili.download;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import com.clark.bilibili.config.MonitorProperties;
import com.clark.bilibili.download.ManualDownloadService.InvalidInputException;
import com.clark.bilibili.download.ManualDownloadService.QueueFullException;
import com.clark.bilibili.download.PlayInfo.Page;
import com.clark.bilibili.download.PlayInfo.VideoInfo;
import com.clark.bilibili.state.UploaderStore;

class ManualDownloadServiceTest {

    private BilibiliPlayApi api;
    private DownloadQueue queue;
    private UploaderStore uploaders;
    private ManualDownloadService service;

    private static final Instant PUBLISHED = Instant.parse("2026-10-25T03:43:24Z");

    @BeforeEach
    void setUp() throws IOException {
        api = mock(BilibiliPlayApi.class);
        queue = mock(DownloadQueue.class);
        uploaders = mock(UploaderStore.class);
        when(queue.submit(any())).thenReturn(true);
        when(uploaders.list()).thenReturn(List.of());
        when(api.fetchVideoInfo("BV1KGHg6hEz8")).thenReturn(new VideoInfo("花开🌸绫波MMD",
                List.of(new Page(1, 1, "")), "1436313823", "蝶に螢", PUBLISHED));
        service = new ManualDownloadService(api, queue, uploaders);
    }

    private DownloadTask enqueued() {
        ArgumentCaptor<DownloadTask> captor = ArgumentCaptor.forClass(DownloadTask.class);
        verify(queue).submit(captor.capture());
        return captor.getValue();
    }

    // --- 從輸入抓 BV 號 ---

    @ParameterizedTest
    @ValueSource(strings = {
            "BV1KGHg6hEz8",
            "  BV1KGHg6hEz8  ",
            "https://www.bilibili.com/video/BV1KGHg6hEz8",
            "https://www.bilibili.com/video/BV1KGHg6hEz8/",
            "https://www.bilibili.com/video/BV1KGHg6hEz8/?spm_id_from=333.337.search-card.all.click&vd_source=abc",
            "https://m.bilibili.com/video/BV1KGHg6hEz8?p=3",
            "【影片標題】 https://www.bilibili.com/video/BV1KGHg6hEz8/ 分享給你"
    })
    void extractsTheBvidFromCommonForms(String input) {
        assertThat(ManualDownloadService.extractBvid(input)).isEqualTo("BV1KGHg6hEz8");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"hello", "https://example.com/video/123", "BV123", "av170001", "https://b23.tv/abcd123"})
    void rejectsInputWithoutABvid(String input) {
        assertThat(ManualDownloadService.extractBvid(input)).isNull();
    }

    @Test
    void rejectsAbsurdlyLongInputInsteadOfScanningIt() {
        String huge = "x".repeat(5000) + "BV1KGHg6hEz8";

        assertThat(ManualDownloadService.extractBvid(huge)).isNull();
    }

    // --- 入列 ---

    @Test
    void queuesAManualTaskWithTheChosenFormat() throws Exception {
        ManualDownloadService.Accepted accepted = service.submit("BV1KGHg6hEz8", MediaFormat.MP3);

        DownloadTask task = enqueued();
        assertThat(task.bvid()).isEqualTo("BV1KGHg6hEz8");
        assertThat(task.title()).isEqualTo("花开🌸绫波MMD");
        assertThat(task.format()).isEqualTo(MediaFormat.MP3);
        assertThat(task.manual()).isTrue();
        assertThat(task.publishedAt()).isEqualTo(PUBLISHED);
        assertThat(accepted.title()).isEqualTo("花开🌸绫波MMD");
        assertThat(accepted.format()).isEqualTo(MediaFormat.MP3);
    }

    @Test
    void usesTheBilibiliNameWhenTheUploaderIsNotTracked() throws Exception {
        service.submit("https://www.bilibili.com/video/BV1KGHg6hEz8", MediaFormat.MP4);

        assertThat(enqueued().uploaderName()).isEqualTo("蝶に螢");
    }

    /** 否則同一位 UP 主的影片會因為「名單上的暱稱」與「B站上的名稱」不同而散在兩個資料夾。 */
    @Test
    void usesTheTrackedNameSoTheFileLandsInTheSameFolderAsAutomaticDownloads() throws Exception {
        when(uploaders.list()).thenReturn(List.of(new MonitorProperties.Uploader("1436313823", "梅尔特LIth")));

        service.submit("BV1KGHg6hEz8", MediaFormat.MP4);

        assertThat(enqueued().uploaderName()).isEqualTo("梅尔特LIth");
    }

    @Test
    void ignoresATrackedEntryWithABlankName() throws Exception {
        when(uploaders.list()).thenReturn(List.of(new MonitorProperties.Uploader("1436313823", " ")));

        service.submit("BV1KGHg6hEz8", MediaFormat.MP4);

        assertThat(enqueued().uploaderName()).isEqualTo("蝶に螢");
    }

    @Test
    void fallsBackToTheCurrentTimeWhenThePublishTimeIsUnknown() throws Exception {
        when(api.fetchVideoInfo("BV1KGHg6hEz8")).thenReturn(new VideoInfo("標題", List.of(new Page(1, 1, ""))));

        service.submit("BV1KGHg6hEz8", MediaFormat.MP4);

        assertThat(enqueued().publishedAt()).isBetween(Instant.now().minusSeconds(10), Instant.now().plusSeconds(10));
    }

    // --- 失敗 ---

    @Test
    void rejectsInputThatIsNotAVideoWithoutCallingTheApi() throws Exception {
        assertThatThrownBy(() -> service.submit("隨便貼的文字", MediaFormat.MP4))
                .isInstanceOf(InvalidInputException.class).hasMessageContaining("BV 號");

        verify(api, never()).fetchVideoInfo(any());
        verify(queue, never()).submit(any());
    }

    @Test
    void rejectsAMissingFormat() {
        assertThatThrownBy(() -> service.submit("BV1KGHg6hEz8", null))
                .isInstanceOf(InvalidInputException.class).hasMessageContaining("格式");
    }

    /** 影片不存在、被風控等原因要當下就讓使用者看到，而不是入列之後才在歷史紀錄裡失敗。 */
    @Test
    void surfacesLookupFailuresInsteadOfQueueingBlindly() throws Exception {
        when(api.fetchVideoInfo("BV1KGHg6hEz8")).thenThrow(new IOException("業務碼 -404：啥都木有"));

        assertThatThrownBy(() -> service.submit("BV1KGHg6hEz8", MediaFormat.MP4))
                .isInstanceOf(IOException.class).hasMessageContaining("-404");

        verify(queue, never()).submit(any());
    }

    @Test
    void reportsAFullQueue() {
        when(queue.submit(any())).thenReturn(false);

        assertThatThrownBy(() -> service.submit("BV1KGHg6hEz8", MediaFormat.MP4))
                .isInstanceOf(QueueFullException.class).hasMessageContaining("佇列已滿");
    }
}
