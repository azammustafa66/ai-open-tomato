#!/usr/bin/env python3
"""Seed demo restaurants around Bandra and Andheri, Mumbai, through the public API (POST /api/auth/register).

Safe to run again: a restaurant whose email is already registered (409 EMAIL_TAKEN) is skipped. Standard library
only, so it runs with any python3:

    python3 seed_demo.py --base https://tomato-live.fly.dev

Each restaurant can sign in with its email and the password from --password (or env DEMO_PASSWORD).
"""

import argparse
import json
import os
import sys
import urllib.error
import urllib.request
from dataclasses import dataclass

DEFAULT_BASE = "http://localhost:8080"
DEFAULT_PASSWORD = "Demo-Restaurant-2026!"
EMAIL_DOMAIN = "demo.tomato-live.example"
HTTP_TIMEOUT_S = 30
HTTP_CONFLICT = 409


@dataclass(frozen=True)
class DemoRestaurant:
    slug: str
    name: str
    area: str
    lat: float
    lng: float

    @property
    def email(self) -> str:
        return f"{self.slug}@{EMAIL_DOMAIN}"


DEMO_RESTAURANTS = (
    DemoRestaurant("carter-road-kebabs", "Demo Carter Road Kebabs", "Bandra", 19.0657, 72.8226),
    DemoRestaurant("hill-road-biryani", "Demo Hill Road Biryani", "Bandra", 19.0553, 72.8340),
    DemoRestaurant("linking-road-dosa", "Demo Linking Road Dosa", "Bandra", 19.0646, 72.8347),
    DemoRestaurant("bandstand-cafe", "Demo Bandstand Cafe", "Bandra", 19.0461, 72.8209),
    DemoRestaurant("pali-hill-pizza", "Demo Pali Hill Pizza", "Bandra", 19.0680, 72.8270),
    DemoRestaurant("lokhandwala-thali", "Demo Lokhandwala Thali", "Andheri", 19.1430, 72.8260),
    DemoRestaurant("versova-seafood", "Demo Versova Seafood", "Andheri", 19.1310, 72.8150),
    DemoRestaurant("four-bungalows-chaat", "Demo Four Bungalows Chaat", "Andheri", 19.1265, 72.8290),
    DemoRestaurant("andheri-east-momos", "Demo Andheri East Momos", "Andheri", 19.1155, 72.8550),
    DemoRestaurant("marol-pav-bhaji", "Demo Marol Pav Bhaji", "Andheri", 19.1180, 72.8790),
)


def register_body(restaurant: DemoRestaurant, password: str) -> dict:
    return {
        "email": restaurant.email,
        "password": password,
        "role": "RESTAURANT",
        "name": restaurant.name,
        "location": {"lat": restaurant.lat, "lng": restaurant.lng},
    }


def post_json(url: str, body: dict) -> tuple[int, dict]:
    request = urllib.request.Request(url, data=json.dumps(body).encode(), method="POST",
                                     headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(request, timeout=HTTP_TIMEOUT_S) as response:
            return response.status, json.load(response)
    except urllib.error.HTTPError as error:
        return error.code, json.loads(error.read() or b"{}")


def seed(base: str, password: str) -> int:
    failures = 0
    for restaurant in DEMO_RESTAURANTS:
        status, body = post_json(f"{base}/api/auth/register", register_body(restaurant, password))
        if status in (200, 201):
            print(f"created  {restaurant.name} ({restaurant.area}) {restaurant.email}")
        elif status == HTTP_CONFLICT:
            print(f"exists   {restaurant.name} ({restaurant.area}) {restaurant.email}")
        else:
            failures += 1
            print(f"FAILED   {restaurant.name}: HTTP {status} {body.get('code')} {body.get('detail')}", file=sys.stderr)
    return failures


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--base", default=os.environ.get("BASE", DEFAULT_BASE))
    parser.add_argument("--password", default=os.environ.get("DEMO_PASSWORD", DEFAULT_PASSWORD))
    args = parser.parse_args()
    return 1 if seed(args.base.rstrip("/"), args.password) else 0


if __name__ == "__main__":
    sys.exit(main())
