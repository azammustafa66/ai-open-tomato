package com.tomato.live.support.controller;

import com.tomato.live.order.dto.LateOrder;
import com.tomato.live.order.model.OrderStatus;
import com.tomato.live.order.service.OrderTimeline;
import com.tomato.live.support.config.SupportProperties;
import com.tomato.live.support.model.DelayReason;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ops")
@Tag(name = "Ops", description = "Operational views for admins")
@RequiredArgsConstructor
class OpsDelaysController {

    /** The response: every late reason, earliest cause first, even when empty. */
    record DelaysView(int total, List<ReasonGroup> reasons) {}

    record ReasonGroup(DelayReason reason, int count, List<LateOrderView> orders) {}

    record LateOrderView(UUID orderId, OrderStatus status, Instant classifiedAt) {}

    private final OrderTimeline orders;
    private final SupportProperties properties;

    @GetMapping("/delays")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Late active orders by delay reason (ADMIN)",
            description = "Active orders whose last classification was not ON_TIME, grouped by reason. Orders are "
                    + "reclassified every sweep interval and whenever their customer asks support.")
    DelaysView delays() {
        Map<String, List<LateOrderView>> byReason = orders.lateOrders(properties.lateOrdersLimit()).stream()
                .collect(Collectors.groupingBy(LateOrder::delayReason,
                        Collectors.mapping(OpsDelaysController::view, Collectors.toList())));
        List<ReasonGroup> groups = DelayReason.LATE.stream()
                .map(reason -> {
                    List<LateOrderView> late = byReason.getOrDefault(reason.name(), List.of());
                    return new ReasonGroup(reason, late.size(), late);
                })
                .toList();
        return new DelaysView(groups.stream().mapToInt(ReasonGroup::count).sum(), groups);
    }

    private static LateOrderView view(LateOrder order) {
        return new LateOrderView(order.id(), order.status(), order.classifiedAt());
    }
}
