package com.tomato.live.support.service;

import static com.tomato.live.support.SupportFixtures.NOW;
import static com.tomato.live.support.SupportFixtures.ago;
import static com.tomato.live.support.SupportFixtures.moved;
import static com.tomato.live.support.SupportFixtures.order;
import static com.tomato.live.support.SupportFixtures.withEvents;
import static com.tomato.live.support.SupportFixtures.withReadyAt;
import static com.tomato.live.support.SupportFixtures.withRider;
import static java.time.Duration.ofMinutes;
import static java.time.Duration.ofSeconds;
import static org.assertj.core.api.Assertions.assertThat;


import com.tomato.live.dispatch.dto.DispatchStats;
import com.tomato.live.order.dto.OrderFacts;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.model.PaymentStatus;
import com.tomato.live.support.SupportFixtures;
import com.tomato.live.support.model.DelayReason;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class DelayClassifierTest {

    private static final DispatchStats NO_DISPATCH = new DispatchStats(0, 0);
    private static final Duration ONE_SECOND = ofSeconds(1);

    private final DelayClassifier classifier = new DelayClassifier(SupportFixtures.properties());

    private DelayReason classify(OrderFacts order) {
        return classifier.classify(order, NO_DISPATCH, List.of(), NOW);
    }

    /** A READY order accepted {@code kitchen} after creation took {@code kitchen} in the kitchen, ready just now. */
    private static OrderFacts readyAfterKitchen(Duration kitchen) {
        OrderFacts order = order(OrderStatus.READY, PaymentStatus.PAID, kitchen.plusMinutes(1));
        return withEvents(withReadyAt(order, NOW), moved(OrderStatus.PLACED, OrderStatus.ACCEPTED, NOW.minus(kitchen)),
                moved(OrderStatus.ACCEPTED, OrderStatus.READY, NOW));
    }

    private static OrderFacts pickedUp() {
        OrderFacts order = order(OrderStatus.PICKED_UP, PaymentStatus.PAID, ofMinutes(15));
        return withRider(withReadyAt(order, ago(ofMinutes(5))), ago(ofMinutes(5)));
    }

    @Test
    void aFreshPaidOrderIsOnTime() {
        assertThat(classify(order(OrderStatus.PLACED, PaymentStatus.PAID, ofMinutes(1)))).isEqualTo(DelayReason.ON_TIME);
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"DELIVERED", "CANCELLED"})
    void aFinishedOrderIsOnTimeWhateverHappenedBefore(OrderStatus status) {
        OrderFacts order = order(status, PaymentStatus.PENDING, ofMinutes(90));

        assertThat(classifier.classify(order, new DispatchStats(5, 5), List.of(100L, 200L, 300L), NOW))
                .isEqualTo(DelayReason.ON_TIME);
    }

    @Nested
    class PaymentPending {

        @Test
        void unpaidPlacedOrderPastTheThresholdIsPaymentPending() {
            assertThat(classify(order(OrderStatus.PLACED, PaymentStatus.PENDING, ofMinutes(5).plus(ONE_SECOND))))
                    .isEqualTo(DelayReason.PAYMENT_PENDING);
        }

        @Test
        void exactlyAtTheThresholdIsStillOnTime() {
            assertThat(classify(order(OrderStatus.PLACED, PaymentStatus.PENDING, ofMinutes(5))))
                    .isEqualTo(DelayReason.ON_TIME);
        }

        @Test
        void aPaidPlacedOrderIsNeverPaymentPending() {
            assertThat(classify(order(OrderStatus.PLACED, PaymentStatus.PAID, ofMinutes(30))))
                    .isEqualTo(DelayReason.ON_TIME);
        }
    }

    @Nested
    class KitchenDelay {

        @Test
        void stillAcceptedPastTheThresholdIsKitchenDelay() {
            OrderFacts order = withEvents(order(OrderStatus.ACCEPTED, PaymentStatus.PAID, ofMinutes(40)),
                    moved(OrderStatus.PLACED, OrderStatus.ACCEPTED, ago(ofMinutes(20).plus(ONE_SECOND))));

            assertThat(classify(order)).isEqualTo(DelayReason.KITCHEN_DELAY);
        }

        @Test
        void acceptedExactlyAtTheThresholdIsOnTime() {
            OrderFacts order = withEvents(order(OrderStatus.ACCEPTED, PaymentStatus.PAID, ofMinutes(40)),
                    moved(OrderStatus.PLACED, OrderStatus.ACCEPTED, ago(ofMinutes(20))));

            assertThat(classify(order)).isEqualTo(DelayReason.ON_TIME);
        }

        @Test
        void acceptedToReadyOverTheThresholdStaysKitchenDelayAfterwards() {
            assertThat(classify(readyAfterKitchen(ofMinutes(20).plus(ONE_SECOND))))
                    .isEqualTo(DelayReason.KITCHEN_DELAY);
        }

        @Test
        void acceptedToReadyAtTheThresholdIsOnTime() {
            assertThat(classify(readyAfterKitchen(ofMinutes(20)))).isEqualTo(DelayReason.ON_TIME);
        }

        @Test
        void withoutAnAcceptedEventTheOrdersCreationTimeIsTheStart() {
            assertThat(classify(order(OrderStatus.ACCEPTED, PaymentStatus.PAID, ofMinutes(21))))
                    .isEqualTo(DelayReason.KITCHEN_DELAY);
        }
    }

    @Nested
    class NoRiderAvailable {

        private OrderFacts readyUnassigned(Duration readyFor) {
            return withReadyAt(order(OrderStatus.READY, PaymentStatus.PAID, ofMinutes(10)), ago(readyFor));
        }

        @Test
        void oneExpiredOfferIsNoRiderAvailable() {
            assertThat(classifier.classify(readyUnassigned(ofSeconds(10)), new DispatchStats(1, 0), List.of(), NOW))
                    .isEqualTo(DelayReason.NO_RIDER_AVAILABLE);
        }

        @Test
        void twoDispatchRetriesAreNoRiderAvailable() {
            assertThat(classifier.classify(readyUnassigned(ofSeconds(10)), new DispatchStats(0, 2), List.of(), NOW))
                    .isEqualTo(DelayReason.NO_RIDER_AVAILABLE);
        }

        @Test
        void oneDispatchRetryIsNotEnough() {
            assertThat(classifier.classify(readyUnassigned(ofSeconds(10)), new DispatchStats(0, 1), List.of(), NOW))
                    .isEqualTo(DelayReason.ON_TIME);
        }

        @Test
        void readyAndUnassignedPastTheThresholdIsNoRiderAvailable() {
            assertThat(classify(readyUnassigned(ofMinutes(2).plus(ONE_SECOND))))
                    .isEqualTo(DelayReason.NO_RIDER_AVAILABLE);
        }

        @Test
        void readyAndUnassignedAtTheThresholdIsOnTime() {
            assertThat(classify(readyUnassigned(ofMinutes(2)))).isEqualTo(DelayReason.ON_TIME);
        }

        @Test
        void anAssignedReadyOrderIsNotWaitingForARider() {
            OrderFacts order = withRider(readyUnassigned(ofMinutes(10)), ago(ofMinutes(1)));

            assertThat(classify(order)).isEqualTo(DelayReason.ON_TIME);
        }

        @Test
        void expiredOffersBeforeAcceptanceStillExplainTheDelay() {
            assertThat(classifier.classify(pickedUp(), new DispatchStats(2, 0), List.of(), NOW))
                    .isEqualTo(DelayReason.NO_RIDER_AVAILABLE);
        }

        @Test
        void dispatchHistoryIsIgnoredBeforeTheOrderIsReady() {
            OrderFacts accepted = withEvents(order(OrderStatus.ACCEPTED, PaymentStatus.PAID, ofMinutes(3)),
                    moved(OrderStatus.PLACED, OrderStatus.ACCEPTED, ago(ofMinutes(2))));

            assertThat(classifier.classify(accepted, new DispatchStats(3, 3), List.of(), NOW))
                    .isEqualTo(DelayReason.ON_TIME);
        }
    }

    @Nested
    class RiderDelayed {

        @Test
        void threeGrowingEtaSamplesAddingAMinuteAreRiderDelayed() {
            assertThat(classifier.classify(pickedUp(), NO_DISPATCH, List.of(600L, 630L, 660L), NOW))
                    .isEqualTo(DelayReason.RIDER_DELAYED);
        }

        @Test
        void growthJustUnderAMinuteIsOnTime() {
            assertThat(classifier.classify(pickedUp(), NO_DISPATCH, List.of(600L, 630L, 659L), NOW))
                    .isEqualTo(DelayReason.ON_TIME);
        }

        @Test
        void onlyTheLastThreeSamplesCount() {
            assertThat(classifier.classify(pickedUp(), NO_DISPATCH, List.of(900L, 500L, 600L, 630L, 660L), NOW))
                    .isEqualTo(DelayReason.RIDER_DELAYED);
            assertThat(classifier.classify(pickedUp(), NO_DISPATCH, List.of(500L, 600L, 700L, 690L, 800L), NOW))
                    .isEqualTo(DelayReason.ON_TIME);
        }

        @Test
        void aFlatSampleBreaksTheStreak() {
            assertThat(classifier.classify(pickedUp(), NO_DISPATCH, List.of(600L, 600L, 700L), NOW))
                    .isEqualTo(DelayReason.ON_TIME);
        }

        @Test
        void fewerThanThreeSamplesIsOnTime() {
            assertThat(classifier.classify(pickedUp(), NO_DISPATCH, List.of(600L, 900L), NOW))
                    .isEqualTo(DelayReason.ON_TIME);
        }

        @Test
        void withoutARiderGrowingEtasAreNotTheRidersFault() {
            OrderFacts order = withReadyAt(order(OrderStatus.READY, PaymentStatus.PAID, ofMinutes(3)), ago(ofSeconds(30)));

            assertThat(classifier.classify(order, NO_DISPATCH, List.of(600L, 700L, 800L), NOW))
                    .isEqualTo(DelayReason.ON_TIME);
        }
    }

    @Nested
    class Priority {

        @Test
        void theEarliestCauseWins() {
            OrderFacts slowKitchen = withRider(readyAfterKitchen(ofMinutes(30)), ago(ofSeconds(30)));

            assertThat(classifier.classify(slowKitchen, new DispatchStats(3, 3), List.of(100L, 200L, 300L), NOW))
                    .isEqualTo(DelayReason.KITCHEN_DELAY);
        }

        @Test
        void noRiderBeatsRiderDelayed() {
            assertThat(classifier.classify(pickedUp(), new DispatchStats(1, 0), List.of(100L, 200L, 300L), NOW))
                    .isEqualTo(DelayReason.NO_RIDER_AVAILABLE);
        }
    }
}
