package com.clark.bilibili.download;

import java.io.IOException;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 已下載檔案的清單與刪除。實際的串流／下載走 {@code MediaWebConfig} 註冊的靜態資源處理，
 * 這裡只管中繼資料與破壞性操作，理由見 {@link DownloadedFileService}。
 */
@RestController
@RequestMapping("/api/files")
public class FileController {

    private static final Logger log = LoggerFactory.getLogger(FileController.class);

    private final DownloadedFileService files;

    public FileController(DownloadedFileService files) {
        this.files = files;
    }

    @GetMapping
    public List<DownloadedFileService.FileEntry> list() {
        return files.list();
    }

    @DeleteMapping
    public ResponseEntity<Void> delete(@RequestParam String path) {
        try {
            return files.delete(path) ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        } catch (IOException e) {
            log.warn("刪除檔案 {} 失敗：{}", path, e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }
}
