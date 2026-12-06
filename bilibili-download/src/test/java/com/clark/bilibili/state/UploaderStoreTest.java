package com.clark.bilibili.state;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.clark.bilibili.config.MonitorProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

class UploaderStoreTest {

    @TempDir
    Path tempDir;

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private UploaderStore storeAt(Path stateFile, List<MonitorProperties.Uploader> defaults) {
        MonitorProperties properties = new MonitorProperties(
                defaults,
                new MonitorProperties.Api("https://api.bilibili.com", "ua", "ref", "", Duration.ofSeconds(10)),
                new MonitorProperties.Poll(Duration.ofSeconds(45), Duration.ofSeconds(15)),
                new MonitorProperties.Backoff(Duration.ofMinutes(1), 2, Duration.ofMinutes(30), 5),
                new MonitorProperties.Download("yt-dlp", "", "./downloads"),
                new MonitorProperties.State(stateFile.toString(), tempDir.resolve("buvid.json").toString()),
                new MonitorProperties.Alert(Duration.ofMinutes(30), null));
        return new UploaderStore(properties, objectMapper);
    }

    @Test
    void seedsFromConfiguredDefaultsWhenNoFileExistsYet() {
        UploaderStore store = storeAt(tempDir.resolve("state.json"),
                List.of(new MonitorProperties.Uploader("1", "測試UP")));

        assertThat(store.list()).containsExactly(new MonitorProperties.Uploader("1", "測試UP"));
    }

    @Test
    void addPersistsAndSurvivesReload() {
        Path stateFile = tempDir.resolve("state.json");
        UploaderStore first = storeAt(stateFile, List.of());

        assertThat(first.add(new MonitorProperties.Uploader("123", "新頻道"))).isTrue();

        UploaderStore reloaded = storeAt(stateFile, List.of());
        assertThat(reloaded.list()).containsExactly(new MonitorProperties.Uploader("123", "新頻道"));
    }

    @Test
    void addRejectsDuplicateMid() {
        UploaderStore store = storeAt(tempDir.resolve("state.json"), List.of());
        store.add(new MonitorProperties.Uploader("1", "A"));

        assertThat(store.add(new MonitorProperties.Uploader("1", "改名了"))).isFalse();
        assertThat(store.list()).hasSize(1);
    }

    @Test
    void removePersistsAndSurvivesReload() {
        Path stateFile = tempDir.resolve("state.json");
        UploaderStore first = storeAt(stateFile, List.of(new MonitorProperties.Uploader("1", "A")));

        assertThat(first.remove("1")).isTrue();

        UploaderStore reloaded = storeAt(stateFile, List.of(new MonitorProperties.Uploader("1", "A")));
        // 一旦落過盤，之後就以檔案內容為準，即使 defaults 仍列出這個 mid 也不會被重新加回來
        assertThat(reloaded.list()).isEmpty();
    }

    @Test
    void removeReturnsFalseWhenMidIsNotTracked() {
        UploaderStore store = storeAt(tempDir.resolve("state.json"), List.of());

        assertThat(store.remove("does-not-exist")).isFalse();
    }

    @Test
    void fallsBackToDefaultsWhenFileIsCorrupt() throws Exception {
        Path stateFile = tempDir.resolve("state.json");
        Path uploadersFile = tempDir.resolve("uploaders.json");
        java.nio.file.Files.writeString(uploadersFile, "{ not json");

        UploaderStore store = storeAt(stateFile, List.of(new MonitorProperties.Uploader("9", "備援")));

        assertThat(store.list()).containsExactly(new MonitorProperties.Uploader("9", "備援"));
    }
}
