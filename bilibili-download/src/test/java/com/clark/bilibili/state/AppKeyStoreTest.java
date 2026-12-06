package com.clark.bilibili.state;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.clark.bilibili.config.MonitorProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

class AppKeyStoreTest {

    @TempDir
    Path tempDir;

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private AppKeyStore storeAt(Path stateFile) {
        MonitorProperties properties = new MonitorProperties(
                List.of(),
                new MonitorProperties.Api("https://api.bilibili.com", "ua", "ref", "", Duration.ofSeconds(10)),
                new MonitorProperties.Poll(Duration.ofSeconds(45), Duration.ofSeconds(15)),
                new MonitorProperties.Backoff(Duration.ofMinutes(1), 2, Duration.ofMinutes(30), 5),
                new MonitorProperties.Download("yt-dlp", "", "./downloads"),
                new MonitorProperties.State(stateFile.toString(), tempDir.resolve("buvid.json").toString()),
                new MonitorProperties.Alert(Duration.ofMinutes(30), null));
        return new AppKeyStore(properties, objectMapper);
    }

    @Test
    void usesBuiltInDefaultsWhenNeverConfigured() {
        AppKeyStore store = storeAt(tempDir.resolve("state.json"));

        assertThat(store.appkey()).isEqualTo(AppKeyStore.DEFAULT_APPKEY);
        assertThat(store.appsec()).isEqualTo(AppKeyStore.DEFAULT_APPSEC);
        assertThat(store.isCustom()).isFalse();
        assertThat(store.updatedAt()).isNull();
    }

    @Test
    void updatePersistsAndSurvivesReload() {
        Path stateFile = tempDir.resolve("state.json");
        AppKeyStore first = storeAt(stateFile);

        first.update("newkey", "newsec");

        assertThat(first.isCustom()).isTrue();
        assertThat(first.updatedAt()).isNotNull();

        AppKeyStore reloaded = storeAt(stateFile);
        assertThat(reloaded.appkey()).isEqualTo("newkey");
        assertThat(reloaded.appsec()).isEqualTo("newsec");
        assertThat(reloaded.isCustom()).isTrue();
    }

    @Test
    void trimsWhitespaceOnUpdate() {
        AppKeyStore store = storeAt(tempDir.resolve("state.json"));

        store.update("  spaced-key  ", "  spaced-sec  ");

        assertThat(store.appkey()).isEqualTo("spaced-key");
        assertThat(store.appsec()).isEqualTo("spaced-sec");
    }

    @Test
    void resetReturnsToBuiltInDefaults() {
        Path stateFile = tempDir.resolve("state.json");
        AppKeyStore store = storeAt(stateFile);
        store.update("custom", "custom-sec");

        store.reset();

        assertThat(store.appkey()).isEqualTo(AppKeyStore.DEFAULT_APPKEY);
        assertThat(store.isCustom()).isFalse();
        // 重設本身也是一次落盤，重新載入後不會退回先前手動設定的值
        assertThat(storeAt(stateFile).appkey()).isEqualTo(AppKeyStore.DEFAULT_APPKEY);
    }

    @Test
    void fallsBackToDefaultsWhenFileIsCorrupt() throws Exception {
        Path stateFile = tempDir.resolve("state.json");
        Path appKeyFile = tempDir.resolve("app-key.json");
        Files.writeString(appKeyFile, "{ not json");

        AppKeyStore store = storeAt(stateFile);

        assertThat(store.appkey()).isEqualTo(AppKeyStore.DEFAULT_APPKEY);
        assertThat(store.appsec()).isEqualTo(AppKeyStore.DEFAULT_APPSEC);
    }

    @Test
    void fallsBackToDefaultsWhenFileHasBlankFields() throws Exception {
        Path stateFile = tempDir.resolve("state.json");
        Path appKeyFile = tempDir.resolve("app-key.json");
        Files.writeString(appKeyFile, "{\"appkey\":\"\",\"appsec\":\"\",\"updatedAt\":null}");

        AppKeyStore store = storeAt(stateFile);

        assertThat(store.appkey()).isEqualTo(AppKeyStore.DEFAULT_APPKEY);
    }
}
