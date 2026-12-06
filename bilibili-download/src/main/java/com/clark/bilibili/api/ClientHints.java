package com.clark.bilibili.api;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chromium 系瀏覽器在每個請求都會送出的 User-Agent Client Hints
 * （{@code sec-ch-ua} / {@code sec-ch-ua-mobile} / {@code sec-ch-ua-platform}）。
 * <p>
 * 一個自稱 Chrome 131 卻不送 Client Hints 的請求，本身就是可辨識的特徵 ——
 * 真實 Chrome 從 89 起在所有 HTTPS 請求上都會帶這三個標頭，HTTP/1.1 也不例外。
 * <p>
 * 值一律**從 User-Agent 推導**而非另外寫死，理由與 {@link BrowserFingerprint} 相同：
 * UA 說 131、{@code sec-ch-ua} 說別的版本，比兩者都不送更可疑。改 UA 時這裡會自動跟上。
 * <p>
 * 若 UA 不是 Chromium 系（解析不出 {@code Chrome/<版本>}），則回傳 {@link Optional#empty()}
 * —— 此時完全不送這三個標頭才是正確行為，因為 Firefox、Safari 本來就不送。
 */
public final class ClientHints {

    /** 只取主版本號：Client Hints 的低熵版本只暴露 major。 */
    private static final Pattern CHROME_VERSION = Pattern.compile("Chrome/(\\d+)");

    /**
     * GREASE 品牌。真實 Chrome 會隨機挑選品牌名與位置以防止伺服器寫死比對，
     * 這裡固定一組即可 —— 隨機化本身不是風控特徵，缺少 GREASE 項才是。
     */
    private static final String GREASE_BRAND = "\"Not_A Brand\";v=\"24\"";

    private final String brands;
    private final String mobile;
    private final String platform;

    private ClientHints(String brands, String mobile, String platform) {
        this.brands = brands;
        this.mobile = mobile;
        this.platform = platform;
    }

    /**
     * 依 User-Agent 推導出對應的 Client Hints。
     *
     * @return UA 非 Chromium 系時為 {@link Optional#empty()}
     */
    public static Optional<ClientHints> forUserAgent(String userAgent) {
        if (userAgent == null) {
            return Optional.empty();
        }
        Matcher matcher = CHROME_VERSION.matcher(userAgent);
        if (!matcher.find()) {
            return Optional.empty();
        }
        String major = matcher.group(1);
        String brands = "\"Google Chrome\";v=\"" + major + "\", \"Chromium\";v=\"" + major + "\", " + GREASE_BRAND;
        return Optional.of(new ClientHints(brands, mobileFlag(userAgent), platformOf(userAgent)));
    }

    /** sec-ch-ua：品牌與主版本清單。 */
    public String brands() {
        return brands;
    }

    /** sec-ch-ua-mobile：{@code ?0} 桌機、{@code ?1} 行動裝置。 */
    public String mobile() {
        return mobile;
    }

    /** sec-ch-ua-platform：作業系統名稱，含引號。 */
    public String platform() {
        return platform;
    }

    private static String mobileFlag(String userAgent) {
        return userAgent.contains("Mobile") ? "?1" : "?0";
    }

    /** 平台同樣由 UA 推導，避免 UA 說 Windows、平台標頭說 macOS 這種自相矛盾。 */
    private static String platformOf(String userAgent) {
        if (userAgent.contains("Windows")) {
            return "\"Windows\"";
        }
        if (userAgent.contains("Macintosh") || userAgent.contains("Mac OS X")) {
            return "\"macOS\"";
        }
        if (userAgent.contains("Android")) {
            return "\"Android\"";
        }
        if (userAgent.contains("Linux")) {
            return "\"Linux\"";
        }
        return "\"Unknown\"";
    }
}
