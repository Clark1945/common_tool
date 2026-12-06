package com.twitterhub.service;

import com.twitterhub.entity.XCredential;
import com.twitterhub.repository.PhotoCollectionRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 抓取結果的彙整與「沉默失敗」偵測：
 * - 連續失敗 / 連續被限流達門檻 → 告警；任何一次抓取成功 → 解除並重置計數；
 * - 有啟用帳號、憑證正常，卻超過 stale-hours 沒有任何一次成功抓取 → 告警(抓取默默停了)；
 * - 開機時如果憑證已是「失效」狀態 → 立刻告警(重啟不會讓問題消失)。
 *
 * 注意：程式本身整個掛掉/整台機器關機時，它沒辦法寄信告訴你；那種情況需要外部監控(例如 healthchecks.io 的心跳)。
 */
@Component
public class AlertWatchdog {

    private final AlertService alertService;
    private final PhotoCollectionRepository collectionRepository;
    private final XCredentialService credentialService;

    private final Instant startedAt = Instant.now();
    private final AtomicReference<Instant> lastSuccessAt = new AtomicReference<>();
    private int consecutiveFailures = 0;
    private int consecutiveRateLimited = 0;

    @Value("${twitterhub.alert.failure-threshold:3}")
    private int failureThreshold;

    @Value("${twitterhub.alert.stale-hours:30}")
    private long staleHours;

    public AlertWatchdog(AlertService alertService, PhotoCollectionRepository collectionRepository,
                         XCredentialService credentialService) {
        this.alertService = alertService;
        this.collectionRepository = collectionRepository;
        this.credentialService = credentialService;
    }

    public synchronized void recordSuccess() {
        lastSuccessAt.set(Instant.now());
        consecutiveFailures = 0;
        consecutiveRateLimited = 0;
        alertService.resolve(AlertService.FETCH_FAILING, "抓取已恢復成功。");
        alertService.resolve(AlertService.RATE_LIMITED, "抓取已恢復成功，不再被限流。");
        alertService.resolve(AlertService.STALE, "抓取已恢復成功。");
    }

    public synchronized void recordFailure(String message) {
        consecutiveFailures++;
        if (consecutiveFailures >= failureThreshold) {
            alertService.raise(AlertService.FETCH_FAILING, "抓取連續失敗 " + consecutiveFailures + " 次",
                    "最近一次錯誤：" + message + "\n可能原因：被 X 限制、gallery-dl 壞了或未安裝、網路問題。");
        }
    }

    public synchronized void recordRateLimited(String message) {
        consecutiveRateLimited++;
        if (consecutiveRateLimited >= failureThreshold) {
            alertService.raise(AlertService.RATE_LIMITED, "疑似被 X 限流/限制(連續 " + consecutiveRateLimited + " 次)",
                    "最近一次訊息：" + message + "\n建議：暫停一段時間、拉長抓取間隔或減少啟用的帳號數。");
        }
    }

    /** 憑證被 X 拒絕(過期、登出、被作廢)。 */
    public void credentialInvalid(String reason) {
        alertService.raise(AlertService.CREDENTIAL_INVALID, "X 登入憑證(auth_token)已失效，抓取已全部暫停",
                "原因：" + reason + "\n處理：登入專用小號，複製新的 auth_token，到管理頁「X 登入憑證」重新貼上即可恢復。");
    }

    public void credentialRestored() {
        alertService.resolve(AlertService.CREDENTIAL_INVALID, "X 登入憑證已更新為有效。");
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        XCredential c = credentialService.get();
        if (c.getStatus() == XCredential.Status.INVALID) {
            credentialInvalid(c.getLastError() == null ? "憑證先前已被 X 拒絕" : c.getLastError());
        }
    }

    /** 每 30 分鐘檢查一次是否「默默停擺」。 */
    @Scheduled(fixedDelay = 30 * 60 * 1000L, initialDelay = 30 * 60 * 1000L)
    public void checkStale() {
        if (!credentialService.isUsable()) {
            return; // 憑證問題有自己的告警
        }
        if (collectionRepository.findByEnabledTrueOrderByIdAsc().isEmpty()) {
            return; // 沒有啟用的相簿
        }
        Instant baseline = lastSuccessAt.get() != null ? lastSuccessAt.get() : startedAt;
        if (Duration.between(baseline, Instant.now()).toHours() >= staleHours) {
            alertService.raise(AlertService.STALE, "超過 " + staleHours + " 小時沒有任何一次成功抓取",
                    "有啟用的相簿、憑證看起來正常，但最近一次成功抓取是 "
                            + (lastSuccessAt.get() == null ? "(自程式啟動以來從未成功)" : lastSuccessAt.get())
                            + "。請查看各相簿的同步狀態與錯誤訊息。");
        }
    }
}
