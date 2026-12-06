package com.twitterhub.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public class ChangePasswordRequest {
    @NotBlank
    public String currentPassword;

    @NotBlank
    @Size(min = 6, max = 100, message = "密碼至少需要 6 碼")
    public String newPassword;
}
