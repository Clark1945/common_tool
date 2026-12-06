package com.twitterhub.service;

import com.twitterhub.entity.MediaType;
import com.twitterhub.dto.FetchedTweet;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GalleryDlClientParseTest {

    private static final String SAMPLE = """
            [[2, {"category": "twitter"}],
             [3, "https://pbs.twimg.com/media/AAA?format=jpg&name=orig",
                 {"tweet_id": 200, "retweet_id": 0, "date": "2026-10-02 11:00:04", "content": "テスト #1",
                  "type": "photo", "num": 1, "count": 2, "width": 1200, "height": 628,
                  "author": {"name": "azurlane_staff"},
                  "favorite_count": 2756, "retweet_count": 404, "reply_count": 13, "quote_count": 34,
                  "view_count": 192303, "bookmark_count": 94,
                  "user": {"name": "azurlane_staff", "profile_image": "https://pbs.twimg.com/profile_images/1/x_normal.jpg"}}],
             [3, "https://pbs.twimg.com/media/BBB?format=png&name=orig",
                 {"tweet_id": 200, "retweet_id": 0, "date": "2026-10-02 11:00:04", "content": "テスト #1",
                  "type": "photo", "num": 2, "count": 2, "width": 800, "height": 800,
                  "author": {"name": "azurlane_staff"}, "user": {"name": "azurlane_staff"}}],
             [3, "https://video.twimg.com/ext_tw_video/1/vid/720x1280/v.mp4",
                 {"tweet_id": 199, "retweet_id": 0, "date": "2026-10-02 10:01:00", "content": "動画",
                  "type": "video", "num": 1, "count": 1, "author": {"name": "azurlane_staff"}, "user": {"name": "azurlane_staff"}}]]
            """;

    @Test
    void groupsFilesByTweetAndKeepsOrder() {
        List<FetchedTweet> tweets = GalleryDlClient.parseDump(SAMPLE, "azurlane_staff");
        assertEquals(2, tweets.size());
        FetchedTweet first = tweets.get(0);
        assertEquals("200", first.tweetId);
        assertEquals(2, first.media.size());
        assertEquals(MediaType.PHOTO, first.media.get(0).type);
        assertEquals(1200, first.media.get(0).width);
        assertEquals(Instant.parse("2026-10-02T11:00:04Z"), first.postedAt);
        assertEquals("https://x.com/azurlane_staff/status/200", first.permalink);
        assertEquals("https://pbs.twimg.com/profile_images/1/x_400x400.jpg", first.timelineOwnerAvatarUrl);
        assertFalse(first.retweet);
        assertEquals(2756L, first.likeCount);
        assertEquals(404L, first.retweetCount);
        assertEquals(192303L, first.viewCount);
        assertEquals(94L, first.bookmarkCount);
        assertNull(tweets.get(1).viewCount); // 來源沒提供的是 null，不是 0
        assertEquals(MediaType.VIDEO, tweets.get(1).media.get(0).type);
    }

    @Test
    void textOnlyTweetAndRetweetAreKept() {
        String json = """
                [[2, {"category": "twitter"}],
                 [2, {"tweet_id": 300, "retweet_id": 0, "date": "2026-10-03 01:00:00", "content": "文字だけ",
                      "count": 0, "author": {"name": "acc"}, "user": {"name": "acc"}}],
                 [2, {"tweet_id": 299, "retweet_id": 150, "date": "2026-10-02 23:00:00", "date_original": "2026-10-01 05:00:00",
                      "content": "RT @other: hello", "count": 1, "author": {"name": "acc"}, "user": {"name": "acc"}}],
                 [3, "https://pbs.twimg.com/media/CCC?format=jpg&name=orig",
                     {"tweet_id": 299, "retweet_id": 150, "date": "2026-10-02 23:00:00", "date_original": "2026-10-01 05:00:00",
                      "content": "RT @other: hello", "type": "photo", "num": 1, "count": 1,
                      "author": {"name": "acc"}, "user": {"name": "acc"}}]]
                """;
        List<FetchedTweet> tweets = GalleryDlClient.parseDump(json, "acc");
        assertEquals(2, tweets.size());
        assertEquals("300", tweets.get(0).tweetId);
        assertTrue(tweets.get(0).media.isEmpty());
        assertEquals("文字だけ", tweets.get(0).text);
        FetchedTweet rt = tweets.get(1);
        assertTrue(rt.retweet);
        assertEquals("150", rt.retweetOfTweetId);
        assertEquals(Instant.parse("2026-10-01T05:00:00Z"), rt.originalCreatedAt);
        assertEquals(1, rt.media.size());
    }

    @Test
    void rateLimitErrorMapsToRateLimited() {
        String json = "[[-1, {\"error\": \"AbortExtraction\", \"message\": \"Rate limit exceeded\"}]]";
        assertThrows(RateLimitedException.class, () -> GalleryDlClient.parseDump(json, "x"));
    }

    @Test
    void authRequiredInJsonErrorIsDetected() {
        String json = "[[-1, {\"error\": \"AuthRequired\", \"message\": \"login\"}]]";
        assertThrows(AuthRequiredException.class, () -> GalleryDlClient.parseDump(json, "x"));
    }

    @Test
    void otherErrorWithNoDataIsFailureNotEmptySuccess() {
        String json = "[[-1, {\"error\": \"NotFoundError\", \"message\": \"user\"}]]";
        GalleryDlException e = assertThrows(GalleryDlException.class, () -> GalleryDlClient.parseDump(json, "x"));
        assertTrue(e.getMessage().contains("NotFoundError"));
    }

    @Test
    void garbageOutputIsFailure() {
        assertThrows(GalleryDlException.class, () -> GalleryDlClient.parseDump("not json", "x"));
    }

    @Test
    void emptyOutputGivesEmptyList() {
        assertTrue(GalleryDlClient.parseDump("", "x").isEmpty());
    }
}
