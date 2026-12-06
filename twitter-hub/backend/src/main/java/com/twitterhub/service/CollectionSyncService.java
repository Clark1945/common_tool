package com.twitterhub.service;

import com.twitterhub.entity.MediaType;
import com.twitterhub.entity.DownloadStatus;
import com.twitterhub.dto.FetchedMedia;
import com.twitterhub.dto.FetchedTweet;
import com.twitterhub.entity.CollectionImage;
import com.twitterhub.entity.PhotoCollection;
import com.twitterhub.repository.CollectionImageRepository;
import com.twitterhub.repository.PhotoCollectionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 相簿同步：抓來源帳號「有媒體的貼文」，留下內文含關鍵字的原創貼文的圖片(原圖，不收影片)。
 * 第一次是回補 lookbackDays 天；之後每天增量(從上次成功往前多看 7 天，已存的靠唯一鍵去重)。
 */
@Service
public class CollectionSyncService {

    private static final Logger log = LoggerFactory.getLogger(CollectionSyncService.class);
    private static final Pattern FORMAT_PARAM = Pattern.compile("[?&]format=([a-zA-Z0-9]{2,5})");
    /** 增量同步時，從上次成功往前多看幾天，補上當時可能漏掉的(去重由唯一鍵負責)。 */
    private static final Duration OVERLAP = Duration.ofDays(7);
    /** 媒體時間線最舊只到離回溯起點這麼近以內，就不必再搜尋補。 */
    private static final Duration SEARCH_GAP = Duration.ofDays(14);
    /** 搜尋分段的天數。 */
    private static final int SEARCH_WINDOW_DAYS = 90;

    private final PhotoCollectionRepository collectionRepository;
    private final CollectionImageRepository imageRepository;
    private final GalleryDlClient galleryDlClient;
    private final MediaDownloadService mediaDownloadService;
    private final XCredentialService credentialService;
    private final AlertWatchdog watchdog;
    private final AlertService alertService;

    @Value("${twitterhub.collection.enabled:true}")
    private boolean enabled;
    @Value("${twitterhub.collection.interval-hours:20}")
    private long intervalHours;
    @Value("${twitterhub.collection.retry-backoff-minutes:30}")
    private long retryBackoffMinutes;
    @Value("${twitterhub.collection.page-size:40}")
    private int pageSize;
    @Value("${twitterhub.collection.timeout-seconds:1200}")
    private long timeoutSeconds;
    /** 搜尋補抓用 X 搜尋的哪個分頁：latest(預設)、top、media。舊貼文用 latest 會漏，見 GalleryDlClient.searchTweets。 */
    @Value("${twitterhub.collection.search-results:latest}")
    private String searchResults;
    /** 搜尋補抓時，每次搜尋之間隨機等待的範圍(毫秒)；搜尋比時間線更容易被限流，所以放慢。 */
    @Value("${twitterhub.collection.search-delay-min-ms:30000}")
    private long searchDelayMinMs;
    @Value("${twitterhub.collection.search-delay-max-ms:60000}")
    private long searchDelayMaxMs;

    /** 正在同步中的相簿 id，避免同一本被同時跑兩次(手動按鈕 + 排程)。 */
    private final Set<Long> running = ConcurrentHashMap.newKeySet();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "collection-sync");
        t.setDaemon(true);
        return t;
    });

    public CollectionSyncService(PhotoCollectionRepository collectionRepository,
                                 CollectionImageRepository imageRepository,
                                 GalleryDlClient galleryDlClient,
                                 MediaDownloadService mediaDownloadService,
                                 XCredentialService credentialService,
                                 AlertWatchdog watchdog,
                                 AlertService alertService) {
        this.collectionRepository = collectionRepository;
        this.imageRepository = imageRepository;
        this.galleryDlClient = galleryDlClient;
        this.mediaDownloadService = mediaDownloadService;
        this.credentialService = credentialService;
        this.watchdog = watchdog;
        this.alertService = alertService;
    }

    /** 有任何一本相簿正在同步(追蹤組排程用它避開，免得同時用同一份憑證打 X)。 */
    public boolean isAnyRunning() {
        return !running.isEmpty();
    }

    public boolean isRunning(Long collectionId) {
        return running.contains(collectionId);
    }

    /**
     * 背景執行一本相簿的同步(手動按鈕用)。已在跑就回傳 false。
     *
     * @param full true = 無視增量，重掃整個回溯期(已存的靠唯一鍵略過，只補漏掉的)
     */
    public boolean syncAsync(Long collectionId, boolean full) {
        if (!running.add(collectionId)) {
            return false;
        }
        executor.submit(() -> {
            try {
                collectionRepository.findById(collectionId).ifPresent(c -> doSync(c, full));
            } finally {
                running.remove(collectionId);
            }
        });
        return true;
    }

    /** 每 10 分鐘看有沒有到期的相簿(從沒同步過的立刻跑，之後約每 20 小時一次，失敗 30 分鐘後重試)。 */
    @Scheduled(fixedDelayString = "${twitterhub.collection.scheduler-tick-ms:600000}", initialDelay = 30000)
    public void tick() {
        if (!enabled) {
            return;
        }
        for (PhotoCollection c : collectionRepository.findByEnabledTrueOrderByIdAsc()) {
            if (isDue(c) && credentialService.isUsable()) {
                syncAsync(c.getId(), false);
            }
        }
    }

    private boolean isDue(PhotoCollection c) {
        if (c.getLastSyncAt() == null) {
            return true;
        }
        // 完整回補還沒做完(例如被限流中斷)也算失敗，用較短的重試間隔
        boolean healthy = c.getLastSyncStatus() == PhotoCollection.SyncStatus.OK && c.isBackfillDone();
        Duration gap = healthy ? Duration.ofHours(intervalHours) : Duration.ofMinutes(retryBackoffMinutes);
        return Instant.now().isAfter(c.getLastSyncAt().plus(gap));
    }

    private void doSync(PhotoCollection c, boolean full) {
        if (full) {
            clearSearchCursor(c);   // 完整重新回補：丟掉舊的搜尋進度，從頭來
        }
        boolean incremental = c.isBackfillDone() && !full;
        boolean resuming = !incremental && c.getSearchFrom() != null;
        log.info("相簿「{}」開始同步(來源 @{}，{})", c.getName(), c.getSourceScreenName(),
                incremental ? "增量" : resuming ? "從搜尋補抓的中斷處繼續" : "完整回補");
        Instant now = Instant.now();
        Instant lookbackStart = lookbackStart(c, now);
        Instant since = lookbackStart;
        if (incremental && c.getLastSuccessAt() != null) {
            Instant overlapStart = c.getLastSuccessAt().minus(OVERLAP);
            since = overlapStart.isAfter(lookbackStart) ? overlapStart : lookbackStart;
        }
        int[] total = new int[3];   // [新增張數, 掃描貼文數, 下載失敗張數]
        boolean truncated = false;
        try {
            if (!resuming) {
                // 搜尋補抓還沒開始或不需要時，先掃媒體時間線(中斷後繼續時，這一段上次已經入庫，不重掃)
                GalleryDlClient.MediaTimelineResult result =
                        galleryDlClient.fetchMediaTimeline(c.getSourceScreenName(), since, pageSize, timeoutSeconds);
                credentialService.markValid();
                watchdog.credentialRestored();
                if (result.tweets().isEmpty() && !c.isBackfillDone() && !result.truncatedByRateLimit()) {
                    throw new AccountLevelFetchException("沒有取得任何貼文(帳號可能沒有圖片貼文，或被 X 限制)");
                }
                List<FetchedTweet> tweets = result.tweets();
                truncated = result.truncatedByRateLimit();
                Instant oldest = tweets.stream().map(t -> t.postedAt).filter(java.util.Objects::nonNull)
                        .min(Instant::compareTo).orElse(null);
                log.info("相簿「{}」媒體時間線掃描範圍：{} ~ {}", c.getName(), oldest,
                        tweets.stream().map(t -> t.postedAt).filter(java.util.Objects::nonNull)
                                .max(Instant::compareTo).orElse(null));
                addCounts(total, ingest(c, tweets, lookbackStart), tweets.size());
                if (!incremental && !truncated && (oldest == null || oldest.isAfter(lookbackStart.plus(SEARCH_GAP)))) {
                    // 媒體時間線有回溯深度上限，沒涵蓋到回溯期的起點：記下進度，用搜尋分段補更早的部分
                    beginSearchCursor(c, lookbackStart, oldest == null ? now : oldest);
                }
            }
            if (!incremental && !truncated && c.getSearchFrom() != null) {
                truncated = searchOlder(c, lookbackStart, total);
            }
            if (truncated) {
                c.setLastSyncStatus(PhotoCollection.SyncStatus.RATE_LIMITED);
                c.setLastSyncError(c.getSearchFrom() != null
                        ? "搜尋補抓被 X 限流，已記錄進度(停在 " + c.getSearchFrom() + ")，稍後會從中斷處繼續"
                        : "抓到一半被 X 限流，已存下前半段，稍後會自動繼續");
                // 這是預期內的暫停：已存下的都入庫、進度已記錄，會自動從中斷處繼續，所以不通報告警系統。
                // (回補多年歷史會被限流好幾次；若每次都通報，累計到門檻就會誤報「疑似被限流」並寄告警信。
                // 完全沒有進度的限流，在下面 catch RateLimitedException 才通報。)
            } else {
                watchdog.recordSuccess();   // 完整成功一輪：重設連續限流/失敗的計數，並解除先前的限流告警
                boolean firstCompletion = !c.isBackfillDone();
                int stillFailed = retryFailedDownloads(c);
                c.setLastSyncStatus(PhotoCollection.SyncStatus.OK);
                c.setLastSyncError(stillFailed > 0 ? stillFailed + " 張圖片下載失敗，下次同步會再試" : null);
                c.setLastSuccessAt(now);
                c.setBackfillDone(true);
                if (firstCompletion) {
                    notifyBackfillDone(c, total);
                }
            }
            log.info("相簿「{}」同步完成：掃描 {} 則貼文，新增 {} 張圖片，下載失敗 {} 張",
                    c.getName(), total[1], total[0], total[2]);
        } catch (AuthRequiredException e) {
            credentialService.markInvalid(e.getMessage());
            watchdog.credentialInvalid(e.getMessage());
            c.setLastSyncStatus(PhotoCollection.SyncStatus.ERROR);
            c.setLastSyncError("X 登入憑證失效，請到帳號管理頁重新貼上 auth_token");
        } catch (RateLimitedException e) {
            c.setLastSyncStatus(PhotoCollection.SyncStatus.RATE_LIMITED);
            c.setLastSyncError(e.getMessage());
            watchdog.recordRateLimited(e.getMessage());
            log.warn("相簿「{}」被限流: {}", c.getName(), e.getMessage());
        } catch (AccountLevelFetchException e) {
            c.setLastSyncStatus(PhotoCollection.SyncStatus.ERROR);
            c.setLastSyncError(String.valueOf(e.getMessage()));
            log.warn("相簿「{}」同步失敗(帳號層級): {}", c.getName(), e.getMessage());
        } catch (Exception e) {
            watchdog.recordFailure(String.valueOf(e.getMessage()));
            c.setLastSyncStatus(PhotoCollection.SyncStatus.ERROR);
            c.setLastSyncError(truncate(String.valueOf(e.getMessage())));
            log.error("相簿「{}」同步失敗", c.getName(), e);
        } finally {
            saveSyncResult(c);
        }
    }

    /** 相簿第一次回補完成時寄一封摘要信(收件人是 twitterhub.alert.to)；寄不出去只記 log。 */
    /** 每次同步最多補下載幾張先前失敗的圖(逾時一張最久 120 秒，要限制總時間，免得拖住其他相簿)。 */
    private static final int MAX_RETRY_PER_SYNC = 10;
    /** 影片相簿每次同步最多補下載幾支(一支最久 15 分鐘)。 */
    private static final int MAX_VIDEO_RETRY_PER_SYNC = 3;
    /** 連續失敗這麼多張就先停：圖片伺服器當下大概不通，再試只是白等。 */
    private static final int STOP_AFTER_CONSECUTIVE_FAILURES = 3;

    /**
     * 補下載先前失敗(或停在待下載)的圖片，用資料庫存的原始網址。
     * 一般同步只會處理「這次抓到的貼文」，而回補來的舊貼文之後不會再被抓到，失敗的圖不補就永遠缺著。
     *
     * @return 補完之後這本相簿還剩幾張沒下載成功
     */
    int retryFailedDownloads(PhotoCollection c) {
        int maxRetry = c.wantedMedia() == MediaType.VIDEO ? MAX_VIDEO_RETRY_PER_SYNC : MAX_RETRY_PER_SYNC;
        int consecutiveFailures = 0;
        int attempted = 0;
        int recovered = 0;
        for (DownloadStatus status : List.of(DownloadStatus.FAILED, DownloadStatus.PENDING)) {
            List<CollectionImage> pending = imageRepository.findByCollectionIdAndDownloadStatus(
                    c.getId(), status, org.springframework.data.domain.PageRequest.of(0, maxRetry)).getContent();
            for (CollectionImage img : pending) {
                if (attempted >= maxRetry || consecutiveFailures >= STOP_AFTER_CONSECUTIVE_FAILURES) {
                    break;
                }
                attempted++;
                String path = "collections/" + c.getSlug() + "/" + img.getTweetId() + "_" + img.getImageIndex()
                        + "." + extensionOf(img.getSourceUrl());
                String saved = download(c, path, img.getSourceUrl());
                if (saved == null) {
                    consecutiveFailures++;
                    continue;
                }
                consecutiveFailures = 0;
                recovered++;
                img.setLocalPath(saved);
                img.setDownloadStatus(DownloadStatus.OK);
                long size = mediaDownloadService.fileSize(saved);
                if (size >= 0) {
                    img.setFileSizeBytes(size);
                }
                imageRepository.save(img);
            }
        }
        long remaining = imageRepository.countByCollectionIdAndDownloadStatus(c.getId(), DownloadStatus.FAILED)
                + imageRepository.countByCollectionIdAndDownloadStatus(c.getId(), DownloadStatus.PENDING);
        if (attempted > 0) {
            log.info("相簿「{}」補下載先前失敗的圖：試了 {} 張，成功 {} 張，還剩 {} 張沒成功",
                    c.getName(), attempted, recovered, remaining);
        }
        return (int) remaining;
    }

    private void notifyBackfillDone(PhotoCollection c, int[] total) {
        long images = imageRepository.countByCollectionIdAndDownloadStatus(c.getId(), DownloadStatus.OK);
        String since = c.getFixedSince() != null ? c.getFixedSince() + " 起" : "近 " + c.getLookbackDays() + " 天";
        alertService.notifyInfo("相簿回補完成：" + c.getName(),
                "相簿「" + c.getName() + "」(來源 @" + c.getSourceScreenName() + "，" + since + ")第一次回補已完成。\n\n"
                        + "相簿目前共有 " + images + " 張圖片。\n"
                        + "最後一輪同步：掃描 " + total[1] + " 則貼文，新增 " + total[0] + " 張，下載失敗 " + total[2] + " 張。\n"
                        + "(被限流中斷後分多輪補完時，這裡只是最後一輪的數字，總數看上面「共有」。)\n\n"
                        + "之後會約每 " + intervalHours + " 小時自動增量更新。\n");
    }

    /** 回溯的起點：有固定起算日就用它(台北時間當天 00:00)，否則是現在往前 lookbackDays 天。 */
    static Instant lookbackStart(PhotoCollection c, Instant now) {
        if (c.getFixedSince() != null) {
            return c.getFixedSince().atStartOfDay(java.time.ZoneId.of("Asia/Taipei")).toInstant();
        }
        return now.minus(Duration.ofDays(c.getLookbackDays()));
    }

    private static void addCounts(int[] total, int[] ingested, int scanned) {
        total[0] += ingested[0];
        total[2] += ingested[2];
        total[1] += scanned;
    }

    private void beginSearchCursor(PhotoCollection c, Instant from, Instant to) {
        c.setSearchFrom(from.atZone(java.time.ZoneOffset.UTC).toLocalDate());
        c.setSearchUntil(to.atZone(java.time.ZoneOffset.UTC).toLocalDate().plusDays(1));
        c.setSearchKeywordIndex(0);
        persistSearchCursor(c);
        log.info("相簿「{}」媒體時間線只回溯到 {}，改用搜尋分段補 {} ~ {}",
                c.getName(), to, c.getSearchFrom(), c.getSearchUntil());
    }

    private void clearSearchCursor(PhotoCollection c) {
        c.setSearchFrom(null);
        c.setSearchUntil(null);
        c.setSearchKeywordIndex(null);
        c.setSearchOnlyKeywordIndex(null);
        persistSearchCursor(c);
    }

    /** 搜尋進度立刻寫進資料庫(不等整次同步結束)，這樣程式中途掛掉或重啟也能從中斷處繼續。 */
    private void persistSearchCursor(PhotoCollection c) {
        collectionRepository.findById(c.getId()).ifPresent(fresh -> {
            fresh.setSearchFrom(c.getSearchFrom());
            fresh.setSearchUntil(c.getSearchUntil());
            fresh.setSearchKeywordIndex(c.getSearchKeywordIndex());
            fresh.setSearchOnlyKeywordIndex(c.getSearchOnlyKeywordIndex());
            collectionRepository.save(fresh);
        });
    }

    /**
     * 從進度記錄的位置開始，每 {@link #SEARCH_WINDOW_DAYS} 天一段、每個關鍵字各搜尋一次。
     * 每完成一格就先入庫、再把進度往前推並存檔；被限流就停在還沒完成的那一格，下次從那裡繼續。
     * 搜尋之間隔 searchDelayMinMs ~ searchDelayMaxMs，降低被限流的機率。
     *
     * @param total 累加 [新增張數, 掃描貼文數, 下載失敗張數]
     * @return true = 被限流中斷，進度還留著
     */
    private boolean searchOlder(PhotoCollection c, Instant lookbackStart, int[] total) {
        List<String> keywords = c.keywordList();
        java.time.LocalDate until = c.getSearchUntil();
        Integer only = c.getSearchOnlyKeywordIndex();   // 非 null = 只搜這一條規則
        int firstIdx = only == null ? 0 : only;
        int idx = c.getSearchKeywordIndex() == null ? firstIdx : c.getSearchKeywordIndex();
        java.time.LocalDate s = c.getSearchFrom();
        while (s.isBefore(until)) {
            java.time.LocalDate e = s.plusDays(SEARCH_WINDOW_DAYS).isAfter(until) ? until : s.plusDays(SEARCH_WINDOW_DAYS);
            for (; idx < keywords.size(); idx++) {
                if (only != null && idx != only) {
                    continue;
                }
                String keyword = keywords.get(idx);
                sleepQuietly(java.util.concurrent.ThreadLocalRandom.current()
                        .nextLong(searchDelayMinMs, Math.max(searchDelayMinMs, searchDelayMaxMs) + 1));
                GalleryDlClient.MediaTimelineResult r;
                try {
                    r = galleryDlClient.searchTweets(c.getSourceScreenName(), keyword, s, e, pageSize, timeoutSeconds, searchResults);
                } catch (RateLimitedException ex) {
                    log.warn("相簿「{}」搜尋被限流，停在 {} 「{}」，進度已記錄", c.getName(), s, keyword);
                    return true;
                }
                int[] ingested = ingest(c, r.tweets(), lookbackStart);
                addCounts(total, ingested, r.tweets().size());
                log.info("相簿「{}」搜尋 {} ~ {} 「{}」：{} 則，新增 {} 張", c.getName(), s, e, keyword,
                        r.tweets().size(), ingested[0]);
                if (r.truncatedByRateLimit()) {
                    log.warn("相簿「{}」搜尋抓到一半被限流，停在 {} 「{}」，進度已記錄", c.getName(), s, keyword);
                    return true;   // 這一格沒搜完整：不推進進度，下次整格重搜(已存的會自動略過)
                }
                c.setSearchKeywordIndex(idx + 1);
                persistSearchCursor(c);
            }
            idx = firstIdx;
            s = e;
            c.setSearchFrom(s);
            c.setSearchKeywordIndex(firstIdx);
            persistSearchCursor(c);
        }
        clearSearchCursor(c);
        return false;
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    /** 只把同步結果寫回最新的資料列，避免蓋掉同步期間在別處改的設定。 */
    private void saveSyncResult(PhotoCollection result) {
        collectionRepository.findById(result.getId()).ifPresent(fresh -> {
            fresh.setLastSyncAt(Instant.now());
            fresh.setLastSyncStatus(result.getLastSyncStatus());
            fresh.setLastSyncError(result.getLastSyncError());
            fresh.setLastSuccessAt(result.getLastSuccessAt());
            fresh.setBackfillDone(result.isBackfillDone());
            fresh.setSearchFrom(result.getSearchFrom());
            fresh.setSearchUntil(result.getSearchUntil());
            fresh.setSearchKeywordIndex(result.getSearchKeywordIndex());
            collectionRepository.save(fresh);
        });
    }

    /** @return [新增張數, 略過(已存在)張數, 下載失敗張數] */
    int[] ingest(PhotoCollection c, List<FetchedTweet> tweets, Instant lookbackStart) {
        List<String> ids = tweets.stream().map(t -> t.tweetId).toList();
        Map<String, Map<Integer, CollectionImage>> existing = new HashMap<>();
        if (!ids.isEmpty()) {
            for (CollectionImage img : imageRepository.findByCollectionIdAndTweetIdIn(c.getId(), ids)) {
                existing.computeIfAbsent(img.getTweetId(), k -> new HashMap<>()).put(img.getImageIndex(), img);
            }
        }
        List<String> keywords = c.keywordList();
        Set<String> firstOnlyRules = c.firstImageOnlyRules();
        MediaType wanted = c.wantedMedia();   // 這本相簿收圖片還是影片
        int added = 0;
        int skipped = 0;
        int consecutiveDownloadFailures = 0;
        int failed = 0;
        for (FetchedTweet ft : tweets) {
            String keyword = matchKeyword(ft, keywords, lookbackStart, wanted);
            if (keyword == null) {
                continue;
            }
            int index = 0;
            for (FetchedMedia fm : ft.media) {
                if (fm.type != wanted) {
                    continue;   // 圖片相簿只收圖片，影片相簿只收影片(GIF 兩邊都不收)
                }
                int idx = index++;
                if (idx > 0 && firstOnlyRules.contains(keyword)) {
                    break;      // 這條規則只收第一張圖
                }
                CollectionImage img = existing.getOrDefault(ft.tweetId, Map.of()).get(idx);
                if (img != null && img.getDownloadStatus() == DownloadStatus.OK) {
                    skipped++;
                    continue;
                }
                if (img == null) {
                    img = new CollectionImage();
                    img.setCollection(c);
                    img.setTweetId(ft.tweetId);
                    img.setImageIndex(idx);
                    img.setPostedAt(ft.postedAt);
                    img.setText(ft.text);
                    img.setPermalink(ft.permalink);
                    img.setMatchedKeyword(keyword);
                    img.setSourceUrl(fm.sourceUrl);
                    img.setWidth(fm.width);
                    img.setHeight(fm.height);
                }
                String path = "collections/" + c.getSlug() + "/" + ft.tweetId + "_" + idx + "." + extensionOf(fm.sourceUrl);
                // 連續失敗太多張，表示圖片伺服器當下大概不通(每張逾時要等 120 秒，一格上百張會卡好幾個小時)：
                // 剩下的不再逐張嘗試，直接標為失敗存起來，事後由 retryFailedDownloads 補下載
                boolean skipDownload = consecutiveDownloadFailures >= STOP_AFTER_CONSECUTIVE_FAILURES;
                if (skipDownload && consecutiveDownloadFailures == STOP_AFTER_CONSECUTIVE_FAILURES) {
                    log.warn("相簿「{}」連續 {} 張下載失敗，這一批剩下的先不下載、標為失敗，稍後補下載",
                            c.getName(), STOP_AFTER_CONSECUTIVE_FAILURES);
                    consecutiveDownloadFailures++;   // 只記這則警告一次
                }
                String saved = skipDownload ? null : download(c, path, fm.sourceUrl);
                if (saved != null) {
                    consecutiveDownloadFailures = 0;
                    img.setLocalPath(saved);
                    img.setDownloadStatus(DownloadStatus.OK);
                    long size = mediaDownloadService.fileSize(saved);
                    if (size >= 0) {
                        img.setFileSizeBytes(size);
                    }
                    added++;
                } else {
                    if (!skipDownload) {
                        consecutiveDownloadFailures++;
                    }
                    img.setDownloadStatus(DownloadStatus.FAILED);
                    failed++;
                }
                imageRepository.save(img);
            }
        }
        return new int[]{added, skipped, failed};
    }

    /** 依這本相簿的媒體類型下載：影片邊收邊寫檔、時間上限寬鬆，圖片走原本的路。失敗回傳 null。 */
    private String download(PhotoCollection c, String path, String url) {
        return c.wantedMedia() == MediaType.VIDEO
                ? mediaDownloadService.downloadVideoTo(path, url)
                : mediaDownloadService.downloadTo(path, url);
    }

    /** 這則貼文要不要收：原創(非轉推、非回覆)、在回溯期內、有圖、內文含關鍵字。回傳命中的關鍵字，不收回傳 null。 */
    static String matchKeyword(FetchedTweet ft, List<String> keywords, Instant lookbackStart) {
        return matchKeyword(ft, keywords, lookbackStart, MediaType.PHOTO);
    }

    /** 同上，但可指定要有哪種媒體(圖片相簿 PHOTO、影片相簿 VIDEO)。 */
    static String matchKeyword(FetchedTweet ft, List<String> keywords, Instant lookbackStart, MediaType wanted) {
        if (ft.retweet || ft.inReplyToScreenName != null || ft.postedAt == null || ft.postedAt.isBefore(lookbackStart)) {
            return null;
        }
        if (ft.media.stream().noneMatch(m -> m.type == wanted)) {
            return null;
        }
        String text = ft.text == null ? "" : ft.text;
        for (String rule : keywords) {
            if (matchesRule(text, rule)) {
                return rule;
            }
        }
        return null;
    }

    /**
     * 規則內用 && 連接多個詞，表示內文要「全部」都含；單一個詞就是含它即可。
     * 詞前面加 ! 表示內文「不可以」含它(例如「【着せ替え】&&!常設実装」)。至少要有一個要含的詞。
     */
    static boolean matchesRule(String text, String rule) {
        // 規則內用 || 連接多個選項，符合其中任何一個就算命中(同一個類別)
        for (String alternative : rule.split("\\|\\|")) {
            if (matchesAlternative(text, alternative)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesAlternative(String text, String rule) {
        boolean hasRequired = false;
        for (String term : rule.split("&&")) {
            String t = term.strip();
            if (t.startsWith("!")) {
                String banned = t.substring(1).strip();
                if (!banned.isEmpty() && text.contains(banned)) {
                    return false;
                }
            } else if (!t.isEmpty()) {
                hasRequired = true;
                if (!text.contains(t)) {
                    return false;
                }
            }
        }
        return hasRequired;
    }

    /** 從 pbs.twimg.com 網址的 format 參數取副檔名(png/jpg/webp)；沒有就看路徑，再沒有用 jpg。 */
    static String extensionOf(String url) {
        Matcher m = FORMAT_PARAM.matcher(url);
        if (m.find()) {
            return m.group(1).toLowerCase();
        }
        try {
            String path = URI.create(url).getPath();
            int dot = path.lastIndexOf('.');
            if (dot >= 0 && path.length() - dot <= 5) {
                return path.substring(dot + 1).toLowerCase();
            }
        } catch (IllegalArgumentException ignored) {
            // 網址格式怪就用預設
        }
        return "jpg";
    }

    private static String truncate(String s) {
        return s.length() <= 480 ? s : s.substring(0, 480);
    }
}
