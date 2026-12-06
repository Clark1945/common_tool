package com.clark.bilibili.api;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.clark.bilibili.config.MonitorProperties;

/**
 * 模擬「重新載入 UP 主空間頁」時瀏覽器會連帶發出的伴隨請求。
 * <p>
 * 真實使用者打開 space 頁面時，前端會在極短時間內打出一整組端點（UP 主資料、粉絲數、
 * 投稿列表……）。我們只孤立地、週期性地打 {@code arc/search} 一個端點 —— 從服務端看，
 * 這個訪問模式跟任何真人都不像，沒有人只會反覆刷同一個 API 而從不載入頁面。
 * <p>
 * <b>刻意不是每次輪詢都發。</b> 真實使用者不會每分鐘重新整理頁面；每輪都帶上伴隨請求，
 * 反而變成「每分鐘完整載入一次頁面」這種同樣不自然的樣式，而且請求數直接翻三倍。
 * 因此改成距離上次造訪超過 {@link #REVISIT_INTERVAL} 才重新造訪一次，其餘輪次只打主請求
 * —— 對應的真實情境是「使用者開著分頁，偶爾回來重新整理」。
 * <p>
 * 所有伴隨請求的失敗都只記 debug log：它們的回應內容我們一概不用，唯一目的是讓流量樣式
 * 更像瀏覽器。讓它們影響主流程等於為了擬真而犧牲可用性，本末倒置。
 */
@Component
public class SpacePageVisit {

    private static final Logger log = LoggerFactory.getLogger(SpacePageVisit.class);

    /** 頁面重新造訪的最短間隔。設得比輪詢間隔長很多，才是「偶爾回來看一下」的樣子。 */
    private static final Duration REVISIT_INTERVAL = Duration.ofMinutes(30);

    private static final String ACC_INFO_PATH = "/x/space/wbi/acc/info";
    private static final String RELATION_STAT_PATH = "/x/relation/stat";

    /** 前端在 space 頁發出這些請求時帶的來源標記，不同頁面各有固定值。 */
    private static final String ACC_INFO_WEB_LOCATION = "1550101";
    private static final String RELATION_STAT_WEB_LOCATION = "333.999";

    private final RestClient restClient;
    private final WbiKeyProvider wbiKeyProvider;
    private final String baseUrl;

    /** 每個 UP 主各自記錄上次造訪時間：分別監控的頁面本來就是分別載入的。 */
    private final Map<String, Instant> lastVisit = new ConcurrentHashMap<>();

    public SpacePageVisit(RestClient bilibiliRestClient, WbiKeyProvider wbiKeyProvider,
                          MonitorProperties properties) {
        this.restClient = bilibiliRestClient;
        this.wbiKeyProvider = wbiKeyProvider;
        this.baseUrl = properties.api().baseUrl();
    }

    /**
     * 距離上次造訪夠久的話，補上一輪頁面載入會有的伴隨請求。
     * <p>
     * 呼叫端不需要處理例外，也不需要理會結果。
     */
    public void visitIfStale(String mid) {
        Instant previous = lastVisit.get(mid);
        if (previous != null && Duration.between(previous, Instant.now()).compareTo(REVISIT_INTERVAL) < 0) {
            return;
        }
        // 先標記再發送：就算這次全部失敗也不該在下一輪立刻重試，
        // 那會在被風控擋住時變成「每輪三個請求」，正好是最不該做的事
        lastVisit.put(mid, Instant.now());

        log.debug("模擬重新載入 [{}] 的空間頁", mid);
        try {
            // 順序與真實頁面載入一致：先要 UP 主基本資料，再要粉絲數
            send("acc/info", accInfoUri(mid), mid);
            send("relation/stat", relationStatUri(mid), mid);
        } catch (RuntimeException e) {
            // 這層接的是簽名取得失敗（URI 還沒組好），與 send 內部的送出失敗分屬兩個階段
            log.debug("伴隨請求未能發出（不影響輪詢）：{}", e.getMessage());
        }
    }

    private void send(String name, URI uri, String mid) {
        try {
            restClient.get()
                    .uri(uri)
                    .header("Referer", "https://space.bilibili.com/%s/video".formatted(mid))
                    .retrieve()
                    // 回應一概不用，狀態碼也不判讀 —— 這裡只在乎「請求有發出去」
                    .onStatus(status -> true, (request, response) -> {
                    })
                    .toBodilessEntity();
        } catch (RuntimeException e) {
            log.debug("伴隨請求 {} 失敗（不影響輪詢）：{}", name, e.getMessage());
        }
    }

    /** acc/info 與 arc/search 同屬 space wbi 系列，一樣要 WBI 簽名。 */
    private URI accInfoUri(String mid) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("mid", mid);
        params.put("platform", "web");
        params.put("web_location", ACC_INFO_WEB_LOCATION);
        String query = WbiSigner.sign(params, wbiKeyProvider.mixinKey(), Instant.now().getEpochSecond());
        return URI.create(baseUrl + ACC_INFO_PATH + "?" + query);
    }

    /** relation/stat 不在 wbi 系列，不需簽名。 */
    private URI relationStatUri(String mid) {
        return URI.create(baseUrl + RELATION_STAT_PATH + "?vmid=" + mid
                + "&web_location=" + RELATION_STAT_WEB_LOCATION);
    }
}
