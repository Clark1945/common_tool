package com.clark.bilibili.download;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.clark.bilibili.config.MonitorProperties;

class DownloadedFileServiceTest {

    @TempDir
    Path tempDir;

    private DownloadedFileService serviceAt(Path root) {
        MonitorProperties properties = new MonitorProperties(
                List.of(),
                new MonitorProperties.Api("https://api.bilibili.com", "ua", "ref", "", Duration.ofSeconds(10)),
                new MonitorProperties.Poll(Duration.ofSeconds(45), Duration.ofSeconds(15)),
                new MonitorProperties.Backoff(Duration.ofMinutes(1), 2, Duration.ofMinutes(30), 5),
                new MonitorProperties.Download("yt-dlp", "", root.toString()),
                new MonitorProperties.State("./data/known-videos.json", "./data/buvid.json"),
                new MonitorProperties.Alert(Duration.ofMinutes(30), null));
        return new DownloadedFileService(properties);
    }

    private Path write(String relative) throws Exception {
        Path file = tempDir.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "fake video bytes");
        return file;
    }

    @Test
    void listReturnsEmptyWhenOutputDirDoesNotExistYet() {
        DownloadedFileService service = serviceAt(tempDir.resolve("does-not-exist"));

        assertThat(service.list()).isEmpty();
    }

    @Test
    void listsFilesWithUploaderNameDerivedFromTopLevelDirectory() throws Exception {
        write("測試頻道/20260101_BV1_標題.mp4");
        DownloadedFileService service = serviceAt(tempDir);

        List<DownloadedFileService.FileEntry> files = service.list();

        assertThat(files).hasSize(1);
        assertThat(files.get(0).uploaderName()).isEqualTo("測試頻道");
        assertThat(files.get(0).fileName()).isEqualTo("20260101_BV1_標題.mp4");
        assertThat(files.get(0).relativePath()).isEqualTo("測試頻道/20260101_BV1_標題.mp4");
        assertThat(files.get(0).sizeBytes()).isEqualTo("fake video bytes".getBytes().length);
    }

    /** API 備援下載把影音流放在 .tmp-* 目錄裡再合併，下載到一半的半成品不該出現在影片庫。 */
    @Test
    void hidesInternalTemporaryDirectories() throws Exception {
        write("UP/20260101_BV1_標題.mp4");
        write("UP/.tmp-BV1-123/video.m4s");
        write(".hidden-at-root/audio.m4s");
        DownloadedFileService service = serviceAt(tempDir);

        assertThat(service.list()).extracting(DownloadedFileService.FileEntry::fileName)
                .containsExactly("20260101_BV1_標題.mp4");
    }

    @Test
    void mostRecentlyModifiedFileComesFirst() throws Exception {
        Path older = write("UP/old.mp4");
        Path newer = write("UP/new.mp4");
        Files.setLastModifiedTime(older, java.nio.file.attribute.FileTime.fromMillis(1000));
        Files.setLastModifiedTime(newer, java.nio.file.attribute.FileTime.fromMillis(999999));
        DownloadedFileService service = serviceAt(tempDir);

        assertThat(service.list()).extracting(DownloadedFileService.FileEntry::fileName)
                .containsExactly("new.mp4", "old.mp4");
    }

    @Test
    void resolveRejectsPathEscapingRoot() throws Exception {
        write("UP/video.mp4");
        DownloadedFileService service = serviceAt(tempDir);

        assertThatThrownBy(() -> service.resolve("../outside.txt"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.resolve("UP/../../outside.txt"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void resolveRejectsBlankPath() {
        DownloadedFileService service = serviceAt(tempDir);

        assertThatThrownBy(() -> service.resolve("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.resolve(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deleteRemovesFileAndReportsSuccess() throws Exception {
        write("UP/video.mp4");
        DownloadedFileService service = serviceAt(tempDir);

        assertThat(service.delete("UP/video.mp4")).isTrue();
        assertThat(Files.exists(tempDir.resolve("UP/video.mp4"))).isFalse();
    }

    @Test
    void deleteReturnsFalseWhenFileDoesNotExist() throws Exception {
        DownloadedFileService service = serviceAt(tempDir);

        assertThat(service.delete("UP/missing.mp4")).isFalse();
    }

    @Test
    void deleteRejectsPathEscapingRootRatherThanDeletingIt() {
        DownloadedFileService service = serviceAt(tempDir);

        // resolve() 必須在碰到檔案系統前就擋下來，這裡驗證 delete() 真的先走那道檢查
        assertThatThrownBy(() -> service.delete("../../etc/passwd"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deleteCleansUpNowEmptyUploaderDirectory() throws Exception {
        write("UP/only-video.mp4");
        DownloadedFileService service = serviceAt(tempDir);

        service.delete("UP/only-video.mp4");

        assertThat(Files.exists(tempDir.resolve("UP"))).isFalse();
    }

    @Test
    void deleteKeepsUploaderDirectoryWhenOtherFilesRemain() throws Exception {
        write("UP/first.mp4");
        write("UP/second.mp4");
        DownloadedFileService service = serviceAt(tempDir);

        service.delete("UP/first.mp4");

        assertThat(Files.exists(tempDir.resolve("UP"))).isTrue();
        assertThat(Files.exists(tempDir.resolve("UP/second.mp4"))).isTrue();
    }
}
