# Tomato Live

Backend for a food-delivery platform: orders with idempotent creation, a signed payment webhook, live rider
locations, background dispatch with 30 s offers, SSE tracking with ETA, and AI support grounded in the database.
Java 21, Spring Boot 4, Postgres 16, Redis 7, Flyway, Spring Modulith, Spring AI (Gemini).

Live at **https://tomato-live.fly.dev** (Fly.io, Singapore, with Supabase as Postgres). Opening the bare URL
redirects to the Swagger UI at `/docs`. See [Deploy on Fly.io](#deploy-on-flyio).

> The Fly machine stops when idle. The first request after a quiet spell wakes it up, which takes about
> 90 seconds; after that, responses are fast. If `/docs` seems to hang, wait a minute and reload.

## Test logins

These demo accounts exist on the live app. The password is public on purpose; they hold only demo data.

| Role | Email | Password |
|---|---|---|
| Customer | `demo-customer@example.com` | `TomatoDemo123` |
| Restaurant owner ("Demo Biryani House", Bandra, Mumbai) | `demo-restaurant@example.com` | `TomatoDemo123` |
| Rider (capacity 2) | `demo-rider@example.com` | `TomatoDemo123` |

```bash
B=https://tomato-live.fly.dev
curl -s $B/api/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"demo-customer@example.com","password":"TomatoDemo123"}'
# -> {"token":"eyJ...","role":"CUSTOMER","actor_id":"..."}; send it as  Authorization: Bearer <token>
```

In the Swagger UI, call `POST /api/auth/login`, copy the `token`, press **Authorize** and paste it.

More actors: `POST /api/eval/actors` (enabled on the live app, as SPEC.md asks) creates any number of riders,
restaurants and customers with ready tokens, and anyone can register their own with `POST /api/auth/register`.
There is no ADMIN on the live app (`ADMIN_EMAIL`/`ADMIN_PASSWORD` are not set there). [STEPS.md](STEPS.md) takes
each role from login to a delivered order.

| Document | What it covers |
|---|---|
| `README.md` | Running it, the API, configuration, tests, simulator |
| [`ARCHITECTURE.md`](ARCHITECTURE.md) | Modules, request flow, dispatch queue and CAS SQL, Redis, SSE, webhook, AI, schema, testing, deployment |
| `SPEC.md` | The brief |
| `docs/DESIGN.md` | The original design and phase plan |
| `HANDOFF.md` | Running state and the decisions taken in each phase |

## Quick start

```bash
cp .env.example .env                            # then put your Gemini key in GEMINI_API_KEY
docker compose up -d --build                    # Postgres, Redis and the app; compose reads .env
curl -s localhost:8080/actuator/health          # {"status":"UP",...}
open http://localhost:8080/                     # redirects to the Swagger UI at /docs; OpenAPI JSON at /docs/api
```

`TOMATO_WEBHOOK_SECRET` and `GEMINI_API_KEY` are required (the app will not start without them).
[`.env.example`](.env.example) lists every variable with a safe value or placeholder; `.env` itself is gitignored.
If host port 5432/6379/8080 is taken, set `POSTGRES_HOST_PORT`, `REDIS_HOST_PORT` or `APP_HOST_PORT` in `.env`.

[STEPS.md](STEPS.md) walks through every role with `curl`, from register and login to a delivered order.
The top of `/docs` walks through one whole order (actors, restaurant list, order, signed webhook, statuses, rider
pings and offers, tracking, support); the text lives in `src/main/resources/openapi/description.md`.

Run locally instead: `docker compose up -d postgres redis`, then
`set -a; source .env; set +a; ./gradlew bootRun`.

## Endpoints

Every endpoint needs `Authorization: Bearer <jwt>` unless marked open. Roles: CUSTOMER, RESTAURANT, RIDER, ADMIN
(ADMIN is not a superuser; it is listed where it is allowed). The full request/response schemas are in `/docs`.

| Endpoint | Who | Success | Errors (besides 401 `UNAUTHORIZED`, 400 `MALFORMED_REQUEST` / `VALIDATION_FAILED`) |
|---|---|---|---|
| `GET /` | open | 302 to `/docs` (Swagger UI) | |
| `POST /api/auth/register` | open; CUSTOMER, RESTAURANT (`name`, `location`), RIDER (`capacity`) | 201 token | 409 `EMAIL_TAKEN` |
| `POST /api/auth/login` | open | 200 token | 401 `INVALID_CREDENTIALS` |
| `GET /api/auth/me` | any role | 200 `{user_id, role, actor_id}` | |
| `GET /api/restaurants?lat=&lng=&radius_km=&page=&size=` | any role | 200 `{restaurants:[{id, name, location, distance_km}], page, size, total}`: with `lat`+`lng`, those within `radius_km` (default 10, max 50) nearest first; without, all by name | |
| `POST /api/orders` + header `Idempotency-Key` | CUSTOMER | 201 order (a replay is 201 with `Idempotent-Replayed: true`) | 400 `IDEMPOTENCY_KEY_REQUIRED`, 409 `IDEMPOTENCY_KEY_REUSED`, 404 `RESTAURANT_NOT_FOUND`, 403 `FORBIDDEN` |
| `GET /api/orders/{id}` | the order's customer, restaurant, assigned rider; ADMIN | 200 order | 404 `ORDER_NOT_FOUND` (also for anyone else) |
| `POST /api/orders/{id}/status` `{"status": ...}` | restaurant: ACCEPTED, READY; rider: PICKED_UP, DELIVERED; cancel (`CANCELLED`): customer in PLACED, restaurant in PLACED/ACCEPTED, ADMIN before PICKED_UP | 200 order | 409 `ILLEGAL_TRANSITION`, 409 `PAYMENT_PENDING` (accept before paid), 403 `FORBIDDEN`, 404 `ORDER_NOT_FOUND` |
| `GET /api/orders/{id}/track` (SSE) | the order's customer; ADMIN | `text/event-stream` | 404 `ORDER_NOT_FOUND` |
| `POST /api/riders/{id}/location` `{lat, lng}` | RIDER, own id | 204 | 403 `FORBIDDEN` |
| `GET /api/riders/{id}/offers` | RIDER, own id | 200 `{"offers":[{offer_id, order_id}]}` (pending, oldest first) | 403 `FORBIDDEN` |
| `POST /api/riders/{id}/offers/{offerId}/accept` | RIDER, own id | 200 `{offer_id, order_id, state:"ACCEPTED"}` | 409 `OFFER_NOT_PENDING` (late, duplicate or lost race), 404 `OFFER_NOT_FOUND`, 403 `FORBIDDEN` |
| `POST /api/payments/webhook` + header `X-Signature` | open (signed) | 200 `{event_id, outcome}` | 401 `INVALID_SIGNATURE`, 409 `DUPLICATE_EVENT` |
| `POST /api/support/ask` `{order_id, question}` | the order's customer; ADMIN | 200 `{answer, intent, facts, source}` | 404 `ORDER_NOT_FOUND` |
| `GET /api/ops/delays` | ADMIN | 200 late orders grouped by reason | 403 `FORBIDDEN` |
| `POST /api/eval/actors` | open; only with `TOMATO_EVAL_ENABLED=true` (else 404) | 200 `{riders:[{id,token,capacity}], restaurants:[{id,token}], customers:[{id,token}]}` | |

Order lifecycle: `PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED`, or `CANCELLED`. The restaurant can accept
only after the payment webhook marked the order PAID. READY enqueues dispatch; the rider is assigned when they accept.

Error format, on every endpoint, including 401/403 and framework errors (RFC 9457 ProblemDetail plus `code`):

```json
{"title":"Conflict","status":409,"detail":"Offer is no longer pending","code":"OFFER_NOT_PENDING",
 "errors":[{"field":"...","message":"..."}]}
```

`errors` lists field problems for `VALIDATION_FAILED`. A 500 is `INTERNAL_ERROR` with a generic detail.

## Live tracking (SSE)

`curl -N -H "Authorization: Bearer $CUSTOMER" localhost:8080/api/orders/$ORDER/track`

| Event | Data (snake_case JSON) |
|---|---|
| `snapshot` | `{order_id, status, rider_id, rider:{lat,lng}, eta_seconds, at}`: sent once on connect |
| `status` | `{order_id, status, previous_status, rider_id, at}`: every status change; assignment is READY to READY with `rider_id` set |
| `location` | `{order_id, rider_id, lat, lng, eta_seconds, at}`: every ping of the assigned rider |

`rider_id`, `rider` and `eta_seconds` can be null. A `:heartbeat` comment comes every 15 s. A terminal status
(DELIVERED, CANCELLED) ends the stream; the server also closes it after 30 minutes. There is no resume: on reconnect
the client gets a fresh `snapshot`. ETA = haversine distance / `AVG_SPEED_KMH` + 60 s.

## Payment webhook signature

```
X-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256(TOMATO_WEBHOOK_SECRET, "<t>." + raw request body bytes)>
body: {"id":"evt_123","type":"payment.succeeded","data":{"order_id":"<uuid>","amount":12.50}}
```

The HMAC is over the exact bytes sent (no JSON re-serialisation), compared in constant time; `t` must be within
5 minutes of the server clock. A bad or stale signature is 401 `INVALID_SIGNATURE`; the same event `id` a second
time is 409 `DUPLICATE_EVENT`. `payment.succeeded` marks the order PAID only when `amount` equals its total; other
outcomes (`AMOUNT_MISMATCH`, `UNKNOWN_ORDER`, `ALREADY_PAID`, `ORDER_CANCELLED`, `IGNORED_TYPE`) are stored and
answered 200 without changing the order.

```bash
body='{"id":"evt_1","type":"payment.succeeded","data":{"order_id":"'$ORDER'","amount":12.50}}'
t=$(date +%s); sig=$(printf '%s' "$t.$body" | openssl dgst -sha256 -hmac "$TOMATO_WEBHOOK_SECRET" -hex | sed 's/^.* //')
curl -s localhost:8080/api/payments/webhook -H 'Content-Type: application/json' -H "X-Signature: t=$t,v1=$sig" -d "$body"
```

## AI support

`POST /api/support/ask {"order_id","question"}` answers questions like "where is my order?" or "why is it late?".

- Gemini (`GEMINI_MODEL`, key `GEMINI_API_KEY`, required) answers using tool calls (`get_order_status`,
  `get_order_timeline`, `get_rider_eta`, `get_delay_reason`) bound to that one order, so every fact comes from the
  database. The answer is checked against the tools' status; a blank, ungrounded, failed or slow (45 s, `TOMATO_SUPPORT_GEMINI_TIMEOUT`) answer falls
  back to the rules. `source` is `gemini`.
- The rules fallback gives a rule-based answer from the same facts (`source` = `rules`). Tests use a dummy key
  and a model that always fails (`OfflineGeminiConfig`), so they never call Google and always get the rules.

`facts` always holds what the tools returned, so it matches `GET /api/orders/{id}`. Delay reasons
(`PAYMENT_PENDING`, `KITCHEN_DELAY`, `NO_RIDER_AVAILABLE`, `RIDER_DELAYED`, `ON_TIME`) are classified every 30 s and
on each question; ADMIN sees late orders in `GET /api/ops/delays`.

## Environment variables

| Variable | Default | Meaning |
|---|---|---|
| `TOMATO_WEBHOOK_SECRET` | none, required | Payment webhook HMAC secret (evaluation: `whsec_aiopen_r2_test`) |
| `TOMATO_EVAL_ENABLED` | `false` | Enables `POST /api/eval/actors` |
| `DB_URL` / `DB_USER` / `DB_PASSWORD` | `jdbc:postgresql://localhost:5432/tomato` / `tomato` / `tomato` | Postgres (compose points them at its own service) |
| `REDIS_URL` | `redis://localhost:6379` | Redis |
| `JWT_SECRET` | dev-only value; at least 32 bytes | HS256 signing and verification key: set it outside dev |
| `JWT_TTL` | `24h` | Token lifetime |
| `ADMIN_EMAIL` / `ADMIN_PASSWORD` | unset (no admin) | Seeds one ADMIN if the email is absent; set both or neither |
| `RIDER_OFFLINE_SECONDS` | `60` | A rider with no ping for this long is offline |
| `DISPATCH_RADIUS_KM` | `5` | Rider search radius around the restaurant |
| `OFFER_TTL_SECONDS` | `30` | Offer lifetime before it expires and goes to the next rider |
| `DISPATCH_WORKERS` | `8` | Background dispatch worker threads |
| `AVG_SPEED_KMH` | `20` | Speed used for ETA |
| `GEMINI_API_KEY` | required | Gemini key for support answers; the app does not start without it |
| `GEMINI_MODEL` | `gemini-3.5-flash-lite` | Gemini model |
| `SUPPORT_SWEEP_ENABLED` | `true` | Runs the 30 s delay classifier sweep |
| `RATE_LIMIT_ENABLED` | `true` | Token-bucket rate limiting (see [Rate limiting](#rate-limiting)) |
| `RATE_LIMIT_REDIS_TIMEOUT` | `250ms` | A slower bucket check lets the request through unchecked |
| `POSTGRES_HOST_PORT` / `REDIS_HOST_PORT` / `APP_HOST_PORT` | `5432` / `6379` / `8080` | Compose host ports only |
| `EMBEDDED_REDIS` | `false` | Image start script runs its own Redis on `127.0.0.1` and points `REDIS_URL` at it (Fly.io) |
| `EMBEDDED_REDIS_MAXMEMORY` | `96mb` | Memory cap of that embedded Redis |
| `JAVA_MAX_RAM_PERCENTAGE` | `75` | JVM heap as a share of the container's memory |

## Rate limiting

Token buckets in Redis through Bucket4j (compare-and-set, so instances never spend the same token twice):

| Who | Bucket | Key |
|---|---|---|
| Any signed-in user, every endpoint | 50 at once, refills 10 per second | user id |
| `POST /api/auth/register` | 20 per minute | client IP |
| `POST /api/auth/login` | 5 failed tries, then 1 more every 3 minutes (a correct login gives its try back) | email (checked before BCrypt) |

Never limited: `POST /api/eval/actors`, `POST /api/payments/webhook`, and `GET` on `/actuator/health`, `/docs` and
`/swagger-ui`.
Over the limit the answer is 429 `RATE_LIMITED` in the usual problem format with a `Retry-After` header (seconds);
limited responses also carry `X-RateLimit-Remaining`. Redis keys are `rate-limit:<plan>:<sha-256 of the subject>`
and expire once the bucket would be full again. If Redis fails or is slow the request is allowed; after 3 failures in a
row Redis is skipped for 10 s, so an outage adds no per-request timeout and only a warning or two per 10 s. Behind
a proxy, use `server.forward-headers-strategy=native` so the register limit keys on the real client IP. `fly.toml`
sets it. Tomcat trusts `X-Forwarded-For` only from private addresses (its default `internal-proxies`) and takes the
rightmost untrusted entry, which Fly's proxy writes, so a client cannot fake it. Behind any other proxy, set
`server.tomcat.remoteip.internal-proxies` to that proxy's addresses.

## Deploy on Fly.io

The app runs as one Fly Machine (`tomato-live`, org `azam-988`, region `sin`, Singapore: Fly closed Mumbai, `bom`,
to new machines, and Singapore is the closest open region to the Supabase database in Mumbai). `fly.toml` holds the non-secret settings:

- `EMBEDDED_REDIS=true`: `docker-entrypoint.sh` starts Redis inside the container, bound to `127.0.0.1`, with
  no persistence and a 96 MB cap. Locations, SSE fan-out and rate-limit buckets are short-lived, so a restart
  only drops riders until their next ping. docker-compose leaves the flag off and keeps its own Redis.
- `TOMATO_EVAL_ENABLED=true` for the SPEC test hook.
- `SERVER_FORWARD_HEADERS_STRATEGY=native`: Tomcat takes the client IP from Fly's `X-Forwarded-For`, trusting it
  only from private addresses, so the register limit is per real client.
- The machine stops when idle and starts on the next request. Queued dispatch jobs wait in Postgres.

Secrets go in with `fly secrets`, never in `fly.toml`:

| Secret | Value |
|---|---|
| `DB_URL` | `jdbc:postgresql://<session pooler host>:5432/postgres?sslmode=require` (the session pooler, not 6543) |
| `DB_USER` / `DB_PASSWORD` | Supabase pooler user (`postgres.<project-ref>`) and password |
| `JWT_SECRET` | random, at least 32 bytes |
| `GEMINI_API_KEY` | Gemini key |
| `TOMATO_WEBHOOK_SECRET` | `whsec_aiopen_r2_test` |
| `ADMIN_EMAIL` / `ADMIN_PASSWORD` | optional, both or neither |

```sh
fly apps create tomato-live -o azam-988
fly secrets import --stage -a tomato-live < secrets.env   # NAME=VALUE lines, keep the file out of git
fly deploy --ha=false
fly status && fly logs
```

The first start runs Flyway V1–V8 against Supabase. V8 turns on row-level security for every app table, so
Supabase's `anon` and `authenticated` roles see nothing; the app owns the tables and is unaffected. Supabase
runs Postgres 17, while the tests use `postgres:16`. The app is then at `https://tomato-live.fly.dev`;
`GET /` redirects to the Swagger UI at `/docs`.

## Tests and coverage

```bash
./gradlew test     # unit + integration tests (needs Docker: Testcontainers starts postgres:16 and redis:7)
./gradlew check    # tests + JaCoCo gate: fails below 80% line coverage
```

Reports: `build/reports/tests/test/index.html`, `build/reports/jacoco/test/html/index.html`. The only class left out
of coverage is `TomatoLiveApplication` (the `main` method). `ModularityTest` checks module boundaries;
`DispatchRaceIT` hammers dispatch with parallel workers and accepts; `NoPostgresWritesPerPingIT` proves pings never
write Postgres.

## Simulator

`simulator/` drives the running app through the public API and the SPEC.md test hooks only (`POST /api/eval/actors`,
`GET /api/riders/{id}/offers`, signed webhook): riders (capacity 2) ping every 5 s while driving to the restaurant and
then the customer; customers order with unique `Idempotency-Key`s; each order is paid by a signed webhook, accepted
and set READY by its restaurant; riders poll offers and accept, ignoring 10% so the 30 s timeouts fire; then pick up
and deliver. At the end it checks real state and exits 0 only if there were no double assignments, no capacity
overflows and every order is DELIVERED (`GET /api/orders/{id}` agrees), printing total time and p50/p95 of
order-to-assigned and order-to-delivered.

```bash
simulator/run.sh --orders 300 --riders 100       # docker compose up -d --build app, wait for health, simulate
# or against a running app (Python 3.12):
pip install -r simulator/requirements.txt
cd simulator && python simulate.py --orders 300 --riders 100
cd simulator && python simulate.py --base-url https://tomato-live.fly.dev --orders 50 --riders 20   # hosted
cd simulator && python -m pytest                 # simulator self-tests
```

Flags: `--base-url` (default `http://localhost:8080`), `--orders` (200), `--riders` (100), `--ping-interval` (5 s),
`--ignore-rate` (0.1), `--seed` (42), `--timeout` (300 s), plus `--rider-speed` (120 m/s, time-compressed),
`--rider-capacity` (2), `--restaurants` (20), `--customers` (50). The webhook secret comes from
`TOMATO_WEBHOOK_SECRET` (default `whsec_aiopen_r2_test`); the app needs `TOMATO_EVAL_ENABLED=true`. The same seed
gives the same positions, routes, ignores and pauses. Wait at least `RIDER_OFFLINE_SECONDS` (60 s) between
back-to-back runs: the previous run's riders stay online that long and would be sent offers nobody answers.

### Demo restaurants

`simulator/seed_demo.py` (standard library only) registers ten demo restaurants around Bandra and Andheri,
Mumbai, through `POST /api/auth/register`. A second run skips the ones that exist (409). Each signs in with its
email (`<slug>@demo.tomato-live.example`) and the `--password` / `DEMO_PASSWORD` given at seed time.

```bash
python3 simulator/seed_demo.py --base https://tomato-live.fly.dev
```

## Project structure

```
src/main/java/com/tomato/live/
  common/      error format, geo and money types, clock, OpenAPI config (open module)
  auth/        register/login, JWT, roles, security chain
  restaurant/  restaurant directory
  rider/       rider registry and capacity
  order/       orders, idempotency, state machine, timeline
  payment/     signed webhook
  location/    Redis pings, offline sweeper, nearby search
  dispatch/    job queue, workers, offers, accept
  tracking/    SSE hub and ETA
  support/     AI answers, delay classification, ops delays
  eval/        SPEC test hook (only with TOMATO_EVAL_ENABLED=true)
  ratelimit/   token buckets in Redis (Bucket4j), request filter, login limit API
src/main/resources/
  application.yml         every setting, with env-var overrides
  db/migration/V1..V8     Flyway schema (V8: row-level security for Supabase)
src/test/java/...         unit tests, *IT integration tests (Testcontainers), ModularityTest
simulator/                Python load/consistency simulator (run.sh, simulate.py, tomato_sim/, tests/)
Dockerfile, docker-entrypoint.sh (optional embedded Redis, then the JVM), docker-compose.yml, lombok.config
fly.toml                  Fly.io app config (secrets are set with `fly secrets`)
```

Each module is split into layer subpackages (`controller`, `service`, `repository`, `dto`, `model`, `event`,
`config`, and `security`, `listener`, `stream`, `agent`, `validation`, `util` where needed). Only types marked
`@NamedInterface("api")` may be used from another module; `ModularityTest` fails the build otherwise. Lombok
generates constructors, loggers and simple accessors.

## Architecture in brief

The full picture, with diagrams and SQL, is in [`ARCHITECTURE.md`](ARCHITECTURE.md).

- **Modular monolith**: one Spring Boot app, Spring Modulith modules with no dependency cycles. `order` never
  depends on `dispatch`: dispatch reacts to order events inside the same transaction.
- **Queue, not request**: READY inserts a `dispatch_jobs` row in the same transaction. `DISPATCH_WORKERS` virtual
  threads claim due jobs with `FOR UPDATE SKIP LOCKED` (15 s lease); offer timeouts are job rows too. Dispatch never
  runs in an HTTP request.
- **CAS everywhere**: every state change is `UPDATE ... WHERE <expected state>` with the affected rows checked.
  Capacity is reserved at offer creation with `UPDATE riders SET load = load + 1 WHERE id = ? AND load < capacity`;
  accept and expire both CAS on `state = 'PENDING'` and `expires_at` (DB clock), so exactly one wins and a late
  accept is 409. Partial unique indexes (one pending, one accepted offer per order) and `CHECK (load BETWEEN 0 AND
  capacity)` are backstops.
- **Redis for hot state**: `riders:geo`, `riders:last_seen` (offline after 60 s), `rider:{id}:active_orders`,
  `order:{id}:track`, `order:{id}:eta`; pub/sub `rider-loc` and `order:{id}` (SSE fan-out across instances). A ping
  never writes Postgres.
- **Grounded AI**: Gemini answers only through tools scoped to one order; a grounding check and a rules fallback
  mean the answer always matches the database.

## Feature status

| Item (SPEC.md) | Status | Where / how it is proven |
|---|---|---|
| M1 Auth and roles | Done | JWT (HS256) + BCrypt; CUSTOMER, RESTAURANT, RIDER, ADMIN; bean validation; one `problem+json` error format on every endpoint |
| M2 Order state machine, idempotent create | Done | CAS `UPDATE ... WHERE status = :from`; `Idempotency-Key` with a unique constraint and body hash; illegal moves are 409 |
| M3 Rider locations | Done | Redis `GEOADD` + `riders:last_seen` ZSET in one pipeline; offline after 60 s; `NoPostgresWritesPerPingIT` |
| M4 Dispatch | Done | `dispatch_jobs` queue with `FOR UPDATE SKIP LOCKED`; nearest rider in 5 km; 30 s offers; capacity CAS; `DispatchRaceIT` |
| M5 Live tracking + ETA | Done | SSE `GET /api/orders/{id}/track`, Redis pub/sub fan-out, ETA on every ping |
| M6 Payments webhook | Done | HMAC-SHA256 over `<t>.<raw body>`, constant-time compare, 5 min tolerance, unique event id; order cannot be accepted before payment |
| M7 AI support | Done | Gemini with four tools bound to one order, grounding check, rules fallback; delay classifier and `GET /api/ops/delays` |
| G1 Dispatch race tests | Done | `DispatchRaceIT`: parallel workers and accepts, zero double assignment, capacity never exceeded |
| G2 Simulator | Done | `simulator/simulate.py` (200 orders, 100 moving riders by default; see [Simulator](#simulator)) |
| Bonus: rate limiting | Done | Bucket4j token buckets in Redis (see [Rate limiting](#rate-limiting)) |
| Bonus: batching two orders on one route | Not done | Capacity 2 lets a rider carry two orders, but there is no route-aware batching |
| Bonus: surge-aware assignment | Not done | |
| Extra: restaurant list | Done | `GET /api/restaurants`, nearest first |
| Deployment | Done | Fly.io (`sin`) + Supabase Postgres; cold start about 90 s after idle |
| Tests | Done | 880 tests (unit + Testcontainers integration), JaCoCo gate at 80% line coverage |

## AI usage log

How AI was used to build this project, and how its output was checked.

**Tools**

- **Claude Code (Anthropic Claude Opus)**: the coding agent for the whole build: code, tests, SQL migrations,
  docs, the simulator, deployment config and pull requests.
- **Gemini (via Spring AI)**: part of the product, not the build. It answers `POST /api/support/ask`.

**How the work was run**

- `SPEC.md` is the brief. `AGENTS.md` / `CLAUDE.md` hold the non-negotiable rules the agent must follow (queue not
  request, CAS with row counts checked, capacity SQL, webhook signing, Redis for pings, exact test hooks, tests
  first, one phase per session).
- The work was split into phases 0 to 9 (scaffold, eval hooks, auth, orders, payments, locations, dispatch,
  tracking, AI support, simulator and docs), one phase per session. Each session ended by updating `HANDOFF.md`
  (state, decisions, versions, known issues) so the next session started from written facts, not memory.
- The agent proposed options; I made the design decisions (stack, queue in Postgres, reserving capacity at offer
  time, SSE over WebSocket, Gemini timeout, Fly region, and so on). The decisions are recorded in `HANDOFF.md`.
- Tests were written first for each phase; the build must stay green, with JaCoCo enforcing 80% line coverage.
- Every phase and every later change went through its own branch and pull request (#1 to #16), reviewed and
  merged by me.

**How AI output was checked**

- Every phase had to pass `./gradlew check` (unit + Testcontainers integration tests against real Postgres 16 and
  Redis 7), plus `ModularityTest` for module boundaries.
- Concurrency claims are tested, not assumed: `DispatchRaceIT` (no double assignment, no over-capacity),
  `NoPostgresWritesPerPingIT`, webhook forgery and replay tests, and the simulator against the running app.
- The live deployment was checked with `curl` against the SPEC endpoints after each deploy.

**Where AI needed correcting**

- Library versions were not taken from the agent's memory: each pairing with Spring Boot 4.1 was checked against
  the artifacts' POMs on Maven Central before use (see "Versions" in `HANDOFF.md`).
- The Gemini timeout was raised twice (to 20 s, then 45 s) after real answers were slower than first assumed.
- Explanations generated for interview prep were re-checked against the code; one wrongly said support did not use
  tool calls and was corrected.
