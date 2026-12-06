package com.clark.bilibili.download;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.clark.bilibili.config.MonitorProperties;
import com.clark.bilibili.download.FfmpegMerger.FfmpegUnavailableException;
import com.clark.bilibili.download.PlayInfo.Page;
import com.clark.bilibili.download.PlayInfo.Streams;
import com.clark.bilibili.download.PlayInfo.VideoInfo;

class ApiVideoDownloaderTest {

    @TempDir
    Path tempDir;

    private BilibiliPlayApi api;
    private StreamDownloader streams;
    private FfmpegMerger merger;
    private ApiVideoDownloader downloader;

    private static final Instant PUBLISHED = Instant.parse("2023-11-15T04:00:00Z");
    private static final String DATE =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneId.systemDefault()).format(PUBLISHED);

    @BeforeEach
    void setUp() throws Exception {
        api = mock(BilibiliPlayApi.class);
        streams = mock(StreamDownloader.class);
        merger = mock(FfmpegMerger.class);

        // 假的下載與合併：各自在目標路徑寫一點內容，行為上等同真的產出了檔案
        doAnswer(inv -> {
            Files.writeString(inv.getArgument(1), "stream");
            return null;
        }).when(streams).download(anyList(), any(Path.class));
        doAnswer(inv -> {
            Files.writeString(inv.getArgument(2), "merged");
            return null;
        }).when(merger).merge(any(Path.class), any(Path.class), any(Path.class));
        doAnswer(inv -> {
            Files.writeString(inv.getArgument(1), "mp3");
            return null;
        }).when(merger).toMp3(any(Path.class), any(Path.class), any(), any());

        MonitorProperties properties = new MonitorProperties(
                List.of(),
                new MonitorProperties.Api("https://api.bilibili.com", "ua", "ref", "", Duration.ofSeconds(10)),
                null, null,
                new MonitorProperties.Download("yt-dlp", "", tempDir.toString()),
                null, null);
        downloader = new ApiVideoDownloader(properties, api, streams, merger);
    }

    private static DownloadTask task() {
        return DownloadTask.of("BV1abc", "標題", "UP 主", PUBLISHED);
    }

    private void givenSinglePageVideo() throws IOException {
        when(api.fetchVideoInfo("BV1abc")).thenReturn(new VideoInfo("標題", List.of(new Page(111, 1, "標題"))));
        when(api.fetchStreams(eq("BV1abc"), anyLong())).thenReturn(new Streams(
                List.of(new PlayInfo.Stream(32, "avc1.64001F", 852, 480, 800_000, List.of("http://cdn/v32")),
                        new PlayInfo.Stream(80, "avc1.640032", 1920, 1080, 4_000_000,
                                List.of("http://cdn/v80", "http://cdn/v80b"))),
                List.of(new PlayInfo.Stream(30280, "mp4a.40.2", 0, 0, 205_000, List.of("http://cdn/a")))));
    }

    @Test
    void downloadsMergesAndArchivesUsingTheSameLayoutAsYtDlp() throws Exception {
        givenSinglePageVideo();

        DownloadResult result = downloader.download(task());

        assertThat(result.isSuccess()).isTrue();
        // {output-dir}/{UP主}/{投稿日}_{bvid}_{標題}.mp4，與 VideoDownloader 的輸出一致
        Path expected = tempDir.resolve("UP 主").resolve(DATE + "_BV1abc_標題.mp4");
        assertThat(expected).exists().hasContent("merged");
        assertThat(result.detail()).contains("1080P").contains("avc1");
    }

    @Test
    void downloadsTheBestStreamsUsingPrimaryThenBackupUrls() throws Exception {
        givenSinglePageVideo();

        downloader.download(task());

        verify(streams).download(eq(List.of("http://cdn/v80", "http://cdn/v80b")), any(Path.class));
        verify(streams).download(eq(List.of("http://cdn/a")), any(Path.class));
    }

    /** 影音流是暫存的半成品，完成後不能留在歸檔目錄裡。 */
    @Test
    void leavesNoTemporaryFilesBehind() throws Exception {
        givenSinglePageVideo();

        downloader.download(task());

        assertThat(visibleAndHiddenFiles()).containsExactly(DATE + "_BV1abc_標題.mp4");
        // 檔案之外，暫存「目錄」本身也要清掉，不能留下空的 .tmp-*
        try (Stream<Path> entries = Files.list(tempDir.resolve("UP 主"))) {
            assertThat(entries.map(p -> p.getFileName().toString()).toList())
                    .containsExactly(DATE + "_BV1abc_標題.mp4");
        }
    }

    @Test
    void skipsAPageThatAlreadyExists() throws Exception {
        givenSinglePageVideo();
        Path existing = tempDir.resolve("UP 主").resolve(DATE + "_BV1abc_標題.mp4");
        Files.createDirectories(existing.getParent());
        Files.writeString(existing, "already here");

        DownloadResult result = downloader.download(task());

        assertThat(result.isSuccess()).isTrue();
        assertThat(existing).hasContent("already here");
        // 已存在就不該再取播放位址或下載，重跑不會重複消耗頻寬
        verify(api, never()).fetchStreams(anyString(), anyLong());
        verify(streams, never()).download(anyList(), any(Path.class));
    }

    @Test
    void givesEveryPartOfAMultiPartVideoItsOwnFile() throws Exception {
        when(api.fetchVideoInfo("BV1abc")).thenReturn(new VideoInfo("合輯",
                List.of(new Page(111, 1, "第一章"), new Page(222, 2, "第二章"))));
        when(api.fetchStreams(eq("BV1abc"), anyLong())).thenReturn(new Streams(
                List.of(new PlayInfo.Stream(80, "avc1.640032", 1920, 1080, 1, List.of("http://cdn/v"))),
                List.of(new PlayInfo.Stream(30280, "mp4a.40.2", 0, 0, 1, List.of("http://cdn/a")))));

        DownloadResult result = downloader.download(task());

        assertThat(result.isSuccess()).isTrue();
        assertThat(visibleAndHiddenFiles()).containsExactlyInAnyOrder(
                DATE + "_BV1abc_合輯_P1 第一章.mp4", DATE + "_BV1abc_合輯_P2 第二章.mp4");
    }

    @Test
    void anApiFailureIsRetryable() throws Exception {
        when(api.fetchVideoInfo("BV1abc")).thenThrow(new IOException("業務碼 -404：啥都木有"));

        DownloadResult result = downloader.download(task());

        assertThat(result.outcome()).isEqualTo(DownloadResult.Outcome.RETRYABLE);
        assertThat(result.detail()).contains("-404");
    }

    @Test
    void aStreamFailureIsRetryableAndCleansUpTemporaryFiles() throws Exception {
        givenSinglePageVideo();
        doThrow(new IOException("HTTP 403")).when(streams).download(eq(List.of("http://cdn/a")), any(Path.class));

        DownloadResult result = downloader.download(task());

        assertThat(result.outcome()).isEqualTo(DownloadResult.Outcome.RETRYABLE);
        assertThat(result.detail()).contains("HTTP 403");
        assertThat(visibleAndHiddenFiles()).isEmpty();
    }

    /** 沒有 ffmpeg 是環境問題，重試幾次都一樣。 */
    @Test
    void aMissingFfmpegIsFatal() throws Exception {
        givenSinglePageVideo();
        doThrow(new FfmpegUnavailableException("無法執行 ffmpeg", new IOException()))
                .when(merger).merge(any(Path.class), any(Path.class), any(Path.class));

        DownloadResult result = downloader.download(task());

        assertThat(result.outcome()).isEqualTo(DownloadResult.Outcome.FATAL);
        assertThat(visibleAndHiddenFiles()).isEmpty();
    }

    // --- MP3 ---

    private static DownloadTask mp3Task() {
        return DownloadTask.manual("BV1abc", "標題", "UP 主", PUBLISHED, MediaFormat.MP3);
    }

    @Test
    void convertsToMp3WithTheSameNamingRuleButAnMp3Extension() throws Exception {
        givenSinglePageVideo();

        DownloadResult result = downloader.download(mp3Task());

        assertThat(result.isSuccess()).isTrue();
        Path expected = tempDir.resolve("UP 主").resolve(DATE + "_BV1abc_標題.mp3");
        assertThat(expected).exists().hasContent("mp3");
        assertThat(result.detail()).contains("MP3");
    }

    /** 只要聲音，下載整條影片流只是白白浪費流量與時間。 */
    @Test
    void mp3DownloadsOnlyTheAudioStream() throws Exception {
        givenSinglePageVideo();

        downloader.download(mp3Task());

        verify(streams).download(eq(List.of("http://cdn/a")), any(Path.class));
        verify(streams, never()).download(eq(List.of("http://cdn/v80", "http://cdn/v80b")), any(Path.class));
        verify(merger, never()).merge(any(Path.class), any(Path.class), any(Path.class));
    }

    /** 標題與 UP 主寫進 ID3 標籤，播放器才顯示得出歌名而不是一串檔名。 */
    @Test
    void mp3CarriesTheTitleAndUploaderAsTags() throws Exception {
        givenSinglePageVideo();

        downloader.download(mp3Task());

        verify(merger).toMp3(any(Path.class), any(Path.class), eq("標題"), eq("UP 主"));
    }

    @Test
    void mp4AndMp3OfTheSameVideoCanCoexist() throws Exception {
        givenSinglePageVideo();

        downloader.download(DownloadTask.manual("BV1abc", "標題", "UP 主", PUBLISHED, MediaFormat.MP4));
        downloader.download(mp3Task());

        assertThat(visibleAndHiddenFiles()).containsExactlyInAnyOrder(
                DATE + "_BV1abc_標題.mp4", DATE + "_BV1abc_標題.mp3");
    }

    @Test
    void skipsAnMp3ThatAlreadyExists() throws Exception {
        givenSinglePageVideo();
        Path existing = tempDir.resolve("UP 主").resolve(DATE + "_BV1abc_標題.mp3");
        Files.createDirectories(existing.getParent());
        Files.writeString(existing, "already here");

        DownloadResult result = downloader.download(mp3Task());

        assertThat(result.isSuccess()).isTrue();
        assertThat(existing).hasContent("already here");
        verify(streams, never()).download(anyList(), any(Path.class));
    }

    @Test
    void anMp3ConversionFailureIsRetryableAndCleansUp() throws Exception {
        givenSinglePageVideo();
        doThrow(new IOException("ffmpeg 結束碼 1：Unknown encoder 'libmp3lame'"))
                .when(merger).toMp3(any(Path.class), any(Path.class), any(), any());

        DownloadResult result = downloader.download(mp3Task());

        assertThat(result.outcome()).isEqualTo(DownloadResult.Outcome.RETRYABLE);
        assertThat(result.detail()).contains("libmp3lame");
        assertThat(visibleAndHiddenFiles()).isEmpty();
    }

    @Test
    void aMissingFfmpegIsFatalForMp3Too() throws Exception {
        givenSinglePageVideo();
        doThrow(new FfmpegUnavailableException("無法執行 ffmpeg", new IOException()))
                .when(merger).toMp3(any(Path.class), any(Path.class), any(), any());

        assertThat(downloader.download(mp3Task()).outcome()).isEqualTo(DownloadResult.Outcome.FATAL);
    }

    // --- 檔名 ---

    @Test
    void replacesCharactersThatAreIllegalInFileNames() {
        assertThat(ApiVideoDownloader.safeFileName("a/b\\c:d*e?f\"g<h>i|j", 150)).isEqualTo("a_b_c_d_e_f_g_h_i_j");
    }

    @Test
    void trimsTrailingDotsAndSpaces() {
        assertThat(ApiVideoDownloader.safeFileName("標題... ", 150)).isEqualTo("標題");
    }

    @Test
    void fallsBackWhenTheNameIsUnusable() {
        assertThat(ApiVideoDownloader.safeFileName(null, 150)).isEqualTo("untitled");
        assertThat(ApiVideoDownloader.safeFileName("   ", 150)).isEqualTo("untitled");
        assertThat(ApiVideoDownloader.safeFileName("...", 150)).isEqualTo("untitled");
    }

    /** Linux 檔名上限是 255「位元組」；中文一字 3 位元組，長標題不截斷就會建檔失敗。 */
    @Test
    void truncatesLongTitlesByBytesRatherThanCharacters() {
        String name = ApiVideoDownloader.safeFileName("長".repeat(200), 150);

        assertThat(name.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(150);
        assertThat(name).isEqualTo("長".repeat(50));
    }

    /** 從 emoji（4 位元組、兩個 char）中間切開會留下壞掉的字元。 */
    @Test
    void neverSplitsAMultiByteCharacterWhenTruncating() {
        String name = ApiVideoDownloader.safeFileName("🌸".repeat(100), 150);

        assertThat(name.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(150);
        assertThat(name).isEqualTo("🌸".repeat(37));
    }

    @Test
    void keepsShortTitlesIntact() {
        assertThat(ApiVideoDownloader.safeFileName("花开🌸绫波MMD", 150)).isEqualTo("花开🌸绫波MMD");
    }

    private List<String> visibleAndHiddenFiles() throws IOException {
        try (Stream<Path> walk = Files.walk(tempDir)) {
            return walk.filter(Files::isRegularFile).map(p -> p.getFileName().toString()).toList();
        }
    }
}
