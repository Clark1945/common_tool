package com.twitterhub.repository;

import com.twitterhub.controller.CollectionController;
import com.twitterhub.entity.CollectionImage;
import com.twitterhub.entity.DownloadStatus;
import com.twitterhub.entity.PhotoCollection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 內文搜尋(LIKE 子字串、大小寫不分、跳脫 % _)的查詢要在真的資料庫(H2)上跑得動。 */
@DataJpaTest
@AutoConfigureTestDatabase
class TextSearchTest {

    @Autowired PhotoCollectionRepository collections;
    @Autowired CollectionImageRepository images;

    PhotoCollection a;
    PhotoCollection b;

    @BeforeEach
    void setUp() {
        a = collection("a");
        b = collection("b");
        image(a, "1", 0, "新衣裝【着せ替え】登場", "2025-01-03T00:00:00Z", DownloadStatus.OK);
        image(a, "1", 1, "新衣裝【着せ替え】登場", "2025-01-03T00:00:00Z", DownloadStatus.OK);
        image(a, "2", 0, "100% 完成 Hello_World", "2025-01-02T00:00:00Z", DownloadStatus.OK);
        image(a, "3", 0, "着せ替え 沒下載好", "2025-01-01T00:00:00Z", DownloadStatus.FAILED);
        image(b, "9", 0, "HELLO from b 着せ替え", "2025-01-04T00:00:00Z", DownloadStatus.OK);
    }

    @Test
    void 相簿內圖片搜尋_子字串且只含下載成功() {
        Page<CollectionImage> r = images.searchImages(a.getId(), DownloadStatus.OK, "着せ替え",
                PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "postedAt")));
        assertEquals(2, r.getTotalElements()); // 貼文 1 的兩張；3 沒下載好、b 的不算
    }

    @Test
    void 大小寫不分() {
        assertEquals(1, images.searchImages(a.getId(), DownloadStatus.OK, "hello",
                PageRequest.of(0, 10)).getTotalElements());
    }

    @Test
    void 空字串等於不限() {
        assertEquals(3, images.searchImages(a.getId(), DownloadStatus.OK, "", PageRequest.of(0, 10)).getTotalElements());
    }

    @Test
    void 百分比與底線視為字面() {
        String pct = CollectionController.likeEscape("100%");
        assertEquals(1, images.searchImages(a.getId(), DownloadStatus.OK, pct, PageRequest.of(0, 10)).getTotalElements());
        String under = CollectionController.likeEscape("o_W");
        assertEquals(1, images.searchImages(a.getId(), DownloadStatus.OK, under, PageRequest.of(0, 10)).getTotalElements());
        // 沒跳脫的話 '%' 會是萬用字元，會把全部都撈出來；跳脫後 "%" 只找得到含百分比符號的那則
        assertEquals(1, images.searchImages(a.getId(), DownloadStatus.OK,
                CollectionController.likeEscape("%"), PageRequest.of(0, 10)).getTotalElements());
    }

    @Test
    void 貼文瀏覽搜尋_一則貼文一筆() {
        Page<String> ids = images.findTweetIdsNewest(a.getId(), DownloadStatus.OK, "", "着せ替え", PageRequest.of(0, 10));
        assertEquals(1, ids.getTotalElements());
        assertEquals("1", ids.getContent().get(0));
    }

    @Test
    void 跨相簿搜尋_新到舊且帶相簿() {
        Page<Object[]> r = images.searchPostsNewest(DownloadStatus.OK, "着せ替え", PageRequest.of(0, 10));
        assertEquals(2, r.getTotalElements());
        assertEquals(b.getId(), r.getContent().get(0)[0]); // b 的貼文 9 比較新
        assertEquals("9", r.getContent().get(0)[1]);
        assertEquals("1", r.getContent().get(1)[1]);

        Page<Object[]> old = images.searchPostsOldest(DownloadStatus.OK, "着せ替え", PageRequest.of(0, 10));
        assertEquals("1", old.getContent().get(0)[1]);
    }

    @Test
    void 跳脫函式() {
        assertEquals("", CollectionController.likeEscape(null));
        assertEquals("a!%b!_c!!", CollectionController.likeEscape("  a%b_c!  "));
        assertEquals(100, CollectionController.likeEscape("x".repeat(300)).length());
    }

    private PhotoCollection collection(String slug) {
        PhotoCollection c = new PhotoCollection();
        c.setSlug(slug);
        c.setName(slug);
        c.setSourceScreenName(slug);
        c.setKeywords("k");
        return collections.save(c);
    }

    private void image(PhotoCollection c, String tweet, int idx, String text, String at, DownloadStatus st) {
        CollectionImage i = new CollectionImage();
        i.setCollection(c);
        i.setTweetId(tweet);
        i.setImageIndex(idx);
        i.setPostedAt(Instant.parse(at));
        i.setText(text);
        i.setPermalink("https://x.com/" + tweet);
        i.setSourceUrl("https://example.com/" + tweet + "/" + idx);
        i.setLocalPath(c.getSlug() + "/" + tweet + "_" + idx + ".jpg");
        i.setDownloadStatus(st);
        images.save(i);
    }
}
