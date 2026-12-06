package com.clark.bilibili.ops;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LogExportServiceTest {

    @TempDir
    Path tempDir;

    private LogExportService serviceFor(Path logFile) {
        return new LogExportService(logFile.toString());
    }

    @Test
    void listReturnsEmptyWhenLogDirectoryDoesNotExistYet() {
        LogExportService service = serviceFor(tempDir.resolve("does-not-exist").resolve("app.log"));

        assertThat(service.list()).isEmpty();
        assertThat(service.hasAnyLogFile()).isFalse();
    }

    @Test
    void listsAllFilesInLogDirectorySortedByName() throws Exception {
        Files.writeString(tempDir.resolve("bilibili-download.log"), "current log");
        Files.writeString(tempDir.resolve("bilibili-download.log.1"), "rolled over log");
        LogExportService service = serviceFor(tempDir.resolve("bilibili-download.log"));

        List<LogExportService.LogFile> files = service.list();

        assertThat(files).extracting(LogExportService.LogFile::fileName)
                .containsExactly("bilibili-download.log", "bilibili-download.log.1");
        assertThat(service.hasAnyLogFile()).isTrue();
    }

    @Test
    void exportZipContainsEveryLogFileWithItsFullContent() throws Exception {
        Files.writeString(tempDir.resolve("bilibili-download.log"), "line one\nline two");
        Files.writeString(tempDir.resolve("bilibili-download.log.1"), "older content");
        LogExportService service = serviceFor(tempDir.resolve("bilibili-download.log"));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        service.exportZip(out);

        Set<String> names = new java.util.HashSet<>();
        try (ZipInputStream zip = new ZipInputStream(new java.io.ByteArrayInputStream(out.toByteArray()))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                names.add(entry.getName());
                if (entry.getName().equals("bilibili-download.log")) {
                    assertThat(new String(zip.readAllBytes())).isEqualTo("line one\nline two");
                }
            }
        }
        assertThat(names).containsExactlyInAnyOrder("bilibili-download.log", "bilibili-download.log.1");
    }
}
