package com.twitterhub.service;

import com.twitterhub.entity.FeedGroup;
import com.twitterhub.entity.FeedPost;
import com.twitterhub.repository.FeedGroupRepository;
import com.twitterhub.repository.FeedPostRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 追蹤組貼文的保存期限(TTL)：發文超過 retention-days 天的貼文連同下載的圖片一起刪掉。
 * 通訊社、快訊類帳號的量很大，只留最近一段時間。相簿不受影響(相簿是要長期收藏的)。
 * 每天台北 03:30 清一次(避開 23:00 的同步)，啟動時也清一次，電腦當時沒開也不會漏。
 *
 * 另外，量太大的組(設了 dailyLimit)每天只留互動最高的幾則：同步完會整理一次，其餘的連同圖片刪掉。
 * 排名依「觸及」(觀看數；沒有觀看數就用按讚數換算)，並限制同一帳號一天最多留幾則，避免被單一高產量帳號占滿。
 */
@Service
public class FeedCleanupService {

    private static final Logger log = LoggerFactory.getLogger(FeedCleanupService.class);

    private final FeedPostRepository postRepository;
    private final FeedGroupRepository groupRepository;
    private final MediaDownloadService mediaDownloadService;

    /** 貼文保存幾天；0 以下 = 不清理。 */
    @Value("${twitterhub.feed.retention-days:30}")
    private int retentionDays;

    public FeedCleanupService(FeedPostRepository postRepository, FeedGroupRepository groupRepository,
                              MediaDownloadService mediaDownloadService) {
        this.postRepository = postRepository;
        this.groupRepository = groupRepository;
        this.mediaDownloadService = mediaDownloadService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        cleanup();
    }

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Taipei")
    public void scheduled() {
        cleanup();
    }

    /** @return 刪掉的貼文數 */
    public int cleanup() {
        int limited = 0;
        for (FeedGroup g : groupRepository.findAll()) {
            limited += pruneToDailyLimit(g);
        }
        if (retentionDays <= 0) {
            return limited;
        }
        Instant cutoff = Instant.now().minus(Duration.ofDays(retentionDays));
        int posts = 0;
        int files = 0;
        List<FeedPost> batch;
        while (!(batch = postRepository.findTop500ByPostedAtBeforeOrderByPostedAtAsc(cutoff)).isEmpty()) {
            for (FeedPost p : batch) {
                files += deleteImages(p);
            }
            postRepository.deleteAll(batch);
            posts += batch.size();
        }
        if (posts > 0) {
            log.info("追蹤組清理：刪除 {} 天前的貼文 {} 則、圖片 {} 張", retentionDays, posts, files);
        }
        return posts + limited;
    }

    /** 觸及分數：有觀看數就用觀看數；沒有就用按讚數乘 50(貼文大約 2% 的人會按讚)換算成同一個尺度。 */
    static long score(FeedPost p) {
        if (p.getViewCount() != null && p.getViewCount() > 0) {
            return p.getViewCount();
        }
        return p.getLikeCount() == null ? 0 : p.getLikeCount() * 50;
    }

    /**
     * 這個組每天(台北時間)只留互動最高的 dailyLimit 則，同一帳號一天最多留 perAccountLimit 則，其餘刪掉(含圖片)。
     * 沒設上限(0)就不動。
     *
     * @return 刪掉的貼文數
     */
    public int pruneToDailyLimit(FeedGroup g) {
        int daily = g.getDailyLimit();
        if (daily <= 0) {
            return 0;
        }
        List<FeedPost> doomed = selectToDelete(postRepository.findAllByGroup(g.getId()), daily, g.getPerAccountLimit());
        if (doomed.isEmpty()) {
            return 0;
        }
        int files = 0;
        for (FeedPost p : doomed) {
            files += deleteImages(p);
        }
        postRepository.deleteAll(doomed);
        log.info("追蹤組「{}」每天只留互動最高的 {} 則：刪除 {} 則、圖片 {} 張", g.getName(), daily, doomed.size(), files);
        return doomed.size();
    }

    /** 挑出要刪的貼文：每天依分數由高到低留 daily 則(同一帳號最多 perAccount 則；0 = 不限)，其餘都刪。 */
    static List<FeedPost> selectToDelete(List<FeedPost> posts, int daily, int perAccount) {
        Map<LocalDate, List<FeedPost>> byDay = new HashMap<>();
        for (FeedPost p : posts) {
            byDay.computeIfAbsent(p.getPostedAt().atZone(FeedSyncService.TAIPEI).toLocalDate(), d -> new ArrayList<>()).add(p);
        }
        List<FeedPost> doomed = new ArrayList<>();
        for (List<FeedPost> day : byDay.values()) {
            day.sort(Comparator.comparingLong(FeedCleanupService::score).reversed()
                    .thenComparing(FeedPost::getPostedAt, Comparator.reverseOrder()));
            Map<Long, Integer> perAccountCount = new HashMap<>();
            int kept = 0;
            for (FeedPost p : day) {
                int n = perAccountCount.getOrDefault(p.getAccount().getId(), 0);
                boolean accountFull = perAccount > 0 && n >= perAccount;
                if (kept < daily && !accountFull) {
                    kept++;
                    perAccountCount.put(p.getAccount().getId(), n + 1);
                } else {
                    doomed.add(p);
                }
            }
        }
        return doomed;
    }

    private int deleteImages(FeedPost p) {
        int n = 0;
        if (p.getImagePaths() != null) {
            for (String path : p.getImagePaths().split("\n")) {
                // 只刪追蹤組的圖(feeds/ 底下)，相簿的圖在 collections/，不會被這裡誤刪
                if (path.startsWith("feeds/") && mediaDownloadService.deleteFile(path)) {
                    n++;
                }
            }
        }
        return n;
    }
}
