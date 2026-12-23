# Tomato Live: step by step

How to use the API by hand, role by role. You go from signing up to a delivered order with nothing but `curl`.
It works against a local run (`http://localhost:8080`) or the hosted app (`https://tomato-live.fly.dev`). The
same calls can be tried in the browser at `/docs`: press **Authorize** and paste a token.

```bash
B=https://tomato-live.fly.dev          # or http://localhost:8080
```

All JSON is snake_case. Every error has the same shape (`application/problem+json`):

```json
{"status":409,"code":"PAYMENT_PENDING","detail":"...","instance":"/api/orders/.../status"}
```

Validation errors add `"errors":[{"field":"lng","message":"..."}]`.

## 0. The roles

| Role | How you get one | What it does |
|---|---|---|
| CUSTOMER | `POST /api/auth/register` | Browses restaurants, places and cancels orders, tracks them, asks support |
| RESTAURANT (owner) | `POST /api/auth/register` with `name` and `location` | Accepts paid orders, marks them READY, can cancel |
| RIDER | `POST /api/auth/register` with `capacity` | Sends its location, gets delivery offers, accepts, picks up, delivers |
| ADMIN | Not self-registered. Seeded at startup from `ADMIN_EMAIL` / `ADMIN_PASSWORD`; the hosted app has none set | Reads any order, cancels before pickup, sees late orders |

The password must be at least 12 characters, with at least one letter and one digit.

## 1. Sign up (register)

Each register call returns a token that works straight away. It also returns your `actor_id`, which is the id
the API uses for you (see the note after these three calls).

**Customer**

```bash
curl -s $B/api/auth/register -H 'Content-Type: application/json' -d '{
  "email":"asha@example.com","password":"Passw0rd-12chars","role":"CUSTOMER"}'
```

**Restaurant owner.** The location is where riders come to pick up.

```bash
curl -s $B/api/auth/register -H 'Content-Type: application/json' -d '{
  "email":"owner@example.com","password":"Passw0rd-12chars","role":"RESTAURANT",
  "name":"My Biryani Place","location":{"lat":19.0600,"lng":72.8300}}'
```

**Rider.** Capacity is how many orders the rider can carry at once: 1 to 10, default 2.

```bash
curl -s $B/api/auth/register -H 'Content-Type: application/json' -d '{
  "email":"ravi@example.com","password":"Passw0rd-12chars","role":"RIDER","capacity":2}'
```

Each call answers `201` with:

```json
{"token":"eyJ...","token_type":"Bearer","expires_in":86400,"user_id":"...","role":"RIDER","actor_id":"..."}
```

- For a **restaurant**, `actor_id` is the restaurant id. Customers order with it.
- For a **rider**, `actor_id` is the rider id used in `/api/riders/{id}/...`.
- For a **customer**, `actor_id` is the same as `user_id`.

Registering the same email twice is `409 EMAIL_TAKEN`.

## 2. Log in

```bash
curl -s $B/api/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"asha@example.com","password":"Passw0rd-12chars"}'
```

The response has the same shape as register. A wrong email or password is `401 INVALID_CREDENTIALS`.

Keep the token and send it on every other call:

```bash
CUST=eyJ...     # customer token
REST=eyJ...     # restaurant token
RIDE=eyJ...     # rider token
curl -s $B/api/auth/me -H "Authorization: Bearer $CUST"     # {"user_id","role","actor_id"}
```

A missing or bad token is `401 UNAUTHORIZED`. The role comes only from the signed token; no header can change it.

## 3. Customer: find a restaurant

```bash
# Nearest first, within 10 km (radius_km up to 50); page and size for paging
curl -s "$B/api/restaurants?lat=19.0596&lng=72.8295&radius_km=5" -H "Authorization: Bearer $CUST"
# Every restaurant, by name
curl -s "$B/api/restaurants?page=0&size=20" -H "Authorization: Bearer $CUST"
```

```json
{"restaurants":[{"id":"...","name":"Demo Carter Road Kebabs","location":{"lat":19.0657,"lng":72.8226},
  "distance_km":0.97}],"page":0,"size":20,"total":5}
```

The hosted app has ten demo restaurants around Bandra and Andheri, in Mumbai. They come from
`simulator/seed_demo.py`. A newly registered restaurant shows up in this list straight away.

## 4. Customer: place an order

There is no menu endpoint: the order itself carries the item names and prices. Send an `Idempotency-Key` header
(any unique string). A retry with the same key and body returns the same order (`Idempotent-Replayed: true`)
instead of making a second one.

```bash
RID=<restaurant id from step 3>
curl -s $B/api/orders -H "Authorization: Bearer $CUST" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: order-$(date +%s)" -d '{
  "restaurant_id":"'$RID'",
  "items":[{"name":"Chicken Biryani","quantity":2,"price":250.00}],
  "delivery":{"lat":19.0820,"lng":72.8900}}'
```

The response is `201` with `{"id", "status":"PLACED", "payment_status":"PENDING", "total":500.00, ...}`.

- No `Idempotency-Key` is `400 IDEMPOTENCY_KEY_REQUIRED`.
- The same key with a different body is `409 IDEMPOTENCY_KEY_REUSED`.
- An unknown restaurant is `404 RESTAURANT_NOT_FOUND`.
- An order holds 1 to 50 items, and the total can be at most 100000.00.

## 5. Pay (the payment provider's webhook)

In real life the payment provider calls this endpoint. To test it, sign the body yourself with the webhook secret
(`whsec_aiopen_r2_test` on the test deployment). The signature is HMAC-SHA256 over `<unix time>.<raw body>`.

```bash
OID=<order id>
BODY='{"id":"evt_'$(date +%s)'","type":"payment.succeeded","data":{"order_id":"'$OID'","amount":500.00}}'
T=$(date +%s)
SIG=$(printf '%s' "$T.$BODY" | openssl dgst -sha256 -hmac whsec_aiopen_r2_test -hex | sed 's/^.* //')
curl -s $B/api/payments/webhook -H 'Content-Type: application/json' -H "X-Signature: t=$T,v1=$SIG" -d "$BODY"
# {"event_id":"evt_...","outcome":"APPLIED"}   -> the order is now PAID
```

- A bad or missing signature, or a timestamp more than 5 minutes off, is `401 INVALID_SIGNATURE`.
- Sending the same event `id` again is `409 DUPLICATE_EVENT`.
- If the amount doesn't match the total, the outcome is `AMOUNT_MISMATCH` and the order stays unpaid.

## 6. Restaurant owner: prepare the order

```bash
st() { curl -s $B/api/orders/$OID/status -H "Authorization: Bearer $1" -H 'Content-Type: application/json' \
       -d '{"status":"'$2'"}'; }
st $REST ACCEPTED     # only after payment; before it: 409 PAYMENT_PENDING
st $REST READY        # dispatch starts looking for a rider now (in the background, not in this request)
curl -s $B/api/orders/$OID -H "Authorization: Bearer $REST"
```

A restaurant only sees and changes its own orders; anyone else's order is `404 ORDER_NOT_FOUND`. A move the state
machine doesn't allow, such as READY before ACCEPTED, is `409 ILLEGAL_TRANSITION`.

## 7. Rider: go online, get an offer, deliver

```bash
DRV=<rider actor_id>
# Send your position every ~5 s. With no ping for 60 s you are offline and get no offers.
curl -s -o /dev/null -w '%{http_code}\n' $B/api/riders/$DRV/location -H "Authorization: Bearer $RIDE" \
  -H 'Content-Type: application/json' -d '{"lat":19.0610,"lng":72.8310}'          # 204
# Check for offers (riders within 5 km of the restaurant get them)
curl -s $B/api/riders/$DRV/offers -H "Authorization: Bearer $RIDE"
# {"offers":[{"offer_id":"...","order_id":"..."}]}
OFF=<offer_id>
curl -s -X POST $B/api/riders/$DRV/offers/$OFF/accept -H "Authorization: Bearer $RIDE"
# {"offer_id","order_id","state":"ACCEPTED"}
st $RIDE PICKED_UP
st $RIDE DELIVERED
```

- An offer expires after 30 seconds. Accepting it late, or after another rider took the order, is
  `409 OFFER_NOT_PENDING`, and the order goes to someone else.
- A rider is never given more orders than its capacity.
- Another rider's id in the path is `403 FORBIDDEN`.

## 8. Customer: watch and ask

```bash
curl -s $B/api/orders/$OID -H "Authorization: Bearer $CUST"            # status, rider_id once assigned
curl -N $B/api/orders/$OID/track -H "Authorization: Bearer $CUST"      # live stream (SSE)
curl -s $B/api/support/ask -H "Authorization: Bearer $CUST" -H 'Content-Type: application/json' \
  -d '{"order_id":"'$OID'","question":"where is my order?"}'
```

- The track stream sends `snapshot` first (status, rider position, ETA). After that it sends `location` and
  `status` events, and it closes after DELIVERED or CANCELLED.
- Support answers from the order's real status and ETA. `source` is `gemini` when the model answered and `rules`
  when the built-in fallback did.

## 9. Cancel

```bash
st $CUST CANCELLED     # customer: only while PLACED
st $REST CANCELLED     # restaurant: while PLACED or ACCEPTED
```

An ADMIN can cancel any order before pickup. A cancel after pickup is `409 ILLEGAL_TRANSITION`.

## 10. Admin

```bash
curl -s $B/api/auth/login -H 'Content-Type: application/json' -d '{"email":"<ADMIN_EMAIL>","password":"<ADMIN_PASSWORD>"}'
curl -s $B/api/orders/$OID -H "Authorization: Bearer $ADMIN"    # any order
curl -s $B/api/ops/delays  -H "Authorization: Bearer $ADMIN"    # late active orders by reason
```

## 11. Shortcuts for testing

- **Many actors at once (test hook):** `POST $B/api/eval/actors` with
  `{"riders":3,"restaurants":2,"customers":2,"near":{"lat":19.0760,"lng":72.8777},"rider_capacity":2}` returns
  ids and tokens for each. It needs no token, and it works only where `TOMATO_EVAL_ENABLED=true`.
- **A whole order in one go:** `simulator/simulate.py` runs riders, restaurants and customers end to end and checks
  that no order is assigned twice and no rider goes over capacity (see README, Simulator).
- **Demo restaurants:** `python3 simulator/seed_demo.py --base $B` adds them. A second run skips the ones that
  already exist.
