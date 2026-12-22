package com.tomato.live.common;

import com.tomato.live.common.exception.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Test-only endpoints that trigger each kind of error, so the shared format can be asserted. */
@RestController
@RequestMapping("/test/errors")
class ErrorProbeController {

    record ProbeRequest(@NotBlank String displayName, @Min(1) int itemCount) {}

    record ProbeResponse(String displayName, int itemCount) {}

    @GetMapping("/api-exception")
    void apiException() {
        throw new ApiException(HttpStatus.CONFLICT, "ILLEGAL_TRANSITION", "Order cannot move from PLACED to DELIVERED");
    }

    @GetMapping("/boom")
    void boom() {
        throw new IllegalStateException("secret internal detail");
    }

    @PostMapping("/validate")
    ProbeResponse validate(@Valid @RequestBody ProbeRequest request) {
        return new ProbeResponse(request.displayName(), request.itemCount());
    }
}
