package com.twitterhub.controller;

import com.twitterhub.dto.*;
import com.twitterhub.security.AuthCookies;
import com.twitterhub.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final AuthCookies authCookies;

    public AuthController(AuthService authService, AuthCookies authCookies) {
        this.authService = authService;
        this.authCookies = authCookies;
    }

    @PostMapping("/register")
    public AuthResponse register(@Valid @RequestBody RegisterRequest req, HttpServletResponse response) {
        AuthResponse r = authService.register(req);
        response.addHeader(HttpHeaders.SET_COOKIE, authCookies.issue(r.token).toString());
        return r;
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest req, HttpServletResponse response) {
        AuthResponse r = authService.login(req);
        response.addHeader(HttpHeaders.SET_COOKIE, authCookies.issue(r.token).toString());
        return r;
    }

    /** 登出：清掉載入圖片用的 cookie(前端自己會清掉 localStorage 的 token)。 */
    @PostMapping("/logout")
    public void logout(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, authCookies.clear().toString());
    }

    /**
     * 需要帶有效 JWT 才能呼叫，前端登入後用這個確認目前是誰、JWT 還有沒有效。
     * 順便補發圖片用的 cookie：已經登入、還沒有這個 cookie 的人(例如更新程式之前登入的)不用重新登入。
     */
    @GetMapping("/me")
    public UserResponse me(Authentication authentication, HttpServletRequest request, HttpServletResponse response) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            response.addHeader(HttpHeaders.SET_COOKIE, authCookies.issue(header.substring(7)).toString());
        }
        return authService.me(authentication.getName());
    }

    @PostMapping("/forgot-password")
    public ForgotPasswordResponse forgotPassword(@Valid @RequestBody ForgotPasswordRequest req) {
        return authService.forgotPassword(req);
    }

    /** 需要登入(帶有效 JWT)才能呼叫；和忘記密碼不同，這裡要先驗證目前密碼正確。 */
    @PostMapping("/change-password")
    public void changePassword(Authentication authentication, @Valid @RequestBody ChangePasswordRequest req) {
        authService.changePassword(authentication.getName(), req);
    }

    @PostMapping("/reset-password")
    public void resetPassword(@Valid @RequestBody ResetPasswordRequest req) {
        authService.resetPassword(req);
    }
}
