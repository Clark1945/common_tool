package com.clark.bilibili.dashboard;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 儀表板的資料來源。
 * <p>
 * 只有一個端點，回一份完整快照 —— 理由見 {@link SystemStatus}。頁面本身是
 * {@code static/index.html}，由 Spring Boot 的靜態資源處理直接供應，不需要模板引擎。
 */
@RestController
@RequestMapping("/api")
public class StatusController {

    private final StatusService statusService;

    public StatusController(StatusService statusService) {
        this.statusService = statusService;
    }

    @GetMapping(value = "/status", produces = MediaType.APPLICATION_JSON_VALUE)
    public SystemStatus status() {
        return statusService.current();
    }
}
