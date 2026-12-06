package com.twitterhub.service;

import com.twitterhub.entity.MediaType;
import com.twitterhub.entity.DownloadStatus;
import com.twitterhub.entity.CollectionImage;
import com.twitterhub.entity.PhotoCollection;
import com.twitterhub.repository.CollectionImageRepository;
import com.twitterhub.repository.PhotoCollectionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class CollectionRetryDownloadsTest {

    private CollectionImageRepository images;
    private MediaDownloadService downloader;
    private CollectionSyncService service;
    private PhotoCollection collection;

    @BeforeEach
    void setUp() {
        images = mock(CollectionImageRepository.class);
        downloader = mock(MediaDownloadService.class);
        service = new CollectionSyncService(mock(PhotoCollectionRepository.class), images,
                mock(GalleryDlClient.class), downloader, mock(XCredentialService.class),
                mock(AlertWatchdog.class), mock(AlertService.class));
        collection = new PhotoCollection();
        collection.setSlug("azurlane");
        ReflectionTestUtils.setField(collection, "id", 7L);
    }

    private CollectionImage failedImage(String tweetId, int idx) {
        CollectionImage img = new CollectionImage();
        img.setCollection(collection);
        img.setTweetId(tweetId);
        img.setImageIndex(idx);
        img.setSourceUrl("https://pbs.twimg.com/media/" + tweetId + "?format=png&name=orig");
        img.setDownloadStatus(DownloadStatus.FAILED);
        return img;
    }

    private void givenFailed(List<CollectionImage> failed) {
        when(images.findByCollectionIdAndDownloadStatus(eq(7L), eq(DownloadStatus.FAILED), any(Pageable.class)))
                .thenReturn(new PageImpl<>(failed));
        when(images.findByCollectionIdAndDownloadStatus(eq(7L), eq(DownloadStatus.PENDING), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
    }

    @Test
    void 補下載成功的標為完成並記錄路徑() {
        CollectionImage img = failedImage("111", 0);
        givenFailed(List.of(img));
        when(downloader.downloadTo(eq("collections/azurlane/111_0.png"), anyString()))
                .thenReturn("collections/azurlane/111_0.png");
        when(downloader.fileSize("collections/azurlane/111_0.png")).thenReturn(4096L);
        when(images.countByCollectionIdAndDownloadStatus(eq(7L), any())).thenReturn(0L);

        int remaining = service.retryFailedDownloads(collection);

        assertEquals(0, remaining);
        assertEquals(DownloadStatus.OK, img.getDownloadStatus());
        assertEquals("collections/azurlane/111_0.png", img.getLocalPath());
        assertEquals(4096L, img.getFileSizeBytes());
        verify(images).save(img);
    }

    @Test
    void 連續失敗三張就先停_不繼續白等() {
        List<CollectionImage> failed = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            failed.add(failedImage("20" + i, 0));
        }
        givenFailed(failed);
        when(downloader.downloadTo(anyString(), anyString())).thenReturn(null);   // 圖片伺服器當下不通
        when(images.countByCollectionIdAndDownloadStatus(eq(7L), eq(DownloadStatus.FAILED))).thenReturn(6L);
        when(images.countByCollectionIdAndDownloadStatus(eq(7L), eq(DownloadStatus.PENDING))).thenReturn(0L);

        int remaining = service.retryFailedDownloads(collection);

        assertEquals(6, remaining);
        verify(downloader, times(3)).downloadTo(anyString(), anyString());   // 只試 3 張就停
        verify(images, never()).save(any());
        failed.forEach(i -> assertEquals(DownloadStatus.FAILED, i.getDownloadStatus()));
    }

    @Test
    void 入庫時連續三張下載失敗_剩下的不再逐張等_全部標為失敗存起來() {
        collection.setKeywords("コーデ紹介");
        com.twitterhub.dto.FetchedTweet t = new com.twitterhub.dto.FetchedTweet();
        t.tweetId = "900";
        t.text = "コーデ紹介";
        t.postedAt = java.time.Instant.now();
        for (int i = 0; i < 6; i++) {
            com.twitterhub.dto.FetchedMedia m = new com.twitterhub.dto.FetchedMedia();
            m.type = MediaType.PHOTO;
            m.sourceUrl = "https://pbs.twimg.com/media/X" + i + "?format=jpg&name=orig";
            t.media.add(m);
        }
        when(downloader.downloadTo(anyString(), anyString())).thenReturn(null);   // 圖片伺服器當下不通
        java.util.List<CollectionImage> saved = new ArrayList<>();
        when(images.save(any(CollectionImage.class))).thenAnswer(inv -> {
            saved.add(inv.getArgument(0));
            return inv.getArgument(0);
        });

        int[] counts = service.ingest(collection, List.of(t), java.time.Instant.now().minus(java.time.Duration.ofDays(1)));

        verify(downloader, times(3)).downloadTo(anyString(), anyString());   // 只實際嘗試 3 張，沒有 6 張 × 120 秒
        assertEquals(6, saved.size(), "6 張都要存進資料庫，之後才補得回來");
        saved.forEach(i -> assertEquals(DownloadStatus.FAILED, i.getDownloadStatus()));
        assertEquals(6, counts[2]);   // 失敗數
        assertEquals(0, counts[0]);   // 新增成功數
    }

    @Test
    void 入庫時中途成功一張會讓連續失敗歸零_不會誤跳過後面的() {
        collection.setKeywords("コーデ紹介");
        com.twitterhub.dto.FetchedTweet t = new com.twitterhub.dto.FetchedTweet();
        t.tweetId = "901";
        t.text = "コーデ紹介";
        t.postedAt = java.time.Instant.now();
        for (int i = 0; i < 5; i++) {
            com.twitterhub.dto.FetchedMedia m = new com.twitterhub.dto.FetchedMedia();
            m.type = MediaType.PHOTO;
            m.sourceUrl = "https://pbs.twimg.com/media/Y" + i + "?format=jpg&name=orig";
            t.media.add(m);
        }
        // 失敗、失敗、成功、失敗、失敗：連續失敗最多 2，五張都要嘗試
        when(downloader.downloadTo(contains("_0."), anyString())).thenReturn(null);
        when(downloader.downloadTo(contains("_1."), anyString())).thenReturn(null);
        when(downloader.downloadTo(contains("_2."), anyString())).thenReturn("collections/azurlane/901_2.jpg");
        when(downloader.downloadTo(contains("_3."), anyString())).thenReturn(null);
        when(downloader.downloadTo(contains("_4."), anyString())).thenReturn(null);
        when(downloader.fileSize(anyString())).thenReturn(1L);

        service.ingest(collection, List.of(t), java.time.Instant.now().minus(java.time.Duration.ofDays(1)));

        verify(downloader, times(5)).downloadTo(anyString(), anyString());
    }

    @Test
    void 成功會把連續失敗的計數歸零() {
        CollectionImage a = failedImage("301", 0);
        CollectionImage b = failedImage("302", 0);
        CollectionImage c = failedImage("303", 0);
        CollectionImage d = failedImage("304", 0);
        givenFailed(List.of(a, b, c, d));
        // 失敗、失敗、成功、失敗：連續失敗最多 2，不會觸發「連續 3 次就停」，四張都會試
        when(downloader.downloadTo(contains("301"), anyString())).thenReturn(null);
        when(downloader.downloadTo(contains("302"), anyString())).thenReturn(null);
        when(downloader.downloadTo(contains("303"), anyString())).thenReturn("collections/azurlane/303_0.png");
        when(downloader.downloadTo(contains("304"), anyString())).thenReturn(null);
        when(downloader.fileSize(anyString())).thenReturn(1L);
        when(images.countByCollectionIdAndDownloadStatus(eq(7L), any())).thenReturn(1L, 0L);

        service.retryFailedDownloads(collection);

        verify(downloader, times(4)).downloadTo(anyString(), anyString());
        assertEquals(DownloadStatus.OK, c.getDownloadStatus());
    }
}
