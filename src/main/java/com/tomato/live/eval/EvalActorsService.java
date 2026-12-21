package com.tomato.live.eval;

import com.tomato.live.auth.JwtService;
import com.tomato.live.auth.Role;
import com.tomato.live.auth.UserAccounts;
import com.tomato.live.common.GeoPoint;
import com.tomato.live.eval.EvalActorsResponse.Actor;
import com.tomato.live.eval.EvalActorsResponse.RiderActor;
import com.tomato.live.location.RiderLocationStore;
import com.tomato.live.location.RiderPosition;
import com.tomato.live.restaurant.RestaurantDirectory;
import com.tomato.live.rider.RiderRegistry;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;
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
class EvalActorsService {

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

    EvalActorsService(UserAccounts users, RiderRegistry riders, RestaurantDirectory restaurants,
            RiderLocationStore locations, JwtService jwt, TransactionTemplate tx, Clock clock) {
        this.users = users;
        this.riders = riders;
        this.restaurants = restaurants;
        this.locations = locations;
        this.jwt = jwt;
        this.tx = tx;
        this.clock = clock;
    }

    private record SeededRider(RiderActor actor, RiderPosition position) {}

    private record Created(List<SeededRider> riders, List<Actor> restaurants, List<Actor> customers) {}

    EvalActorsResponse create(EvalActorsRequest request) {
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
