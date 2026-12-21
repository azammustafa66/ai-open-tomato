package com.tomato.live.auth;

/** The four actor roles. Stored as text in {@code users.role} and carried in the JWT {@code role} claim. */
public enum Role {
    CUSTOMER,
    RESTAURANT,
    RIDER,
    ADMIN
}
