package com.tomato.live.support.dto;

import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.support.model.DelayReason;

/** What the tools returned: the answer may state nothing beyond these. {@code etaSeconds} is null when none. */
public record SupportFacts(OrderStatus status, Long etaSeconds, DelayReason delayReason) {}
