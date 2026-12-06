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
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class FeedSyncServiceTest {

    private static FetchedTweet tweet(String id, String author, String text) {
        FetchedTweet t = new FetchedTweet();
        t.tweetId = id;
        t.authorScreenName = author;
        t.text = text;
        t.postedAt = Instant.parse("2026-10-01T00:00:00Z");
        t.permalink = "https://x.com/" + author + "/status/" + id;
        return t;
    }

    @Test
    void 每天固定時刻_台北23點_不到時間算前一天的() {
        // 台北 2026-10-23 11:40(UTC 03:40)：最近一次該跑的是前一天 23:00 台北 = 前一天 15:00 UTC
        assertEquals(Instant.parse("2026-10-22T15:00:00Z"),
                FeedSyncService.latestScheduledRun(Instant.parse("2026-10-23T03:40:00Z"), 23));
        // 台北 23:05(UTC 15:05)：已過今天的 23:00
        assertEquals(Instant.parse("2026-10-23T15:00:00Z"),
                FeedSyncService.latestScheduledRun(Instant.parse("2026-10-23T15:05:00Z"), 23));
    }

    @Test
    void 只收帳號自己的原創_不收轉推與回覆與別人的貼文() {
        FetchedTweet own = tweet("1", "karpathy", "原創");
        FetchedTweet rt = tweet("2", "karpathy", "RT");
        rt.retweet = true;
        FetchedTweet reply = tweet("3", "karpathy", "回覆");
        reply.inReplyToScreenName = "someone";
        FetchedTweet other = tweet("4", "someone", "別人");
        assertTrue(FeedSyncService.isOwnOriginal(own, "Karpathy"));   // 帳號大小寫不分
        assertFalse(FeedSyncService.isOwnOriginal(rt, "karpathy"));
        assertFalse(FeedSyncService.isOwnOriginal(reply, "karpathy"));
        assertFalse(FeedSyncService.isOwnOriginal(other, "karpathy"));
    }

    @Test
    void 引用推文帶上被引用貼文的內容_被引用的那筆不會當成獨立貼文() {
        FeedPostRepository posts = mock(FeedPostRepository.class);
        FeedAccountRepository accounts = mock(FeedAccountRepository.class);
        when(posts.findByAccountIdAndTweetIdIn(any(), anyCollection())).thenReturn(List.of());
        MediaDownloadService downloader = mock(MediaDownloadService.class);
        when(downloader.downloadTo(anyString(), anyString())).thenReturn("feeds/g/karpathy/10_0.jpg");
        FeedSyncService service = new FeedSyncService(mock(FeedGroupRepository.class), accounts, posts,
                mock(GalleryDlClient.class), downloader, mock(XCredentialService.class), mock(AlertWatchdog.class),
                mock(CollectionSyncService.class), mock(FeedCleanupService.class));

        FetchedTweet main = tweet("10", "karpathy", "我的看法");
        main.quoteId = "99";
        main.likeCount = 123L;
        FetchedMedia photo = new FetchedMedia();
        photo.type = MediaType.PHOTO;
        photo.sourceUrl = "https://pbs.twimg.com/media/abc?format=jpg&name=orig";
        main.media.add(photo);
        FetchedTweet quoted = tweet("99", "someone", "被引用的內容");
        quoted.authorDisplayName = "Some One";
        quoted.quotedBy = "karpathy";

        FeedGroup g = new FeedGroup();
        g.setSlug("g");
        FeedAccount a = new FeedAccount();
        a.setScreenName("karpathy");
        List<FetchedTweet> batch = new ArrayList<>(List.of(main, quoted));

        assertEquals(1, service.ingest(g, a, batch));

        ArgumentCaptor<FeedPost> saved = ArgumentCaptor.forClass(FeedPost.class);
        verify(posts, times(1)).save(saved.capture());
        FeedPost p = saved.getValue();
        assertEquals("10", p.getTweetId());
        assertEquals(123L, p.getLikeCount());
        assertEquals("99", p.getQuotedTweetId());
        assertEquals("someone", p.getQuotedAuthor());
        assertEquals("Some One", p.getQuotedAuthorName());
        assertEquals("被引用的內容", p.getQuotedText());
        assertEquals("feeds/g/karpathy/10_0.jpg", p.getImagePaths());
        assertFalse(p.isHasVideo());
    }

    @Test
    void 影片不下載_只標記有影片() {
        FeedPostRepository posts = mock(FeedPostRepository.class);
        when(posts.findByAccountIdAndTweetIdIn(any(), anyCollection())).thenReturn(List.of());
        MediaDownloadService downloader = mock(MediaDownloadService.class);
        FeedSyncService service = new FeedSyncService(mock(FeedGroupRepository.class), mock(FeedAccountRepository.class),
                posts, mock(GalleryDlClient.class), downloader, mock(XCredentialService.class),
                mock(AlertWatchdog.class), mock(CollectionSyncService.class), mock(FeedCleanupService.class));
        FetchedTweet t = tweet("5", "karpathy", "影片貼文");
        FetchedMedia video = new FetchedMedia();
        video.type = MediaType.VIDEO;
        video.sourceUrl = "https://video.twimg.com/x.mp4";
        t.media.add(video);
        FeedGroup g = new FeedGroup();
        g.setSlug("g");
        FeedAccount a = new FeedAccount();
        a.setScreenName("karpathy");

        service.ingest(g, a, List.of(t));

        ArgumentCaptor<FeedPost> saved = ArgumentCaptor.forClass(FeedPost.class);
        verify(posts).save(saved.capture());
        assertTrue(saved.getValue().isHasVideo());
        assertNull(saved.getValue().getImagePaths());
        verify(downloader, never()).downloadTo(anyString(), anyString());
    }
}
