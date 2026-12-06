package com.clark.bilibili.guard;

/**
 * 風控偵測的三種結論，決定 Poller 下一步的行為。
 */
public enum ApiHealth {

    /** 回應正常，可正常取用資料。 */
    OK,

    /** 疑似被限流／觸發風控，應退避後重試。 */
    RATE_LIMITED,

    /** 需要人工介入（cookie 失效、權限不足、API 結構變動）。退避無用，要發告警。 */
    NEEDS_ATTENTION
}