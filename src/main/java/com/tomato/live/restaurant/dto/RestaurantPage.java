package com.tomato.live.restaurant.dto;

import java.util.List;

/** One page of restaurants plus how many match in all, so a client knows when to stop paging. */
public record RestaurantPage(List<RestaurantSummary> restaurants, int page, int size, long total) {

    public RestaurantPage {
        restaurants = List.copyOf(restaurants);
    }
}
