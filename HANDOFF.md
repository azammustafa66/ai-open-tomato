# HANDOFF

Running state of the Tomato Live backend. Update this before ending any session.
Full brief: `SPEC.md`. Rules: `AGENTS.md`.

## Phase status

| Phase | Scope | Status |
|---|---|---|
| Phase 0 | Scaffold: version pairing, build, Modulith, Flyway, Redis, springdoc, error format, Testcontainers | Done |
| Phase 1 | Eval hooks: riders/restaurants tables, JwtService (issue), `POST /api/eval/actors` behind `TOMATO_EVAL_ENABLED`, riders seeded into Redis | Done |
| Phase 2 | Auth: JWT resource server, roles, register/login, admin seeder, 401/403 as ProblemDetail | Done |
| Phase 3 | Orders + idempotency: V4 migration, `OrderStateMachine` + CAS, `POST /api/orders` (Idempotency-Key), status changes and cancel, `GET /api/orders/{id}` | Done |
| Phase 4 | Payments webhook: V5 `payment_events`, `WebhookSignatureVerifier`, `POST /api/payments/webhook`, `OrderPayments.markPaid` CAS | Done |
| Phase 5 | Rider locations: `POST /api/riders/{id}/location`, `OfflineSweeper`, `NearbyRiders`, `RiderLocationUpdated` + `PUBLISH rider-loc` | Done |
| Phase 6 | Dispatch: V6 `offers` + `dispatch_jobs`, `DispatchWorker` (SKIP LOCKED), offers with 30 s TTL, accept, capacity release | Done |
| Phase 7 | Tracking: `GET /api/orders/{id}/track` (SSE), snapshot/status/location events, ETA, Redis pub/sub fan-out per order | Done |
| Phase 8 | AI support: `POST /api/support/ask` (Gemini tools + rules fallback), `DelayClassifier`, V7 `delay_reason`, `GET /api/ops/delays` | Done |
| Phase 9 | JaCoCo 80% line gate in `check`, `simulator/` (asyncio + httpx, pytest self-tests, `run.sh`), README | Done |
| M1 | Auth and roles (JWT), validation, one error format | Auth and roles done (Phase 2); validation grows per endpoint |
| M2 | Order state machine, idempotent order creation | Done (Phase 3) |
| M3 | Rider locations (Redis GEO + last-seen), 60 s offline | Done (Phase 5) |
| M4 | Dispatch: nearest rider, 30 s offers, safe under parallel dispatch | Done (Phase 6) |
| M5 | Live tracking (SSE) with ETA | Done (Phase 7) |
| M6 | Payments: signed webhook, idempotent, accept only after payment | Done (Phase 4) |
| M7 | AI support: grounded answers via tool calls, delay classification | Done (Phase 8) |
| G1 | Integration tests for dispatch races | Done (Phase 6: `DispatchRaceIT`) |
| G2 | Simulator: 200 orders, 100 moving riders | Done (Phase 9: 300 orders / 100 riders PASS in 114 s) |
| Bonus | Rate limiting | Done (after Phase 9: Bucket4j token buckets in Redis, see below) |
| Bonus | Batching, surge-aware assignment | Not started |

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
| Supabase exposure | V8 turns on RLS (no policies, not FORCEd) for every app table; Data API switched off in the Supabase dashboard; `RowLevelSecurityIT` fails on any `public` table without RLS | Hosted Postgres is Supabase, whose Data API serves `public` to `anon`/`authenticated`. With RLS and no policies those roles see nothing; the app is the table owner, so it is unaffected. `flyway_schema_history` is exempt: Flyway locks it while migrating, so a migration cannot alter it. |
| Simulator | Python (asyncio + httpx) | Hundreds of concurrent riders and orders with little code. |
| Deploy | Multi-stage Dockerfile + `app` service in docker-compose | Portable image; `docker compose up` runs the whole system; platform config can be added later. |
| JSON and money | snake_case JSON everywhere; money as integer cents in the DB, decimal `total` in JSON | Matches hook field names (`offer_id`, `rider_capacity`); no floating-point money errors. |
| JWT library | Nimbus via `spring-security-oauth2-jose` (version from the Boot BOM) | Phase 2's resource server verifies with the same library. The jar alone does not turn on Boot 4 security auto-config, so endpoints stay open until Phase 2. |
| Token lifetime and secret | 24 h (`JWT_TTL`); dev-only default `JWT_SECRET` in `application.yml`; startup fails if the secret is < 32 bytes | Long enough for a grader or simulator run; RFC 7518 needs a 256-bit HS256 key. |
| Eval actor placement | Riders uniform within 2 km of `near` (GEOADD + last_seen = now); restaurants within 500 m | Every rider is inside the 5 km dispatch radius of every restaurant. |
| Eval hook contract | 200 OK; counts 0 to 1000, missing = 0; `rider_capacity` 1 to 10, default 2; `near` required and range-checked; 400 `VALIDATION_FAILED` otherwise; 404 when the flag is off | 200 is the safest reading of SPEC's "returns". Response has exactly the SPEC keys. |
| Bonus features | None for now (no batching, surge, rate limiting) | Mandatory items and the concurrency work carry the most weight; capacity 2 leaves room for batching later. |

## Versions (Phase 0)

Context7 was not reachable in the Phase 0 session. The pairing was checked against the artifacts' own POMs
on Maven Central and the projects' docs (via Firecrawl); the user approved going ahead on that evidence.

| Artifact | Version | Evidence |
|---|---|---|
| Spring Boot (plugin + BOM) | 4.1.4 | latest 4.1.x |
| Spring Framework / Jackson / Flyway / Testcontainers | 7.0.12 / 3.1.9 / 12.4.0 / 2.0.5 | managed by Boot 4.1.4 |
| Spring AI BOM + `spring-ai-starter-model-google-genai` | 2.0.4 (google-genai 1.65.0) | its root POM sets `spring-boot.version` 4.1.4; whole suite green on Boot 4.1.4 |
| Spring Modulith BOM | 2.1.3 | its root POM sets `spring-boot.version` 4.1.3 (same minor) |
| springdoc-openapi webmvc-ui | 3.2.0 | springdoc FAQ: Boot 4.1.x pairs with 3.1.x to 3.2.x; 3.2.1 and later are built on Boot 4.2 |
| Gradle (wrapper) / Java | 9.9.4 / 21 | |

## How to run and test

- Build and test (needs Docker for Testcontainers): `./gradlew test`
- Run everything in Docker: `docker compose up -d --build`, then the app is on `http://localhost:8080`
- Coverage gate: `./gradlew check` (fails below 80% line coverage). Simulator: `simulator/run.sh --orders 300 --riders 100`.
  User-facing docs: `README.md`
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

### Phase 1 layout

- `auth`: `Role`, `JwtProperties` (`tomato.jwt.secret` / `ttl`), `JwtService.issue(userId, role, actorId)` (claims
  `sub` = users.id, `role`, `actor_id`, `iat`, `exp`), `UserAccounts.createTokenOnly(role)`.
- `rider`: `RiderRegistry.register(userId, capacity)`; table `riders` (V3) with `CHECK (load BETWEEN 0 AND capacity)`.
- `restaurant`: `RestaurantDirectory.register(userId, name, point)`; table `restaurants` (V2).
- `location`: `RiderLocationStore.recordAll(positions, at)` pipelines `GEOADD riders:geo` + `ZADD riders:last_seen`
  (score = epoch ms). Phase 5 adds the ping endpoint and offline sweeper on the same keys.
- `common.GeoPoint`: validated lat/lng, haversine `distanceMeters`, `destination(bearing, meters)`.
- `eval`: `EvalActorsController` + `EvalActorsService`, both `@ConditionalOnProperty(tomato.eval.enabled=true)`.
  Actor ids: rider id, restaurant id, and for customers the user id (no customers table).
- `@IntegrationTest` turns the eval flag on (later phases create actors through it); `EvalActorsDisabledIT`
  runs its own context with the flag off.
- Env: `TOMATO_EVAL_ENABLED` (default false, passed through in docker-compose), `JWT_SECRET`, `JWT_TTL`.
  Seeded riders go stale after 60 s unless they ping (Phase 5).

## Next

All phases in `docs/DESIGN.md` are done, and the rate-limiting bonus. Next: the other bonus items (batching,
surge-aware assignment) if time allows, each confirmed with the user first; finishing the Fly.io launch (see
"Deploy: Fly.io" below); and the open review items listed under Phases 7 and 8.

## Known issues

- On this dev machine a separate `postgres_db` container already holds host port 5432. Start compose with
  `POSTGRES_HOST_PORT=55432` (or stop that container). Tests are unaffected (Testcontainers).
- On this dev machine Java cannot reach one GitHub CDN address (185.199.109.133), so the Gradle wrapper
  download timed out. Workaround used: download the zip with curl into `~/.gradle/wrapper/dists/gradle-9.9.4-bin/<hash>/`
  and check it against the official `.sha256`. Not a project problem.

## Phase 2 (Auth)

Decisions (each confirmed with the user):

| Area | Choice |
|---|---|
| Who can register | CUSTOMER, RESTAURANT (needs `name`, `location`), RIDER (`capacity` 1-10, default 2). ADMIN only via the seeder. |
| Default policy | Deny by default. Open: POST `/api/eval/actors`, `/api/auth/register`, `/api/auth/login`; GET `/docs`, `/docs/**`, `/swagger-ui/**`, `/actuator/health/**`; `/error`. |
| Responses | `{token, token_type: "Bearer", expires_in, user_id, role, actor_id}`: 201 register, 200 login. `GET /api/auth/me` returns `{user_id, role, actor_id}`. |
| Error codes | `UNAUTHORIZED` 401 (with `WWW-Authenticate: Bearer`), `FORBIDDEN` 403, `INVALID_CREDENTIALS` 401 (same answer for unknown email and wrong password, dummy BCrypt check), `EMAIL_TAKEN` 409, plus the existing `VALIDATION_FAILED` / `MALFORMED_REQUEST`. |
| Admin | Created from `ADMIN_EMAIL`/`ADMIN_PASSWORD` only if that email is absent; never reset. Both unset: skipped (INFO log). One set or invalid: startup fails. |
| Role checks | `@PreAuthorize("hasRole('X')")` per endpoint, no role hierarchy (ADMIN is not a superuser by default). |
| Passwords | 12+ characters, at most 72 UTF-8 bytes (BCrypt limit), at least one letter and one digit. Emails are trimmed and lower-cased. |
| Clock skew | Spring default 60 s. |

Layout (`auth` module):
- `SecurityConfig`: stateless filter chain, `NimbusJwtDecoder` HS256 on `JwtProperties.signingKey()` (the same key
  `JwtService` signs with), timestamp validator on the app `Clock` plus `ActorClaims.VALIDATOR` (bad `sub`/`role`/
  `actor_id`/missing `exp` is a 401, never a 500), BCrypt `PasswordEncoder`, `@EnableMethodSecurity`.
- `CurrentActor(userId, role, actorId)`: public; inject with `@AuthenticationPrincipal CurrentActor` or call
  `CurrentActor.current()`. Principal of `ActorAuthenticationToken` (authority `ROLE_<role>`).
- `SecurityProblemHandler` renders 401/403 through the MVC `handlerExceptionResolver`, so they use the global
  ProblemDetail format. `SecurityExceptionPassThrough` rethrows `@PreAuthorize` denials out of the catch-all 500.
- `AuthService`: hash outside the transaction; user row plus rider/restaurant row in one `TransactionTemplate`;
  `INSERT ... ON CONFLICT (email) DO NOTHING` decides `EMAIL_TAKEN`.
- `AdminSeeder` (ApplicationRunner), `AdminProperties`, `PasswordPolicy` + `@StrongPassword`, `EmailAddresses`.
- Lookups added: `RiderRegistry.findIdByUserId`, `RestaurantDirectory.findIdByUserId`. `common.LatLng` is the
  shared request lat/lng (eval uses it too).
- OpenAPI: global `bearerAuth` scheme; register, login and eval are marked as needing no token.
- Tests: `BearerTokenIT`, `AccessMatrixIT` (with test-only `RoleProbeController` under `/test/roles`), `AuthIT`,
  `PasswordPolicyTest`, `AdminSeederTest`; `support.TestTokens` hand-builds tokens. 161 tests green.
- Env: `ADMIN_EMAIL`, `ADMIN_PASSWORD` (passed through in docker-compose). `JWT_SECRET` verifies as well as signs.

## Phase 3 (Orders + idempotency)

Decisions (each confirmed with the user):

| Area | Choice |
|---|---|
| Endpoints | `POST /api/orders` (CUSTOMER, 201), `POST /api/orders/{id}/status` with `{"status": ...}` for every move including cancel (`CANCELLED`), 200 with the order; `GET /api/orders/{id}` |
| Order JSON | `id, status, payment_status, total, customer_id, restaurant_id, rider_id (null until assigned), items[{name, quantity, price}], delivery{lat,lng} or null, created_at, updated_at` |
| Body rules | `restaurant_id` required; `items`, `total` or both (both: total must equal the sum, else 400 on `total`); price and total > 0, at most 2 decimals; quantity 1-100; 1-50 items; name 1-120 chars; total at most 100000.00 |
| Idempotency-Key | Required: missing or blank 400 `IDEMPOTENCY_KEY_REQUIRED`; over 255 chars or not printable ASCII 400 `VALIDATION_FAILED` on field `Idempotency-Key`. Scoped per customer. Never expires. |
| Replay | Same key + equivalent body: 201, same body (current state of the order), header `Idempotent-Replayed: true`. Same key + different body: 409 `IDEMPOTENCY_KEY_REUSED`. |
| Request hash | SHA-256 of the canonical parsed order (restaurant, items in order with cents, total cents, delivery), so formatting, `4.5` vs `4.50` and an omitted vs matching total do not count as a different body |
| Check order | auth (401/403), key (400), body (400 `MALFORMED_REQUEST` / `VALIDATION_FAILED`), key lookup (replay / 409), restaurant (404 `RESTAURANT_NOT_FOUND`). An invalid body never touches the key table; an unknown restaurant frees the key (rollback). |
| Visibility | Customer, restaurant and assigned rider of the order, and ADMIN. Anyone else gets 404 `ORDER_NOT_FOUND` (overrides DESIGN's 403 "not owner") so ids cannot be probed. |
| Transitions | Illegal move, cancel outside the caller's window, or a lost race: 409 `ILLEGAL_TRANSITION`. Legal edge by the wrong role (e.g. a rider cancelling): 403 `FORBIDDEN`. Unpaid accept: 409 `PAYMENT_PENDING` (tests set PAID by SQL until Phase 4). |
| Cancel windows | Customer: PLACED. Restaurant: PLACED, ACCEPTED. Admin: PLACED, ACCEPTED, READY. Rider: never. |

Layout (`order` module):
- `OrderStateMachine.plan(role, from, to)` returns a `Transition(from, to, party, requiresPayment)`; pure, no DB.
- `OrderRepository.compareAndSet`: `UPDATE orders SET status=:to, updated_at=now(), version=version+1 [, ready_at=now()]
  WHERE id=:id AND status=:from [AND payment_status='PAID'] [AND <customer|restaurant|rider>_id=:actor]`, affected rows
  checked. On 0 rows `OrderService` re-reads and re-plans, so a lost race is always 409.
- Create, in one transaction: `INSERT INTO idempotency_keys ... ON CONFLICT DO NOTHING` (PK `(customer_id, key)`),
  then restaurant check, order, items, `CREATED` event. A loser of the key race waits on the PK, then reads the
  committed row and compares hashes, so 20 parallel same-key POSTs create one order.
- `OrderController` reads the create body as bytes and parses/validates it after `@PreAuthorize` and the key check
  (that is what fixes the check order). `ApiException` gained `errors()` + `validationFailed(...)` / `malformedRequest()`.
- Events: `OrderStatusChanged(orderId, from, to, at)` on every move, `OrderReady(orderId, restaurantId, readyAt)` on READY;
  both public, published inside the transaction. `order_events` rows: `CREATED` and `STATUS_CHANGED` with actor role/id.
- V4: `orders` (status/payment CHECKs, `total_cents`, delivery both-or-neither, `version`, `ready_at`, `assigned_at`,
  `delay_reason`, index on status, partial index on rider for READY/PICKED_UP), `order_items` (PK `(order_id, position)`;
  `position` keeps item order), `idempotency_keys` (deferred FK to orders), `order_events`.
- `RestaurantDirectory.exists(id)` added.
- Tests: `OrderStateMachineTest` (every role x from x to), `IdempotencyKeyTest`, `NewOrderTest` (hash), `OrderCreateIT`,
  `OrderTransitionIT` (lifecycle, every illegal pair, cancel matrix, parallel accept, cancel-vs-accept race),
  `OrderReadIT`; `OrderWorld` test helper. 432 tests green.

## Phase 4 (Payments webhook)

Decisions (each confirmed with the user):

| Area | Choice |
|---|---|
| Body | SPEC shape `{"id", "type", "data": {"order_id", "amount"}}`. `amount` is decimal currency units (`12.50`), > 0, at most 2 decimals (trailing zeros ignored, so `10.000` = `10.00`), at most 15 integer digits; compared in cents with `orders.total_cents`. |
| Signature | `X-Signature: t=<unix s>,v1=<hex>`, Stripe-style parsing: parts split on `,` and trimmed, exactly one `t` (1-18 digits), one or more `v1` (64 hex, any case; any may match), unknown keys ignored. `|now - t| <= 300` s on the app `Clock`, checked before the HMAC. HMAC-SHA256(secret, `<t>.` + raw body bytes), `MessageDigest.isEqual`. Every failure: 401 `INVALID_SIGNATURE` with a per-case `detail`. |
| Check order | signature (401), then body (400 `MALFORMED_REQUEST` / `VALIDATION_FAILED`), then replay (409 `DUPLICATE_EVENT`). Nothing is stored on a 401 or 400. |
| Outcomes (200 `{event_id, outcome}`) | `APPLIED`, `AMOUNT_MISMATCH`, `UNKNOWN_ORDER` (also a non-UUID `order_id`), `ALREADY_PAID` (a second, distinct event for a paid order), `ORDER_CANCELLED`, `IGNORED_TYPE` (any type other than `payment.succeeded`; its `data` is optional and invalid fields are stored as null). Only `APPLIED` changes the order. |
| Storage | `payment_events.event_id` text PK; `order_id` text (raw value, no FK); `amount_cents`, `outcome`, `received_at`. |
| Order event | `order_events` row type `PAYMENT`, actor role `SYSTEM`, `actor_id` NULL (V5 drops NOT NULL), data `{event_id, amount_cents}`. |
| Secret | `tomato.webhook.secret` = env `TOMATO_WEBHOOK_SECRET`, no default; missing or blank fails startup. Tests use `whsec_aiopen_r2_test`. |

Layout:
- `payment` module: `WebhookSignatureVerifier` (pure, injected `Clock`), `WebhookProperties` + `PaymentConfig`,
  `WebhookEventReader` (bytes to `PaymentEvent`, validation), `PaymentService.process` (one transaction:
  `INSERT INTO payment_events ... ON CONFLICT (event_id) DO NOTHING`, 0 rows is 409; then outcome; then
  `UPDATE payment_events SET outcome`), `PaymentEventRepository`, `PaymentWebhookController` (open in `SecurityConfig`).
- `order` module API: `OrderPayments.markPaid(orderId, amountCents, eventId)` returns `MarkPaidResult`. CAS:
  `UPDATE orders SET payment_status='PAID', updated_at=now(), version=version+1 WHERE id=:id AND payment_status='PENDING'
  AND status <> 'CANCELLED' AND total_cents=:amount`, affected rows checked; on 0 rows it re-reads to name the reason.
  Payment never writes `orders` directly. `Money` moved to `common` (shared by both modules).
- Concurrency: 20 parallel deliveries of one event serialize on the PK (1 x 200, 19 x 409); 20 distinct events for one
  order give 1 `APPLIED`, 19 `ALREADY_PAID` (the CAS decides).
- Tests: `WebhookSignatureVerifierTest`, `WebhookPropertiesTest`, `PaymentWebhookIT` (signature, apply + accept gate,
  replay, races, flagged outcomes, validation); `support.WebhookSigner`. 514 tests green.
- Env: `TOMATO_WEBHOOK_SECRET` (passed through in docker-compose; required by the app).

## Phase 5 (Rider locations)

Decisions (each confirmed with the user):

| Area | Choice |
|---|---|
| Endpoint | `POST /api/riders/{id}/location`, body `{"lat","lng"}` (`common.LatLng`: both required, lat -90..90, lng -180..180; unknown fields ignored). 204 No Content. |
| Who | RIDER only (`@PreAuthorize("hasRole('RIDER')")`); token `actor_id` must equal `{id}`, else 403 `FORBIDDEN` with no DB lookup. ADMIN/CUSTOMER/RESTAURANT 403, no token 401. |
| Check order | 401, then 403 role, then 403 not your id, then 400 `MALFORMED_REQUEST` / `VALIDATION_FAILED`. Body read as bytes through `common.JsonBodyReader` (extracted from OrderController, which now uses it too). |
| Ping write | GEOADD `riders:geo` + ZADD `riders:last_seen` (epoch ms from the injected `Clock`) + PUBLISH `rider-loc`, one pipeline. No Postgres access. Every ping is accepted (no throttle). |
| Events | Spring `RiderLocationUpdated(riderId, GeoPoint point, Instant at)` after the write; `rider-loc` message is snake_case JSON `{"rider_id","lat","lng","at"}` with `at` in epoch ms. No SSE yet (Phase 7). |
| Offline rule | `OfflinePolicy`: offline when `last_seen <= now - RIDER_OFFLINE_SECONDS` (exactly 60 s is offline). The sweeper removes those; NearbyRiders keeps only `last_seen > now - window`, so a stale rider is excluded even before a sweep. |
| Sweeper | `@Scheduled(fixedDelay = 5 s)`: ZRANGEBYSCORE `-inf .. cutoff`, then ZREM from both keys (pipelined). Two steps, race accepted: a rider swept while pinging is back with the next ping. Errors are logged, the next run retries. |
| NearbyRiders | `within(GeoPoint center, double radiusMeters, int count)` returns `List<NearbyRider(riderId, distanceMeters)>`, nearest first. GEOSEARCH FROMLONLAT BYRADIUS ASC COUNT WITHDIST, then ZMSCORE. If stale riders fill the COUNT, it retries with COUNT doubled until `count` online riders or the radius is exhausted. Bad args: `IllegalArgumentException`. |
| Back online | A swept rider's next ping re-adds both keys; online at once. |
| Config | `tomato.location.offline-seconds` = env `RIDER_OFFLINE_SECONDS` (default 60, must be > 0, else startup fails). Sweep interval fixed at 5 s; radius and count are method parameters. |

Decided without asking (flag it if you disagree): Redis GEO cannot index latitudes beyond +/-85.05112878, so a
ping there is 400 `VALIDATION_FAILED` on `lat` rather than a 500. The eval hook's 2 km placement is unaffected.

Layout:
- `location` module: `RiderLocationController`, `RiderLocationService`, `RiderLocationStore` (all Redis access),
  `NearbyRiders` + `NearbyRider` (public, for dispatch), `OfflineSweeper`, `OfflinePolicy`, `LocationProperties` +
  `LocationConfig` (also `@EnableScheduling`), `RiderLocationUpdated` (public, for tracking). Depends only on
  `common` and `auth`; dispatch and tracking will depend on it, never the reverse (`ModularityTest` green).
- Tests: `OfflinePolicyTest`, `LocationPropertiesTest`, `RiderLocationPingIT` (auth, validation, storage, event,
  pub/sub, back online), `NoPostgresWritesPerPingIT` (row counts of every table + `riders` rows unchanged after
  50 pings), `NearbyRidersIT`, `OfflineSweeperIT`, `EvalRidersNearbyIT`. Clock control: these build
  `NearbyRiders` / `OfflineSweeper` with `Clock.fixed` at year 2100 and a random centre per test, so the real
  scheduled sweeper and other tests never touch their riders. 581 tests green.
- Env: `RIDER_OFFLINE_SECONDS` (passed through in docker-compose).

## Phase 6 (Dispatch)

Decisions (each confirmed with the user, on top of DESIGN.md's dispatch concurrency design):

| Area | Choice |
|---|---|
| Lock order | Every offer flow locks the order row first, then offer, then rider, then job rows. Accept: `SELECT ... FROM orders JOIN offers ... FOR UPDATE OF o` (no row: 404). Offer creation: `INSERT ... SELECT ... FROM orders ... FOR SHARE OF o`. Timeout: `SELECT ... FOR UPDATE` on the order. Cancel/deliver: the order `UPDATE` itself, then the listener. |
| Module direction | `dispatch` listens to `OrderReady` and `OrderStatusChanged` synchronously inside the order's transaction; `order` never calls `dispatch`. `order.OrderAssignment` (assign CAS + `dispatchableRestaurant`), `rider.RiderCapacity` (reserve/release CAS) and `RestaurantDirectory.location` are the APIs dispatch uses. |
| Offers list | `GET /api/riders/{id}/offers` is exactly `{"offers":[{"offer_id","order_id"}]}`; only PENDING offers with `expires_at > now()`, oldest first. Accept 200 body `{"offer_id","order_id","state":"ACCEPTED"}`. |
| Workers | `DISPATCH_WORKERS` (default 8) virtual threads; `@IntegrationTest` sets `tomato.dispatch.workers=0` and tests call `DispatchWorker.runOnce()` themselves. |

Decided without asking (flag it if you disagree): `offers.decided_at` is set exactly when the state leaves PENDING
(CHECK); a rider who already had an offer for an order (in any state) is not offered it again; the OFFER_TIMEOUT job
runs at the offer's `expires_at` and, if run early, is put back to that time; an accept on a pending offer whose
order no longer wants a rider cancels the offer, frees the slot and returns 409.

Layout (`dispatch` module):
- V6: `offers` (states PENDING/ACCEPTED/EXPIRED/CANCELLED, `expires_at`/`decided_at` from the DB clock; partial
  unique `offers_one_pending`, `offers_one_accepted`; `offers_pending_by_rider`; `(order_id, rider_id)` index) and
  `dispatch_jobs` (kind DISPATCH/OFFER_TIMEOUT, `run_at`, `locked_until`, `attempts`; unique DISPATCH per order,
  unique OFFER_TIMEOUT per offer, index on `run_at`).
- `OrderLifecycleListener`: READY enqueues DISPATCH (`ON CONFLICT DO NOTHING`); DELIVERED releases the accepted
  rider's slot; CANCELLED sets PENDING/ACCEPTED offers to CANCELLED, releases each slot, deletes the order's jobs.
- `DispatchWorker` (SmartLifecycle): poll every 200 ms, claim 10 due jobs with `FOR UPDATE SKIP LOCKED` and a 15 s
  lease; a failing job is logged and left to its lease. `runOnce()` returns the number claimed.
- `Dispatcher` (DISPATCH): drop the job if the order is not READY-unassigned; candidates =
  `NearbyRiders.within(restaurant, DISPATCH_RADIUS_KM, 20)` filtered in SQL to spare capacity and no earlier offer;
  per candidate, nearest first, one transaction: insert offer (guarded), `load + 1 WHERE load < capacity` (0 rows:
  roll back, next rider), insert OFFER_TIMEOUT, delete DISPATCH. Nobody: `run_at = now() + 5 s`.
- `OfferTimeouts` (OFFER_TIMEOUT): lock order, CAS PENDING to EXPIRED with `expires_at <= now()`, release, re-enqueue
  DISPATCH (next-nearest rider). Already decided: no-op, job deleted.
- `OfferService.accept`: lock order (404 `OFFER_NOT_FOUND`), CAS PENDING to ACCEPTED with `expires_at > now()`
  (else 409 `OFFER_NOT_PENDING`), `OrderAssignment.assign` CAS (READY, `rider_id IS NULL`) + `RIDER_ASSIGNED`
  order event, delete the timeout job. `OfferController`: RIDER only, own id only (403 `FORBIDDEN`).
- `DispatchProperties`: `tomato.dispatch.radius-km` (`DISPATCH_RADIUS_KM`, 5), `offer-ttl-seconds`
  (`OFFER_TTL_SECONDS`, 30), `workers` (`DISPATCH_WORKERS`, 8); invalid values fail startup. All passed through in
  docker-compose.
- Tests: `DispatchPropertiesTest`, `DispatchFlowIT` (enqueue, nearest, list shape and 401/403, accept, duplicate and
  late accept 409, expiry re-offers next-nearest, offline/full riders skipped, no rider in range rescheduled then
  dispatched after a ping, capacity released on DELIVERED and cancel), `DispatchRaceIT` (50 READY orders x 20
  riders x 8 parallel workers with invariants checked from the DB each round; 100 concurrent accepts give one 200;
  accept vs cancel and accept vs timeout races, 10 repeats each). `DispatchWorld` fixture. 633 tests green.
- Smoke-checked on `docker compose up`: V6 migrates, 8 workers start, eval actors to READY order to offer to accept
  works through the real background workers.

## Phase 7 (Tracking, SSE)

Decisions (each confirmed with the user, on top of DESIGN.md "Tracking (SSE)"):

| Area | Choice |
|---|---|
| Access | Order's customer or ADMIN. Anyone else (other customer, restaurant, riders, assigned rider too) gets the same 404 `ORDER_NOT_FOUND` as a missing order; no token 401 `UNAUTHORIZED`. Errors before the stream are the usual ProblemDetail. |
| Events (snake_case) | `snapshot {order_id, status, rider_id, rider:{lat,lng}, eta_seconds, at}` on connect; `status {order_id, status, previous_status, rider_id, at}`; `location {order_id, rider_id, lat, lng, eta_seconds, at}`. Nullable: `rider_id`, `rider`, `eta_seconds`. Assignment is a `status` READY to READY with `rider_id` set. |
| Assignment hook | New public `order.RiderAssigned(orderId, riderId, at)`, published by `OrderAssignment.assign` in its transaction. |
| ETA | Before pickup rider to restaurant + restaurant to customer; after pickup rider to customer; haversine / `AVG_SPEED_KMH` (default 20) + 60 s, rounded up. No rider yet: 600 s + restaurant to customer + 60 s. Pickup order (no delivery point), assigned rider with no GEOPOS, DELIVERED/CANCELLED: `null`. |
| Snapshot position | Redis GEOPOS on `riders:geo` (`RiderLocationStore.positionOf`). |
| Resume | None (no event ids); a reconnect gets a fresh snapshot. |
| Heartbeat / timeout | SSE comment `:heartbeat` every 15 s (`tomato.tracking.heartbeat-interval`); emitter timeout 30 min (`tomato.tracking.emitter-timeout`). |
| Fan-out | Per-order SUBSCRIBE `order:{id}` on the first local stream, UNSUBSCRIBE after the last. Every push goes through PUBLISH; an instance writes only to its own emitters. |
| ETA source | Computed on the ping instance from the Redis hash `order:{id}:track`; the ping path never touches Postgres. |
| Slow client | Each stream has a bounded queue (32) drained by its own virtual thread; a full queue closes that stream. Producers (ping thread, pub/sub thread, after-commit listeners) only `offer`, never block. |
| Order reads | New public `order.OrderTracking.find(id)` returning `TrackedOrder`; tracking depends on order, location, common, auth only and nothing depends on tracking. |

Layout (`tracking` module):
- Redis: `rider:{riderId}:active_orders` SET (SADD on `RiderAssigned`, SREM on DELIVERED/CANCELLED);
  `order:{orderId}:track` HASH (`rider_id, status, restaurant_lat/lng`, optional `delivery_lat/lng`; rewritten on
  assign and PICKED_UP, deleted on DELIVERED/CANCELLED); channel `order:{orderId}` with envelope
  `{"event": "status"|"location", "data": {...}}`. Another instance publishing that envelope is delivered as-is.
- `OrderTrackingListener` (`@TransactionalEventListener` AFTER_COMMIT, so a rollback pushes nothing): `RiderAssigned`
  and `OrderStatusChanged` update the Redis keys and publish `status`. Errors are logged, never thrown.
- `LocationTrackingListener` (`RiderLocationUpdated`, ping thread): one SMEMBERS; empty means it returns (idle rider:
  one Redis round trip, nothing published); otherwise pipelined HGETALL, ETA, pipelined PUBLISH.
- `TrackingHub`: local subscribers per order + the Redis subscription per order; heartbeat task; parses envelopes
  and ends streams on a terminal `status`. `Subscriber`: emitter + queue + drain thread; cleanup on completion,
  timeout, error, client disconnect.
- `TrackingConfig` owns the app's single `redisMessageListenerContainer` (replaces Boot's, same name, same
  `spring.data.redis.listener.*` settings): inline dispatch (keeps order per channel) and a permanent no-op
  listener on `tracking:idle` so the container is always listening and `addMessageListener` waits for the SUBSCRIBE.
- `TrackingProperties`: `tomato.tracking.avg-speed-kmh` (`AVG_SPEED_KMH`, 20, passed in docker-compose),
  `heartbeat-interval` (15s), `emitter-timeout` (30m); invalid values fail startup.
- Tests: `EtaCalculatorTest`, `TrackingPropertiesTest`, `SubscriberTest`; real HTTP (`RANDOM_PORT`, JDK HttpClient)
  `TrackingStreamIT` (snapshot, assign, pickup, two pings with changing ETA, DELIVERED ends the stream; cancel
  ends it; finished order gets snapshot then end; rollback pushes nothing; raw PUBLISH from "another instance" is
  received; two subscribers), `TrackingAccessIT` (access matrix), `ActiveOrdersIT` (SET/HASH on assign, pickup,
  deliver, cancel; idle rider ping publishes nothing), `TrackingHeartbeatIT` (heartbeat on an idle stream;
  subscription released when the client leaves or the stream ends), `TrackingHubTest` (failed SUBSCRIBE is undone
  and retried). 690 tests green.
- Review fixes: a failed SUBSCRIBE unregisters the stream and is retried by the next one; a finished order's
  snapshot never shows its former rider's position; SUBSCRIBE work and reconnect back-off run on
  `SubscriptionExecutor` (never on a Netty thread); a ping drops active-set members whose track hash is gone.
- Open (review, not fixed): no TTL on `order:{id}:track` (a failed untrack leaves the hash until the order is
  tracked again); a drain thread stuck in a blocking write to a dead client is bounded only by the servlet write
  timeout; the global subscribe lock serialises first-subscribes during a slow Redis; events published during a
  pub/sub reconnect are lost (no resume, by decision).

## Phase 8 (AI support, M7)

Decisions confirmed with the user (on top of DESIGN.md "AI support"):

| Area | Choice |
|---|---|
| When reasons are computed | `DelaySweeper` every 30 s (`tomato.support.sweep-interval`, batch 500) over active orders, plus a refresh on every `ask` |
| Thresholds (strictly longer is late) | PAYMENT_PENDING unpaid > 5 min after creation; KITCHEN_DELAY ACCEPTED to READY (or to now while ACCEPTED) > 20 min; NO_RIDER_AVAILABLE once READY: >= 1 expired offer, >= 2 dispatch retries, or READY and unassigned > 2 min; RIDER_DELAYED with a rider: last 3 ETA samples strictly growing, by >= 60 s in all |
| ETA history | Redis LIST `order:{id}:eta`, newest 5 (LPUSH + LTRIM in the ping pipeline), 2 h TTL, deleted on DELIVERED/CANCELLED |
| Several causes | Earliest in the order's life wins: PAYMENT > KITCHEN > NO_RIDER > RIDER_DELAYED |
| Model | `gemini-3.5-flash-lite` (`GEMINI_MODEL`; the default everywhere: application.yml, `SupportProperties`, docker-compose, tests), temperature 0, 45 s timeout then rules (8 s until Phase 9, 20 s until the cold-start fix) |

Decided without asking (minor):
- Changed after Phase 9 (user decision): `GEMINI_API_KEY` is required and the Google GenAI auto-configuration is
  no longer excluded. Spring AI builds the model from `spring.ai.google.genai.*`; `SupportConfig` wraps it and adds
  a no-retry `RetryTemplate` (Spring AI's own backs off when one exists), so a failure falls back to the rules at
  once. Tests use a dummy key (`src/test/resources/config/application.properties`) and `OfflineGeminiConfig`.
- The answer is checked by `GroundingCheck`: if it uses a phrase for any status other than the one the tools
  returned (e.g. "delivered" on a PICKED_UP order), or if it is blank, the rules answer instead. `facts` are always
  what the tools returned; tools the model skipped are run after it answers.
- `question` is 1 to 500 characters. `RESTAURANT` and `RIDER` tokens get the same 404 as a missing order. The
  ops endpoint is `hasRole('ADMIN')`, so others get 403.
- `GET /api/ops/delays` returns `{total, reasons:[{reason, count, orders:[{order_id, status, classified_at}]}]}`
  with all four late reasons in cause order, empty groups included, at most 500 orders.
- V7: CHECK on `orders.delay_reason` (NULL or one of the five), new `delay_classified_at`, and a partial index on
  late active orders. The write is `UPDATE ... WHERE status NOT IN (DELIVERED, CANCELLED) AND delay_reason IS
  DISTINCT FROM :reason`: it does not bump `version` (not an order state change), so `classified_at` is "since".
- A finished order classifies as ON_TIME and keeps the reason it last had (nothing is written).
- The kitchen clock starts at the first STATUS_CHANGED to ACCEPTED event, or at `created_at` when there is none.
  The ready time is `ready_at`, else the READY event.
- Each tool reads once per question and then repeats its answer, so the model and `facts` cannot disagree.

Layout:
- New public read APIs (nothing depends on `support`, `ModularityTest` green): `order.OrderTimeline` (`find` gives
  `OrderFacts` with the `order_events` timeline as `TimelineEvent`s; `activeOrderIds`; `recordDelayReason`;
  `lateOrders` gives `LateOrder`), `dispatch.DispatchHistory.stats` gives `DispatchStats(expiredOffers,
  dispatchRetries)`, and `tracking.OrderEta` (`etaSeconds(TrackedOrder)`, `recentEtaSeconds(id)`). `OrderEta` wraps
  the package-private `EtaCalculator`, and `TrackingService` now uses it too.
- `support` module: `SupportController` (POST /api/support/ask), `SupportService` (access check, then Gemini or
  rules; not transactional), `SupportTools` (`@Tool` get_order_status, get_order_timeline, get_rider_eta,
  get_delay_reason, bound to one order, no id parameter), `GeminiSupportAgent` (ChatClient on a virtual thread,
  `Future.get(timeout)`, cancel on timeout), `FallbackSupportAgent` + `IntentClassifier` (where / why_late / other,
  whole words, delay words win) + `AnswerTemplates`, `GroundingCheck`, `DelayClassifier` (pure), `OrderDelays`
  (reads and writes the reason), `DelaySweeper`, `OpsDelaysController`, `SupportProperties` (`tomato.support.*`).
- AI never runs inside an order transaction or on the order or ping paths. The ping path only adds an LPUSH, LTRIM
  and EXPIRE to the existing Redis pipeline (`NoPostgresWritesPerPingIT` green).
- Env: `GEMINI_API_KEY` (required since the post-Phase 9 refactor), `GEMINI_MODEL`, `SUPPORT_SWEEP_ENABLED` (default true; the test annotations set
  `tomato.support.sweep-enabled=false`, and tests call `DelaySweeper.sweep()` themselves). Both Gemini variables are
  passed through in docker-compose.
- Tests: `DelayClassifierTest` (every reason, threshold edges, priority), `IntentClassifierTest`,
  `AnswerTemplatesTest`, `GroundingCheckTest`, `SupportConfigTest` (agent from the context's ChatModel, no retries, defaults, yml requires the key),
  `SupportFallbackIT` (where / why-late / other match GET /api/orders/{id} for every status, with the offline model),
  `GeminiSupportIT` (stub `ScriptedChatModel`: which tools were offered and called, facts from the tools, fallback
  on throw, timeout, blank or ungrounded answers, and grounding across every status for both sources),
  `SupportAccessIT` (access matrix, validation, ops admin-only), `OrderDelaysIT` (real rows, sweeper, ops view),
  `EtaHistoryIT`. 822 tests green.
- Open: a timed-out model call is interrupted, but the Gemini HTTP call may run on until its own client timeout
  (it holds no lock or transaction). The sweeper does about 4 queries per active order per run, which is fine at
  this scale; batch them if active orders grow into the thousands.


## Phase 9 (Tests, simulator, docs; G2)

Decisions confirmed with the user: restaurants for the simulator come from one `POST /api/eval/actors` call per
restaurant with `near` = a seeded anchor point (so pickups are spread out); the end checks combine what riders saw
(offers held, accepted orders) with a final `GET /api/orders/{id}` per order.

Coverage gate (`build.gradle.kts`):
- `jacoco` plugin; `test` is finalized by `jacocoTestReport` (XML + HTML); `check` depends on
  `jacocoTestCoverageVerification` with LINE COVEREDRATIO minimum 0.80 (checked: a 0.99 threshold fails the build).
- Exclusions (the only one): `com/tomato/live/TomatoLiveApplication.class` (the `main` method, no logic). Config and
  properties records are not excluded: they hold validation and are tested. There is no generated code.
- Result: LINE 95.02% (1964 covered / 103 missed), INSTRUCTION 95.49%, BRANCH 86.66%. **823 tests green**
  (`./gradlew check`, including `ModularityTest` and `NoPostgresWritesPerPingIT`). New Java test:
  `WebhookSignatureVerifierTest.acceptsTheKnownVectorSharedWithTheSimulator` (the vector the Python test also uses).

Simulator (`simulator/`, Python 3.12, asyncio + httpx, versions pinned in `requirements.txt`):
- `simulate.py` (CLI, flags, progress, exit code), `tomato_sim/` = `api.py` (HTTP client; retries only connection
  errors), `world.py` (actors through the eval hook), `orders.py` (plan, place with `Idempotency-Key sim-<seed>-<n>`,
  signed webhook, restaurant ACCEPTED then READY), `rider.py` (ping loop, route stepping, offer poll/accept/ignore,
  pickup, deliver), `geo.py` (haversine, bearing, step toward), `signing.py` (HMAC over `<t>.<raw body>`),
  `checks.py` (ledger + summary; pass/fail).
- Only the public API and the SPEC hooks are called. No server change was needed.
- Self-tests (`cd simulator && python -m pytest`): **27 passed**. They cover: the signature matches the Java known
  vector; route/movement maths; the summary fails on a hand-made double assignment (two accepts, or a final
  `rider_id` other than the accepter) and on a capacity overflow; percentiles.
- `simulator/run.sh`: `docker compose up -d --build app` (with `TOMATO_EVAL_ENABLED=true` and the test secret),
  waits for `/actuator/health`, creates `simulator/.venv` on first use, runs `simulate.py "$@"`.

Real run (`docker compose up -d --build app`, app with `GEMINI_API_KEY` set, default server config
`OFFER_TTL_SECONDS=30`, `DISPATCH_WORKERS=8`; `python simulator/simulate.py --orders 300 --riders 100 --seed 42`):

```
=== Tomato Live simulation summary ===
orders placed            300
orders delivered         300/300
double assignments       0
capacity violations      0 (max observed load 2)
total time               114.4s
order -> assigned        p50 15.2s  p95 51.9s
order -> delivered       p50 45.0s  p95 85.1s
offers_accepted          300
offers_ignored           29
result                   PASS
```

Manual checks (DESIGN.md), on the same stack with Gemini on:
- `/docs` 200 (Swagger UI), `/docs/api` 200.
- `curl -N /api/orders/{id}/track` streamed `snapshot`, `status` PLACED to ACCEPTED to READY, assignment (READY to
  READY with `rider_id`), PICKED_UP, two `location` events with falling ETA (144 s, 88 s), `:heartbeat`, DELIVERED,
  then the stream ended.
- Webhook: forged signature 401 `INVALID_SIGNATURE`, stale `t` (10 min) 401, valid 200 `APPLIED`, replay 409
  `DUPLICATE_EVENT`. A second accept of the same offer 409 `OFFER_NOT_PENDING`.
- `/api/support/ask` answered with `source=gemini`; `facts.status` equalled `GET /api/orders/{id}` each time
  (READY with rider, then PICKED_UP for "where" and "why late"), and the answers named the same status.

Decided without asking (minor; flag it if you disagree):
- Rider speed is a simulator flag `--rider-speed`, default 120 m/s (time-compressed driving), so 300 orders finish
  in about 2 minutes. Server timings stay at their defaults: no change to `OFFER_TTL_SECONDS` or `DISPATCH_WORKERS`.
- Extra flags beyond the brief: `--rider-capacity` (2), `--restaurants` (20), `--customers` (50).
  `--base-url` also reads `TOMATO_BASE_URL`.
- Restaurants within 800 m of the seeded city centre, riders start within 2 km, deliveries within 1.5 km of
  the restaurant. Restaurant pauses before ACCEPTED and before READY are seeded random values.
- A rider decides each offer once: ignored (seeded, `--ignore-rate`) or accepted. A pickup before READY gets 409
  `ILLEGAL_TRANSITION`; the rider waits 0.5 s and tries again (counted as `waited_for_ready`).
- Percentiles use the nearest-rank method.
- Wait at least `RIDER_OFFLINE_SECONDS` (60 s) between back-to-back runs on the same stack. The previous run's
  riders stay online that long, and dispatch offers them orders that only expire after 30 s. One run started
  right after another took 153 s for this reason. It is a harness effect, not a server bug, and the README
  documents it.
- `.gitignore` gained `__pycache__/`, `.venv/` and `.pytest_cache/`.
- README.md written (quick start, endpoints with roles and error codes, SSE contract, webhook signature, AI support
  with and without a key, every env var, tests/coverage/simulator, architecture).
- The `GEMINI_MODEL` default `gemini-3.5-flash-lite` (application.yml and docker-compose) was already changed in the
  working tree at session start; it is committed with this phase.

## After Phase 9: Lombok and per-feature layers (user request)

Branch `refactor/lombok-layered-packages`. No behaviour change: same 824 tests, same API, same SQL.

- `GEMINI_API_KEY` is required (see the Phase 8 note above). Tests use the dummy key `test-key-not-real`
  (`src/test/resources/config/application.properties`) and `OfflineGeminiConfig`, a `@Primary` ChatModel that
  always fails, so CI never calls Gemini.
- Lombok (version from Spring Boot's BOM, `compileOnly` + `annotationProcessor`, also for tests). `lombok.config`:
  `@Generated` on generated code (JaCoCo ignores it), logger field `log`, `@Qualifier` copied onto constructor
  parameters. Used for: `@RequiredArgsConstructor` (about 50 classes), `@Slf4j` (12), `@Getter` + fluent
  accessors on `ApiException`.
- Each module is split into layer subpackages: `controller`, `service`, `repository`, `dto`, `model`, `event`,
  `config`, plus `security`, `validation`, `listener`, `stream`, `agent`, `util` where a module needs them.
  `common` uses `config`, `exception`, `model`, `util`. Unit tests (`<Class>Test`) sit in their class's package.
  ITs, worlds, fixtures and probes stay in each module's root test package.

Decided without asking (flag it if you disagree):
- Records stay records; Lombok is not used on them. Constructors that validate or derive values are still written
  by hand (21 classes).
- Types that other modules use carry a type-level `@NamedInterface("api")` (29 types, the list
  `ModularityTest` printed). Package-level interfaces would have exposed whole packages such as `order.service`.
  Everything else in a subpackage is module-internal, and `ApplicationModules.verify()` enforces it.
- Classes and members that were package-private became `public` where a sibling subpackage of the same module
  uses them. Java has no "module-private" level; Modulith's boundary check now does that job.
- Imports are sorted (static first, then the rest, alphabetical). No formatter plugin was added.

Verification: `./gradlew check` 824 tests, 0 failed, 94.44 % line coverage; `ModularityTest` green. Live stack
(`docker compose up -d --build app`, eval on, SPEC test secret): health UP, `/docs/api` 200; simulator
`--orders 100 --riders 40 --seed 7` PASS (100/100 delivered, 0 double assignments, 0 capacity violations, 90 s);
AI support 12/12 answers from Gemini, 12/12 `facts.status` equal to `GET /api/orders/{id}`.

Found by the live run, fixed: the Dockerfile copied only the Gradle files and `src`, so the image was built
without `lombok.config` and the generated `SecurityProblemHandler` constructor lost its
`@Qualifier("handlerExceptionResolver")` (startup failed with two `HandlerExceptionResolver` beans). The Dockerfile
now copies `lombok.config`. Tests could not catch it: Gradle builds with the config locally.

### Docs: README and ARCHITECTURE (user request)
- New `ARCHITECTURE.md` at the root covers the whole project: system shape, module table and dependency graph (mermaid, taken from the real imports), layer layout and named interfaces, security and error format, order lifecycle (state diagram), dispatch queue and CAS SQL with an invariants and backstops table, webhook, locations, SSE fan-out, AI support and delay rules, schema V1–V7, Redis keys, testing strategy, deployment and key decisions. Every number in it was checked against `application.yml` or the code constants.
- `README.md` gained a table of documents, a "Project structure" tree and an "Architecture in brief" section that links to ARCHITECTURE.md. Endpoints, env vars, SSE, webhook and simulator sections are unchanged.
- Decided without asking: ARCHITECTURE.md describes the code as it is now, and `docs/DESIGN.md` stays as the historical plan (not merged or deleted).

## After PR #11: Supabase row-level security (branch `chore/supabase-rls`)

- Supabase project in `ap-south-1` (Postgres 17.12). Connect through the **session pooler**
  (`aws-0-ap-south-1.pooler.supabase.com:5432`, user `postgres.<project-ref>`, `sslmode=require`); the direct host is
  IPv6-only and the transaction pooler (6543) breaks prepared statements. Credentials live only in the gitignored `.env`.
- The app reads `DB_URL`/`DB_USER`/`DB_PASSWORD`; `.env` uses `SUPABASE_*` names, so map them when running or deploying.
- Data API turned off in the dashboard (by the user). `V8__enable_rls.sql` adds RLS on all 10 app tables.
- `RowLevelSecurityIT` (3 tests): every `public` table has RLS, none is FORCEd, a non-owner role with SELECT sees 0 rows.
- Full suite: 827 tests, 0 failures.
- Not yet done: first app start against Supabase (Flyway V1-V8) and a simulator pass there; tests still use `postgres:16`
  while Supabase runs 17.

## Bonus: rate limiting (user request)

Decisions confirmed with the user: token bucket (not sliding window); Bucket4j with its Lettuce/Redis backend (CAS,
no Lua of our own); "Balanced" limits; exempt the eval hook, payment webhook, health and docs; fail open when Redis
is down.
- New module `ratelimit` (`model`, `service`, `config`, `web`). `RateLimitPlan` (enum, api): USER 50 then 10/s;
  REGISTER 20/min; LOGIN 5 then 1 per 3 min. Keys `rate-limit:<plan>:<first 32 hex of SHA-256(subject)>`, so Redis
  holds no email or IP; TTL = time to refill full + 10 s.
- `RateLimiter` (api): `tryAcquire` never throws (off, Redis error or timeout: allowed, logged at WARN);
  `enforce` throws `TooManyRequestsException` (new in `common.exception`, 429 `RATE_LIMITED`, whole-second wait
  rounded up, at least 1). `GlobalProblemHandler` adds `Retry-After` for it.
- `RateLimitFilter`, a servlet filter ordered right after Spring Security's chain (`-99`): exempt paths pass;
  `POST /api/auth/register` by `getRemoteAddr()`; otherwise the authenticated user's id; anonymous requests pass
  (they are 401'd or are public). Sets `X-RateLimit-Remaining`; renders 429 through the MVC exception resolvers.
- `AuthService.login` calls `enforce(LOGIN, normalized email)` before the credential lookup and BCrypt.
- Bucket4j 8.23.0 (`bucket4j_jdk17-lettuce`) is built against Lettuce 6; `RateLimitIT` proves it works on the
  Lettuce 7.5.2 we use. Its own connection comes from the app's `LettuceConnectionFactory` native client
  (standalone Redis only; cluster fails startup with a clear message), with a 250 ms command timeout
  (`tomato.rate-limit.redis-timeout`) so a Redis outage costs at most that per request.
- `tomato.rate-limit.enabled` (`RATE_LIMIT_ENABLED`, default true). The shared `@IntegrationTest` turns it off
  (AuthIT and others register many users from one IP); `RateLimitIT` has its own context with it on.
- Tests: `RateLimitPlanTest` (5, manual clock: burst, refill step, cap, keys), `RateLimiterTest` (6, mocks: allowed,
  rejected + Retry-After rounding, fail open on Redis error and timeout, off), `RateLimitIT` (6, real Redis: user
  burst then 429 in the problem format, per-user buckets, register per IP, login per email even with the right
  password, webhook and health never limited, keys expire and hold no raw email/IP). Full suite 841 passed;
  coverage 94.4% lines, ratelimit packages 87–100%.
- Simulator with the limiter on (300 orders / 100 riders, isolated compose stack): PASS, 300/300 delivered, 0 double
  assignments, 0 capacity violations, 117.9 s, no 429s; 120 user buckets seen in Redis. Fail open checked live:
  Redis stopped, `/me` and login still 200 in about 0.26 s, with the WARN logged.
- Review fixes (code review agent, then the user picked all, plus the login refund):
  - `RateLimiter` skips Redis for 10 s after 3 failures in a row (`Clock`-driven, unit-tested), so a hung Redis
    costs no 250 ms per request; warns on the first failure and when skipping starts, debug otherwise. It also
    fails open on `LinkageError`, and keeps the interrupt flag when a wait was interrupted.
  - The limiter has its own `RedisClient` (same URI, credentials, TLS and `ClientResources` as the app's) with
    `REJECT_COMMANDS` while disconnected and a queue of at most 1,000, so an outage cannot pile up commands.
  - Docs and health are exempt for GET only, and only the path or below it (`/docs.json`, `/swagger-ui.html`,
    `POST /docs` now count as normal user requests); the eval hook and webhook only for POST.
  - `RateLimiter.refund` gives a token back (capped at capacity) after a correct login, so only failed passwords
    count. An attacker with a victim's email can still use up the 5 failed tries; that is the intended trade-off.
  - New `RateLimitFilterTest` (15); `RateLimiterTest` now 13; `RateLimitIT` now 8. Full suite 865 passed, 94.3%.
- Not done: client IP behind a proxy needs `server.forward-headers-strategy=native` plus
  `server.tomcat.remoteip.internal-proxies` limited to the proxy (deployment PR). `run.sh` builds its
  venv with `python3`, which is 3.9 on this machine and cannot install the pinned httpx; use
  `uv venv --python 3.12 simulator/.venv` (or `PYTHON=python3.12`).

## Deploy: Fly.io (user request, branch `chore/fly-deploy`)

- User decisions: Fly.io, org `azam-988` (the personal org's slug; flyctl lists it as `personal`), region `bom`
  (moved to `sin` at deploy time: Fly refuses new machines in `bom`; user picked Singapore), Redis inside the app machine, keep Supabase as Postgres.
- flyctl 0.5.40 installed with Homebrew and signed in. The org has no other apps and runs on welcome credit
  (3 machines at most, each stopped 5 min after start, `fly redis` needs a card).
- `fly.toml`: app `tomato-live`, one `shared-cpu-1x` 1 GB machine, health check `/actuator/health`, auto stop and
  start, env `EMBEDDED_REDIS`, `TOMATO_EVAL_ENABLED`, `SERVER_FORWARD_HEADERS_STRATEGY=native`,
  `JAVA_MAX_RAM_PERCENTAGE=65`.
- `docker-entrypoint.sh` + Dockerfile: installs `redis-server`; with `EMBEDDED_REDIS=true` starts it on
  `127.0.0.1` (no persistence, 96 MB, noeviction) and exports `REDIS_URL`. docker-compose is unchanged.
- `.dockerignore` now excludes `.env`, `bin`, `simulator`, `.claude`: a remote build would otherwise upload `.env`.
- Checked locally: image with `EMBEDDED_REDIS=true` and a throwaway Postgres started in 5.9 s, health UP, eval
  hook worked, Redis held keys, both processes ran as `app`.
- `GET /` now redirects (302) to `/docs` without a token (user request): `OpenApiConfig` view controller,
  `SecurityConfig` permits only GET on `/`. Two new tests in `OpenApiDocsIT`.
- Launched 2026-12-23 with the user's go-ahead: `fly apps create tomato-live -o azam-988`, six secrets staged
  with `fly secrets import --stage` (`DB_URL`/`DB_USER`/`DB_PASSWORD` mapped from the `SUPABASE_*` keys in `.env`,
  `GEMINI_API_KEY`, a new random `JWT_SECRET`, `TOMATO_WEBHOOK_SECRET=whsec_aiopen_r2_test`), then
  `fly deploy --ha=false --remote-only`. The first deploy failed: Fly refuses new machines in `bom`.
  The second deploy, in `sin`, succeeded (machine `857793dc719478`).
- On the live app: Flyway found the Supabase schema already at V8, so nothing ran. The app started in 23 s.
  `GET /` gives 302 to `/docs`, health is UP, `/docs` and `/docs/api` give 200, `/api/orders` without a token
  gives 401, and a fake `X-Role`/`X-User-Id` with no token also gives 401.
- Simulator against `https://tomato-live.fly.dev` (30 orders, 15 riders): PASS. 30/30 delivered, 0 double
  assignments, 0 capacity violations, 3 offers ignored, assigned p50 16.9 s / p95 47.5 s, delivered p50 47.8 s.
  Run it with `simulator/.venv/bin/python`: the system `python3` can't install the pinned httpx.
- Redis logs a `vm.overcommit_memory` warning. It doesn't matter here because persistence is off.
- Later deploys: `fly deploy --ha=false`. The app's JWT secret now exists only on Fly, so tokens from a local
  run won't work against the hosted app.

## Restaurant list, demo seed, docs walkthrough (user request, branch `feat/restaurant-list`)

- User decision: "List + seed + docs", seed area Mumbai (Bandra and Andheri). Agents testing the API had no way
  to find a restaurant id without the eval hook.
- `GET /api/restaurants` (any role): `RestaurantController` + `RestaurantCatalog` in the `restaurant` module.
  With `lat`+`lng`: within `radius_km` (default 10, max 50), nearest first by haversine computed in SQL, ties by
  id, `distance_km` rounded to metres. Without: all by name, `distance_km` null. `page` from 0, `size` 1..100
  (default 20), `total` from a separate count. Lat without lng, or radius without a point, is 400
  `VALIDATION_FAILED` with the missing field; range errors come from parameter constraints through
  `handleHandlerMethodValidationException`. Tests: `RestaurantListIT` (8).
- `/docs` description is now `src/main/resources/openapi/description.md` with a "How to test" walkthrough of a
  whole order. Test: `OpenApiDocsIT.theDocsOpenWithAWalkthroughOfAWholeOrder`.
- `simulator/seed_demo.py`: ten demo restaurants (names start with "Demo") through `/api/auth/register`,
  re-runnable (409 is skipped). Tests: `simulator/tests/test_seed.py` (3).
- `./gradlew check`: 879 tests, 0 failures. Simulator pytest: 30 passed.
- `STEPS.md` (user request): curl walkthrough per role (customer, restaurant owner, rider, admin), register to
  delivered, with the error codes each step can return. Linked from README.
- Not done yet: deploy (`fly deploy --ha=false`) and run the seed against the live app; both wait for the
  user's OK.

## Gemini timeout 45 s (user request, same branch `feat/restaurant-list`)
- `tomato.support.gemini.timeout` default 20 s → 45 s (application.yml and `SupportProperties`), still overridable with
  `TOMATO_SUPPORT_GEMINI_TIMEOUT`. Reason: on the hosted app the first Gemini call after a cold start took over 20 s
  and fell back to the rules answer.
- `SupportConfigTest` pins the default, the yml value and the env override.

## Support tool-call code walkthrough

- `GeminiSupportAgent.answer` registers an order's tools with Spring AI via `.tools(tools)`.
- `SupportTools` defines the four model-callable methods with `@Tool`. `SupportService.ask` checks the caller's
  access before creating the order-bound tools. `GeminiSupportIT` covers tool registration and execution.
- `OrderTimelineQueries` binds the order ID in its Postgres reads and maps rows into Java records. Spring AI
  sends the tool return values to Gemini as JSON. ETA also uses Redis rider locations.

## Submission checklist docs (user request, branch `docs/submission-readme`)

- Added `.env.example`: every variable with a placeholder or the local compose value; no real secrets.
  `TOMATO_WEBHOOK_SECRET` carries SPEC.md's public test value. Quick start now starts with `cp .env.example .env`.
- Demo logins created on the live app through `POST /api/auth/register` (user's OK; password public on purpose):
  `demo-customer@example.com`, `demo-restaurant@example.com` ("Demo Biryani House", 19.06, 72.83),
  `demo-rider@example.com` (capacity 2), all `TomatoDemo123`. Listed in README "Test logins".
- README gained "Test logins", "Feature status" (M1 to M7, G1, G2, bonus) and "AI usage log", plus a note that the
  Fly machine auto-stops when idle and needs about 90 s to wake (`auto_stop_machines = "stop"`,
  `min_machines_running = 0` in `fly.toml`; keeping one machine running would remove the wait but costs money,
  so it is left to the user). Later the user chose `min_machines_running = 1` in `fly.toml`; it applies on the next deploy.
- Known: commits so far span 2026-12-21 to 2026-12-23; the brief expects commits across 5 days.
