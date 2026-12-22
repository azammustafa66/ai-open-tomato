package com.tomato.live.auth.dto;

import com.tomato.live.auth.model.Role;
import java.util.UUID;

/** Register/login answer: a bearer token plus who it is for. */
public record TokenResponse(String token, String tokenType, long expiresIn, UUID userId, Role role, UUID actorId) {

    public static final String BEARER = "Bearer";
}
