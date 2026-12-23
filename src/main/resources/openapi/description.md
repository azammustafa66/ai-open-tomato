Orders, payments, rider locations, dispatch, live tracking and AI support. Errors use RFC 9457 problem+json with a `code` field.

## How to test

Every call except register, login, the eval hook and the payment webhook needs `Authorization: Bearer <token>`. In this page, press **Authorize** and paste a token.

**1. Get actors.** Either create a batch in one call:

`POST /api/eval/actors` with `{"riders":3,"restaurants":2,"customers":2,"near":{"lat":19.0760,"lng":72.8777},"rider_capacity":2}` returns ids and tokens for each.

Or register them one at a time with `POST /api/auth/register` (it returns a token), and later sign in with `POST /api/auth/login`:
- customer (password: 12+ characters with a letter and a digit): `{"email":"me@example.com","password":"Passw0rd-12chars","role":"CUSTOMER"}`
- restaurant: add `"name"` and `"location":{"lat":..,"lng":..}`
- rider: add `"capacity":2`

`GET /api/auth/me` gives the `actor_id` that the rider and restaurant paths use.

**2. Pick a restaurant.** `GET /api/restaurants?lat=19.0760&lng=72.8777` lists restaurants nearest first, with `distance_km`. Demo restaurants are seeded around Bandra and Andheri in Mumbai.

**3. Order** as the customer. Send `POST /api/orders` with an `Idempotency-Key` header, so a retry returns the same order:
`{"restaurant_id":"<id>","items":[{"name":"Biryani","quantity":2,"price":250.00}],"delivery":{"lat":19.0820,"lng":72.8900}}`

**4. Pay.** Send `POST /api/payments/webhook` with this body:
`{"id":"evt_<unique>","type":"payment.succeeded","data":{"order_id":"<id>","amount":500.00}}`
Add the header `X-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256 of "<t>.<raw body>" with the webhook secret>`. Each event id is applied once; sending the same id again is 409 `DUPLICATE_EVENT`. The order becomes PAID.

**5. Restaurant.** `POST /api/orders/{id}/status` with `{"status":"ACCEPTED"}`, then `{"status":"READY"}`. Accepting before payment is a 409.

**6. Rider.**
- Ping `POST /api/riders/{id}/location` with `{"lat":..,"lng":..}` every few seconds. A rider silent for 60 s is offline.
- Poll `GET /api/riders/{id}/offers`, then accept with `POST /api/riders/{id}/offers/{offerId}/accept`. A late accept is a 409.
- Move the order on with `{"status":"PICKED_UP"}`, then `{"status":"DELIVERED"}`.

**7. Watch.**
- `GET /api/orders/{id}` gives the status and the assigned rider.
- `GET /api/orders/{id}/track` is a server-sent event stream of the rider's position.
- `POST /api/support/ask` with `{"order_id":"<id>","question":"where is my order?"}` answers from the order's real state.
