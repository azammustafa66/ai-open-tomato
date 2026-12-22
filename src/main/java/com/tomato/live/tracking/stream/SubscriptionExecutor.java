package com.tomato.live.tracking.stream;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * Runs the listener container's SUBSCRIBE work and its reconnect back-off. Being a
 * {@link ScheduledExecutorService}, the back-off is scheduled instead of {@code Thread.sleep} on whatever thread saw
 * the failure (possibly a Netty event loop the ping path shares). Wrapped, not exposed as a bean of that type, so
 * Boot's own task scheduler auto-configuration does not back off.
 */
@Component
public class SubscriptionExecutor implements DisposableBean {

    private final ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("redis-subscription").daemon().factory());

    public ScheduledExecutorService executor() {
        return executor;
    }

    @Override
    public void destroy() {
        executor.shutdownNow();
    }
}
