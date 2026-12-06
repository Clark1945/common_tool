package com.twitterhub.controller;

import com.twitterhub.entity.DownloadStatus;
import com.twitterhub.entity.CollectionImage;
import com.twitterhub.entity.PhotoCollection;
import com.twitterhub.repository.CollectionImageRepository;
import com.twitterhub.repository.PhotoCollectionRepository;
import com.twitterhub.service.CollectionSyncService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 相簿 API。整組都需要登入(官方素材只給自己看)，見 SecurityConfig 的 anyRequest().authenticated()。 */
@RestController
public class CollectionController {

    public record CollectionResponse(String slug, String name, String sourceScreenName, List<String> keywords,
                                     long imageCount, String coverUrl, boolean syncing, boolean backfillDone,
                                     Instant lastSyncAt, String lastSyncStatus, String lastSyncError) {
    }

    public record ImageResponse(Long id, String url, Integer width, Integer height, Instant postedAt,
                                String text, String permalink, String matchedKeyword) {
    }

    private final PhotoCollectionRepository collectionRepository;
    private final CollectionImageRepository imageRepository;
    private final CollectionSyncService syncService;

    public CollectionController(PhotoCollectionRepository collectionRepository,
                                CollectionImageRepository imageRepository,
                                CollectionSyncService syncService) {
        this.collectionRepository = collectionRepository;
        this.imageRepository = imageRepository;
        this.syncService = syncService;
    }

    @GetMapping("/api/collections")
    public List<CollectionResponse> list() {
        return collectionRepository.findAll(Sort.by("id")).stream().map(this::toResponse).toList();
    }

    @GetMapping("/api/collections/{slug}")
    public CollectionResponse get(@PathVariable String slug) {
        return toResponse(find(slug));
    }

    @GetMapping("/api/collections/{slug}/images")
    public Page<ImageResponse> images(@PathVariable String slug,
                                      @RequestParam(defaultValue = "0") int page,
                                      @RequestParam(defaultValue = "40") int size,
                                      @RequestParam(defaultValue = "newest") String sort,
                                      @RequestParam(defaultValue = "") String q) {
        PhotoCollection c = find(slug);
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100), sortFor(sort));
        String term = likeEscape(q);
        if (term.isEmpty()) {
            return imageRepository.findByCollectionIdAndDownloadStatus(c.getId(), DownloadStatus.OK, pageable)
                    .map(this::toImage);
        }
        return imageRepository.searchImages(c.getId(), DownloadStatus.OK, term, pageable).map(this::toImage);
    }

    /** 搜尋字串：去頭尾空白、最長 100 字，並把 LIKE 的萬用字元跳脫掉(用 '!' 當跳脫字元)，使用者輸入的 % _ 就是字面。 */
    public static String likeEscape(String q) {
        if (q == null) return "";
        String t = q.trim();
        if (t.length() > 100) t = t.substring(0, 100);
        return t.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    public record SearchPostResponse(String collectionSlug, String collectionName, String tweetId, Instant postedAt,
                                     String text, String permalink, List<ImageResponse> images) {
    }

    /** 跨相簿搜尋：用貼文內文找，一則貼文一筆，附上它屬於哪一本相簿。q 空白回 400。 */
    @GetMapping("/api/search")
    public Page<SearchPostResponse> search(@RequestParam String q,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "20") int size,
                                           @RequestParam(defaultValue = "newest") String sort) {
        String term = likeEscape(q);
        if (term.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "請輸入搜尋文字");
        }
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 50));
        Page<Object[]> keys = switch (sort) {
            case "newest" -> imageRepository.searchPostsNewest(DownloadStatus.OK, term, pageable);
            case "oldest" -> imageRepository.searchPostsOldest(DownloadStatus.OK, term, pageable);
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支援的排序: " + sort);
        };
        List<String> tweetIds = keys.getContent().stream().map(k -> (String) k[1]).distinct().toList();
        Map<Long, PhotoCollection> collections = collectionRepository
                .findAllById(keys.getContent().stream().map(k -> (Long) k[0]).distinct().toList()).stream()
                .collect(Collectors.toMap(PhotoCollection::getId, c -> c));
        // 同一則貼文可能同時在不同相簿，所以用「相簿 id + tweetId」分組
        Map<String, List<CollectionImage>> byPost = tweetIds.isEmpty() ? Map.of() : imageRepository
                .findByTweetIdIn(tweetIds).stream()
                .filter(i -> i.getDownloadStatus() == DownloadStatus.OK)
                .sorted(Comparator.comparingInt(CollectionImage::getImageIndex))
                .collect(Collectors.groupingBy(i -> i.getCollection().getId() + ":" + i.getTweetId()));
        return keys.map(k -> {
            PhotoCollection c = collections.get((Long) k[0]);
            List<CollectionImage> list = byPost.getOrDefault(k[0] + ":" + k[1], List.of());
            CollectionImage first = list.get(0);
            return new SearchPostResponse(c.getSlug(), c.getName(), (String) k[1], first.getPostedAt(), first.getText(),
                    first.getPermalink(), list.stream().map(this::toImage).toList());
        });
    }

    public record PostResponse(String tweetId, Instant postedAt, String text, String permalink, String matchedKeyword,
                               List<ImageResponse> images) {
    }

    /** 貼文瀏覽模式：一則貼文一筆(圖 + 內文 + 命中的關鍵字)，拿來對照文字精化關鍵字。keyword 空 = 不限。 */
    @GetMapping("/api/collections/{slug}/posts")
    public Page<PostResponse> posts(@PathVariable String slug,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "20") int size,
                                    @RequestParam(defaultValue = "newest") String sort,
                                    @RequestParam(defaultValue = "") String keyword,
                                    @RequestParam(defaultValue = "") String q) {
        PhotoCollection c = find(slug);
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 50));
        String term = likeEscape(q);
        Page<String> ids = switch (sort) {
            case "newest" -> imageRepository.findTweetIdsNewest(c.getId(), DownloadStatus.OK, keyword, term, pageable);
            case "oldest" -> imageRepository.findTweetIdsOldest(c.getId(), DownloadStatus.OK, keyword, term, pageable);
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支援的排序: " + sort);
        };
        Map<String, List<CollectionImage>> byTweet = imageRepository
                .findByCollectionIdAndTweetIdIn(c.getId(), ids.getContent()).stream()
                .filter(i -> i.getDownloadStatus() == DownloadStatus.OK)
                .sorted(Comparator.comparingInt(CollectionImage::getImageIndex))
                .collect(Collectors.groupingBy(CollectionImage::getTweetId));
        return ids.map(id -> {
            List<CollectionImage> list = byTweet.getOrDefault(id, List.of());
            CollectionImage first = list.get(0);
            return new PostResponse(id, first.getPostedAt(), first.getText(), first.getPermalink(),
                    first.getMatchedKeyword(), list.stream().map(this::toImage).toList());
        });
    }

    /**
     * 圖片排序：newest = 發文時間新到舊(預設)、oldest = 舊到新。
     * 同一則貼文的多張圖維持原本的圖片順序，最後用 id 當穩定的第三排序，翻頁才不會重複或漏掉。
     */
    static Sort sortFor(String sort) {
        Sort.Direction timeDirection = switch (sort) {
            case "newest" -> Sort.Direction.DESC;
            case "oldest" -> Sort.Direction.ASC;
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支援的排序: " + sort);
        };
        return Sort.by(timeDirection, "postedAt").and(Sort.by(Sort.Direction.ASC, "imageIndex", "id"));
    }

    /** 立即同步這本相簿(背景執行，第一次回補兩年要幾分鐘)；full=true 重掃整個回溯期；已經在跑回 409。 */
    @PostMapping("/api/collections/{slug}/sync")
    public ResponseEntity<Void> sync(@PathVariable String slug, @RequestParam(defaultValue = "false") boolean full) {
        PhotoCollection c = find(slug);
        if (!syncService.syncAsync(c.getId(), full)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "這本相簿正在同步中");
        }
        return ResponseEntity.accepted().build();
    }

    private PhotoCollection find(String slug) {
        return collectionRepository.findBySlug(slug)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到相簿: " + slug));
    }

    private CollectionResponse toResponse(PhotoCollection c) {
        long count = imageRepository.countByCollectionIdAndDownloadStatus(c.getId(), DownloadStatus.OK);
        String cover = imageRepository.findByCollectionIdAndDownloadStatus(c.getId(), DownloadStatus.OK,
                        PageRequest.of(0, 1, Sort.by(Sort.Direction.DESC, "postedAt")))
                .stream().findFirst().map(i -> "/media/" + i.getLocalPath()).orElse(null);
        return new CollectionResponse(c.getSlug(), c.getName(), c.getSourceScreenName(), c.keywordList(), count, cover,
                syncService.isRunning(c.getId()), c.isBackfillDone(), c.getLastSyncAt(),
                c.getLastSyncStatus() == null ? null : c.getLastSyncStatus().name(), c.getLastSyncError());
    }

    private ImageResponse toImage(CollectionImage i) {
        return new ImageResponse(i.getId(), "/media/" + i.getLocalPath(), i.getWidth(), i.getHeight(),
                i.getPostedAt(), i.getText(), i.getPermalink(), i.getMatchedKeyword());
    }
}
