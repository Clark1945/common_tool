package com.clark.bilibili.poller;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

import com.clark.bilibili.alert.AlertService;
import com.clark.bilibili.api.VideoSource;
import com.clark.bilibili.config.MonitorProperties;
import com.clark.bilibili.download.DownloadQueue;
import com.clark.bilibili.state.KnownVideoStore;
import com.clark.bilibili.state.UploaderStore;

/**
 * 為每個追蹤中的 UP 主建立一個獨立的輪詢任務，並在每輪結束後重新排程。
 * <p>
 * 追蹤名單不再只是啟動時讀一次的靜態設定 —— {@link UploaderStore} 讓它能在執行期間
 * 新增／移除，這裡對應提供 {@link #addUploader} 與 {@link #removeUploader}，
 * 給 {@code UploaderController} 用。
 */
@Component
public class PollingScheduler {

    private static final Logger log = LoggerFactory.getLogger(PollingScheduler.class);

    private final MonitorProperties properties;
    private final TaskScheduler taskScheduler;
    /** 注入的是 {@code @Primary} 的 {@link com.clark.bilibili.api.FallbackVideoSource}。 */
    private final VideoSource apiClient;
    private final KnownVideoStore store;
    private final DownloadQueue downloadQueue;
    private final AlertService alertService;
    private final UploaderStore uploaderStore;

    /**
     * mid → 目前負責它的 poller。用 map 而非 list 是因為新增／移除都要用 mid 定位，
     * 且排入佇列的每一輪都要能判斷「我還是不是目前這個 mid 的負責人」——
     * 移除後若還讓舊實例繼續跑，等於刪不掉。
     */
    private final Map<String, UploaderPoller> pollers = new ConcurrentHashMap<>();
    private volatile boolean running = true;

    public PollingScheduler(MonitorProperties properties,
                            TaskScheduler taskScheduler,
                            VideoSource apiClient,
                            KnownVideoStore store,
                            DownloadQueue downloadQueue,
                            AlertService alertService,
                            UploaderStore uploaderStore) {
        this.properties = properties;
        this.taskScheduler = taskScheduler;
        this.apiClient = apiClient;
        this.store = store;
        this.downloadQueue = downloadQueue;
        this.alertService = alertService;
        this.uploaderStore = uploaderStore;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void startPolling() {
        List<MonitorProperties.Uploader> uploaders = uploaderStore.list();
        if (uploaders.isEmpty()) {
            log.warn("尚未有任何追蹤中的 UP 主，輪詢不會啟動。可在儀表板新增，或於 application.yml 的 " +
                    "monitor.uploaders 設定初始名單後重啟");
            return;
        }
        for (MonitorProperties.Uploader uploader : uploaders) {
            // 錯開各 UP 主的首次輪詢，避免啟動瞬間同時打出多個請求
            Duration initialDelay = Duration.ofMillis(
                    ThreadLocalRandom.current().nextLong(0, properties.poll().baseInterval().toMillis() + 1));
            startPoller(uploader, initialDelay);
        }
    }

    /**
     * 新增一個追蹤中的 UP 主並立刻開始輪詢。
     *
     * @return false 代表這個 mid 已經在追蹤中
     */
    public synchronized boolean addUploader(String mid, String name) {
        if (pollers.containsKey(mid)) {
            return false;
        }
        MonitorProperties.Uploader uploader = new MonitorProperties.Uploader(mid, name);
        if (!uploaderStore.add(uploader)) {
            return false;
        }
        // 手動新增是單一動作，不是啟動瞬間的一批，不必再錯開
        startPoller(uploader, Duration.ZERO);
        log.info("已新增追蹤 [{}]", uploader.name() != null ? uploader.name() : uploader.mid());
        return true;
    }

    /**
     * 移除一個追蹤中的 UP 主，停止它之後的輪詢。
     * <p>
     * 已知影片清單刻意不清掉：之後若重新加回來，靠既有基準線可以避免把整頁舊片
     * 當成新片重新下載一次。
     *
     * @return false 代表本來就沒有在追蹤這個 mid
     */
    public synchronized boolean removeUploader(String mid) {
        UploaderPoller removed = pollers.remove(mid);
        if (removed == null) {
            return false;
        }
        uploaderStore.remove(mid);
        log.info("已停止追蹤 [{}]", removed.displayName());
        return true;
    }

    private void startPoller(MonitorProperties.Uploader uploader, Duration initialDelay) {
        UploaderPoller poller = new UploaderPoller(uploader, properties, apiClient, store, downloadQueue, alertService);
        pollers.put(uploader.mid(), poller);
        schedule(poller, initialDelay);
        log.info("已啟動 [{}] 的輪詢，首次執行於 {} 後", poller.displayName(), initialDelay);
    }

    private void schedule(UploaderPoller poller, Duration delay) {
        taskScheduler.schedule(() -> {
            // 排入佇列後、真正執行前可能已被移除（或換了新實例接手同一個 mid）；
            // 用身分比對而非只看 key 存不存在，避免移除又立刻重新加回時接到舊那條鏈
            if (!running || pollers.get(poller.mid()) != poller) {
                return;
            }
            poller.run();
            if (running && pollers.get(poller.mid()) == poller) {
                schedule(poller, poller.nextDelay());
            }
        }, Instant.now().plus(delay));
    }

    /** 各 UP 主目前的輪詢狀態，給儀表板用。依名稱排序，讓畫面不會因為 map 內部順序而每次重排。 */
    public List<UploaderPoller.Snapshot> snapshots() {
        return pollers.values().stream()
                .map(UploaderPoller::snapshot)
                .sorted(Comparator.comparing(UploaderPoller.Snapshot::name))
                .toList();
    }

    /** 關閉時停止重排程，避免在 shutdown 期間繼續往已關閉的 scheduler 丟任務。 */
    @PreDestroy
    public void stop() {
        running = false;
    }
}
