package com.twitterhub.service;

import com.twitterhub.entity.XCredential;
import com.twitterhub.repository.XCredentialRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.function.Function;
import java.util.regex.Pattern;

/** 管理 X 登入憑證：儲存(加密)、狀態追蹤，以及產生給 gallery-dl 用的臨時 cookie 檔。 */
@Service
public class XCredentialService {

    private static final Logger log = LoggerFactory.getLogger(XCredentialService.class);

    // auth_token 通常是 40 位十六進位；放寬成常見的 cookie 安全字元，擋掉空白、引號、換行、Tab 等
    private static final Pattern TOKEN_FORMAT = Pattern.compile("^[A-Za-z0-9%._~-]{20,200}$");

    private final XCredentialRepository repository;
    private final CredentialCipher cipher;

    public XCredentialService(XCredentialRepository repository, CredentialCipher cipher) {
        this.repository = repository;
        this.cipher = cipher;
    }

    public XCredential get() {
        return repository.findById(XCredential.SINGLETON_ID).orElseGet(XCredential::new);
    }

    /** 儲存新的 auth_token。格式不對丟 IllegalArgumentException(訊息不含 token 內容)。 */
    public XCredential setToken(String rawToken) {
        String token = rawToken == null ? "" : rawToken.trim();
        if (token.length() >= 2 && token.startsWith("\"") && token.endsWith("\"")) {
            token = token.substring(1, token.length() - 1);
        }
        if (!TOKEN_FORMAT.matcher(token).matches()) {
            throw new IllegalArgumentException(
                    "auth_token 格式不對：應該是 20~200 個英數字元(通常是 40 個)，不能含空白或引號。請只複製 Value 欄的值。");
        }
        XCredential c = get();
        c.setEncryptedToken(cipher.encrypt(token));
        c.setStatus(XCredential.Status.UNVERIFIED);
        c.setLastError(null);
        c.setLastCheckedAt(null);
        c.setUpdatedAt(Instant.now());
        return repository.save(c);
    }

    public XCredential clear() {
        XCredential c = get();
        c.setEncryptedToken(null);
        c.setStatus(XCredential.Status.UNSET);
        c.setLastError(null);
        c.setLastCheckedAt(null);
        c.setUpdatedAt(Instant.now());
        return repository.save(c);
    }

    /** 目前有沒有可以拿去用的憑證(已設定且沒被 X 拒絕過)。 */
    public boolean isUsable() {
        XCredential c = get();
        return c.getEncryptedToken() != null
                && (c.getStatus() == XCredential.Status.UNVERIFIED || c.getStatus() == XCredential.Status.VALID);
    }

    public void markValid() {
        XCredential c = get();
        if (c.getEncryptedToken() == null) {
            return;
        }
        c.setStatus(XCredential.Status.VALID);
        c.setLastError(null);
        c.setLastCheckedAt(Instant.now());
        repository.save(c);
    }

    public void markInvalid(String reason) {
        XCredential c = get();
        if (c.getEncryptedToken() == null) {
            return;
        }
        c.setStatus(XCredential.Status.INVALID);
        c.setLastError(reason);
        c.setLastCheckedAt(Instant.now());
        repository.save(c);
        log.warn("X 登入憑證已失效，登入型抓取暫停，請到管理頁重新貼上 auth_token: {}", reason);
    }

    /**
     * 把 auth_token 寫成 gallery-dl 吃的 Netscape cookie 檔(僅限本人讀寫)，呼叫 action，結束後一定刪除。
     *
     * @throws AuthRequiredException 沒有設定憑證，或存的憑證解不開(例如金鑰被換掉)
     */
    public <T> T withCookieFile(Function<Path, T> action) {
        XCredential c = get();
        String token = c.getEncryptedToken() == null ? null : cipher.decrypt(c.getEncryptedToken());
        if (token == null) {
            throw new AuthRequiredException("尚未設定 X 登入憑證，或憑證無法解密，請在管理頁重新貼上 auth_token");
        }
        Path file = null;
        try {
            file = Files.createTempFile("twh-cookie-", ".txt");
            restrictToOwner(file);
            String line = String.join("\t", ".x.com", "TRUE", "/", "TRUE", "0", "auth_token", token);
            Files.writeString(file, "# Netscape HTTP Cookie File\n" + line + "\n", StandardCharsets.UTF_8);
            return action.apply(file);
        } catch (IOException e) {
            throw new GalleryDlException("無法建立臨時 cookie 檔", e);
        } finally {
            if (file != null) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException e) {
                    log.warn("臨時 cookie 檔刪除失敗，請手動刪除: {}", file);
                }
            }
        }
    }

    /** 取得明文 token，只用來在錯誤訊息裡把它遮掉；沒有就回傳 null。 */
    String peekTokenForRedaction() {
        XCredential c = get();
        return c.getEncryptedToken() == null ? null : cipher.decrypt(c.getEncryptedToken());
    }

    private void restrictToOwner(Path file) {
        // POSIX 系統設 600；Windows 的臨時資料夾本來就是使用者專屬，這裡失敗不影響功能
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException | IOException ignored) {
            // 忽略
        }
    }
}
