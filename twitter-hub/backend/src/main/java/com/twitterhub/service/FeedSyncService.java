package com.twitterhub.service;

import com.twitterhub.dto.FetchedMedia;
import com.twitterhub.dto.FetchedTweet;
import com.twitterhub.entity.FeedAccount;
import com.twitterhub.entity.FeedGroup;
import com.twitterhub.entity.FeedPost;
import com.twitterhub.entity.MediaType;
import com.twitterhub.repository.FeedAccountRepository;
import com.twitterhub.repository.FeedGroupRepository;
import com.twitterhub.repository.FeedPostRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 追蹤組同步：抓組內每個帳號的原創貼文與引用推文(不含轉推、回覆)，連同互動數字存進資料庫。
 *
 * 排程：每天固定時間(預設台北時間 23:00)同步一次，抓「當天」的貼文；「當天」是台北時間的一天
 * (用 X 搜尋的 since_time / until_time 精確到秒)。每次從已涵蓋日往前多看 1 天，補上上次同步之後才發的貼文、
 * 並更新互動數字。被限流或失敗時，約 30 分鐘後重試，已完成的帳號不重搜。
 *
 * 用 X 搜尋「from:帳號 -filter:retweets -filter:replies」每 7 天一段由舊往新抓；每抓完一段就把
 * {@link FeedAccount#getCoveredUntil()} 往前推並存檔。圖片原圖會下載；影片不下載，只標記「有影片」。
 */
@Service
public class FeedSyncService {

    private static final Logger log = LoggerFactory.getLogger(FeedSyncService.class);

    /** 每次搜尋涵蓋的天數。 */
    static final int WINDOW_DAYS = 7;
    /**
     * 增量同步時從已涵蓋日往前多看幾天(補上前一次同步之後、當天稍晚才發的貼文，並更新互動數字)。
     * 每天同步一次、一次只看「昨天到今天」，所以是 1 天。
     */
    static final int OVERLAP_DAYS = 1;
    /** 「當天」的時區。 */
    static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");

    private final FeedGroupRepository groupRepository;
    private final FeedAccountRepository accountRepository;
    private final FeedPostRepository postRepository;
    private final GalleryDlClient galleryDlClient;
    private final MediaDownloadService mediaDownloadService;
    private final XCredentialService credentialService;
    private final AlertWatchdog watchdog;
    private final CollectionSyncService collectionSyncService;
    private final FeedCleanupService cleanupService;

    @Value("${twitterhub.feed.enabled:true}")
    private boolean enabled;
    /** 每天幾點(台北時間)同步。 */
    @Value("${twitterhub.feed.daily-hour:23}")
    private int dailyHour;
    @Value("${twitterhub.feed.retry-backoff-minutes:30}")
    private long retryBackoffMinutes;
    @Value("${twitterhub.feed.page-size:40}")
    private int pageSize;
    /** 單次搜尋(一個帳號、一段時間)最多收幾則；快訊類帳號一天可能發上百則，設上限保護請求量與儲存空間。 */
    @Value("${twitterhub.feed.max-posts-per-search:300}")
    private int maxPostsPerSearch;
    @Value("${twitterhub.feed.timeout-seconds:1200}")
    private long timeoutSeconds;
    /** 每次搜尋之間隨機等待的範圍(毫秒)，放慢以降低被限流的機率。 */
    @Value("${twitterhub.feed.search-delay-min-ms:30000}")
    private long searchDelayMinMs;
    @Value("${twitterhub.feed.search-delay-max-ms:60000}")
    private long searchDelayMaxMs;

    private final Set<Long> running = ConcurrentHashMap.newKeySet();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "feed-sync");
        t.setDaemon(true);
        return t;
    });

    public FeedSyncService(FeedGroupRepository groupRepository, FeedAccountRepository accountRepository,
                           FeedPostRepository postRepository, GalleryDlClient galleryDlClient,
                           MediaDownloadService mediaDownloadService, XCredentialService credentialService,
                           AlertWatchdog watchdog, CollectionSyncService collectionSyncService,
                           FeedCleanupService cleanupService) {
        this.groupRepository = groupRepository;
        this.accountRepository = accountRepository;
        this.postRepository = postRepository;
        this.galleryDlClient = galleryDlClient;
        this.mediaDownloadService = mediaDownloadService;
        this.credentialService = credentialService;
        this.watchdog = watchdog;
        this.collectionSyncService = collectionSyncService;
        this.cleanupService = cleanupService;
    }

    public boolean isRunning(Long groupId) {
        return running.contains(groupId);
    }

    /**
     * 背景執行一個組的同步。已在跑就回傳 false。
     *
     * @param force true = 手動「立即同步」，即使今天已經抓過也再抓一次；false = 排程，已抓過今天的帳號直接略過
     *              (被限流後重試時，已經完成的帳號不用再搜一遍，省請求)
     */
    public boolean syncAsync(Long groupId, boolean force) {
        if (!running.add(groupId)) {
            return false;
        }
        executor.submit(() -> {
            try {
                groupRepository.findById(groupId).ifPresent(g -> doSync(g, force));
            } finally {
                running.remove(groupId);
            }
        });
        return true;
    }

    /** 每 10 分鐘看有沒有到期的組。相簿正在同步時先不跑，兩邊共用同一份憑證的額度，避免同時打。 */
    @Scheduled(fixedDelayString = "${twitterhub.feed.scheduler-tick-ms:600000}", initialDelay = 60000)
    public void tick() {
        if (!enabled || collectionSyncService.isAnyRunning()) {
            return;
        }
        for (FeedGroup g : groupRepository.findByEnabledTrueOrderByIdAsc()) {
            if (isDue(g) && credentialService.isUsable()) {
                syncAsync(g.getId(), false);
            }
        }
    }

    /**
     * 最近一次「該同步的時刻」(台北時間每天 hour 點，不晚於 now)。排程用它判斷今天的同步做了沒，
     * 電腦當時沒開、錯過了也會在開機後補上。
     */
    static Instant latestScheduledRun(Instant now, int hour) {
        ZonedDateTime t = now.atZone(TAIPEI);
        ZonedDateTime run = t.toLocalDate().atTime(hour, 0).atZone(TAIPEI);
        if (run.isAfter(t)) {
            run = run.minusDays(1);
        }
        return run.toInstant();
    }

    /** 從沒同步過就立刻跑；正常時每天固定時間跑一次；失敗或被限流則等一段時間後重試。 */
    private boolean isDue(FeedGroup g) {
        Instant now = Instant.now();
        if (g.getLastSyncAt() == null) {
            return true;
        }
        if (g.getLastSyncStatus() == FeedGroup.SyncStatus.OK) {
            return g.getLastSyncAt().isBefore(latestScheduledRun(now, dailyHour));
        }
        return now.isAfter(g.getLastSyncAt().plus(Duration.ofMinutes(retryBackoffMinutes)));
    }

    private void doSync(FeedGroup g, boolean force) {
        log.info("追蹤組「{}」開始同步", g.getName());
        int[] total = new int[2];   // [掃描貼文數, 新增貼文數]
        try {
            boolean limited = false;
            for (FeedAccount a : accountRepository.findByGroupIdOrderByIdAsc(g.getId())) {
                if (a.isEnabled() && syncAccount(g, a, total, force)) {
                    limited = true;
                    break;
                }
            }
            if (limited) {
                g.setLastSyncStatus(FeedGroup.SyncStatus.RATE_LIMITED);
                g.setLastSyncError("被 X 限流，已記錄進度，稍後會從中斷處繼續");
            } else {
                watchdog.recordSuccess();
                g.setLastSyncStatus(FeedGroup.SyncStatus.OK);
                g.setLastSyncError(null);
            }
            log.info("追蹤組「{}」同步完成：掃描 {} 則貼文，新增 {} 則", g.getName(), total[0], total[1]);
        } catch (AuthRequiredException e) {
            credentialService.markInvalid(e.getMessage());
            watchdog.credentialInvalid(e.getMessage());
            g.setLastSyncStatus(FeedGroup.SyncStatus.ERROR);
            g.setLastSyncError("X 登入憑證失效，請到設定頁重新貼上 auth_token");
        } catch (RateLimitedException e) {
            g.setLastSyncStatus(FeedGroup.SyncStatus.RATE_LIMITED);
            g.setLastSyncError(e.getMessage());
            watchdog.recordRateLimited(e.getMessage());
            log.warn("追蹤組「{}」被限流: {}", g.getName(), e.getMessage());
        } catch (AccountLevelFetchException e) {
            g.setLastSyncStatus(FeedGroup.SyncStatus.ERROR);
            g.setLastSyncError(String.valueOf(e.getMessage()));
            log.warn("追蹤組「{}」同步失敗(帳號層級): {}", g.getName(), e.getMessage());
        } catch (Exception e) {
            watchdog.recordFailure(String.valueOf(e.getMessage()));
            g.setLastSyncStatus(FeedGroup.SyncStatus.ERROR);
            g.setLastSyncError(truncate(String.valueOf(e.getMessage())));
            log.error("追蹤組「{}」同步失敗", g.getName(), e);
        } finally {
            try {
                cleanupService.pruneToDailyLimit(g);   // 量大的組只留互動最高的幾則
            } catch (RuntimeException e) {
                log.warn("追蹤組「{}」整理每天上限失敗: {}", g.getName(), e.getMessage());
            }
            g.setLastSyncAt(Instant.now());
            groupRepository.findById(g.getId()).ifPresent(fresh -> {
                fresh.setLastSyncAt(g.getLastSyncAt());
                fresh.setLastSyncStatus(g.getLastSyncStatus());
                fresh.setLastSyncError(g.getLastSyncError());
                groupRepository.save(fresh);
            });
        }
    }

    /** @return true = 被限流中斷(進度已記錄，下次從中斷處繼續) */
    private boolean syncAccount(FeedGroup g, FeedAccount a, int[] total, boolean force) {
        LocalDate today = LocalDate.now(TAIPEI);
        LocalDate end = today.plusDays(1);
        // 這一輪排程(從最近的固定時刻起算)已經抓完的帳號不重搜：被限流後重試時省請求
        if (!force && a.getLastSyncedAt() != null
                && a.getLastSyncedAt().isAfter(latestScheduledRun(Instant.now(), dailyHour))) {
            return false;
        }
        LocalDate start = today.minusDays(g.getLookbackDays());
        if (a.getCoveredUntil() != null) {
            LocalDate resume = a.getCoveredUntil().minusDays(OVERLAP_DAYS);
            start = resume.isAfter(start) ? resume : start;
        }
        for (LocalDate s = start; s.isBefore(end); ) {
            LocalDate e = s.plusDays(WINDOW_DAYS).isAfter(end) ? end : s.plusDays(WINDOW_DAYS);
            sleepQuietly(ThreadLocalRandom.current()
                    .nextLong(searchDelayMinMs, Math.max(searchDelayMinMs, searchDelayMaxMs) + 1));
            GalleryDlClient.MediaTimelineResult r = galleryDlClient.searchAccountPosts(
                    a.getScreenName(), s.atStartOfDay(TAIPEI).toInstant(), e.atStartOfDay(TAIPEI).toInstant(),
                    pageSize, maxPostsPerSearch, timeoutSeconds);
            int added = ingest(g, a, r.tweets());
            total[0] += r.tweets().size();
            total[1] += added;
            log.info("追蹤組「{}」@{} 搜尋 {} ~ {}：{} 筆，新增 {} 則", g.getName(), a.getScreenName(), s, e,
                    r.tweets().size(), added);
            if (r.truncatedByRateLimit()) {
                log.warn("追蹤組「{}」@{} 搜尋被限流，停在 {}，進度已記錄", g.getName(), a.getScreenName(), s);
                return true;   // 這一段沒抓完整：不推進，下次整段重抓(已存的會更新而不重複)
            }
            a.setCoveredUntil(e);
            if (!e.isBefore(end)) {
                a.setLastSyncedAt(Instant.now());   // 追到今天為止，這個帳號這一輪完成
            }
            accountRepository.save(a);
            s = e;
        }
        return false;
    }

    /**
     * 把抓到的貼文存進資料庫：只收這個帳號自己的原創與引用推文；已存在的更新互動數字。
     *
     * @return 新增的貼文數
     */
    int ingest(FeedGroup g, FeedAccount account, List<FetchedTweet> tweets) {
        Map<String, FetchedTweet> quoted = new HashMap<>();
        List<FetchedTweet> mains = new ArrayList<>();
        for (FetchedTweet ft : tweets) {
            if (ft.quotedBy != null) {
                quoted.put(ft.tweetId, ft);
            } else if (isOwnOriginal(ft, account.getScreenName())) {
                mains.add(ft);
            }
        }
        if (mains.isEmpty()) {
            return 0;
        }
        FetchedTweet first = mains.get(0);
        boolean accountChanged = false;
        if (first.authorDisplayName != null && !first.authorDisplayName.equals(account.getDisplayName())) {
            account.setDisplayName(first.authorDisplayName);
            accountChanged = true;
        }
        if (first.timelineOwnerAvatarUrl != null && !first.timelineOwnerAvatarUrl.equals(account.getAvatarUrl())) {
            account.setAvatarUrl(first.timelineOwnerAvatarUrl);
            accountChanged = true;
        }
        if (accountChanged) {
            accountRepository.save(account);
        }

        Map<String, FeedPost> existing = new HashMap<>();
        for (FeedPost p : postRepository.findByAccountIdAndTweetIdIn(account.getId(),
                mains.stream().map(t -> t.tweetId).toList())) {
            existing.put(p.getTweetId(), p);
        }
        int added = 0;
        for (FetchedTweet ft : mains) {
            FeedPost post = existing.get(ft.tweetId);
            boolean isNew = post == null;
            if (isNew) {
                post = new FeedPost();
                post.setAccount(account);
                post.setTweetId(ft.tweetId);
                added++;
            }
            post.setPostedAt(ft.postedAt);
            post.setText(truncate(ft.text == null ? "" : ft.text, 8000));
            post.setPermalink(ft.permalink);
            post.setLikeCount(ft.likeCount);
            post.setRetweetCount(ft.retweetCount);
            post.setReplyCount(ft.replyCount);
            post.setQuoteCount(ft.quoteCount);
            post.setViewCount(ft.viewCount);
            post.setBookmarkCount(ft.bookmarkCount);
            post.setHasVideo(ft.media.stream().anyMatch(m -> m.type != MediaType.PHOTO));
            applyQuote(post, ft, quoted.get(ft.quoteId));
            applyImages(g, account, post, ft);
            postRepository.save(post);
        }
        return added;
    }

    /** 這則是帳號自己的原創貼文或引用推文：不是轉推、不是回覆、作者就是這個帳號。 */
    static boolean isOwnOriginal(FetchedTweet ft, String screenName) {
        return !ft.retweet && ft.inReplyToScreenName == null && ft.postedAt != null
                && ft.authorScreenName != null && ft.authorScreenName.equalsIgnoreCase(screenName);
    }

    private static void applyQuote(FeedPost post, FetchedTweet ft, FetchedTweet quotedTweet) {
        if (ft.quoteId == null) {
            return;
        }
        post.setQuotedTweetId(ft.quoteId);
        if (quotedTweet != null) {
            post.setQuotedAuthor(quotedTweet.authorScreenName);
            post.setQuotedAuthorName(quotedTweet.authorDisplayName);
            post.setQuotedText(truncate(quotedTweet.text == null ? "" : quotedTweet.text, 8000));
            post.setQuotedPermalink(quotedTweet.permalink);
        } else if (post.getQuotedPermalink() == null) {
            post.setQuotedPermalink("https://x.com/i/status/" + ft.quoteId);
        }
    }

    /** 下載圖片原圖。已下載成功的不重抓；之前失敗(路徑是空的)的重新試一次。 */
    private void applyImages(FeedGroup g, FeedAccount account, FeedPost post, FetchedTweet ft) {
        List<FetchedMedia> photos = ft.media.stream().filter(m -> m.type == MediaType.PHOTO).toList();
        if (photos.isEmpty()) {
            return;
        }
        String[] oldPaths = post.getImagePaths() == null ? new String[0] : post.getImagePaths().split("\n", -1);
        List<String> urls = new ArrayList<>();
        List<String> paths = new ArrayList<>();
        for (int i = 0; i < photos.size(); i++) {
            String url = photos.get(i).sourceUrl;
            String path = i < oldPaths.length ? oldPaths[i] : "";
            if (path.isEmpty()) {
                String relative = "feeds/" + g.getSlug() + "/" + account.getScreenName() + "/"
                        + ft.tweetId + "_" + i + "." + CollectionSyncService.extensionOf(url);
                String saved = mediaDownloadService.downloadTo(relative, url);
                path = saved == null ? "" : saved;
            }
            urls.add(url);
            paths.add(path);
        }
        post.setImageUrls(String.join("\n", urls));
        post.setImagePaths(String.join("\n", paths));
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String truncate(String s) {
        return truncate(s, 480);
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
