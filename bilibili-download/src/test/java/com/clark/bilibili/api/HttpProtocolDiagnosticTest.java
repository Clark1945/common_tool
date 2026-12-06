package com.clark.bilibili.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.clark.bilibili.config.MonitorProperties;

/**
 * 確認實際協商到的 HTTP 協定版本確實是 HTTP/2。
 * <p>
 * 設定 {@code HttpClient.Version.HTTP_2} 只是「偏好」—— 真正用哪個版本取決於 TLS 的 ALPN
 * 協商結果。若對方或中間設備不支援，會靜默退回 HTTP/1.1，而那正是我們要消除的矛盾
 * （自稱 Chrome 131 卻走 HTTP/1.1）。沒有這支測試就無從得知改動是否真的生效。
 * <p>
 * 刻意打 nav 而非 space 端點：nav 的額度寬鬆得多，診斷本身不該變成觸發風控的原因。
 * <p>
 * 預設不執行（會發出真實請求）。要跑的話：
 * <pre>
 * mvn test -Dtest=HttpProtocolDiagnosticTest -DfailIfNoSpecifiedTests=false -Ddiagnostic.protocol=true
 * </pre>
 */
@SpringBootTest
@EnabledIfSystemProperty(named = "diagnostic.protocol", matches = "true")
class HttpProtocolDiagnosticTest {

    private static final String NAV_URL = "https://api.bilibili.com/x/web-interface/nav";
    private static final Path REPORT = Path.of("target", "http-protocol.txt");

    @Autowired
    private HttpClient httpClient;

    @Autowired
    private MonitorProperties properties;

    @Test
    void negotiatesHttp2() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(NAV_URL))
                .header("User-Agent", properties.api().userAgent())
                .header("Referer", properties.api().referer())
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        String report = """
                端點=%s
                偏好版本=%s
                實際協商版本=%s
                HTTP 狀態=%d
                """.formatted(NAV_URL, httpClient.version(), response.version(), response.statusCode());
        Files.createDirectories(REPORT.getParent());
        Files.writeString(REPORT, report, StandardCharsets.UTF_8);

        assertThat(response.version()).isEqualTo(HttpClient.Version.HTTP_2);
    }
}
