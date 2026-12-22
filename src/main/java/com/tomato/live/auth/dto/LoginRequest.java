package com.tomato.live.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Login body. The password policy is not applied here: a wrong password is just INVALID_CREDENTIALS. */
public record LoginRequest(
        @NotBlank @Email @Size(max = RegisterRequest.MAX_EMAIL_LENGTH) String email,
        @NotBlank String password) {}
