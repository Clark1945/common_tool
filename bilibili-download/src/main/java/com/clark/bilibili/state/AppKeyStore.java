package com.clark.bilibili.state;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.clark.bilibili.config.MonitorProperties;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * app 端簽名用的 appkey / appsec，可在執行期間手動更新並落盤。
 * <p>
 * 這兩個值原本是寫死在 {@code AppApiClient} 裡的逆向常數，而 B站隨時可能停用它們
 * （見 {@code FallbackVideoSource} 的主來源冷卻機制）。停用當下要能立刻換一組新的，
 * 不必重新編譯、部署整個 jar —— 因此獨立成可落盤、可透過 API 更新的狀態。
 * <p>
 * 檔案不存在或內容不完整時退回內建預設值，讓服務在從未手動設定過的情況下也能直接跑，
 * 與 {@code AppApiClient} 原本硬編碼常數時的行為完全一致。
 */
@Component
public class AppKeyStore {

    private static final Logger log = LoggerFactory.getLogger(AppKeyStore.class);

    /**
     * Android 版的 appkey / appsec 內建預設值，是社群公開整理多年的值。
     * 刻意用最普通的這組：能取得高畫質播放位址的 key（例如 TV 端那組）被盯得比較緊，
     * 而讀投稿列表沒必要提高被停用的機率。
     */
    static final String DEFAULT_APPKEY = "1d8b6e7d45233436";
    static final String DEFAULT_APPSEC = "560c52ccd288fed045859ed18bffd973";

    private final Path file;
    private final ObjectMapper objectMapper;

    private volatile Stored current;

    public record Stored(String appkey, String appsec, Instant updatedAt) {
    }

    public AppKeyStore(MonitorProperties properties, ObjectMapper objectMapper) {
        this.file = Path.of(properties.state().file()).toAbsolutePath().resolveSibling("app-key.json");
        this.objectMapper = objectMapper;
        this.current = load();
    }

    public String appkey() {
        return current.appkey();
    }

    public String appsec() {
        return current.appsec();
    }

    public Instant updatedAt() {
        return current.updatedAt();
    }

    /** 目前是否為手動設定過的值（而非內建預設），給管理介面顯示用。 */
    public boolean isCustom() {
        return !(DEFAULT_APPKEY.equals(current.appkey()) && DEFAULT_APPSEC.equals(current.appsec()));
    }

    public synchronized void update(String appkey, String appsec) {
        Stored next = new Stored(appkey.trim(), appsec.trim(), Instant.now());
        persist(next);
        current = next;
        log.info("已手動更新 appkey");
    }

    public synchronized void reset() {
        Stored defaults = new Stored(DEFAULT_APPKEY, DEFAULT_APPSEC, Instant.now());
        persist(defaults);
        current = defaults;
        log.info("已將 appkey 重設為內建預設值");
    }

    private Stored load() {
        if (!Files.exists(file)) {
            return new Stored(DEFAULT_APPKEY, DEFAULT_APPSEC, null);
        }
        try {
            Stored stored = objectMapper.readValue(Files.readString(file), Stored.class);
            if (stored == null || !StringUtils.hasText(stored.appkey()) || !StringUtils.hasText(stored.appsec())) {
                log.warn("{} 內容不完整，改用內建預設 appkey", file.toAbsolutePath());
                return new Stored(DEFAULT_APPKEY, DEFAULT_APPSEC, null);
            }
            log.info("已從 {} 載入手動設定的 appkey", file.toAbsolutePath());
            return stored;
        } catch (IOException e) {
            log.warn("{} 無法讀取（{}），改用內建預設 appkey", file.toAbsolutePath(), e.getMessage());
            return new Stored(DEFAULT_APPKEY, DEFAULT_APPSEC, null);
        }
    }

    private void persist(Stored value) {
        try {
            JsonFileStore.writeAtomically(file, value, objectMapper);
        } catch (IOException e) {
            log.error("寫入 appkey 設定檔失敗，重啟後將遺失這次更新：{}", e.getMessage());
        }
    }
}
