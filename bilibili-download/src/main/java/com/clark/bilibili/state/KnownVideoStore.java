package com.clark.bilibili.state;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.clark.bilibili.api.dto.SpaceVideoResponse.VideoItem;
import com.clark.bilibili.config.MonitorProperties;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 記錄每個 UP 主「已知的 bvid 清單」，用來比對出新影片。
 * <p>
 * Phase 1 用單一 JSON 檔即可；要換成 SQLite 只需替換這個類別的實作。
 */
@Component
public class KnownVideoStore {

    private static final Logger log = LoggerFactory.getLogger(KnownVideoStore.class);

    private final Path file;
    private final ObjectMapper objectMapper;
    private final Map<String, Set<String>> knownBvids = new LinkedHashMap<>();

    public KnownVideoStore(MonitorProperties properties, ObjectMapper objectMapper) {
        this.file = Path.of(properties.state().file());
        this.objectMapper = objectMapper;
        load();
    }

    /**
     * 比對出尚未記錄過的影片，並將它們加入已知清單後落盤。
     * <p>
     * 首次見到某個 UP 主時只建立基準線、回傳空清單，
     * 否則第一次輪詢就會把整頁舊片全當成新片。
     */
    public synchronized List<VideoItem> recordAndReturnNew(String mid, List<VideoItem> videos) {
        boolean firstRun = !knownBvids.containsKey(mid);
        Set<String> known = knownBvids.computeIfAbsent(mid, key -> new LinkedHashSet<>());

        List<VideoItem> fresh = new ArrayList<>();
        for (VideoItem video : videos) {
            if (known.add(video.bvid()) && !firstRun) {
                fresh.add(video);
            }
        }

        if (firstRun) {
            log.info("UP 主 {} 首次輪詢，建立基準線 {} 部影片（不視為新片）", mid, videos.size());
        }
        if (firstRun || !fresh.isEmpty()) {
            persist();
        }
        return fresh;
    }

    public synchronized int knownCount(String mid) {
        return knownBvids.getOrDefault(mid, Set.of()).size();
    }

    private void load() {
        if (!Files.exists(file)) {
            log.info("狀態檔 {} 不存在，將於首次輪詢後建立", file.toAbsolutePath());
            return;
        }
        try {
            StateFile state = objectMapper.readValue(Files.readString(file), StateFile.class);
            if (state != null && state.uploaders() != null) {
                state.uploaders().forEach((mid, bvids) -> knownBvids.put(mid, new LinkedHashSet<>(bvids)));
            }
            log.info("已從 {} 載入 {} 個 UP 主的已知影片紀錄", file.toAbsolutePath(), knownBvids.size());
        } catch (IOException e) {
            // 狀態檔毀損時不能直接清空重來，否則會把所有舊片重新當成新片
            throw new IllegalStateException("狀態檔 " + file.toAbsolutePath() + " 無法讀取，請人工確認後再啟動", e);
        }
    }

    private void persist() {
        try {
            Map<String, List<String>> snapshot = new LinkedHashMap<>();
            knownBvids.forEach((mid, bvids) -> snapshot.put(mid, new ArrayList<>(bvids)));
            JsonFileStore.writeAtomically(file, new StateFile(Instant.now(), snapshot), objectMapper);
        } catch (IOException e) {
            log.error("寫入狀態檔失敗，下次啟動可能重複偵測：{}", e.getMessage());
        }
    }

    /** 狀態檔格式：mid -> bvid 清單。 */
    private record StateFile(Instant updatedAt, Map<String, List<String>> uploaders) {
    }
}