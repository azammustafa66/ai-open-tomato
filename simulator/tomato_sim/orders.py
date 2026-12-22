"""The customer and restaurant side of one order: place, pay (signed webhook), ACCEPTED, READY."""

import asyncio
import random
import time
from dataclasses import dataclass
from decimal import Decimal

from tomato_sim.api import TomatoApi
from tomato_sim.checks import Ledger
from tomato_sim.geo import Point, random_point_within
from tomato_sim.signing import signature_header
from tomato_sim.world import CENTER, DELIVERY_RADIUS_M, Actor, Restaurant

MENU = (("Margherita", Decimal("8.50")), ("Paneer tikka", Decimal("6.25")), ("Masala dosa", Decimal("3.75")),
        ("Lime soda", Decimal("1.50")), ("Biryani", Decimal("9.00")))
MAX_LINES = 3
MAX_QUANTITY = 3
KITCHEN_PAUSE_S = (0.2, 1.5)


@dataclass(frozen=True)
class OrderPlan:
    index: int
    customer: Actor
    restaurant: Restaurant
    delivery: Point
    items: tuple[tuple[str, int, Decimal], ...]
    accept_pause_s: float
    ready_pause_s: float

    @property
    def total(self) -> Decimal:
        return sum((price * qty for _, qty, price in self.items), Decimal("0.00"))

    def body(self) -> dict:
        return {"restaurant_id": self.restaurant.actor.id,
                "items": [{"name": n, "quantity": q, "price": float(p)} for n, q, p in self.items],
                "delivery": self.delivery.as_json()}


@dataclass(frozen=True)
class Route:
    """Where a rider drives for an order: the restaurant anchor, then the customer."""
    pickup: Point
    dropoff: Point
    restaurant_token: str


def plan_orders(rng: random.Random, count: int, customers: list[Actor],
                restaurants: list[Restaurant]) -> list[OrderPlan]:
    plans = []
    for i in range(count):
        lines = rng.sample(MENU, rng.randint(1, MAX_LINES))
        items = tuple((name, rng.randint(1, MAX_QUANTITY), price) for name, price in lines)
        plans.append(OrderPlan(i, customers[i % len(customers)], rng.choice(restaurants),
                               random_point_within(rng, CENTER, DELIVERY_RADIUS_M), items,
                               rng.uniform(*KITCHEN_PAUSE_S), rng.uniform(*KITCHEN_PAUSE_S)))
    return plans


def webhook_body(order_id: str, amount: Decimal) -> bytes:
    """Raw bytes, built once: these exact bytes are signed and sent."""
    return (f'{{"id":"evt_{order_id}","type":"payment.succeeded",'
            f'"data":{{"order_id":"{order_id}","amount":{amount:.2f}}}}}').encode("utf-8")


@dataclass(frozen=True)
class OrderRunner:
    api: TomatoApi
    ledger: Ledger
    routes: dict[str, Route]
    webhook_secret: str
    seed: int

    async def run(self, plan: OrderPlan, gate: asyncio.Semaphore) -> None:
        try:
            async with gate:
                order_id = await self._place(plan)
            await self._pay(order_id, plan.total)
            await asyncio.sleep(plan.accept_pause_s)
            await self.api.set_status(plan.restaurant.actor.token, order_id, "ACCEPTED")
            await asyncio.sleep(plan.ready_pause_s)
            await self.api.set_status(plan.restaurant.actor.token, order_id, "READY")
        except Exception as exc:  # noqa: BLE001 - recorded as a run failure, never swallowed
            self.ledger.error(f"order #{plan.index}: {exc}")

    async def _place(self, plan: OrderPlan) -> str:
        started = time.monotonic()
        created = await self.api.create_order(plan.customer.token, f"sim-{self.seed}-{plan.index}", plan.body())
        order_id = str(created["id"])
        self.routes[order_id] = Route(plan.restaurant.anchor, plan.delivery, plan.restaurant.actor.token)
        self.ledger.placed(order_id, started)
        return order_id

    async def _pay(self, order_id: str, amount: Decimal) -> None:
        body = webhook_body(order_id, amount)
        await self.api.payment_webhook(body, signature_header(self.webhook_secret, int(time.time()), body))
