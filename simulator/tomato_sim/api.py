"""Thin async client for the public API and the SPEC.md test hooks. Nothing else is called."""

import asyncio
from dataclasses import dataclass
from typing import Any

import httpx

from tomato_sim.geo import Point

# Only failures where the request surely never reached the server are retried, so a retry can never
# turn one accept or status change into two.
RETRYABLE = (httpx.ConnectError, httpx.ConnectTimeout, httpx.PoolTimeout)
MAX_ATTEMPTS = 5
BACKOFF_SECONDS = 0.2


class ApiError(Exception):
    def __init__(self, what: str, response: httpx.Response):
        super().__init__(f"{what}: HTTP {response.status_code} {response.text[:300]}")
        self.status = response.status_code
        self.code = _error_code(response)


def _error_code(response: httpx.Response) -> str | None:
    try:
        body = response.json()
    except ValueError:
        return None
    return body.get("code") if isinstance(body, dict) else None


@dataclass(frozen=True)
class Offer:
    offer_id: str
    order_id: str


class TomatoApi:
    def __init__(self, client: httpx.AsyncClient):
        self._client = client

    async def _send(self, method: str, path: str, token: str | None = None, **kwargs: Any) -> httpx.Response:
        headers = dict(kwargs.pop("headers", {}))
        if token:
            headers["Authorization"] = f"Bearer {token}"
        for attempt in range(1, MAX_ATTEMPTS + 1):
            try:
                return await self._client.request(method, path, headers=headers, **kwargs)
            except RETRYABLE:
                if attempt == MAX_ATTEMPTS:
                    raise
                await asyncio.sleep(BACKOFF_SECONDS * 2 ** (attempt - 1))
        raise AssertionError("unreachable")

    @staticmethod
    def _expect(response: httpx.Response, status: int, what: str) -> httpx.Response:
        if response.status_code != status:
            raise ApiError(what, response)
        return response

    async def eval_actors(self, riders: int, restaurants: int, customers: int, near: Point,
                          capacity: int) -> dict[str, Any]:
        body = {"riders": riders, "restaurants": restaurants, "customers": customers,
                "near": near.as_json(), "rider_capacity": capacity}
        response = await self._send("POST", "/api/eval/actors", json=body)
        return self._expect(response, 200, "POST /api/eval/actors").json()

    async def create_order(self, token: str, idempotency_key: str, body: dict[str, Any]) -> dict[str, Any]:
        response = await self._send("POST", "/api/orders", token, json=body,
                                    headers={"Idempotency-Key": idempotency_key})
        return self._expect(response, 201, "POST /api/orders").json()

    async def payment_webhook(self, raw_body: bytes, signature: str) -> dict[str, Any]:
        response = await self._send("POST", "/api/payments/webhook", content=raw_body,
                                    headers={"Content-Type": "application/json", "X-Signature": signature})
        return self._expect(response, 200, "POST /api/payments/webhook").json()

    async def set_status(self, token: str, order_id: str, status: str) -> dict[str, Any]:
        response = await self._send("POST", f"/api/orders/{order_id}/status", token, json={"status": status})
        return self._expect(response, 200, f"POST /api/orders/{{id}}/status {status}").json()

    async def get_order(self, token: str, order_id: str) -> dict[str, Any]:
        response = await self._send("GET", f"/api/orders/{order_id}", token)
        return self._expect(response, 200, "GET /api/orders/{id}").json()

    async def ping(self, token: str, rider_id: str, at: Point) -> None:
        response = await self._send("POST", f"/api/riders/{rider_id}/location", token, json=at.as_json())
        self._expect(response, 204, "POST /api/riders/{id}/location")

    async def offers(self, token: str, rider_id: str) -> list[Offer]:
        response = await self._send("GET", f"/api/riders/{rider_id}/offers", token)
        body = self._expect(response, 200, "GET /api/riders/{id}/offers").json()
        return [Offer(o["offer_id"], o["order_id"]) for o in body["offers"]]

    async def accept(self, token: str, rider_id: str, offer_id: str) -> httpx.Response:
        """Returns the raw response: 200 and 409 OFFER_NOT_PENDING are both normal outcomes."""
        return await self._send("POST", f"/api/riders/{rider_id}/offers/{offer_id}/accept", token)
