package com.clark.bilibili.state;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.clark.bilibili.config.MonitorProperties;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 目前追蹤中的 UP 主清單，落盤以支援執行期間新增／移除，且重啟後仍記得。
 * <p>
 * 檔案不存在時（首次啟動，或使用者從未透過管理介面動過名單）以
 * {@code application.yml} 的 {@code monitor.uploaders} 當作初始值 —— 舊有的
 * 設定檔用法完全不受影響，管理介面只是在它之上加了一層「之後還能再改」。
 * <p>
 * 檔案放在 {@code state.file}（{@code known-videos.json}）的同一個目錄下，
 * 不另外開一組設定項，理由與該檔案、{@code buvid.json} 一致：都是這個服務的本地狀態。
 */
@Component
public class UploaderStore {

    private static final Logger log = LoggerFactory.getLogger(UploaderStore.class);

    private final Path file;
    private final ObjectMapper objectMapper;

    /** LinkedHashMap 保留加入順序，讓清單不會每次啟動就洗牌。 */
    private final Map<String, MonitorProperties.Uploader> uploaders = new LinkedHashMap<>();

    public UploaderStore(MonitorProperties properties, ObjectMapper objectMapper) {
        this.file = Path.of(properties.state().file()).toAbsolutePath().resolveSibling("uploaders.json");
        this.objectMapper = objectMapper;
        load(properties.uploaders());
    }

    public synchronized List<MonitorProperties.Uploader> list() {
        return List.copyOf(uploaders.values());
    }

    /** @return false 代表這個 mid 已經在追蹤中，呼叫端不該重複啟動輪詢 */
    public synchronized boolean add(MonitorProperties.Uploader uploader) {
        if (uploaders.containsKey(uploader.mid())) {
            return false;
        }
        uploaders.put(uploader.mid(), uploader);
        persist();
        return true;
    }

    /** @return false 代表本來就沒有在追蹤這個 mid */
    public synchronized boolean remove(String mid) {
        if (uploaders.remove(mid) == null) {
            return false;
        }
        persist();
        return true;
    }

    private void load(List<MonitorProperties.Uploader> defaults) {
        if (!Files.exists(file)) {
            defaults.forEach(u -> uploaders.put(u.mid(), u));
            if (!defaults.isEmpty()) {
                log.info("尚未有 {}，以 application.yml 的 {} 位 UP 主作為初始追蹤名單",
                        file.getFileName(), defaults.size());
            }
            return;
        }
        try {
            StoredFile stored = objectMapper.readValue(Files.readString(file), StoredFile.class);
            if (stored != null && stored.uploaders() != null) {
                stored.uploaders().forEach(u -> uploaders.put(u.mid(), u));
            }
            log.info("已從 {} 載入 {} 位追蹤中的 UP 主", file.toAbsolutePath(), uploaders.size());
        } catch (IOException e) {
            // 與 known-videos.json 不同：這裡只是「追蹤名單」，壞掉就退回設定檔預設值即可，不必拒絕啟動
            log.warn("{} 無法讀取（{}），改用 application.yml 的預設名單", file.toAbsolutePath(), e.getMessage());
            defaults.forEach(u -> uploaders.put(u.mid(), u));
        }
    }

    private void persist() {
        try {
            JsonFileStore.writeAtomically(file, new StoredFile(new ArrayList<>(uploaders.values())), objectMapper);
        } catch (IOException e) {
            log.error("寫入追蹤名單 {} 失敗，重啟後可能退回舊名單：{}", file.toAbsolutePath(), e.getMessage());
        }
    }

    private record StoredFile(List<MonitorProperties.Uploader> uploaders) {
    }
}
