package com.twitterhub.dto;

import jakarta.validation.constraints.*;

public class RegisterRequest {
    @NotBlank
    @Email
    public String email;

    @NotBlank
    @Size(min = 3, max = 50, message = "使用者名稱長度要介於 3~50 字")
    public String username;

    @NotNull
    @Min(value = 1, message = "年齡不正確")
    @Max(value = 150, message = "年齡不正確")
    public Integer age;

    @NotBlank
    @Size(min = 6, max = 100, message = "密碼至少需要 6 碼")
    public String password;
}
