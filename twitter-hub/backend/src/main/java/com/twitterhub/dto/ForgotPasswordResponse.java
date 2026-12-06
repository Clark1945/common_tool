package com.twitterhub.dto;

public class ForgotPasswordResponse {
    public String message;

    /**
     * 開發模式專用：直接把重設連結回傳給前端顯示，不走寄信流程。
     * 之後接上真的寄信服務後，這個欄位應該拿掉，只回傳 message。
     */
    public String devResetUrl;

    public ForgotPasswordResponse(String message, String devResetUrl) {
        this.message = message;
        this.devResetUrl = devResetUrl;
    }
}
