package com.clark.bilibili.api;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

/**
 * B站 WBI 簽名。空間影片列表等端點要求帶上 wts + w_rid，否則回 -403。
 * <p>
 * 演算法（見 bilibili-API-collect）：
 * <ol>
 *   <li>從 nav 介面取得 img_key / sub_key，串接後依固定置換表重排，取前 32 字元得 mixin_key</li>
 *   <li>參數加上 wts（秒級時間戳），依 key 字典序排序</li>
 *   <li>值過濾掉 {@code !'()*} 後 URL 編碼，組成 query string</li>
 *   <li>w_rid = md5(query + mixin_key)</li>
 * </ol>
 */
public final class WbiSigner {

    private static final int[] MIXIN_KEY_ENC_TAB = {
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
            27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
            37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
            22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52
    };

    private static final int MIXIN_KEY_LENGTH = 32;

    private WbiSigner() {
    }

    /**
     * 由 img_key + sub_key 推導 mixin_key。
     */
    public static String mixinKey(String imgKey, String subKey) {
        String raw = imgKey + subKey;
        StringBuilder sb = new StringBuilder(MIXIN_KEY_LENGTH);
        for (int i = 0; i < MIXIN_KEY_LENGTH; i++) {
            int index = MIXIN_KEY_ENC_TAB[i];
            if (index < raw.length()) {
                sb.append(raw.charAt(index));
            }
        }
        return sb.toString();
    }

    /**
     * 對參數簽名，回傳含 wts 與 w_rid 的完整 query string。
     * <p>
     * 注意：回傳的字串就是簽名當下的編碼結果，發送請求時必須原樣送出，
     * 不可讓 HTTP client 再做一次編碼，否則簽名會對不上。
     */
    public static String sign(Map<String, String> params, String mixinKey, long wtsSeconds) {
        Map<String, String> sorted = new TreeMap<>(params);
        sorted.put("wts", Long.toString(wtsSeconds));

        StringBuilder query = new StringBuilder();
        sorted.forEach((key, value) -> {
            if (!query.isEmpty()) {
                query.append('&');
            }
            query.append(encode(key)).append('=').append(encode(filter(value)));
        });

        String w_rid = md5(query + mixinKey);
        return query + "&w_rid=" + w_rid;
    }

    /** 官方要求剔除的字元，留著會導致簽名不一致。 */
    private static String filter(String value) {
        return value.replaceAll("[!'()*]", "");
    }

    private static String encode(String value) {
        // URLEncoder 會把空白編成 '+'，但 B站端使用 %20，需轉換
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String md5(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 MD5 實作", e);
        }
    }
}
