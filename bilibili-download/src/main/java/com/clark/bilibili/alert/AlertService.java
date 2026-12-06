package com.clark.bilibili.alert;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.clark.bilibili.config.MonitorProperties;

/**
 * 告警的入口：負責節流與分派。
 * <p>
 * <b>節流是這個類別存在的主要理由。</b> 風控與下載失敗都是會持續好幾輪的狀況，
 * 每輪發一則通知的結果是收件匣被同一件事洗版，然後人開始無視所有通知 ——
 * 那比沒有通知更糟，因為它讓真正的新問題也一起被忽略。
 */
@Service
public class AlertService {

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);

    private final List<Notifier> notifiers;
    private final Duration throttle;

    /** key → 上次送出時間。 */
    private final Map<String, Instant> lastSent = new ConcurrentHashMap<>();

    public AlertService(List<Notifier> notifiers, MonitorProperties properties) {
        this.notifiers = notifiers.stream().filter(Notifier::isEnabled).toList();
        MonitorProperties.Alert config = properties.alert();
        this.throttle = config != null && config.throttle() != null ? config.throttle() : Duration.ofMinutes(30);

        log.info("告警管道：{}（節流 {}）",
                this.notifiers.isEmpty() ? "無" : this.notifiers.stream().map(Notifier::name).toList(), throttle);
    }

    /** 目前啟用的管道名稱，給儀表板顯示「告警真的送得出去嗎」。 */
    public List<String> channelNames() {
        return notifiers.stream().map(Notifier::name).toList();
    }

    public void raise(Alert alert) {
        if (!shouldSend(alert)) {
            log.debug("告警 {} 在節流期間內，略過", alert.key());
            return;
        }
        for (Notifier notifier : notifiers) {
            try {
                notifier.send(alert);
            } catch (RuntimeException e) {
                // 通知管道壞掉不該連帶影響服務 —— 那會變成「因為無法通報故障而故障」
                log.warn("透過 {} 送出告警失敗：{}", notifier.name(), e.getMessage());
            }
        }
    }

    private boolean shouldSend(Alert alert) {
        Instant now = Instant.now();
        if (alert.severity() == Alert.Severity.RECOVERY) {
            // 恢復通知不節流，並且清掉該問題的紀錄，讓它下次復發時能立即再報
            lastSent.remove(alert.key());
            return true;
        }
        Instant previous = lastSent.get(alert.key());
        if (previous != null && Duration.between(previous, now).compareTo(throttle) < 0) {
            return false;
        }
        lastSent.put(alert.key(), now);
        return true;
    }
}