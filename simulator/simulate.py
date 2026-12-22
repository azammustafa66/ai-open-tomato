#!/usr/bin/env python3
"""Tomato Live load simulator: riders, restaurants and customers driving the public API end to end.

Uses only the public HTTP API plus the SPEC.md test hooks (POST /api/eval/actors,
GET /api/riders/{id}/offers, and the payment webhook signed with TOMATO_WEBHOOK_SECRET).
Exit code 0 when every check passes, 1 otherwise.
"""

import argparse
import asyncio
import os
import random
import sys
import time

import httpx

from tomato_sim.api import TomatoApi
from tomato_sim.checks import FinalOrder, Ledger, Summary, summarize
from tomato_sim.orders import OrderRunner, Route, plan_orders
from tomato_sim.rider import RiderAgent, RiderSettings
from tomato_sim.world import build_world

DEFAULT_SECRET = "whsec_aiopen_r2_test"
ORDER_CONCURRENCY = 64
HTTP_CONNECTIONS = 200
HTTP_TIMEOUT_S = 15.0
PROGRESS_EVERY_S = 10.0
WAIT_STEP_S = 0.5
FINAL_GET_CONCURRENCY = 32


def parse_args(argv: list[str]) -> argparse.Namespace:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--base-url", default=os.environ.get("TOMATO_BASE_URL", "http://localhost:8080"))
    p.add_argument("--orders", type=int, default=200, help="orders to place (grader mode: 300)")
    p.add_argument("--riders", type=int, default=100)
    p.add_argument("--rider-capacity", type=int, default=2)
    p.add_argument("--restaurants", type=int, default=20)
    p.add_argument("--customers", type=int, default=50)
    p.add_argument("--ping-interval", type=float, default=5.0, help="seconds between location pings")
    p.add_argument("--rider-speed", type=float, default=120.0, help="metres per second (time-compressed)")
    p.add_argument("--ignore-rate", type=float, default=0.1, help="share of offers left to expire")
    p.add_argument("--seed", type=int, default=42)
    p.add_argument("--timeout", type=float, default=300.0, help="seconds before giving up")
    args = p.parse_args(argv)
    if min(args.orders, args.riders, args.restaurants, args.customers) < 1:
        p.error("--orders, --riders, --restaurants and --customers must be at least 1")
    if not 0 <= args.ignore_rate < 1:
        p.error("--ignore-rate must be in [0, 1)")
    if args.ping_interval <= 0 or args.rider_speed <= 0 or args.timeout <= 0:
        p.error("--ping-interval, --rider-speed and --timeout must be positive")
    return args


async def wait_for_completion(ledger: Ledger, placing: asyncio.Future, deadline: float) -> None:
    next_report = time.monotonic() + PROGRESS_EVERY_S
    while time.monotonic() < deadline:
        if placing.done() and set(ledger.placed_at) <= set(ledger.delivered_at):
            return
        if time.monotonic() >= next_report:
            print(f"  ... placed {len(ledger.placed_at)}, assigned {len(ledger.accepts)}, "
                  f"delivered {len(ledger.delivered_at)}", flush=True)
            next_report += PROGRESS_EVERY_S
        await asyncio.sleep(WAIT_STEP_S)


async def fetch_finals(api: TomatoApi, routes: dict[str, Route]) -> list[FinalOrder]:
    gate = asyncio.Semaphore(FINAL_GET_CONCURRENCY)

    async def one(order_id: str, route: Route) -> FinalOrder:
        async with gate:
            body = await api.get_order(route.restaurant_token, order_id)
        rider = body.get("rider_id")
        return FinalOrder(order_id, body["status"], str(rider) if rider else None)

    return list(await asyncio.gather(*(one(o, r) for o, r in routes.items())))


async def simulate(args: argparse.Namespace) -> Summary:
    secret = os.environ.get("TOMATO_WEBHOOK_SECRET", DEFAULT_SECRET)
    rng = random.Random(args.seed)
    ledger, routes = Ledger(), {}
    limits = httpx.Limits(max_connections=HTTP_CONNECTIONS, max_keepalive_connections=HTTP_CONNECTIONS)
    async with httpx.AsyncClient(base_url=args.base_url, timeout=HTTP_TIMEOUT_S, limits=limits) as client:
        api = TomatoApi(client)
        world = await build_world(api, rng, args.riders, args.restaurants, args.customers, args.rider_capacity)
        print(f"actors: {len(world.riders)} riders, {len(world.restaurants)} restaurants, "
              f"{len(world.customers)} customers", flush=True)
        settings = RiderSettings(args.rider_speed, args.ping_interval, args.ignore_rate)
        agents = [RiderAgent(r, api, ledger, routes, settings, random.Random(f"{args.seed}:{i}"))
                  for i, r in enumerate(world.riders)]
        await asyncio.gather(*(a.ping() for a in agents))
        plans = plan_orders(rng, args.orders, world.customers, world.restaurants)

        started = time.monotonic()
        stop = asyncio.Event()
        rider_tasks = [asyncio.create_task(a.run(stop)) for a in agents]
        runner = OrderRunner(api, ledger, routes, secret, args.seed)
        gate = asyncio.Semaphore(ORDER_CONCURRENCY)
        placing = asyncio.gather(*(runner.run(p, gate) for p in plans))
        await wait_for_completion(ledger, placing, started + args.timeout)
        total = time.monotonic() - started
        stop.set()
        await asyncio.gather(*rider_tasks)
        if not placing.done():
            placing.cancel()
            ledger.error("timed out while orders were still being placed")
        finals = await fetch_finals(api, routes)
    missing = args.orders - len(ledger.placed_at)
    if missing:
        ledger.error(f"{missing} of {args.orders} orders were never placed")
    return summarize(ledger, finals, total)


def _fmt(seconds: float | None) -> str:
    return "n/a" if seconds is None else f"{seconds:.1f}s"


def print_summary(s: Summary) -> None:
    print("\n=== Tomato Live simulation summary ===")
    print(f"orders placed            {s.orders}")
    print(f"orders delivered         {s.delivered}/{s.orders}")
    print(f"double assignments       {s.double_assignments}")
    print(f"capacity violations      {s.capacity_violations} (max observed load {s.max_observed_load})")
    print(f"total time               {s.total_seconds:.1f}s")
    print(f"order -> assigned        p50 {_fmt(s.to_assigned_p50)}  p95 {_fmt(s.to_assigned_p95)}")
    print(f"order -> delivered       p50 {_fmt(s.to_delivered_p50)}  p95 {_fmt(s.to_delivered_p95)}")
    for name in sorted(s.counters):
        print(f"{name:<24} {s.counters[name]}")
    print(f"result                   {'PASS' if s.passed else 'FAIL'}")
    for failure in s.failures[:20]:
        print(f"  - {failure}")
    if len(s.failures) > 20:
        print(f"  ... and {len(s.failures) - 20} more")


def main(argv: list[str]) -> int:
    summary = asyncio.run(simulate(parse_args(argv)))
    print_summary(summary)
    return 0 if summary.passed else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
