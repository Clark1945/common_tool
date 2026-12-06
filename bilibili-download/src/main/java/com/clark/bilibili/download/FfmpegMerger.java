package com.clark.bilibili.download;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.clark.bilibili.config.MonitorProperties;

/**
 * 用 ffmpeg 把分離的影片流與音訊流合併成一個 mp4。
 * <p>
 * 只做串流複製（{@code -c copy}），不重新編碼：速度是檔案複製等級，而且畫質零損失。
 */
@Component
public class FfmpegMerger {

    /** 找不到或無法執行 ffmpeg。這是環境問題，重試沒有用，呼叫端要分開處理。 */
    public static class FfmpegUnavailableException extends IOException {
        public FfmpegUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final Duration TIMEOUT = Duration.ofMinutes(30);
    private static final int ERROR_TAIL_LINES = 8;

    private final String ffmpeg;

    public FfmpegMerger(MonitorProperties properties) {
        MonitorProperties.Download config = properties.download();
        this.ffmpeg = resolve(config == null ? null : config.ffmpegPath());
    }

    /**
     * {@code monitor.download.ffmpeg-path} 可以填執行檔，也可以填它所在的目錄（yt-dlp 兩種都吃，
     * 這裡要與它的行為一致，否則同一份設定 yt-dlp 能用、備援卻找不到）。留空就從 PATH 找。
     */
    static String resolve(String configured) {
        if (!StringUtils.hasText(configured)) {
            return "ffmpeg";
        }
        Path path = Path.of(configured.trim());
        if (Files.isDirectory(path)) {
            boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
            return path.resolve(windows ? "ffmpeg.exe" : "ffmpeg").toString();
        }
        return path.toString();
    }

    List<String> command(Path video, Path audio, Path output) {
        List<String> command = new ArrayList<>();
        command.add(ffmpeg);
        command.add("-y");
        command.add("-loglevel");
        command.add("error");
        command.add("-i");
        command.add(video.toString());
        command.add("-i");
        command.add(audio.toString());
        command.add("-c");
        command.add("copy");
        // 讓 moov 在檔頭，瀏覽器才能邊下載邊播、拖動進度
        command.add("-movflags");
        command.add("+faststart");
        // 輸出檔通常是暫存名稱，ffmpeg 無法從副檔名判斷格式
        command.add("-f");
        command.add("mp4");
        command.add(output.toString());
        return command;
    }

    /**
     * 只有音訊流、轉成 MP3 的命令。
     * <p>
     * {@code -vn} 確保不處理任何影像；{@code -q:a 2} 是 LAME 的 VBR 品質 2（約 170–210 kbps），
     * 對 B站最高約 200 kbps 的 AAC 音訊來說已經不會是瓶頸。標題與藝人寫成 ID3 標籤，
     * 播放器才顯示得出歌名，而不是一串檔名。
     */
    List<String> mp3Command(Path audio, Path output, String title, String artist) {
        List<String> command = new ArrayList<>();
        command.add(ffmpeg);
        command.add("-y");
        command.add("-loglevel");
        command.add("error");
        command.add("-i");
        command.add(audio.toString());
        command.add("-vn");
        command.add("-c:a");
        command.add("libmp3lame");
        command.add("-q:a");
        command.add("2");
        // 值是整個 key=value 的一個參數，不經過 shell，所以標題裡有空白、引號或開頭是「-」都不會被當成選項
        command.add("-metadata");
        command.add("title=" + tagValue(title));
        command.add("-metadata");
        command.add("artist=" + tagValue(artist));
        command.add("-f");
        command.add("mp3");
        command.add(output.toString());
        return command;
    }

    /** 標籤值不該含換行或控制字元。 */
    private static String tagValue(String value) {
        return value == null ? "" : value.replaceAll("[\\x00-\\x1F]", " ").strip();
    }

    public void toMp3(Path audio, Path output, String title, String artist) throws IOException, InterruptedException {
        run(mp3Command(audio, output, title, artist));
    }

    public void merge(Path video, Path audio, Path output) throws IOException, InterruptedException {
        run(command(video, audio, output));
    }

    private void run(List<String> command) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.redirectErrorStream(true);

        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            throw new FfmpegUnavailableException("無法執行 ffmpeg（%s）：%s".formatted(ffmpeg, e.getMessage()), e);
        }

        Deque<String> tail = new ArrayDeque<>(ERROR_TAIL_LINES);
        // 必須持續讀取，否則輸出把管線緩衝區塞滿會讓子行程卡死
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (tail.size() == ERROR_TAIL_LINES) {
                    tail.removeFirst();
                }
                tail.addLast(line);
            }
        } catch (UncheckedIOException ignored) {
            // 子行程被中止時讀取會中斷，結果由結束碼判斷
        }

        if (!process.waitFor(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
            process.destroyForcibly();
            throw new IOException("ffmpeg 合併超過 " + TIMEOUT.toMinutes() + " 分鐘，已中止");
        }
        if (process.exitValue() != 0) {
            throw new IOException("ffmpeg 結束碼 %d：%s".formatted(process.exitValue(), String.join(" / ", tail)));
        }
    }
}
