package com.clark.bilibili.api;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

import com.clark.bilibili.api.dto.SpaceVideoResponse.VideoItem;

/**
 * 對真實 B站 API 的連線診斷，走的是正式的 {@link BilibiliApiClient}，
 * 因此 cookie、標頭、簽名都是實際上線時的那一套。
 * <p>
 * 預設不執行（會發出真實請求）。要跑的話指定 mid：
 * <pre>
 * mvn test -Dtest=ApiDiagnosticsTest -DfailIfNoSpecifiedTests=false -Ddiagnostic.mid=946974
 * </pre>
 * 完整報告（含原始回應）會寫到 {@code target/api-diagnostics.txt}，
 * 用檔案而非 console 是因為 Windows console 的 codepage 會把中文回應變成亂碼。
 */
@SpringBootTest
@EnabledIfSystemProperty(named = "diagnostic.mid", matches = "\\d+")
class ApiDiagnosticsTest {

    private static final Logger log = LoggerFactory.getLogger(ApiDiagnosticsTest.class);
    private static final Path REPORT = Path.of("target", "api-diagnostics.txt");

    @Autowired
    private BilibiliApiClient apiClient;

    @Autowired
    private RestClient bilibiliRestClient;

    @Autowired
    private WbiKeyProvider wbiKeyProvider;

    @Test
    void reportSpaceApiReachability() throws Exception {
        String mid = System.getProperty("diagnostic.mid");
        StringBuilder report = new StringBuilder();

        // 先看正式流程的判定
        SpaceVideoFetch fetch = apiClient.fetchLatestVideos(mid);
        report.append("mid=").append(mid).append('\n')
                .append("判定=").append(fetch.validation().health()).append('\n')
                .append("原因=").append(fetch.validation().reason()).append('\n')
                .append("取得影片=").append(fetch.videos().size()).append(" 部\n");

        List<VideoItem> videos = fetch.videos();
        videos.stream().limit(5).forEach(video ->
                report.append("  ").append(video.bvid()).append(" 《").append(video.title()).append("》\n"));

        // 出問題時才追加一次原始請求把 B站真正回了什麼記下來。
        // 正常時不多打這一次 —— 診斷本身就不該變成觸發風控的原因。
        if (!fetch.validation().isOk()) {
            report.append("\n--- 原始回應 ---\n");
            try {
                ResponseEntity<String> raw = rawSpaceRequest(mid);
                report.append("HTTP ").append(raw.getStatusCode().value()).append('\n')
                        .append("Content-Type: ").append(raw.getHeaders().getContentType()).append('\n')
                        .append("Body:\n").append(truncate(raw.getBody())).append('\n');
            } catch (RuntimeException e) {
                report.append("原始請求失敗：").append(e).append('\n');
            }
        }

        Files.createDirectories(REPORT.getParent());
        Files.writeString(REPORT, report, StandardCharsets.UTF_8);
        log.info("診斷報告已寫入 {}", REPORT.toAbsolutePath());
    }

    /** 與 {@link BilibiliApiClient} 相同的簽名與參數，但不做任何判讀，直接回傳原始回應。 */
    private ResponseEntity<String> rawSpaceRequest(String mid) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("mid", mid);
        params.put("ps", "30");
        params.put("pn", "1");
        params.put("order", "pubdate");
        params.put("platform", "web");
        params.put("dm_img_list", "[]");
        params.put("dm_img_str", BrowserFingerprint.dmImgStr());
        params.put("dm_cover_img_str", BrowserFingerprint.dmCoverImgStr());
        params.put("dm_img_inter", "{\"ds\":[],\"wh\":[0,0,0],\"of\":[0,0,0]}");
        String query = WbiSigner.sign(params, wbiKeyProvider.mixinKey(), Instant.now().getEpochSecond());

        return bilibiliRestClient.get()
                .uri(URI.create("https://api.bilibili.com/x/space/wbi/arc/search?" + query))
                .retrieve()
                .onStatus(status -> true, (request, response) -> {
                })
                .toEntity(String.class);
    }

    private static String truncate(String body) {
        if (body == null) {
            return "(空)";
        }
        return body.length() <= 2000 ? body : body.substring(0, 2000) + "…（已截斷，共 " + body.length() + " 字元）";
    }
}
