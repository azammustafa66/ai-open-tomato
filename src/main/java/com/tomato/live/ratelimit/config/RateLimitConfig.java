package com.tomato.live.ratelimit.config;

import com.tomato.live.ratelimit.service.RateLimiter;
import com.tomato.live.ratelimit.web.RateLimitFilter;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.lettuce.core.AbstractRedisClient;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.codec.RedisCodec;
import io.lettuce.core.codec.StringCodec;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Token buckets in Redis through Bucket4j's Lettuce backend, on a client and connection of their own: same
 * Redis, credentials, TLS and threads as the app's, but commands fail at once while Redis is unreachable
 * instead of piling up in a queue.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RateLimitProperties.class)
class RateLimitConfig {

    /** An idle bucket is full again after its refill time; keep it this much longer, then let Redis drop it. */
    private static final Duration KEEP_FULL_BUCKET_FOR = Duration.ofSeconds(10);
    /** Right after the security filters, so the signed-in user is known and 401s are already sent. */
    private static final int FILTER_ORDER = SecurityFilterProperties.DEFAULT_FILTER_ORDER + 1;
    /** Commands allowed in flight on the limiter's connection; more fail at once (and the request is allowed). */
    private static final int MAX_QUEUED_COMMANDS = 1_000;

    /** Shuts down only its own connections: the thread resources belong to the app's client. */
    @Bean(destroyMethod = "shutdown")
    RedisClient rateLimitRedisClient(LettuceConnectionFactory factory) {
        AbstractRedisClient shared = factory.getNativeClient();
        if (!(shared instanceof RedisClient)) {
            throw new IllegalStateException("Rate limiting supports a standalone Redis only, not "
                    + shared.getClass().getSimpleName());
        }
        RedisClient client = RedisClient.create(shared.getResources(), redisUri(factory));
        client.setOptions(shared.getOptions().mutate()
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .requestQueueSize(MAX_QUEUED_COMMANDS)
                .build());
        return client;
    }

    @Bean(destroyMethod = "close")
    StatefulRedisConnection<String, byte[]> rateLimitRedisConnection(RedisClient rateLimitRedisClient,
            RateLimitProperties properties) {
        StatefulRedisConnection<String, byte[]> connection =
                rateLimitRedisClient.connect(RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE));
        connection.setTimeout(properties.redisTimeout());
        return connection;
    }

    private static RedisURI redisUri(LettuceConnectionFactory factory) {
        RedisStandaloneConfiguration redis = factory.getStandaloneConfiguration();
        RedisURI.Builder uri = RedisURI.builder()
                .withHost(redis.getHostName())
                .withPort(redis.getPort())
                .withDatabase(redis.getDatabase())
                .withSsl(factory.isUseSsl());
        redis.getPassword().toOptional().ifPresent(password -> {
            if (redis.getUsername() == null) {
                uri.withPassword(password);
            } else {
                uri.withAuthentication(redis.getUsername(), password);
            }
        });
        return uri.build();
    }

    @Bean
    ProxyManager<String> rateLimitBuckets(StatefulRedisConnection<String, byte[]> rateLimitRedisConnection,
            RateLimitProperties properties) {
        return Bucket4jLettuce.casBasedBuilder(rateLimitRedisConnection)
                .expirationAfterWrite(
                        ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(KEEP_FULL_BUCKET_FOR))
                .requestTimeout(properties.redisTimeout())
                .build();
    }

    @Bean
    RateLimiter rateLimiter(ProxyManager<String> rateLimitBuckets, RateLimitProperties properties, Clock clock) {
        return new RateLimiter(rateLimitBuckets, properties.enabled(), clock);
    }

    @Bean
    FilterRegistrationBean<RateLimitFilter> rateLimitFilter(RateLimiter limiter,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver) {
        FilterRegistrationBean<RateLimitFilter> registration =
                new FilterRegistrationBean<>(new RateLimitFilter(limiter, resolver));
        registration.setOrder(FILTER_ORDER);
        return registration;
    }
}
