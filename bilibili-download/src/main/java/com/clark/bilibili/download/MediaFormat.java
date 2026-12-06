package com.clark.bilibili.download;

import java.util.Locale;

/**
 * 下載的輸出格式。自動下載（偵測到新投稿）永遠是 {@link #MP4}；MP3 只用於手動下載。
 */
public enum MediaFormat {

    MP4("mp4"),
    /** 只取音訊流再轉成 MP3，不下載影片流。 */
    MP3("mp3");

    private final String extension;

    MediaFormat(String extension) {
        this.extension = extension;
    }

    /** 不含點的副檔名。 */
    public String extension() {
        return extension;
    }

    /** 不分大小寫；無法辨識時回傳 null，由呼叫端決定要怎麼回應使用者。 */
    public static MediaFormat parse(String value) {
        if (value == null) {
            return null;
        }
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
