package com.twitterhub.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 告警：抓取壞掉時寄 email 通知，並在管理頁顯示紅色警示。
 *
 * 規則：
 * - 同一種問題只在「剛發生」時寄一封，持續未解決時每隔 reminder-hours 提醒一次，不會每分鐘轟炸；
 * - 問題解除(例如重新貼了有效憑證、抓取恢復成功)時寄一封「已恢復」；
 * - 寄信失敗只記 log，絕不影響抓取流程。
 *
 * 告警狀態存在記憶體裡，程式重啟後會重新判斷(憑證失效會在開機時重新告警)。
 */
@Service
public class AlertService {

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);

    public static final String CREDENTIAL_INVALID = "CREDENTIAL_INVALID";
    public static final String FETCH_FAILING = "FETCH_FAILING";
    public static final String RATE_LIMITED = "RATE_LIMITED";
    public static final String STALE = "STALE";

    // 外部資料來源(動畫清單/評分用)失敗：不緊急，只在管理頁顯示，不寄信
    public static final String ANILIST_FAILED = "ANILIST_FAILED";
    public static final String ANNICT_FAILED = "ANNICT_FAILED";
    public static final String ANIMETHEMES_FAILED = "ANIMETHEMES_FAILED";
    public static final String FOLLOWERS_FAILED = "FOLLOWERS_FAILED";

    /** level：URGENT = 會寄信的告警；WARNING = 只顯示在管理頁的提醒。 */
    public record ActiveAlert(String key, String level, String subject, String detail, Instant since, Instant lastNotifiedAt) {}

    private record State(String subject, String detail, Instant since, Instant lastSentAt, boolean silent) {}

    private final Map<String, State> active = new ConcurrentHashMap<>();
    private final ExecutorService mailExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "alert-mail");
        t.setDaemon(true);
        return t;
    });

    private final ObjectProvider<JavaMailSender> mailSender;

    @Value("${twitterhub.alert.enabled:true}")
    private boolean enabled;

    /** 收件人，多個用逗號分隔；留空 = 不寄信(只記 log 與管理頁顯示) */
    @Value("${twitterhub.alert.to:}")
    private String to;

    @Value("${twitterhub.alert.from:}")
    private String from;

    @Value("${spring.mail.username:}")
    private String mailUsername;

    @Value("${spring.mail.host:}")
    private String mailHost;

    @Value("${twitterhub.alert.reminder-hours:24}")
    private long reminderHours;

    @Value("${twitterhub.security.frontend-base-url:http://localhost:5173}")
    private String frontendBaseUrl;

    public AlertService(ObjectProvider<JavaMailSender> mailSender) {
        this.mailSender = mailSender;
    }

    /** 有寄信所需的全部設定(收件人 + SMTP 主機)嗎？ */
    public boolean isEmailConfigured() {
        return enabled && !to.isBlank() && !mailHost.isBlank() && mailSender.getIfAvailable() != null;
    }

    public String recipients() {
        return to;
    }

    public List<ActiveAlert> activeAlerts() {
        List<ActiveAlert> list = new ArrayList<>();
        active.forEach((k, s) -> list.add(new ActiveAlert(k, s.silent() ? "WARNING" : "URGENT",
                s.subject(), s.detail(), s.since(), s.lastSentAt())));
        list.sort(Comparator.comparing(ActiveAlert::since));
        return list;
    }

    /** 發生問題。第一次會寄信，之後只在超過 reminder-hours 還沒解決時才再提醒。 */
    public void raise(String key, String subject, String detail) {
        Instant now = Instant.now();
        State old = active.get(key);
        if (old == null || old.silent()) {
            active.put(key, new State(subject, detail, now, now, false));
            log.error("【告警】{}：{}", subject, detail);
            sendAsync("[Twitter匯流排] 告警：" + subject, body(subject, detail, "這是這個問題第一次通知。"));
            return;
        }
        // 更新最新的細節，但不重寄
        active.put(key, new State(old.subject(), detail, old.since(), old.lastSentAt(), false));
        if (Duration.between(old.lastSentAt(), now).toHours() >= reminderHours) {
            active.put(key, new State(old.subject(), detail, old.since(), now, false));
            sendAsync("[Twitter匯流排] 告警(仍未解決)：" + subject,
                    body(subject, detail, "這個問題從 " + old.since() + " 起一直沒有解決。"));
        }
    }

    /**
     * 不緊急的提醒：只記 log 並顯示在管理頁，**不寄信**，也不會寄「已恢復」信。
     * 用在外部資料來源(AniList / Annict / 追蹤數查詢)失敗這類「該處理但不急」的事。
     */
    public void raiseWarning(String key, String subject, String detail) {
        State old = active.get(key);
        if (old != null && !old.silent()) {
            return; // 已經是會寄信的告警，不降級
        }
        Instant since = old == null ? Instant.now() : old.since();
        if (old == null) {
            log.warn("【提醒】{}：{}", subject, detail);
        }
        active.put(key, new State(subject, detail, since, since, true));
    }

    /** 問題解除。如果之前有告警過，寄一封「已恢復」。 */
    public void resolve(String key, String message) {
        State old = active.remove(key);
        if (old == null) {
            return;
        }
        if (old.silent()) {
            log.info("【提醒解除】{}：{}", old.subject(), message);
            return; // 只顯示在管理頁的提醒，不寄恢復信
        }
        log.info("【告警解除】{}：{}", old.subject(), message);
        sendAsync("[Twitter匯流排] 已恢復：" + old.subject(), body(old.subject(), message, "問題已解除，不需要再處理。"));
    }

    /**
     * 一般通知信(例如「相簿回補完成」)：不是告警，沒有狀態、不會重複提醒，也不顯示在管理頁。
     * 沒設定收件人或 SMTP 時只記 log，不影響呼叫端。
     */
    public void notifyInfo(String subject, String text) {
        sendAsync("[Twitter匯流排] " + subject, text);
    }

    /** 寄測試信(同步，失敗會丟出例外讓呼叫端回報原因)。 */
    public void sendTest() {
        if (to.isBlank()) {
            throw new IllegalStateException("尚未設定收件人 twitterhub.alert.to");
        }
        JavaMailSender sender = mailSender.getIfAvailable();
        if (sender == null || mailHost.isBlank()) {
            throw new IllegalStateException("尚未設定 SMTP(spring.mail.host / username / password)");
        }
        sender.send(message("[Twitter匯流排] 測試信", body("告警測試", "如果你收到這封信，表示寄信設定正確。", "這只是測試。")));
    }

    private void sendAsync(String subject, String text) {
        if (!enabled) {
            return;
        }
        if (!isEmailConfigured()) {
            log.warn("告警信未寄出(尚未設定收件人或 SMTP)：{}", subject);
            return;
        }
        mailExecutor.submit(() -> {
            try {
                mailSender.getObject().send(message(subject, text));
                log.info("告警信已寄出: {}", subject);
            } catch (Exception e) {
                // 寄信失敗不能影響抓取，只記 log
                log.error("告警信寄送失敗({}): {}", subject, e.toString());
            }
        });
    }

    private SimpleMailMessage message(String subject, String text) {
        SimpleMailMessage m = new SimpleMailMessage();
        m.setTo(to.split("\\s*,\\s*"));
        String sender = !from.isBlank() ? from : mailUsername;
        if (!sender.isBlank()) {
            m.setFrom(sender);
        }
        m.setSubject(subject);
        m.setText(text);
        return m;
    }

    private String body(String subject, String detail, String note) {
        return subject + "\n\n"
                + detail + "\n\n"
                + note + "\n\n"
                + "時間：" + Instant.now() + "\n"
                + "管理頁：" + frontendBaseUrl + "/admin/accounts\n";
    }
}
