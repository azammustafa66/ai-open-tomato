package com.tomato.live.tracking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;


import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A real HTTP client for GET /api/orders/{id}/track that parses the SSE frames as they arrive. */
final class SseClient implements AutoCloseable {

    static final Duration WAIT = Duration.ofSeconds(5);
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** One frame: a named event with JSON data, or a comment (event null). */
    record SseFrame(String event, String data, String comment) {
        JsonNode json() {
            return JSON.readTree(data);
        }

        boolean isComment() {
            return comment != null;
        }
    }

    private static final SseFrame END = new SseFrame(null, null, null);

    private final HttpResponse<Stream<String>> response;
    private final BlockingQueue<SseFrame> frames = new LinkedBlockingQueue<>();
    private boolean ended;

    private SseClient(HttpResponse<Stream<String>> response) {
        this.response = response;
        if (response.statusCode() == 200) {
            Thread.ofVirtual().start(this::read);
        }
    }

    static SseClient open(int port, UUID orderId, String bearer) {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/orders/" + orderId + "/track"))
                .header("Accept", "text/event-stream")
                .timeout(Duration.ofMinutes(1))
                .GET();
        if (bearer != null) {
            request.header("Authorization", bearer);
        }
        try {
            return new SseClient(HTTP.send(request.build(), BodyHandlers.ofLines()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    int status() {
        return response.statusCode();
    }

    String contentType() {
        return response.headers().firstValue("Content-Type").orElse("");
    }

    /** The whole body of a non-streaming (error) response. */
    JsonNode errorBody() {
        return JSON.readTree(response.body().collect(Collectors.joining("\n")));
    }

    /** The next event, skipping heartbeats; fails when none arrives in time or the stream ended. */
    SseFrame next() {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (true) {
            SseFrame frame = nextAny(Duration.ofNanos(Math.max(0, deadline - System.nanoTime())));
            if (!frame.isComment()) {
                return frame;
            }
        }
    }

    /** The next frame of any kind, heartbeats included. */
    SseFrame nextAny() {
        return nextAny(WAIT);
    }

    private SseFrame nextAny(Duration wait) {
        SseFrame frame = poll(wait).orElseGet(() -> fail("No SSE event within " + WAIT));
        if (frame == END) {
            ended = true;
            return fail("The stream ended");
        }
        return frame;
    }

    /** The next event, which must be {@code event}. */
    JsonNode expect(String event) {
        SseFrame frame = next();
        assertThat(frame.event()).as("event of %s", frame.data()).isEqualTo(event);
        return frame.json();
    }

    /** Waits for the server to end the stream; any event before that fails the test. */
    void assertEnds() {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (!ended) {
            SseFrame frame = poll(Duration.ofNanos(Math.max(0, deadline - System.nanoTime()))).orElseGet(() -> fail("The stream did not end within " + WAIT));
            if (frame == END) {
                ended = true;
            } else if (!frame.isComment()) {
                fail("Expected the stream to end, got " + frame);
            }
        }
    }

    /** Events (not heartbeats) that arrive within {@code window}. */
    List<SseFrame> eventsWithin(Duration window) {
        List<SseFrame> events = new ArrayList<>();
        long deadline = System.nanoTime() + window.toNanos();
        long left;
        while ((left = deadline - System.nanoTime()) > 0) {
            Optional<SseFrame> frame = poll(Duration.ofNanos(left));
            frame.filter(f -> f != END && !f.isComment()).ifPresent(events::add);
        }
        return events;
    }

    private Optional<SseFrame> poll(Duration timeout) {
        try {
            return Optional.ofNullable(frames.poll(timeout.toNanos(), TimeUnit.NANOSECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private void read() {
        String event = null;
        StringBuilder data = new StringBuilder();
        try (Stream<String> lines = response.body()) {
            for (String line : (Iterable<String>) lines::iterator) {
                if (line.isEmpty()) {
                    if (event != null || !data.isEmpty()) {
                        frames.add(new SseFrame(event, data.toString(), null));
                    }
                    event = null;
                    data.setLength(0);
                } else if (line.startsWith(":")) {
                    frames.add(new SseFrame(null, null, line.substring(1)));
                } else if (line.startsWith("event:")) {
                    event = line.substring("event:".length()).strip();
                } else if (line.startsWith("data:")) {
                    data.append(line.substring("data:".length()).strip());
                }
            }
        } catch (RuntimeException e) {
            // Closed by the test, or the connection dropped: either way the stream is over.
        } finally {
            frames.add(END);
        }
    }

    @Override
    public void close() {
        response.body().close();
    }
}
