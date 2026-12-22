package com.tomato.live.auth.controller;

import com.tomato.live.auth.dto.CurrentActor;
import com.tomato.live.auth.dto.LoginRequest;
import com.tomato.live.auth.dto.RegisterRequest;
import com.tomato.live.auth.dto.TokenResponse;
import com.tomato.live.auth.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Auth", description = "Email/password accounts and bearer tokens")
@RequiredArgsConstructor
class AuthController {

    private final AuthService service;

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    @SecurityRequirements
    @Operation(summary = "Register a customer, restaurant or rider and get a token",
            description = "RESTAURANT needs `name` and `location`; RIDER may set `capacity` (1-10, default 2). "
                    + "409 EMAIL_TAKEN if the email (case-insensitive) is in use.")
    TokenResponse register(@Valid @RequestBody RegisterRequest request) {
        return service.register(request);
    }

    @PostMapping("/login")
    @SecurityRequirements
    @Operation(summary = "Exchange email and password for a token",
            description = "401 INVALID_CREDENTIALS for an unknown email or a wrong password alike.")
    TokenResponse login(@Valid @RequestBody LoginRequest request) {
        return service.login(request);
    }

    @GetMapping("/me")
    @Operation(summary = "Who the bearer token belongs to")
    CurrentActor me(@AuthenticationPrincipal CurrentActor actor) {
        return actor;
    }
}
