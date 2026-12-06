package com.twitterhub.service;

import com.twitterhub.entity.MediaType;
import com.twitterhub.dto.FetchedMedia;
import com.twitterhub.dto.FetchedTweet;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CollectionSyncServiceTest {

    private static final List<String> KEYWORDS = List.of("描き下ろしイラスト", "お祝いイラスト", "壁紙配布");
    private static final Instant LOOKBACK = Instant.now().minus(Duration.ofDays(730));

    private static FetchedTweet tweet(String text, MediaType... types) {
        FetchedTweet t = new FetchedTweet();
        t.tweetId = "1";
        t.text = text;
        t.postedAt = Instant.now().minus(Duration.ofDays(10));
        for (MediaType type : types) {
            FetchedMedia m = new FetchedMedia();
            m.type = type;
            m.sourceUrl = "https://pbs.twimg.com/media/x?format=jpg&name=orig";
            t.media.add(m);
        }
        return t;
    }

    @Test
    void 內文含任一關鍵字且有圖就收() {
        assertEquals("描き下ろしイラスト", CollectionSyncService.matchKeyword(
                tweet("新衣装の描き下ろしイラストを公開！", MediaType.PHOTO), KEYWORDS, LOOKBACK));
        assertEquals("お祝いイラスト", CollectionSyncService.matchKeyword(
                tweet("100万DL お祝いイラスト", MediaType.PHOTO), KEYWORDS, LOOKBACK));
        assertEquals("壁紙配布", CollectionSyncService.matchKeyword(
                tweet("壁紙配布のお知らせ", MediaType.PHOTO), KEYWORDS, LOOKBACK));
    }

    @Test
    void 沒命中關鍵字不收() {
        assertNull(CollectionSyncService.matchKeyword(
                tweet("本日のメンテナンスについて", MediaType.PHOTO), KEYWORDS, LOOKBACK));
    }

    @Test
    void 只有影片或沒有媒體不收() {
        assertNull(CollectionSyncService.matchKeyword(
                tweet("描き下ろしイラスト", MediaType.VIDEO), KEYWORDS, LOOKBACK));
        assertNull(CollectionSyncService.matchKeyword(
                tweet("描き下ろしイラスト", MediaType.ANIMATED_GIF), KEYWORDS, LOOKBACK));
        assertNull(CollectionSyncService.matchKeyword(tweet("描き下ろしイラスト"), KEYWORDS, LOOKBACK));
    }

    @Test
    void 圖片和影片並存時該貼文會收_影片之後在寫入時略過() {
        assertNotNull(CollectionSyncService.matchKeyword(
                tweet("描き下ろしイラスト", MediaType.PHOTO, MediaType.VIDEO), KEYWORDS, LOOKBACK));
    }

    @Test
    void 轉推與回覆不收() {
        FetchedTweet rt = tweet("描き下ろしイラスト", MediaType.PHOTO);
        rt.retweet = true;
        assertNull(CollectionSyncService.matchKeyword(rt, KEYWORDS, LOOKBACK));

        FetchedTweet reply = tweet("描き下ろしイラスト", MediaType.PHOTO);
        reply.inReplyToScreenName = "someone";
        assertNull(CollectionSyncService.matchKeyword(reply, KEYWORDS, LOOKBACK));
    }

    @Test
    void 超過回溯期限不收() {
        FetchedTweet old = tweet("描き下ろしイラスト", MediaType.PHOTO);
        old.postedAt = LOOKBACK.minus(Duration.ofDays(1));
        assertNull(CollectionSyncService.matchKeyword(old, KEYWORDS, LOOKBACK));
    }

    @Test
    void 規則內用且連接時_所有詞都要含才收() {
        List<String> rules = List.of("特別スカウト&&開催中&&提供割合がアップ");
        assertEquals("特別スカウト&&開催中&&提供割合がアップ", CollectionSyncService.matchKeyword(
                tweet("▼//特別スカウト 開催中！ ピックアップ提供割合がアップ", MediaType.PHOTO), rules, LOOKBACK));
        // 缺任何一個詞都不收
        assertNull(CollectionSyncService.matchKeyword(
                tweet("▼//特別スカウト 開催中！", MediaType.PHOTO), rules, LOOKBACK));
        assertNull(CollectionSyncService.matchKeyword(
                tweet("特別スカウト 提供割合がアップ", MediaType.PHOTO), rules, LOOKBACK));
        assertNull(CollectionSyncService.matchKeyword(
                tweet("開催中 提供割合がアップ", MediaType.PHOTO), rules, LOOKBACK));
    }

    @Test
    void 多條規則之間是或() {
        List<String> rules = List.of("甲&&乙", "丙");
        assertNotNull(CollectionSyncService.matchKeyword(tweet("甲乙", MediaType.PHOTO), rules, LOOKBACK));
        assertNotNull(CollectionSyncService.matchKeyword(tweet("丙", MediaType.PHOTO), rules, LOOKBACK));
        assertNull(CollectionSyncService.matchKeyword(tweet("甲", MediaType.PHOTO), rules, LOOKBACK));
    }

    @Test
    void 驚嘆號開頭的詞是排除詞_內文含它就不收() {
        List<String> rules = List.of("【着せ替え】&&!常設実装");
        assertNotNull(CollectionSyncService.matchKeyword(tweet("【着せ替え】販売中", MediaType.PHOTO), rules, LOOKBACK));
        assertNull(CollectionSyncService.matchKeyword(tweet("【着せ替え】常設実装予定", MediaType.PHOTO), rules, LOOKBACK));
        assertNull(CollectionSyncService.matchKeyword(tweet("販売中", MediaType.PHOTO), rules, LOOKBACK));
        assertNull(CollectionSyncService.matchKeyword(tweet("常設実装", MediaType.PHOTO), List.of("!常設実装"), LOOKBACK));
    }

    @Test
    void 雙直線連接的選項符合任一個就收_命中的是整條規則() {
        List<String> rules = List.of("【艦船紹介】", "海の日||【改造】");
        assertEquals("海の日||【改造】", CollectionSyncService.matchKeyword(tweet("海の日です", MediaType.PHOTO), rules, LOOKBACK));
        assertEquals("海の日||【改造】", CollectionSyncService.matchKeyword(tweet("【改造】実装", MediaType.PHOTO), rules, LOOKBACK));
        assertNull(CollectionSyncService.matchKeyword(tweet("山の日", MediaType.PHOTO), rules, LOOKBACK));
    }

    @Test
    void 固定起算日優先於回溯天數_且是台北時間的當天零點() {
        com.twitterhub.entity.PhotoCollection c = new com.twitterhub.entity.PhotoCollection();
        c.setLookbackDays(30);
        Instant now = Instant.parse("2026-10-18T05:00:00Z");
        // 沒設固定起算日：現在往前 30 天
        assertEquals(now.minus(Duration.ofDays(30)), CollectionSyncService.lookbackStart(c, now));
        // 設了：台北 2026-01-01 00:00 = UTC 2025-12-31 16:00，不隨 now 滑動
        c.setFixedSince(java.time.LocalDate.of(2026, 1, 1));
        assertEquals(Instant.parse("2025-12-31T16:00:00Z"), CollectionSyncService.lookbackStart(c, now));
        assertEquals(Instant.parse("2025-12-31T16:00:00Z"),
                CollectionSyncService.lookbackStart(c, now.plus(Duration.ofDays(200))));
    }

    @Test
    void 碧藍航線的八條規則任一個符合就收() {
        List<String> rules = List.of("【艦船紹介】", "【お知らせ】", "【着せ替え】", "【スポーツの日】",
                "【予告】次回メンテナンス後", "【記念イラスト】", "只今メンテナンスは終了しました！", "【ケッコン】");
        assertEquals("【着せ替え】", CollectionSyncService.matchKeyword(
                tweet("【着せ替え】新衣装が登場！", MediaType.PHOTO), rules, LOOKBACK));
        assertEquals("只今メンテナンスは終了しました！", CollectionSyncService.matchKeyword(
                tweet("只今メンテナンスは終了しました！ご協力ありがとうございました。", MediaType.PHOTO), rules, LOOKBACK));
        // 【予告】只有「次回メンテナンス後」連在一起才算
        assertNull(CollectionSyncService.matchKeyword(
                tweet("【予告】新イベント開催", MediaType.PHOTO), rules, LOOKBACK));
    }

    @Test
    void 副檔名從format參數取得() {
        assertEquals("jpg", CollectionSyncService.extensionOf("https://pbs.twimg.com/media/A?format=jpg&name=orig"));
        assertEquals("png", CollectionSyncService.extensionOf("https://pbs.twimg.com/media/A?format=png&name=orig"));
        assertEquals("jpg", CollectionSyncService.extensionOf("https://pbs.twimg.com/media/A"));
        assertEquals("png", CollectionSyncService.extensionOf("https://pbs.twimg.com/media/A.png"));
    }
}
