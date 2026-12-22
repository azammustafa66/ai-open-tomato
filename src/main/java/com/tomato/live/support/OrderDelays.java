package com.tomato.live.support;

import com.tomato.live.dispatch.DispatchHistory;
import com.tomato.live.order.OrderFacts;
import com.tomato.live.order.OrderTimeline;
import com.tomato.live.tracking.OrderEta;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Classifies one order from the order, dispatch and tracking read APIs and stores the reason. Not transactional
 * itself: each read and the guarded write are their own short transactions, never an order transaction.
 */
@Service
class OrderDelays {

    private final OrderTimeline orders;
    private final DispatchHistory dispatch;
    private final OrderEta etas;
    private final DelayClassifier classifier;
    private final Clock clock;

    OrderDelays(OrderTimeline orders, DispatchHistory dispatch, OrderEta etas, DelayClassifier classifier,
            Clock clock) {
        this.orders = orders;
        this.dispatch = dispatch;
        this.etas = etas;
        this.classifier = classifier;
        this.clock = clock;
    }

    /** The order's reason now. Written for an active order; a finished order keeps the reason it last had. */
    DelayReason refresh(UUID orderId) {
        return orders.find(orderId).map(this::refresh).orElse(DelayReason.ON_TIME);
    }

    DelayReason refresh(OrderFacts order) {
        DelayReason reason = classifier.classify(order, dispatch.stats(order.id()), etas.recentEtaSeconds(order.id()),
                clock.instant());
        orders.recordDelayReason(order.id(), reason.name());
        return reason;
    }
}
