package com.clark.bilibili.download;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.clark.bilibili.config.MonitorProperties;

/**
 * 對真實影片跑一次完整下載，走的是正式的 {@link VideoDownloader}，
 * 因此命令組合、檔名規則、輸出目錄都與實際運作時相同。
 * <p>
 * 預設不執行（會真的下載檔案）。要跑的話指定 bvid：
 * <pre>
 * mvn test -Dtest=DownloadDiagnosticTest -DfailIfNoSpecifiedTests=false -Ddiagnostic.bvid=BV1xx411c7mD
 * </pre>
 * yt-dlp 不在 PATH 時可一併覆寫：{@code -Dmonitor.download.yt-dlp-path=<完整路徑>}。
 * <p>
 * 報告寫到 {@code target/download-diagnostics.txt}（UTF-8），理由與其他診斷測試相同 ——
 * Windows console 的 codepage 會把中文檔名變成亂碼。
 */
@SpringBootTest
@EnabledIfSystemProperty(named = "diagnostic.bvid", matches = "BV\\w+")
class DownloadDiagnosticTest {

    private static final Path REPORT = Path.of("target", "download-diagnostics.txt");

    @Autowired
    private VideoDownloader downloader;

    @Autowired
    private MonitorProperties properties;

    @Test
    void downloadsRealVideo() throws Exception {
        String bvid = System.getProperty("diagnostic.bvid");
        Path outputRoot = Path.of(properties.download().outputDir());

        DownloadTask task = DownloadTask.of(bvid, "診斷下載", "診斷", Instant.now());
        long startedAt = System.currentTimeMillis();
        DownloadResult result = downloader.download(task);
        long elapsedMs = System.currentTimeMillis() - startedAt;

        StringBuilder report = new StringBuilder()
                .append("bvid=").append(bvid).append('\n')
                .append("yt-dlp=").append(properties.download().ytDlpPath()).append('\n')
                .append("結果=").append(result.outcome()).append('\n')
                .append("耗時=").append(elapsedMs / 1000).append(" 秒\n")
                .append("輸出目錄=").append(outputRoot.toAbsolutePath()).append("\n\n");

        report.append("--- 產生的檔案 ---\n");
        for (Path file : filesUnder(outputRoot)) {
            report.append("  ").append(outputRoot.relativize(file))
                    .append("  ").append(sizeOf(file)).append('\n');
        }

        report.append("\n--- yt-dlp 輸出（末段）---\n").append(result.detail()).append('\n');

        Files.createDirectories(REPORT.getParent());
        Files.writeString(REPORT, report, StandardCharsets.UTF_8);

        assertThat(result.isSuccess())
                .as("下載應成功，詳見 %s", REPORT.toAbsolutePath())
                .isTrue();
    }

    private static List<Path> filesUnder(Path root) throws IOException {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile)
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();
        }
    }

    private static String sizeOf(Path file) throws IOException {
        long bytes = Files.size(file);
        return bytes >= 1024 * 1024 ? "%.1f MiB".formatted(bytes / 1024.0 / 1024.0) : "%d KiB".formatted(bytes / 1024);
    }
}