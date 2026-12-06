package com.clark.bilibili.alert;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.springframework.stereotype.Component;

/**
 * 把送出的告警留一份在記憶體裡，供儀表板顯示。
 * <p>
 * <b>做成 {@link Notifier} 而不是去改 {@link AlertService}</b>：告警的分派本來就已經有
 * 可插拔的擴充點，儀表板只是多一個「管道」—— 這樣一來節流、例外兜底、啟用判斷全部沿用既有邏輯，
 * 不必為了觀測而動到告警的核心流程。
 * <p>
 * 因此這裡看到的是<b>實際送出的告警</b>，被節流擋掉的不會出現。這是刻意的：儀表板要回答的是
 * 「我收到過哪些通知」，而那正是節流之後的結果。持續中的問題會反映在對應 UP 主的
 * 連續失敗次數上，不必靠重複的告警來表現。
 */
@Component
public class AlertHistoryNotifier implements Notifier {

    private static final int MAX_ENTRIES = 30;

    private final Deque<Entry> entries = new ArrayDeque<>();

    public record Entry(Alert.Severity severity, String key, String title, String detail, Instant raisedAt) {
    }

    @Override
    public String name() {
        return "儀表板紀錄";
    }

    /** 永遠啟用：它不對外送任何東西，沒有需要設定的憑證，也就沒有停用的理由。 */
    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public synchronized void send(Alert alert) {
        entries.addFirst(new Entry(alert.severity(), alert.key(), alert.title(), alert.detail(), Instant.now()));
        while (entries.size() > MAX_ENTRIES) {
            entries.removeLast();
        }
    }

    /** 最近的在前。回傳複本，呼叫端拿到的是不會再變的快照。 */
    public synchronized List<Entry> recent() {
        return new ArrayList<>(entries);
    }
}
