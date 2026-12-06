package com.clark.bilibili.ops;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 匯出運行紀錄，讓人不必開 SSH 通道或 {@code journalctl} 就能把 log 抓下來看。
 * <p>
 * log 檔位置直接讀 {@code logging.file.name}（見 application.yml 的 rolling policy 設定），
 * 不另外維護一份重複的路徑設定 —— 那容易兩邊改一邊、悄悄不一致。
 */
@Component
public class LogExportService {

    private static final Logger log = LoggerFactory.getLogger(LogExportService.class);

    private final Path directory;

    public record LogFile(String fileName, long sizeBytes, Instant modifiedAt) {
    }

    public LogExportService(@Value("${logging.file.name:./logs/bilibili-download.log}") String logFileName) {
        Path configured = Path.of(logFileName).toAbsolutePath().normalize();
        Path parent = configured.getParent();
        this.directory = parent != null ? parent : configured;
    }

    /** 目錄下所有 log 檔（含輪替後的舊檔），依檔名排序。 */
    public List<LogFile> list() {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        List<LogFile> result = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory)) {
            for (Path file : stream) {
                if (Files.isRegularFile(file)) {
                    result.add(new LogFile(file.getFileName().toString(), Files.size(file),
                            Files.getLastModifiedTime(file).toInstant()));
                }
            }
        } catch (IOException e) {
            log.warn("列出 log 檔失敗：{}", e.getMessage());
        }
        result.sort(Comparator.comparing(LogFile::fileName));
        return result;
    }

    public boolean hasAnyLogFile() {
        return !list().isEmpty();
    }

    /** 把目錄下所有 log 檔打包成一個 zip，直接串流到輸出，不在記憶體或磁碟留下暫存副本。 */
    public void exportZip(OutputStream out) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (LogFile entry : list()) {
                Path file = directory.resolve(entry.fileName());
                zip.putNextEntry(new ZipEntry(entry.fileName()));
                Files.copy(file, zip);
                zip.closeEntry();
            }
        }
    }
}
