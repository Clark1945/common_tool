package com.clark.bilibili.api;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

/**
 * 一次性探針：同樣的請求連打數次，記錄每次的 HTTP 狀態，用來分辨 412 的成因。
 * <p>
 * 起因是 2026-08-15 的診斷出現矛盾結果 —— 正式流程回 412，緊接著的原始請求卻回 200
 * 並拿到完整資料。兩者的 cookie、簽名、參數完全相同，因此「識別失效」與「IP 被封」
 * 都已被推翻，剩下三種可能，這支探針就是要區分它們：
 * <ul>
 *   <li>412 與 200 交錯出現 → WAF 的機率性抽查</li>
 *   <li>前幾次成功、之後轉 412 → 頻率限制，與請求數有關</li>
 *   <li>全部 412 → 仍有未知的固定成因</li>
 * </ul>
 * 預設不執行。要跑的話：
 * <pre>
 * mvn test -Dtest=RateLimitProbeTest -DfailIfNoSpecifiedTests=false -Dprobe.mid=&lt;mid&gt;
 * </pre>
 */
@SpringBootTest
@EnabledIfSystemProperty(named = "probe.mid", matches = "\\d+")
class RateLimitProbeTest {

    private static final Path REPORT = Path.of("target", "rate-limit-probe.txt");
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");

    /** 打幾次、間隔多久。間隔刻意比正式輪詢密，才能在可接受的時間內看出模式。 */
    private static final int ROUNDS = 6;
    private static final long INTERVAL_MILLIS = 15_000;

    @Autowired
    private RestClient bilibiliRestClient;

    @Autowired
    private WbiKeyProvider wbiKeyProvider;

    @Test
    void probeRepeatedRequests() throws Exception {
        String mid = System.getProperty("probe.mid");
        StringBuilder report = new StringBuilder("mid=").append(mid)
                .append("　共 ").append(ROUNDS).append(" 次，間隔 ").append(INTERVAL_MILLIS / 1000).append(" 秒\n\n");

        for (int round = 1; round <= ROUNDS; round++) {
            if (round > 1) {
                Thread.sleep(INTERVAL_MILLIS);
            }
            report.append('#').append(round).append("  ").append(LocalTime.now().format(CLOCK)).append("  ");
            try {
                ResponseEntity<String> response = rawSpaceRequest(mid);
                report.append("HTTP ").append(response.getStatusCode().value())
                        .append("  ").append(summarize(response.getBody())).append('\n');
            } catch (RuntimeException e) {
                report.append("請求失敗：").append(e).append('\n');
            }
        }

        Files.createDirectories(REPORT.getParent());
        Files.writeString(REPORT, report, StandardCharsets.UTF_8);
    }

    /** 與 {@link BilibiliApiClient#fetchLatestVideos} 相同的簽名與參數，但不做判讀。 */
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

    /** 成功的回應有 26KB，全記下來沒意義；只要能認出是資料還是攔截頁即可。 */
    private static String summarize(String body) {
        if (body == null || body.isBlank()) {
            return "(空回應)";
        }
        String oneLine = body.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= 200 ? oneLine : oneLine.substring(0, 200) + "…（共 " + body.length() + " 字元）";
    }
}
