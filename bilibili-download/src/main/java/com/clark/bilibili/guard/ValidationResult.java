package com.clark.bilibili.guard;

/**
 * 風控偵測結果。reason 只作為 log／告警用途，不參與流程判斷。
 */
public record ValidationResult(ApiHealth health, String reason) {

    public static ValidationResult ok() {
        return new ValidationResult(ApiHealth.OK, "正常");
    }

    public static ValidationResult rateLimited(String reason) {
        return new ValidationResult(ApiHealth.RATE_LIMITED, reason);
    }

    public static ValidationResult needsAttention(String reason) {
        return new ValidationResult(ApiHealth.NEEDS_ATTENTION, reason);
    }

    public boolean isOk() {
        return health == ApiHealth.OK;
    }
}