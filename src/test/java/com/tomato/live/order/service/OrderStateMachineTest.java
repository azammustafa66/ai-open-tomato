package com.tomato.live.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;


import com.tomato.live.auth.model.Role;
import com.tomato.live.common.exception.ApiException;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.model.Transition;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;

/**
 * Every (role, from, to) triple against an independently written expectation: legal for that role, illegal
 * (409 ILLEGAL_TRANSITION) or the wrong role (403 FORBIDDEN).
 */
class OrderStateMachineTest {

    private enum Outcome { ALLOWED, ILLEGAL, FORBIDDEN }

    private static final Map<String, Role> FORWARD_PERFORMER = Map.of(
            "PLACED>ACCEPTED", Role.RESTAURANT,
            "ACCEPTED>READY", Role.RESTAURANT,
            "READY>PICKED_UP", Role.RIDER,
            "PICKED_UP>DELIVERED", Role.RIDER);

    private static final Set<OrderStatus> CANCELLABLE =
            Set.of(OrderStatus.PLACED, OrderStatus.ACCEPTED, OrderStatus.READY);

    private static final Map<Role, Set<OrderStatus>> CANCEL_WINDOW = Map.of(
            Role.CUSTOMER, Set.of(OrderStatus.PLACED),
            Role.RESTAURANT, Set.of(OrderStatus.PLACED, OrderStatus.ACCEPTED),
            Role.ADMIN, Set.of(OrderStatus.PLACED, OrderStatus.ACCEPTED, OrderStatus.READY));

    private static Outcome expected(Role role, OrderStatus from, OrderStatus to) {
        if (to == OrderStatus.CANCELLED) {
            if (!CANCELLABLE.contains(from)) {
                return Outcome.ILLEGAL;
            }
            if (!CANCEL_WINDOW.containsKey(role)) {
                return Outcome.FORBIDDEN;
            }
            return CANCEL_WINDOW.get(role).contains(from) ? Outcome.ALLOWED : Outcome.ILLEGAL;
        }
        Role performer = FORWARD_PERFORMER.get(from + ">" + to);
        if (performer == null) {
            return Outcome.ILLEGAL;
        }
        return performer == role ? Outcome.ALLOWED : Outcome.FORBIDDEN;
    }

    static Stream<Arguments> everyTriple() {
        return Arrays.stream(Role.values()).flatMap(role -> Arrays.stream(OrderStatus.values())
                .flatMap(from -> Arrays.stream(OrderStatus.values())
                        .map(to -> Arguments.of(role, from, to, expected(role, from, to)))));
    }

    @ParameterizedTest(name = "{0}: {1} -> {2} is {3}")
    @MethodSource("everyTriple")
    void eachTripleHasTheExpectedOutcome(Role role, OrderStatus from, OrderStatus to, Outcome outcome) {
        ApiException error = catchThrowableOfType(ApiException.class, () -> OrderStateMachine.plan(role, from, to));

        switch (outcome) {
            case ALLOWED -> assertThat(error).isNull();
            case ILLEGAL -> {
                assertThat(error).isNotNull();
                assertThat(error.status()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(error.code()).isEqualTo("ILLEGAL_TRANSITION");
                assertThat(error.getMessage()).contains(from.name()).contains(to.name());
            }
            case FORBIDDEN -> {
                assertThat(error).isNotNull();
                assertThat(error.status()).isEqualTo(HttpStatus.FORBIDDEN);
                assertThat(error.code()).isEqualTo("FORBIDDEN");
            }
        }
    }

    static Stream<Arguments> legalTransitionsAndTheirGuards() {
        return Stream.of(
                Arguments.of(Role.RESTAURANT, OrderStatus.PLACED, OrderStatus.ACCEPTED, Transition.Party.RESTAURANT, true),
                Arguments.of(Role.RESTAURANT, OrderStatus.ACCEPTED, OrderStatus.READY, Transition.Party.RESTAURANT, false),
                Arguments.of(Role.RIDER, OrderStatus.READY, OrderStatus.PICKED_UP, Transition.Party.RIDER, false),
                Arguments.of(Role.RIDER, OrderStatus.PICKED_UP, OrderStatus.DELIVERED, Transition.Party.RIDER, false),
                Arguments.of(Role.CUSTOMER, OrderStatus.PLACED, OrderStatus.CANCELLED, Transition.Party.CUSTOMER, false),
                Arguments.of(Role.RESTAURANT, OrderStatus.PLACED, OrderStatus.CANCELLED, Transition.Party.RESTAURANT, false),
                Arguments.of(Role.RESTAURANT, OrderStatus.ACCEPTED, OrderStatus.CANCELLED, Transition.Party.RESTAURANT, false),
                Arguments.of(Role.ADMIN, OrderStatus.READY, OrderStatus.CANCELLED, Transition.Party.NONE, false));
    }

    @ParameterizedTest(name = "{0}: {1} -> {2} pins {3}, needs payment={4}")
    @MethodSource("legalTransitionsAndTheirGuards")
    void legalTransitionCarriesTheCasGuard(
            Role role, OrderStatus from, OrderStatus to, Transition.Party party, boolean requiresPayment) {
        Transition transition = OrderStateMachine.plan(role, from, to);

        assertThat(transition.from()).isEqualTo(from);
        assertThat(transition.to()).isEqualTo(to);
        assertThat(transition.party()).isEqualTo(party);
        assertThat(transition.requiresPayment()).isEqualTo(requiresPayment);
    }
}
