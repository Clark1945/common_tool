package com.clark.bilibili.ops;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.clark.bilibili.poller.PollingScheduler;

/**
 * 手動增減追蹤中的 UP 主，讓「換一個要備份的實況主」不必改 application.yml、重新編譯、重啟服務。
 * <p>
 * 與 {@code StatusController} 的唯讀性質不同 —— 這裡刻意允許寫入，實際的名單管理
 * 交給 {@link PollingScheduler}（執行期狀態）與其底下的 {@code UploaderStore}（落盤）。
 */
@RestController
@RequestMapping("/api/uploaders")
public class UploaderController {

    private final PollingScheduler scheduler;

    public UploaderController(PollingScheduler scheduler) {
        this.scheduler = scheduler;
    }

    public record AddRequest(String mid, String name) {
    }

    @PostMapping
    public ResponseEntity<Void> add(@RequestBody(required = false) AddRequest request) {
        if (request == null || !isValidMid(request.mid())) {
            return ResponseEntity.badRequest().build();
        }
        String mid = request.mid().trim();
        String name = StringUtils.hasText(request.name()) ? request.name().trim() : mid;
        boolean added = scheduler.addUploader(mid, name);
        return added ? ResponseEntity.status(HttpStatus.CREATED).build() : ResponseEntity.status(HttpStatus.CONFLICT).build();
    }

    @DeleteMapping("/{mid}")
    public ResponseEntity<Void> remove(@PathVariable String mid) {
        return scheduler.removeUploader(mid) ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }

    /** mid 是 B站空間網址 space.bilibili.com/{@code <mid>} 的那串數字，不接受其他格式。 */
    private static boolean isValidMid(String mid) {
        return StringUtils.hasText(mid) && mid.trim().chars().allMatch(Character::isDigit);
    }
}
