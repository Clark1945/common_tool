package com.clark.bilibili.alert;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.clark.bilibili.config.MonitorProperties;

class AlertHistoryNotifierTest {

    private final AlertHistoryNotifier notifier = new AlertHistoryNotifier();

    @Test
    void keepsMostRecentFirst() {
        notifier.send(Alert.warning("k1", "第一則", "細節"));
        notifier.send(Alert.critical("k2", "第二則", "細節"));

        assertThat(notifier.recent()).extracting(AlertHistoryNotifier.Entry::title)
                .containsExactly("第二則", "第一則");
    }

    @Test
    void discardsOldestBeyondTheCap() {
        for (int i = 0; i < 45; i++) {
            notifier.send(Alert.warning("k" + i, "第 " + i + " 則", null));
        }

        assertThat(notifier.recent()).hasSize(30);
        assertThat(notifier.recent().get(0).title()).isEqualTo("第 44 則");
    }

    /** 它不對外送東西、沒有需要設定的憑證，因此沒有停用的理由 —— 儀表板永遠有資料可看。 */
    @Test
    void isAlwaysEnabled() {
        assertThat(notifier.isEnabled()).isTrue();
    }

    /**
     * 做成 Notifier 的重點在這裡：它自動繼承 AlertService 的節流。
     * 儀表板顯示的是「實際送出的通知」，而那正是節流之後的結果。
     */
    @Test
    void inheritsThrottlingFromAlertService() {
        AlertService alertService = new AlertService(List.of(notifier), propertiesWithThrottle(Duration.ofMinutes(30)));

        alertService.raise(Alert.critical("same-key", "同一個問題", null));
        alertService.raise(Alert.critical("same-key", "同一個問題", null));
        alertService.raise(Alert.critical("same-key", "同一個問題", null));

        assertThat(notifier.recent()).hasSize(1);
    }

    /** 恢復通知不受節流限制，也會清掉紀錄，因此同一把 key 的下一次問題能立即再現。 */
    @Test
    void recordsRecoveryAndTheRelapseThatFollows() {
        AlertService alertService = new AlertService(List.of(notifier), propertiesWithThrottle(Duration.ofMinutes(30)));

        alertService.raise(Alert.critical("k", "壞了", null));
        alertService.raise(Alert.recovery("k", "好了", null));
        alertService.raise(Alert.critical("k", "又壞了", null));

        assertThat(notifier.recent()).extracting(AlertHistoryNotifier.Entry::title)
                .containsExactly("又壞了", "好了", "壞了");
    }

    private static MonitorProperties propertiesWithThrottle(Duration throttle) {
        return new MonitorProperties(List.of(), null, null, null, null, null,
                new MonitorProperties.Alert(throttle, null));
    }
}
