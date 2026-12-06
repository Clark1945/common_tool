package com.twitterhub.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.http.HttpStatus;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * 策略：
 * - 只有登入、註冊、忘記/重設密碼、登出這幾個入口開放；其餘 API 一律要登入。
 * - /media/ 的圖片也要登入(瀏覽器用登入時發的 HttpOnly cookie，見 AuthCookies)。
 * - 註冊與忘記密碼在正式環境會被關掉(設定 registration-enabled / password-reset-enabled)。
 * - H2 管理介面只有在 spring.h2.console.enabled=true(開發用)時才開放，正式環境是關的。
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final JwtAuthFilter jwtAuthFilter;

    @Value("${spring.h2.console.enabled:false}")
    private boolean h2ConsoleEnabled;

    /** 允許跨來源呼叫 API 的來源(開發時 Vite 在 localhost)；正式環境前後端同一個網址，用不到跨來源。 */
    @Value("${twitterhub.security.allowed-origins:http://localhost:*}")
    private List<String> allowedOrigins;

    public SecurityConfig(JwtAuthFilter jwtAuthFilter) {
        this.jwtAuthFilter = jwtAuthFilter;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }

    @Bean
    public DaoAuthenticationProvider authenticationProvider(UserDetailsServiceImpl uds, PasswordEncoder encoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(uds);
        provider.setPasswordEncoder(encoder);
        return provider;
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        // 開發階段 Vite dev server 固定在 http://localhost:5173
        config.setAllowedOriginPatterns(allowedOrigins);
        config.setAllowCredentials(true);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .csrf(csrf -> csrf.disable()) // 無狀態 JWT API，不用 session cookie，不需要 CSRF 保護
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(headers -> headers.frameOptions(frame -> frame.sameOrigin())) // 開發時讓 /h2-console 能正常顯示
                // 沒登入就呼叫需要登入的 API 時回乾淨的 401，不要用預設的空白 403
                .exceptionHandling(ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .authorizeHttpRequests(auth -> auth
                        // /error 一定要開放：controller 丟例外(驗證失敗、401、409...)時 Spring Boot
                        // 會內部轉發到這裡產生錯誤內容，沒開放的話錯誤回應會被 Security 蓋成空的 403
                        .requestMatchers("/error").permitAll()
                        // 注意：不能整段 /api/auth/** 都開放，/api/auth/me 要排除在外，
                        // 否則沒登入也會直接打進 controller，authentication 會是 null
                        .requestMatchers("/api/auth/register", "/api/auth/login", "/api/auth/logout",
                                "/api/auth/forgot-password", "/api/auth/reset-password").permitAll()
                        .requestMatchers(h2ConsoleEnabled ? new String[]{"/h2-console/**"} : new String[0]).permitAll()
                        .anyRequest().authenticated()   // 包含 /media/**
                )
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
