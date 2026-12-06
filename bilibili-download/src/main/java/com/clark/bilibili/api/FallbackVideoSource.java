package com.clark.bilibili.api;

import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import com.clark.bilibili.alert.Alert;
import com.clark.bilibili.alert.AlertService;
import com.clark.bilibili.guard.ApiHealth;
import com.clark.bilibili.guard.ValidationResult;

/**
 * 以 app 端為主、web 端為備援的來源。
 * <p>
 * 兩條路的取捨完全不同，所以才要同時留著：
 * <ul>
 *   <li><b>app 端</b>通過率高、維護簡單，但依賴逆向而來的 appkey，B站隨時可能停用</li>
 *   <li><b>web 端</b>要整套瀏覽器擬真才跑得動，卻不依賴任何外流憑證，生命週期長得多</li>
 * </ul>
 * 這個組合的重點不是「保證 app 端一直能用」，而是<b>它壞掉時服務不會停，而且你會知道</b>。
 */
@Component
@Primary
public class FallbackVideoSource implements VideoSource {

    private static final Logger log = LoggerFactory.getLogger(FallbackVideoSource.class);

    /**
     * 主來源被判定為憑證問題後，暫停使用它的時間。
     * <p>
     * appkey 被停用時每輪都重試主來源，只是每輪白打一個必定失敗的請求 —— 而短時間內
     * 反覆送出無效簽名，本身就是不必要的曝光。限流則不在此列：那是暫時的，下一輪值得再試。
     */
    private static final Duration PRIMARY_COOLDOWN = Duration.ofMinutes(30);

    private final VideoSource primary;
    private final VideoSource backup;
    private final AlertService alertService;

    private volatile Instant primaryDisabledUntil = Instant.EPOCH;

    /** 最近一次成功取到資料的是哪一邊。純觀測用，尚未成功過時為 null。 */
    private volatile String lastSucceededSource;

    /**
     * 目前的來源狀態。
     *
     * @param primaryCooldownUntil 主來源被冷卻到什麼時候，沒有冷卻中則為 null。
     *                             這是儀表板上最該一眼看到的東西 —— 服務還活著，
     *                             但正在用限流嚴格得多的備援撐著
     */
    public record Status(String primaryName,
                         String backupName,
                         Instant primaryCooldownUntil,
                         String lastSucceededSource) {
    }

    public Status status() {
        Instant until = primaryDisabledUntil;
        return new Status(
                primary.sourceName(),
                backup.sourceName(),
                Instant.now().isBefore(until) ? until : null,
                lastSucceededSource);
    }

    public FallbackVideoSource(AppApiClient primary, BilibiliApiClient backup, AlertService alertService) {
        this.primary = primary;
        this.backup = backup;
        this.alertService = alertService;
    }

    /**
     * 手動更新 appkey 後呼叫：更新的動作本身就代表已經知道舊的失效、新的已經備妥，
     * 不必再乾等冷卻期滿才願意重試主來源。
     */
    public void clearPrimaryCooldown() {
        primaryDisabledUntil = Instant.EPOCH;
    }

    @Override
    public String sourceName() {
        return primary.sourceName() + "（備援：" + backup.sourceName() + "）";
    }

    @Override
    public SpaceVideoFetch fetchLatestVideos(String mid) {
        if (Instant.now().isBefore(primaryDisabledUntil)) {
            SpaceVideoFetch duringCooldown = backup.fetchLatestVideos(mid);
            if (duringCooldown.validation().isOk()) {
                lastSucceededSource = backup.sourceName();
            }
            return duringCooldown;
        }

        SpaceVideoFetch fromPrimary = primary.fetchLatestVideos(mid);
        if (fromPrimary.validation().isOk()) {
            lastSucceededSource = primary.sourceName();
            return fromPrimary;
        }

        if (fromPrimary.validation().health() == ApiHealth.NEEDS_ATTENTION) {
            // 憑證失效是要人處理的事，退避解決不了，因此冷卻主來源並明確告警
            primaryDisabledUntil = Instant.now().plus(PRIMARY_COOLDOWN);
            log.error("{}疑似憑證失效（{}），暫停使用 {} 並改走備援",
                    primary.sourceName(), fromPrimary.validation().reason(), PRIMARY_COOLDOWN);
            // 服務還活著（備援接手了），但主路徑失效遲早要處理 —— 這正是該主動通知的狀況
            alertService.raise(Alert.critical("source:primary-credential",
                    "%s 疑似憑證失效，已改走備援".formatted(primary.sourceName()),
                    "%s\n\nappkey 可能已被停用。備援路徑（%s）仍可運作，但它的限流嚴格得多，"
                            .formatted(fromPrimary.validation().reason(), backup.sourceName())
                            + "建議儘快確認。"));
        } else {
            log.warn("{}本輪失敗（{}），改用備援", primary.sourceName(), fromPrimary.validation().reason());
        }

        SpaceVideoFetch fromBackup = backup.fetchLatestVideos(mid);
        if (fromBackup.validation().isOk()) {
            lastSucceededSource = backup.sourceName();
            log.info("已由{}取得資料", backup.sourceName());
            return fromBackup;
        }
        return SpaceVideoFetch.failed(merge(fromPrimary.validation(), fromBackup.validation()));
    }

    /**
     * 兩條路都失敗時，保留雙方的原因，並取較嚴重的結論。
     * <p>
     * 只要有一邊是「需人工介入」就整體視為如此 —— 憑證失效若被另一邊的限流蓋掉，
     * 那個該被看見的訊號就沉了。
     */
    private ValidationResult merge(ValidationResult primaryResult, ValidationResult backupResult) {
        String reason = "%s：%s／%s：%s".formatted(
                primary.sourceName(), primaryResult.reason(),
                backup.sourceName(), backupResult.reason());

        boolean needsAttention = primaryResult.health() == ApiHealth.NEEDS_ATTENTION
                || backupResult.health() == ApiHealth.NEEDS_ATTENTION;
        return needsAttention ? ValidationResult.needsAttention(reason) : ValidationResult.rateLimited(reason);
    }
}