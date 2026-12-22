package com.tomato.live.tracking.stream;

/**
 * One SSE frame waiting in a subscriber's queue. A null {@code event} is a comment line whose text is
 * {@code data}. {@code last} ends the stream once the frame is sent.
 */
public record Frame(String event, String data, boolean last) {

    static final Frame HEARTBEAT = new Frame(null, "heartbeat", false);

    public static Frame event(String event, String data, boolean last) {
        return new Frame(event, data, last);
    }

    boolean isComment() {
        return event == null;
    }
}
