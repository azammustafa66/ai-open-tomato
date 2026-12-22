"""What the run observed, and the pass/fail checks over it.

Only the public API is visible, so the checks are built from what the simulated actors saw:
- double assignment: more than one successful accept for an order (or for one offer), or a final
  GET /api/orders/{id} whose rider_id is not the single rider that accepted it;
- capacity: each rider's loop is sequential, so on every offers poll "pending offers listed + orders
  it accepted and has not delivered" is a lower bound of the server's load; above capacity is a violation
  (it can miss a violation between polls, never report a false one);
- every order must end DELIVERED.
"""

import math
from collections import defaultdict
from dataclasses import dataclass, field

DELIVERED = "DELIVERED"


@dataclass(frozen=True)
class FinalOrder:
    order_id: str
    status: str
    rider_id: str | None


@dataclass(frozen=True)
class Accept:
    rider_id: str
    offer_id: str
    at: float


@dataclass
class Ledger:
    placed_at: dict[str, float] = field(default_factory=dict)
    delivered_at: dict[str, float] = field(default_factory=dict)
    accepts: dict[str, list[Accept]] = field(default_factory=lambda: defaultdict(list))
    capacity_violations: list[str] = field(default_factory=list)
    max_observed_load: int = 0
    errors: list[str] = field(default_factory=list)
    counters: dict[str, int] = field(default_factory=lambda: defaultdict(int))

    def placed(self, order_id: str, at: float) -> None:
        self.placed_at[order_id] = at

    def accepted(self, order_id: str, rider_id: str, offer_id: str, at: float) -> None:
        self.accepts[order_id].append(Accept(rider_id, offer_id, at))

    def delivered(self, order_id: str, at: float) -> None:
        self.delivered_at[order_id] = at

    def observed_load(self, rider_id: str, pending_offers: int, active_orders: int, capacity: int) -> None:
        load = pending_offers + active_orders
        self.max_observed_load = max(self.max_observed_load, load)
        if load > capacity:
            self.capacity_violations.append(
                f"rider {rider_id}: {pending_offers} pending + {active_orders} active > capacity {capacity}")

    def count(self, name: str) -> None:
        self.counters[name] += 1

    def error(self, message: str) -> None:
        self.errors.append(message)


@dataclass(frozen=True)
class Summary:
    orders: int
    delivered: int
    not_delivered: list[str]
    double_assignments: int
    capacity_violations: int
    max_observed_load: int
    total_seconds: float
    to_assigned_p50: float | None
    to_assigned_p95: float | None
    to_delivered_p50: float | None
    to_delivered_p95: float | None
    counters: dict[str, int]
    failures: list[str]

    @property
    def passed(self) -> bool:
        return not self.failures


def percentile(values: list[float], pct: float) -> float | None:
    """Nearest-rank percentile; None for no values."""
    if not values:
        return None
    ordered = sorted(values)
    rank = max(1, math.ceil(pct / 100 * len(ordered)))
    return ordered[rank - 1]


def _double_assignments(ledger: Ledger, final: dict[str, FinalOrder]) -> list[str]:
    problems = []
    for order_id in ledger.placed_at:
        accepts = ledger.accepts.get(order_id, [])
        riders = {a.rider_id for a in accepts}
        if len(accepts) > 1:
            problems.append(f"order {order_id}: {len(accepts)} successful accepts by riders {sorted(riders)}")
            continue
        seen = final.get(order_id)
        if accepts and seen is not None and seen.rider_id not in (None, accepts[0].rider_id):
            problems.append(f"order {order_id}: accepted by {accepts[0].rider_id}, server says {seen.rider_id}")
    return problems


def _durations(ledger: Ledger, ends: dict[str, float]) -> list[float]:
    return [end - ledger.placed_at[o] for o, end in ends.items() if o in ledger.placed_at]


def summarize(ledger: Ledger, final_orders: list[FinalOrder], total_seconds: float) -> Summary:
    final = {f.order_id: f for f in final_orders}
    not_delivered = [o for o in ledger.placed_at if final.get(o) is None or final[o].status != DELIVERED]
    doubles = _double_assignments(ledger, final)
    failures = [f"double assignment: {p}" for p in doubles]
    failures += [f"capacity overflow: {v}" for v in ledger.capacity_violations]
    if not_delivered:
        failures.append(f"{len(not_delivered)} orders not delivered, e.g. {not_delivered[:5]}")
    failures += [f"error: {e}" for e in ledger.errors]
    to_assigned = _durations(ledger, {o: a[0].at for o, a in ledger.accepts.items() if a})
    to_delivered = _durations(ledger, ledger.delivered_at)
    return Summary(
        orders=len(ledger.placed_at),
        delivered=len(ledger.placed_at) - len(not_delivered),
        not_delivered=not_delivered,
        double_assignments=len(doubles),
        capacity_violations=len(ledger.capacity_violations),
        max_observed_load=ledger.max_observed_load,
        total_seconds=total_seconds,
        to_assigned_p50=percentile(to_assigned, 50),
        to_assigned_p95=percentile(to_assigned, 95),
        to_delivered_p50=percentile(to_delivered, 50),
        to_delivered_p95=percentile(to_delivered, 95),
        counters=dict(ledger.counters),
        failures=failures,
    )
