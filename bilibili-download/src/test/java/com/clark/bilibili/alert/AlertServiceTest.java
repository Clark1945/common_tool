package com.clark.bilibili.alert;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.clark.bilibili.config.MonitorProperties;

class AlertServiceTest {

    /** 記下收到什麼的假管道，比 mock 更好讀，也順便驗證了 Notifier 介面的用法。 */
    private static class RecordingNotifier implements Notifier {
        final List<Alert> received = new ArrayList<>();
        private final boolean enabled;

        RecordingNotifier(boolean enabled) {
            this.enabled = enabled;
        }

        @Override
        public void send(Alert alert) {
            received.add(alert);
        }

        @Override
        public boolean isEnabled() {
            return enabled;
        }

        @Override
        public String name() {
            return "recording";
        }
    }

    private static MonitorProperties propertiesWith(Duration throttle) {
        return new MonitorProperties(
                List.of(),
                new MonitorProperties.Api("https://api.bilibili.com", "ua", "ref", "", Duration.ofSeconds(10)),
                new MonitorProperties.Poll(Duration.ofSeconds(45), Duration.ofSeconds(15)),
                new MonitorProperties.Backoff(Duration.ofMinutes(1), 2, Duration.ofMinutes(30), 5),
                new MonitorProperties.Download("yt-dlp", "", "./downloads"),
                new MonitorProperties.State("./data/known-videos.json", "./data/buvid.json"),
                new MonitorProperties.Alert(throttle, null));
    }

    @Test
    void deliversAlertToEnabledNotifiers() {
        RecordingNotifier notifier = new RecordingNotifier(true);
        AlertService service = new AlertService(List.of(notifier), propertiesWith(Duration.ofMinutes(30)));

        service.raise(Alert.critical("k", "出事了", "細節"));

        assertThat(notifier.received).hasSize(1);
        assertThat(notifier.received.get(0).title()).isEqualTo("出事了");
    }

    @Test
    void skipsDisabledNotifiers() {
        RecordingNotifier disabled = new RecordingNotifier(false);
        AlertService service = new AlertService(List.of(disabled), propertiesWith(Duration.ofMinutes(30)));

        service.raise(Alert.critical("k", "出事了", null));

        assertThat(disabled.received).isEmpty();
    }

    /**
     * 節流是這個類別存在的主要理由：風控與下載失敗會持續好幾輪，
     * 每輪一則會讓同一件事洗版，接著人就開始無視所有通知。
     */
    @Test
    void throttlesRepeatedAlertsWithTheSameKey() {
        RecordingNotifier notifier = new RecordingNotifier(true);
        AlertService service = new AlertService(List.of(notifier), propertiesWith(Duration.ofMinutes(30)));

        service.raise(Alert.critical("same", "第一次", null));
        service.raise(Alert.critical("same", "第二次", null));
        service.raise(Alert.critical("same", "第三次", null));

        assertThat(notifier.received).hasSize(1);
        assertThat(notifier.received.get(0).title()).isEqualTo("第一次");
    }

    @Test
    void keysAreThrottledIndependently() {
        RecordingNotifier notifier = new RecordingNotifier(true);
        AlertService service = new AlertService(List.of(notifier), propertiesWith(Duration.ofMinutes(30)));

        service.raise(Alert.critical("a", "問題 A", null));
        service.raise(Alert.critical("b", "問題 B", null));

        assertThat(notifier.received).hasSize(2);
    }

    @Test
    void sendsAgainOnceThrottleWindowHasPassed() {
        RecordingNotifier notifier = new RecordingNotifier(true);
        // 零節流等同於不節流，用來確認窗口過後確實會再送
        AlertService service = new AlertService(List.of(notifier), propertiesWith(Duration.ZERO));

        service.raise(Alert.critical("same", "第一次", null));
        service.raise(Alert.critical("same", "第二次", null));

        assertThat(notifier.received).hasSize(2);
    }

    /** 恢復通知被節流擋掉的話，人會停在「還在故障」的印象裡。 */
    @Test
    void neverThrottlesRecoveryAlerts() {
        RecordingNotifier notifier = new RecordingNotifier(true);
        AlertService service = new AlertService(List.of(notifier), propertiesWith(Duration.ofMinutes(30)));

        service.raise(Alert.critical("k", "壞了", null));
        service.raise(Alert.recovery("k", "好了", null));
        service.raise(Alert.recovery("k", "又好了", null));

        assertThat(notifier.received).extracting(Alert::title).containsExactly("壞了", "好了", "又好了");
    }

    /**
     * 恢復後同一個問題復發，必須能立即再報 —— 否則第二次故障會被第一次的節流紀錄悶住。
     */
    @Test
    void allowsImmediateReAlertAfterRecovery() {
        RecordingNotifier notifier = new RecordingNotifier(true);
        AlertService service = new AlertService(List.of(notifier), propertiesWith(Duration.ofMinutes(30)));

        service.raise(Alert.critical("k", "第一次壞", null));
        service.raise(Alert.recovery("k", "好了", null));
        service.raise(Alert.critical("k", "又壞了", null));

        assertThat(notifier.received).extracting(Alert::title)
                .containsExactly("第一次壞", "好了", "又壞了");
    }

    /**
     * 通知管道自己壞掉不該連帶影響服務，也不該讓其他管道收不到 ——
     * 那會變成「因為無法通報故障而故障」。
     */
    @Test
    void oneFailingNotifierDoesNotBlockTheOthers() {
        Notifier broken = new Notifier() {
            @Override
            public void send(Alert alert) {
                throw new IllegalStateException("管道掛了");
            }

            @Override
            public String name() {
                return "broken";
            }
        };
        RecordingNotifier working = new RecordingNotifier(true);
        AlertService service = new AlertService(List.of(broken, working), propertiesWith(Duration.ofMinutes(30)));

        service.raise(Alert.critical("k", "出事了", null));

        assertThat(working.received).hasSize(1);
    }

    @Test
    void worksWithNoNotifiersAtAll() {
        AlertService service = new AlertService(List.of(), propertiesWith(Duration.ofMinutes(30)));

        // 不該拋例外
        service.raise(Alert.warning("k", "沒人聽得到", null));
    }
}
