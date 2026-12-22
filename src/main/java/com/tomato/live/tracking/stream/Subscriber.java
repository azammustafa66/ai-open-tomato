package com.tomato.live.tracking.stream;

import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * One open SSE stream. Producers only {@link #offer} into a bounded queue and never touch the emitter, so a slow
 * or dead client can never block a ping or an order transaction. The subscriber's own virtual thread is the only
 * one that sends or completes. A full queue means the client is not keeping up: it is dropped.
 */
public final class Subscriber {

    private final SseEmitter emitter;
    private final BlockingQueue<Frame> queue;
    private final Runnable onClosed;
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile Thread drainer;

    public Subscriber(SseEmitter emitter, int capacity, Runnable onClosed) {
        this.emitter = emitter;
        this.queue = new ArrayBlockingQueue<>(capacity);
        this.onClosed = onClosed;
    }

    /** Queues a frame without blocking. False when the stream is closed, or was just closed for being full. */
    boolean offer(Frame frame) {
        if (closed.get()) {
            return false;
        }
        if (queue.offer(frame)) {
            return true;
        }
        close();
        return false;
    }

    /** Starts the drain thread: {@code first} (the snapshot) is sent before anything queued meanwhile. */
    public void start(Frame first) {
        Thread thread = Thread.ofVirtual().name("sse-subscriber").unstarted(() -> drain(first));
        drainer = thread;
        thread.start();
        if (closed.get()) {
            thread.interrupt();
        }
    }

    /** Idempotent: runs {@code onClosed} once and stops the drain thread, which then completes the emitter. */
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        onClosed.run();
        Thread thread = drainer;
        if (thread != null && thread != Thread.currentThread()) {
            thread.interrupt();
        }
    }

    private void drain(Frame first) {
        try {
            Frame frame = first;
            while (!closed.get()) {
                send(frame);
                if (frame.last()) {
                    break;
                }
                frame = queue.take();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | IllegalStateException e) {
            // The client went away or the emitter is already finished: nothing left to write to.
        } finally {
            close();
            completeQuietly();
        }
    }

    private void send(Frame frame) throws IOException {
        if (frame.isComment()) {
            emitter.send(SseEmitter.event().comment(frame.data()));
        } else {
            emitter.send(SseEmitter.event().name(frame.event()).data(frame.data(), MediaType.TEXT_PLAIN));
        }
    }

    private void completeQuietly() {
        try {
            emitter.complete();
        } catch (RuntimeException e) {
            // Already completed by the container (timeout, error or disconnect).
        }
    }
}
