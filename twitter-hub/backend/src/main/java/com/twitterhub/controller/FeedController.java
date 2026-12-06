package com.twitterhub.controller;

import com.twitterhub.entity.FeedAccount;
import com.twitterhub.entity.FeedGroup;
import com.twitterhub.entity.FeedPost;
import com.twitterhub.repository.FeedAccountRepository;
import com.twitterhub.repository.FeedGroupRepository;
import com.twitterhub.repository.FeedPostRepository;
import com.twitterhub.service.FeedSyncService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** 追蹤組 API(用推特的樣子瀏覽帳號的貼文)。整組都需要登入，見 SecurityConfig 的 anyRequest().authenticated()。 */
@RestController
public class FeedController {

    public record AccountResponse(String screenName, String displayName, String avatarUrl, long postCount,
                                  String coveredUntil) {
    }

    public record GroupResponse(String slug, String name, int lookbackDays, boolean wordLookup, int dailyLimit,
                                long postCount,
                                List<AccountResponse> accounts, boolean syncing, Instant lastSyncAt,
                                String lastSyncStatus, String lastSyncError) {
    }

    public record QuotedResponse(String tweetId, String author, String authorName, String text, String permalink) {
    }

    public record PostResponse(String tweetId, String screenName, String displayName, String avatarUrl,
                               Instant postedAt, String text, String permalink,
                               Long likeCount, Long retweetCount, Long replyCount, Long quoteCount,
                               Long viewCount, Long bookmarkCount,
                               List<String> images, boolean hasVideo, QuotedResponse quoted) {
    }

    private final FeedGroupRepository groupRepository;
    private final FeedAccountRepository accountRepository;
    private final FeedPostRepository postRepository;
    private final FeedSyncService syncService;

    public FeedController(FeedGroupRepository groupRepository, FeedAccountRepository accountRepository,
                          FeedPostRepository postRepository, FeedSyncService syncService) {
        this.groupRepository = groupRepository;
        this.accountRepository = accountRepository;
        this.postRepository = postRepository;
        this.syncService = syncService;
    }

    @GetMapping("/api/feeds")
    public List<GroupResponse> list() {
        return groupRepository.findAll(Sort.by("id")).stream().map(this::toGroup).toList();
    }

    @GetMapping("/api/feeds/{slug}")
    public GroupResponse get(@PathVariable String slug) {
        return toGroup(find(slug));
    }

    /** account = 帳號(不含 @)，空 = 組內全部；依發文時間新到舊。 */
    @GetMapping("/api/feeds/{slug}/posts")
    public Page<PostResponse> posts(@PathVariable String slug,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "20") int size,
                                    @RequestParam(defaultValue = "") String account) {
        FeedGroup g = find(slug);
        long accountId = 0L;
        if (!account.isBlank()) {
            accountId = accountRepository.findByGroupIdOrderByIdAsc(g.getId()).stream()
                    .filter(a -> a.getScreenName().equalsIgnoreCase(account.strip()))
                    .map(FeedAccount::getId).findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "組內沒有這個帳號: " + account));
        }
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 50));
        return postRepository.findPage(g.getId(), accountId, pageable).map(this::toPost);
    }

    /** 立即同步這個組(背景執行)；已經在跑回 409。 */
    @PostMapping("/api/feeds/{slug}/sync")
    public ResponseEntity<Void> sync(@PathVariable String slug) {
        FeedGroup g = find(slug);
        if (!syncService.syncAsync(g.getId(), true)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "這個追蹤組正在同步中");
        }
        return ResponseEntity.accepted().build();
    }

    private FeedGroup find(String slug) {
        return groupRepository.findBySlug(slug)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到追蹤組: " + slug));
    }

    private GroupResponse toGroup(FeedGroup g) {
        List<AccountResponse> accounts = new ArrayList<>();
        for (FeedAccount a : accountRepository.findByGroupIdOrderByIdAsc(g.getId())) {
            accounts.add(new AccountResponse(a.getScreenName(), a.getDisplayName(), a.getAvatarUrl(),
                    postRepository.countByAccountId(a.getId()),
                    a.getCoveredUntil() == null ? null : a.getCoveredUntil().toString()));
        }
        return new GroupResponse(g.getSlug(), g.getName(), g.getLookbackDays(), g.isWordLookup(), g.getDailyLimit(),
                postRepository.countByGroup(g.getId()),
                accounts, syncService.isRunning(g.getId()), g.getLastSyncAt(),
                g.getLastSyncStatus() == null ? null : g.getLastSyncStatus().name(), g.getLastSyncError());
    }

    private PostResponse toPost(FeedPost p) {
        List<String> images = new ArrayList<>();
        if (p.getImagePaths() != null) {
            for (String path : p.getImagePaths().split("\n", -1)) {
                if (!path.isEmpty()) {
                    images.add("/media/" + path);
                }
            }
        }
        QuotedResponse quoted = p.getQuotedTweetId() == null ? null
                : new QuotedResponse(p.getQuotedTweetId(), p.getQuotedAuthor(), p.getQuotedAuthorName(),
                p.getQuotedText(), p.getQuotedPermalink());
        FeedAccount a = p.getAccount();
        return new PostResponse(p.getTweetId(), a.getScreenName(), a.getDisplayName(), a.getAvatarUrl(),
                p.getPostedAt(), p.getText(), p.getPermalink(), p.getLikeCount(), p.getRetweetCount(),
                p.getReplyCount(), p.getQuoteCount(), p.getViewCount(), p.getBookmarkCount(),
                images, p.isHasVideo(), quoted);
    }
}
