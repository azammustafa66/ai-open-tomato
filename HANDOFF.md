# HANDOFF

Running state of the Tomato Live backend. Update this before ending any session.
Full brief: `SPEC.md`. Rules: `AGENTS.md`.

## Phase status

| Phase | Scope | Status |
|---|---|---|
| Phase 0 | Scaffold: version pairing, build, Modulith, Flyway, Redis, springdoc, error format, Testcontainers | In progress |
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

## How to run and test

To be filled in as Phase 0 produces them.

- Infrastructure: `docker compose up -d postgres redis`
- Build and test: _TBD_
- Run the app: _TBD_
- API docs: `/docs` (once scaffolded)

## Known issues

None yet.
