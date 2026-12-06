package com.clark.bilibili.alert;

/**
 * 告警的送出管道。
 * <p>
 * 每個實作都<b>不得拋出例外</b>：通知管道自己壞掉（Telegram 掛了、網路不通）不該連帶
 * 影響服務本身 —— 那會變成「因為無法通報故障而故障」。失敗時自行記 log 即可。
 */
public interface Notifier {

    void send(Alert alert);

    /** 管道是否可用。未設定 token 之類的情況回傳 false，{@link AlertService} 會跳過它。 */
    default boolean isEnabled() {
        return true;
    }

    String name();
}