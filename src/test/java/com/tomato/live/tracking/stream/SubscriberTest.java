package com.tomato.live.tracking.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;


import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class SubscriberTest {

    private static final int CAPACITY = 4;
    private static final Duration WAIT = Duration.ofSeconds(5);

    /** Records what would go on the wire; {@code gate} holds every send until opened (a stalled client). */
    static final class RecordingEmitter extends SseEmitter {
        final List<String> sent = new CopyOnWriteArrayList<>();
        final AtomicInteger completions = new AtomicInteger();
        final CountDownLatch gate;

        RecordingEmitter(boolean stalled) {
            gate = new CountDownLatch(stalled ? 1 : 0);
        }

        @Override
        public void send(SseEventBuilder builder) {
            try {
                gate.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            sent.add(builder.build().stream().map(d -> String.valueOf(d.getData())).collect(Collectors.joining()));
        }

        @Override
        public void complete() {
            completions.incrementAndGet();
        }
    }

    private final AtomicInteger closed = new AtomicInteger();

    private Subscriber subscriber(RecordingEmitter emitter) {
        return new Subscriber(emitter, CAPACITY, closed::incrementAndGet);
    }

    private static Frame event(String data) {
        return Frame.event("status", data, false);
    }

    @Test
    void theSnapshotGoesFirstThenBufferedFramesInOrder() {
        RecordingEmitter emitter = new RecordingEmitter(false);
        Subscriber subscriber = subscriber(emitter);

        assertThat(subscriber.offer(event("a"))).isTrue();
        assertThat(subscriber.offer(event("b"))).isTrue();
        subscriber.start(Frame.event("snapshot", "s", false));
        subscriber.offer(event("c"));

        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.sent).hasSize(4)
                .satisfies(list -> assertThat(String.join("|", list))
                        .containsSubsequence("event:snapshot", "s", "event:status", "a", "b", "c")));
        assertThat(emitter.completions).hasValue(0);
        assertThat(closed).hasValue(0);
    }

    @Test
    void aHeartbeatIsAnSseComment() {
        RecordingEmitter emitter = new RecordingEmitter(false);
        Subscriber subscriber = subscriber(emitter);
        subscriber.start(Frame.event("snapshot", "s", false));

        subscriber.offer(Frame.HEARTBEAT);

        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.sent).contains(":heartbeat\n\n"));
    }

    @Test
    void aLastFrameIsSentThenTheStreamCompletesAndCloses() {
        RecordingEmitter emitter = new RecordingEmitter(false);
        Subscriber subscriber = subscriber(emitter);
        subscriber.start(Frame.event("snapshot", "s", false));

        subscriber.offer(Frame.event("status", "done", true));

        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.completions).hasValue(1));
        assertThat(String.join("|", emitter.sent)).contains("done");
        assertThat(closed).hasValue(1);
        assertThat(subscriber.offer(event("late"))).isFalse();
    }

    @Test
    void aLastSnapshotEndsTheStreamRightAway() {
        RecordingEmitter emitter = new RecordingEmitter(false);
        Subscriber subscriber = subscriber(emitter);

        subscriber.start(Frame.event("snapshot", "terminal", true));

        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.completions).hasValue(1));
        assertThat(emitter.sent).hasSize(1);
        assertThat(closed).hasValue(1);
    }

    @Test
    void aFullQueueDropsTheSubscriberWithoutBlockingTheProducer() {
        RecordingEmitter emitter = new RecordingEmitter(true);
        Subscriber subscriber = subscriber(emitter);
        subscriber.start(Frame.event("snapshot", "s", false));

        long started = System.nanoTime();
        int accepted = 0;
        for (int i = 0; i < CAPACITY * 3; i++) {
            if (subscriber.offer(event("e" + i))) {
                accepted++;
            }
        }
        long tookMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertThat(tookMillis).isLessThan(500);
        assertThat(accepted).isBetween(CAPACITY, CAPACITY + 1);
        assertThat(closed).hasValue(1);
        emitter.gate.countDown();
        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.completions).hasValue(1));
    }

    @Test
    void closingStopsAnIdleDrainerAndCompletesOnce() {
        RecordingEmitter emitter = new RecordingEmitter(false);
        Subscriber subscriber = subscriber(emitter);
        subscriber.start(Frame.event("snapshot", "s", false));

        subscriber.close();
        subscriber.close();

        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.completions).hasValue(1));
        assertThat(closed).hasValue(1);
        assertThat(subscriber.offer(event("late"))).isFalse();
    }

    @Test
    void closedBeforeStartNeverSends() {
        RecordingEmitter emitter = new RecordingEmitter(false);
        Subscriber subscriber = subscriber(emitter);

        subscriber.close();
        subscriber.start(Frame.event("snapshot", "s", false));

        await().atMost(WAIT).untilAsserted(() -> assertThat(emitter.completions).hasValue(1));
        assertThat(emitter.sent).isEmpty();
        assertThat(closed).hasValue(1);
    }
}
