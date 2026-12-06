package com.clark.bilibili.download;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 手動下載單一影片。見 {@link ManualDownloadService}。
 * <p>
 * 失敗一律回 {@code {"message": "..."}}，文字是寫給使用者看的，頁面直接顯示。
 */
@RestController
@RequestMapping("/api/downloads")
public class ManualDownloadController {

    private static final Logger log = LoggerFactory.getLogger(ManualDownloadController.class);

    public record Request(String input, String format) {
    }

    public record Error(String message) {
    }

    private final ManualDownloadService service;

    public ManualDownloadController(ManualDownloadService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<?> submit(@RequestBody(required = false) Request request) {
        if (request == null) {
            return error(HttpStatus.BAD_REQUEST, "請貼上影片網址或 BV 號。");
        }
        MediaFormat format = MediaFormat.parse(request.format());
        if (format == null) {
            return error(HttpStatus.BAD_REQUEST, "請選擇輸出格式：MP4 或 MP3。");
        }
        try {
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(service.submit(request.input(), format));
        } catch (ManualDownloadService.InvalidInputException e) {
            return error(HttpStatus.BAD_REQUEST, e.getMessage());
        } catch (ManualDownloadService.QueueFullException e) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
        } catch (IOException e) {
            // 影片不存在、被風控或網路問題都走這裡，原因寫在訊息裡
            log.warn("手動下載查詢影片資訊失敗：{}", e.getMessage());
            return error(HttpStatus.BAD_GATEWAY, "查詢影片資訊失敗：" + e.getMessage());
        }
    }

    private static ResponseEntity<Error> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new Error(message));
    }
}
