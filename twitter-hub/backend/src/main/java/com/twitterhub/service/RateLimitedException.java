package com.twitterhub.service;

/** X 對登入型抓取限流時丟出，排程會記錄狀態並等下一輪再試，不立即重試。 */
public class RateLimitedException extends RuntimeException {
    public RateLimitedException(String message) {
        super(message);
    }
}
