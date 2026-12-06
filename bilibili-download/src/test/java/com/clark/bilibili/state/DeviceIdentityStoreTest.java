package com.clark.bilibili.state;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.clark.bilibili.api.DeviceIdentity;
import com.clark.bilibili.config.MonitorProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

class DeviceIdentityStoreTest {

    @TempDir
    Path tempDir;

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private DeviceIdentityStore storeAt(Path file) {
        MonitorProperties properties = new MonitorProperties(
                List.of(),
                new MonitorProperties.Api("https://api.bilibili.com", "ua", "ref", "", Duration.ofSeconds(10)),
                new MonitorProperties.Poll(Duration.ofSeconds(45), Duration.ofSeconds(15)),
                new MonitorProperties.Backoff(Duration.ofMinutes(1), 2, Duration.ofMinutes(30), 5),
                new MonitorProperties.Download("yt-dlp", "", "./downloads"),
                new MonitorProperties.State("./data/known-videos.json", file.toString()),
                new MonitorProperties.Alert(Duration.ofMinutes(30), null));
        return new DeviceIdentityStore(properties, objectMapper);
    }

    private static DeviceIdentity identity(Instant obtainedAt) {
        return new DeviceIdentity("BUVID3VALUE", "BUVID4VALUE", 1786000000L, "ABCD-1234infoc",
                "0123456789abcdef0123456789abcdef", obtainedAt);
    }

    @Test
    void returnsEmptyWhenFileMissing() {
        assertThat(storeAt(tempDir.resolve("absent.json")).load()).isEmpty();
    }

    @Test
    void roundTripsIdentityThroughFile() {
        Path file = tempDir.resolve("buvid.json");
        DeviceIdentity saved = identity(Instant.now().truncatedTo(ChronoUnit.SECONDS));

        storeAt(file).save(saved);

        assertThat(storeAt(file).load()).contains(saved);
    }

    @Test
    void createsParentDirectories() {
        Path file = tempDir.resolve("nested").resolve("buvid.json");

        storeAt(file).save(identity(Instant.now()));

        assertThat(Files.exists(file)).isTrue();
    }

    /** 超齡的識別要主動放棄，才有辦法在被標記時自動脫困而不必人工刪檔。 */
    @Test
    void discardsIdentityOlderThanMaxAge() {
        Path file = tempDir.resolve("buvid.json");
        storeAt(file).save(identity(Instant.now().minus(31, ChronoUnit.DAYS)));

        assertThat(storeAt(file).load()).isEmpty();
    }

    /** 弄丟裝置識別的代價很小，毀損時應該重新註冊而不是拒絕啟動。 */
    @Test
    void returnsEmptyForCorruptFile() throws Exception {
        Path file = tempDir.resolve("buvid.json");
        Files.writeString(file, "{ not json");

        assertThat(storeAt(file).load()).isEmpty();
    }

    @Test
    void cookieFragmentCarriesEveryDeviceCookie() {
        assertThat(identity(Instant.now()).cookieFragment())
                .isEqualTo("buvid3=BUVID3VALUE; buvid4=BUVID4VALUE; b_nut=1786000000; _uuid=ABCD-1234infoc"
                        + "; buvid_fp=0123456789abcdef0123456789abcdef");
    }

    /**
     * buvid_fp 這個欄位加入前存下的識別反序列化後會是 null。
     * 帶一個 {@code buvid_fp=null} 比不帶更可疑，因此舊識別必須維持原本的四個 cookie。
     */
    @Test
    void omitsBuvidFpForIdentitiesSavedBeforeTheFieldExisted() {
        DeviceIdentity legacy = new DeviceIdentity("BUVID3VALUE", "BUVID4VALUE", 1786000000L, "ABCD-1234infoc",
                null, Instant.now());

        assertThat(legacy.cookieFragment())
                .isEqualTo("buvid3=BUVID3VALUE; buvid4=BUVID4VALUE; b_nut=1786000000; _uuid=ABCD-1234infoc")
                .doesNotContain("buvid_fp");
    }
}
