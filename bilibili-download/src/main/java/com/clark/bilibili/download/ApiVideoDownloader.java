package com.clark.bilibili.download;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.clark.bilibili.config.MonitorProperties;
import com.clark.bilibili.download.FfmpegMerger.FfmpegUnavailableException;
import com.clark.bilibili.download.PlayInfo.Page;
import com.clark.bilibili.download.PlayInfo.Streams;
import com.clark.bilibili.download.PlayInfo.VideoInfo;

/**
 * 不經過 yt-dlp、直接走 B站 API 下載影片，作為 yt-dlp 失效時的備援。
 * <p>
 * 流程：取影片資訊（cid、分P）→ 取播放位址 → 下載最佳影片流與音訊流 → ffmpeg 合併 → 放到歸檔位置。
 * 輸出的路徑與檔名規則和 {@link VideoDownloader} 完全一致，儀表板的影片庫與歸檔習慣不會因為
 * 走了哪條路而有差別。
 */
@Component
public class ApiVideoDownloader {

    private static final Logger log = LoggerFactory.getLogger(ApiVideoDownloader.class);

    private static final DateTimeFormatter FILE_DATE =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneId.systemDefault());

    /** Windows 檔名不允許的字元，另含控制字元；Linux 的斜線也在內。 */
    private static final String ILLEGAL_FILENAME_CHARS = "[\\\\/:*?\"<>|\\x00-\\x1F]";

    /**
     * 標題部分的位元組上限。多數 Linux 檔案系統的單一檔名上限是 255 位元組（不是字元），
     * 而中文一字 3 位元組、emoji 4 位元組，影片標題又常常很長，不截斷的話建檔會直接失敗。
     * 前綴（日期 + bvid）約 25 位元組、副檔名 4 位元組，留給標題與分P 名稱 190 位元組綽綽有餘。
     */
    private static final int TITLE_MAX_BYTES = 150;
    private static final int PART_MAX_BYTES = 40;

    private final Path outputRoot;
    private final BilibiliPlayApi api;
    private final StreamDownloader streams;
    private final FfmpegMerger merger;

    public ApiVideoDownloader(MonitorProperties properties, BilibiliPlayApi api, StreamDownloader streams,
                              FfmpegMerger merger) {
        MonitorProperties.Download config = properties.download();
        this.outputRoot = Path.of(config != null && StringUtils.hasText(config.outputDir())
                ? config.outputDir() : "./downloads");
        this.api = api;
        this.streams = streams;
        this.merger = merger;
    }

    public DownloadResult download(DownloadTask task) {
        Path targetDir = outputRoot.resolve(VideoDownloader.sanitize(task.uploaderName()));
        try {
            Files.createDirectories(targetDir);
        } catch (IOException e) {
            return DownloadResult.fatal("無法建立輸出目錄 " + targetDir + "：" + e.getMessage());
        }

        log.info("開始以 API 備援下載 {} 《{}》 → {}", task.bvid(), task.title(), targetDir);
        try {
            VideoInfo info = api.fetchVideoInfo(task.bvid());
            List<String> summaries = new ArrayList<>();
            for (Page page : info.pages()) {
                summaries.add(downloadPage(task, info, page, targetDir));
            }
            log.info("API 備援下載完成 {} 《{}》", task.bvid(), task.title());
            return DownloadResult.success(String.join("；", summaries));
        } catch (FfmpegUnavailableException e) {
            // 環境問題，重試無用
            return DownloadResult.fatal(e.getMessage());
        } catch (IOException e) {
            return DownloadResult.retryable(e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return DownloadResult.retryable("下載被中斷");
        }
    }

    private String downloadPage(DownloadTask task, VideoInfo info, Page page, Path targetDir)
            throws IOException, InterruptedException {
        Path output = targetDir.resolve(fileName(task, info, page));
        if (Files.exists(output)) {
            // 與 yt-dlp 的 --no-overwrites 一致：已存在就跳過，重跑不會重複下載
            return "已存在：" + output.getFileName();
        }

        Streams available = api.fetchStreams(task.bvid(), page.cid());
        PlayInfo.Stream audio = available.bestAudio();

        // 暫存目錄以「.」開頭：影片庫會略過這類檔案，下載到一半的半成品不會被當成成品列出來
        Path work = targetDir.resolve(".tmp-" + task.bvid() + "-" + page.cid());
        try {
            Files.createDirectories(work);
            Path audioFile = work.resolve("audio.m4s");
            Path produced = work.resolve("output." + task.format().extension());

            if (task.format() == MediaFormat.MP3) {
                // 只要聲音：不下載影片流，省下絕大部分的流量與時間
                streams.download(audio.urls(), audioFile);
                String title = StringUtils.hasText(info.title()) ? info.title() : task.title();
                merger.toMp3(audioFile, produced, title, task.uploaderName());
                move(produced, output);
                return "%s（MP3）".formatted(output.getFileName());
            }

            PlayInfo.Stream video = available.bestVideo();
            Path videoFile = work.resolve("video.m4s");
            streams.download(video.urls(), videoFile);
            streams.download(audio.urls(), audioFile);
            merger.merge(videoFile, audioFile, produced);
            move(produced, output);
            return "%s（%dP %s）".formatted(output.getFileName(), video.height(), video.codecs());
        } finally {
            deleteQuietly(work);
        }
    }

    /**
     * 規則與 yt-dlp 路徑相同：{@code {投稿日}_{bvid}_{標題}.mp4}。多P 影片每一P 要有各自的檔名，
     * 否則後面的會被前面的跳過或覆蓋。
     */
    static String fileName(DownloadTask task, VideoInfo info, Page page) {
        String prefix = "%s_%s".formatted(FILE_DATE.format(task.publishedAt()), task.bvid());
        String title = safeFileName(StringUtils.hasText(info.title()) ? info.title() : task.title(), TITLE_MAX_BYTES);
        String extension = task.format().extension();
        if (info.pages().size() <= 1) {
            return "%s_%s.%s".formatted(prefix, title, extension);
        }
        String part = StringUtils.hasText(page.part()) ? " " + safeFileName(page.part(), PART_MAX_BYTES) : "";
        return "%s_%s_P%d%s.%s".formatted(prefix, title, page.page(), part, extension);
    }

    static String safeFileName(String name, int maxBytes) {
        String cleaned = trimTrailing(name == null ? "" : name.replaceAll(ILLEGAL_FILENAME_CHARS, "_").strip());
        cleaned = trimTrailing(truncateUtf8(cleaned, maxBytes));
        return cleaned.isBlank() ? "untitled" : cleaned;
    }

    /** Windows 不允許檔名以點或空白結尾。 */
    private static String trimTrailing(String value) {
        String result = value;
        while (result.endsWith(".") || result.endsWith(" ")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    /** 依 UTF-8 位元組數截斷，且不會從一個字元（含 emoji 的代理對）中間切開。 */
    static String truncateUtf8(String value, int maxBytes) {
        if (value.getBytes(StandardCharsets.UTF_8).length <= maxBytes) {
            return value;
        }
        StringBuilder result = new StringBuilder();
        int bytes = 0;
        for (int i = 0; i < value.length(); ) {
            int codePoint = value.codePointAt(i);
            int size = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8).length;
            if (bytes + size > maxBytes) {
                break;
            }
            result.appendCodePoint(codePoint);
            bytes += size;
            i += Character.charCount(codePoint);
        }
        return result.toString();
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to);
        }
    }

    private static void deleteQuietly(Path directory) {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(directory)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    log.debug("清理暫存檔 {} 失敗：{}", path, e.getMessage());
                }
            });
        } catch (IOException e) {
            log.debug("清理暫存目錄 {} 失敗：{}", directory, e.getMessage());
        }
    }
}
