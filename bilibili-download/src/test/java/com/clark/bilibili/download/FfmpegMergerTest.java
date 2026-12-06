package com.clark.bilibili.download;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.clark.bilibili.config.MonitorProperties;
import com.clark.bilibili.download.FfmpegMerger.FfmpegUnavailableException;

class FfmpegMergerTest {

    @TempDir
    Path tempDir;

    private static FfmpegMerger mergerWith(String ffmpegPath) {
        MonitorProperties properties = new MonitorProperties(
                List.of(),
                new MonitorProperties.Api("https://api.bilibili.com", "ua", "ref", "", Duration.ofSeconds(10)),
                null, null,
                new MonitorProperties.Download("yt-dlp", ffmpegPath, "./downloads"),
                null, null);
        return new FfmpegMerger(properties);
    }

    @Test
    void blankPathMeansLookItUpOnPath() {
        assertThat(FfmpegMerger.resolve("")).isEqualTo("ffmpeg");
        assertThat(FfmpegMerger.resolve(null)).isEqualTo("ffmpeg");
        assertThat(FfmpegMerger.resolve("   ")).isEqualTo("ffmpeg");
    }

    /** yt-dlp 的 --ffmpeg-location 兩種都吃；備援的解讀必須一致，同一份設定才兩邊都能用。 */
    @Test
    void aDirectoryResolvesToTheExecutableInsideIt() {
        String resolved = FfmpegMerger.resolve(tempDir.toString());

        assertThat(Path.of(resolved).getParent()).isEqualTo(tempDir);
        assertThat(Path.of(resolved).getFileName().toString()).startsWith("ffmpeg");
    }

    @Test
    void anExecutablePathIsUsedAsIs() {
        Path exe = tempDir.resolve("my-ffmpeg");

        assertThat(FfmpegMerger.resolve(exe.toString())).isEqualTo(exe.toString());
    }

    @Test
    void buildsAStreamCopyCommand() {
        List<String> command = mergerWith("").command(Path.of("v.m4s"), Path.of("a.m4s"), Path.of("out.tmp"));

        assertThat(command).containsSubsequence("-i", "v.m4s", "-i", "a.m4s");
        // 不重新編碼：速度是檔案複製等級，畫質零損失
        assertThat(command).containsSubsequence("-c", "copy");
        assertThat(command).containsSubsequence("-movflags", "+faststart");
        // 輸出是暫存檔名，ffmpeg 無法從副檔名判斷格式
        assertThat(command).containsSubsequence("-f", "mp4", "out.tmp");
        assertThat(command.get(command.size() - 1)).isEqualTo("out.tmp");
    }

    @Test
    void buildsAnAudioOnlyMp3Command() {
        List<String> command = mergerWith("").mp3Command(Path.of("a.m4s"), Path.of("out.tmp"), "標題", "UP 主");

        assertThat(command).containsSubsequence("-i", "a.m4s");
        // 不處理任何影像；用 LAME 的 VBR 品質 2
        assertThat(command).contains("-vn").containsSubsequence("-c:a", "libmp3lame", "-q:a", "2");
        assertThat(command).containsSubsequence("-metadata", "title=標題", "-metadata", "artist=UP 主");
        assertThat(command).containsSubsequence("-f", "mp3", "out.tmp");
        assertThat(command.get(command.size() - 1)).isEqualTo("out.tmp");
    }

    /** 標題來自網路，不能讓它夾帶換行或控制字元進標籤；也不能被當成 ffmpeg 的選項。 */
    @Test
    void keepsTagValuesToASingleSafeArgument() {
        List<String> command = mergerWith("").mp3Command(
                Path.of("a.m4s"), Path.of("out.tmp"), "-i evil\nsecond line\u0007", null);

        assertThat(command).contains("title=-i evil second line", "artist=");
    }

    /** 找不到 ffmpeg 是環境問題，必須和一般合併失敗分開，呼叫端才能判成「重試無用」。 */
    @Test
    void reportsAMissingExecutableAsUnavailable() {
        FfmpegMerger merger = mergerWith(tempDir.resolve("definitely-not-ffmpeg").toString());

        assertThatThrownBy(() -> merger.merge(tempDir.resolve("v"), tempDir.resolve("a"), tempDir.resolve("o")))
                .isInstanceOf(FfmpegUnavailableException.class)
                .hasMessageContaining("definitely-not-ffmpeg");
    }

    /** 有裝 ffmpeg 的機器上，用它自己產生的小檔案做一次真正的合併；沒有就略過。 */
    @Test
    void mergesRealStreamsWhenFfmpegIsInstalled() throws Exception {
        assumeTrue(run("ffmpeg", "-version") == 0, "這台機器沒有 ffmpeg");
        Path video = tempDir.resolve("video.mp4");
        Path audio = tempDir.resolve("audio.m4a");
        Path output = tempDir.resolve("merged.tmp");
        assertThat(run("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i",
                "testsrc=duration=1:size=64x64:rate=10", "-c:v", "mpeg4", video.toString())).isZero();
        assertThat(run("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i",
                "sine=duration=1", "-c:a", "aac", audio.toString())).isZero();

        mergerWith("").merge(video, audio, output);

        assertThat(Files.size(output)).isGreaterThan(0);
        // 合併後要同時有影片與音訊兩條流
        assertThat(probeStreamCount(output)).isEqualTo(2);
    }

    /** 有 ffmpeg 且支援 LAME 的機器上，真的轉一次並讀回標籤與編碼；沒有就略過。 */
    @Test
    void convertsRealAudioToMp3WhenFfmpegSupportsIt() throws Exception {
        assumeTrue(run("ffmpeg", "-version") == 0, "這台機器沒有 ffmpeg");
        assumeTrue(encoders().contains("libmp3lame"), "這個 ffmpeg 沒有 libmp3lame");
        Path audio = tempDir.resolve("audio.m4a");
        Path output = tempDir.resolve("out.tmp");
        assertThat(run("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i",
                "sine=duration=1", "-c:a", "aac", audio.toString())).isZero();

        mergerWith("").toMp3(audio, output, "測試標題", "測試藝人");

        assertThat(Files.size(output)).isGreaterThan(0);
        String info = probe(output);
        assertThat(info).contains("Audio: mp3");
        assertThat(info).doesNotContain("Video:");
        assertThat(info).contains("測試標題").contains("測試藝人");
    }

    @Test
    void reportsMergeFailureWithFfmpegsMessage() throws Exception {
        assumeTrue(run("ffmpeg", "-version") == 0, "這台機器沒有 ffmpeg");

        assertThatThrownBy(() -> mergerWith("").merge(
                tempDir.resolve("missing-video"), tempDir.resolve("missing-audio"), tempDir.resolve("o")))
                .isInstanceOf(IOException.class)
                .isNotInstanceOf(FfmpegUnavailableException.class)
                .hasMessageContaining("ffmpeg 結束碼");
    }

    private static int run(String... command) {
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            process.getInputStream().readAllBytes();
            return process.waitFor(60, TimeUnit.SECONDS) ? process.exitValue() : -1;
        } catch (IOException | InterruptedException e) {
            return -1;
        }
    }

    private static String encoders() throws IOException, InterruptedException {
        Process process = new ProcessBuilder("ffmpeg", "-hide_banner", "-encoders").redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        process.waitFor(30, TimeUnit.SECONDS);
        return output;
    }

    private static String probe(Path file) throws IOException, InterruptedException {
        Process process = new ProcessBuilder("ffmpeg", "-hide_banner", "-i", file.toString())
                .redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        process.waitFor(30, TimeUnit.SECONDS);
        return output;
    }

    private static int probeStreamCount(Path file) throws IOException, InterruptedException {
        // ffmpeg -i 只列出輸入資訊後以非零結束，這裡只數它印出的 Stream 行
        Process process = new ProcessBuilder("ffmpeg", "-hide_banner", "-i", file.toString())
                .redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        process.waitFor(30, TimeUnit.SECONDS);
        return (int) output.lines().filter(line -> line.trim().startsWith("Stream #")).count();
    }
}
