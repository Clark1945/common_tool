package com.clark.bilibili.api;

/**
 * 取得 UP 主最新投稿的來源。
 * <p>
 * 有兩個實作走完全不同的路：{@link AppApiClient} 用 app 端的 appkey 簽名，
 * {@link BilibiliApiClient} 用 web 端的 WBI 簽名加整套瀏覽器擬真。抽成介面是為了讓
 * {@link FallbackVideoSource} 能在其中一條失效時換到另一條，而 Poller 不必知道這件事。
 */
public interface VideoSource {

    /**
     * 取得指定 UP 主最新一頁投稿，依投稿時間新到舊排序。
     * <p>
     * 實作**不得拋出例外**：任何失敗都要轉成帶 {@code RATE_LIMITED} 或 {@code NEEDS_ATTENTION}
     * 的結果，由呼叫端決定退避與否。排程鏈一旦讓例外逸出，那個 UP 主就再也不會被重排。
     */
    SpaceVideoFetch fetchLatestVideos(String mid);

    /** 用於 log 的來源名稱，例如「app 端」。 */
    String sourceName();
}
