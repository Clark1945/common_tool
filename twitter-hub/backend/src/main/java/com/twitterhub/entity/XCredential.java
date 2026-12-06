package com.twitterhub.entity;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * 登入型抓取(gallery-dl)使用的 X 登入憑證。整個系統只有一筆(id 固定為 1)。
 * auth_token 以 AES-GCM 加密後才存入資料庫，絕不回傳給前端，也不寫進 log。
 */
@Entity
@Table(name = "x_credential")
public class XCredential {

    public static final long SINGLETON_ID = 1L;

    @Id
    private Long id = SINGLETON_ID;

    /** 加密後的 auth_token(Base64)，null 代表尚未設定 */
    @Column(length = 1000)
    private String encryptedToken;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Status status = Status.UNSET;

    private Instant lastCheckedAt;

    @Column(length = 1000)
    private String lastError;

    private Instant updatedAt;

    public enum Status {
        /** 尚未設定 */
        UNSET,
        /** 已設定，還沒有成功抓取過 */
        UNVERIFIED,
        /** 上一次使用成功 */
        VALID,
        /** X 拒絕了這個憑證(過期、登出、被作廢)，需要重新貼 */
        INVALID
    }

    public Long getId() { return id; }
    public String getEncryptedToken() { return encryptedToken; }
    public void setEncryptedToken(String encryptedToken) { this.encryptedToken = encryptedToken; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public Instant getLastCheckedAt() { return lastCheckedAt; }
    public void setLastCheckedAt(Instant lastCheckedAt) { this.lastCheckedAt = lastCheckedAt; }
    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
