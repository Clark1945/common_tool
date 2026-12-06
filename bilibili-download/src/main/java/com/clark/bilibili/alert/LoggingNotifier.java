package com.clark.bilibili.alert;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 永遠啟用的保底管道。
 * <p>
 * 就算外部通知全都沒設定或全都掛了，告警至少會留在 log 裡 —— 事後查問題時，
 * 「當時有沒有發出告警」本身就是需要能回答的事。
 */
@Component
@Order(0)
public class LoggingNotifier implements Notifier {

    private static final Logger log = LoggerFactory.getLogger(LoggingNotifier.class);

    @Override
    public void send(Alert alert) {
        String message = alert.detail() == null || alert.detail().isBlank()
                ? alert.title()
                : alert.title() + " —— " + alert.detail();
        switch (alert.severity()) {
            case CRITICAL -> log.error("[告警] {}", message);
            case WARNING -> log.warn("[告警] {}", message);
            case RECOVERY -> log.info("[恢復] {}", message);
        }
    }

    @Override
    public String name() {
        return "log";
    }
}
