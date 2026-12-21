# HANDOFF

Running state of the Tomato Live backend. Update this before ending any session.
Full brief: `SPEC.md`. Rules: `AGENTS.md`.

## Phase status

| Phase | Scope | Status |
|---|---|---|
| Phase 0 | Scaffold: version pairing, build, Modulith, Flyway, Redis, springdoc, error format, Testcontainers | Done |
| M1 | Auth and roles (JWT), validation, one error format | Not started |
| M2 | Order state machine, idempotent order creation | Not started |
| M3 | Rider locations (Redis GEO + last-seen), 60 s offline | Not started |
| M4 | Dispatch: nearest rider, 30 s offers, safe under parallel dispatch | Not started |
| M5 | Live tracking (SSE) with ETA | Not started |
| M6 | Payments: signed webhook, idempotent, accept only after payment | Not started |
| M7 | AI support: grounded answers via tool calls, delay classification | Not started |
| G1 | Integration tests for dispatch races | Not started |
| G2 | Simulator: 200 orders, 100 moving riders | Not started |
| Bonus | Batching, surge-aware assignment, rate limiting | Not started |

## Decisions

Every choice below was confirmed with the user before coding. Full design (schema, all CAS SQL,
module layout, phases): `docs/DESIGN.md`. Worked examples for each decision: `docs/design-decisions.pdf`.

| Area | Choice | Why |
|---|---|---|
| Build tool | Gradle Kotlin DSL + wrapper; Java 21, Spring Boot 4 | Wrapper pins the Gradle version on every machine; typed build script; easy extra tasks (coverage gate). |
| Data access | `JdbcClient` + hand-written SQL + Java records; no JPA | CAS `UPDATE ... WHERE <guard>` and the affected-row check are explicit. JPA's deferred flush can silently overwrite a concurrent change. |
| Queue | Postgres `dispatch_jobs` table, `FOR UPDATE SKIP LOCKED`, 15 s lease; no Kafka/RabbitMQ/Redis Streams | Dispatch never runs in the HTTP request. The job commits in the same transaction as READY, so none is lost on a crash. Workers never block each other; a dead worker's lease expires. The 30 s offer timeout is just another job row. No extra infrastructure. |
| Module structure | Spring Modulith modular monolith, one JAR, `ApplicationModules.verify()` test | SPEC allows one deployable with clear modules; the test enforces boundaries. Dispatch listens to `OrderReady` synchronously inside the READY transaction, so `order` never depends on `dispatch`. |
| Concurrency | Compare-and-set SQL for every state change, affected rows always checked; partial unique indexes `offers_one_pending` / `offers_one_accepted`; `CHECK (load BETWEEN 0 AND capacity)` | Postgres row locks decide every race: no double assignment, no capacity overflow under parallel workers. Indexes and CHECK are backstops. |
| Rider capacity | Reserved at offer creation (`load = load + 1 WHERE load < capacity`); released on expire, cancel, deliver | A rider never holds more offers than they can accept, so no offer window is wasted. |
| Offer accept vs expire | Both CAS on `state = 'PENDING'`; accept needs `expires_at > now()`, expire needs `expires_at <= now()`, DB clock | Exactly one wins; app clock skew cannot matter; late accept gets 409 `OFFER_NOT_PENDING`. |
| Dispatch radius | Fixed 5 km, nearest first; none found, re-enqueue with 5 s backoff | Simple, predictable, testable; 5 km is a reasonable pickup distance in one city. |
| Rider locations | Redis only: `GEOADD riders:geo` + `ZADD riders:last_seen`; offline after 60 s (sweeper + filter at dispatch) | Never one Postgres row per ping; `GEOSEARCH` answers nearest-rider queries in one call. |
| Events | Only for side effects (SSE pushes, ETA), never for invariants | A lost or late event can never break correctness. |
| Payment gate | Restaurant does PLACED to ACCEPTED; CAS requires `payment_status = 'PAID'` | M6: accept only after payment, while keeping the kitchen's confirmation step. |
| Webhook security and replay | HMAC-SHA256 over `<t>.<raw body bytes>`, constant-time compare, 5 min tolerance; bad or stale signature 401; replayed event id 409 `DUPLICATE_EVENT`; secret from env `TOMATO_WEBHOOK_SECRET` | Raw bytes avoid JSON re-serialisation breaking the signature. Event id PK stops replays inside the window. The spec says replays are rejected, so a 4xx makes it explicit. |
| Webhook mismatch | Wrong amount or unknown order: store event, flag outcome, return 200, order stays unpaid | Signature was valid so the provider really sent it; 4xx would make it retry forever. Evidence kept for ops. |
| Idempotency | `idempotency_keys` PK `(customer_id, key)` + request hash; same key returns the same order; same key with a different body returns 409 `IDEMPOTENCY_KEY_REUSED` | Client retries never create duplicates, including concurrent retries; key reuse for a different order is caught. |
| Error format | RFC 9457 ProblemDetail + `code` + `errors[]` on every endpoint | Published standard, native to Spring, so framework errors and ours look the same. |
| Order request body | Lenient: `restaurant_id` required; `items[{name,quantity,price}]` or `total`; `delivery{lat,lng}` optional | The grader's exact payload is unknown; lenient shape, strict values (no negatives). |
| Auth | Register/login with BCrypt + admin seeded from env; HS256 JWT `{sub, role, actor_id}` | M1 needs four roles; real users need a way in besides eval tokens; one secret is enough for one deployable. |
| Cancellation | Role-scoped: customer only in PLACED; restaurant in PLACED or ACCEPTED; admin any state before PICKED_UP | Matches reality: no customer cancel once cooking; nobody cancels food already on the road. Releases capacity and pending offers in the same transaction. |
| ETA | Haversine distance / 20 km/h + 60 s handoff, recomputed on every ping | No map API or key; deterministic and easy to test; self-corrects every 5 s. |
| Live tracking | SSE (`snapshot`, `status`, `location` events) with Redis pub/sub fan-out per order | One-way server-to-client flow; plain HTTP works with curl and proxies; pub/sub works across instances. |
| AI support | Spring AI + Gemini with `@Tool` calls; deterministic rule-based fallback (no key or error); response includes the facts used | Tools make the DB the only source of facts, so status is never invented. Fallback keeps tests and grading working without a key. |
| Simulator | Python (asyncio + httpx) | Hundreds of concurrent riders and orders with little code. |
| Deploy | Multi-stage Dockerfile + `app` service in docker-compose | Portable image; `docker compose up` runs the whole system; platform config can be added later. |
| JSON and money | snake_case JSON everywhere; money as integer cents in the DB, decimal `total` in JSON | Matches hook field names (`offer_id`, `rider_capacity`); no floating-point money errors. |
| Bonus features | None for now (no batching, surge, rate limiting) | Mandatory items and the concurrency work carry the most weight; capacity 2 leaves room for batching later. |

## Versions (Phase 0)

Context7 was not reachable in the Phase 0 session. The pairing was checked against the artifacts' own POMs
on Maven Central and the projects' docs (via Firecrawl); the user approved going ahead on that evidence.

| Artifact | Version | Evidence |
|---|---|---|
| Spring Boot (plugin + BOM) | 4.1.4 | latest 4.1.x |
| Spring Framework / Jackson / Flyway / Testcontainers | 7.0.12 / 3.1.9 / 12.4.0 / 2.0.5 | managed by Boot 4.1.4 |
| Spring AI BOM | 2.0.4 (BOM only; Gemini starter comes in M7) | its root POM sets `spring-boot.version` 4.1.4 |
| Spring Modulith BOM | 2.1.3 | its root POM sets `spring-boot.version` 4.1.3 (same minor) |
| springdoc-openapi webmvc-ui | 3.2.0 | springdoc FAQ: Boot 4.1.x pairs with 3.1.x to 3.2.x; 3.2.1 and later are built on Boot 4.2 |
| Gradle (wrapper) / Java | 9.9.4 / 21 | |

## How to run and test

- Build and test (needs Docker for Testcontainers): `./gradlew test`
- Run everything in Docker: `docker compose up -d --build`, then the app is on `http://localhost:8080`
- Run locally: `docker compose up -d postgres redis` then `./gradlew bootRun`
- Host ports can be changed with `POSTGRES_HOST_PORT`, `REDIS_HOST_PORT`, `APP_HOST_PORT`
  (with a different Postgres port, also set `DB_URL` for `bootRun`)
- API docs: `/docs` (Swagger UI), `/docs/api` (OpenAPI JSON). Health: `/actuator/health`

### Phase 0 layout

- `com.tomato.live.common` is an OPEN Modulith module: `ApiException`, `GlobalProblemHandler`
  (RFC 9457 + `code` + `errors[{field,message}]`, snake_case field names), `ClockConfig` (UTC), `OpenApiConfig`.
- Error bodies omit `type`; per RFC 9457 that means `about:blank`. `detail` is always present
  (falls back to the status reason phrase). 500s log the exception and return a generic detail.
- Flyway `V1__users.sql`. Tests share one context through the `@IntegrationTest` annotation
  (`support/TestcontainersConfig`: postgres:16 and redis:7).

## Known issues

- On this dev machine a separate `postgres_db` container already holds host port 5432. Start compose with
  `POSTGRES_HOST_PORT=55432` (or stop that container). Tests are unaffected (Testcontainers).
- On this dev machine Java cannot reach one GitHub CDN address (185.199.109.133), so the Gradle wrapper
  download timed out. Workaround used: download the zip with curl into `~/.gradle/wrapper/dists/gradle-9.9.4-bin/<hash>/`
  and check it against the official `.sha256`. Not a project problem.
