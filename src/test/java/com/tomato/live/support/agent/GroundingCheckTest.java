package com.tomato.live.support.agent;

import static org.assertj.core.api.Assertions.assertThat;


import com.tomato.live.order.model.OrderStatus;
import java.util.Set;
import org.junit.jupiter.api.Test;

class GroundingCheckTest {

    private final GroundingCheck grounding = new GroundingCheck();

    @Test
    void findsEveryStatusByItsPhrases() {
        assertThat(grounding.mentioned("It was placed a minute ago")).containsExactly(OrderStatus.PLACED);
        assertThat(grounding.mentioned("The kitchen is preparing it")).containsExactly(OrderStatus.ACCEPTED);
        assertThat(grounding.mentioned("It is being prepared")).containsExactly(OrderStatus.ACCEPTED);
        assertThat(grounding.mentioned("Your order is READY")).containsExactly(OrderStatus.READY);
        assertThat(grounding.mentioned("It's on its way!")).containsExactly(OrderStatus.PICKED_UP);
        assertThat(grounding.mentioned("out for delivery")).containsExactly(OrderStatus.PICKED_UP);
        assertThat(grounding.mentioned("status PICKED_UP")).containsExactly(OrderStatus.PICKED_UP);
        assertThat(grounding.mentioned("It was delivered")).containsExactly(OrderStatus.DELIVERED);
        assertThat(grounding.mentioned("It was canceled")).containsExactly(OrderStatus.CANCELLED);
    }

    @Test
    void phrasesInsideOtherWordsDoNotCount() {
        assertThat(grounding.mentioned("I already checked; the pickup point is replaced")).isEmpty();
    }

    @Test
    void anAnswerIsGroundedOnlyWhenItStatesNoOtherStatus() {
        assertThat(grounding.isGrounded("Your rider picked up the order", OrderStatus.PICKED_UP)).isTrue();
        assertThat(grounding.isGrounded("I can't see the status right now", OrderStatus.PICKED_UP)).isTrue();
        assertThat(grounding.isGrounded("It has been delivered", OrderStatus.PICKED_UP)).isFalse();
        assertThat(grounding.isGrounded("It's ready and on the way", OrderStatus.PICKED_UP)).isFalse();
        assertThat(grounding.mentioned("ready and on the way")).isEqualTo(Set.of(OrderStatus.READY, OrderStatus.PICKED_UP));
    }
}
