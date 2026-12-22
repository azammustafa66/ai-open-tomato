"""Creates the actors through POST /api/eval/actors and lays out the seeded map.

The hook places restaurants at a random point within 500 m of `near` and offers no read-back, so each
restaurant is created by its own call with `near` set to a seeded anchor: riders drive to that anchor,
at most 500 m from the real spot (the server has no proximity check on pickup).
"""

import asyncio
import random
from dataclasses import dataclass

from tomato_sim.api import TomatoApi
from tomato_sim.geo import Point, random_point_within

CENTER = Point(12.9716, 77.5946)
RIDER_START_RADIUS_M = 2_000
RESTAURANT_RADIUS_M = 800
DELIVERY_RADIUS_M = 1_500
SETUP_CONCURRENCY = 16


@dataclass(frozen=True)
class Actor:
    id: str
    token: str


@dataclass(frozen=True)
class Restaurant:
    actor: Actor
    anchor: Point


@dataclass(frozen=True)
class RiderActor:
    actor: Actor
    capacity: int
    start: Point


@dataclass(frozen=True)
class World:
    riders: list[RiderActor]
    restaurants: list[Restaurant]
    customers: list[Actor]


def _actor(raw: dict) -> Actor:
    return Actor(str(raw["id"]), raw["token"])


async def _create_restaurant(api: TomatoApi, anchor: Point, gate: asyncio.Semaphore) -> Restaurant:
    async with gate:
        created = await api.eval_actors(riders=0, restaurants=1, customers=0, near=anchor, capacity=1)
    return Restaurant(_actor(created["restaurants"][0]), anchor)


async def build_world(api: TomatoApi, rng: random.Random, riders: int, restaurants: int, customers: int,
                      capacity: int) -> World:
    rider_starts = [random_point_within(rng, CENTER, RIDER_START_RADIUS_M) for _ in range(riders)]
    anchors = [random_point_within(rng, CENTER, RESTAURANT_RADIUS_M) for _ in range(restaurants)]
    people = await api.eval_actors(riders=riders, restaurants=0, customers=customers, near=CENTER,
                                   capacity=capacity)
    gate = asyncio.Semaphore(SETUP_CONCURRENCY)
    places = await asyncio.gather(*(_create_restaurant(api, a, gate) for a in anchors))
    rider_actors = [RiderActor(_actor(raw), int(raw["capacity"]), start)
                    for raw, start in zip(people["riders"], rider_starts, strict=True)]
    return World(rider_actors, list(places), [_actor(c) for c in people["customers"]])
