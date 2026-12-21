# Tomato Live
Backend only. Full brief is in SPEC.md - read it before any phase.
Stack: Java 21, Spring Boot 4, Postgres 16, Redis 7, Flyway, springdoc (/docs).

Rules:
- Dispatch never runs inside the HTTP request. Use a queue and a worker.
- No double assignment: compare-and-set SQL (UPDATE ... WHERE status/rider_id/state guard), always check affected rows.
- Rider capacity: UPDATE riders SET load = load + 1 WHERE id = ? AND load < capacity.
- Offers: PENDING to ACCEPTED or EXPIRED via compare-and-set on state and expires_at. Late accept returns 409.
- Payment webhook: HMAC-SHA256 over <t>.<raw body bytes>, constant-time compare, 5 minute tolerance, unique event id for replays.
- Locations: Redis GEOADD plus a last-seen sorted set. Offline after 60s. Never one Postgres row per ping.
- One consistent error format on every endpoint.
- Test hooks must match SPEC.md exactly: /api/eval/actors, GET /api/riders/:id/offers, webhook secret from env (whsec_aiopen_r2_test).
- Write tests first. One phase per session.
- After a phase finishes give the user a completion text
- Before ending any session, update HANDOFF.md and commit. Never leave the build broken.
