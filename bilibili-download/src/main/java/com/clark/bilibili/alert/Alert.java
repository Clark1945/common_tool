package com.clark.bilibili.alert;

/**
 * 一則要送出的告警。
 *
 * @param severity 嚴重程度，決定要不要吵醒人
 * @param key      去重鍵。同一個持續中的問題要用同一把鍵，才能被節流成一則而非每輪一則
 * @param title    一行標題
 * @param detail   細節，可為空
 */
public record Alert(Severity severity, String key, String title, String detail) {

    public enum Severity {
        /** 服務仍在運作，但有需要注意的狀況。 */
        WARNING,
        /** 需要人介入，否則功能會持續失效。 */
        CRITICAL,
        /** 從失效中恢復。刻意獨立一級：恢復通知不該被當成新問題，也不該被節流擋掉。 */
        RECOVERY
    }

    public static Alert warning(String key, String title, String detail) {
        return new Alert(Severity.WARNING, key, title, detail);
    }

    public static Alert critical(String key, String title, String detail) {
        return new Alert(Severity.CRITICAL, key, title, detail);
    }

    public static Alert recovery(String key, String title, String detail) {
        return new Alert(Severity.RECOVERY, key, title, detail);
    }
}