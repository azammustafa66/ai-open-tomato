# Tomato Live architecture

This document describes how the backend is built and why. For running it and the API, see `README.md`. For the brief, see `SPEC.md`. `docs/DESIGN.md` is the original design and phase plan, and `HANDOFF.md` records each phase's decisions.

## 1. Shape of the system

Tomato Live is one deployable Spring Boot application, a modular monolith built with Spring Modulith. It uses two stores, each for what it does best:

- **Postgres 16** is the source of truth for users, restaurants, riders, orders, payments, offers and the dispatch job queue. Every state change is a compare-and-set (CAS) `UPDATE`. Constraints and partial unique indexes act as a second line of defence.
- **Redis 7** holds fast-changing, disposable state: rider positions (GEO), last-seen times (ZSET), tracking data for active orders, and pub/sub for live streams. Losing it costs at most one ping interval of positions. No order data is lost.

```mermaid
flowchart LR
  C[Customer] -->|REST + SSE| APP
  R[Restaurant] -->|REST| APP
  D[Rider] -->|REST: pings, offers, accept| APP
  PSP[Payment provider] -->|signed webhook| APP
  APP[(Tomato Live<br/>Spring Boot)] --> PG[(Postgres 16)]
  APP --> RD[(Redis 7)]
  APP -->|tool calls| GM[Gemini]
  subgraph APP_INTERNAL[inside the app]
    W[Dispatch workers<br/>virtual threads] --> PG
    S[Schedulers: offline sweep 5 s,<br/>delay sweep 30 s, SSE heartbeat 15 s]
  end
```

In production it runs on one Fly.io machine in Singapore (`sin`) with Redis inside the same container, and Postgres is Supabase in Mumbai (section 12). Fly no longer starts new machines in Mumbai, so each database round trip crosses between the two cities, roughly 60 ms each way. Locally, docker-compose runs Postgres and Redis as separate containers.

The stack is Java 21, Spring Boot 4.1, Spring Modulith 2.1, Spring AI 2.0 (Google GenAI starter), JdbcClient with hand-written SQL (no JPA), Flyway, springdoc (`/docs`), Lombok, and JUnit 5 with Testcontainers.

## 2. Modules

Each top-level package under `com.tomato.live` is a Modulith application module:

| Module | Owns |
|---|---|
| `common` (open) | Error format (`ApiException`, `GlobalProblemHandler`), `GeoPoint` / `LatLng` / `Money`, clock and OpenAPI config, raw-body JSON reader |
| `auth` | Register and login (BCrypt), HS256 JWT issue and verify, roles, security filter chain, 401/403 as ProblemDetail, admin seeder |
| `restaurant` | Restaurant directory (lookup, position) and the `GET /api/restaurants` list (haversine in SQL, nearest first, paged) |
| `rider` | Rider registry and capacity (`load` reserve and release) |
| `order` | Order creation with idempotency, state machine, CAS transitions, timeline (`order_events`), tracking and payment views used by other modules |
| `payment` | Webhook signature verification, event de-duplication, marking orders paid |
| `location` | Rider pings into Redis, offline sweeper, nearby-rider search |
| `dispatch` | Job queue, workers, offers, offer timeouts, accept endpoint, capacity release on deliver or cancel |
| `tracking` | SSE hub, Redis fan-out, ETA calculation |
| `support` | AI answers (Gemini and rules), grounding check, delay classification, ops delays endpoint |
| `eval` | The SPEC test hook `POST /api/eval/actors`, loaded only when `TOMATO_EVAL_ENABLED=true` |
| `ratelimit` | Token buckets in Redis (Bucket4j), the request filter after the security chain, and `RateLimiter` used by login |

The dependency graph has no cycles. `common` is left out because every module may use it.

```mermaid
flowchart TD
  auth --> restaurant & rider
  order --> auth & restaurant
  payment --> order
  location --> auth
  dispatch --> auth & location & order & restaurant & rider
  tracking --> auth & location & order
  support --> auth & dispatch & order & tracking
  eval --> auth & location & restaurant & rider
  auth --> ratelimit
```

`order` does not depend on `dispatch`. Dispatch learns about orders through events (section 4), so the order module stays free of delivery logistics.

### Package layout inside a module

Code is split into layer subpackages. A module has only the ones it needs:

```
<module>/
  controller/   HTTP endpoints (thin: validate, call a service, map to a DTO)
  service/      business logic and transactions
  repository/   JdbcClient SQL or Redis access
  dto/          request/response records and cross-module read models
  model/        domain records and enums
  event/        application events published by this module
  config/       @ConfigurationProperties and bean wiring
  security/ listener/ stream/ agent/ validation/ util/   module-specific roles
```

A type is visible to other modules only if it carries `@NamedInterface("api")`; 32 types do. Everything else is internal even when it is Java-`public`. `ModularityTest` calls `ApplicationModules.verify()` and fails the build on any illegal reference or cycle.

Lombok generates constructors (`@RequiredArgsConstructor`), loggers (`@Slf4j`) and simple accessors. `lombok.config` copies `@Qualifier` onto generated constructors, which the Docker build needs too. Data carriers are Java records.

## 3. Request handling and security

- Authentication is stateless. Spring Security's OAuth2 resource server verifies HS256 JWTs (`{sub, role, actor_id}`) with the same secret `JwtService` signs with, allowing 60 s clock skew. CSRF is off because there are no cookies.
- Open endpoints are register, login, the webhook (authenticated by its signature), `/docs`, health, and the eval hook when enabled.
- The URL rule only requires a token. The services check ownership on the order or rider itself: the order's customer, restaurant or assigned rider; a rider's own id. A stranger asking for someone else's order gets `404 ORDER_NOT_FOUND`, not 403, so order ids cannot be probed.
- ADMIN is not a superuser. It is allowed only where listed (order reads, cancel before pickup, SSE, support, ops delays).

### One error format

Every failure, including 401/403 from the security chain, framework errors (bad JSON, wrong method, unsupported media type) and 500s, is an RFC 9457 ProblemDetail with two extensions: a machine-readable `code` and `errors[{field,message}]` for validation. `GlobalProblemHandler` handles controller errors and `SecurityProblemHandler` handles the filter chain. Stack traces and exception messages are never returned. A 500 is `INTERNAL_ERROR` with a generic detail, and the cause is logged server-side.

## 4. Order lifecycle

```mermaid
stateDiagram-v2
  [*] --> PLACED: POST /api/orders (Idempotency-Key)
  PLACED --> ACCEPTED: restaurant, only if payment_status = PAID
  ACCEPTED --> READY: restaurant (enqueues dispatch)
  READY --> READY: rider accepts offer (rider_id set)
  READY --> PICKED_UP: assigned rider
  PICKED_UP --> DELIVERED: assigned rider (releases capacity)
  PLACED --> CANCELLED: customer, restaurant, admin
  ACCEPTED --> CANCELLED: restaurant, admin
  READY --> CANCELLED: admin (cancels offers, releases capacity)
```

- **Idempotent creation:**
  - The customer sends an `Idempotency-Key` header. `(customer_id, key)` is the primary key of `idempotency_keys`, holding a hash of the request body.
  - Concurrent requests with the same key collapse to one order through `INSERT … ON CONFLICT DO NOTHING`.
  - A replay with the same body returns the original order with `Idempotent-Replayed: true`. The same key with a different body is `409 IDEMPOTENCY_KEY_REUSED`.
- **Transitions:**
  - `OrderStateMachine` checks legality and role in plain Java (fast, clear errors).
  - The real race guard is SQL: `UPDATE orders SET status = :to … WHERE id = :id AND status = :from AND <owner guard>`, which adds `payment_status = 'PAID'` for acceptance.
  - When 0 rows change, the order is re-read to choose between 404, 403 and `409 ILLEGAL_TRANSITION`.
  - Each successful transition writes an `order_events` row in the same transaction. This audit trail is also the AI grounding source.
- **Events:** `order` publishes `OrderReady`, `OrderStatusChanged` and `RiderAssigned`.
  - `dispatch` listens **synchronously, inside the publishing transaction**. On READY it inserts the `dispatch_jobs` row; on DELIVERED or CANCELLED it releases capacity and cancels open offers. Order and dispatch state therefore commit or roll back together.
  - `tracking` listens **after commit** (`@TransactionalEventListener`), so a stream never shows a change that rolled back.

## 5. Dispatch: a queue, never the request

The rule is that dispatch never runs inside an HTTP request. Setting READY only inserts a job row; background workers do the matching.

### Job queue

The queue is the `dispatch_jobs` table, with `kind` either `DISPATCH` or `OFFER_TIMEOUT`. Partial unique indexes allow one live DISPATCH job per order and one timeout per offer, so enqueueing twice is harmless.

`DISPATCH_WORKERS` (default 8) virtual threads poll every 200 ms and claim up to 10 due jobs each:

```sql
UPDATE dispatch_jobs j SET locked_until = now() + interval '15 seconds', attempts = attempts + 1
  FROM (SELECT id FROM dispatch_jobs
         WHERE run_at <= now() AND (locked_until IS NULL OR locked_until < now())
         ORDER BY run_at LIMIT :batch FOR UPDATE SKIP LOCKED) c
 WHERE j.id = c.id
RETURNING j.*;
```

`SKIP LOCKED` lets workers, including those on other instances, share the queue without blocking each other. The 15 s lease means a crashed worker's jobs are picked up again. A finished job is deleted. A DISPATCH job that finds no rider is rescheduled 5 s later.

### Making an offer

1. `GEOSEARCH riders:geo` within `DISPATCH_RADIUS_KM` (5 km) of the restaurant returns the 20 nearest riders.
2. Riders not seen for `RIDER_OFFLINE_SECONDS` (60 s) are dropped, and so are riders already offered this order.
3. Candidates are tried nearest first, one transaction each:
   - **Insert the offer** (PENDING, `expires_at = now() + OFFER_TTL_SECONDS`), guarded by `orders.status = 'READY' AND rider_id IS NULL`. The `offers_one_pending` partial unique index guarantees at most one pending offer per order.
   - **Reserve capacity:** `UPDATE riders SET load = load + 1 WHERE id = ? AND load < capacity`. If 0 rows change, roll back and try the next rider.
   - **Schedule** an `OFFER_TIMEOUT` job at `expires_at` and delete the DISPATCH job.

Capacity is reserved when the offer is made, so pending offers count against it. A rider never holds more than `capacity` orders and offers combined.

### Accept, expire, release

| Action | Guard | On 0 rows |
|---|---|---|
| Accept (HTTP, rider) | `UPDATE offers SET state='ACCEPTED' WHERE id=? AND rider_id=? AND state='PENDING' AND expires_at > now()`, then `UPDATE orders SET rider_id=? WHERE id=? AND status='READY' AND rider_id IS NULL` | `404 OFFER_NOT_FOUND` or `409 OFFER_NOT_PENDING` |
| Expire (timeout job) | `UPDATE offers SET state='EXPIRED' WHERE id=? AND state='PENDING' AND expires_at <= now()`, then `load - 1` and re-enqueue DISPATCH | no-op (it was already accepted or cancelled) |
| Deliver | Order CAS to DELIVERED, then `load = load - 1 WHERE load > 0` in the same transaction | 409 |
| Cancel | Order CAS to CANCELLED, then pending offers to CANCELLED, release each rider's load, delete the order's jobs | 409 |

Accept needs `expires_at > now()` and expire needs `expires_at <= now()`. Both read the **database clock** and both require `state = 'PENDING'`, so exactly one of them can win. A late accept is a 409, never a silent success.

### Invariants and backstops

| Invariant | Primary guard | Backstop |
|---|---|---|
| An order has at most one rider | `rider_id IS NULL` CAS on accept | `offers_one_accepted` unique index |
| `load ≤ capacity` | `load < capacity` CAS | `CHECK (load BETWEEN 0 AND capacity)` |
| An offer leaves PENDING once | `state = 'PENDING'` CAS | `CHECK ((state = 'PENDING') = (decided_at IS NULL))` |

`DispatchRaceIT` runs many parallel workers and accepts against these invariants. The simulator checks them end to end (section 11).

## 6. Payments webhook

`POST /api/payments/webhook` is open, and the signature is the authentication. Steps:

1. The body is read as **raw bytes** before any JSON parsing.
2. The `X-Signature: t=<unix>,v1=<hex>` header is parsed.
3. HMAC-SHA256 is computed over `"<t>." + raw bytes` with `TOMATO_WEBHOOK_SECRET`. The app does not start without it.
4. The result is compared in constant time (`MessageDigest.isEqual`), and `|now − t| ≤ 300 s` is required. A failure on either check is `401 INVALID_SIGNATURE`.
5. `INSERT INTO payment_events … ON CONFLICT (event_id) DO NOTHING`. A replayed event id is `409 DUPLICATE_EVENT`.
6. `UPDATE orders SET payment_status='PAID' WHERE id=? AND payment_status='PENDING' AND total_cents=?`.

The event's outcome is stored as one of `APPLIED`, `AMOUNT_MISMATCH`, `UNKNOWN_ORDER`, `ALREADY_PAID`, `ORDER_CANCELLED` or `IGNORED_TYPE`, and the response is 200. A mismatched or unknown payment is kept for audit but never marks an order paid. Money is integer cents in the database and a decimal number in JSON.

## 7. Rider locations

A ping (`POST /api/riders/{id}/location`, own id only, lat and lng validated) sends one pipelined Redis round trip:

```
GEOADD riders:geo <lng> <lat> <riderId>
ZADD   riders:last_seen <nowMs> <riderId>
PUBLISH rider-loc <payload>
```

A ping never writes to Postgres (`NoPostgresWritesPerPingIT` proves it). `OfflineSweeper` runs every 5 s and removes riders idle for more than 60 s from both keys. Dispatch filters on `last_seen` as well, so it stays correct between sweeps. The clock is injected, so tests control time.

## 8. Live tracking (SSE)

`GET /api/orders/{id}/track` (the order's customer, or ADMIN) returns an `SseEmitter`:

- A `snapshot` event is sent on connect with status, rider position and ETA. After that come `status` events, from the `order` after-commit listeners, and `location` events, from rider pings.
- Fan-out works across instances:
  - Changes are published to the Redis channel `order:{id}`.
  - `TrackingHub` keeps one Redis subscription per order with local subscribers and drops it when the last one leaves.
  - Each subscriber has a bounded queue drained by its own virtual thread, so a slow client cannot block the others.
- Location to order mapping: a ping from rider X is relevant to the orders in `rider:{X}:active_orders` (a Redis SET). The set gains an order on assignment and loses it on delivery or cancel. `order:{id}:track` (HASH) holds the restaurant and delivery points used for ETA, and `order:{id}:eta` (LIST) keeps the last 5 ETAs for delay detection.
- A `:heartbeat` comment goes out every 15 s. A terminal status ends the stream, and the server closes it after 30 minutes. There is no resume: on reconnect the client gets a fresh snapshot.
- ETA is haversine distance ÷ `AVG_SPEED_KMH` (20) + 60 s. Before pickup the distance is rider → restaurant → customer; after pickup it is rider → customer.

## 9. AI support

`POST /api/support/ask {order_id, question}` (the order's customer, or ADMIN):

1. **Facts first.** `SupportTools` is built for that one order and exposes `get_order_status`, `get_order_timeline`, `get_rider_eta` and `get_delay_reason`. The model cannot see other orders.
2. **Gemini path.**
   - Spring AI `ChatClient` uses tool calling with the configured model (`GEMINI_MODEL`, default `gemini-3.5-flash-lite`, temperature 0).
   - The system prompt says to answer only from tool output.
   - The call runs on a virtual thread with a 20 s timeout and never holds a database transaction.
3. **Grounding check.** `GroundingCheck` rejects an answer that states an order status other than the one the tools returned.
4. **Rules fallback.** `IntentClassifier` (where, why late, other) and `AnswerTemplates` build a deterministic answer from the same facts. It is used when Gemini errors, times out, returns a blank answer or fails grounding.
5. **Response.** The answer comes back as `{answer, intent, facts{status, eta_seconds, delay_reason}, source: "gemini"|"rules"}`. `facts` always matches `GET /api/orders/{id}`.

**Delay classification.** `DelayClassifier` is rule-based. It returns `ON_TIME` unless one of these applies:

| Reason | Condition |
|---|---|
| `PAYMENT_PENDING` | unpaid for more than 5 minutes |
| `KITCHEN_DELAY` | ACCEPTED → READY took more than 20 minutes |
| `NO_RIDER_AVAILABLE` | READY with no rider for more than 2 minutes |
| `RIDER_DELAYED` | the last 3 ETAs rise strictly, by 60 s or more in total |

`DelaySweeper` reclassifies active orders every 30 s, in batches of 500, and stores `orders.delay_reason`. `GET /api/ops/delays` (ADMIN) lists late orders by reason.

## 10. Data model

Flyway migrations live in `src/main/resources/db/migration`:

| Migration | Tables |
|---|---|
| V1 | `users` (role CHECK; email and password nullable for eval actors) |
| V2 | `restaurants` (one per user, lat and lng CHECKs) |
| V3 | `riders` (`capacity > 0`, `CHECK (load BETWEEN 0 AND capacity)`) |
| V4 | `orders` (status and payment CHECKs, `version`, active-rider index), `order_items`, `idempotency_keys`, `order_events` |
| V5 | `payment_events` (`event_id` PK = replay guard, outcome CHECK) |
| V6 | `offers` (`offers_one_pending`, `offers_one_accepted`, pending-by-rider index), `dispatch_jobs` (one DISPATCH per order, one timeout per offer, `run_at` index) |
| V7 | `orders.delay_reason` CHECK, `delay_classified_at`, late-orders partial index |
| V8 | Row-level security on all 10 app tables (no policies, not FORCEd), so Supabase's Data API roles see no rows; `RowLevelSecurityIT` fails on any `public` table without it |

Redis holds no data that cannot be rebuilt: positions come back with the next ping, and tracking keys are rewritten on assignment and pickup.

**Redis keys:**

| Key or channel | Type | Purpose |
|---|---|---|
| `riders:geo` | GEO | Rider positions |
| `riders:last_seen` | ZSET (epoch ms) | Liveness; offline after 60 s |
| `rider:{id}:active_orders` | SET | Orders a ping should update |
| `order:{id}:track` | HASH | Points for ETA |
| `order:{id}:eta` | LIST | Last 5 ETAs |
| `rider-loc` | pub/sub | Ping fan-out |
| `order:{id}` | pub/sub | SSE fan-out across instances |
| `rate-limit:{plan}:{sha-256 prefix}` | STRING (Bucket4j state) | Token bucket per user, register IP or login email; expires once full again |

## 11. Testing strategy

Tests are written first for every phase. `./gradlew check` runs everything and enforces **80% line coverage** with JaCoCo; it is currently about 94%.

- **Unit tests:** state machine, ETA, signature verifier, delay classifier, intent classifier, grounding check, templates and validators.
- **Integration tests (`*IT`):**
  - Testcontainers starts `postgres:16` and `redis:7`.
  - The tests cover the full HTTP stack: the access matrix per role, the error format on framework errors, idempotency under 20 parallel requests, webhook forgery, staleness, tampering and replay, SSE event order, and the offline sweep with an injected clock.
- **Race tests:** `DispatchRaceIT` runs parallel workers and 100 concurrent accepts of one offer, then asserts the invariants in section 5.
- **AI tests:** they never call Google. `OfflineGeminiConfig` supplies a dummy key and a model that always fails, so the rules fallback is exercised. `ScriptedChatModel` scripts tool calls and answers for the Gemini path, including ungrounded answers that grounding must reject.
- **Architecture test:** `ModularityTest` checks module boundaries and named interfaces.
- **Simulator (`simulator/`, Python asyncio + httpx):**
  - It drives the running app only through the public API and the SPEC test hooks: N riders pinging, customers ordering, signed webhooks, restaurants preparing, riders accepting (ignoring 10%), picking up and delivering.
  - It passes only with zero double assignments, zero capacity overflows and every order DELIVERED.
  - It also checks AI answers against `GET /api/orders/{id}`.

## 12. Deployment

- **Dockerfile:**
  - Two stages: `gradle:9.9.4-jdk21` builds the boot jar, and `eclipse-temurin:21-jre` runs it as a non-root `app` user on port 8080.
  - `docker-entrypoint.sh` starts the JVM with `-XX:MaxRAMPercentage` from `JAVA_MAX_RAM_PERCENTAGE` (default 75), after an optional embedded Redis.
  - `lombok.config` is copied into the build stage.
- **docker-compose.yml:** `postgres:16` and `redis:7` with health checks, plus `app`. Host ports are set by `POSTGRES_HOST_PORT`, `REDIS_HOST_PORT` and `APP_HOST_PORT`. Compose reads a local, gitignored `.env` for `GEMINI_API_KEY`.
- **Fly.io:** `fly.toml` runs one `shared-cpu-1x` machine with 1 GB in `sin`, health-checked on `/actuator/health`, stopped when idle. `EMBEDDED_REDIS=true` makes `docker-entrypoint.sh` start Redis on `127.0.0.1` inside the same container (no persistence, 96 MB cap). Postgres is Supabase through its session pooler. Fly's proxy sets `X-Forwarded-For`, and `server.forward-headers-strategy=native` makes Tomcat use it. More than one machine would need a shared Redis instead of the embedded one.
- **Supabase:** Postgres 17 in `ap-south-1`, reached through the session pooler on port 5432 with `sslmode=require` (the transaction pooler on 6543 breaks prepared statements, and the direct host is IPv6-only). The Data API is off, and V8's RLS is the backstop if it is turned on again.
- **Required configuration:**
  - The app refuses to start without `TOMATO_WEBHOOK_SECRET` and `GEMINI_API_KEY`.
  - `JWT_SECRET` must be at least 32 bytes and has a dev-only default. Set it on any real deployment.
- **Horizontal scaling:**
  - Several instances can share one Postgres and one Redis. The queue uses `SKIP LOCKED` leases, every write is a CAS, and SSE fans out over Redis pub/sub.
  - Schedulers (offline sweep, delay sweep) are idempotent, so running them on every instance is safe.
- **Operations:**
  - Health is at `/actuator/health`, the only actuator endpoint exposed.
  - OpenAPI is at `/docs` (UI) and `/docs/api` (JSON). `GET /` redirects to `/docs`, with no token needed.

## 13. Key decisions

| Decision | Why |
|---|---|
| Modular monolith, not microservices | One deploy and one transaction for order + dispatch state. Boundaries are still enforced by `ModularityTest`. |
| Postgres table as the queue | Enqueue happens atomically with the READY transition. Leases survive crashes. No extra broker. |
| JdbcClient and hand-written SQL | CAS statements and affected-row checks are explicit. No ORM dirty-checking hides the guard. |
| Capacity reserved at offer time | A rider cannot be over-offered while offers are pending. |
| Database clock for expiry | Accept and expire can never both win, whatever the app servers' clocks say. |
| Redis for locations | High-frequency pings stay off Postgres. Positions are disposable. |
| Rules fallback for AI | Support always answers, and always from database facts, even when the model fails. |
| 404 for strangers' orders | Order ids cannot be enumerated. |
| Restaurant list: haversine in SQL, no geo index | The table holds hundreds of rows, not millions, so a scan with the distance computed in Postgres is fine and pages before rows reach the app. PostGIS or a lat/lng box index comes when the count grows. |
| Fly.io, one machine, Redis embedded | Free-tier friendly: no Redis add-on and no second machine. Redis data is disposable, so losing it on a restart is fine. Scaling out means moving Redis to a shared instance first. |
| Supabase as Postgres, with RLS on | A free managed Postgres near the app. RLS with no policies closes the Data API path without touching the app, which owns the tables. |
