package com.tomato.live.support.service;

import static org.assertj.core.api.Assertions.assertThat;


import com.tomato.live.support.model.Intent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class IntentClassifierTest {

    private final IntentClassifier intents = new IntentClassifier();

    @ParameterizedTest
    @ValueSource(strings = {"where is my order?", "Where's my food", "what is the status", "ETA please",
            "when will it arrive?", "how long until it gets here", "track my order", "Is it coming?"})
    void locationQuestionsAreWhere(String question) {
        assertThat(intents.classify(question)).isEqualTo(Intent.WHERE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"why is it late?", "WHY so slow", "there is a delay", "my order is delayed",
            "it's taking so long", "it is running late, where is it?", "why hasn't it arrived"})
    void delayQuestionsAreWhyLateEvenWhenTheyAlsoAskWhere(String question) {
        assertThat(intents.classify(question)).isEqualTo(Intent.WHY_LATE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"can I change my address", "I want a refund", "hello", "chocolate cake details",
            "my theta wave"})
    void anythingElseIsOther(String question) {
        assertThat(intents.classify(question)).isEqualTo(Intent.OTHER);
    }

    @Test
    void wordsInsideOtherWordsDoNotCount() {
        assertThat(intents.classify("chocolate")).isEqualTo(Intent.OTHER);
        assertThat(intents.classify("anywhere nice")).isEqualTo(Intent.OTHER);
    }

    @Test
    void intentsSerializeInSnakeCase() {
        assertThat(Intent.WHERE.wire()).isEqualTo("where");
        assertThat(Intent.WHY_LATE.wire()).isEqualTo("why_late");
        assertThat(Intent.OTHER.wire()).isEqualTo("other");
    }
}
