package com.clark.bilibili.api;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.TreeMap;

/**
 * B站 app 端的請求簽名，與 web 端的 {@link WbiSigner} 是兩套完全獨立的體系。
 * <p>
 * 演算法比 WBI 簡單得多：加上 {@code appkey} 與 {@code ts}、依 key 字典序排序、
 * 組成 query 後接上 {@code appsec} 取 md5。**沒有** mixin_key 置換表，也不需要每 6 小時
 * 更新金鑰 —— 這正是 app 端路徑在維護成本上遠優於 web 端的原因之一。
 * <p>
 * 與 {@link WbiSigner} 相同的坑：回傳的字串必須原樣送出，不能讓 HTTP client 再編碼一次，
 * 否則簽名對不上。
 */
public final class AppSigner {

    private AppSigner() {
    }

    /**
     * 簽出可直接接在 {@code ?} 後面的完整 query（含 {@code sign}）。
     *
     * @param params 業務參數，不含 appkey / ts / sign
     * @param ts     秒級時間戳，獨立傳入以利測試
     */
    public static String sign(Map<String, String> params, String appkey, String appsec, long ts) {
        Map<String, String> sorted = new TreeMap<>(params);
        sorted.put("appkey", appkey);
        sorted.put("ts", Long.toString(ts));

        StringBuilder query = new StringBuilder();
        sorted.forEach((key, value) -> {
            if (query.length() > 0) {
                query.append('&');
            }
            query.append(encode(key)).append('=').append(encode(value));
        });

        String signature = md5(query + appsec);
        return query + "&sign=" + signature;
    }

    /** 空白要編成 %20 而非 +，與 {@link WbiSigner} 一致。 */
    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String md5(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(32);
            for (byte b : digest) {
                hex.append("%02x".formatted(b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            // MD5 是 JDK 保證提供的演算法，走到這裡代表執行環境根本不完整
            throw new IllegalStateException("執行環境不支援 MD5", e);
        }
    }
}