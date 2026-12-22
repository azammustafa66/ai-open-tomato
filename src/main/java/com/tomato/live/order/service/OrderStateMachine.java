package com.tomato.live.order.service;

import com.tomato.live.auth.model.Role;
import com.tomato.live.common.exception.ApiException;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.model.Transition;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;

/**
 * The order lifecycle as data. {@link #plan} says whether a role may move an order from one status to
 * another and which guards the compare-and-set must carry; it never touches the database.
 *
 * <pre>
 * PLACED -restaurant, paid-> ACCEPTED -restaurant-> READY -rider-> PICKED_UP -rider-> DELIVERED
 * cancel: customer from PLACED; restaurant from PLACED, ACCEPTED; admin from PLACED, ACCEPTED, READY
 * </pre>
 *
 * A move that is no edge of the lifecycle (or a cancel outside the caller's window) is 409
 * ILLEGAL_TRANSITION; a real edge attempted by the wrong role is 403 FORBIDDEN.
 */
final class OrderStateMachine {

    private record Edge(OrderStatus from, OrderStatus to) {
    }

    private static final Map<Edge, Transition> FORWARD = Map.of(
            new Edge(OrderStatus.PLACED, OrderStatus.ACCEPTED),
            new Transition(OrderStatus.PLACED, OrderStatus.ACCEPTED, Transition.Party.RESTAURANT, true),
            new Edge(OrderStatus.ACCEPTED, OrderStatus.READY),
            new Transition(OrderStatus.ACCEPTED, OrderStatus.READY, Transition.Party.RESTAURANT, false),
            new Edge(OrderStatus.READY, OrderStatus.PICKED_UP),
            new Transition(OrderStatus.READY, OrderStatus.PICKED_UP, Transition.Party.RIDER, false),
            new Edge(OrderStatus.PICKED_UP, OrderStatus.DELIVERED),
            new Transition(OrderStatus.PICKED_UP, OrderStatus.DELIVERED, Transition.Party.RIDER, false));

    private static final Set<OrderStatus> CANCELLABLE =
            Set.of(OrderStatus.PLACED, OrderStatus.ACCEPTED, OrderStatus.READY);

    private static final Map<Role, Set<OrderStatus>> CANCEL_WINDOW = Map.of(
            Role.CUSTOMER, Set.of(OrderStatus.PLACED),
            Role.RESTAURANT, Set.of(OrderStatus.PLACED, OrderStatus.ACCEPTED),
            Role.ADMIN, CANCELLABLE);

    private OrderStateMachine() {
    }

    static Transition plan(Role role, OrderStatus from, OrderStatus to) {
        return to == OrderStatus.CANCELLED ? planCancel(role, from) : planForward(role, from, to);
    }

    private static Transition planForward(Role role, OrderStatus from, OrderStatus to) {
        Transition transition = FORWARD.get(new Edge(from, to));
        if (transition == null) {
            throw illegal(from, to);
        }
        if (!performs(role, transition.party())) {
            throw forbidden(from, to);
        }
        return transition;
    }

    private static Transition planCancel(Role role, OrderStatus from) {
        OrderStatus to = OrderStatus.CANCELLED;
        if (!CANCELLABLE.contains(from)) {
            throw illegal(from, to);
        }
        Set<OrderStatus> window = CANCEL_WINDOW.get(role);
        if (window == null) {
            throw forbidden(from, to);
        }
        if (!window.contains(from)) {
            throw illegal(from, to);
        }
        return new Transition(from, to, cancellingParty(role), false);
    }

    private static Transition.Party cancellingParty(Role role) {
        return switch (role) {
            case CUSTOMER -> Transition.Party.CUSTOMER;
            case RESTAURANT -> Transition.Party.RESTAURANT;
            case RIDER -> Transition.Party.RIDER;
            case ADMIN -> Transition.Party.NONE;
        };
    }

    private static boolean performs(Role role, Transition.Party party) {
        return switch (party) {
            case CUSTOMER -> role == Role.CUSTOMER;
            case RESTAURANT -> role == Role.RESTAURANT;
            case RIDER -> role == Role.RIDER;
            case NONE -> role == Role.ADMIN;
        };
    }

    static ApiException illegal(OrderStatus from, OrderStatus to) {
        return new ApiException(HttpStatus.CONFLICT, "ILLEGAL_TRANSITION",
                "Cannot move an order from " + from + " to " + to);
    }

    private static ApiException forbidden(OrderStatus from, OrderStatus to) {
        return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                "Your role may not move this order from " + from + " to " + to);
    }
}
