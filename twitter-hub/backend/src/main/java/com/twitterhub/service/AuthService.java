package com.twitterhub.service;

import com.twitterhub.dto.*;
import com.twitterhub.entity.PasswordResetToken;
import com.twitterhub.entity.User;
import com.twitterhub.repository.PasswordResetTokenRepository;
import com.twitterhub.repository.UserRepository;
import com.twitterhub.security.JwtService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.UUID;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository resetTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;

    @Value("${twitterhub.security.reset-token-expiration-minutes}")
    private long resetTokenExpirationMinutes;

    @Value("${twitterhub.security.dev-mode-password-reset}")
    private boolean devModePasswordReset;

    @Value("${twitterhub.security.frontend-base-url}")
    private String frontendBaseUrl;

    /** 對外部署時關掉：否則任何人都能自己註冊帳號進來看(收藏的是官方素材，只給自己看)。 */
    @Value("${twitterhub.security.registration-enabled:true}")
    private boolean registrationEnabled;

    /** 目前的「忘記密碼」沒有寄信功能；對外部署時關掉，密碼改由環境變數設定。 */
    @Value("${twitterhub.security.password-reset-enabled:true}")
    private boolean passwordResetEnabled;

    public AuthService(UserRepository userRepository,
                        PasswordResetTokenRepository resetTokenRepository,
                        PasswordEncoder passwordEncoder,
                        AuthenticationManager authenticationManager,
                        JwtService jwtService) {
        this.userRepository = userRepository;
        this.resetTokenRepository = resetTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.authenticationManager = authenticationManager;
        this.jwtService = jwtService;
    }

    @Transactional
    public AuthResponse register(RegisterRequest req) {
        if (!registrationEnabled) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "目前不開放註冊");
        }
        if (userRepository.existsByUsername(req.username)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "此使用者名稱已經被註冊");
        }
        if (userRepository.existsByEmail(req.email)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "此 email 已經被註冊");
        }
        User user = new User();
        user.setUsername(req.username);
        user.setEmail(req.email);
        user.setAge(req.age);
        user.setPasswordHash(passwordEncoder.encode(req.password));
        userRepository.save(user);
        log.info("新使用者註冊: {}", user.getUsername());
        return new AuthResponse(jwtService.generateToken(user.getUsername()), user.getUsername(), user.getEmail());
    }

    public AuthResponse login(LoginRequest req) {
        try {
            authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(req.username, req.password));
        } catch (BadCredentialsException e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "帳號或密碼錯誤");
        }
        User user = userRepository.findByUsername(req.username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "帳號或密碼錯誤"));
        return new AuthResponse(jwtService.generateToken(user.getUsername()), user.getUsername(), user.getEmail());
    }

    public UserResponse me(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "登入已失效，請重新登入"));
        return UserResponse.from(user);
    }

    @Transactional
    public ForgotPasswordResponse forgotPassword(ForgotPasswordRequest req) {
        if (!passwordResetEnabled) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "目前不開放忘記密碼，請聯絡管理者");
        }
        User user = userRepository.findByEmail(req.email)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到使用這個 email 的帳號"));

        PasswordResetToken resetToken = new PasswordResetToken();
        resetToken.setUser(user);
        resetToken.setToken(UUID.randomUUID().toString());
        resetToken.setExpiresAt(Instant.now().plusSeconds(resetTokenExpirationMinutes * 60));
        resetTokenRepository.save(resetToken);

        String resetUrl = frontendBaseUrl + "/reset-password?token=" + resetToken.getToken();
        log.info("使用者 {} 申請重設密碼，連結: {}", user.getUsername(), resetUrl);

        if (devModePasswordReset) {
            return new ForgotPasswordResponse("開發模式：請直接使用下方連結重設密碼", resetUrl);
        }
        // TODO: 接上真的寄信服務(EmailService)後，這裡改成寄信，不要把連結回傳給前端
        return new ForgotPasswordResponse("重設密碼連結已寄送到您的信箱", null);
    }

    /** 已登入狀態下主動換密碼，要先驗證目前密碼正確才能換，和忘記密碼流程(用一次性連結)分開。 */
    @Transactional
    public void changePassword(String username, ChangePasswordRequest req) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "登入已失效，請重新登入"));
        if (!passwordEncoder.matches(req.currentPassword, user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "目前密碼不正確");
        }
        user.setPasswordHash(passwordEncoder.encode(req.newPassword));
        userRepository.save(user);
        log.info("使用者 {} 已透過「變更密碼」更新密碼", user.getUsername());
    }

    @Transactional
    public void resetPassword(ResetPasswordRequest req) {
        if (!passwordResetEnabled) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "目前不開放重設密碼，請聯絡管理者");
        }
        PasswordResetToken resetToken = resetTokenRepository.findByToken(req.token)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "重設連結無效"));
        if (!resetToken.isUsable()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "重設連結已過期或已被使用過，請重新申請");
        }
        User user = resetToken.getUser();
        user.setPasswordHash(passwordEncoder.encode(req.newPassword));
        userRepository.save(user);
        resetToken.setUsedAt(Instant.now());
        resetTokenRepository.save(resetToken);
        log.info("使用者 {} 已完成密碼重設", user.getUsername());
    }
}
