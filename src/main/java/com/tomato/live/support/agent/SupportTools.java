package com.tomato.live.support.agent;

import com.tomato.live.order.dto.OrderFacts;
import com.tomato.live.order.dto.TrackedOrder;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.service.OrderTimeline;
import com.tomato.live.support.dto.SupportFacts;
import com.tomato.live.support.model.DelayReason;
import com.tomato.live.support.service.OrderDelays;
import com.tomato.live.tracking.service.OrderEta;
import java.util.List;
import java.util.OptionalLong;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;

/**
 * The support tools, bound to one caller's order. They take no order id, so the model cannot ask about any
 * other order. Each tool reads once and then returns the same answer, so the facts in the response are exactly
 * what the model was told. The status is pinned to the one the access check saw. Safe to call from the model's
 * thread and the request's thread.
 */
@RequiredArgsConstructor
public final class SupportTools {

    /** {@code get_order_status}. */
    public record OrderStatusResult(String orderId, String status, String paymentStatus, boolean riderAssigned) {}

    /** One {@code get_order_timeline} entry; {@code at} is ISO-8601. */
    public record TimelineEntry(String type, String fromStatus, String toStatus, String at) {}

    /** {@code get_rider_eta}: null when there is no estimate (finished, or the rider's position is unknown). */
    public record RiderEtaResult(Long etaSeconds) {}

    /** {@code get_delay_reason}. */
    public record DelayReasonResult(String delayReason) {}

    private final TrackedOrder order;
    private final OrderTimeline timeline;
    private final OrderEta etas;
    private final OrderDelays delays;

    private OrderFacts loaded;
    private RiderEtaResult eta;
    private DelayReason reason;

    @Tool(name = "get_order_status", description = "The current status of the customer's order (PLACED, "
            + "ACCEPTED, READY, PICKED_UP, DELIVERED or CANCELLED), its payment status, and whether a rider is "
            + "assigned.")
    public synchronized OrderStatusResult getOrderStatus() {
        return new OrderStatusResult(order.id().toString(), order.status().name(),
                orderFacts().paymentStatus().name(), order.riderId() != null);
    }

    @Tool(name = "get_order_timeline", description = "Everything that has happened to the customer's order, "
            + "oldest first: status changes and rider assignment, each with its time.")
    public synchronized List<TimelineEntry> getOrderTimeline() {
        return orderFacts().timeline().stream()
                .map(e -> new TimelineEntry(e.type(), name(e.from()), name(e.to()), e.at().toString()))
                .toList();
    }

    @Tool(name = "get_rider_eta", description = "Estimated seconds until the customer's order arrives, or null "
            + "when there is no estimate.")
    public synchronized RiderEtaResult getRiderEta() {
        if (eta == null) {
            OptionalLong seconds = etas.etaSeconds(order);
            eta = new RiderEtaResult(seconds.isPresent() ? seconds.getAsLong() : null);
        }
        return eta;
    }

    @Tool(name = "get_delay_reason", description = "Why the customer's order may be late: ON_TIME, "
            + "PAYMENT_PENDING, KITCHEN_DELAY, NO_RIDER_AVAILABLE or RIDER_DELAYED.")
    public synchronized DelayReasonResult getDelayReason() {
        return new DelayReasonResult(delayReason().name());
    }

    /** The facts as the tools return them; tools the model skipped run now. */
    public synchronized SupportFacts facts() {
        return new SupportFacts(order.status(), getRiderEta().etaSeconds(), delayReason());
    }

    private DelayReason delayReason() {
        if (reason == null) {
            reason = delays.refresh(orderFacts());
        }
        return reason;
    }

    private OrderFacts orderFacts() {
        if (loaded == null) {
            loaded = timeline.find(order.id())
                    .orElseThrow(() -> new IllegalStateException("Order " + order.id() + " disappeared"));
        }
        return loaded;
    }

    private static String name(OrderStatus status) {
        return status == null ? null : status.name();
    }
}
