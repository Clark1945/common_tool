package com.clark.bilibili.api;

import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.ResourceAccessException;

import com.clark.bilibili.api.dto.SpaceVideoResponse;
import com.clark.bilibili.config.MonitorProperties;
import com.clark.bilibili.guard.ResponseValidator;
import com.clark.bilibili.guard.ValidationResult;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 呼叫 UP 主空間影片列表 API，並交給 {@link ResponseValidator} 判斷回應是否正常。
 * <p>
 * 這裡刻意不丟例外：任何失敗都轉成 {@link SpaceVideoFetch}，由 Poller 決定退避與否。
 */
@Component
public class BilibiliApiClient implements VideoSource {

    private static final Logger log = LoggerFactory.getLogger(BilibiliApiClient.class);
    private static final String SPACE_VIDEO_PATH = "/x/space/wbi/arc/search";

    /** 只取第一頁最新投稿；新片一定在最前面，抓 30 筆足夠涵蓋兩次輪詢之間的量。 */
    private static final String PAGE_SIZE = "30";

    /** 發出此請求時瀏覽器實際停留的頁面，與 client 的 Origin 同源。 */
    private static final String SPACE_VIDEO_PAGE = "https://space.bilibili.com/%s/video";

    private final RestClient restClient;
    private final WbiKeyProvider wbiKeyProvider;
    private final ResponseValidator validator;
    private final ObjectMapper objectMapper;
    private final SpacePageVisit pageVisit;
    private final String baseUrl;

    public BilibiliApiClient(RestClient bilibiliRestClient,
                             WbiKeyProvider wbiKeyProvider,
                             ResponseValidator validator,
                             ObjectMapper objectMapper,
                             SpacePageVisit pageVisit,
                             MonitorProperties properties) {
        this.restClient = bilibiliRestClient;
        this.wbiKeyProvider = wbiKeyProvider;
        this.validator = validator;
        this.objectMapper = objectMapper;
        this.pageVisit = pageVisit;
        this.baseUrl = properties.api().baseUrl();
    }

    /**
     * 取得指定 UP 主最新一頁投稿，依投稿時間新到舊排序。
     */
    @Override
    public String sourceName() {
        return "web 端";
    }

    @Override
    public SpaceVideoFetch fetchLatestVideos(String mid) {
        // 偶爾補上一輪頁面載入會有的伴隨請求，讓流量樣式不要是「只反覆刷同一個 API」。
        // 內部自行節流與吞例外，這裡不需要判斷或處理
        pageVisit.visitIfStale(mid);

        String signedQuery;
        try {
            signedQuery = buildSignedQuery(mid);
        } catch (RuntimeException e) {
            log.warn("取得 WBI 簽名失敗：{}", e.getMessage());
            wbiKeyProvider.invalidate();
            return SpaceVideoFetch.failed(ValidationResult.rateLimited("簽名取得失敗：" + e.getMessage()));
        }

        ResponseEntity<String> entity;
        try {
            entity = restClient.get()
                    .uri(URI.create(baseUrl + SPACE_VIDEO_PATH + "?" + signedQuery))
                    // 真實情境是使用者正停在該 UP 主的影片頁，Referer 就該是那一頁而非站台根目錄
                    .header("Referer", SPACE_VIDEO_PAGE.formatted(mid))
                    .retrieve()
                    // 交由 validator 統一判讀，這裡不讓任何狀態碼拋例外
                    .onStatus(status -> true, (request, response) -> {
                    })
                    .toEntity(String.class);
        } catch (ResourceAccessException e) {
            // 連線逾時／網路中斷屬於暫時性問題，跟限流一樣先退避再說
            return SpaceVideoFetch.failed(ValidationResult.rateLimited("連線失敗：" + e.getMessage()));
        }

        String body = entity.getBody();
        SpaceVideoResponse parsed = tryParse(body);
        ValidationResult validation = validator.validate(entity.getStatusCode().value(), body, parsed);

        // 這裡刻意不因風控而丟棄簽名 key 或裝置識別。2026-08-15 實測（見 phase-1 文件）顯示：
        // 剛註冊啟用的全新識別在兩分鐘內同樣被擋，而未換識別的那次退避一分鐘後照樣恢復
        // —— 限流看的是 IP 而非裝置，換識別不但無效，還要多打兩個註冊請求、丟掉長期累積的信譽。
        // 恢復靠的是退避，不是新身分。識別的長期失效由 DeviceIdentityStore 的 MAX_AGE 負責。
        if (!validation.isOk()) {
            return SpaceVideoFetch.failed(validation);
        }

        List<SpaceVideoResponse.VideoItem> videos = parsed.data().list().vlist();
        return new SpaceVideoFetch(validation, videos);
    }

    private String buildSignedQuery(String mid) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("mid", mid);
        params.put("ps", PAGE_SIZE);
        params.put("pn", "1");
        params.put("order", "pubdate");
        params.put("platform", "web");
        // dm_* 是 WebGL 指紋參數，少了它們 space 端點會回 -352；必須一起參與簽名
        params.put("dm_img_list", "[]");
        params.put("dm_img_str", BrowserFingerprint.dmImgStr());
        params.put("dm_cover_img_str", BrowserFingerprint.dmCoverImgStr());
        params.put("dm_img_inter", "{\"ds\":[],\"wh\":[0,0,0],\"of\":[0,0,0]}");
        return WbiSigner.sign(params, wbiKeyProvider.mixinKey(), Instant.now().getEpochSecond());
    }

    private SpaceVideoResponse tryParse(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(body, SpaceVideoResponse.class);
        } catch (Exception e) {
            log.debug("回應無法解析為 SpaceVideoResponse：{}", e.getMessage());
            return null;
        }
    }
}
