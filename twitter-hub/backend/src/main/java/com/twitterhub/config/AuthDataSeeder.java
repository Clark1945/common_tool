package com.twitterhub.config;

import com.twitterhub.entity.User;
import com.twitterhub.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 啟動時確保有一個管理者帳號 admin。
 * - 沒設 twitterhub.security.admin-password(開發)：不存在才建立，密碼 admin。
 * - 有設(正式環境，用環境變數 TWITTERHUB_ADMIN_PASSWORD)：每次啟動都讓 admin 的密碼等於它，
 *   所以資料庫從本機搬到伺服器、裡面還是舊的 admin/admin，一啟動就會被換掉。
 */
@Component
@Order(1)
public class AuthDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AuthDataSeeder.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Value("${twitterhub.security.admin-password:}")
    private String adminPassword;

    public AuthDataSeeder(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        boolean configured = adminPassword != null && !adminPassword.isBlank();
        var existing = userRepository.findByUsername("admin");
        if (existing.isPresent()) {
            User admin = existing.get();
            if (configured && !passwordEncoder.matches(adminPassword, admin.getPasswordHash())) {
                admin.setPasswordHash(passwordEncoder.encode(adminPassword));
                userRepository.save(admin);
                log.info("管理者 admin 的密碼已依 twitterhub.security.admin-password 更新");
            }
            return;
        }
        User admin = new User();
        admin.setUsername("admin");
        admin.setEmail("admin@localhost");
        admin.setAge(0);
        admin.setPasswordHash(passwordEncoder.encode(configured ? adminPassword : "admin"));
        userRepository.save(admin);
        if (configured) {
            log.info("已建立管理者帳號 admin(密碼來自設定)");
        } else {
            log.warn("已建立預設管理者帳號 admin/admin，請盡快到「變更密碼」換掉(對外部署務必設 TWITTERHUB_ADMIN_PASSWORD)");
        }
    }
}
