"""One simulated rider: pings, polls offers, accepts (or ignores), drives, picks up and delivers.

The loop is strictly sequential per rider, which is what makes its load observation sound: while a
GET .../offers is in flight the rider's own accepted-and-undelivered list cannot change.
"""

import asyncio
import random
import time
from collections import deque
from dataclasses import dataclass, field

from tomato_sim.api import ApiError, TomatoApi
from tomato_sim.checks import Ledger
from tomato_sim.geo import Point, step_toward
from tomato_sim.orders import Route
from tomato_sim.world import RiderActor

TICK_S = 0.25
OFFER_POLL_S = 1.0
STOP_PAUSE_S = (0.2, 1.0)
NOT_READY_RETRY_S = 0.5
NOT_PENDING = "OFFER_NOT_PENDING"
ILLEGAL_TRANSITION = "ILLEGAL_TRANSITION"


@dataclass
class Job:
    order_id: str
    route: Route
    picked_up: bool = False


@dataclass(frozen=True)
class RiderSettings:
    speed_mps: float
    ping_interval_s: float
    ignore_rate: float


@dataclass
class RiderAgent:
    actor: RiderActor
    api: TomatoApi
    ledger: Ledger
    routes: dict[str, Route]
    settings: RiderSettings
    rng: random.Random
    position: Point = field(init=False)
    jobs: deque[Job] = field(default_factory=deque)
    decided_offers: set[str] = field(default_factory=set)
    busy_until: float = 0.0

    def __post_init__(self) -> None:
        self.position = self.actor.start

    @property
    def rider_id(self) -> str:
        return self.actor.actor.id

    @property
    def token(self) -> str:
        return self.actor.actor.token

    async def ping(self) -> None:
        await self.api.ping(self.token, self.rider_id, self.position)

    async def run(self, stop: asyncio.Event) -> None:
        next_poll = next_ping = last = time.monotonic()
        while not stop.is_set():
            now = time.monotonic()
            try:
                if now >= next_ping:
                    await self.ping()
                    next_ping = now + self.settings.ping_interval_s
                if now >= next_poll:
                    await self._poll_offers()
                    next_poll = now + OFFER_POLL_S
                await self._drive(now - last, now)
            except Exception as exc:  # noqa: BLE001 - recorded as a run failure, never swallowed
                self.ledger.error(f"rider {self.rider_id}: {exc}")
            last = now
            await asyncio.sleep(TICK_S)

    async def _poll_offers(self) -> None:
        offers = await self.api.offers(self.token, self.rider_id)
        self.ledger.observed_load(self.rider_id, len(offers), len(self.jobs), self.actor.capacity)
        for offer in offers:
            if offer.offer_id in self.decided_offers:
                continue
            self.decided_offers.add(offer.offer_id)
            if self.rng.random() < self.settings.ignore_rate:
                self.ledger.count("offers_ignored")
                continue
            await self._accept(offer.offer_id, offer.order_id)

    async def _accept(self, offer_id: str, order_id: str) -> None:
        response = await self.api.accept(self.token, self.rider_id, offer_id)
        if response.status_code == 200:
            self.ledger.accepted(order_id, self.rider_id, offer_id, time.monotonic())
            self.ledger.count("offers_accepted")
            self.jobs.append(Job(order_id, self.routes[order_id]))
            return
        error = ApiError("accept offer", response)
        if error.status == 409 and error.code == NOT_PENDING:
            self.ledger.count("late_accepts_409")
            return
        raise error

    async def _drive(self, dt: float, now: float) -> None:
        if not self.jobs or now < self.busy_until:
            return
        job = self.jobs[0]
        target = job.route.dropoff if job.picked_up else job.route.pickup
        self.position, arrived = step_toward(self.position, target, self.settings.speed_mps * dt)
        if arrived:
            await (self._deliver(job, now) if job.picked_up else self._pick_up(job, now))

    async def _pick_up(self, job: Job, now: float) -> None:
        try:
            await self.api.set_status(self.token, job.order_id, "PICKED_UP")
        except ApiError as exc:
            if exc.code != ILLEGAL_TRANSITION:
                raise
            self.ledger.count("waited_for_ready")
            self.busy_until = now + NOT_READY_RETRY_S
            return
        job.picked_up = True
        self.busy_until = now + self.rng.uniform(*STOP_PAUSE_S)

    async def _deliver(self, job: Job, now: float) -> None:
        await self.api.set_status(self.token, job.order_id, "DELIVERED")
        self.ledger.delivered(job.order_id, time.monotonic())
        self.jobs.popleft()
        self.busy_until = now + self.rng.uniform(*STOP_PAUSE_S)
