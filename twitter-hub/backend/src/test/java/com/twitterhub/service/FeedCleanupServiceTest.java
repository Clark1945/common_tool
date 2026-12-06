package com.twitterhub.service;

import com.twitterhub.entity.FeedPost;
import com.twitterhub.repository.FeedPostRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class FeedCleanupServiceTest {

    private static FeedPost post(String paths) {
        FeedPost p = new FeedPost();
        p.setTweetId("1");
        p.setPostedAt(Instant.parse("2026-01-01T00:00:00Z"));
        p.setImagePaths(paths);
        return p;
    }

    @Test
    void 過期貼文連同追蹤組的圖片一起刪_相簿的圖不碰() {
        FeedPostRepository posts = mock(FeedPostRepository.class);
        MediaDownloadService media = mock(MediaDownloadService.class);
        when(media.deleteFile(anyString())).thenReturn(true);
        FeedPost old = post("feeds/g/a/1_0.jpg\n\ncollections/x/2_0.jpg");
        when(posts.findTop500ByPostedAtBeforeOrderByPostedAtAsc(any())).thenReturn(List.of(old)).thenReturn(List.of());
        FeedCleanupService service = new FeedCleanupService(posts, mock(com.twitterhub.repository.FeedGroupRepository.class), media);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "retentionDays", 30);

        assertEquals(1, service.cleanup());

        verify(media).deleteFile("feeds/g/a/1_0.jpg");
        verify(media, never()).deleteFile("collections/x/2_0.jpg");
        verify(posts).deleteAll(List.of(old));
    }

    @Test
    void 保存天數設0或負數就不清理() {
        FeedPostRepository posts = mock(FeedPostRepository.class);
        FeedCleanupService service = new FeedCleanupService(posts, mock(com.twitterhub.repository.FeedGroupRepository.class), mock(MediaDownloadService.class));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "retentionDays", 0);

        assertEquals(0, service.cleanup());

        verifyNoInteractions(posts);
    }

    private static FeedPost scored(long id, long accountId, String at, Long views) {
        com.twitterhub.entity.FeedAccount a = new com.twitterhub.entity.FeedAccount();
        org.springframework.test.util.ReflectionTestUtils.setField(a, "id", accountId);
        FeedPost p = new FeedPost();
        org.springframework.test.util.ReflectionTestUtils.setField(p, "id", id);
        p.setAccount(a);
        p.setTweetId("t" + id);
        p.setPostedAt(Instant.parse(at));
        p.setViewCount(views);
        return p;
    }

    @Test
    void 每天只留互動最高的幾則_同一帳號有上限_台北時間分天() {
        // 台北 10-23 的貼文：兩個帳號，帳號 1 有三則高觸及，每天留 3 則、每帳號最多 2 則
        FeedPost a1 = scored(1, 1, "2026-10-23T01:00:00Z", 900L);
        FeedPost a2 = scored(2, 1, "2026-10-23T02:00:00Z", 800L);
        FeedPost a3 = scored(3, 1, "2026-10-23T03:00:00Z", 700L);   // 帳號 1 已滿 2 則，要刪
        FeedPost b1 = scored(4, 2, "2026-10-23T04:00:00Z", 100L);
        FeedPost b2 = scored(5, 2, "2026-10-23T05:00:00Z", 50L);    // 超過每天 3 則，要刪
        // 台北 10-24 的貼文(UTC 10-23 16:30 起已經是台北隔天)：只有一則，不受前一天影響
        FeedPost next = scored(6, 1, "2026-10-23T16:30:00Z", 1L);

        List<FeedPost> doomed = FeedCleanupService.selectToDelete(List.of(a1, a2, a3, b1, b2, next), 3, 2);

        assertEquals(List.of("t3", "t5"), doomed.stream().map(FeedPost::getTweetId).sorted().toList());
    }

    @Test
    void 沒有觀看數就用按讚數換算() {
        FeedPost p = scored(1, 1, "2026-10-23T01:00:00Z", null);
        p.setLikeCount(10L);
        assertEquals(500, FeedCleanupService.score(p));
        p.setViewCount(1234L);
        assertEquals(1234, FeedCleanupService.score(p));
    }
}
