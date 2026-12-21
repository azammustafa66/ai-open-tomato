package com.tomato.live.eval;

import java.util.List;
import java.util.UUID;

/** Exactly the SPEC.md shape: {@code {riders:[{id,token,capacity}], restaurants:[{id,token}], customers:[{id,token}]}}. */
record EvalActorsResponse(List<RiderActor> riders, List<Actor> restaurants, List<Actor> customers) {

    record RiderActor(UUID id, String token, int capacity) {}

    record Actor(UUID id, String token) {}
}
