package com.clark.bilibili.state;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.clark.bilibili.api.DeviceIdentity;
import com.clark.bilibili.config.MonitorProperties;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 把裝置識別存到本地，讓服務重啟後沿用同一組 buvid。
 * <p>
 * 與 {@link KnownVideoStore} 的取捨相反：狀態檔毀損時這裡選擇「重新註冊一組」而非拒絕啟動。
 * 弄丟裝置識別只是退回到第一次造訪的狀態，代價遠小於弄丟已知影片清單。
 */
@Component
public class DeviceIdentityStore {

    private static final Logger log = LoggerFactory.getLogger(DeviceIdentityStore.class);

    /**
     * 超過這個歲數就重新註冊一組。
     * <p>
     * 真實瀏覽器的 buvid 可以活好幾年，設 30 天純粹是留一條自動脫困的路：
     * 萬一這組識別被標記了，不必靠人工刪檔才能恢復。
     */
    private static final Duration MAX_AGE = Duration.ofDays(30);

    private final Path file;
    private final ObjectMapper objectMapper;

    public DeviceIdentityStore(MonitorProperties properties, ObjectMapper objectMapper) {
        this.file = Path.of(properties.state().buvidFile());
        this.objectMapper = objectMapper;
    }

    /** 讀取先前存下的裝置識別；不存在、讀不動或太舊時回傳空值。 */
    public synchronized Optional<DeviceIdentity> load() {
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        try {
            DeviceIdentity identity = objectMapper.readValue(Files.readString(file), DeviceIdentity.class);
            if (identity == null || identity.buvid3() == null || identity.obtainedAt() == null) {
                log.warn("裝置識別檔 {} 內容不完整，將重新註冊一組", file.toAbsolutePath());
                return Optional.empty();
            }
            if (Duration.between(identity.obtainedAt(), Instant.now()).compareTo(MAX_AGE) > 0) {
                log.info("裝置識別已超過 {} 天，重新註冊一組", MAX_AGE.toDays());
                return Optional.empty();
            }
            return Optional.of(identity);
        } catch (IOException e) {
            log.warn("裝置識別檔 {} 無法讀取（{}），將重新註冊一組", file.toAbsolutePath(), e.getMessage());
            return Optional.empty();
        }
    }

    public synchronized void save(DeviceIdentity identity) {
        try {
            JsonFileStore.writeAtomically(file, identity, objectMapper);
            log.info("裝置識別已存入 {}", file.toAbsolutePath());
        } catch (IOException e) {
            // 存不下來只是下次重啟要重新註冊，不值得中斷服務
            log.warn("寫入裝置識別檔失敗，重啟後將重新註冊：{}", e.getMessage());
        }
    }
}
