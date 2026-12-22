"""Route and movement maths: distances, steps toward a target, seeded placement."""

import random

import pytest

from tomato_sim.geo import Point, bearing_deg, destination, distance_m, random_point_within, step_toward

CENTER = Point(12.9716, 77.5946)


def test_distance_of_one_degree_of_latitude_is_about_111_km():
    assert distance_m(Point(0, 0), Point(1, 0)) == pytest.approx(111_195, rel=1e-3)


def test_distance_is_symmetric_and_zero_for_the_same_point():
    other = Point(12.98, 77.61)
    assert distance_m(CENTER, other) == pytest.approx(distance_m(other, CENTER))
    assert distance_m(CENTER, CENTER) == 0


@pytest.mark.parametrize("bearing", [0, 45, 90, 180, 270, 333])
def test_destination_lands_at_the_requested_distance_and_bearing(bearing):
    target = destination(CENTER, bearing, 1_500)
    assert distance_m(CENTER, target) == pytest.approx(1_500, abs=0.5)
    assert bearing_deg(CENTER, target) == pytest.approx(bearing, abs=0.1)


def test_step_moves_exactly_the_step_length_toward_the_target():
    target = destination(CENTER, 60, 1_000)
    moved, arrived = step_toward(CENTER, target, 250)
    assert not arrived
    assert distance_m(CENTER, moved) == pytest.approx(250, abs=0.5)
    assert distance_m(moved, target) == pytest.approx(750, abs=0.5)


def test_step_snaps_to_the_target_when_it_is_within_reach():
    target = destination(CENTER, 200, 100)
    moved, arrived = step_toward(CENTER, target, 250)
    assert arrived
    assert moved == target


def test_repeated_steps_arrive_in_ceil_distance_over_step_steps():
    target = destination(CENTER, 10, 1_000)
    position, steps, arrived = CENTER, 0, False
    while not arrived:
        position, arrived = step_toward(position, target, 300)
        steps += 1
    assert steps == 4
    assert position == target


def test_zero_step_never_moves():
    target = destination(CENTER, 10, 1_000)
    assert step_toward(CENTER, target, 0) == (CENTER, False)


def test_random_points_stay_inside_the_radius_and_are_reproducible_with_a_seed():
    rng_a, rng_b, rng_c = random.Random(42), random.Random(42), random.Random(43)
    points_a = [random_point_within(rng_a, CENTER, 2_000) for _ in range(500)]
    points_b = [random_point_within(rng_b, CENTER, 2_000) for _ in range(500)]
    points_c = [random_point_within(rng_c, CENTER, 2_000) for _ in range(500)]
    assert points_a == points_b
    assert points_a != points_c
    assert all(distance_m(CENTER, p) <= 2_000 + 0.5 for p in points_a)
