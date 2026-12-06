package com.clark.bilibili.alert;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import com.clark.bilibili.config.MonitorProperties;

/**
 * 透過 Telegram Bot 送出告警。
 * <p>
 * 未設定 bot token 或 chat id 時 {@link #isEnabled()} 回傳 false，整個管道會被跳過 ——
 * 因此這個功能是選配的，不設定也不會有任何錯誤。
 * <p>
 * 選 Telegram 而非 email 的理由很單純：它只需要一個 HTTP 呼叫，不必處理 SMTP 帳密、
 * TLS、寄件人信譽那一整套，而這個服務要的只是「出事時手機震一下」。
 */
@Component
@Order(1)
public class TelegramNotifier implements Notifier {

    private static final Logger log = LoggerFactory.getLogger(TelegramNotifier.class);

    private static final String API_TEMPLATE = "https://api.telegram.org/bot%s/sendMessage";

    /**
     * 通知本身要有明確的逾時。這個呼叫發生在偵測或下載的流程上，
     * 若 Telegram 無回應而無限等待，等於通知管道拖垮了它要保護的服務。
     */
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    /** Telegram 單則訊息上限 4096 字元，留些餘裕給標題與表情符號。 */
    private static final int MAX_DETAIL_LENGTH = 3500;

    private final String botToken;
    private final String chatId;
    private final RestClient restClient;

    public TelegramNotifier(MonitorProperties properties) {
        MonitorProperties.Alert config = properties.alert();
        MonitorProperties.Telegram telegram = config != null ? config.telegram() : null;
        this.botToken = telegram != null ? telegram.botToken() : null;
        this.chatId = telegram != null ? telegram.chatId() : null;

        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(TIMEOUT);
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
    }

    @Override
    public boolean isEnabled() {
        return StringUtils.hasText(botToken) && StringUtils.hasText(chatId);
    }

    @Override
    public String name() {
        return "telegram";
    }

    @Override
    public void send(Alert alert) {
        try {
            restClient.post()
                    .uri(API_TEMPLATE.formatted(botToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("chat_id", chatId, "text", format(alert), "disable_web_page_preview", true))
                    .retrieve()
                    .onStatus(status -> true, (request, response) -> {
                        if (!response.getStatusCode().is2xxSuccessful()) {
                            // 常見原因是 chat id 錯誤或 bot 尚未被對話啟用
                            log.warn("Telegram 回應 {}，告警可能未送達", response.getStatusCode());
                        }
                    })
                    .toBodilessEntity();
        } catch (RuntimeException e) {
            log.warn("送出 Telegram 告警失敗：{}", e.getMessage());
        }
    }

    /** 用純文字而非 Markdown：標題與細節含有大量括號、底線與網址，跳脫失敗會整則送不出去。 */
    private static String format(Alert alert) {
        String icon = switch (alert.severity()) {
            case CRITICAL -> "🔴";
            case WARNING -> "⚠️";
            case RECOVERY -> "✅";
        };
        StringBuilder text = new StringBuilder(icon).append(' ').append(alert.title());
        if (StringUtils.hasText(alert.detail())) {
            String detail = alert.detail();
            if (detail.length() > MAX_DETAIL_LENGTH) {
                detail = detail.substring(0, MAX_DETAIL_LENGTH) + "…（已截斷）";
            }
            text.append("\n\n").append(detail);
        }
        return text.toString();
    }
}
