package com.clark.bilibili.download;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.clark.bilibili.config.MonitorProperties;

/**
 * 瀏覽、下載、刪除已保存在本機的影片檔案。
 * <p>
 * 這裡是 {@code StatusService}「唯讀」原則刻意的例外 —— 影片備份下來後終究要有人
 * 整理與清理，逐一 SSH 上去手動操作檔案系統不是長久辦法。作為代價，唯一的寫入操作
 * （刪除）必須先把使用者傳入的相對路徑限制在 {@link #resolve} 之內，
 * 防止跳脫到 {@code output-dir} 以外的任意路徑。
 */
@Component
public class DownloadedFileService {

    private static final Logger log = LoggerFactory.getLogger(DownloadedFileService.class);

    private final Path root;

    public record FileEntry(String relativePath, String uploaderName, String fileName, long sizeBytes,
                            Instant modifiedAt) {
    }

    public DownloadedFileService(MonitorProperties properties) {
        MonitorProperties.Download config = properties.download();
        String outputDir = config != null && StringUtils.hasText(config.outputDir())
                ? config.outputDir() : "./downloads";
        this.root = Path.of(outputDir).toAbsolutePath().normalize();
    }

    /** 已下載的檔案，最近修改的在前。 */
    public List<FileEntry> list() {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile)
                    .filter(file -> !isHidden(root.relativize(file)))
                    .map(this::toEntry)
                    .filter(Objects::nonNull)
                    .sorted(Comparator.comparing(FileEntry::modifiedAt).reversed())
                    .toList();
        } catch (IOException e) {
            log.warn("列出已下載檔案失敗：{}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 路徑中任何一段以「.」開頭就視為內部暫存。API 備援下載會先把影音流放在
     * {@code .tmp-*} 目錄裡再合併，那些半成品不該出現在影片庫、也不該讓人下載或刪除。
     */
    private static boolean isHidden(Path relative) {
        for (Path segment : relative) {
            if (segment.toString().startsWith(".")) {
                return true;
            }
        }
        return false;
    }

    private FileEntry toEntry(Path file) {
        try {
            Path relative = root.relativize(file);
            String relativePath = relative.toString().replace(File.separatorChar, '/');
            String uploaderName = relative.getNameCount() > 1 ? relative.getName(0).toString() : "";
            return new FileEntry(relativePath, uploaderName, file.getFileName().toString(),
                    Files.size(file), Files.getLastModifiedTime(file).toInstant());
        } catch (IOException e) {
            log.debug("讀取檔案資訊失敗 {}：{}", file, e.getMessage());
            return null;
        }
    }

    /**
     * 把使用者傳入的相對路徑解析成實際檔案路徑，並確保結果仍在 {@link #root} 之內。
     * <p>
     * 這是刪除功能唯一的安全邊界：不擋住的話，{@code path=../../etc/passwd} 這類輸入
     * 就能刪到 output-dir 以外的任意檔案。
     */
    public Path resolve(String relativePath) {
        if (!StringUtils.hasText(relativePath)) {
            throw new IllegalArgumentException("路徑不可為空");
        }
        Path candidate = root.resolve(relativePath).normalize();
        if (!candidate.startsWith(root) || candidate.equals(root)) {
            throw new IllegalArgumentException("非法路徑：" + relativePath);
        }
        return candidate;
    }

    /** @return 是否成功刪除；檔案本來就不存在時回傳 false 而非拋例外 */
    public boolean delete(String relativePath) throws IOException {
        Path target = resolve(relativePath);
        if (!Files.isRegularFile(target)) {
            return false;
        }
        Files.delete(target);
        log.info("已刪除 {}", target);
        deleteIfEmptyParent(target.getParent());
        return true;
    }

    /** 刪掉某 UP 主僅存的最後一部影片後，順手清掉空目錄，避免 output-dir 底下堆一堆空資料夾。 */
    private void deleteIfEmptyParent(Path dir) {
        if (dir == null || dir.equals(root)) {
            return;
        }
        try (Stream<Path> children = Files.list(dir)) {
            if (children.findAny().isEmpty()) {
                Files.delete(dir);
            }
        } catch (IOException e) {
            log.debug("清理空目錄 {} 失敗：{}", dir, e.getMessage());
        }
    }
}
