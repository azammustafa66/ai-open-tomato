package com.tomato.live.support.agent;

import static org.assertj.core.api.Assertions.assertThat;


import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.support.dto.SupportFacts;
import com.tomato.live.support.model.DelayReason;
import com.tomato.live.support.model.Intent;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class AnswerTemplatesTest {

    private final AnswerTemplates templates = new AnswerTemplates();
    private final GroundingCheck grounding = new GroundingCheck();

    @ParameterizedTest
    @EnumSource(OrderStatus.class)
    void everyAnswerStatesExactlyTheFactsStatus(OrderStatus status) {
        for (Intent intent : Intent.values()) {
            for (DelayReason reason : DelayReason.values()) {
                String answer = templates.answer(intent, new SupportFacts(status, 900L, reason));

                assertThat(grounding.mentioned(answer)).as("%s / %s / %s: %s", status, intent, reason, answer)
                        .isEqualTo(Set.of(status));
            }
        }
    }

    @Test
    void whereGivesTheEtaInWholeMinutesRoundedUp() {
        String answer = templates.answer(Intent.WHERE, new SupportFacts(OrderStatus.PICKED_UP, 601L, DelayReason.ON_TIME));

        assertThat(answer).contains("picked up").contains("about 11 minutes");
    }

    @Test
    void anEtaUnderAMinuteReadsAsOneMinute() {
        String answer = templates.answer(Intent.WHERE, new SupportFacts(OrderStatus.PICKED_UP, 20L, DelayReason.ON_TIME));

        assertThat(answer).contains("about 1 minute.");
    }

    @Test
    void noEtaMeansNoArrivalSentence() {
        String answer = templates.answer(Intent.WHERE, new SupportFacts(OrderStatus.DELIVERED, null, DelayReason.ON_TIME));

        assertThat(answer).isEqualTo("Your order has been delivered.");
    }

    @Test
    void whyLateExplainsTheDelayReason() {
        assertThat(templates.answer(Intent.WHY_LATE, new SupportFacts(OrderStatus.READY, 300L,
                DelayReason.NO_RIDER_AVAILABLE))).contains("rider");
        assertThat(templates.answer(Intent.WHY_LATE, new SupportFacts(OrderStatus.ACCEPTED, 900L,
                DelayReason.KITCHEN_DELAY))).contains("kitchen");
        assertThat(templates.answer(Intent.WHY_LATE, new SupportFacts(OrderStatus.PLACED, 900L,
                DelayReason.PAYMENT_PENDING))).contains("payment");
        assertThat(templates.answer(Intent.WHY_LATE, new SupportFacts(OrderStatus.PICKED_UP, 900L,
                DelayReason.RIDER_DELAYED))).contains("longer than expected");
        assertThat(templates.answer(Intent.WHY_LATE, new SupportFacts(OrderStatus.PICKED_UP, 900L,
                DelayReason.ON_TIME))).contains("on schedule");
    }

    @Test
    void whereDoesNotTalkAboutDelays() {
        String answer = templates.answer(Intent.WHERE, new SupportFacts(OrderStatus.READY, 300L,
                DelayReason.NO_RIDER_AVAILABLE));

        assertThat(answer).doesNotContain("rider nearby");
    }

    @Test
    void otherSaysWhatSupportCanAnswer() {
        String answer = templates.answer(Intent.OTHER, new SupportFacts(OrderStatus.ACCEPTED, 900L, DelayReason.ON_TIME));

        assertThat(answer).contains("accepted").contains("where your order is");
    }
}
