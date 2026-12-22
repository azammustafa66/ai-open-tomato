"""Spherical-earth maths for moving riders. Same radius and haversine as the server's GeoPoint."""

import math
import random
from dataclasses import dataclass

EARTH_RADIUS_M = 6_371_000.0
FULL_CIRCLE_DEG = 360.0


@dataclass(frozen=True)
class Point:
    lat: float
    lng: float

    def as_json(self) -> dict[str, float]:
        return {"lat": round(self.lat, 7), "lng": round(self.lng, 7)}


def distance_m(a: Point, b: Point) -> float:
    lat1, lat2 = math.radians(a.lat), math.radians(b.lat)
    d_lat = lat2 - lat1
    d_lng = math.radians(b.lng - a.lng)
    h = math.sin(d_lat / 2) ** 2 + math.cos(lat1) * math.cos(lat2) * math.sin(d_lng / 2) ** 2
    return 2 * EARTH_RADIUS_M * math.asin(min(1.0, math.sqrt(h)))


def bearing_deg(a: Point, b: Point) -> float:
    """Initial bearing from a to b, degrees clockwise from north, in [0, 360)."""
    lat1, lat2 = math.radians(a.lat), math.radians(b.lat)
    d_lng = math.radians(b.lng - a.lng)
    y = math.sin(d_lng) * math.cos(lat2)
    x = math.cos(lat1) * math.sin(lat2) - math.sin(lat1) * math.cos(lat2) * math.cos(d_lng)
    return math.degrees(math.atan2(y, x)) % FULL_CIRCLE_DEG


def destination(start: Point, bearing: float, meters: float) -> Point:
    """The point `meters` away from `start` along `bearing` (degrees from north)."""
    delta = meters / EARTH_RADIUS_M
    theta = math.radians(bearing)
    lat1, lng1 = math.radians(start.lat), math.radians(start.lng)
    lat2 = math.asin(math.sin(lat1) * math.cos(delta) + math.cos(lat1) * math.sin(delta) * math.cos(theta))
    lng2 = lng1 + math.atan2(
        math.sin(theta) * math.sin(delta) * math.cos(lat1),
        math.cos(delta) - math.sin(lat1) * math.sin(lat2),
    )
    return Point(math.degrees(lat2), (math.degrees(lng2) + 540) % FULL_CIRCLE_DEG - 180)


def step_toward(current: Point, target: Point, max_meters: float) -> tuple[Point, bool]:
    """Move at most `max_meters` toward `target`. Returns the new position and whether it arrived."""
    if max_meters <= 0:
        return current, current == target
    remaining = distance_m(current, target)
    if remaining <= max_meters:
        return target, True
    return destination(current, bearing_deg(current, target), max_meters), False


def random_point_within(rng: random.Random, center: Point, radius_m: float) -> Point:
    """Uniform over the disc (sqrt keeps the density even), drawn from the caller's seeded rng."""
    meters = radius_m * math.sqrt(rng.random())
    return destination(center, rng.uniform(0, FULL_CIRCLE_DEG), meters)
