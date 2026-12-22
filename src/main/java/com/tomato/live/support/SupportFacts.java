package com.tomato.live.support;

import com.tomato.live.order.OrderStatus;

/** What the tools returned: the answer may state nothing beyond these. {@code etaSeconds} is null when none. */
public record SupportFacts(OrderStatus status, Long etaSeconds, DelayReason delayReason) {}
