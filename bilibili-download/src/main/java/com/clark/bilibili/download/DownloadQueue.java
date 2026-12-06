package com.clark.bilibili.download;

import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 待下載影片的佇列，把「偵測」與「下載」解耦。
 * <p>
 * 解耦的理由是這兩件事的失敗性質完全不同：偵測失敗是風控問題，要退避；下載失敗多半是
 * 網路或磁碟問題，重試策略不一樣。混在一起會讓一邊的重試邏輯污染另一邊。
 * <p>
 * 用 in-memory 佇列而非 MQ 是刻意的：單機、單一 UP 主的量級下，MQ 帶來的維運成本
 * 遠大於它解決的問題。代價是<b>重啟會遺失未處理的任務</b> —— 這可以接受，因為
 * {@code KnownVideoStore} 已經記下哪些是已知影片，漏掉的那部下次投稿時不會重來，
 * 但也不會被誤判成新片而重下。真要補，是把佇列換成落盤的實作，介面不動。
 */
@Component
public class DownloadQueue {

    private static final Logger log = LoggerFactory.getLogger(DownloadQueue.class);

    /**
     * 有界佇列。無界佇列在下載端卡住時會無聲地吃光記憶體，
     * 而「佇列滿了」本身就是需要知道的異常訊號。
     */
    private static final int CAPACITY = 1000;

    private final BlockingQueue<DownloadTask> queue = new LinkedBlockingQueue<>(CAPACITY);

    /**
     * 送入一筆任務。佇列滿時記錄並丟棄，<b>不阻塞</b> —— 呼叫端是輪詢執行緒，
     * 在那裡阻塞會直接讓監控停擺，那比漏一次下載嚴重得多。
     *
     * @return 是否成功入列
     */
    public boolean submit(DownloadTask task) {
        if (queue.offer(task)) {
            log.debug("已排入下載佇列：{}（目前 {} 筆）", task.bvid(), queue.size());
            return true;
        }
        log.error("下載佇列已滿（上限 {}），丟棄 {} —— 下載端可能卡住了", CAPACITY, task.bvid());
        return false;
    }

    /**
     * 取出下一筆，最多等待指定時間。
     *
     * @return 逾時仍沒有任務時回傳 null
     */
    public DownloadTask poll(long timeout, TimeUnit unit) throws InterruptedException {
        return queue.poll(timeout, unit);
    }

    public int size() {
        return queue.size();
    }

    /** 佇列上限，儀表板用它把「目前幾筆」放進脈絡裡看。 */
    public int capacity() {
        return CAPACITY;
    }

    /**
     * 目前排隊中的任務，出隊順序在前。給儀表板顯示積壓內容用。
     * <p>
     * 是<b>快照而非即時檢視</b>：{@code LinkedBlockingQueue} 的迭代器為弱一致性，
     * 這裡當場複製成不可變清單，呼叫端就不會在渲染到一半時看到清單變動。
     */
    public List<DownloadTask> pending() {
        return List.copyOf(queue);
    }
}
