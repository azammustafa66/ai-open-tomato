package com.tomato.live.tracking;

/**
 * One SSE frame waiting in a subscriber's queue. A null {@code event} is a comment line whose text is
 * {@code data}. {@code last} ends the stream once the frame is sent.
 */
record Frame(String event, String data, boolean last) {

    static final Frame HEARTBEAT = new Frame(null, "heartbeat", false);

    static Frame event(String event, String data, boolean last) {
        return new Frame(event, data, last);
    }

    boolean isComment() {
        return event == null;
    }
}
