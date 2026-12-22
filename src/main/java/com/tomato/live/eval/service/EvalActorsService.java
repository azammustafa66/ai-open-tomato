package com.tomato.live.eval.service;

import com.tomato.live.auth.model.Role;
import com.tomato.live.auth.service.JwtService;
import com.tomato.live.auth.service.UserAccounts;
import com.tomato.live.common.model.GeoPoint;
import com.tomato.live.eval.controller.EvalActorsController;
import com.tomato.live.eval.dto.EvalActorsRequest;
import com.tomato.live.eval.dto.EvalActorsResponse.Actor;
import com.tomato.live.eval.dto.EvalActorsResponse.RiderActor;
import com.tomato.live.eval.dto.EvalActorsResponse;
import com.tomato.live.eval.util.GeoJitter;
import com.tomato.live.location.dto.RiderPosition;
import com.tomato.live.location.repository.RiderLocationStore;
import com.tomato.live.restaurant.service.RestaurantDirectory;
import com.tomato.live.rider.service.RiderRegistry;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates test actors in one transaction, then puts the riders in Redis so dispatch can find them
 * right away. Riders land within {@value #RIDER_SPREAD_METERS} m and restaurants within
 * {@value #RESTAURANT_SPREAD_METERS} m of {@code near}: every rider is inside the 5 km dispatch
 * radius of every restaurant.
 */
@Service
@ConditionalOnProperty(name = EvalActorsController.ENABLED_PROPERTY, havingValue = "true")
@RequiredArgsConstructor
public class EvalActorsService {

    static final double RIDER_SPREAD_METERS = 2_000;
    static final double RESTAURANT_SPREAD_METERS = 500;
    private static final int NAME_ID_CHARS = 8;

    private final UserAccounts users;
    private final RiderRegistry riders;
    private final RestaurantDirectory restaurants;
    private final RiderLocationStore locations;
    private final JwtService jwt;
    private final TransactionTemplate tx;
    private final Clock clock;

    private record SeededRider(RiderActor actor, RiderPosition position) {}

    private record Created(List<SeededRider> riders, List<Actor> restaurants, List<Actor> customers) {}

    public EvalActorsResponse create(EvalActorsRequest request) {
        GeoPoint near = request.near().toGeoPoint();
        RandomGenerator random = ThreadLocalRandom.current();
        Created created = tx.execute(status -> new Created(
                times(request.riderCount(), () -> createRider(request.capacity(), near, random)),
                times(request.restaurantCount(), () -> createRestaurant(near, random)),
                times(request.customerCount(), this::createCustomer)));

        locations.recordAll(created.riders().stream().map(SeededRider::position).toList(), clock.instant());
        return new EvalActorsResponse(
                created.riders().stream().map(SeededRider::actor).toList(),
                created.restaurants(),
                created.customers());
    }

    private SeededRider createRider(int capacity, GeoPoint near, RandomGenerator random) {
        UUID userId = users.createTokenOnly(Role.RIDER);
        UUID riderId = riders.register(userId, capacity);
        GeoPoint at = GeoJitter.around(near, RIDER_SPREAD_METERS, random);
        return new SeededRider(
                new RiderActor(riderId, jwt.issue(userId, Role.RIDER, riderId), capacity),
                new RiderPosition(riderId, at));
    }

    private Actor createRestaurant(GeoPoint near, RandomGenerator random) {
        UUID userId = users.createTokenOnly(Role.RESTAURANT);
        String name = "Eval Restaurant " + userId.toString().substring(0, NAME_ID_CHARS);
        UUID restaurantId = restaurants.register(userId, name, GeoJitter.around(near, RESTAURANT_SPREAD_METERS, random));
        return new Actor(restaurantId, jwt.issue(userId, Role.RESTAURANT, restaurantId));
    }

    /** Customers have no table of their own: the actor id is the user id. */
    private Actor createCustomer() {
        UUID userId = users.createTokenOnly(Role.CUSTOMER);
        return new Actor(userId, jwt.issue(userId, Role.CUSTOMER, userId));
    }

    private static <T> List<T> times(int count, Supplier<T> create) {
        return IntStream.range(0, count).mapToObj(i -> create.get()).toList();
    }
}
