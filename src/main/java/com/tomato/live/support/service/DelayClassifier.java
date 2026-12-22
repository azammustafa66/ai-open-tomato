package com.tomato.live.support.service;

import com.tomato.live.dispatch.dto.DispatchStats;
import com.tomato.live.order.dto.OrderFacts;
import com.tomato.live.order.dto.TimelineEvent;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.model.PaymentStatus;
import com.tomato.live.support.config.SupportProperties;
import com.tomato.live.support.model.DelayReason;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Rule-based delay reason over an order's timeline. The earliest cause in the order's life wins:
 * <ol>
 *   <li>PAYMENT_PENDING: still unpaid longer than {@code payment-pending-after} after creation;</li>
 *   <li>KITCHEN_DELAY: ACCEPTED→READY (or ACCEPTED→now while still accepted) longer than
 *       {@code kitchen-delay-after}; with no ACCEPTED event the order's creation is the start;</li>
 *   <li>NO_RIDER_AVAILABLE, once READY: an offer expired, dispatch backed off twice or more, or READY with no
 *       rider for longer than {@code unassigned-after};</li>
 *   <li>RIDER_DELAYED: with a rider, the last three ETA samples grow strictly and by at least
 *       {@code rider-delay-growth} in all;</li>
 * </ol>
 * otherwise ON_TIME. A finished order is always ON_TIME. Every threshold is exclusive: exactly at it is on time.
 */
@Component
@RequiredArgsConstructor
public class DelayClassifier {

    static final int MIN_DISPATCH_RETRIES = 2;
    static final int ETA_SAMPLES = 3;
    private static final String STATUS_CHANGED = "STATUS_CHANGED";
    private static final Set<OrderStatus> FINISHED = EnumSet.of(OrderStatus.DELIVERED, OrderStatus.CANCELLED);
    private static final Set<OrderStatus> AFTER_KITCHEN = EnumSet.of(OrderStatus.READY, OrderStatus.PICKED_UP);

    private final SupportProperties properties;

    DelayReason classify(OrderFacts order, DispatchStats dispatch, List<Long> etaSamples, Instant now) {
        if (FINISHED.contains(order.status())) {
            return DelayReason.ON_TIME;
        }
        if (paymentPending(order, now)) {
            return DelayReason.PAYMENT_PENDING;
        }
        if (kitchenDelayed(order, now)) {
            return DelayReason.KITCHEN_DELAY;
        }
        if (AFTER_KITCHEN.contains(order.status()) && noRider(order, dispatch, now)) {
            return DelayReason.NO_RIDER_AVAILABLE;
        }
        if (AFTER_KITCHEN.contains(order.status()) && order.riderId() != null && etaKeepsGrowing(etaSamples)) {
            return DelayReason.RIDER_DELAYED;
        }
        return DelayReason.ON_TIME;
    }

    private boolean paymentPending(OrderFacts order, Instant now) {
        return order.paymentStatus() == PaymentStatus.PENDING
                && longerThan(order.createdAt(), now, properties.paymentPendingAfter());
    }

    private boolean kitchenDelayed(OrderFacts order, Instant now) {
        Instant end = switch (order.status()) {
            case ACCEPTED -> now;
            case READY, PICKED_UP -> readyAt(order);
            default -> null;
        };
        Instant start = firstMoveTo(order, OrderStatus.ACCEPTED);
        return longerThan(start == null ? order.createdAt() : start, end, properties.kitchenDelayAfter());
    }

    private boolean noRider(OrderFacts order, DispatchStats dispatch, Instant now) {
        if (dispatch.expiredOffers() > 0 || dispatch.dispatchRetries() >= MIN_DISPATCH_RETRIES) {
            return true;
        }
        return order.status() == OrderStatus.READY && order.riderId() == null
                && longerThan(readyAt(order), now, properties.unassignedAfter());
    }

    private boolean etaKeepsGrowing(List<Long> samples) {
        if (samples.size() < ETA_SAMPLES) {
            return false;
        }
        List<Long> last = samples.subList(samples.size() - ETA_SAMPLES, samples.size());
        for (int i = 1; i < last.size(); i++) {
            if (last.get(i) <= last.get(i - 1)) {
                return false;
            }
        }
        return last.getLast() - last.getFirst() >= properties.riderDelayGrowth().toSeconds();
    }

    private static Instant readyAt(OrderFacts order) {
        return order.readyAt() != null ? order.readyAt() : firstMoveTo(order, OrderStatus.READY);
    }

    private static Instant firstMoveTo(OrderFacts order, OrderStatus to) {
        return order.timeline().stream()
                .filter(event -> STATUS_CHANGED.equals(event.type()) && event.to() == to)
                .map(TimelineEvent::at)
                .findFirst()
                .orElse(null);
    }

    private static boolean longerThan(Instant start, Instant end, Duration threshold) {
        return start != null && end != null && Duration.between(start, end).compareTo(threshold) > 0;
    }
}
