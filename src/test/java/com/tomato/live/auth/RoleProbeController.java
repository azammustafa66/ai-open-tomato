package com.tomato.live.auth;

import com.tomato.live.auth.dto.CurrentActor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Test-only endpoints guarded the way later phases guard theirs: one {@code @PreAuthorize} per method,
 * no role hierarchy (ADMIN passes only where it is listed).
 */
@RestController
@RequestMapping("/test/roles")
class RoleProbeController {

    @GetMapping("/customer")
    @PreAuthorize("hasRole('CUSTOMER')")
    CurrentActor customer(@AuthenticationPrincipal CurrentActor actor) {
        return actor;
    }

    @GetMapping("/restaurant")
    @PreAuthorize("hasRole('RESTAURANT')")
    CurrentActor restaurant(@AuthenticationPrincipal CurrentActor actor) {
        return actor;
    }

    @GetMapping("/rider")
    @PreAuthorize("hasRole('RIDER')")
    CurrentActor rider(@AuthenticationPrincipal CurrentActor actor) {
        return actor;
    }

    @GetMapping("/admin")
    @PreAuthorize("hasRole('ADMIN')")
    CurrentActor admin(@AuthenticationPrincipal CurrentActor actor) {
        return actor;
    }

    @GetMapping("/customer-or-admin")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN')")
    CurrentActor customerOrAdmin(@AuthenticationPrincipal CurrentActor actor) {
        return actor;
    }

    /** No role check: any authenticated actor, read through the static accessor instead of a parameter. */
    @GetMapping("/any")
    CurrentActor any() {
        return CurrentActor.current();
    }
}
