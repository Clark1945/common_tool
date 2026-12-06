package com.clark.bilibili.state;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.clark.bilibili.api.dto.SpaceVideoResponse.VideoItem;
import com.clark.bilibili.config.MonitorProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

class KnownVideoStoreTest {

    @TempDir
    Path tempDir;

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private KnownVideoStore storeAt(Path file) {
        MonitorProperties properties = new MonitorProperties(
                List.of(),
                new MonitorProperties.Api("https://api.bilibili.com", "ua", "ref", "", Duration.ofSeconds(10)),
                new MonitorProperties.Poll(Duration.ofSeconds(45), Duration.ofSeconds(15)),
                new MonitorProperties.Backoff(Duration.ofMinutes(1), 2, Duration.ofMinutes(30), 5),
                new MonitorProperties.Download("yt-dlp", "", "./downloads"),
                new MonitorProperties.State(file.toString(), tempDir.resolve("buvid.json").toString()),
                new MonitorProperties.Alert(Duration.ofMinutes(30), null));
        return new KnownVideoStore(properties, objectMapper);
    }

    private static VideoItem video(String bvid) {
        return new VideoItem(bvid, 1L, "標題-" + bvid, 1700000000L, "01:00", "up");
    }

    @Test
    void firstRunEstablishesBaselineWithoutReportingNewVideos() {
        KnownVideoStore store = storeAt(tempDir.resolve("state.json"));

        List<VideoItem> fresh = store.recordAndReturnNew("1", List.of(video("BV1"), video("BV2")));

        assertThat(fresh).isEmpty();
        assertThat(store.knownCount("1")).isEqualTo(2);
    }

    @Test
    void reportsOnlyPreviouslyUnseenVideos() {
        KnownVideoStore store = storeAt(tempDir.resolve("state.json"));
        store.recordAndReturnNew("1", List.of(video("BV1")));

        List<VideoItem> fresh = store.recordAndReturnNew("1", List.of(video("BV2"), video("BV1")));

        assertThat(fresh).extracting(VideoItem::bvid).containsExactly("BV2");
    }

    @Test
    void doesNotReportSameVideoTwice() {
        KnownVideoStore store = storeAt(tempDir.resolve("state.json"));
        store.recordAndReturnNew("1", List.of(video("BV1")));
        store.recordAndReturnNew("1", List.of(video("BV2"), video("BV1")));

        assertThat(store.recordAndReturnNew("1", List.of(video("BV2"), video("BV1")))).isEmpty();
    }

    @Test
    void keepsUploadersIsolated() {
        KnownVideoStore store = storeAt(tempDir.resolve("state.json"));
        store.recordAndReturnNew("1", List.of(video("BV1")));

        // 另一個 UP 主即使剛好也有 BV1，仍屬於它自己的首次基準線
        assertThat(store.recordAndReturnNew("2", List.of(video("BV1")))).isEmpty();
        assertThat(store.knownCount("2")).isEqualTo(1);
    }

    @Test
    void survivesRestartWithoutReplayingKnownVideos() {
        Path file = tempDir.resolve("nested").resolve("state.json");
        KnownVideoStore first = storeAt(file);
        first.recordAndReturnNew("1", List.of(video("BV1")));
        first.recordAndReturnNew("1", List.of(video("BV2"), video("BV1")));

        KnownVideoStore reloaded = storeAt(file);

        assertThat(Files.exists(file)).isTrue();
        assertThat(reloaded.knownCount("1")).isEqualTo(2);
        assertThat(reloaded.recordAndReturnNew("1", List.of(video("BV2"), video("BV1")))).isEmpty();
    }

    @Test
    void reportsNewVideoAfterRestart() {
        Path file = tempDir.resolve("state.json");
        storeAt(file).recordAndReturnNew("1", List.of(video("BV1")));

        List<VideoItem> fresh = storeAt(file).recordAndReturnNew("1", List.of(video("BV9"), video("BV1")));

        assertThat(fresh).extracting(VideoItem::bvid).containsExactly("BV9");
    }
}
