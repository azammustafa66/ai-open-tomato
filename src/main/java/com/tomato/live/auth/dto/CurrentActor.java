package com.tomato.live.auth.dto;

import com.tomato.live.auth.model.Role;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * The caller behind a verified bearer token: {@code userId} (the {@code sub} claim), {@code role}, and
 * {@code actorId} (rider id, restaurant id, or the user id for customers and admins). Inject it with
 * {@code @AuthenticationPrincipal CurrentActor} or read it with {@link #current()}.
 */
@NamedInterface("api")
public record CurrentActor(UUID userId, Role role, UUID actorId) {

    /** The authenticated actor for this request; throws (rendered as 401) when there is none. */
    public static CurrentActor current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof CurrentActor actor) {
            return actor;
        }
        throw new AuthenticationCredentialsNotFoundException("No authenticated actor");
    }
}
