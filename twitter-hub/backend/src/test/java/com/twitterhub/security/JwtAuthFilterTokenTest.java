package com.twitterhub.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class JwtAuthFilterTokenTest {

    private static MockHttpServletRequest request(String method, String uri) {
        MockHttpServletRequest r = new MockHttpServletRequest(method, uri);
        r.setRequestURI(uri);
        return r;
    }

    @Test
    void 標頭的token優先() {
        MockHttpServletRequest r = request("GET", "/api/collections");
        r.addHeader("Authorization", "Bearer abc");
        r.setCookies(new Cookie(AuthCookies.NAME, "cookie-token"));
        assertEquals("abc", JwtAuthFilter.extractToken(r));
    }

    @Test
    void 只有讀取media圖片才認cookie() {
        Cookie c = new Cookie(AuthCookies.NAME, "cookie-token");

        MockHttpServletRequest media = request("GET", "/media/collections/x/1_0.jpg");
        media.setCookies(c);
        assertEquals("cookie-token", JwtAuthFilter.extractToken(media));

        // API 不認 cookie：避免被跨站請求拿 cookie 去呼叫
        MockHttpServletRequest api = request("GET", "/api/collections");
        api.setCookies(c);
        assertNull(JwtAuthFilter.extractToken(api));

        // media 的非 GET 也不認
        MockHttpServletRequest post = request("POST", "/media/x");
        post.setCookies(c);
        assertNull(JwtAuthFilter.extractToken(post));
    }

    @Test
    void 沒有任何憑證就是null() {
        assertNull(JwtAuthFilter.extractToken(request("GET", "/media/a.jpg")));
    }
}
