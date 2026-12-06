package com.clark.bilibili.download;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.clark.bilibili.config.MonitorProperties;

class VideoDownloaderTest {

    @TempDir
    Path tempDir;

    private VideoDownloader downloaderWith(String ytDlpPath) {
        MonitorProperties properties = new MonitorProperties(
                List.of(),
                new MonitorProperties.Api("https://api.bilibili.com", "ua", "ref", "", Duration.ofSeconds(10)),
                new MonitorProperties.Poll(Duration.ofSeconds(45), Duration.ofSeconds(15)),
                new MonitorProperties.Backoff(Duration.ofMinutes(1), 2, Duration.ofMinutes(30), 5),
                new MonitorProperties.Download(ytDlpPath, "", tempDir.toString()),
                new MonitorProperties.State("./data/known-videos.json", "./data/buvid.json"),
                new MonitorProperties.Alert(Duration.ofMinutes(30), null));
        return new VideoDownloader(properties);
    }

    private static DownloadTask task(String uploaderName) {
        return DownloadTask.of("BV1", "標題", uploaderName, Instant.ofEpochSecond(1700000000L));
    }

    @Test
    void stripsCharactersWindowsForbidsInPaths() {
        assertThat(VideoDownloader.sanitize("a/b\\c:d*e?f\"g<h>i|j")).isEqualTo("a_b_c_d_e_f_g_h_i_j");
    }

    /** Windows 不允許目錄名以點結尾，建立時會直接失敗。 */
    @Test
    void trimsTrailingDots() {
        assertThat(VideoDownloader.sanitize("頻道名...")).isEqualTo("頻道名");
    }

    @Test
    void fallsBackWhenNameIsUnusable() {
        assertThat(VideoDownloader.sanitize(null)).isEqualTo("unknown");
        assertThat(VideoDownloader.sanitize("   ")).isEqualTo("unknown");
        assertThat(VideoDownloader.sanitize("...")).isEqualTo("unknown");
    }

    @Test
    void keepsOrdinaryNamesIntact() {
        assertThat(VideoDownloader.sanitize("半隻阿咬")).isEqualTo("半隻阿咬");
    }

    /**
     * yt-dlp 不存在是環境問題，重試幾次都一樣，只會刷滿 log 並佔住 worker。
     * 必須判成 FATAL 而非 RETRYABLE。
     */
    @Test
    void reportsMissingExecutableAsFatal() {
        DownloadResult result = downloaderWith("definitely-not-a-real-executable-xyz").download(task("UP 主"));

        assertThat(result.outcome()).isEqualTo(DownloadResult.Outcome.FATAL);
        assertThat(result.detail()).contains("definitely-not-a-real-executable-xyz");
    }

    @Test
    void createsUploaderDirectoryBeforeDownloading() {
        downloaderWith("definitely-not-a-real-executable-xyz").download(task("測試/頻道"));

        // 目錄名中的斜線必須被清掉，否則會意外建出巢狀目錄
        assertThat(Files.isDirectory(tempDir.resolve("測試_頻道"))).isTrue();
    }
}
