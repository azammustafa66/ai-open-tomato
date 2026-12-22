package com.tomato.live.tracking.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;


import com.tomato.live.tracking.repository.TrackingStore;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.data.redis.listener.Topic;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;

class TrackingHubTest {

    private final RedisMessageListenerContainer container = mock(RedisMessageListenerContainer.class);
    private final TrackingHub hub = new TrackingHub(container, JsonMapper.builder().build());

    private Subscriber subscriber() {
        return new Subscriber(new SseEmitter(), 4, () -> { });
    }

    @Test
    void aFailedSubscribeLeavesNoSubscriberBehindAndTheNextStreamRetriesIt() {
        UUID orderId = UUID.randomUUID();
        Topic topic = new ChannelTopic(TrackingStore.channel(orderId));
        doThrow(new RedisConnectionFailureException("down")).doNothing()
                .when(container).addMessageListener(eq(hub), eq(topic));

        assertThatThrownBy(() -> hub.add(orderId, subscriber())).isInstanceOf(RedisConnectionFailureException.class);
        assertThat(hub.subscriberCount(orderId)).isZero();

        hub.add(orderId, subscriber());

        assertThat(hub.subscriberCount(orderId)).isEqualTo(1);
        verify(container, times(2)).addMessageListener(eq(hub), eq(topic));
    }

    @Test
    void aSecondStreamOnTheSameOrderDoesNotSubscribeAgain() {
        UUID orderId = UUID.randomUUID();
        doNothing().when(container).addMessageListener(any(TrackingHub.class), any(Topic.class));

        hub.add(orderId, subscriber());
        hub.add(orderId, subscriber());

        assertThat(hub.subscriberCount(orderId)).isEqualTo(2);
        verify(container, times(1)).addMessageListener(eq(hub), any(Topic.class));
    }
}
