package com.clark.bilibili.download;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.clark.bilibili.config.MonitorProperties;

/**
 * 以 yt-dlp 下載影片。
 * <p>
 * 用 {@link ProcessBuilder} 呼叫 CLI 而非任何 Java 版實作，理由是 B站的播放位址、
 * 簽名與分流格式變動頻繁，yt-dlp 有整個社群在跟；自己實作等於接下一份永無止境的維護。
 */
@Component
public class VideoDownloader {

    private static final Logger log = LoggerFactory.getLogger(VideoDownloader.class);

    private static final DateTimeFormatter FILE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneId.systemDefault());

    /**
     * 單次下載的上限。B站單片很少超過這個長度，卡更久多半是下載端出了問題，
     * 讓它無限期佔住 worker 只會讓後面的任務永遠排不到。
     */
    private static final Duration TIMEOUT = Duration.ofHours(2);

    /** 失敗時回報的輸出行數。全部帶上會讓 log 難讀，最後幾行通常就有原因。 */
    private static final int ERROR_TAIL_LINES = 12;

    /** Windows 檔名不允許的字元，另含控制字元。 */
    private static final String ILLEGAL_FILENAME_CHARS = "[\\\\/:*?\"<>|\\x00-\\x1F]";

    /**
     * yt-dlp 找不到 ffmpeg 時輸出的訊息片段。
     * <p>
     * 這種情況它會留下分離的影音檔並**仍然回傳 0** —— 只看結束碼會把它當成功，
     * 於是每部備份都缺一半而沒有人發現。靜默產出錯誤結果是最糟的失敗模式，
     * 因此這裡單獨認出它。
     */
    private static final String FFMPEG_MISSING_MARKER = "ffmpeg is not installed";

    private final String ytDlpPath;
    private final String ffmpegPath;
    private final Path outputRoot;

    public VideoDownloader(MonitorProperties properties) {
        MonitorProperties.Download config = properties.download();
        this.ytDlpPath = config != null && StringUtils.hasText(config.ytDlpPath()) ? config.ytDlpPath() : "yt-dlp";
        this.ffmpegPath = config != null ? config.ffmpegPath() : null;
        this.outputRoot = Path.of(config != null && StringUtils.hasText(config.outputDir())
                ? config.outputDir() : "./downloads");
    }

    public DownloadResult download(DownloadTask task) {
        Path targetDir = outputRoot.resolve(sanitize(task.uploaderName()));
        try {
            Files.createDirectories(targetDir);
        } catch (IOException e) {
            // 建不出目錄多半是路徑或權限問題，重試不會變好
            return DownloadResult.fatal("無法建立輸出目錄 " + targetDir + "：" + e.getMessage());
        }

        List<String> command = buildCommand(task, targetDir);
        log.info("開始下載 {} 《{}》 → {}", task.bvid(), task.title(), targetDir);
        log.debug("執行：{}", String.join(" ", command));

        try {
            return run(command, task);
        } catch (IOException e) {
            // 找不到執行檔會走到這裡，那是環境問題
            return DownloadResult.fatal("無法執行 " + ytDlpPath + "（是否已安裝並在 PATH 中？）：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return DownloadResult.retryable("下載被中斷");
        }
    }

    /**
     * 檔名前綴用我們自己的資料（投稿日期 + bvid），標題則交給 yt-dlp 的 {@code %(title)s}。
     * <p>
     * 這樣分工是有原因的：多 P 影片會被展開成多個檔案，若整個檔名都由我們決定，
     * 每一 P 都會寫到同一個路徑而互相覆蓋；用 yt-dlp 的標題變數則能自然帶出分 P 名稱。
     * 而前綴保留日期與 bvid，是為了歸檔時好找、也好與 {@code known-videos.json} 對照。
     */
    private List<String> buildCommand(DownloadTask task, Path targetDir) {
        String prefix = "%s_%s".formatted(FILE_DATE.format(task.publishedAt()), task.bvid());
        Path template = targetDir.resolve(prefix + "_%(title)s.%(ext)s");

        List<String> command = new ArrayList<>();
        command.add(ytDlpPath);
        if (StringUtils.hasText(ffmpegPath)) {
            // 合併影音必須靠 ffmpeg；它常與 yt-dlp 一起用套件管理器安裝卻不在 PATH 中
            command.add("--ffmpeg-location");
            command.add(ffmpegPath);
        }
        // 取最佳畫質的分離流並合併；取不到就退回單一檔案
        command.add("-f");
        command.add("bv*+ba/b");
        command.add("--merge-output-format");
        command.add("mp4");
        command.add("-o");
        command.add(template.toString());
        // 進度條在非互動輸出裡只會刷出大量無用的行
        command.add("--no-progress");
        // 已存在就跳過，重跑不會重複下載
        command.add("--no-overwrites");
        command.add(task.videoUrl());
        return command;
    }

    private DownloadResult run(List<String> command, DownloadTask task) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(command);
        // 合併 stderr：yt-dlp 的錯誤訊息在那裡，分開讀還要多一條執行緒
        builder.redirectErrorStream(true);
        Process process = builder.start();

        Deque<String> tail = new ArrayDeque<>(ERROR_TAIL_LINES);
        boolean mergeSkipped = false;
        // 必須持續讀取，否則管線緩衝區滿了會讓子行程卡死
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                log.debug("[yt-dlp] {}", line);
                if (line.contains(FFMPEG_MISSING_MARKER)) {
                    mergeSkipped = true;
                }
                if (tail.size() == ERROR_TAIL_LINES) {
                    tail.removeFirst();
                }
                tail.addLast(line);
            }
        } catch (UncheckedIOException e) {
            log.debug("讀取 yt-dlp 輸出時中斷：{}", e.getMessage());
        }

        if (!process.waitFor(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
            process.destroyForcibly();
            return DownloadResult.retryable("下載超過 " + TIMEOUT.toHours() + " 小時仍未完成，已中止");
        }

        int exitCode = process.exitValue();
        String output = String.join("\n", tail);

        // 結束碼 0 不等於拿到了要的東西：缺 ffmpeg 時 yt-dlp 照樣回 0，
        // 只是留下分離的影音檔。這是環境問題，重試無用
        if (mergeSkipped) {
            return DownloadResult.fatal(
                    "yt-dlp 找不到 ffmpeg，影音未合併（只留下分離的檔案）。"
                            + "請安裝 ffmpeg 或設定 monitor.download.ffmpeg-path：\n" + output);
        }
        if (exitCode == 0) {
            log.info("下載完成 {} 《{}》", task.bvid(), task.title());
            return DownloadResult.success(output);
        }
        return DownloadResult.retryable("yt-dlp 結束碼 " + exitCode + "：\n" + output);
    }

    /** 目錄名用得到；檔名的清理交給 yt-dlp，它在 Windows 上會自行處理。 */
    static String sanitize(String name) {
        if (!StringUtils.hasText(name)) {
            return "unknown";
        }
        String cleaned = name.replaceAll(ILLEGAL_FILENAME_CHARS, "_").trim();
        // Windows 不允許結尾是點或空白
        while (cleaned.endsWith(".")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        return cleaned.isBlank() ? "unknown" : cleaned;
    }
}
