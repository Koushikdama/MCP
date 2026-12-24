# 09 — Order Service: API Endpoints

Legend: 🛂 `rule-id` = gateway rule in `shopmcp.gateway.access` that admits the call (any-of permissions) · **(own)** = ownership enforced in order-service · **(scoped)** = the forwarded permissions widen the result beyond the caller's own orders.
All errors use RFC 9457 Problem Details with a stable `code` ([error registry](../01-cross-cutting/05-error-codes.md)).

> **Access is decided by the gateway; order-service only scopes.** There are no role-named routes (`/api/admin/**`, `/api/vendor/**`): orders live under `/api/orders` and order lines to ship under `/api/fulfilments`. The gateway matches method + path against its rule table and admits the call if the caller holds any of the rule's permissions (`USER` gets the own-scope ids such as `orders:read:own`; `ADMIN` gets the delegable ones such as `orders:read`, `orders:manage`; custom roles get theirs from the token). It then strips any client-sent `X-User-*` headers and forwards the caller as `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions`. Order-service validates no token and has no method-level security and no role checks; it reads `X-User-Permissions` (only together with `X-User-Id`; without a user the permissions are ignored) to choose the scope: `orders:read` → all orders (and every shop's fulfilments) with the full view, `orders:manage` → cancel any order. Without them the caller works on their own orders, and on the fulfilments of their own shop. See [07-roles-and-permissions.md](../01-cross-cutting/07-roles-and-permissions.md).

## 0. Overview

### 0.1 Summary

| # | Method | Path | Access | Description |
|---|---|---|---|---|
| 1 | POST | `/api/orders/checkout` | 🛂 `orders-place` | Create an order from the cart, reserve stock (`Idempotency-Key` required) |
| 2 | POST | `/api/orders/{orderId}/pay` | 🛂 `orders-place` (own) | Pay for an order (`Idempotency-Key` required) |
| 3 | GET | `/api/orders` | 🛂 `orders-read` (scoped) | `orders:read`: search all orders (status, user, vendor, date range). Otherwise: my orders |
| 4 | GET | `/api/orders/{orderId}` | 🛂 `orders-read` (scoped) | Order detail: items, address, history, payment summary. `orders:read` adds `userId`, `reservationId`, `changedBy` |
| 5 | POST | `/api/orders/{orderId}/cancel` | 🛂 `orders-cancel` (scoped) | `orders:manage`: cancel any order (reason required). Otherwise: cancel my order |
| 6 | GET | `/api/fulfilments` | 🛂 `fulfilments-read` (scoped) | `orders:read`: order lines of every shop (vendor, order, status, date filters) with the buyer. Otherwise: lines of my own shop |
| 7 | GET | `/api/fulfilments/{fulfilmentId}` | 🛂 `fulfilments-read` (scoped) | One order line; another shop's line → 404 without `orders:read` |
| 8 | POST | `/api/fulfilments/{fulfilmentId}/ship` | 🛂 `fulfilments-ship` (own) | Ship one line of my own shop |
| 9 | POST | `/api/orders/{orderId}/deliver` | 🛂 `orders-deliver` | Mark a shipped order delivered |
| 10 | GET | `/api/dashboard/store` | 🛂 `dashboard-store` (own) | Vendor dashboard: products, stock, sales of the caller's own store |
| 11 | GET | `/api/dashboard/platform` | 🛂 `dashboard-platform` | Admin dashboard: users, vendors, products, stock, orders, sales |
| 12 | POST | `/api/dashboard/search` | 🛂 `dashboard-search` | Admin search over orders, users or vendors with filters and paging |
| 13 | GET, POST, PUT | `/api/coupons[/{code}]` | 🛂 `coupons-manage` | Create, list, read and change coupons |
| 14 | POST | `/api/coupons/preview` | 🛂 `coupons-preview` | What a coupon would take off the caller's cart |
| 15 | POST | `/api/returns` | 🛂 `returns-request` (own) | Ask to return a delivered item |
| 16 | GET | `/api/returns[/{returnId}]` | 🛂 `returns-read` (scoped) | My returns, my store's returns, or all with `orders:read` |
| 17 | POST | `/api/returns/{returnId}/cancel` | 🛂 `returns-request` (own) | Withdraw a return that is not decided yet |
| 18 | POST | `/api/returns/{returnId}/accept`, `/reject` | 🛂 `returns-decide` (scoped) | Store owner or staff decides |
| 19 | GET, POST | `/api/support/queries[/{queryId}]`, `/{queryId}/messages` | 🛂 `support-queries` (scoped) | Send, read and answer queries and feedback |
| 20 | POST | `/api/support/queries/{queryId}/close` | 🛂 `support-close` | Close a query |
| 21 | GET | `/api/payouts/balance` | 🛂 `payouts-balance` (own) | What my store is owed |
| 22 | GET | `/api/payouts/balances` | 🛂 `payouts-balances` | What every store is owed |
| 23 | GET | `/api/payouts[/{payoutId}]`, `/api/payouts/earnings` | 🛂 `payouts-read` (scoped) | Payouts and earnings per sold line |
| 24 | POST | `/api/payouts` | 🛂 `payouts-record` | Record that a store was paid |
| — | GET | `/internal/orders/deliveries` | not routed | Has this user received this product? Called by product-service. Hidden from OpenAPI |

### 0.2 Common request headers

| Header | Required | Notes |
|---|---|---|
| `Authorization: Bearer <Firebase ID token>` | yes (client → gateway) | Validated by the gateway only (signature, expiry, session check, rule table). Order-service never reads it |
| `X-User-Id` | set by the gateway | Token `sub` = userId. Missing → `401 UNAUTHORIZED` from order-service |
| `X-User-Email`, `X-User-Name` | set by the gateway | URL-encoded UTF-8; omitted if the token has none |
| `X-User-Roles` | set by the gateway | Comma-joined roles; become `ROLE_<role>` authorities. No role checks in order-service |
| `X-User-Permissions` | set by the gateway | Comma-joined effective permissions (`ADMIN` already expanded), e.g. `orders:read:own,orders:cancel:own` or `orders:read,orders:manage`. Ignored without `X-User-Id`. Clients cannot widen their scope by sending it: the gateway strips client-sent `X-User-*` headers |
| `Content-Type: application/json` | on requests with a body | |
| `X-Correlation-Id` | no | Generated by the gateway if absent; echoed on every response |
| `Idempotency-Key` | **#1 and #2 only** | UUID v4. Missing → `400 IDEMPOTENCY_KEY_MISSING`; not a UUID → `400 VALIDATION_FAILED` |

### 0.3 Idempotency: what is stored

Checkout and pay both run through `IdempotencyService`:

1. Compute `requestHash = SHA-256("POST " + path + "\n" + canonicalJson(body))`.
2. **Claim**: `INSERT idempotency_records (user_id, scope, key, request_hash, response_status NULL, expires_at now+24h)`.
3. On unique-key violation, load the existing row:

| Existing row | Result |
|---|---|
| Different `request_hash` | `422 IDEMPOTENCY_KEY_REUSED` |
| Same hash, `response_status` set | **Replay** stored status + body + `Idempotency-Replayed: true` header. No downstream calls |
| Same hash, in progress, claimed < 2 min ago | `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`, `Retry-After: 1` |
| Same hash, in progress, claimed ≥ 2 min ago (crashed instance) | Take over the claim (`UPDATE … WHERE id = ? AND created_at = ?`) and execute |

4. When the request finishes, the claim is either **completed** (stored) or **abandoned** (row deleted, so the same key can run again):

| Endpoint | Outcome | Stored? | Why |
|---|---|---|---|
| checkout | `201` order created | ✅ | Final. A retry must not create a second order |
| checkout | `400`, `404 ADDRESS_NOT_FOUND`, `409 CART_EMPTY`, `409 PRODUCT_NOT_PURCHASABLE` | ❌ | No side effect. The user may fix the cart/address and retry with the same key |
| checkout | `409 INSUFFICIENT_STOCK` | ❌ | The order row is `CANCELLED`; a retry after editing the cart creates a fresh order |
| checkout | `503` / `504` | ❌ | Nothing was promised; the retry starts over |
| pay | `200` CONFIRMED | ✅ | Final |
| pay | `402 PAYMENT_DECLINED` | ✅ | Final for this attempt. **A new attempt needs a new key** (and usually a new card, which changes the hash anyway) |
| pay | `409 ORDER_EXPIRED` after refund | ✅ | Final; money already returned |
| pay | `404`, `409 INVALID_ORDER_STATE`, `409 ORDER_EXPIRED` (before charging), `400` | ❌ | No side effect |
| pay | `503` / `504` from payment-service, or commit `503` after a successful charge | ❌ | **Unknown / incomplete outcome.** The client retries with the **same** key; order-service re-sends the **same derived key** to payment-service, which replays the original charge instead of charging twice |

### 0.4 Errors common to every endpoint

| Status | Code | When |
|---|---|---|
| 400 | `MALFORMED_REQUEST` | Unreadable JSON, wrong types |
| 400 | `VALIDATION_FAILED` | Bean Validation failure, bad UUID in path or query, `size > 100`, unknown sort field |
| 401 | `UNAUTHORIZED` | From order-service: no `X-User-Id`. The gateway also returns `UNAUTHORIZED` / `TOKEN_EXPIRED` for a missing, invalid, expired or revoked token before the request reaches order-service |
| 403 | `FORBIDDEN` | Returned by the **gateway** when the caller holds none of the matching rule's permissions (e.g. gateway rule `orders-deliver` without `orders:manage`, gateway rule `fulfilments-ship` without `store:manage`). Order-service itself does not return it |
| 429 | `RATE_LIMITED` | Gateway rate limit |
| 500 | `INTERNAL_ERROR` | Unexpected failure (details only in logs) |
| 503 | `DOWNSTREAM_UNAVAILABLE` | A required downstream is down / circuit open (`Retry-After: 5`) |
| 504 | `DOWNSTREAM_TIMEOUT` | A required downstream timed out |

### 0.5 Sample identifiers used below

| Thing | Value |
|---|---|
| Customer Asha Rao (`$TOKEN`) | userId `3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22` |
| Address "Home" | `6b7c8d9e-0f1a-4b2c-9d3e-4f5a6b7c8d9e` |
| Order | `7c9e6679-7425-40de-944b-e07fc1f90ae7` / `ORD-20261014-7KQ2M9` |
| Item 1 (Acme Audio) | `a1b2c3d4-0001-4e5f-8a9b-0c1d2e3f4a51`, boAt Airdopes 141, ₹1,299 × 1 |
| Item 2 (Kitchen Kart) | `a1b2c3d4-0002-4e5f-8a9b-0c1d2e3f4a52`, Milton Thermosteel Flask 1000 ml, ₹674 × 2 |
| Shop Acme Audio (`$VENDOR_TOKEN`) | vendorId `5d1e2f3a-4b5c-4d6e-8f70-819203a4b5c6`, its owner `c2d3e4f5-6a7b-4c8d-9e0f-a1b2c3d4e5f6`; gateway forwards `store:manage` |
| Admin (`$ADMIN_TOKEN`) | userId `d4e5f6a7-8b9c-4d0e-9f1a-2b3c4d5e6f70`; gateway forwards `orders:read`, `orders:manage` (and the other delegable permissions) |
| Support agent (`$SUPPORT_TOKEN`) | custom role `SUPPORT_AGENT`; gateway forwards `orders:read` but not `orders:manage` |

---

## Public (customer) endpoints

### 1. Checkout

| | |
|---|---|
| Method & path | `POST /api/orders/checkout` |
| Via gateway | `http://localhost:8080/api/orders/checkout` |
| Access | 🛂 gateway rule `orders-place` (`orders:place:own`). The cart and address are always the caller's (userId from `X-User-Id`) |
| Idempotent | **Yes** — `Idempotency-Key` header, scope `CHECKOUT`, 24 h (see §0.3) |

**Request headers**

| Header | Required | Example |
|---|---|---|
| `Authorization` | yes (to the gateway) | `Bearer eyJhbGciOiJSUzI1NiIs…`; reaches order-service as `X-User-*` headers |
| `Idempotency-Key` | yes | `1c8e5a2f-3b4d-4e6f-9a0b-7c8d9e0f1a2b` |
| `Content-Type` | yes | `application/json` |

**Path / query parameters** — none.

**Request body**

```json
{
  "addressId": "6b7c8d9e-0f1a-4b2c-9d3e-4f5a6b7c8d9e",
  "note": "Please call before delivery",
  "couponCode": "SAVE10"
}
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `addressId` | string | yes | UUID of one of the caller's saved addresses |
| `note` | string | no | ≤ 500 characters |
| `couponCode` | string | no | A coupon that fits the cart (§13); otherwise `409 COUPON_NOT_APPLICABLE` and no order |

**Processing flow**

1. Validate header and body. Resolve `CurrentUser` from the gateway's `X-User-*` headers.
2. **Idempotency claim** (`CHECKOUT`, hash of path + body). Replay / `422` / `409 IN_PROGRESS` per §0.3.
3. `GET /internal/carts/{userId}`. No items → abandon claim, `409 CART_EMPTY`.
4. In parallel (`Mono.zip`):
   - `GET /internal/users/{userId}/addresses/{addressId}` → 404 → `404 ADDRESS_NOT_FOUND`.
   - `POST /internal/products/batch` with the cart's product ids (≤ 50, cart limit).
5. Any product **missing** from the batch response or with `purchasable = false` → `409 PRODUCT_NOT_PURCHASABLE` listing every offending product.
6. Build the snapshot with **current** prices: per item `unitPrice = product.price`, `lineTotal = unitPrice × quantity`; `subtotal = Σ lineTotal`; `shippingFee = subtotal >= 499 ? 0.00 : 49.00`; `totalAmount = subtotal - discount + shippingFee`; `itemCount = Σ quantity`. Generate `id` (UUID) and `orderNumber`.
7. **Transaction:** insert `orders` (`PENDING_PAYMENT`, `expires_at = now + 15 min`) + `order_items` (`PENDING`) + history (`null → PENDING_PAYMENT`, `changed_by = userId`, `USER`). Order-number collision → regenerate, max 3 attempts.
8. `POST /internal/inventory/reservations {orderId, items, ttlMinutes: 15}`:
   - **201/200** → continue.
   - **409 `INSUFFICIENT_STOCK`** → transition order to `CANCELLED (OUT_OF_STOCK)` + history; abandon claim; return `409 INSUFFICIENT_STOCK` with `unavailableItems` (product names added from the snapshot).
   - **503 / timeout** → retry **once** (safe: reservations are idempotent by `orderId`). Still failing → `CANCELLED` (reason `NULL`, history reason `INVENTORY_UNAVAILABLE`), abandon claim, return `503`/`504`. If inventory actually created the reservation, its TTL sweeper expires it.
9. Update the order: `reservation_id`, `expires_at = reservation.expiresAt`.
10. `DELETE /internal/carts/{userId}` — **best effort** (errors logged at WARN, ignored).
11. Notify `ORDER_PLACED` to the user (fire-and-forget).
12. **Complete** the idempotency record with `201` + body + `resource_id = orderId`.
13. Return `201 Created`.

**Success response** — `201 Created`

```
Location: /api/orders/7c9e6679-7425-40de-944b-e07fc1f90ae7
X-Correlation-Id: c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11
```

```json
{
  "id": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
  "orderNumber": "ORD-20261014-7KQ2M9",
  "status": "PENDING_PAYMENT",
  "subtotal": 2647.00,
  "shippingFee": 0.00,
  "totalAmount": 2647.00,
  "currency": "INR",
  "itemCount": 3,
  "items": [
    {
      "id": "a1b2c3d4-0001-4e5f-8a9b-0c1d2e3f4a51",
      "productId": "9b2f4c1a-6e3d-4f8a-b1c2-3d4e5f6a7b81",
      "vendorId": "5d1e2f3a-4b5c-4d6e-8f70-819203a4b5c6",
      "sku": "ACME-EB-141",
      "productName": "boAt Airdopes 141",
      "imageUrl": "https://raw.githubusercontent.com/shopmcp/shopmcp-images/main/products/9b2f4c1a/main.jpg",
      "unitPrice": 1299.00,
      "quantity": 1,
      "lineTotal": 1299.00,
      "fulfilmentStatus": "PENDING"
    },
    {
      "id": "a1b2c3d4-0002-4e5f-8a9b-0c1d2e3f4a52",
      "productId": "2c3d4e5f-6a7b-4c8d-9e0f-1a2b3c4d5e62",
      "vendorId": "8e9f0a1b-2c3d-4e5f-a6b7-c8d9e0f1a2b3",
      "sku": "KK-MLT-FL1000",
      "productName": "Milton Thermosteel Flask 1000 ml",
      "imageUrl": "https://raw.githubusercontent.com/shopmcp/shopmcp-images/main/products/2c3d4e5f/main.jpg",
      "unitPrice": 674.00,
      "quantity": 2,
      "lineTotal": 1348.00,
      "fulfilmentStatus": "PENDING"
    }
  ],
  "shippingAddress": {
    "fullName": "Asha Rao",
    "phone": "+919876543210",
    "line1": "12 MG Road",
    "line2": "Apt 4B",
    "city": "Bengaluru",
    "state": "Karnataka",
    "postalCode": "560001",
    "country": "IN"
  },
  "note": "Please call before delivery",
  "expiresAt": "2026-10-14T10:30:30.400Z",
  "createdAt": "2026-10-14T10:15:30.123Z",
  "updatedAt": "2026-10-14T10:15:30.400Z",
  "statusHistory": [
    { "toStatus": "PENDING_PAYMENT", "reason": "Checkout", "changedByRole": "USER", "createdAt": "2026-10-14T10:15:30.123Z" }
  ]
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `IDEMPOTENCY_KEY_MISSING` | No `Idempotency-Key` header |
| 400 | `VALIDATION_FAILED` | Key not a UUID, `addressId` missing / not a UUID, `note` > 500 |
| 404 | `ADDRESS_NOT_FOUND` | Address doesn't exist or isn't the caller's |
| 409 | `CART_EMPTY` | Cart has no items |
| 409 | `PRODUCT_NOT_PURCHASABLE` | A cart product is gone, inactive, its vendor is suspended, or it belongs to the caller's own store (`unpurchasableItems[]`, reason `OWN_PRODUCT`) |
| 409 | `INSUFFICIENT_STOCK` | Inventory can't hold every item (`orderId`, `unavailableItems[]`); the order is `CANCELLED (OUT_OF_STOCK)` |
| 409 | `IDEMPOTENCY_REQUEST_IN_PROGRESS` | Same key is still being processed (`Retry-After: 1`) |
| 422 | `IDEMPOTENCY_KEY_REUSED` | Same key used with a different body |
| 503 | `DOWNSTREAM_UNAVAILABLE` | cart / user / product down, or inventory down after one retry (order `CANCELLED`) |
| 504 | `DOWNSTREAM_TIMEOUT` | Same, by timeout |

Example — insufficient stock:

```json
{
  "type": "https://shopmcp.dev/errors/insufficient-stock",
  "title": "Insufficient stock",
  "status": 409,
  "detail": "Only 1 unit(s) of 'Milton Thermosteel Flask 1000 ml' are available.",
  "instance": "/api/orders/checkout",
  "code": "INSUFFICIENT_STOCK",
  "orderId": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
  "unavailableItems": [
    { "productId": "2c3d4e5f-6a7b-4c8d-9e0f-1a2b3c4d5e62", "productName": "Milton Thermosteel Flask 1000 ml", "requested": 2, "available": 1 }
  ],
  "correlationId": "c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11",
  "timestamp": "2026-10-14T10:15:30.512Z"
}
```

Example — product not purchasable:

```json
{
  "type": "https://shopmcp.dev/errors/product-not-purchasable",
  "title": "Product not purchasable",
  "status": 409,
  "detail": "1 product(s) in your cart can no longer be purchased. Remove them and try again.",
  "code": "PRODUCT_NOT_PURCHASABLE",
  "unpurchasableItems": [
    { "productId": "2c3d4e5f-6a7b-4c8d-9e0f-1a2b3c4d5e62", "reason": "NOT_PURCHASABLE" }
  ]
}
```

**curl example**

```bash
curl -i -X POST http://localhost:8080/api/orders/checkout \
  -H "Authorization: Bearer $TOKEN" \
  -H "Idempotency-Key: 1c8e5a2f-3b4d-4e6f-9a0b-7c8d9e0f1a2b" \
  -H "Content-Type: application/json" \
  -d '{"addressId":"6b7c8d9e-0f1a-4b2c-9d3e-4f5a6b7c8d9e","note":"Please call before delivery"}'
```

---

### 2. Pay for an order

| | |
|---|---|
| Method & path | `POST /api/orders/{orderId}/pay` |
| Via gateway | `http://localhost:8080/api/orders/{orderId}/pay` |
| Access | 🛂 gateway rule `orders-place` (`orders:place:own`), (own) — `findByIdAndUserId`; someone else's order → 404 |
| Idempotent | **Yes** — `Idempotency-Key`, scope `PAY`; the path (orderId) is part of the hash. Downstream key = `"pay:" + orderId + ":" + Idempotency-Key` |

**Request headers** — `Authorization`, `Idempotency-Key` (UUID, **new for every payment attempt**), `Content-Type: application/json`.

**Path parameters**

| Name | Type | Required | Validation |
|---|---|---|---|
| `orderId` | string | yes | UUID |

**Request body**

```json
{ "method": "CARD", "cardToken": "tok_visa" }
```
```json
{ "method": "UPI", "upiId": "asha.rao@okicici" }
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `method` | `CARD` \| `UPI` | yes | |
| `cardToken` | string | if `CARD` | `^tok_[A-Za-z0-9_]{1,60}$` (mock tokens: `tok_visa`, `tok_mastercard`, `tok_fail`, `tok_insufficient`, `tok_slow` — see payment-service) |
| `upiId` | string | if `UPI` | `^[a-zA-Z0-9.\-_]{2,256}@[a-zA-Z]{2,64}$` |

**Processing flow**

1. Validate header and body (`@ValidPaymentDetails` → `400 INVALID_PAYMENT_DETAILS`).
2. **Idempotency claim** (`PAY`). Replay / `422` / `409 IN_PROGRESS` per §0.3.
3. Load `findByIdAndUserId(orderId, userId)` → empty → `404 ORDER_NOT_FOUND`.
4. Status must be `PENDING_PAYMENT` or `PAYMENT_FAILED` → else `409 INVALID_ORDER_STATE`.
5. If `now > expires_at` **and** `payment_status ≠ SUCCEEDED` → `409 ORDER_EXPIRED` (the expiry job will cancel it). (When an earlier attempt already captured money, skip this check and go straight to step 7 so the money is either committed or refunded.)
6. **Acquire the payment lease** — `UPDATE orders SET payment_lock_until = now + 30 s, version = version + 1 WHERE id = ? AND user_id = ? AND status IN ('PENDING_PAYMENT','PAYMENT_FAILED') AND (payment_lock_until IS NULL OR payment_lock_until < now)`. 0 rows → `409 INVALID_ORDER_STATE` ("a payment for this order is already in progress"). This stops double charges from two tabs with different keys and keeps the expiry job and cancel away.
7. `POST /internal/payments {orderId, userId, amount: totalAmount, currency: "INR", method, cardToken, upiId, idempotencyKey: "pay:{orderId}:{key}"}` — **5 s timeout, no automatic retry**.
8. Branch on the result:

| Payment result | Actions | Response | Idempotency |
|---|---|---|---|
| `status: SUCCEEDED` (201, or 200 replay) | (a) save `payment_id`, `payment_status = SUCCEEDED`; (b) `POST …/reservations/{reservationId}/commit` (2 retries); (c) **tx:** `CONFIRMED`, `confirmed_at`, clear lease, history `PENDING_PAYMENT → CONFIRMED`; (d) notify `ORDER_CONFIRMED` (user) + `NEW_ORDER_FOR_VENDOR` (each distinct vendor, `recipientType VENDOR`) | `200` OrderResponse | stored |
| `SUCCEEDED` but commit → `409 RESERVATION_NOT_ACTIVE` / `404` (reservation expired or released) | refund (`"refund:{orderId}"`, full amount, reason `Reservation expired before payment completed`); **tx:** `CANCELLED (PAYMENT_TIMEOUT)`, `payment_status = REFUNDED`, clear lease, history; notify `ORDER_CANCELLED` | `409 ORDER_EXPIRED` | stored |
| `SUCCEEDED` but commit → 503/timeout after retries | keep `PENDING_PAYMENT` with `payment_id` + `SUCCEEDED` saved; clear lease | `503` | **not** stored — client retries with same key → payment replays → commit retried. If the client never returns, `OrderExpiryJob` recovers (commit or refund) |
| `status: FAILED` (201, or 200 replay) | **tx:** `PAYMENT_FAILED`, `payment_id`, `payment_status = FAILED`, clear lease, history (`reason = "Payment declined: CARD_DECLINED"`); notify `PAYMENT_FAILED` | `402 PAYMENT_DECLINED` | stored |
| `400 INVALID_PAYMENT_DETAILS` | clear lease | `400 INVALID_PAYMENT_DETAILS` | not stored |
| 503 / 504 / timeout / circuit open | clear lease; **do not change status** | `503` / `504` | **not stored** |

**Why the 503/504 case is special — the "unknown outcome" problem**

A timeout does **not** mean the charge failed. With `tok_slow`, payment-service takes 6 s; order-service gives up at 5 s, but payment-service still commits a `SUCCEEDED` payment at 6 s. Order-service cannot know which happened. So it:

- leaves the order unchanged and returns `503`/`504` **without storing** the idempotency record;
- the client retries with the **same `Idempotency-Key`** → order-service rebuilds the **same downstream key** `pay:{orderId}:{key}` → payment-service finds the existing payment and returns it with `200` (no second charge) → the flow continues to commit and `CONFIRMED`.

If order-service had stored the `503`, the retry would replay the `503` forever. If the client used a **new** key, payment-service would see a new key and could charge twice. Clients (and the MCP `pay_order` tool) must therefore **reuse the key on 503/504** and use a **new key only after a definitive 402**.

**Success response** — `200 OK` — `OrderResponse` (same shape as checkout) with:

```json
{
  "id": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
  "orderNumber": "ORD-20261014-7KQ2M9",
  "status": "CONFIRMED",
  "totalAmount": 2647.00,
  "currency": "INR",
  "payment": { "paymentId": "4a3b2c1d-9e8f-4a7b-8c6d-5e4f3a2b1c0d", "status": "SUCCEEDED" },
  "confirmedAt": "2026-10-14T10:16:02.510Z",
  "statusHistory": [
    { "toStatus": "PENDING_PAYMENT", "reason": "Checkout", "changedByRole": "USER", "createdAt": "2026-10-14T10:15:30.123Z" },
    { "fromStatus": "PENDING_PAYMENT", "toStatus": "CONFIRMED", "reason": "Payment SUCCEEDED (MOCK-8F3K2L)", "changedByRole": "USER", "createdAt": "2026-10-14T10:16:02.510Z" }
  ]
}
```
(other fields as in #1)

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `IDEMPOTENCY_KEY_MISSING` | Header absent |
| 400 | `VALIDATION_FAILED` | Key or `orderId` not a UUID, `method` missing |
| 400 | `INVALID_PAYMENT_DETAILS` | `CARD` without valid `cardToken`, `UPI` without valid `upiId` |
| 402 | `PAYMENT_DECLINED` | Payment `FAILED`; order now `PAYMENT_FAILED`. Body has `paymentId`, `failureCode` (`CARD_DECLINED`, `INSUFFICIENT_FUNDS`, `UPI_DECLINED`), `failureReason` |
| 404 | `ORDER_NOT_FOUND` | Unknown order or not the caller's |
| 409 | `INVALID_ORDER_STATE` | Order not `PENDING_PAYMENT`/`PAYMENT_FAILED` (e.g. already `CONFIRMED`, `CANCELLED`), or another payment is in progress |
| 409 | `ORDER_EXPIRED` | Paying after `expires_at`, or the reservation expired while paying (payment refunded, order `CANCELLED`) |
| 409 | `IDEMPOTENCY_REQUEST_IN_PROGRESS` | Same key still running |
| 422 | `IDEMPOTENCY_KEY_REUSED` | Same key, different body or different order |
| 503 | `DOWNSTREAM_UNAVAILABLE` | Payment or inventory unavailable. **Retry with the same key** |
| 504 | `DOWNSTREAM_TIMEOUT` | Payment timed out (outcome unknown). **Retry with the same key** |

Example — declined:

```json
{
  "type": "https://shopmcp.dev/errors/payment-declined",
  "title": "Payment declined",
  "status": 402,
  "detail": "Your card was declined. Try another card or UPI before 10:30 UTC.",
  "instance": "/api/orders/7c9e6679-7425-40de-944b-e07fc1f90ae7/pay",
  "code": "PAYMENT_DECLINED",
  "paymentId": "b3c4d5e6-7f80-4a9b-8c1d-2e3f4a5b6c7d",
  "failureCode": "CARD_DECLINED",
  "failureReason": "Your card was declined.",
  "correlationId": "5e1f0a2b-…",
  "timestamp": "2026-10-14T10:16:01.204Z"
}
```

**curl example**

```bash
curl -i -X POST http://localhost:8080/api/orders/7c9e6679-7425-40de-944b-e07fc1f90ae7/pay \
  -H "Authorization: Bearer $TOKEN" \
  -H "Idempotency-Key: 2d9f6b3a-4c5e-4f70-8b1c-8d9e0f1a2b3c" \
  -H "Content-Type: application/json" \
  -d '{"method":"CARD","cardToken":"tok_visa"}'
```

---

### 3. List orders

| | |
|---|---|
| Method & path | `GET /api/orders` |
| Via gateway | `http://localhost:8080/api/orders` |
| Access | 🛂 gateway rule `orders-read` (`orders:read` or `orders:read:own`). **Scope:** `orders:read` → all orders; otherwise own orders only (`WHERE user_id = :callerId`) |
| Idempotent | yes (read) |

**Request headers** — `Authorization` to the gateway, which forwards `X-User-Id` and `X-User-Permissions`.

**Query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `status` | `OrderStatus` | no | all | one of the 7 values |
| `userId` | string | no | — | UUID. **Needs `orders:read`** |
| `vendorId` | string | no | — | UUID. Orders containing ≥ 1 item of this vendor. **Needs `orders:read`** |
| `from` | ISO-8601 instant | no | — | `created_at >= from`. **Needs `orders:read`** |
| `to` | ISO-8601 instant | no | — | `created_at < to`; `from < to`. **Needs `orders:read`** |
| `page` | int | no | 0 | ≥ 0 |
| `size` | int | no | 20 | 1–100 |
| `sort` | string | no | `createdAt,desc` | `createdAt` or `totalAmount`, `asc`/`desc` |

**Request body** — none.

**Processing flow**

1. Validate every parameter (enum, UUIDs, instants, `from < to`, paging, sort whitelist `createdAt → created_at`, `totalAmount → total_amount`), resolve the caller from `X-User-Id` and the forwarded `X-User-Permissions`.
2. **With `orders:read`** (`OrderQueryService.search`): `OrderRepository.search(OrderSearchCriteria)` builds a parameterised query from the filters (`vendorId` matches orders containing that vendor's items), zipped with `countMatching`. Mapped with `OrderMapper.toFullSummary`.
3. **Without `orders:read`** (`OrderQueryService.listForUser`): any of `userId`, `vendorId`, `from`, `to` → `400 VALIDATION_FAILED` on that field ("filter requires the orders:read permission"). Otherwise `Mono.zip(findByUser(userId, status, …), countByUser(…))`, mapped with `OrderMapper.toSummary`.
4. Both views use the same `PageResponse<OrderSummaryResponse>`. The own view leaves `userId`, `cancellationReason` and `updatedAt` null, so they are omitted from the JSON (`non_null`).

**Success response** — `200 OK`, own view (`$TOKEN`)

```json
{
  "content": [
    {
      "id": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
      "orderNumber": "ORD-20261014-7KQ2M9",
      "status": "CONFIRMED",
      "totalAmount": 2647.00,
      "currency": "INR",
      "itemCount": 3,
      "firstItemName": "boAt Airdopes 141",
      "firstItemImageUrl": "https://raw.githubusercontent.com/shopmcp/shopmcp-images/main/products/9b2f4c1a/main.jpg",
      "expiresAt": "2026-10-14T10:30:30.400Z",
      "createdAt": "2026-10-14T10:15:30.123Z"
    }
  ],
  "page": 0, "size": 20, "totalElements": 1, "totalPages": 1, "first": true, "last": true
}
```

Full view (`$ADMIN_TOKEN` / `$SUPPORT_TOKEN`, `orders:read`) — the same fields plus:

```json
{
  "content": [
    {
      "id": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
      "userId": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22",
      "status": "PENDING_PAYMENT",
      "updatedAt": "2026-10-14T10:15:30.400Z"
    }
  ]
}
```

**Error responses** — `400 VALIDATION_FAILED` (bad `status`, UUID, dates, `size`, `sort`, or a staff-only filter without `orders:read`), `401`, `403 FORBIDDEN` (gateway: neither `orders:read` nor `orders:read:own`).

**curl examples**

```bash
curl -s "http://localhost:8080/api/orders?status=CONFIRMED&page=0&size=10" \
  -H "Authorization: Bearer $TOKEN"

curl -s "http://localhost:8080/api/orders?status=PENDING_PAYMENT&from=2026-10-14T00:00:00Z&to=2026-10-15T00:00:00Z&sort=totalAmount,desc" \
  -H "Authorization: Bearer $ADMIN_TOKEN"
```

---

### 4. Get an order

| | |
|---|---|
| Method & path | `GET /api/orders/{orderId}` |
| Via gateway | `http://localhost:8080/api/orders/{orderId}` |
| Access | 🛂 gateway rule `orders-read` (`orders:read` or `orders:read:own`). **Scope:** `orders:read` → any order (`OrderQueryService.getAny`); otherwise own only (`getForUser`) |
| Idempotent | yes (read) |

**Request headers** — `Authorization`.

**Path parameters** — `orderId` (UUID, required).

**Request body** — none.

**Processing flow**

1. **With `orders:read`:** `findById(orderId)`; **otherwise** `findById(orderId)` filtered by `user_id = :callerId`. Empty → `404 ORDER_NOT_FOUND` (someone else's order is never `403`).
2. Load items and the full history.
3. Map to `OrderResponse`: `OrderMapper.toFullResponse` with `orders:read` (adds `userId`, `reservationId`, `changedBy` in history), `OrderMapper.toResponse` otherwise (those fields null and omitted). `payment` comes from the stored `payment_id` + `payment_status` (no call to payment-service). Full payment details (brand, last 4) are at `GET /api/payments?orderId=` on payment-service.

**Success response** — `200 OK` — `OrderResponse`, own view (example: order `PARTIALLY_SHIPPED`):

```json
{
  "id": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
  "orderNumber": "ORD-20261014-7KQ2M9",
  "status": "PARTIALLY_SHIPPED",
  "subtotal": 2647.00, "shippingFee": 0.00, "totalAmount": 2647.00, "currency": "INR", "itemCount": 3,
  "items": [
    { "id": "a1b2c3d4-0001-4e5f-8a9b-0c1d2e3f4a51", "productName": "boAt Airdopes 141", "sku": "ACME-EB-141",
      "unitPrice": 1299.00, "quantity": 1, "lineTotal": 1299.00, "fulfilmentStatus": "SHIPPED",
      "carrier": "Delhivery", "trackingNumber": "DLV4839201776IN", "shippedAt": "2026-10-15T06:40:11.004Z",
      "productId": "9b2f4c1a-6e3d-4f8a-b1c2-3d4e5f6a7b81", "vendorId": "5d1e2f3a-4b5c-4d6e-8f70-819203a4b5c6" },
    { "id": "a1b2c3d4-0002-4e5f-8a9b-0c1d2e3f4a52", "productName": "Milton Thermosteel Flask 1000 ml", "sku": "KK-MLT-FL1000",
      "unitPrice": 674.00, "quantity": 2, "lineTotal": 1348.00, "fulfilmentStatus": "PENDING",
      "productId": "2c3d4e5f-6a7b-4c8d-9e0f-1a2b3c4d5e62", "vendorId": "8e9f0a1b-2c3d-4e5f-a6b7-c8d9e0f1a2b3" }
  ],
  "shippingAddress": { "fullName": "Asha Rao", "phone": "+919876543210", "line1": "12 MG Road", "line2": "Apt 4B",
                       "city": "Bengaluru", "state": "Karnataka", "postalCode": "560001", "country": "IN" },
  "payment": { "paymentId": "4a3b2c1d-9e8f-4a7b-8c6d-5e4f3a2b1c0d", "status": "SUCCEEDED" },
  "note": "Please call before delivery",
  "expiresAt": "2026-10-14T10:30:30.400Z",
  "confirmedAt": "2026-10-14T10:16:02.510Z",
  "createdAt": "2026-10-14T10:15:30.123Z",
  "updatedAt": "2026-10-15T06:40:11.004Z",
  "statusHistory": [
    { "toStatus": "PENDING_PAYMENT", "reason": "Checkout", "changedByRole": "USER", "createdAt": "2026-10-14T10:15:30.123Z" },
    { "fromStatus": "PENDING_PAYMENT", "toStatus": "CONFIRMED", "reason": "Payment SUCCEEDED (MOCK-8F3K2L)", "changedByRole": "USER", "createdAt": "2026-10-14T10:16:02.510Z" },
    { "fromStatus": "CONFIRMED", "toStatus": "PARTIALLY_SHIPPED", "reason": "Item ACME-EB-141 shipped via Delhivery", "changedByRole": "VENDOR", "createdAt": "2026-10-15T06:40:11.004Z" }
  ]
}
```

Full view (`orders:read`) — the same document plus:

```json
{
  "userId": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22",
  "reservationId": "0f8e7d6c-5b4a-4392-8170-6f5e4d3c2b1a",
  "statusHistory": [
    { "toStatus": "PENDING_PAYMENT", "reason": "Checkout", "changedBy": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22", "changedByRole": "USER", "createdAt": "2026-10-14T10:15:30.123Z" },
    { "fromStatus": "PENDING_PAYMENT", "toStatus": "CONFIRMED", "reason": "Payment SUCCEEDED (MOCK-8F3K2L)", "changedBy": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22", "changedByRole": "USER", "createdAt": "2026-10-14T10:16:02.510Z" }
  ]
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | `orderId` not a UUID |
| 403 | `FORBIDDEN` | Gateway: neither `orders:read` nor `orders:read:own` |
| 404 | `ORDER_NOT_FOUND` | Unknown, or (without `orders:read`) another user's order |

**curl examples**

```bash
curl -s http://localhost:8080/api/orders/7c9e6679-7425-40de-944b-e07fc1f90ae7 \
  -H "Authorization: Bearer $TOKEN"

curl -s http://localhost:8080/api/orders/7c9e6679-7425-40de-944b-e07fc1f90ae7 \
  -H "Authorization: Bearer $SUPPORT_TOKEN"
```

---

### 5. Cancel an order

| | |
|---|---|
| Method & path | `POST /api/orders/{orderId}/cancel` |
| Via gateway | `http://localhost:8080/api/orders/{orderId}/cancel` |
| Access | 🛂 gateway rule `orders-cancel` (`orders:manage` or `orders:cancel:own`). **Scope:** `orders:manage` → any order (`OrderCancellationService.cancelAny`); otherwise own only (`cancelByUser`) |
| Idempotent | Effectively yes: cancelling a `CANCELLED` order returns `409 INVALID_ORDER_STATE` with no side effects; downstream calls are idempotent (release by id, refund by `refund:{orderId}`, returns by `orderId+productId`) |

**Request headers** — `Authorization`, `Content-Type: application/json` (body optional).

**Path parameters** — `orderId` (UUID).

**Request body** — `CancelOrderRequest`, one record for both scopes

```json
{ "reason": "Ordered by mistake" }
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `reason` | string | own cancel: no (body optional, default `"Order cancelled by customer"`); with `orders:manage`: **yes** | ≤ 255 (Bean Validation). With `orders:manage` the service also requires it to be non-blank and ≥ 5 characters (`400 VALIDATION_FAILED`, field `reason`). Stored in history |

**Processing flow**

1. **With `orders:manage`:** validate `reason` (non-blank, 5–255), then `findById` (no ownership filter); `cancellation_reason = ADMIN_CANCELLED`, history `changed_by = callerUserId`, `changed_by_role = ADMIN`, response mapped with the full view. **Otherwise:** `findById` filtered by `user_id = :callerId` → `404 ORDER_NOT_FOUND`; `cancellation_reason = USER_REQUESTED`, `changed_by_role = USER`, own view. Both scopes then share the same state rules below.
2. **Unpaid** (`PENDING_PAYMENT` / `PAYMENT_FAILED`):
   1. Pre-checks on the loaded row: payment lease held (`payment_lock_until > now`) → `409 INVALID_ORDER_STATE` ("payment in progress"); `payment_status = SUCCEEDED` (money captured, confirmation pending) → `409 INVALID_ORDER_STATE` ("payment is being finalised, try again shortly"; the pay retry or the expiry job resolves it).
   2. `POST …/reservations/{reservationId}/release` **first**:
      - `200` (`RELEASED`, or already `RELEASED`/`EXPIRED`) or `404 RESERVATION_NOT_FOUND` → continue.
      - **`409 RESERVATION_NOT_ACTIVE`** → the reservation is `COMMITTED`: a payment won the race. **Do not cancel.** Re-read the order and return `409 INVALID_ORDER_STATE` with its current status (if it is now `CONFIRMED`, the user can cancel again to get a refund).
      - `503` / timeout → return `503`/`504`; the order is unchanged and the call is safe to retry.
   3. `cancelIfUnpaid`: `UPDATE orders SET status='CANCELLED', cancellation_reason='USER_REQUESTED', cancelled_at=now, version=version+1 WHERE id=? AND version=? AND status IN ('PENDING_PAYMENT','PAYMENT_FAILED') AND (payment_lock_until IS NULL OR payment_lock_until < now)` + items `CANCELLED` + history, one transaction. 0 rows → a `/pay` grabbed the lease in between; its commit will fail on the released reservation and it refunds + cancels the order itself → return `409 INVALID_ORDER_STATE`.
3. **Confirmed, nothing shipped** (`CONFIRMED`, every item `PENDING` or already `CANCELLED`):
   1. **Lock items, tx:** bump order `version` (`WHERE version = ? AND status = 'CONFIRMED'`) and `UPDATE order_items SET fulfilment_status='CANCELLED' WHERE order_id=? AND fulfilment_status='PENDING'`. From now on a vendor's ship attempt finds no `PENDING` item and gets `409`. Lost race → reload → `409 INVALID_ORDER_STATE`.
   2. `POST /internal/payments/{paymentId}/refunds {amount: totalAmount, reason, idempotencyKey: "refund:{orderId}"}` — `reason` is mandatory at payment-service, so send the user's reason or the default `"Order cancelled by customer"` (with `orders:manage`: the caller's required reason). Failure (503/504) → **compensate**: restore items `CANCELLED → PENDING`, return `503`/`504` (order stays `CONFIRMED`).
   3. `POST /internal/inventory/returns {orderId, items}` — every item with its full quantity (the reservation was `COMMITTED` at confirmation, which `/returns` requires). Replay-safe per `orderId+productId`, so a retried cancel can call it again. Retries (2) only on 503/timeout. `404 RESERVATION_NOT_FOUND`, `409 RESERVATION_NOT_ACTIVE` or `400 VALIDATION_FAILED`, or 503 after retries → log ERROR + `order_compensation_failures_total{step="stock_return"}` and continue (money is already back; stock is fixed manually by the vendor/admin).
   4. **tx:** `CANCELLED (USER_REQUESTED or ADMIN_CANCELLED)`, `cancelled_at`, `payment_status = REFUNDED`, history.
4. Any other status (`PARTIALLY_SHIPPED`, `SHIPPED`, `DELIVERED`, `CANCELLED`, or `CONFIRMED` with a shipped item) → `409 INVALID_ORDER_STATE`.
5. Notify `ORDER_CANCELLED` to the user, and to each vendor if the order had been confirmed.
6. Return `200` with the updated `OrderResponse` (own view, or full view with `orders:manage`).

**Success response** — `200 OK` (own cancel; with `orders:manage` the body also carries `userId`, `reservationId`, `changedBy` and `"cancellationReason": "ADMIN_CANCELLED"`)

```json
{
  "id": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
  "orderNumber": "ORD-20261014-7KQ2M9",
  "status": "CANCELLED",
  "cancellationReason": "USER_REQUESTED",
  "totalAmount": 2647.00,
  "currency": "INR",
  "payment": { "paymentId": "4a3b2c1d-9e8f-4a7b-8c6d-5e4f3a2b1c0d", "status": "REFUNDED" },
  "cancelledAt": "2026-10-14T12:02:44.870Z",
  "items": [
    { "id": "a1b2c3d4-0001-4e5f-8a9b-0c1d2e3f4a51", "productName": "boAt Airdopes 141", "fulfilmentStatus": "CANCELLED", "quantity": 1, "unitPrice": 1299.00, "lineTotal": 1299.00 },
    { "id": "a1b2c3d4-0002-4e5f-8a9b-0c1d2e3f4a52", "productName": "Milton Thermosteel Flask 1000 ml", "fulfilmentStatus": "CANCELLED", "quantity": 2, "unitPrice": 674.00, "lineTotal": 1348.00 }
  ]
}
```
(other fields as in #4)

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | `reason` > 255, bad UUID; with `orders:manage`: `reason` missing, blank or shorter than 5 |
| 403 | `FORBIDDEN` | Gateway: neither `orders:manage` nor `orders:cancel:own` |
| 404 | `ORDER_NOT_FOUND` | Unknown, or (without `orders:manage`) not own |
| 409 | `INVALID_ORDER_STATE` | Already shipped (fully or partly), delivered, cancelled, payment in progress or being finalised, reservation already committed (payment won the race), or concurrent change |
| 503 | `DOWNSTREAM_UNAVAILABLE` | Release (unpaid) or refund (confirmed) failed — order unchanged, safe to retry |
| 504 | `DOWNSTREAM_TIMEOUT` | Refund timed out (order unchanged, safe to retry — same refund key) |

**curl example**

```bash
curl -i -X POST http://localhost:8080/api/orders/7c9e6679-7425-40de-944b-e07fc1f90ae7/cancel \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"reason":"Ordered by mistake"}'

curl -i -X POST http://localhost:8080/api/orders/7c9e6679-7425-40de-944b-e07fc1f90ae7/cancel \
  -H "Authorization: Bearer $ADMIN_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"reason":"Customer reported fraudulent use of their account"}'
```

---

## Fulfilment endpoints

A **fulfilment** is one order line that a shop must ship. Its id is the order item id (UUID v4), so `fulfilmentId` = `items[].id` of `GET /api/orders/{orderId}`. Fulfilments exist only for paid orders (`confirmedAt` set). They are read from the Firestore `fulfilments` projection, which `OrderRepository` writes in the same transaction as the order ([01-entities §3a](01-entities-and-er-diagram.md#3a-fulfilments-firestore-read-projection)).

There is no role in the path. The forwarded permissions pick the scope:

| Caller holds | Sees | Filters | `userId` (buyer) |
|---|---|---|---|
| `orders:read` | lines of **every** shop | `vendorId`, `orderId`, `status`, `from`, `to` | yes |
| otherwise (`store:manage`, shop owner) | only lines of the caller's **own shop** | `orderId`, `status`, `from`, `to`; `vendorId` → `400 VALIDATION_FAILED` | no |

**Own shop** is resolved exactly like before: `StoreContextService.requireOwnStoreId(callerId)` → `GET /internal/vendors/by-user/{userId}` (cached 60 s). `404 VENDOR_NOT_FOUND` or `status ≠ APPROVED` → **`403 VENDOR_NOT_ACTIVE`**. A line of another shop is reported as `404 FULFILMENT_NOT_FOUND`, never `403`. A shop owner is also a customer: their own purchases stay under `GET /api/orders`.

| Gateway rule | Admits | Permissions (any of) |
|---|---|---|
| `fulfilments-read` | `GET /api/fulfilments`, `GET /api/fulfilments/*` | `orders:read`, `store:manage` |
| `fulfilments-ship` | `POST /api/fulfilments/*/ship` | `store:manage` |

**`FulfilmentResponse`** (null fields omitted)

| Field | Type | Notes |
|---|---|---|
| `id` | UUID | Fulfilment id = order item id |
| `orderId`, `orderNumber` | string | Parent order |
| `orderStatus` | `OrderStatus` | Current status of the whole order |
| `placedAt` | instant | Order creation time; sort key and `from` / `to` filter |
| `confirmedAt` | instant | Payment time |
| `vendorId` | UUID | Owning shop |
| `userId` | UUID | Buyer. **`orders:read` view only** |
| `productId`, `productName`, `imageUrl`, `sku` | string | Line snapshot from checkout |
| `quantity`, `unitPrice`, `lineTotal`, `currency` | number / string | Line money only, never the order total |
| `status` | `FulfilmentStatus` | `PENDING`, `SHIPPED`, `DELIVERED`, `CANCELLED` |
| `carrier`, `trackingNumber`, `shippedAt`, `deliveredAt` | string / instant | Set once shipped / delivered |
| `shippingAddress` | object | Address snapshot needed to ship |

### 6. List fulfilments

| | |
|---|---|
| Method & path | `GET /api/fulfilments` |
| Via gateway | `http://localhost:8080/api/fulfilments` |
| Access | 🛂 gateway rule `fulfilments-read` (`orders:read` or `store:manage`) (scoped) |
| Idempotent | yes (read) |

**Query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `vendorId` | UUID | no | — | **`orders:read` only**, otherwise `400 VALIDATION_FAILED` on `vendorId` |
| `orderId` | UUID | no | — | Lines of one order |
| `status` | `FulfilmentStatus` | no | all | `PENDING`, `SHIPPED`, `DELIVERED`, `CANCELLED` (the line status) |
| `from` | ISO-8601 instant | no | — | `placedAt >= from` |
| `to` | ISO-8601 instant | no | — | `placedAt < to`; must be after `from` |
| `page` | int | no | 0 | ≥ 0 |
| `size` | int | no | 20 | 1–100 |

Sort is fixed to `placedAt,desc` (ties broken by document id).

**Processing flow**

1. Parse and validate the query parameters (bad UUID, unknown status, bad instant, `to <= from` → `400`).
2. With `orders:read`: search `fulfilments` with the given filters.
3. Otherwise: `vendorId` given → `400`; resolve own shop (`403 VENDOR_NOT_ACTIVE`); search with `vendorId = ownShop` plus the other filters.
4. `Mono.zip(search, count)` → `PageResponse<FulfilmentResponse>`.

**Success response** — `200 OK` (shop-owner view)

```json
{
  "content": [
    {
      "id": "a1b2c3d4-0001-4e5f-8a9b-0c1d2e3f4a51",
      "orderId": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
      "orderNumber": "ORD-20261014-7KQ2M9",
      "orderStatus": "CONFIRMED",
      "placedAt": "2026-10-14T10:15:30.123Z",
      "confirmedAt": "2026-10-14T10:16:02.510Z",
      "vendorId": "5d1e2f3a-4b5c-4d6e-8f70-819203a4b5c6",
      "productId": "9b2f4c1a-6e3d-4f8a-b1c2-3d4e5f6a7b81",
      "productName": "boAt Airdopes 141",
      "imageUrl": "https://images.example/ACME-EB-141.jpg",
      "sku": "ACME-EB-141",
      "quantity": 1,
      "unitPrice": 1299.00,
      "lineTotal": 1299.00,
      "currency": "INR",
      "status": "PENDING",
      "shippingAddress": { "fullName": "Asha Rao", "phone": "+919876543210", "line1": "12 MG Road", "line2": "Apt 4B",
                           "city": "Bengaluru", "state": "Karnataka", "postalCode": "560001", "country": "IN" }
    }
  ],
  "page": 0, "size": 20, "totalElements": 1, "totalPages": 1, "first": true, "last": true
}
```

The Kitchen Kart flask in the same order is **not** visible to Acme Audio, and neither is the ₹2,647 order total. With `orders:read` both lines are listed and each carries `"userId": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22"`.

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Bad `vendorId` / `orderId` UUID, unknown `status`, bad `from` / `to`, `to <= from`, `size`; `vendorId` without `orders:read` |
| 403 | `FORBIDDEN` | Gateway: caller holds neither `orders:read` nor `store:manage` |
| 403 | `VENDOR_NOT_ACTIVE` | No `orders:read` and the caller's shop is missing, `PENDING`, `REJECTED` or `SUSPENDED` |
| 503 | `DOWNSTREAM_UNAVAILABLE` | vendor-service down and no cached entry |

**curl examples**

```bash
curl -s "http://localhost:8080/api/fulfilments?status=PENDING&page=0&size=20" \
  -H "Authorization: Bearer $VENDOR_TOKEN"

curl -s "http://localhost:8080/api/fulfilments?vendorId=5d1e2f3a-4b5c-4d6e-8f70-819203a4b5c6&status=SHIPPED&from=2026-10-01T00:00:00Z&to=2026-11-01T00:00:00Z" \
  -H "Authorization: Bearer $SUPPORT_TOKEN"
```

---

### 7. Get a fulfilment

| | |
|---|---|
| Method & path | `GET /api/fulfilments/{fulfilmentId}` |
| Via gateway | `http://localhost:8080/api/fulfilments/{fulfilmentId}` |
| Access | 🛂 gateway rule `fulfilments-read` (`orders:read` or `store:manage`) (scoped) |
| Idempotent | yes (read) |

**Path parameters** — `fulfilmentId` (UUID).

**Processing flow**

1. With `orders:read`: `fulfilments/{fulfilmentId}` → full view; missing → `404`.
2. Otherwise: resolve own shop (`403 VENDOR_NOT_ACTIVE`), read the document, and keep it only if `vendorId = ownShop`; else `404 FULFILMENT_NOT_FOUND` (don't reveal that the line exists).

**Success response** — `200 OK` — one `FulfilmentResponse` (same shape as an element of #6).

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Bad UUID (`fulfilmentId`) |
| 403 | `FORBIDDEN` / `VENDOR_NOT_ACTIVE` | As in #6 |
| 404 | `FULFILMENT_NOT_FOUND` | Unknown id, line of an unpaid order, or (without `orders:read`) a line of another shop |

**curl example**

```bash
curl -s http://localhost:8080/api/fulfilments/a1b2c3d4-0001-4e5f-8a9b-0c1d2e3f4a51 \
  -H "Authorization: Bearer $VENDOR_TOKEN"
```

---

### 8. Ship a fulfilment

| | |
|---|---|
| Method & path | `POST /api/fulfilments/{fulfilmentId}/ship` |
| Via gateway | `http://localhost:8080/api/fulfilments/{fulfilmentId}/ship` |
| Access | 🛂 gateway rule `fulfilments-ship` (`store:manage`); **owner of the line only**. Staff cannot ship (the gateway stops `orders:read` / `orders:manage` alone, and order-service still requires an own shop) |
| Idempotent | No. Shipping an already shipped line → `409 INVALID_ORDER_STATE` (no change) |

**Request headers** — `Authorization`, `Content-Type: application/json`.

**Path parameters** — `fulfilmentId` (UUID).

**Request body**

```json
{ "carrier": "Delhivery", "trackingNumber": "DLV4839201776IN" }
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `carrier` | string | yes | 1–50 chars |
| `trackingNumber` | string | yes | 5–50 chars, `[A-Za-z0-9-]` |

**Processing flow**

1. Resolve own shop (`403 VENDOR_NOT_ACTIVE`).
2. Read `fulfilments/{fulfilmentId}`; missing or `vendorId ≠ ownShop` → `404 FULFILMENT_NOT_FOUND`.
3. `OrderRepository.update(orderId, …)` in one Firestore transaction:
   1. Find the line in the order and check it still belongs to the shop (else `404`).
   2. Order status must be `CONFIRMED` or `PARTIALLY_SHIPPED`, and the line `PENDING` → else `409 INVALID_ORDER_STATE`.
   3. Line → `SHIPPED` with carrier, tracking number, `shippedAt = now`.
   4. `deriveStatus`: every non-`CANCELLED` line shipped → `SHIPPED` (set `shippedAt`), else `PARTIALLY_SHIPPED`. If the status changed, append a history entry (`changedBy = owner's userId`, role `VENDOR`, reason `Item ACME-EB-141 shipped via Delhivery`).
   5. Write the order and refresh every `fulfilments` document of the order.
4. Notify `ORDER_SHIPPED` to the buyer (product name, carrier, tracking number).
5. Return `200` with the shipped line (shop-owner view).

**Success response** — `200 OK`

```json
{
  "id": "a1b2c3d4-0001-4e5f-8a9b-0c1d2e3f4a51",
  "orderId": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
  "orderNumber": "ORD-20261014-7KQ2M9",
  "orderStatus": "PARTIALLY_SHIPPED",
  "placedAt": "2026-10-14T10:15:30.123Z",
  "confirmedAt": "2026-10-14T10:16:02.510Z",
  "vendorId": "5d1e2f3a-4b5c-4d6e-8f70-819203a4b5c6",
  "productId": "9b2f4c1a-6e3d-4f8a-b1c2-3d4e5f6a7b81",
  "productName": "boAt Airdopes 141",
  "sku": "ACME-EB-141",
  "quantity": 1, "unitPrice": 1299.00, "lineTotal": 1299.00, "currency": "INR",
  "status": "SHIPPED",
  "carrier": "Delhivery",
  "trackingNumber": "DLV4839201776IN",
  "shippedAt": "2026-10-15T06:40:11.004Z",
  "shippingAddress": { "fullName": "Asha Rao", "phone": "+919876543210", "line1": "12 MG Road", "line2": "Apt 4B",
                       "city": "Bengaluru", "state": "Karnataka", "postalCode": "560001", "country": "IN" }
}
```

`orderStatus` is `PARTIALLY_SHIPPED` because Kitchen Kart's line is still `PENDING`. When Kitchen Kart ships its line, the order becomes `SHIPPED`.

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Missing `carrier` / `trackingNumber`, bad format, bad UUID |
| 403 | `FORBIDDEN` | Gateway: caller lacks `store:manage` (gateway rule `fulfilments-ship`) |
| 403 | `VENDOR_NOT_ACTIVE` | Caller has no `APPROVED` shop |
| 404 | `FULFILMENT_NOT_FOUND` | Unknown id, line of an unpaid order, or a line of another shop |
| 409 | `INVALID_ORDER_STATE` | Order not `CONFIRMED`/`PARTIALLY_SHIPPED` (cancelled, delivered), or line not `PENDING` |

**curl example**

```bash
curl -i -X POST http://localhost:8080/api/fulfilments/a1b2c3d4-0001-4e5f-8a9b-0c1d2e3f4a51/ship \
  -H "Authorization: Bearer $VENDOR_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"carrier":"Delhivery","trackingNumber":"DLV4839201776IN"}'
```

---

## Staff endpoints

> **Audit:** staff writes (#5 with `orders:manage`, #9) record `changed_by = <caller userId>` and `changed_by_role = ADMIN`. In `order_status_history`, `ADMIN` means "acted while holding `orders:manage`" (system `ADMIN` **or** a custom role such as `ORDER_MANAGER`); `changed_by` identifies the person.

### 9. Mark delivered

| | |
|---|---|
| Method & path | `POST /api/orders/{orderId}/deliver` |
| Via gateway | `http://localhost:8080/api/orders/{orderId}/deliver` |
| Access | 🛂 gateway rule `orders-deliver` (`orders:manage`) |
| Idempotent | No. A second call on a `DELIVERED` order → `409 INVALID_ORDER_STATE` (no change) |

**Request headers** — `Authorization`. **Path parameters** — `orderId` (UUID). **Request body** — none.

**Processing flow**

1. `findById` → `404 ORDER_NOT_FOUND`.
2. `OrderStateMachine.requireTransition(order, DELIVERED)` — only from `SHIPPED`, else `409 INVALID_ORDER_STATE`.
3. **Transaction:** every `SHIPPED` item → `DELIVERED` (`delivered_at = now`); order `DELIVERED`, `delivered_at`; history (`changed_by = callerUserId`, `changed_by_role = ADMIN`).
4. Notify `ORDER_DELIVERED` to the buyer.
5. Return `200` `OrderResponse` (full view).

**Success response** — `200 OK` — `OrderResponse` (full view) with `"status": "DELIVERED"`, `"deliveredAt": "2026-10-17T09:12:45.300Z"`, every non-cancelled item `"fulfilmentStatus": "DELIVERED"`.

**Error responses**

| Status | Code | When |
|---|---|---|
| 403 | `FORBIDDEN` | Gateway: caller lacks `orders:manage` (e.g. `SUPPORT_AGENT` with `orders:read` only) |
| 404 | `ORDER_NOT_FOUND` | Unknown order |
| 409 | `INVALID_ORDER_STATE` | Order not `SHIPPED` (e.g. `PARTIALLY_SHIPPED`, `DELIVERED`, `CANCELLED`), or concurrent update |

**curl example**

```bash
curl -i -X POST http://localhost:8080/api/orders/7c9e6679-7425-40de-944b-e07fc1f90ae7/deliver \
  -H "Authorization: Bearer $ADMIN_TOKEN"
```

---

## Dashboard endpoints

### 10. Store dashboard

`GET /api/dashboard/store?from=&to=` needs `store:manage` and an `APPROVED` store. `from` and `to` are ISO-8601 instants; the default is the last 30 days.

The response holds `store`, `period`, `products` (total, active, inactive), `stock` (products, lowStock, outOfStock), `sales` (currency, orderLines, unitsSold, revenue, `byStatus[]`), `waitingToShip` and `unavailableSections[]`. The period applies to sales only. Cancelled lines appear in `byStatus` but not in the sales totals. If product-service or inventory-service is down, its section is `null` and is named in `unavailableSections`.

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | `from` or `to` is malformed, or `to` is not after `from` |
| 403 | `VENDOR_NOT_ACTIVE` | The caller's store is not `APPROVED` (at most 60 s after a suspension) |

### 11. Platform dashboard

`GET /api/dashboard/platform?from=&to=` needs at least one of `users:read`, `vendors:read`, `products:read`, `inventory:read`, `orders:read`. Each section (`users`, `vendors`, `products`, `stock`, `orders` by status, `sales`) is filled only when the caller holds its read permission. `createdInPeriod`, `appliedInPeriod` and `sales` follow the period. Unavailable services are reported in `unavailableSections` as above.

### 12. Dashboard search

`POST /api/dashboard/search` searches one type per call and returns the usual page object.

| Field | ORDERS (`orders:read`) | USERS (`users:read`) | VENDORS (`vendors:read`) |
|---|---|---|---|
| `type` | required | required | required |
| `q` | not allowed | name or email | store name |
| `status` | order status | `ACTIVE`, `DISABLED` | `PENDING`, `APPROVED`, `REJECTED`, `SUSPENDED` |
| `role` | not allowed | role name | not allowed |
| `userId`, `vendorId` | allowed | not allowed | not allowed |
| `from`, `to` | order date | sign-up date | application date |
| `page`, `size`, `sort` | allowed, `size` 1–100 | allowed; with a date range only `createdAt` | allowed; with a date range only `createdAt` |

A filter that does not fit the type gives `400 VALIDATION_FAILED`. A missing read permission gives `403 FORBIDDEN`.

```bash
curl -s -X POST http://localhost:8080/api/dashboard/search \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"type":"VENDORS","status":"PENDING","page":0,"size":20}'
```

## Coupon endpoints

### 13. Manage coupons

`POST /api/coupons`, `GET /api/coupons?active=&page=&size=`, `GET /api/coupons/{code}`, `PUT /api/coupons/{code}`. All need `coupons:manage`.

```json
{ "code": "SAVE10", "description": "10% off", "type": "PERCENT", "value": 10, "maxDiscount": 200,
  "minSubtotal": 1000, "startsAt": "2026-12-24T00:00:00Z", "expiresAt": "2026-12-31T18:30:00Z",
  "usageLimit": 500, "perUserLimit": 1, "active": true }
```

| Field | Required | Rules |
|---|---|---|
| `code` | on create | 3–30 letters, digits, `-` or `_`. Cannot change; ignored by `PUT` |
| `type`, `value` | yes | `PERCENT` (≤ 100) or `FIXED` (an amount) |
| `expiresAt` | yes | after `startsAt` |
| `maxDiscount`, `minSubtotal`, `usageLimit` | no | no limit when left out |
| `perUserLimit` | no | default 1 |
| `active` | no | default `true` |

`PUT` replaces every field, so send the ones you want to keep. The response adds `usedCount`. Errors: `409 COUPON_ALREADY_EXISTS`, `404 COUPON_NOT_FOUND`.

### 14. Preview a coupon

`POST /api/coupons/preview {"code": "SAVE10"}` → `{code, description, subtotal, discount, shippingFee, totalAmount, currency}` for the caller's current cart. Nothing is reserved. A coupon that does not fit → `409 COUPON_NOT_APPLICABLE` with `reason`.

## Return endpoints

### 15–18. Returns

| Step | Call | Notes |
|---|---|---|
| Ask | `POST /api/returns {"orderId","itemId","quantity","reason","comment"}` → `201` | `reason`: `DAMAGED`, `WRONG_ITEM`, `NOT_AS_DESCRIBED`, `NO_LONGER_NEEDED`, `OTHER` |
| List | `GET /api/returns?scope=MINE\|MY_STORE\|ALL&vendorId=&status=` | default `MINE`; `ALL` and `vendorId` need `orders:read`. A store never sees the buyer's id |
| Withdraw | `POST /api/returns/{returnId}/cancel` | only while `REQUESTED` |
| Accept | `POST /api/returns/{returnId}/accept {"restock": true, "note": "…"}` | refunds, puts the units back in stock (`restock: false` for damaged goods), then `COMPLETED` |
| Reject | `POST /api/returns/{returnId}/reject {"note": "…"}` | `note` 5–500 characters |

Errors: `409 RETURN_NOT_ALLOWED`, `409 INVALID_RETURN_STATE`, `409 CANNOT_DECIDE_OWN_RETURN`, `404 RETURN_NOT_FOUND`.

## Support endpoints

### 19–20. Queries and feedback

`POST /api/support/queries {"type": "QUERY"|"FEEDBACK", "subject", "message", "orderId"}` (`orderId` is optional and must be the caller's own order). `GET /api/support/queries?status=&type=&userId=` lists the caller's own, or everyone's with `support:manage`. `POST /{queryId}/messages {"message"}` adds a reply: a staff reply sets `ANSWERED`, a customer reply sets `OPEN` again. `POST /{queryId}/close` ends it. Errors: `404 SUPPORT_QUERY_NOT_FOUND`, `409 SUPPORT_QUERY_CLOSED`, `409 SUPPORT_QUERY_FULL`.

## Payout endpoints

### 21–24. Balances, earnings and payouts

```json
{ "vendorId": "uuid", "storeName": "Lock Test Store", "currency": "INR", "commissionPercent": 10.0,
  "owedNow": 0.0, "pending": 1080.0, "paidOut": 0.0, "commissionTotal": 120.0 }
```

`owedNow` can be paid now; `pending` is still inside the return period or held by an open return. `GET /api/payouts/earnings?vendorId=&status=` lists one entry per sold line (`UNPAID`, `ON_HOLD`, `PAID`, `REVERSED`). `POST /api/payouts {"vendorId", "reference", "note"}` marks everything owed now (up to 200 lines) as paid and returns the payout. It records a payment made elsewhere; no money is moved. Errors: `409 NOTHING_TO_PAY`, `409 CANNOT_PAY_OWN_STORE`, `404 PAYOUT_NOT_FOUND`.

## Internal endpoints (Internal — not routed by gateway)

`GET /internal/orders/deliveries?userId=&productId=` → `200 {"delivered": true, "deliveredAt": "2026-10-14T11:02:40Z"}`. Called by product-service before it accepts a review ([inter-service contract §5](../01-cross-cutting/03-inter-service-communication.md#5-internal-api-contract-master-list)). There is no internal-token check; `/internal/**` is protected by the network (`server.address: 127.0.0.1`) and by the gateway's `404`.

The internal calls order-service **makes** are listed in [README §4 Dependencies](README.md#4-dependencies). Example of one, useful when testing with WireMock or by hand:

```bash
# What order-service sends to payment-service on pay (direct port, no token)
curl -i -X POST http://localhost:8087/internal/payments \
  -H "X-Correlation-Id: c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11" \
  -H "X-User-Id: 3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22" \
  -H "Content-Type: application/json" \
  -d '{"orderId":"7c9e6679-7425-40de-944b-e07fc1f90ae7","userId":"3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22","amount":2647.00,"currency":"INR","method":"CARD","cardToken":"tok_visa","upiId":null,"idempotencyKey":"pay:7c9e6679-7425-40de-944b-e07fc1f90ae7:2d9f6b3a-4c5e-4f70-8b1c-8d9e0f1a2b3c"}'
```
