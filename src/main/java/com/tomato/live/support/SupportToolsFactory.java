package com.tomato.live.support;

import com.tomato.live.order.OrderTimeline;
import com.tomato.live.order.TrackedOrder;
import com.tomato.live.tracking.OrderEta;
import org.springframework.stereotype.Component;

/** Makes the tools for one question, bound to the order the caller may see. */
@Component
class SupportToolsFactory {

    private final OrderTimeline timeline;
    private final OrderEta etas;
    private final OrderDelays delays;

    SupportToolsFactory(OrderTimeline timeline, OrderEta etas, OrderDelays delays) {
        this.timeline = timeline;
        this.etas = etas;
        this.delays = delays;
    }

    SupportTools forOrder(TrackedOrder order) {
        return new SupportTools(order, timeline, etas, delays);
    }
}
