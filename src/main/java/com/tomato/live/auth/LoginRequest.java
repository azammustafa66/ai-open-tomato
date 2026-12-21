package com.tomato.live.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Login body. The password policy is not applied here: a wrong password is just INVALID_CREDENTIALS. */
record LoginRequest(
        @NotBlank @Email @Size(max = RegisterRequest.MAX_EMAIL_LENGTH) String email,
        @NotBlank String password) {}
