package com.clark.bilibili.download;

import java.io.IOException;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.clark.bilibili.config.MonitorProperties;
import com.clark.bilibili.download.PlayInfo.VideoInfo;
import com.clark.bilibili.state.UploaderStore;

/**
 * 手動下載單一影片：使用者在儀表板貼上網址或 BV 號，選 MP4 或 MP3。
 * <p>
 * 先同步查一次影片資訊再入列，而不是收了就丟進佇列：這樣 BV 號打錯、影片被刪、無權限觀看
 * 這類問題，使用者當下就看得到原因，不必等到佇列處理完才在歷史紀錄裡發現失敗。
 */
@Service
public class ManualDownloadService {

    /** 使用者輸入有問題（不是影片網址、格式不支援），對應 HTTP 400。 */
    public static class InvalidInputException extends RuntimeException {
        public InvalidInputException(String message) {
            super(message);
        }
    }

    /** 佇列已滿，對應 HTTP 503。 */
    public static class QueueFullException extends RuntimeException {
        public QueueFullException(String message) {
            super(message);
        }
    }

    public record Accepted(String bvid, String title, String uploaderName, MediaFormat format) {
    }

    /** BV 號固定是「BV」加 10 個英數字。網址裡不論在路徑還是查詢參數都抓得到。 */
    private static final Pattern BVID = Pattern.compile("BV[0-9A-Za-z]{10}");

    /** 輸入長度上限。正常的網址與 BV 號遠短於此，擋掉整頁文字被誤貼進來的情況。 */
    private static final int MAX_INPUT_LENGTH = 2000;

    private final BilibiliPlayApi api;
    private final DownloadQueue queue;
    private final UploaderStore uploaderStore;

    public ManualDownloadService(BilibiliPlayApi api, DownloadQueue queue, UploaderStore uploaderStore) {
        this.api = api;
        this.queue = queue;
        this.uploaderStore = uploaderStore;
    }

    /**
     * @throws InvalidInputException 輸入不是可辨識的影片網址或 BV 號
     * @throws IOException           查詢影片資訊失敗（影片不存在、網路問題、被風控…），訊息可直接給使用者看
     * @throws QueueFullException    下載佇列已滿
     */
    public Accepted submit(String input, MediaFormat format) throws IOException {
        if (format == null) {
            throw new InvalidInputException("請選擇輸出格式：MP4 或 MP3。");
        }
        String bvid = extractBvid(input);
        if (bvid == null) {
            throw new InvalidInputException(
                    "看不出這是哪一部影片。請貼上 bilibili.com/video/ 開頭的網址，或直接貼 BV 號（例如 BV1xx411c7mD）。"
                            + "b23.tv 短網址請先在瀏覽器開啟，再複製網址列。");
        }

        VideoInfo info = api.fetchVideoInfo(bvid);
        String uploaderName = resolveUploaderName(info);
        Instant publishedAt = info.publishedAt() != null ? info.publishedAt() : Instant.now();

        DownloadTask task = DownloadTask.manual(bvid, info.title(), uploaderName, publishedAt, format);
        if (!queue.submit(task)) {
            throw new QueueFullException("下載佇列已滿，請等目前的下載處理完再試。");
        }
        return new Accepted(bvid, info.title(), uploaderName, format);
    }

    /** 從任意文字裡抓出第一個 BV 號，找不到回傳 null。 */
    static String extractBvid(String input) {
        if (input == null || input.length() > MAX_INPUT_LENGTH) {
            return null;
        }
        Matcher matcher = BVID.matcher(input);
        return matcher.find() ? matcher.group() : null;
    }

    /**
     * 歸檔資料夾要和自動下載一致：這位 UP 主若在追蹤名單裡，就用名單上的名稱，
     * 否則同一位 UP 主的影片會因為「名單上的暱稱」與「B站上的名稱」不同而散在兩個資料夾。
     */
    private String resolveUploaderName(VideoInfo info) {
        if (StringUtils.hasText(info.ownerMid())) {
            for (MonitorProperties.Uploader tracked : uploaderStore.list()) {
                if (info.ownerMid().equals(tracked.mid()) && StringUtils.hasText(tracked.name())) {
                    return tracked.name();
                }
            }
        }
        return StringUtils.hasText(info.ownerName()) ? info.ownerName() : info.ownerMid();
    }
}
