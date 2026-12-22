package com.tomato.live.dispatch.dto;

import org.springframework.modulith.NamedInterface;

/**
 * How dispatch went for one order: offers that expired unanswered, and DISPATCH runs that found no rider and
 * backed off ({@code attempts - 1} of the order's DISPATCH job; 0 once the job is gone).
 */
@NamedInterface("api")
public record DispatchStats(int expiredOffers, int dispatchRetries) {

    public static final DispatchStats NONE = new DispatchStats(0, 0);

    public DispatchStats {
        if (expiredOffers < 0 || dispatchRetries < 0) {
            throw new IllegalArgumentException("counts must not be negative");
        }
    }
}
