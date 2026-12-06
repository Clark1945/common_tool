package com.clark.bilibili.download;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * API 備援下載用到的資料型別。只裝「下載需要的最小資訊」，不照搬 B站回應的整個結構。
 */
public final class PlayInfo {

    private PlayInfo() {
    }

    /** @param part 分P 的名稱，單P 影片通常與標題相同或為空 */
    public record Page(long cid, int page, String part) {
    }

    /**
     * @param ownerMid    UP 主的 mid，沒有時為 null。手動下載用它對照追蹤名單，讓檔案歸到同一個資料夾
     * @param ownerName   B站上的 UP 主名稱
     * @param publishedAt 投稿時間，沒有時為 null。手動下載的檔名前綴用它
     */
    public record VideoInfo(String title, List<Page> pages, String ownerMid, String ownerName, Instant publishedAt) {

        public VideoInfo(String title, List<Page> pages) {
            this(title, pages, null, null, null);
        }
    }

    /**
     * 一條 DASH 影片或音訊流。
     *
     * @param id   畫質代碼（影片）或音質代碼（音訊），數字越大越好，80 = 1080P
     * @param urls 主網址在前、備用網址在後，下載時依序嘗試
     */
    public record Stream(int id, String codecs, int width, int height, long bandwidth, List<String> urls) {

        boolean isAvc() {
            return codecs != null && codecs.startsWith("avc");
        }

        boolean isHevc() {
            return codecs != null && (codecs.startsWith("hev") || codecs.startsWith("hvc"));
        }
    }

    /**
     * 同一部影片的所有可選影音流。
     */
    public record Streams(List<Stream> video, List<Stream> audio) {

        /**
         * HDR（125）與杜比視界（126）需要播放器端特別支援，選到了常常是一片色偏，
         * 因此除非沒有別的選擇，否則不選。這兩個畫質只有大會員才拿得到。
         */
        private static final Set<Integer> SPECIAL_RANGE_IDS = Set.of(125, 126);

        /**
         * 挑畫質最高的影片流；同畫質下偏好 H.264。
         * <p>
         * 偏好 H.264 是為了相容：合併成 mp4 後要能在各種裝置與瀏覽器直接播放，
         * HEVC 與 AV1 在不少環境需要額外解碼支援。同畫質下 H.264 的檔案較大，
         * 但這個服務要的是「保存下來之後打得開」，不是最省空間。
         */
        public Stream bestVideo() {
            List<Stream> candidates = video.stream()
                    .filter(s -> !SPECIAL_RANGE_IDS.contains(s.id()))
                    .toList();
            if (candidates.isEmpty()) {
                candidates = video;
            }
            return candidates.stream()
                    .max(Comparator.comparingInt(Stream::id)
                            .thenComparingInt(PlayInfo::codecPreference)
                            .thenComparingLong(Stream::bandwidth))
                    .orElseThrow(() -> new IllegalStateException("沒有可用的影片流"));
        }

        /** 挑位元率最高的音訊流。 */
        public Stream bestAudio() {
            return audio.stream()
                    .max(Comparator.comparingLong(Stream::bandwidth))
                    .orElseThrow(() -> new IllegalStateException("沒有可用的音訊流"));
        }
    }

    /** 越大越優先：H.264 > HEVC > 其他（AV1 等）。 */
    private static int codecPreference(Stream stream) {
        if (stream.isAvc()) {
            return 2;
        }
        return stream.isHevc() ? 1 : 0;
    }
}
