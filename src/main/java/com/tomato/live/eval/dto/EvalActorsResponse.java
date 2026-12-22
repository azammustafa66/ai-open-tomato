package com.tomato.live.eval.dto;

import java.util.List;
import java.util.UUID;

/** Exactly the SPEC.md shape: {@code {riders:[{id,token,capacity}], restaurants:[{id,token}], customers:[{id,token}]}}. */
public record EvalActorsResponse(List<RiderActor> riders, List<Actor> restaurants, List<Actor> customers) {

    public record RiderActor(UUID id, String token, int capacity) {}

    public record Actor(UUID id, String token) {}
}
