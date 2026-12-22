package com.tomato.live.support.agent;

import com.tomato.live.order.dto.TrackedOrder;
import com.tomato.live.order.service.OrderTimeline;
import com.tomato.live.support.service.OrderDelays;
import com.tomato.live.tracking.service.OrderEta;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Makes the tools for one question, bound to the order the caller may see. */
@Component
@RequiredArgsConstructor
public class SupportToolsFactory {

    private final OrderTimeline timeline;
    private final OrderEta etas;
    private final OrderDelays delays;

    public SupportTools forOrder(TrackedOrder order) {
        return new SupportTools(order, timeline, etas, delays);
    }
}
