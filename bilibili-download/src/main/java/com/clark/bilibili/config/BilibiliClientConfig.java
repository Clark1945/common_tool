package com.clark.bilibili.config;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import com.clark.bilibili.api.BuvidProvider;
import com.clark.bilibili.api.ClientHints;

/**
 * 對 B站 API 的 HTTP client。
 * <p>
 * 標頭要盡量貼近瀏覽器實際送出的內容，否則 space 系列端點很容易直接回 -412。
 */
@Configuration
public class BilibiliClientConfig {

    /**
     * 這個 client 專打 space 頁面上會發出的請求，因此 Referer 與 Origin 都固定為 space 站台
     * —— 而不是沿用 {@code api.referer}（那是 buvid 啟用時的首頁情境，見 {@link BuvidProvider}）。
     * <p>
     * Origin 與 Referer 不同源是自相矛盾的組合：瀏覽器不可能送出這種標頭。
     * 先前 Origin 是 space、Referer 卻是 www，正是這種矛盾。
     */
    private static final String SPACE_ORIGIN = "https://space.bilibili.com";
    private static final String SPACE_PAGE = SPACE_ORIGIN + "/";

    /**
     * 全服務共用的 HTTP client，{@link BuvidProvider} 的 bootstrap 請求也用同一個。
     * <p>
     * 兩個用途共用有兩個理由：
     * <ul>
     *   <li><b>協定一致</b>：先前 {@code SimpleClientHttpRequestFactory} 底層是
     *       {@code HttpURLConnection}，只會講 HTTP/1.1。一個自稱 Chrome 131 的 UA 配上
     *       HTTP/1.1 是矛盾組合 —— 真實 Chrome 對支援 h2 的站台一律走 HTTP/2。</li>
     *   <li><b>連線複用</b>：共用 client 等於共用連線池與 TLS session，這正是瀏覽器的行為。
     *       每個請求都另開新連線本身就是可辨識的特徵。</li>
     * </ul>
     * 注意這**沒有**改變 TLS 指紋（JA3）—— 那仍然是 JDK 的，不是 Chrome 的。
     * 這裡解決的只是協定版本的矛盾。
     */
    @Bean
    HttpClient bilibiliHttpClient(MonitorProperties properties) {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                // 瀏覽器會跟隨重導；被導到驗證頁時交由 ResponseValidator 認出 HTML 回應
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(timeoutOf(properties))
                .build();
    }

    static Duration timeoutOf(MonitorProperties properties) {
        Duration timeout = properties.api().timeout();
        return timeout != null ? timeout : Duration.ofSeconds(10);
    }

    @Bean
    RestClient bilibiliRestClient(MonitorProperties properties, BuvidProvider buvidProvider, HttpClient httpClient) {
        MonitorProperties.Api api = properties.api();

        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(timeoutOf(properties));

        RestClient.Builder builder = RestClient.builder()
                .baseUrl(api.baseUrl())
                .requestFactory(requestFactory)
                .defaultHeader("User-Agent", api.userAgent())
                .defaultHeader("Referer", SPACE_PAGE)
                .defaultHeader("Origin", SPACE_ORIGIN)
                .defaultHeader("Accept", "application/json, text/plain, */*")
                .defaultHeader("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                .defaultHeader("Sec-Fetch-Site", "same-site")
                .defaultHeader("Sec-Fetch-Mode", "cors")
                .defaultHeader("Sec-Fetch-Dest", "empty");

        // 自稱 Chrome 卻不送 Client Hints 是可辨識的特徵；值由 UA 推導，兩者永遠一致
        ClientHints.forUserAgent(api.userAgent()).ifPresent(hints -> builder
                .defaultHeader("sec-ch-ua", hints.brands())
                .defaultHeader("sec-ch-ua-mobile", hints.mobile())
                .defaultHeader("sec-ch-ua-platform", hints.platform()));

        // 仍然刻意不送 Accept-Encoding：JDK 的 HttpClient 完全不處理 Content-Encoding，
        // 宣告了 br / zstd 只會拿到無法解析的壓縮位元組，反而讓 ResponseValidator 誤判成
        // API 改版。要送就得自己接上解壓，那是獨立的一件事。

        return builder
                // buvid 是首次請求時才惰性取得的，不能用 defaultHeader —— 那會在 bean 建立階段就求值，
                // 等於啟動時同步發出註冊請求，且萬一失敗就固定成空值再也取不回來
                .requestInterceptor((request, body, execution) -> {
                    String cookie = buildCookie(api.cookie(), buvidProvider.cookieFragment());
                    if (StringUtils.hasText(cookie)) {
                        request.getHeaders().set("Cookie", cookie);
                    }
                    return execution.execute(request, body);
                })
                .build();
    }

    private static String buildCookie(String configured, String buvid) {
        if (!StringUtils.hasText(configured)) {
            return buvid;
        }
        if (!StringUtils.hasText(buvid)) {
            return configured;
        }
        String trimmed = configured.trim();
        String separator = trimmed.endsWith(";") ? " " : "; ";
        return trimmed + separator + buvid;
    }
}
