package com.clark.bilibili.ops;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * 手動匯出運行紀錄。見 {@link LogExportService}。
 */
@RestController
@RequestMapping("/api/logs")
public class LogController {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault());

    private final LogExportService logs;

    public LogController(LogExportService logs) {
        this.logs = logs;
    }

    @GetMapping
    public List<LogExportService.LogFile> list() {
        return logs.list();
    }

    @GetMapping("/export")
    public ResponseEntity<StreamingResponseBody> export() {
        if (!logs.hasAnyLogFile()) {
            return ResponseEntity.notFound().build();
        }
        String filename = "bilibili-download-logs-" + STAMP.format(Instant.now()) + ".zip";
        StreamingResponseBody body = logs::exportZip;
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(body);
    }
}
