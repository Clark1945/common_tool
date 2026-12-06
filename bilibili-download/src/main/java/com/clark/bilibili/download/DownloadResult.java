package com.clark.bilibili.download;

/**
 * 一次下載嘗試的結果。
 *
 * @param outcome 結果分類，決定要不要重試
 * @param detail  給人看的說明，失敗時帶上 yt-dlp 的最後幾行輸出
 */
public record DownloadResult(Outcome outcome, String detail) {

    /**
     * 分成三類而非成功／失敗兩類，因為<b>處置完全不同</b>：可重試的（網路、暫時性錯誤）
     * 該排回佇列，環境問題（yt-dlp 沒裝、磁碟寫不進去）重試幾次都一樣，只會刷滿 log。
     */
    public enum Outcome {
        SUCCESS,
        /** 暫時性失敗，值得重試。 */
        RETRYABLE,
        /** 環境或設定問題，重試無用，需要人介入。 */
        FATAL,
        /**
         * yt-dlp 已達重試上限，下一步改由 API 備援接手。只用於歷史紀錄的顯示，
         * 讓這一次失敗不會被標成「將重試」—— 它確實不會再用 yt-dlp 重試了。
         * 下載器本身不會回傳這個值。
         */
        FALLBACK
    }

    public static DownloadResult success(String detail) {
        return new DownloadResult(Outcome.SUCCESS, detail);
    }

    public static DownloadResult retryable(String detail) {
        return new DownloadResult(Outcome.RETRYABLE, detail);
    }

    public static DownloadResult fatal(String detail) {
        return new DownloadResult(Outcome.FATAL, detail);
    }

    public static DownloadResult fallback(String detail) {
        return new DownloadResult(Outcome.FALLBACK, detail);
    }

    public boolean isSuccess() {
        return outcome == Outcome.SUCCESS;
    }
}
