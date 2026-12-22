package com.tomato.live.order.model;

import static org.assertj.core.api.Assertions.assertThat;


import com.tomato.live.common.model.LatLng;
import com.tomato.live.order.dto.CreateOrderRequest;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The canonical form behind the idempotency hash: same order, same hash; any real difference, new hash. */
class NewOrderTest {

    private static final UUID RESTAURANT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final LatLng HOME = new LatLng(12.97, 77.59);

    private static CreateOrderRequest.Item item(String name, int quantity, String price) {
        return new CreateOrderRequest.Item(name, quantity, new BigDecimal(price));
    }

    private static String hashOf(CreateOrderRequest request) {
        return request.toNewOrder().requestHash();
    }

    @Test
    void itemsAreConvertedToCentsAndTotalIsTheirSum() {
        var request = new CreateOrderRequest(RESTAURANT, List.of(item("Dosa", 2, "4.50"), item("Tea", 1, "1.2")), null, HOME);

        NewOrder order = request.toNewOrder();

        assertThat(order.items()).containsExactly(new NewOrder.Item("Dosa", 2, 450), new NewOrder.Item("Tea", 1, 120));
        assertThat(order.totalCents()).isEqualTo(1020);
        assertThat(order.delivery()).isEqualTo(HOME.toGeoPoint());
    }

    @Test
    void totalOnlyOrderHasNoItems() {
        NewOrder order = new CreateOrderRequest(RESTAURANT, null, new BigDecimal("25"), null).toNewOrder();

        assertThat(order.items()).isEmpty();
        assertThat(order.totalCents()).isEqualTo(2500);
        assertThat(order.delivery()).isNull();
    }

    @Test
    void trailingZerosDoNotChangeTheHash() {
        var a = new CreateOrderRequest(RESTAURANT, List.of(item("Dosa", 2, "4.5")), new BigDecimal("9"), HOME);
        var b = new CreateOrderRequest(RESTAURANT, List.of(item("Dosa", 2, "4.50")), new BigDecimal("9.00"), HOME);

        assertThat(hashOf(a)).isEqualTo(hashOf(b)).hasSize(64);
    }

    @Test
    void omittedTotalEqualsExplicitMatchingTotal() {
        var a = new CreateOrderRequest(RESTAURANT, List.of(item("Dosa", 2, "4.50")), null, HOME);
        var b = new CreateOrderRequest(RESTAURANT, List.of(item("Dosa", 2, "4.50")), new BigDecimal("9.00"), HOME);

        assertThat(hashOf(a)).isEqualTo(hashOf(b));
    }

    @Test
    void anyRealDifferenceChangesTheHash() {
        var base = new CreateOrderRequest(RESTAURANT, List.of(item("Dosa", 2, "4.50"), item("Tea", 1, "1.00")), null, HOME);

        assertThat(hashOf(base))
                .isNotEqualTo(hashOf(new CreateOrderRequest(UUID.randomUUID(), base.items(), null, HOME)))
                .isNotEqualTo(hashOf(new CreateOrderRequest(RESTAURANT,
                        List.of(item("Dosa", 3, "4.50"), item("Tea", 1, "1.00")), null, HOME)))
                .isNotEqualTo(hashOf(new CreateOrderRequest(RESTAURANT,
                        List.of(item("Tea", 1, "1.00"), item("Dosa", 2, "4.50")), null, HOME)))
                .isNotEqualTo(hashOf(new CreateOrderRequest(RESTAURANT, base.items(), null, null)))
                .isNotEqualTo(hashOf(new CreateOrderRequest(RESTAURANT, base.items(), null, new LatLng(12.98, 77.59))));
    }

    @Test
    void itemNamesCannotCollideThroughTheSeparator() {
        var a = new CreateOrderRequest(RESTAURANT, List.of(item("a|1", 1, "1.00"), item("b", 1, "1.00")), null, null);
        var b = new CreateOrderRequest(RESTAURANT, List.of(item("a", 1, "1.00"), item("1|b", 1, "1.00")), null, null);

        assertThat(hashOf(a)).isNotEqualTo(hashOf(b));
    }
}
