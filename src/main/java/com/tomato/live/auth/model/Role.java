package com.tomato.live.auth.model;

import org.springframework.modulith.NamedInterface;

/** The four actor roles. Stored as text in {@code users.role} and carried in the JWT {@code role} claim. */
@NamedInterface("api")
public enum Role {
    CUSTOMER,
    RESTAURANT,
    RIDER,
    ADMIN
}
