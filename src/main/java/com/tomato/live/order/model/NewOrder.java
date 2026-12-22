package com.tomato.live.order.model;

import com.tomato.live.common.model.GeoPoint;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * A validated order in canonical form: prices and total in cents, items in the order sent. {@code requestHash}
 * is SHA-256 over that canonical form, so formatting (whitespace, key order, {@code 4.5} vs {@code 4.50}, an
 * omitted total vs the matching one) never makes an idempotent retry look like a different request.
 */
public record NewOrder(UUID restaurantId, List<Item> items, long totalCents, GeoPoint delivery, String requestHash) {

    public record Item(String name, int quantity, long priceCents) {
    }

    public NewOrder {
        items = List.copyOf(items);
    }

    public static NewOrder of(UUID restaurantId, List<Item> items, long totalCents, GeoPoint delivery) {
        return new NewOrder(restaurantId, items, totalCents, delivery,
                sha256(canonical(restaurantId, items, totalCents, delivery)));
    }

    /** Names are length-prefixed so no name can forge a separator. */
    private static String canonical(UUID restaurantId, List<Item> items, long totalCents, GeoPoint delivery) {
        StringBuilder out = new StringBuilder("order-v1\n").append(restaurantId).append('\n');
        out.append(items.size()).append('\n');
        for (Item item : items) {
            out.append(item.name().length()).append(':').append(item.name())
                    .append('|').append(item.quantity()).append('|').append(item.priceCents()).append('\n');
        }
        out.append(totalCents).append('\n');
        out.append(delivery == null ? "-" : delivery.lat() + "," + delivery.lng());
        return out.toString();
    }

    private static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }
}
