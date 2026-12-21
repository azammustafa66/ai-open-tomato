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

## Decisions and why

- **Modular monolith with Spring Modulith, deployed as one JAR.** SPEC allows one deployable with clear
  modules. Modulith enforces module boundaries in a test without the cost of running separate services.
- **Postgres `dispatch_jobs` table with `FOR UPDATE SKIP LOCKED`; no Kafka or RabbitMQ.** Dispatch must
  never run inside the HTTP request, so it needs a queue. A table queue commits in the same transaction
  as the order's READY transition, so no job is lost and none is orphaned. Workers never block each
  other, and there is no extra infrastructure to run.
- **Compare-and-set SQL for assignment and offer accept.** Every state change is an
  `UPDATE ... WHERE <guard>` and the affected-row count is checked. Rider capacity uses
  `load = load + 1 WHERE load < capacity`. Offers move PENDING to ACCEPTED or EXPIRED, guarded on
  `state` and `expires_at`, so a late accept gets 409. The database row lock is the single source of
  truth: no double assignment and no capacity overflow under parallel workers.
- **Redis only for rider locations (GEOADD plus a last-seen sorted set).** Pings arrive every 5 s from
  each rider, so they are never written as a Postgres row per ping. GEOSEARCH serves nearest-rider
  queries. A rider is offline when last-seen is older than 60 s.
- **Events only for side effects, never for invariants.** Invariants are enforced by the CAS SQL inside
  transactions. Events drive things like SSE pushes and ETA updates, where a lost or late event
  never breaks correctness.

The detailed design (schema, SQL, module layout) is in the approved plan:
`~/.claude/plans/read-spec-md-and-claude-md-synthetic-kernighan-of-c818adac-e22f-45e3-b57c-68657ed2c2da.md`.

## How to run and test

To be filled in as Phase 0 produces them.

- Infrastructure: `docker compose up -d postgres redis`
- Build and test: _TBD_
- Run the app: _TBD_
- API docs: `/docs` (once scaffolded)

## Known issues

None yet.
