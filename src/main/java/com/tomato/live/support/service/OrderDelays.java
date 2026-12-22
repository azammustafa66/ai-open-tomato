package com.tomato.live.support.service;

import com.tomato.live.dispatch.service.DispatchHistory;
import com.tomato.live.order.dto.OrderFacts;
import com.tomato.live.order.service.OrderTimeline;
import com.tomato.live.support.model.DelayReason;
import com.tomato.live.tracking.service.OrderEta;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Classifies one order from the order, dispatch and tracking read APIs and stores the reason. Not transactional
 * itself: each read and the guarded write are their own short transactions, never an order transaction.
 */
@Service
@RequiredArgsConstructor
public class OrderDelays {

    private final OrderTimeline orders;
    private final DispatchHistory dispatch;
    private final OrderEta etas;
    private final DelayClassifier classifier;
    private final Clock clock;

    /** The order's reason now. Written for an active order; a finished order keeps the reason it last had. */
    public DelayReason refresh(UUID orderId) {
        return orders.find(orderId).map(this::refresh).orElse(DelayReason.ON_TIME);
    }

    public DelayReason refresh(OrderFacts order) {
        DelayReason reason = classifier.classify(order, dispatch.stats(order.id()), etas.recentEtaSeconds(order.id()),
                clock.instant());
        orders.recordDelayReason(order.id(), reason.name());
        return reason;
    }
}
