package com.twitterhub.dto;

import jakarta.validation.constraints.NotBlank;

public class SetXCredentialRequest {
    @NotBlank(message = "請貼上 auth_token")
    public String authToken;
}
