package com.clark.bilibili.api;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import com.clark.bilibili.api.dto.AppSpaceResponse;
import com.clark.bilibili.api.dto.SpaceVideoResponse.VideoItem;
import com.clark.bilibili.config.MonitorProperties;
import com.clark.bilibili.guard.ResponseValidator;
import com.clark.bilibili.guard.ValidationResult;
import com.clark.bilibili.state.AppKeyStore;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 透過 app 端 API 取得 UP 主投稿，是預設的主要來源。
 * <p>
 * 2026-08-15 實測，同樣的 1 分鐘間隔跑 30 分鐘：web 端 {@code arc/search} 是 5 成功 / 9 被擋
 * 且第 10 分鐘後全滅，app 端 {@code archive/cursor} 則是 33 次全通；另加 4 秒間隔連打 20 次
 * 也全通。兩者顯然不是同一套判定。
 * <p>
 * 除了通過率，這條路在維護上也單純得多 —— <b>不需要</b> WBI 簽名、buvid 註冊與啟用、
 * 瀏覽器指紋、{@code dm_*} WebGL 參數、Client Hints、Referer 同源。只要 appkey 加一次 md5。
 * <p>
 * <b>但它有一個 web 端沒有的風險</b>：appkey / appsec 是逆向而來的公開常數，B站隨時可以
 * 停用。因此 {@link FallbackVideoSource} 會在這條路失效時退回 web 端 —— 那套雖然麻煩，
 * 走的卻是真實瀏覽器本來就會做的事，不依賴任何外流憑證。
 * <p>
 * appkey / appsec 本身不再寫死於此，而是每次簽名都向 {@link AppKeyStore} 取值 ——
 * 停用發生時才能透過 {@code PUT /api/appkey} 立刻換一組，不必重新編譯部署整個服務。
 */
@Component
public class AppApiClient implements VideoSource {

    private static final Logger log = LoggerFactory.getLogger(AppApiClient.class);

    private static final String BASE_URL = "https://app.bilibili.com";
    private static final String ARCHIVE_PATH = "/x/v2/space/archive/cursor";

    /** app 端要用 app 的 UA。帶瀏覽器 UA 打 app 端點是自相矛盾的組合。 */
    private static final String APP_USER_AGENT =
            "Mozilla/5.0 BiliDroid/7.38.0 (bbcallen@gmail.com) os/android model/Pixel 6 mobi_app/android "
                    + "build/7380300 channel/bili innerVer/7380300 osVer/13 network/2";

    private static final String PAGE_SIZE = "20";

    private final RestClient restClient;
    private final ResponseValidator validator;
    private final ObjectMapper objectMapper;
    private final AppKeyStore appKeyStore;

    public AppApiClient(MonitorProperties properties, ResponseValidator validator, ObjectMapper objectMapper,
                        HttpClient httpClient, AppKeyStore appKeyStore) {
        this.validator = validator;
        this.objectMapper = objectMapper;
        this.appKeyStore = appKeyStore;

        Duration timeout = properties.api().timeout() != null ? properties.api().timeout() : Duration.ofSeconds(10);
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(timeout);

        // 這個 client 刻意不帶 buvid cookie、Referer、Client Hints 那一套：
        // 那些是瀏覽器的東西，出現在 app 端請求上反而是破綻
        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .defaultHeader("User-Agent", APP_USER_AGENT)
                .build();
    }

    @Override
    public String sourceName() {
        return "app 端";
    }

    @Override
    public SpaceVideoFetch fetchLatestVideos(String mid) {
        String query;
        try {
            query = signedQuery(mid);
        } catch (RuntimeException e) {
            return SpaceVideoFetch.failed(ValidationResult.needsAttention("app 端簽名失敗：" + e.getMessage()));
        }

        ResponseEntity<String> entity;
        try {
            entity = restClient.get()
                    .uri(URI.create(BASE_URL + ARCHIVE_PATH + "?" + query))
                    .retrieve()
                    .onStatus(status -> true, (request, response) -> {
                    })
                    .toEntity(String.class);
        } catch (ResourceAccessException e) {
            return SpaceVideoFetch.failed(ValidationResult.rateLimited("app 端連線失敗：" + e.getMessage()));
        }

        String body = entity.getBody();
        AppSpaceResponse parsed = tryParse(body);
        ValidationResult validation = validator.validateApp(entity.getStatusCode().value(), body, parsed);
        if (!validation.isOk()) {
            return SpaceVideoFetch.failed(validation);
        }

        return new SpaceVideoFetch(validation, toVideoItems(parsed.data().item()));
    }

    private String signedQuery(String mid) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("vmid", mid);
        params.put("ps", PAGE_SIZE);
        params.put("order", "pubdate");
        return AppSigner.sign(params, appKeyStore.appkey(), appKeyStore.appsec(), Instant.now().getEpochSecond());
    }

    /** 轉成與 web 端共用的型別，讓下游完全感覺不到來源差異。 */
    private static List<VideoItem> toVideoItems(List<AppSpaceResponse.Item> items) {
        return items.stream()
                .map(item -> new VideoItem(
                        item.bvid(),
                        parseAid(item.param()),
                        item.title(),
                        item.ctime(),
                        formatDuration(item.duration()),
                        item.author()))
                .toList();
    }

    /** app 端的 param 就是 aid，但以字串形式給；解析不了時回 0，不讓它中斷整輪。 */
    private static long parseAid(String param) {
        try {
            return param == null ? 0 : Long.parseLong(param);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** web 端的 length 是 "02:11" 這種字串，這裡把 app 端的秒數轉成同樣格式。 */
    private static String formatDuration(int seconds) {
        return "%02d:%02d".formatted(seconds / 60, seconds % 60);
    }

    private AppSpaceResponse tryParse(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(body, AppSpaceResponse.class);
        } catch (Exception e) {
            log.debug("app 端回應無法解析：{}", e.getMessage());
            return null;
        }
    }
}