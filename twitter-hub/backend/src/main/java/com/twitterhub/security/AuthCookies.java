package com.twitterhub.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 登入後另外發一個 HttpOnly cookie 放 JWT，只用來讓瀏覽器載入 /media/ 的圖片時帶上登入狀態
 * (<img> 標籤沒辦法加 Authorization 標頭)。API 仍然用 Authorization 標頭，cookie 不會被拿來呼叫 API，
 * 所以不需要 CSRF 保護；SameSite=Lax 也讓別的網站無法在跨站請求裡帶著它。
 */
@Component
public class AuthCookies {

    public static final String NAME = "twh_token";

    @Value("${twitterhub.security.jwt-expiration-minutes}")
    private long expirationMinutes;

    /** 透過 HTTPS(例如 Cloudflare Tunnel)對外時要開，只在 HTTPS 連線才送 cookie。 */
    @Value("${twitterhub.security.cookie-secure:false}")
    private boolean secure;

    public ResponseCookie issue(String token) {
        return ResponseCookie.from(NAME, token).httpOnly(true).secure(secure).sameSite("Lax").path("/")
                .maxAge(Duration.ofMinutes(expirationMinutes)).build();
    }

    public ResponseCookie clear() {
        return ResponseCookie.from(NAME, "").httpOnly(true).secure(secure).sameSite("Lax").path("/")
                .maxAge(Duration.ZERO).build();
    }
}
