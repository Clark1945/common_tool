package com.clark.bilibili.api;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 偽裝用的瀏覽器 WebGL 身分，是 B站風控的核心比對項目之一。
 * <p>
 * 這組值有兩個出口，必須完全一致，否則等於自報「我不是瀏覽器」：
 * <ul>
 *   <li>啟用 buvid 時送出的指紋 payload（{@code 6bc5} 欄位）</li>
 *   <li>space 端點請求的 {@code dm_*} 參數</li>
 * </ul>
 * 因此集中定義在這裡，不允許兩邊各自寫死。
 */
public final class BrowserFingerprint {

    /** WebGL 廠商字串，對應 UNMASKED_VENDOR_WEBGL。 */
    public static final String VENDOR = "Google Inc. (NVIDIA)";

    /** WebGL 渲染器字串，對應 UNMASKED_RENDERER_WEBGL。 */
    public static final String RENDERER = "ANGLE (NVIDIA, NVIDIA GeForce RTX 3060 Direct3D11 vs_5_0 ps_5_0, D3D11)";

    /** WebGL 版本字串，Chromium 系瀏覽器固定回這個值。 */
    public static final String WEBGL_VERSION = "WebGL 1.0 (OpenGL ES 2.0 Chromium)";

    private BrowserFingerprint() {
    }

    /** 指紋 payload 用的組合格式：{@code 廠商~渲染器}。 */
    public static String webglSignature() {
        return VENDOR + "~" + RENDERER;
    }

    /** dm_img_str：WebGL 版本字串的 base64。 */
    public static String dmImgStr() {
        return base64(WEBGL_VERSION);
    }

    /** dm_cover_img_str：渲染器接廠商後的 base64。 */
    public static String dmCoverImgStr() {
        return base64(RENDERER + VENDOR);
    }

    /** B站前端送出時會去掉 base64 尾端的 padding。 */
    private static String base64(String value) {
        String encoded = Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
        int end = encoded.length();
        while (end > 0 && encoded.charAt(end - 1) == '=') {
            end--;
        }
        return encoded.substring(0, end);
    }
}
