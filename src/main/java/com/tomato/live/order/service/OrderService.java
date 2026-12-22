package com.tomato.live.order.service;

import com.tomato.live.auth.dto.CurrentActor;
import com.tomato.live.common.exception.ApiException;
import com.tomato.live.order.dto.OrderView;
import com.tomato.live.order.event.OrderReady;
import com.tomato.live.order.event.OrderStatusChanged;
import com.tomato.live.order.model.IdempotencyKey;
import com.tomato.live.order.model.NewOrder;
import com.tomato.live.order.model.OrderRecord;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.model.PaymentStatus;
import com.tomato.live.order.model.Transition;
import com.tomato.live.order.repository.OrderRepository;
import com.tomato.live.restaurant.service.RestaurantDirectory;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Creates orders idempotently, moves them through the lifecycle with compare-and-set, and reads them. */
@Service
@RequiredArgsConstructor
public class OrderService {

    /** The order a create call answers with; {@code replayed} when an earlier call with the same key made it. */
    public record Created(OrderView order, boolean replayed) {
    }

    static final String CREATED_EVENT = "CREATED";
    static final String STATUS_CHANGED_EVENT = "STATUS_CHANGED";

    private final OrderRepository orders;
    private final RestaurantDirectory restaurants;
    private final ApplicationEventPublisher events;

    /**
     * One transaction: claim the key first, then create. Any failure after the claim (unknown restaurant)
     * rolls the claim back, so the key stays free for a corrected retry.
     */
    @Transactional
    public Created create(CurrentActor customer, IdempotencyKey key, NewOrder order) {
        UUID customerId = customer.actorId();
        UUID orderId = UUID.randomUUID();
        if (!orders.claimKey(customerId, key, order.requestHash(), orderId)) {
            return replay(customerId, key, order);
        }
        if (!restaurants.exists(order.restaurantId())) {
            throw new ApiException(HttpStatus.NOT_FOUND, "RESTAURANT_NOT_FOUND", "No restaurant with that id");
        }
        orders.insert(orderId, customerId, order);
        orders.insertEvent(orderId, CREATED_EVENT, null, OrderStatus.PLACED, customer.role(), customerId);
        return new Created(OrderView.of(load(orderId)), false);
    }

    /** The key was already used by this customer: same request answers with that order, a different one is 409. */
    private Created replay(UUID customerId, IdempotencyKey key, NewOrder order) {
        OrderRepository.StoredKey stored = orders.findKey(customerId, key)
                .orElseThrow(() -> new IllegalStateException("Idempotency key conflicted but cannot be read"));
        if (!stored.requestHash().equals(order.requestHash())) {
            throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED",
                    "This Idempotency-Key was already used with a different request body");
        }
        return new Created(OrderView.of(load(stored.orderId())), true);
    }

    /**
     * Checks in order: the caller is a party (else 404), the move is legal for their role (409 / 403), the
     * order is paid when accepting (409 PAYMENT_PENDING); then the compare-and-set. If it matches no row,
     * the order changed under us: the fresh state decides the error, and a lost race is always 409.
     */
    @Transactional
    public OrderView changeStatus(CurrentActor actor, UUID orderId, OrderStatus to) {
        OrderRecord current = visible(actor, orderId);
        Transition transition = checked(actor, current, to);
        if (orders.compareAndSet(orderId, transition, actor.actorId()) != 1) {
            checked(actor, visible(actor, orderId), to);
            throw OrderStateMachine.illegal(transition.from(), to);
        }
        orders.insertEvent(orderId, STATUS_CHANGED_EVENT, transition.from(), to, actor.role(), actor.actorId());
        OrderRecord updated = load(orderId);
        publish(updated, transition);
        return OrderView.of(updated);
    }

    @Transactional(readOnly = true)
    public OrderView get(CurrentActor actor, UUID orderId) {
        return OrderView.of(visible(actor, orderId));
    }

    private static Transition checked(CurrentActor actor, OrderRecord order, OrderStatus to) {
        Transition transition = OrderStateMachine.plan(actor.role(), order.status(), to);
        if (transition.requiresPayment() && order.paymentStatus() != PaymentStatus.PAID) {
            throw new ApiException(HttpStatus.CONFLICT, "PAYMENT_PENDING", "The order is not paid yet");
        }
        return transition;
    }

    private void publish(OrderRecord order, Transition transition) {
        Instant at = order.updatedAt();
        events.publishEvent(new OrderStatusChanged(order.id(), transition.from(), transition.to(), at));
        if (transition.to() == OrderStatus.READY) {
            events.publishEvent(new OrderReady(order.id(), order.restaurantId(), order.readyAt()));
        }
    }

    /** Non-parties get the same 404 as a missing order, so order ids cannot be probed. */
    private OrderRecord visible(CurrentActor actor, UUID orderId) {
        return orders.find(orderId).filter(order -> order.visibleTo(actor)).orElseThrow(OrderService::notFound);
    }

    private OrderRecord load(UUID orderId) {
        return orders.find(orderId).orElseThrow(() -> new IllegalStateException("Order vanished: " + orderId));
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "No such order");
    }
}
