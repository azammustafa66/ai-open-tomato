package com.tomato.live.tracking.config;

import com.tomato.live.tracking.stream.SubscriptionExecutor;
import com.tomato.live.tracking.stream.TrackingHub;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.data.redis.autoconfigure.RedisMessageListenerContainerConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TrackingProperties.class)
@RequiredArgsConstructor
class TrackingConfig implements SchedulingConfigurer {

    /**
     * Kept subscribed for the container's whole life, so the container is always listening: adding an order
     * channel then returns only once Redis has confirmed the SUBSCRIBE (no event lost before the snapshot).
     */
    static final String IDLE_CHANNEL = "tracking:idle";

    private final TrackingProperties properties;
    private final TrackingHub hub;

    /**
     * Replaces Boot's {@code redisMessageListenerContainer} (same name, same {@code spring.data.redis.listener.*}
     * settings), so the app has one subscription connection. Messages are dispatched inline, so one order's events
     * reach its subscribers in publish order; SUBSCRIBE work and reconnects run on {@link SubscriptionExecutor}.
     * The hub's handler only queues frames, so dispatch never blocks.
     */
    @Bean
    static RedisMessageListenerContainer redisMessageListenerContainer(
            RedisMessageListenerContainerConfigurer configurer, RedisConnectionFactory connections,
            SubscriptionExecutor subscriptionExecutor) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        configurer.configure(container, connections);
        container.setTaskExecutor(Runnable::run);
        container.setSubscriptionExecutor(subscriptionExecutor.executor());
        container.addMessageListener((message, pattern) -> { }, new ChannelTopic(IDLE_CHANNEL));
        return container;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedRateTask(hub::heartbeat, properties.heartbeatInterval());
    }
}
