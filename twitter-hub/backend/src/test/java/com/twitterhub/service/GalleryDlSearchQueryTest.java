package com.twitterhub.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GalleryDlSearchQueryTest {

    private static final LocalDate SINCE = LocalDate.of(2020, 1, 1);
    private static final LocalDate UNTIL = LocalDate.of(2020, 1, 11);

    @Test
    void 預設語法不含filter_images() {
        // filter:images 會把 X 沒標好圖片的舊貼文整批濾掉(2020-01-10 的有圖貼文加了搜不到、拿掉就搜到)
        assertEquals("from:azurlane_staff \"【着せ替え】\" -filter:retweets since:2020-01-01 until:2020-01-11",
                GalleryDlClient.buildSearchQuery("azurlane_staff", "【着せ替え】", SINCE, UNTIL,
                        GalleryDlClient.DEFAULT_SEARCH_FILTER, true));
    }

    @Test
    void 仍可明確指定要加filter_images() {
        assertEquals("from:x \"甲\" filter:images since:2020-01-01 until:2020-01-11",
                GalleryDlClient.buildSearchQuery("x", "甲", SINCE, UNTIL, "filter:images", true));
    }

    @Test
    void 可以不加附加條件() {
        assertEquals("from:azurlane_staff \"【着せ替え】\" since:2020-01-01 until:2020-01-11",
                GalleryDlClient.buildSearchQuery("azurlane_staff", "【着せ替え】", SINCE, UNTIL, "NONE", true));
        assertEquals("from:azurlane_staff \"【着せ替え】\" since:2020-01-01 until:2020-01-11",
                GalleryDlClient.buildSearchQuery("azurlane_staff", "【着せ替え】", SINCE, UNTIL, "", true));
    }

    @Test
    void 可以不加引號() {
        assertEquals("from:azurlane_staff 着せ替え -filter:retweets since:2020-01-01 until:2020-01-11",
                GalleryDlClient.buildSearchQuery("azurlane_staff", "着せ替え", SINCE, UNTIL,
                        GalleryDlClient.DEFAULT_SEARCH_FILTER, false));
    }

    @Test
    void 驚嘆號開頭的詞轉成搜尋的排除詞() {
        assertEquals("from:azurlane_staff \"【着せ替え】\" -\"常設実装\" -filter:retweets since:2020-01-01 until:2020-01-11",
                GalleryDlClient.buildSearchQuery("azurlane_staff", "【着せ替え】&&!常設実装", SINCE, UNTIL,
                        GalleryDlClient.DEFAULT_SEARCH_FILTER, true));
    }

    @Test
    void 雙直線連接的選項轉成OR一次搜尋() {
        assertEquals("from:azurlane_staff (\"海の日\" OR \"【改造】\") -filter:retweets since:2020-01-01 until:2020-01-11",
                GalleryDlClient.buildSearchQuery("azurlane_staff", "海の日||【改造】", SINCE, UNTIL,
                        GalleryDlClient.DEFAULT_SEARCH_FILTER, true));
    }

    @Test
    void 追蹤組的搜尋用時間戳記_台北時間一天() {
        java.time.Instant since = java.time.LocalDate.of(2026, 10, 23).atStartOfDay(java.time.ZoneId.of("Asia/Taipei")).toInstant();
        java.time.Instant until = since.plus(java.time.Duration.ofDays(1));
        // 台北 2026-10-23 00:00 = UTC 2026-10-22 16:00 = 1792684800
        assertEquals("from:karpathy -filter:retweets -filter:replies since_time:1792684800 until_time:1792771200",
                GalleryDlClient.buildAccountQuery("karpathy", since, until, GalleryDlClient.DEFAULT_FEED_FILTER));
        assertEquals("from:karpathy since_time:1792684800 until_time:1792771200",
                GalleryDlClient.buildAccountQuery("karpathy", since, until, "NONE"));
    }

    @Test
    void 且規則的每個詞各自處理() {
        assertEquals("from:AKEndfieldJP \"特別スカウト\" \"開催中\" \"提供割合がアップ\" -filter:retweets since:2020-01-01 until:2020-01-11",
                GalleryDlClient.buildSearchQuery("AKEndfieldJP", "特別スカウト&&開催中&&提供割合がアップ", SINCE, UNTIL,
                        GalleryDlClient.DEFAULT_SEARCH_FILTER, true));
        assertEquals("from:x 甲 乙 since:2020-01-01 until:2020-01-11",
                GalleryDlClient.buildSearchQuery("x", "甲&&乙", SINCE, UNTIL, "NONE", false));
    }
}
