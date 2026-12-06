package com.clark.bilibili.download;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.springframework.stereotype.Component;

/**
 * 最近幾筆下載結果的環形緩衝，給儀表板看「剛剛發生了什麼」。
 * <p>
 * <b>刻意有上限且只在記憶體裡。</b> 這是給人看最近狀況用的，不是稽核紀錄 ——
 * 真正的完整歷程在 log 裡，而已經下載成功的事實在 {@code known-videos.json} 與磁碟上的檔案。
 * 若改成無界，一個長期運作的服務會把它養成另一個無聲吃記憶體的地方，
 * 那正是 {@link DownloadQueue} 選擇有界的同一個理由。
 * <p>
 * 每一次嘗試都記（含中途重試），不是只記最終結果 —— 看得到「重試了兩次才成功」
 * 與「一次就過」的差別，才有辦法判斷網路或磁碟是不是正在變差。
 */
@Component
public class DownloadHistory {

    private static final int MAX_ENTRIES = 50;

    private final Deque<Entry> entries = new ArrayDeque<>();
    private long successCount;
    private long retryableCount;
    private long fatalCount;

    /**
     * 一次下載嘗試的結果。
     *
     * @param elapsedSinceDetectionMillis 從偵測到這一刻為止的耗時。重試時 {@code detectedAt}
     *                                    不變，所以這個值反映的是「從發現到現在總共拖了多久」，
     *                                    而不是單次嘗試的時間 —— 那才是這個服務在意的指標
     */
    public record Entry(String bvid,
                        String title,
                        String uploaderName,
                        DownloadResult.Outcome outcome,
                        String detail,
                        Instant finishedAt,
                        long elapsedSinceDetectionMillis,
                        int attempt,
                        MediaFormat format) {
    }

    /** 累計次數。次數是從啟動起算的，重啟歸零 —— 與 entries 一樣屬於「當前這段運作」的觀察。 */
    public record Stats(long successCount, long retryableCount, long fatalCount) {
    }

    public synchronized void record(DownloadTask task, DownloadResult result, Instant finishedAt) {
        switch (result.outcome()) {
            case SUCCESS -> successCount++;
            // 轉由 API 備援也算「有東西在失敗、但機制會自己處理」，與重試同一級
            case RETRYABLE, FALLBACK -> retryableCount++;
            case FATAL -> fatalCount++;
        }
        entries.addFirst(new Entry(
                task.bvid(),
                task.title(),
                task.uploaderName(),
                result.outcome(),
                result.detail(),
                finishedAt,
                Duration.between(task.detectedAt(), finishedAt).toMillis(),
                task.attempt(),
                task.format()));
        while (entries.size() > MAX_ENTRIES) {
            entries.removeLast();
        }
    }

    /** 最近的在前。回傳複本，呼叫端拿到的是不會再變的快照。 */
    public synchronized List<Entry> recent() {
        return new ArrayList<>(entries);
    }

    public synchronized Stats stats() {
        return new Stats(successCount, retryableCount, fatalCount);
    }
}
