package com.clark.bilibili.api;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;
import org.springframework.web.client.RestClient;

import com.clark.bilibili.config.MonitorProperties;
import com.clark.bilibili.state.DeviceIdentityStore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 取得並「啟用」瀏覽器版一定會帶的裝置識別 cookie（buvid3 / buvid4 / b_nut / _uuid）。
 * <p>
 * 流程分兩步，缺一不可：
 * <ol>
 *   <li>向 finger/spi 換一組 buvid3 / buvid4</li>
 *   <li>向 ExClimbWuzhi 送出瀏覽器指紋，把這組 buvid3 標記為有效裝置</li>
 * </ol>
 * 只做第一步的話 buvid3 屬於「未啟用」狀態，帶去打 space 端點會在 WAF 就被擋掉回 HTTP 412
 * （2026-08-15 實測確認）。
 * <p>
 * 注意：ExClimbWuzhi 是逆向自 web 前端的非官方流程，B站改版就可能失效，
 * 因此啟用失敗只記 log 不中斷啟動 —— 讓後續的風控偵測去反映真實狀況。
 */
@Component
public class BuvidProvider {

    private static final Logger log = LoggerFactory.getLogger(BuvidProvider.class);
    private static final String SPI_URL = "https://api.bilibili.com/x/frontend/finger/spi";
    private static final String ACTIVATE_URL = "https://api.bilibili.com/x/internal/gaia-gateway/ExClimbWuzhi";
    private static final String PAYLOAD_TEMPLATE = "buvid-activation-payload.json";

    /** _uuid 的隨機段用的字元集，與 web 前端一致。 */
    private static final String UUID_ALPHABET = "0123456789ABCDEF";

    /** 前端算 buvid_fp 時使用的 murmur3 seed。 */
    private static final int FP_SEED = 31;

    private final RestClient bootstrapClient;
    private final ObjectMapper objectMapper;
    private final DeviceIdentityStore identityStore;
    private final String userAgent;

    /**
     * 一旦取得就長期沿用，不因風控而丟棄。
     * <p>
     * 真實瀏覽器的 buvid 可以活好幾年，而它累積的「這台裝置行為正常」正是要保護的資產。
     * 實測顯示限流綁的是 IP 而非裝置，被擋時換識別無效且有害，因此這裡沒有 invalidate 機制
     * —— 識別的長期失效改由 {@link DeviceIdentityStore} 的 MAX_AGE 在啟動時處理。
     */
    private volatile String cookieFragment;

    public BuvidProvider(MonitorProperties properties, ObjectMapper objectMapper, DeviceIdentityStore identityStore,
                         HttpClient httpClient) {
        this.objectMapper = objectMapper;
        this.identityStore = identityStore;
        this.userAgent = properties.api().userAgent();

        Duration timeout = properties.api().timeout() != null ? properties.api().timeout() : Duration.ofSeconds(10);
        // 與主 client 共用同一個 HttpClient：同一個連線池與 TLS session，這才像同一台瀏覽器。
        // 注入的是 HttpClient 而非 RestClient —— 後者依賴本類別，直接注入會形成循環依賴。
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(timeout);

        // 這個 client 只用於換取／啟用 buvid，與主 client 分開是為了各自帶不同的頁面上下文。
        // Referer 維持 api.referer()（首頁），與指紋 payload 的 03bf 欄位、以及 activate() 的
        // Origin 同源 —— 模擬的是「先在首頁啟用裝置，再導航到 space 頁」這個真實流程。
        RestClient.Builder bootstrap = RestClient.builder()
                .requestFactory(requestFactory)
                .defaultHeader("User-Agent", properties.api().userAgent())
                .defaultHeader("Referer", properties.api().referer());

        // 兩個 client 的 Client Hints 必須一致，否則等於同一台裝置前後自報不同瀏覽器
        ClientHints.forUserAgent(properties.api().userAgent()).ifPresent(hints -> bootstrap
                .defaultHeader("sec-ch-ua", hints.brands())
                .defaultHeader("sec-ch-ua-mobile", hints.mobile())
                .defaultHeader("sec-ch-ua-platform", hints.platform()));

        this.bootstrapClient = bootstrap.build();
    }

    /**
     * 回傳形如 {@code buvid3=...; buvid4=...; b_nut=...; _uuid=...} 的 cookie 片段，取不到時回傳空字串。
     */
    public String cookieFragment() {
        String cached = cookieFragment;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (cookieFragment == null) {
                // 沿用舊識別時不重新啟用：啟用狀態記在 B站那側，跟著 buvid3 走
                identityStore.load().ifPresentOrElse(this::reuse, this::register);
            }
            return cookieFragment;
        }
    }

    private void reuse(DeviceIdentity identity) {
        cookieFragment = identity.cookieFragment();
        log.info("沿用先前的 buvid3 裝置識別（取得於 {}）", identity.obtainedAt());
    }

    /** 換一組新的裝置識別、啟用它，並存下來供重啟後沿用。 */
    private void register() {
        SpiResponse spi;
        try {
            spi = bootstrapClient.get()
                    .uri(SPI_URL)
                    .retrieve()
                    .onStatus(status -> true, (request, response) -> {
                    })
                    .body(SpiResponse.class);
        } catch (RuntimeException e) {
            log.warn("取得 buvid 失敗：{}", e.getMessage());
            cookieFragment = "";
            return;
        }

        if (spi == null || spi.code() != 0 || spi.data() == null || spi.data().b3() == null) {
            log.warn("未能取得 buvid，將以無裝置識別的狀態請求，較容易觸發風控");
            cookieFragment = "";
            return;
        }

        String payload;
        try {
            payload = fingerprintPayload(spi.data().b3());
        } catch (IOException | RuntimeException e) {
            log.warn("指紋 payload 產生失敗：{}", e.getMessage());
            cookieFragment = "";
            return;
        }

        // buvid_fp 是「這份 payload」的 murmur3 hash。真實前端算完就寫進 cookie，
        // 因此送出的指紋內容與 cookie 裡的 hash 必然對得上；先前只送指紋卻不帶 hash，
        // 是真實瀏覽器不會出現的組合
        String buvidFp = Murmur3.buvidFp(payload, FP_SEED);

        // b_nut 是 buvid3 的產生時間，兩者對不上同樣會被判定為異常裝置
        DeviceIdentity identity = new DeviceIdentity(
                spi.data().b3(), spi.data().b4(), Instant.now().getEpochSecond(), generateUuid(),
                buvidFp, Instant.now());

        log.info("已取得 buvid3 裝置識別");
        cookieFragment = identity.cookieFragment();

        if (activate(payload, cookieFragment)) {
            // 只存啟用成功的識別；沒啟用的存下來只會讓重啟後繼續用一組廢識別
            identityStore.save(identity);
        }
    }

    /**
     * 送出瀏覽器指紋啟用 buvid3。失敗只警告，不影響既有流程。
     *
     * @param payload 與 {@code buvid_fp} 對應的同一份指紋，兩者必須同源
     * @return 是否啟用成功
     */
    private boolean activate(String payload, String cookies) {
        try {
            String body = objectMapper.writeValueAsString(Map.of("payload", payload));

            ExClimbResponse response = bootstrapClient.post()
                    .uri(ACTIVATE_URL)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Cookie", cookies)
                    .header("Origin", "https://www.bilibili.com")
                    .body(body)
                    .retrieve()
                    .onStatus(status -> true, (request, res) -> {
                    })
                    .body(ExClimbResponse.class);

            if (response != null && response.code() == 0) {
                log.info("buvid3 已啟用");
                return true;
            }
            log.warn("buvid3 啟用未成功（{}），space 端點可能仍會回 412",
                    response == null ? "無回應" : response.code() + "：" + response.message());
        } catch (RuntimeException | IOException e) {
            log.warn("buvid3 啟用請求失敗：{}", e.getMessage());
        }
        return false;
    }

    /**
     * 讀取指紋範本並填入動態欄位。
     * <p>
     * 範本內的 UA 必須與請求標頭一致，兩者對不上正是風控會抓的特徵。
     */
    private String fingerprintPayload(String buvid3) throws IOException {
        String template;
        try (var input = new ClassPathResource(PAYLOAD_TEMPLATE).getInputStream()) {
            template = StreamUtils.copyToString(input, StandardCharsets.UTF_8);
        }
        String filled = template
                .replace("{{TIMESTAMP_MS}}", Long.toString(System.currentTimeMillis()))
                .replace("{{USER_AGENT}}", userAgent)
                .replace("{{WEBGL_SIGNATURE}}", BrowserFingerprint.webglSignature())
                .replace("{{BUVID3}}", buvid3);

        // 轉成單行送出，與前端行為一致；順便驗證填值後仍是合法 JSON
        try {
            return objectMapper.writeValueAsString(objectMapper.readTree(filled));
        } catch (IOException e) {
            throw new UncheckedIOException("指紋範本 " + PAYLOAD_TEMPLATE + " 填值後不是合法 JSON", e);
        }
    }

    /** 產生 web 前端格式的 _uuid：{@code 8-4-4-4-12} 後接 5 位毫秒數與固定的 infoc 字尾。 */
    private static String generateUuid() {
        StringBuilder sb = new StringBuilder(48);
        int[] groups = { 8, 4, 4, 4, 12 };
        for (int g = 0; g < groups.length; g++) {
            if (g > 0) {
                sb.append('-');
            }
            for (int i = 0; i < groups[g]; i++) {
                sb.append(UUID_ALPHABET.charAt(ThreadLocalRandom.current().nextInt(UUID_ALPHABET.length())));
            }
        }
        return sb.append(String.format("%05d", System.currentTimeMillis() % 100_000)).append("infoc").toString();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record SpiResponse(int code, Data data) {

        @JsonIgnoreProperties(ignoreUnknown = true)
        record Data(@JsonProperty("b_3") String b3, @JsonProperty("b_4") String b4) {
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ExClimbResponse(int code, String message) {
    }
}
