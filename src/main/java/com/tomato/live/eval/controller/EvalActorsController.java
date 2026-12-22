package com.tomato.live.eval.controller;

import com.tomato.live.eval.dto.EvalActorsRequest;
import com.tomato.live.eval.dto.EvalActorsResponse;
import com.tomato.live.eval.service.EvalActorsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * SPEC.md test hook. It only exists when {@code TOMATO_EVAL_ENABLED=true}; otherwise the route is a
 * plain 404. Unauthenticated by design: it is how the grader gets its tokens.
 */
@RestController
@RequestMapping("/api/eval")
@ConditionalOnProperty(name = EvalActorsController.ENABLED_PROPERTY, havingValue = "true")
@Tag(name = "Eval hooks", description = "Test-only endpoints, enabled with TOMATO_EVAL_ENABLED=true")
@RequiredArgsConstructor
public class EvalActorsController {

    public static final String ENABLED_PROPERTY = "tomato.eval.enabled";

    private final EvalActorsService service;

    @PostMapping("/actors")
    @SecurityRequirements
    @Operation(summary = "Create riders, restaurants and customers with tokens",
            description = "Riders are placed within 2 km of `near` and marked online in the location store; "
                    + "restaurants within 500 m. `rider_capacity` defaults to 2, missing counts to 0.")
    EvalActorsResponse createActors(@Valid @RequestBody EvalActorsRequest request) {
        return service.create(request);
    }
}
