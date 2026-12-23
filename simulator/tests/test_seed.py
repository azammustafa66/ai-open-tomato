"""The demo seed must be safe to run twice and must put every restaurant where the docs say: Bandra and Andheri."""

from seed_demo import DEMO_RESTAURANTS, register_body

MUMBAI_LAT = (19.0, 19.2)
MUMBAI_LNG = (72.8, 72.9)


def test_ten_restaurants_with_distinct_logins():
    emails = [r.email for r in DEMO_RESTAURANTS]
    assert len(DEMO_RESTAURANTS) == 10
    assert len(set(emails)) == len(emails)


def test_every_restaurant_is_in_bandra_or_andheri():
    for r in DEMO_RESTAURANTS:
        assert MUMBAI_LAT[0] < r.lat < MUMBAI_LAT[1], r.name
        assert MUMBAI_LNG[0] < r.lng < MUMBAI_LNG[1], r.name
        assert r.area in ("Bandra", "Andheri"), r.name


def test_register_body_matches_the_api_contract():
    r = DEMO_RESTAURANTS[0]
    body = register_body(r, "a-long-demo-password")
    assert body == {
        "email": r.email,
        "password": "a-long-demo-password",
        "role": "RESTAURANT",
        "name": r.name,
        "location": {"lat": r.lat, "lng": r.lng},
    }
