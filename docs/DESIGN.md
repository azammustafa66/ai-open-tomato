# Tomato Live: module layout, phase plan and dispatch CAS design

Approved design (21 Dec 2026). Decisions summary and reasons: `HANDOFF.md` > Decisions.

## Context
The repo has only SPEC.md, CLAUDE.md/AGENTS.md (identical) and a docker-compose with postgres:16 and redis:7. We are building the backend that SPEC.md describes: orders, payments, rider locations, async dispatch, SSE tracking and AI support. An automated grader will test it, including a simulator run with 100 riders and 300 orders where zero double assignments are allowed. This plan fixes the module layout, the phase order (one phase per session, tests first) and the concurrency-critical SQL before any code is written.

## Decisions (confirmed with user)
| Topic | Decision |
|---|---|
| Build | Gradle Kotlin DSL + wrapper, Java 21, Spring Boot 4 |
| Data access | `JdbcClient` + hand-written SQL + Java records (no JPA) |
| Queue | Postgres `dispatch_jobs` table, `FOR UPDATE SKIP LOCKED`, lease-based |
| Modules | Spring Modulith modular monolith (verification test in build) |
| Payment gate | Restaurant does PLACED→ACCEPTED, CAS-guarded by `payment_status='PAID'` |
| AI | Spring AI 2.x + Google GenAI (Gemini, API key) with tool calls; deterministic fallback when there's no key or on error |
| Auth | register/login (BCrypt) + admin seeded from env; HS256 JWT `{sub, role, actor_id}` |
| Cancellation | Role-scoped: customer only in PLACED; restaurant in PLACED/ACCEPTED; admin any state before PICKED_UP |
| Dispatch radius | Fixed 5 km; if empty, re-enqueue with 5 s backoff |
| ETA | haversine ÷ avg speed (20 km/h, config) + handoff buffer, recomputed per ping |
| Errors | RFC 9457 ProblemDetail + `code` + `errors[]` on every endpoint |
| Order body | Lenient: `restaurant_id` required; `items[{name,quantity,price}]` or `total`; `delivery{lat,lng}` optional |
| Webhook | Bad/stale signature → 401; replayed event id → 409 `DUPLICATE_EVENT`; amount mismatch or unknown order → stored, flagged, 200, order not paid |
| Simulator | Python (asyncio + httpx) |
| Deploy | Multi-stage Dockerfile + `app` service in docker-compose |
| Bonus | None for now |

JSON is snake_case globally (Jackson 3 `PropertyNamingStrategies.SNAKE_CASE`) to match the hooks (`offer_id`, `rider_capacity`). Money is integer cents in the DB and the JSON `total` is a decimal number. Base package is `com.tomato.live`.

## Module layout (Spring Modulith, one Gradle project)
```
src/main/java/com/tomato/live/
  TomatoLiveApplication.java
  common/      (OPEN shared kernel) ProblemDetail advice + ApiException hierarchy, GeoPoint + Haversine,
               Clock bean, JacksonConfig, Ids
  auth/        users table, PasswordEncoder, JwtService (issue/verify), SecurityConfig, CurrentActor,
               POST /api/auth/register, /api/auth/login, admin seeder
  restaurant/  restaurants table (id, user_id, name, lat, lng); RestaurantDirectory API
  rider/       riders table (id, user_id, capacity, load); RiderCapacity API = capacity CAS SQL
  order/       orders, order_items, idempotency_keys, order_events; OrderStateMachine (pure),
               OrderService (CAS transitions), OrderController; publishes OrderStatusChanged / OrderReady
  payment/     payment_events; WebhookSignatureVerifier (pure), PaymentWebhookController → order API markPaid
  location/    Redis GEO + last-seen ZSET; POST /api/riders/{id}/location; OfflineSweeper; NearbyRiders API;
               publishes RiderLocationUpdated
  dispatch/    dispatch_jobs, offers; DispatchWorker, OfferTimeoutHandler, OfferService (accept);
               GET /api/riders/{id}/offers, POST /api/riders/{id}/offers/{offerId}/accept
  tracking/    SSE hub (GET /api/orders/{id}/track), Redis pub/sub fan-out, EtaCalculator
  support/     POST /api/support/ask; SupportTools (@Tool), GeminiSupportAgent, FallbackSupportAgent,
               DelayClassifier, GET /api/ops/delays (admin)
  eval/        POST /api/eval/actors, only when TOMATO_EVAL_ENABLED=true (@ConditionalOnProperty)
src/main/resources/db/migration/V1__...sql …
simulator/     simulate.py, requirements.txt
Dockerfile, docker-compose.yml (+ app), README.md
```
Since the post-Phase 9 refactor, each module is split into layer subpackages (`controller`, `service`, `dto`, …); types used across modules are marked `@NamedInterface("api")`. See HANDOFF.md.

Dependency direction has no cycles: `order` never calls `dispatch`. `dispatch` listens to `OrderReady` with a synchronous `@EventListener` that runs **inside the READY transition transaction**, so the job row commits atomically with READY. `dispatch` calls `order`'s `OrderAssignment` API and `rider`'s `RiderCapacity`. `tracking` and `support` only read through the public APIs of order, location and dispatch.

## Schema (Flyway, key parts)
- `users(id uuid pk, email unique null, password_hash null, role check in (CUSTOMER,RESTAURANT,RIDER,ADMIN), created_at)`
- `restaurants(id uuid pk, user_id fk, name, lat, lng)`
- `riders(id uuid pk, user_id fk, capacity int check>0, load int default 0, CHECK (load BETWEEN 0 AND capacity))`. The CHECK constraint is a second guard behind the CAS.
- `orders(id, customer_id, restaurant_id, status, payment_status PENDING|PAID, total_cents, delivery_lat, delivery_lng, rider_id null, assigned_at, ready_at, delay_reason null, version, created_at, updated_at)`. Index on `(status)` and `(rider_id) WHERE status IN ('READY','PICKED_UP')`
- `order_items(order_id, name, quantity, price_cents)`
- `idempotency_keys(customer_id, key, request_hash, order_id, created_at, PK(customer_id,key))`
- `order_events(id bigserial, order_id, type, from_status, to_status, actor_role, actor_id, data jsonb, at)`. These rows are the audit trail and the AI grounding source.
- `payment_events(event_id text PK, type, order_id, amount_cents, outcome APPLIED|AMOUNT_MISMATCH|UNKNOWN_ORDER|IGNORED_TYPE, received_at)`
- `offers(id uuid PK, order_id, rider_id, state PENDING|ACCEPTED|EXPIRED|CANCELLED, created_at, expires_at, decided_at)`
  - `CREATE UNIQUE INDEX offers_one_pending ON offers(order_id) WHERE state='PENDING'`
  - `CREATE UNIQUE INDEX offers_one_accepted ON offers(order_id) WHERE state='ACCEPTED'`
  - `CREATE INDEX ON offers(rider_id) WHERE state='PENDING'`
- `dispatch_jobs(id bigserial, kind DISPATCH|OFFER_TIMEOUT, order_id, offer_id null, run_at, locked_until null, attempts, created_at)`
  - `UNIQUE (order_id) WHERE kind='DISPATCH'` (at most one live dispatch job per order)
  - `UNIQUE (offer_id) WHERE kind='OFFER_TIMEOUT'`; index `(run_at)`

## Dispatch concurrency design (compare-and-set SQL)
Invariants:
- **I1:** an order has at most one rider.
- **I2:** `riders.load ≤ capacity` at all times.
- **I3:** an offer leaves PENDING exactly once.

**Capacity is reserved when the offer is created** and released on expire, cancel or delivery. Pending offers therefore count against capacity, and a rider never holds more than `capacity` orders plus offers. Every statement checks its affected-row count.

**Order transitions (generic CAS):**
```sql
UPDATE orders SET status=:to, updated_at=now(), version=version+1
 WHERE id=:id AND status=:from
   /* PLACED→ACCEPTED */     AND payment_status='PAID' AND restaurant_id=:actor
   /* ACCEPTED→READY */      AND restaurant_id=:actor      -- sets ready_at; same tx inserts DISPATCH job
   /* READY→PICKED_UP */     AND rider_id=:actor           -- only the assigned rider
   /* PICKED_UP→DELIVERED */ AND rider_id=:actor
-- 0 rows → re-read: 404 missing, 403 not owner, else 409 ILLEGAL_TRANSITION
```
`OrderStateMachine` checks transition legality in pure Java before the SQL runs. The SQL guard is the actual race protection.

**Mark paid (webhook):**
```sql
INSERT INTO payment_events(...) VALUES (...) ON CONFLICT (event_id) DO NOTHING;   -- 0 rows → 409 DUPLICATE_EVENT
UPDATE orders SET payment_status='PAID'
 WHERE id=:id AND payment_status='PENDING' AND total_cents=:amount;               -- 0 rows → outcome flagged
```

**Enqueue on READY** (same tx as the READY CAS):
`INSERT INTO dispatch_jobs(kind,order_id,run_at) VALUES ('DISPATCH',:oid,now()) ON CONFLICT DO NOTHING`

**Claim jobs (N virtual-thread workers polling ~200 ms):**
```sql
UPDATE dispatch_jobs j SET locked_until = now() + interval '15 seconds', attempts = attempts + 1
  FROM (SELECT id FROM dispatch_jobs
         WHERE run_at <= now() AND (locked_until IS NULL OR locked_until < now())
         ORDER BY run_at LIMIT :batch FOR UPDATE SKIP LOCKED) c
 WHERE j.id = c.id
RETURNING j.*;
```
A job is deleted on success, or rescheduled (`run_at=now()+5s, locked_until=NULL`) when no rider is found. If a worker crashes, the lease expires and another worker reclaims the job.

**Create offer (DISPATCH job).** Candidates come from Redis: `GEOSEARCH riders:geo FROMLONLAT lng lat BYRADIUS 5 km ASC COUNT 20`. The list is then filtered:
- in Redis, to riders with `ZSCORE riders:last_seen ≥ now−60s`;
- in SQL, to riders with `load < capacity` and no prior offer for this order.

One transaction is tried per candidate, nearest first:
```sql
-- 1. order guard + single pending offer (partial unique index acts as the CAS)
INSERT INTO offers(id, order_id, rider_id, state, created_at, expires_at)
SELECT :offerId, o.id, :riderId, 'PENDING', now(), now() + interval '30 seconds'
  FROM orders o
 WHERE o.id=:oid AND o.status='READY' AND o.rider_id IS NULL
ON CONFLICT DO NOTHING;
-- 0 rows → order not offerable / already has a pending offer: ROLLBACK, delete job, stop
-- 2. reserve capacity (CLAUDE.md rule)
UPDATE riders SET load = load + 1 WHERE id=:riderId AND load < capacity;
-- 0 rows → ROLLBACK, try next candidate
-- 3. schedule timeout, consume job
INSERT INTO dispatch_jobs(kind, order_id, offer_id, run_at)
VALUES ('OFFER_TIMEOUT', :oid, :offerId, now() + interval '30 seconds');
DELETE FROM dispatch_jobs WHERE id=:dispatchJobId;
COMMIT;
```

**Accept (HTTP; the JWT rider must equal `{id}`):**
```sql
UPDATE offers SET state='ACCEPTED', decided_at=now()
 WHERE id=:offerId AND rider_id=:riderId AND state='PENDING' AND expires_at > now()
RETURNING order_id;
-- 0 rows → 404 if no such offer for this rider, else 409 OFFER_NOT_PENDING (late/duplicate)
UPDATE orders SET rider_id=:riderId, assigned_at=now(), version=version+1
 WHERE id=:orderId AND status='READY' AND rider_id IS NULL;
-- 0 rows (cancelled meanwhile) → ROLLBACK → 409; separate tx marks offer CANCELLED + releases load
DELETE FROM dispatch_jobs WHERE kind='OFFER_TIMEOUT' AND offer_id=:offerId;
INSERT INTO order_events(... 'RIDER_ASSIGNED' ...);
COMMIT;
```

**Expire (OFFER_TIMEOUT job):**
```sql
UPDATE offers SET state='EXPIRED', decided_at=now()
 WHERE id=:offerId AND state='PENDING' AND expires_at <= now()
RETURNING rider_id, order_id;
-- 0 rows → already accepted/cancelled: delete job, no-op
UPDATE riders SET load = load - 1 WHERE id=:riderId AND load > 0;
INSERT INTO dispatch_jobs(kind,order_id,run_at) VALUES ('DISPATCH',:oid,now()) ON CONFLICT DO NOTHING;
DELETE FROM dispatch_jobs WHERE id=:timeoutJobId;
COMMIT;
```
Accept requires `expires_at > now()` and expire requires `expires_at <= now()`, both on the DB clock, and both CAS on `state='PENDING'`. So exactly one of them wins, and a late accept gets 409.

**Release capacity:**
- DELIVERED: the order CAS, then `UPDATE riders SET load=load-1 WHERE id=:rid AND load>0`, in the same tx.
- CANCEL on a READY order: the order CAS to CANCELLED, then `UPDATE offers SET state='CANCELLED' WHERE order_id=:oid AND state='PENDING' RETURNING rider_id`, then load−1 for each returned rider (and for `orders.rider_id` if assigned). The DISPATCH job is deleted. All of it runs in the same tx.

**Race coverage (proven by G1 tests):**
- Two workers on one order: the `offers_one_pending` index lets only one insert succeed.
- Two orders on one rider: `load < capacity` serializes on the rider row lock.
- Accept vs expire: they are disjoint on `state` and `expires_at`.
- Accept vs cancel: the order CAS fails, so accept returns 409.
- `offers_one_accepted` plus `rider_id IS NULL` are belt-and-braces for I1.
- The `riders` CHECK constraint is a backstop for I2.

## Location store
- Ping handling: `GEOADD riders:geo lng lat riderId` + `ZADD riders:last_seen nowMs riderId` + `PUBLISH rider-loc`, pipelined. There is no Postgres write.
- Only the owning rider may ping. Lat/lng ranges are validated.
- `OfflineSweeper` runs every 5 s: `ZRANGEBYSCORE riders:last_seen -inf now-60000` → `ZREM` from both keys. Dispatch also filters on last_seen, so it is correct between sweeps.

## Tracking (SSE)
`GET /api/orders/{id}/track` is open to the order's customer or an admin and returns a `SseEmitter` with a long timeout and a 15 s heartbeat. On connect it sends a `snapshot` (status, rider position, ETA). After that:
- `status` events come from `OrderStatusChanged` (after-commit listener).
- `location` events with `eta_seconds` come from `RiderLocationUpdated`, for orders in Redis set `rider:{id}:active_orders`, which is maintained on assign and on deliver/cancel.
- Cross-instance fan-out uses Redis pub/sub channel `order:{id}`.

ETA: before pickup it is rider→restaurant + restaurant→customer; after pickup it is rider→customer. Both use haversine ÷ 20 km/h + a 60 s handoff buffer.

## AI support
`POST /api/support/ask {order_id, question}` is open to the order's customer or an admin.
- `@Tool` functions are `get_order_status`, `get_order_timeline` (order_events), `get_rider_eta` and `get_delay_reason`, all scoped to the caller's order.
- The Gemini system prompt says to answer only from tool output and never state a status the tools didn't return.
- The fallback agent classifies intent (where / why-late / other) by keyword, calls the same tools and fills templates.
- The response carries `{answer, intent, facts{status, eta_seconds, delay_reason}, source: "gemini"|"rules"}`, so grounding can be checked.
- `DelayClassifier` is rule-based over the timeline:
  - `NO_RIDER_AVAILABLE` when offers expired or backoff loops ran.
  - `KITCHEN_DELAY` when ACCEPTED→READY exceeds a threshold.
  - `PAYMENT_PENDING`.
  - `RIDER_DELAYED` when the ETA keeps growing.
  - `ON_TIME` otherwise.

  It writes `orders.delay_reason`. `GET /api/ops/delays` (admin) lists late orders by reason.

## Phase plan (one phase per session; tests written first; completion text after each)
0. **Scaffold.** Gradle wrapper, Boot 4, Modulith, JdbcClient, Flyway V1 (users), Redis, springdoc at `/docs`, Jackson snake_case, ProblemDetail advice, Testcontainers base test, Modulith `verify()` test, Dockerfile + compose `app`, actuator health. *Verify:* `./gradlew test` green; `/docs` loads.
1. **Eval hooks.** riders/restaurants migrations, JwtService (issue), `POST /api/eval/actors` gated on `TOMATO_EVAL_ENABLED`. Riders are seeded into Redis GEO/last_seen near `near` with jitter so they're dispatchable. *Tests:* exact response shape; 404 when the flag is off.
2. **Auth.** Security filter chain, roles, register/login, admin seeder, 401/403 as ProblemDetail, validation errors. *Tests:* per-role access matrix; bad/expired JWT.
3. **Orders + idempotency.** orders/items/events/idempotency migrations, `OrderStateMachine`, CAS transitions, role-scoped cancel, `GET /api/orders/{id}`. Idempotency rules:
   - The Idempotency-Key header is required.
   - Same key + same body hash returns the original order.
   - Same key with a different body → 409 `IDEMPOTENCY_KEY_REUSED`.
   - Concurrent requests with the same key collapse to one order via `INSERT … ON CONFLICT DO NOTHING` on the PK.

   *Tests:* every illegal transition → 409; 20 parallel same-key POSTs → 1 order.
4. **Payments webhook.** `WebhookSignatureVerifier`:
   - Parse `t=…,v1=…` from the header.
   - HMAC-SHA256 over `t + "." + raw body bytes`, taking the body as `@RequestBody byte[]` before any JSON parsing.
   - `MessageDigest.isEqual` for the compare and a ±300 s tolerance.
   - The secret comes from `TOMATO_WEBHOOK_SECRET` (`whsec_aiopen_r2_test`).

   Then the event-id insert and mark-paid CAS. *Tests:* forged sig, stale t, tampered body, replay → 409, amount mismatch, accept blocked until paid.
5. **Locations.** Ping endpoint, Redis GEO/ZSET, offline sweeper, `NearbyRiders`. *Tests:* nearest ordering, 60 s offline via an injected Clock, and no Postgres writes per ping.
6. **Dispatch.** offers/jobs migrations, worker, timeout handler, accept endpoint, offers list (exactly `{"offers":[{"offer_id","order_id"}]}`), capacity release on deliver/cancel. *Tests (G1):*
   - 50 READY orders × 20 riders with 8 parallel workers, checking I1 and I2.
   - 100 concurrent accepts of one offer → 1 success.
   - Accept after expiry → 409.
   - Expiry re-offers to the next-nearest rider.
7. **SSE tracking + ETA.** Hub, Redis fan-out, active-orders set, EtaCalculator. *Tests:* ETA unit tests; SSE integration test receives snapshot → status → location.
8. **AI support.** Spring AI Google GenAI starter (pin the exact Boot-4-compatible Spring AI 2.x version in phase 0), tools, fallback, DelayClassifier, ops endpoint. *Tests:* fallback answers match DB state; the Gemini path is tested with a stubbed `ChatModel` that asserts tool calls; no answer states a status absent from the facts.
9. **Tests + simulator + docs.**
   - JaCoCo ≥ 80% gate.
   - `simulator/simulate.py`:
     1. Creates actors via the eval hook.
     2. Places 200 orders (`--orders 300` for grader mode).
     3. Signs payment webhooks, then has the restaurant accept and set READY.
     4. Moves 100 riders with 5 s pings.
     5. Riders poll offers and accept them, randomly ignoring some to exercise timeouts.
     6. Riders pick up and deliver.
     7. It asserts zero double assignment and zero capacity overflow.
   - README covers the API, SSE contract, env vars and the simulator.

## Config / env
`DB_URL/USER/PASSWORD`, `REDIS_URL`, `JWT_SECRET`, `TOMATO_WEBHOOK_SECRET`, `TOMATO_EVAL_ENABLED`, `ADMIN_EMAIL/PASSWORD`, `GEMINI_API_KEY` (optional), `DISPATCH_RADIUS_KM=5`, `OFFER_TTL_SECONDS=30`, `RIDER_OFFLINE_SECONDS=60`, `AVG_SPEED_KMH=20`.

## Verification (end-to-end)
- `docker compose up -d postgres redis && ./gradlew test`: unit tests, Testcontainers integration tests, the Modulith verify test and the race tests.
- `docker compose up --build app`, then `python simulator/simulate.py --orders 300 --riders 100`. It must report 0 double assignments, 0 capacity violations and all orders delivered.
- Manual checks:
  - `/docs` renders.
  - `curl -N …/api/orders/{id}/track` streams events.
  - Forged and replayed webhooks are rejected.
  - `/api/support/ask` answers match `GET /api/orders/{id}`.
