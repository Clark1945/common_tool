package com.twitterhub.controller;

import com.twitterhub.service.AlertService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** 告警狀態與寄信測試。全部需要登入。 */
@RestController
@RequestMapping("/api/alerts")
public class AlertController {

    public record AlertStatus(boolean emailConfigured, String recipients, List<AlertService.ActiveAlert> alerts) {}

    private final AlertService alertService;

    public AlertController(AlertService alertService) {
        this.alertService = alertService;
    }

    @GetMapping
    public AlertStatus status() {
        return new AlertStatus(alertService.isEmailConfigured(), alertService.recipients(), alertService.activeAlerts());
    }

    /** 寄一封測試信到設定的收件人；失敗時回 400 並說明原因(例如帳密錯誤、連不上 SMTP)。 */
    @PostMapping("/test")
    public AlertStatus sendTest() {
        try {
            alertService.sendTest();
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "寄信失敗: " + e.getMessage());
        }
        return status();
    }
}
