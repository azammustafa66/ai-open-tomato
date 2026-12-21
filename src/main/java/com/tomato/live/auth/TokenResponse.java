package com.tomato.live.auth;

import java.util.UUID;

/** Register/login answer: a bearer token plus who it is for. */
record TokenResponse(String token, String tokenType, long expiresIn, UUID userId, Role role, UUID actorId) {

    static final String BEARER = "Bearer";
}
