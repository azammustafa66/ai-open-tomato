package com.tomato.live.support.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** {@code POST /api/support/ask} body. */
public record AskRequest(
        @NotNull UUID orderId,
        @NotBlank @Size(max = AskRequest.MAX_QUESTION_LENGTH) String question) {

    static final int MAX_QUESTION_LENGTH = 500;
}
