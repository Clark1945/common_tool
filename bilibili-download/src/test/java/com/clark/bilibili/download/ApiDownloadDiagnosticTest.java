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
 * 對真實影片跑一次完整的 API 備援下載，走的是正式的 {@link ApiVideoDownloader}。
 * 不經過 yt-dlp，因此即使 yt-dlp 對 B站失效也能驗證。
 * <p>
 * 預設不執行（會真的下載檔案、打 B站 API）。要跑的話指定 bvid：
 * <pre>
 * mvn test -Dtest=ApiDownloadDiagnosticTest -DfailIfNoSpecifiedTests=false -Ddiagnostic.apibvid=BV1xx411c7mD
 * </pre>
 * 需要 ffmpeg 在 PATH 中，或以 {@code -Dmonitor.download.ffmpeg-path=<路徑>} 指定。
 * 報告寫到 {@code target/api-download-diagnostics.txt}（UTF-8），理由與其他診斷測試相同。
 */
@SpringBootTest
@EnabledIfSystemProperty(named = "diagnostic.apibvid", matches = "BV\\w+")
class ApiDownloadDiagnosticTest {

    private static final Path REPORT = Path.of("target", "api-download-diagnostics.txt");

    @Autowired
    private ApiVideoDownloader downloader;

    @Autowired
    private MonitorProperties properties;

    @Test
    void downloadsRealVideoThroughTheApi() throws Exception {
        String bvid = System.getProperty("diagnostic.apibvid");
        Path outputRoot = Path.of(properties.download().outputDir());

        DownloadTask task = DownloadTask.of(bvid, "診斷下載", "API診斷", Instant.now());
        long startedAt = System.currentTimeMillis();
        DownloadResult result = downloader.download(task);
        long elapsedMs = System.currentTimeMillis() - startedAt;

        StringBuilder report = new StringBuilder()
                .append("bvid=").append(bvid).append('\n')
                .append("結果=").append(result.outcome()).append('\n')
                .append("耗時=").append(elapsedMs / 1000).append(" 秒\n")
                .append("輸出目錄=").append(outputRoot.toAbsolutePath()).append("\n\n")
                .append("--- 產生的檔案（含隱藏的暫存）---\n");
        for (Path file : filesUnder(outputRoot)) {
            report.append("  ").append(outputRoot.relativize(file)).append("  ").append(sizeOf(file)).append('\n');
        }
        report.append("\n--- 說明 ---\n").append(result.detail()).append('\n');

        Files.createDirectories(REPORT.getParent());
        Files.writeString(REPORT, report, StandardCharsets.UTF_8);

        assertThat(result.isSuccess()).as("下載應成功，詳見 %s", REPORT.toAbsolutePath()).isTrue();
    }

    private static List<Path> filesUnder(Path root) throws IOException {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile).sorted(Comparator.comparing(Path::toString)).toList();
        }
    }

    private static String sizeOf(Path file) throws IOException {
        long bytes = Files.size(file);
        return bytes >= 1024 * 1024 ? "%.1f MiB".formatted(bytes / 1024.0 / 1024.0) : "%d KiB".formatted(bytes / 1024);
    }
}
