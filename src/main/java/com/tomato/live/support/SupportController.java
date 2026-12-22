package com.tomato.live.support;

import com.tomato.live.auth.CurrentActor;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/support")
@Tag(name = "Support", description = "Grounded answers about one order, from Gemini or the rules fallback")
class SupportController {

    private final SupportService service;

    SupportController(SupportService service) {
        this.service = service;
    }

    @PostMapping("/ask")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN')")
    @Operation(summary = "Ask about an order (the order's CUSTOMER or ADMIN)",
            description = "Answers from the order's status, timeline, ETA and delay reason. `facts` holds exactly "
                    + "what those tools returned; `source` is `gemini` or `rules` (no GEMINI_API_KEY, a model "
                    + "failure or timeout, or an answer not grounded in the facts). 404 ORDER_NOT_FOUND for an "
                    + "unknown order and for anyone but its customer or an admin.")
    SupportAnswer ask(@AuthenticationPrincipal CurrentActor actor, @Valid @RequestBody AskRequest request) {
        return service.ask(actor, request);
    }
}
