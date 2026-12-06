package com.twitterhub.service;

import com.twitterhub.dto.FetchedMedia;
import com.twitterhub.dto.FetchedTweet;
import com.twitterhub.entity.CollectionImage;
import com.twitterhub.entity.DownloadStatus;
import com.twitterhub.entity.MediaType;
import com.twitterhub.entity.PhotoCollection;
import com.twitterhub.repository.CollectionImageRepository;
import com.twitterhub.repository.PhotoCollectionRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class VideoAlbumTest {

    private static final Instant LOOKBACK = Instant.now().minus(Duration.ofDays(3000));

    private static FetchedTweet tweet(String id, String text, MediaType... types) {
        FetchedTweet t = new FetchedTweet();
        t.tweetId = id;
        t.text = text;
        t.postedAt = Instant.now().minus(Duration.ofDays(10));
        t.permalink = "https://x.com/azurlane_staff/status/" + id;
        for (MediaType type : types) {
            FetchedMedia m = new FetchedMedia();
            m.type = type;
            m.sourceUrl = type == MediaType.VIDEO
                    ? "https://video.twimg.com/ext_tw_video/1/pu/vid/avc1/1280x720/abc.mp4?tag=12"
                    : "https://pbs.twimg.com/media/x?format=jpg&name=orig";
            t.media.add(m);
        }
        return t;
    }

    private static PhotoCollection videoAlbum() {
        PhotoCollection c = new PhotoCollection();
        c.setSlug("azurlane-video");
        c.setName("碧藍航線影片相簿");
        c.setSourceScreenName("azurlane_staff");
        c.setKeywords("【着せ替え】");
        c.setMediaKind("VIDEO");
        return c;
    }

    @Test
    void 相簿預設收圖片_設VIDEO才收影片() {
        PhotoCollection photo = new PhotoCollection();
        assertEquals(MediaType.PHOTO, photo.wantedMedia());
        photo.setMediaKind("PHOTO");
        assertEquals(MediaType.PHOTO, photo.wantedMedia());
        assertEquals(MediaType.VIDEO, videoAlbum().wantedMedia());
    }

    @Test
    void 影片相簿只認有影片的貼文() {
        List<String> rules = List.of("【着せ替え】");
        assertEquals("【着せ替え】", CollectionSyncService.matchKeyword(
                tweet("1", "【着せ替え】新衣装", MediaType.VIDEO), rules, LOOKBACK, MediaType.VIDEO));
        // 只有圖片的貼文，影片相簿不收
        assertNull(CollectionSyncService.matchKeyword(
                tweet("2", "【着せ替え】新衣装", MediaType.PHOTO), rules, LOOKBACK, MediaType.VIDEO));
        // 沒有關鍵字不收
        assertNull(CollectionSyncService.matchKeyword(
                tweet("3", "メンテナンス", MediaType.VIDEO), rules, LOOKBACK, MediaType.VIDEO));
        // 圖片相簿(預設)不會因為有影片就收
        assertNull(CollectionSyncService.matchKeyword(
                tweet("4", "【着せ替え】新衣装", MediaType.VIDEO), rules, LOOKBACK));
    }

    @Test
    void 影片相簿入庫_只存影片_用影片下載_檔名是mp4() {
        CollectionImageRepository images = mock(CollectionImageRepository.class);
        when(images.findByCollectionIdAndTweetIdIn(any(), anyCollection())).thenReturn(List.of());
        MediaDownloadService downloader = mock(MediaDownloadService.class);
        when(downloader.downloadVideoTo(anyString(), anyString())).thenAnswer(i -> i.getArgument(0));
        when(downloader.fileSize(anyString())).thenReturn(5_000_000L);
        CollectionSyncService service = new CollectionSyncService(mock(PhotoCollectionRepository.class), images,
                mock(GalleryDlClient.class), downloader, mock(XCredentialService.class), mock(AlertWatchdog.class),
                mock(AlertService.class));

        // 一則貼文有圖也有影片：影片相簿只留影片；另一則只有圖片：整則不收
        FetchedTweet mixed = tweet("100", "【着せ替え】新衣装登場", MediaType.PHOTO, MediaType.VIDEO);
        FetchedTweet photoOnly = tweet("200", "【着せ替え】イラスト", MediaType.PHOTO);

        int[] result = service.ingest(videoAlbum(), List.of(mixed, photoOnly), LOOKBACK);

        assertEquals(1, result[0]);   // 新增 1 支
        ArgumentCaptor<CollectionImage> saved = ArgumentCaptor.forClass(CollectionImage.class);
        verify(images, times(1)).save(saved.capture());
        CollectionImage img = saved.getValue();
        assertEquals("100", img.getTweetId());
        assertEquals("collections/azurlane-video/100_0.mp4", img.getLocalPath());
        assertEquals(DownloadStatus.OK, img.getDownloadStatus());
        verify(downloader, never()).downloadTo(anyString(), anyString());   // 沒有走圖片下載
    }
}
