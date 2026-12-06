package com.twitterhub.dto;

import com.twitterhub.entity.XCredential;

import java.time.Instant;

/** 憑證狀態。刻意不含 token 的任何部分(包含尾碼)。 */
public class XCredentialResponse {
    public boolean configured;
    /** UNSET / UNVERIFIED / VALID / INVALID */
    public String status;
    public Instant lastCheckedAt;
    public String lastError;
    public Instant updatedAt;

    public static XCredentialResponse from(XCredential c) {
        XCredentialResponse r = new XCredentialResponse();
        r.configured = c.getEncryptedToken() != null;
        r.status = c.getStatus().name();
        r.lastCheckedAt = c.getLastCheckedAt();
        r.lastError = c.getLastError();
        r.updatedAt = c.getUpdatedAt();
        return r;
    }
}
