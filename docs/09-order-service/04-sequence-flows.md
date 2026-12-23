# 09 — Order Service: Sequence Flows

Participants used throughout:

| Alias | Component |
|---|---|
| `C` | Client (Postman, web app, or mcp-server acting for the user) |
| `GW` | api-gateway :8080 |
| `OS` | order-service :8086 |
| `DB` | order_db |
| `FS` | Firestore (orders and the `fulfilments` projection) |
| `CS` / `US` / `PS` / `IS` / `PY` / `VS` / `NS` | cart / user / product / inventory / payment / vendor / notification services |

`--)` = fire-and-forget call. Every internal call carries `X-Correlation-Id` and, when order-service acts for a gateway user, `X-User-Id`; there is no internal token (`/internal/**` is reachable only from the same machine / private network). The gateway validates the token (signature, expiry, session check, rule table) and forwards the caller to order-service as `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions` (the caller's effective permissions); order-service validates nothing, builds the caller in `GatewayUserFilter`, and uses the permissions only to choose the scope (own orders vs all orders, own shop's fulfilments vs every shop's), never to reject.

---

## 1. State diagrams

### 1.1 Order status

Identical to the shared state machine in [API conventions §6.1](../01-cross-cutting/01-api-conventions.md#61-order-status-state-machine-business-rule-shared-by-orderservice-mcp-tools-and-docs). `OrderStateMachine` encodes exactly these edges.

```mermaid
stateDiagram-v2
    [*] --> PENDING_PAYMENT : checkout (stock reserved)
    [*] --> CANCELLED : checkout, reservation failed (OUT_OF_STOCK or inventory unavailable)
    PENDING_PAYMENT --> CONFIRMED : payment SUCCEEDED (reservation committed)
    PENDING_PAYMENT --> PAYMENT_FAILED : payment FAILED
    PAYMENT_FAILED --> CONFIRMED : retry payment SUCCEEDED
    PAYMENT_FAILED --> PAYMENT_FAILED : retry FAILED
    PENDING_PAYMENT --> CANCELLED : owner/staff cancel, 15-min timeout, or reservation expired during pay (refunded)
    PAYMENT_FAILED --> CANCELLED : owner/staff cancel or 15-min timeout (reservation released)
    CONFIRMED --> PARTIALLY_SHIPPED : a shop ships some of its fulfilments
    CONFIRMED --> SHIPPED : all items shipped
    PARTIALLY_SHIPPED --> SHIPPED : remaining items shipped
    CONFIRMED --> CANCELLED : owner/staff cancel (refund + stock returned)
    SHIPPED --> DELIVERED : staff marks delivered
    DELIVERED --> [*]
    CANCELLED --> [*]
```

| From \ action | pay ok | pay declined | cancel (owner/staff) | expiry job | ship fulfilment | deliver |
|---|---|---|---|---|---|---|
| `PENDING_PAYMENT` | `CONFIRMED` | `PAYMENT_FAILED` | `CANCELLED` (release) | `CANCELLED` (release) | 409 | 409 |
| `PAYMENT_FAILED` | `CONFIRMED` | `PAYMENT_FAILED` | `CANCELLED` (release) | `CANCELLED` (release) | 409 | 409 |
| `CONFIRMED` | 409 | 409 | `CANCELLED` (refund + return) if nothing shipped | — | `PARTIALLY_SHIPPED` / `SHIPPED` | 409 |
| `PARTIALLY_SHIPPED` | 409 | 409 | 409 | — | `PARTIALLY_SHIPPED` / `SHIPPED` | 409 |
| `SHIPPED` | 409 | 409 | 409 | — | 409 | `DELIVERED` |
| `DELIVERED`, `CANCELLED` | 409 | 409 | 409 | — | 409 | 409 |

### 1.2 Item fulfilment status

```mermaid
stateDiagram-v2
    [*] --> PENDING : checkout
    PENDING --> SHIPPED : shop owner ships the fulfilment (carrier + tracking number)
    PENDING --> CANCELLED : order cancelled (any reason, before shipping)
    SHIPPED --> DELIVERED : staff marks order delivered
    DELIVERED --> [*]
    CANCELLED --> [*]
    note right of PENDING
        Only PENDING items can ship, and only while the
        order is CONFIRMED or PARTIALLY_SHIPPED
    end note
```

Derived order status after each shipment: all non-`CANCELLED` items `SHIPPED` → order `SHIPPED`, otherwise `PARTIALLY_SHIPPED`.

---

## 2. Checkout

### 2.1 Checkout — happy path

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant OS as order-service
    participant DB as order_db
    participant CS as cart-service
    participant US as user-service
    participant PS as product-service
    participant IS as inventory-service
    participant NS as notification-service

    C->>GW: POST /api/orders/checkout (Idempotency-Key K1, addressId)
    GW->>OS: forward (token validated by GW, X-User-Id, X-User-Permissions, X-Correlation-Id)
    OS->>DB: INSERT idempotency_records (userId, CHECKOUT, K1, hash, status NULL)
    DB-->>OS: inserted (claim acquired)
    OS->>CS: GET /internal/carts/{userId}
    CS-->>OS: 200 CartDto (2 lines)
    par address lookup
        OS->>US: GET /internal/users/{userId}/addresses/{addressId}
        US-->>OS: 200 AddressDto
    and product batch
        OS->>PS: POST /internal/products/batch {productIds}
        PS-->>OS: 200 ProductSnapshotDto[] (all purchasable)
    end
    OS->>OS: price with CURRENT prices, subtotal 2647.00, shipping 0.00, total 2647.00
    OS->>OS: new orderId (UUID) + ORD-20261014-7KQ2M9
    OS->>DB: tx INSERT orders PENDING_PAYMENT + order_items + history
    OS->>IS: POST /internal/inventory/reservations {orderId, items, ttlMinutes 15}
    IS-->>OS: 201 ReservationDto (reservationId, expiresAt)
    OS->>DB: UPDATE orders SET reservation_id, expires_at
    OS->>CS: DELETE /internal/carts/{userId} (best effort)
    CS-->>OS: 204
    OS--)NS: POST /internal/notifications ORDER_PLACED
    OS->>DB: UPDATE idempotency_records SET response_status 201, body, resource_id
    OS-->>GW: 201 OrderResponse + Location
    GW-->>C: 201 PENDING_PAYMENT (pay before expiresAt)
```

**Notes**
- The order is inserted **before** reserving so inventory gets a real `orderId` (its idempotency key). One transaction covers order + items + history.
- Prices come from product-service at this moment, never from the cart or the client.
- Cart clearing is best effort: if it fails the order still succeeds and the user just sees stale cart lines.
- Timeouts: cart/user/product/inventory 2 s each; the whole checkout normally finishes in < 500 ms.

### 2.2 Checkout — validation failures (cart empty, address, product)

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant OS as order-service
    participant DB as order_db
    participant CS as cart-service
    participant US as user-service
    participant PS as product-service

    C->>OS: POST /orders/checkout (Idempotency-Key K2, addressId)
    OS->>DB: claim idempotency (K2)
    OS->>CS: GET /internal/carts/{userId}
    alt cart has no items
        CS-->>OS: 200 CartDto items []
        OS->>DB: DELETE claim (abandon)
        OS-->>C: 409 CART_EMPTY
    else cart has items
        CS-->>OS: 200 CartDto
        par address lookup
            OS->>US: GET address
        and product batch
            OS->>PS: POST products/batch
        end
        alt address not found or not the user's
            US-->>OS: 404 ADDRESS_NOT_FOUND
            OS->>DB: DELETE claim
            OS-->>C: 404 ADDRESS_NOT_FOUND
        else a product is missing or purchasable=false
            PS-->>OS: 200 (one id missing, one purchasable=false)
            OS->>DB: DELETE claim
            OS-->>C: 409 PRODUCT_NOT_PURCHASABLE (unpurchasableItems)
        else all good
            OS->>OS: continue as in 2.1
        end
    end
```

**Notes**
- Nothing is written to `orders` in these branches, so the claim is deleted and the client may fix the problem and **reuse the same key**.

### 2.3 Checkout — out of stock

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant OS as order-service
    participant DB as order_db
    participant IS as inventory-service

    Note over C,IS: steps 1-7 of the happy path done, order saved as PENDING_PAYMENT
    OS->>IS: POST /internal/inventory/reservations {orderId, items}
    IS-->>OS: 409 INSUFFICIENT_STOCK unavailableItems [flask requested 2 available 1]
    OS->>DB: tx UPDATE orders CANCELLED (OUT_OF_STOCK), items CANCELLED, history
    OS->>DB: DELETE idempotency claim
    OS-->>C: 409 INSUFFICIENT_STOCK (orderId, unavailableItems with productName)
    Note over C: user reduces quantity in the cart and checks out again
```

**Notes**
- Inventory reservations are **all-or-nothing**, so nothing needs releasing.
- The cancelled order stays in the user's history (useful for support), and the cart is **not** cleared.
- `stock_reservation_failures_total` is incremented.

### 2.4 Checkout — idempotent replay, key reuse, in progress

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant OS as order-service
    participant DB as order_db

    C->>OS: POST /orders/checkout (K1, same body as before)
    OS->>DB: INSERT claim (userId, CHECKOUT, K1)
    DB-->>OS: duplicate key
    OS->>DB: SELECT record by (userId, CHECKOUT, K1)
    alt same hash and completed
        OS-->>C: 201 stored OrderResponse (Idempotency-Replayed true)
        Note over OS: no cart, product or inventory calls, no new order
    else different hash (other addressId or note)
        OS-->>C: 422 IDEMPOTENCY_KEY_REUSED
    else same hash, still in progress (double-click)
        OS-->>C: 409 IDEMPOTENCY_REQUEST_IN_PROGRESS (Retry-After 1)
    else same hash, in progress but claimed over 2 min ago
        OS->>DB: UPDATE claim (take over stale claim)
        OS->>OS: execute checkout normally
    end
```

**Notes**
- The unique index `(user_id, scope, idempotency_key)` makes the claim atomic: two parallel double-clicks can never both pass.
- The stored body is replayed byte-for-byte with the original status, so a retried request gets the same `orderId`.

### 2.5 Checkout — inventory unavailable

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant OS as order-service
    participant DB as order_db
    participant IS as inventory-service

    Note over OS,DB: order saved as PENDING_PAYMENT
    OS->>IS: POST /internal/inventory/reservations {orderId}
    IS--xOS: timeout after 2 s
    OS->>IS: retry once with the same orderId
    alt retry succeeds
        IS-->>OS: 200 existing ReservationDto (or 201 new)
        OS->>OS: continue as in 2.1
    else still failing (503, timeout, circuit open)
        IS--xOS: 503
        OS->>DB: tx UPDATE orders CANCELLED (reason NULL), items CANCELLED, history INVENTORY_UNAVAILABLE
        OS->>DB: DELETE idempotency claim
        OS-->>C: 503 DOWNSTREAM_UNAVAILABLE (Retry-After 5)
        Note over IS: if the first call actually reserved stock, the inventory sweeper expires it after 15 min
    end
```

**Notes**
- The retry is safe because inventory treats `orderId` as an idempotency key (200 with the existing reservation).
- The cart is untouched, so the client can retry checkout (same or new key) once inventory is back.

---

## 3. Payment

### 3.1 Pay — success

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant OS as order-service
    participant DB as order_db
    participant PY as payment-service
    participant IS as inventory-service
    participant NS as notification-service

    C->>OS: POST /orders/{orderId}/pay (Idempotency-Key P1, CARD tok_visa)
    OS->>DB: claim idempotency (userId, PAY, P1)
    OS->>DB: SELECT order WHERE id AND user_id
    OS->>OS: status PENDING_PAYMENT, now before expires_at
    OS->>DB: UPDATE orders SET payment_lock_until now+30s WHERE unlocked AND payable
    DB-->>OS: 1 row
    OS->>PY: POST /internal/payments {amount 2647.00, idempotencyKey pay:orderId:P1}
    PY-->>OS: 201 PaymentDto status SUCCEEDED
    OS->>DB: UPDATE orders SET payment_id, payment_status SUCCEEDED
    OS->>IS: POST /internal/inventory/reservations/{reservationId}/commit
    IS-->>OS: 200 ReservationDto COMMITTED
    OS->>DB: tx UPDATE orders CONFIRMED, confirmed_at, lock cleared + history
    OS--)NS: ORDER_CONFIRMED to USER
    OS--)NS: NEW_ORDER_FOR_VENDOR to VENDOR Acme Audio
    OS--)NS: NEW_ORDER_FOR_VENDOR to VENDOR Kitchen Kart
    OS->>DB: complete idempotency record (200, body)
    OS-->>C: 200 OrderResponse CONFIRMED
```

**Notes**
- `payment_id` is saved **before** commit so a crash after charging still leaves a trace the expiry job can recover from.
- Payment call: 5 s timeout, no automatic retry. Commit: 2 s, 2 retries (idempotent).
- One vendor notification per **distinct** `vendor_id`.

### 3.2 Pay — declined

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant OS as order-service
    participant DB as order_db
    participant PY as payment-service
    participant NS as notification-service

    C->>OS: POST /orders/{orderId}/pay (P1, CARD tok_fail)
    OS->>DB: claim, load own order, acquire payment lease
    OS->>PY: POST /internal/payments {idempotencyKey pay:orderId:P1}
    PY-->>OS: 201 PaymentDto status FAILED, failureCode CARD_DECLINED
    OS->>DB: tx UPDATE orders PAYMENT_FAILED, payment_id, payment_status FAILED, lock cleared + history
    OS--)NS: PAYMENT_FAILED to USER
    OS->>DB: complete idempotency record (402, ProblemDetail)
    OS-->>C: 402 PAYMENT_DECLINED (paymentId, failureCode, failureReason)
    Note over OS: reservation is NOT released, the user can retry until expires_at
```

**Notes**
- A decline is a **business outcome** (payment-service returns 201 `FAILED`), not an HTTP error from payment-service.
- The 402 is stored: retrying with **P1** replays the 402. A new attempt must use a new key (see 3.3).

### 3.3 Pay — retry after decline (new key)

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant OS as order-service
    participant DB as order_db
    participant PY as payment-service
    participant IS as inventory-service

    C->>OS: POST /orders/{orderId}/pay (P1, CARD tok_fail)
    OS-->>C: 402 PAYMENT_DECLINED (order PAYMENT_FAILED)
    C->>OS: POST /orders/{orderId}/pay (P1 again, same body)
    OS-->>C: 402 replayed from idempotency_records (no new charge)
    C->>OS: POST /orders/{orderId}/pay (NEW key P2, UPI asha.rao@okicici)
    OS->>DB: claim P2, load order PAYMENT_FAILED (payable), not expired, acquire lease
    OS->>PY: POST /internal/payments {idempotencyKey pay:orderId:P2}
    PY-->>OS: 201 PaymentDto SUCCEEDED (new payment id)
    OS->>IS: commit reservation
    IS-->>OS: 200 COMMITTED
    OS->>DB: tx PAYMENT_FAILED to CONFIRMED + history, payment_id = new payment
    OS-->>C: 200 CONFIRMED
```

**Notes**
- `payment_id` always points at the **latest** attempt. Full attempt history is in payment-service (`GET /api/payments?orderId=`).
- Reusing P1 with a **different** body (new card) → `422 IDEMPOTENCY_KEY_REUSED`.

### 3.4 Pay — payment timeout, then client retry with the same key (unknown outcome)

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant OS as order-service
    participant DB as order_db
    participant PY as payment-service
    participant IS as inventory-service

    C->>OS: POST /orders/{orderId}/pay (P3, CARD tok_slow)
    OS->>DB: claim P3, load order, acquire lease
    OS->>PY: POST /internal/payments {idempotencyKey pay:orderId:P3}
    Note over PY: tok_slow takes 6 s
    OS--xPY: gives up after 5 s (timeout)
    OS->>DB: clear lease, DELETE claim P3 (NOT stored)
    OS-->>C: 504 DOWNSTREAM_TIMEOUT (outcome unknown)
    PY->>PY: at 6 s, payment row committed SUCCEEDED (key pay:orderId:P3)
    Note over C: client retries with the SAME key P3
    C->>OS: POST /orders/{orderId}/pay (P3, same body)
    OS->>DB: claim P3 again (no stored record), order still PENDING_PAYMENT, acquire lease
    OS->>PY: POST /internal/payments {idempotencyKey pay:orderId:P3}
    PY-->>OS: 200 original PaymentDto SUCCEEDED (no second charge)
    OS->>IS: commit reservation
    IS-->>OS: 200 COMMITTED
    OS->>DB: tx CONFIRMED + history, complete idempotency (200)
    OS-->>C: 200 CONFIRMED
```

**Notes — the key insight**
- A timeout means "**don't know**", not "failed". The order is left unchanged and the idempotency record is **not stored**, so the retry really re-executes.
- The retry rebuilds the **same derived key** `pay:{orderId}:P3`, and payment-service's unique `idempotency_key` turns the second call into a replay. Exactly one charge, whatever the timing.
- If the client switched to a new key here, payment-service would charge again. Clients and the MCP `pay_order` tool must reuse the key after 503/504.
- If the retry arrives while the first call is still running inside payment-service, payment-service's unique index collides on insert and returns the existing row.
- Residual v1 gap: if the client **never** retries, the expiry job cancels the order without knowing about the late charge (no internal "payments by order" endpoint exists). See the contract notes.

### 3.5 Pay — reservation expired during payment (race) → refund

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant OS as order-service
    participant DB as order_db
    participant PY as payment-service
    participant IS as inventory-service
    participant NS as notification-service

    Note over C,IS: user pays at 10:30:28, reservation expiresAt 10:30:30
    C->>OS: POST /orders/{orderId}/pay (P4, CARD tok_visa)
    OS->>OS: now before expires_at, acquire lease
    OS->>PY: POST /internal/payments
    Note over IS: 10:30:30 inventory sweeper marks reservation EXPIRED and frees the stock
    PY-->>OS: 201 SUCCEEDED
    OS->>DB: save payment_id, payment_status SUCCEEDED
    OS->>IS: POST /reservations/{reservationId}/commit
    IS-->>OS: 409 RESERVATION_NOT_ACTIVE
    OS->>PY: POST /internal/payments/{paymentId}/refunds {amount 2647.00, idempotencyKey refund:orderId}
    alt refund ok
        PY-->>OS: 200 PaymentDto REFUNDED
        OS->>DB: tx CANCELLED (PAYMENT_TIMEOUT), payment_status REFUNDED, items CANCELLED, lock cleared + history
        OS--)NS: ORDER_CANCELLED to USER (money refunded)
        OS->>DB: complete idempotency (409 ORDER_EXPIRED)
        OS-->>C: 409 ORDER_EXPIRED
    else refund fails (503 after retries)
        PY--xOS: 503
        OS->>DB: clear lease (order stays PENDING_PAYMENT with payment_status SUCCEEDED)
        OS-->>C: 503 (retry with same key)
        Note over OS: retry or OrderExpiryJob recovery branch completes the refund
    end
```

**Notes**
- We never confirm an order whose stock is not held — that would oversell.
- The refund key `refund:{orderId}` makes repeated refund attempts (retry, expiry job) safe.

### 3.6 Pay — concurrent attempts (two tabs, different keys)

```mermaid
sequenceDiagram
    autonumber
    actor T1 as Tab 1
    actor T2 as Tab 2
    participant OS as order-service
    participant DB as order_db
    participant PY as payment-service

    T1->>OS: pay (key A, tok_visa)
    T2->>OS: pay (key B, tok_mastercard)
    OS->>DB: UPDATE orders SET payment_lock_until WHERE unlocked (for A)
    DB-->>OS: 1 row (A holds the lease)
    OS->>DB: UPDATE orders SET payment_lock_until WHERE unlocked (for B)
    DB-->>OS: 0 rows
    OS-->>T2: 409 INVALID_ORDER_STATE (payment already in progress)
    OS->>PY: charge for A
    PY-->>OS: SUCCEEDED
    OS-->>T1: 200 CONFIRMED
```

**Notes**
- Different keys bypass idempotency, so the **lease** is what prevents a double charge. It expires after 30 s if an instance crashes mid-payment.

---

## 4. Cancellation

### 4.1 User cancels before payment

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant OS as order-service
    participant DB as order_db
    participant IS as inventory-service
    participant NS as notification-service

    C->>OS: POST /orders/{orderId}/cancel {reason Ordered by mistake}
    OS->>DB: SELECT order WHERE id AND user_id
    alt PENDING_PAYMENT or PAYMENT_FAILED, lease free, no captured payment
        OS->>IS: POST /reservations/{reservationId}/release
        alt 200 RELEASED (or already RELEASED or EXPIRED) or 404
            IS-->>OS: reservation no longer holds stock
            OS->>DB: tx UPDATE orders CANCELLED (USER_REQUESTED) WHERE version AND unpaid AND unlocked, items CANCELLED, history
            alt 1 row updated
                OS--)NS: ORDER_CANCELLED to USER
                OS-->>C: 200 CANCELLED
            else 0 rows (a pay took the lease in between)
                Note over OS: that pay's commit fails on the released reservation, it refunds and cancels
                OS-->>C: 409 INVALID_ORDER_STATE
            end
        else 409 RESERVATION_NOT_ACTIVE (already COMMITTED)
            IS-->>OS: 409 - a payment won the race
            OS->>DB: re-read order (do NOT cancel)
            OS-->>C: 409 INVALID_ORDER_STATE (current status, e.g. CONFIRMED)
        else 503 or timeout
            IS--xOS: unavailable
            OS-->>C: 503 DOWNSTREAM_UNAVAILABLE (order unchanged, safe to retry)
        end
    else lease held or payment_status SUCCEEDED
        OS-->>C: 409 INVALID_ORDER_STATE (payment in progress or being finalised)
    else other status
        OS-->>C: 409 INVALID_ORDER_STATE
    end
```

**Notes**
- **Release first, then cancel.** Inventory answers `409 RESERVATION_NOT_ACTIVE` when the reservation is already `COMMITTED`, which means a payment captured the stock. Asking inventory first guarantees we never cancel a paid order; we re-read the order instead.
- After a successful release, the stock is free again. If a `/pay` sneaks in before the DB update, its commit fails (`RESERVATION_NOT_ACTIVE`) and the pay flow refunds and cancels (flow 3.5), so the end state is still consistent.
- Release is idempotent (`RELEASED`/`EXPIRED` → 200), so a retried cancel after a 503 is safe.
- **Staff cancel** uses the same endpoint and the same flow (gateway rule `orders-cancel` admits `orders:manage` or `orders:cancel:own`). When the forwarded permissions contain `orders:manage`, order-service first requires a `reason` of 5–255 characters (`400 VALIDATION_FAILED` otherwise), loads the order **without** the `user_id` filter, records `ADMIN_CANCELLED` with `changed_by_role = ADMIN`, and returns the full view. Without `orders:manage` someone else's order is `404 ORDER_NOT_FOUND`.

### 4.2 Cancel after confirmation (refund + stock return)

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant OS as order-service
    participant DB as order_db
    participant PY as payment-service
    participant IS as inventory-service
    participant NS as notification-service

    C->>OS: POST /orders/{orderId}/cancel
    OS->>DB: SELECT order (own) + items
    OS->>OS: CONFIRMED and no item SHIPPED or DELIVERED
    OS->>DB: tx bump order version WHERE CONFIRMED, items PENDING to CANCELLED
    Note over OS,DB: vendors can no longer ship these items
    OS->>PY: POST /internal/payments/{paymentId}/refunds {amount 2647.00, idempotencyKey refund:orderId}
    alt refund ok
        PY-->>OS: 200 PaymentDto REFUNDED
        OS->>IS: POST /internal/inventory/returns {orderId, items} (reservation is COMMITTED)
        alt returns ok (or replay)
            IS-->>OS: 200 returnedItems 2
        else 404 RESERVATION_NOT_FOUND, 409 RESERVATION_NOT_ACTIVE, 400 VALIDATION_FAILED, or 503 after retries
            IS--xOS: rejected or unavailable
            Note over OS: ERROR log + order_compensation_failures_total, continue
        end
        OS->>DB: tx CANCELLED (USER_REQUESTED, or ADMIN_CANCELLED with orders:manage), cancelled_at, payment_status REFUNDED + history
        OS--)NS: ORDER_CANCELLED to USER
        OS--)NS: ORDER_CANCELLED to each VENDOR
        OS-->>C: 200 CANCELLED
    else refund failed (503 or timeout)
        PY--xOS: 503
        OS->>DB: tx items CANCELLED back to PENDING (compensate)
        OS-->>C: 503 DOWNSTREAM_UNAVAILABLE (order still CONFIRMED)
    end
```

**Notes**
- Locking the items first closes the race with a vendor shipping at the same moment: the vendor's conditional update finds no `PENDING` item and gets `409`.
- Refund before stock return: if the refund fails nothing has changed for the customer; if the return fails the money is still back (the lesser problem, fixed manually).
- A retry after a crash mid-way is safe: items already `CANCELLED` are accepted, refund and returns are idempotent by key.

---

## 5. Fulfilment

### 5.1 Shop owner ships a fulfilment: partial, then full

A fulfilment is one order line (`fulfilmentId` = order item id). Gateway rule `fulfilments-ship` admits `POST /api/fulfilments/{fulfilmentId}/ship` only with `store:manage`.

```mermaid
sequenceDiagram
    autonumber
    actor VA as Acme Audio owner
    actor VK as Kitchen Kart owner
    participant GW as api-gateway
    participant OS as order-service
    participant VS as vendor-service
    participant FS as Firestore
    participant NS as notification-service

    VA->>GW: POST /api/fulfilments/{item1}/ship {Delhivery, DLV4839201776IN}
    GW->>GW: gateway rule fulfilments-ship needs store:manage - ok
    GW->>OS: forward (X-User-Id, X-User-Permissions store:manage,...)
    OS->>VS: GET /internal/vendors/by-user/{userId} (cache miss)
    VS-->>OS: 200 VendorSummaryDto APPROVED (cached 60 s)
    OS->>FS: GET fulfilments/{item1}
    FS-->>OS: line, vendorId = Acme Audio, orderId
    OS->>FS: tx GET orders/{orderId}
    OS->>OS: order CONFIRMED, line PENDING and owned by Acme Audio
    OS->>OS: line SHIPPED, derive status, 1 of 2 shipped
    OS->>FS: tx SET orders/{orderId} PARTIALLY_SHIPPED + history (VENDOR), SET fulfilments/{item1}, fulfilments/{item2}
    OS--)NS: ORDER_SHIPPED to USER (boAt Airdopes 141, Delhivery)
    OS-->>VA: 200 FulfilmentResponse SHIPPED, orderStatus PARTIALLY_SHIPPED

    VK->>GW: POST /api/fulfilments/{item2}/ship {Blue Dart, BD77120934IN}
    GW->>OS: forward (store:manage)
    OS->>VS: GET by-user (cache miss for this owner)
    VS-->>OS: APPROVED
    OS->>FS: GET fulfilments/{item2}
    OS->>FS: tx GET orders/{orderId}
    alt concurrent write to the order
        FS-->>OS: transaction contention
        OS->>FS: Firestore retries the whole transaction
    end
    OS->>OS: all non-cancelled lines shipped
    OS->>FS: tx SET orders/{orderId} SHIPPED, shippedAt + history, SET both fulfilments
    OS--)NS: ORDER_SHIPPED to USER (Milton flask, Blue Dart)
    OS-->>VK: 200 FulfilmentResponse SHIPPED, orderStatus SHIPPED
```

**Other outcomes**

```mermaid
sequenceDiagram
    autonumber
    actor VK as Kitchen Kart owner
    actor S as Support agent (orders:read)
    participant GW as api-gateway
    participant OS as order-service
    participant FS as Firestore

    VK->>GW: POST /api/fulfilments/{item1}/ship (Acme Audio's line)
    GW->>OS: forward (store:manage)
    OS->>FS: GET fulfilments/{item1}
    OS->>OS: vendorId is not Kitchen Kart
    OS-->>VK: 404 FULFILMENT_NOT_FOUND (order untouched)
    VK->>GW: POST /api/fulfilments/{item2}/ship again
    GW->>OS: forward (store:manage)
    OS->>FS: tx GET orders/{orderId}
    OS-->>VK: 409 INVALID_ORDER_STATE (line already SHIPPED, nothing written)
    S->>GW: POST /api/fulfilments/{item1}/ship
    GW->>GW: gateway rule fulfilments-ship needs store:manage - missing
    GW-->>S: 403 FORBIDDEN
```

**Notes**
- An owner can never see or ship another shop's line: the line's `vendorId` must equal the caller's own shop, and a mismatch is `404 FULFILMENT_NOT_FOUND` (never `403`).
- The order document and every `fulfilments` document of the order are written in **one** Firestore transaction, so `GET /api/fulfilments` always matches `GET /api/orders/{orderId}`. Two owners shipping at the same instant both touch the order document; Firestore retries the losing transaction, which re-derives the status, so the result is always `SHIPPED`, never stuck at `PARTIALLY_SHIPPED`.
- A `SUSPENDED` shop gets `403 VENDOR_NOT_ACTIVE` (at most 60 s after suspension, because of the cache).
- Reads use gateway rule `fulfilments-read` (`orders:read` or `store:manage`): with `orders:read` the caller lists every shop's lines with the buyer (`userId`) and may filter by `vendorId`; a shop owner sees only their own lines, and sending `vendorId` is `400 VALIDATION_FAILED`.

### 5.2 Staff marks delivered

```mermaid
sequenceDiagram
    autonumber
    actor A as Admin or ORDER_MANAGER
    participant GW as api-gateway
    participant OS as order-service
    participant DB as order_db
    participant NS as notification-service

    A->>GW: POST /api/orders/{orderId}/deliver
    GW->>GW: gateway rule orders-deliver needs orders:manage - ok
    GW->>OS: forward (X-User-Id, X-User-Permissions orders:read,orders:manage,...)
    OS->>DB: SELECT order
    alt status SHIPPED
        OS->>DB: tx items SHIPPED to DELIVERED, order DELIVERED WHERE version, history (changed_by caller, role ADMIN)
        OS--)NS: ORDER_DELIVERED to USER
        OS-->>A: 200 OrderResponse (full view) DELIVERED
    else PARTIALLY_SHIPPED, DELIVERED, CANCELLED or other
        OS-->>A: 409 INVALID_ORDER_STATE
    else not found
        OS-->>A: 404 ORDER_NOT_FOUND
    end
```

**Notes**
- "Staff" is any caller holding `orders:manage`: system `ADMIN` or a custom role such as `ORDER_MANAGER`. History stores `changed_by_role = ADMIN` for both (meaning "`orders:manage` holder"); `changed_by` is the caller's user id.
- Order-service does not check the permission again; gateway rule `orders-deliver` is the only gate.

### 5.3 Support agent: sees all orders, cannot deliver

`SUPPORT_AGENT` is a custom role with `orders:read` (plus `users:read`, `payments:read`) but **not** `orders:manage` ([07-roles-and-permissions.md §5](../01-cross-cutting/07-roles-and-permissions.md#5-suggested-custom-roles-examples-for-docstests-not-seeded)).

```mermaid
sequenceDiagram
    autonumber
    actor S as Support agent (SUPPORT_AGENT)
    participant GW as api-gateway
    participant OS as order-service
    participant DB as order_db

    Note over S: token roles USER SUPPORT_AGENT, permissions orders:read payments:read users:read
    S->>GW: GET /api/orders/{orderId} (another customer's order)
    GW->>GW: gateway rule orders-read needs orders:read or orders:read:own - ok
    GW->>OS: forward (X-User-Permissions includes orders:read)
    OS->>OS: orders:read forwarded - scope all orders, full view
    OS->>DB: SELECT order + items + history (no user_id filter)
    OS-->>S: 200 OrderResponse with userId, reservationId, changedBy
    S->>GW: POST /api/orders/{orderId}/cancel {reason ...}
    GW->>GW: gateway rule orders-cancel needs orders:manage or orders:cancel:own - ok (USER grants orders:cancel:own)
    GW->>OS: forward (no orders:manage)
    OS->>DB: SELECT order WHERE id AND user_id = agent
    OS-->>S: 404 ORDER_NOT_FOUND (own scope only)
    S->>GW: POST /api/orders/{orderId}/deliver
    GW->>GW: gateway rule orders-deliver needs orders:manage - missing
    GW-->>S: 403 FORBIDDEN
    Note over GW,OS: Rejected at the gateway: order-service is not called, no DB read, no history row, no notification
```

**Notes**
- The gateway decides *whether* a call may run (rule table, any-of permissions); order-service decides *which orders* it sees (`orders:read` → all, `orders:manage` → cancel any, otherwise own).
- To let the agent deliver or cancel any order, an admin adds `orders:manage` to the role (or grants `ORDER_MANAGER`). It takes effect at the agent's next token refresh (≤ 15 min).

---

## 6. Scheduled jobs

### 6.1 OrderExpiryJob

```mermaid
sequenceDiagram
    autonumber
    participant J as OrderExpiryJob
    participant DB as order_db
    participant IS as inventory-service
    participant PY as payment-service
    participant NS as notification-service

    loop every 60 s (fixedDelay)
        J->>DB: SELECT orders WHERE status IN (PENDING_PAYMENT, PAYMENT_FAILED) AND expires_at before now AND unlocked LIMIT 100
        DB-->>J: expired orders
        loop each order (concurrency 4, errors isolated)
            alt payment_status is SUCCEEDED (charged but never committed)
                J->>IS: POST /reservations/{id}/commit
                alt committed
                    IS-->>J: 200 COMMITTED
                    J->>DB: tx CONFIRMED WHERE version + history (SYSTEM)
                    J--)NS: ORDER_CONFIRMED and NEW_ORDER_FOR_VENDOR
                else reservation not active
                    IS-->>J: 409 RESERVATION_NOT_ACTIVE
                    J->>PY: POST /payments/{paymentId}/refunds (refund:orderId)
                    PY-->>J: 200 REFUNDED
                    J->>DB: tx CANCELLED (PAYMENT_TIMEOUT), payment_status REFUNDED WHERE version + history
                    J--)NS: ORDER_CANCELLED to USER
                end
            else normal unpaid order
                J->>IS: POST /reservations/{id}/release (idempotent)
                alt 200 RELEASED or EXPIRED, or 404
                    IS-->>J: stock no longer held
                    J->>DB: tx UPDATE orders CANCELLED (PAYMENT_TIMEOUT) WHERE version AND status unpaid AND unlocked, items CANCELLED, history (SYSTEM)
                    alt 1 row
                        J--)NS: ORDER_CANCELLED to USER (payment window expired)
                    else 0 rows
                        Note over J: a concurrent pay took the lease, its commit fails and it refunds and cancels
                    end
                else 409 RESERVATION_NOT_ACTIVE (COMMITTED)
                    IS-->>J: 409 - a payment won the race
                    Note over J: never cancel a paid order, skip and re-read on the next run
                else 503 or timeout
                    IS--xJ: unavailable
                    Note over J: skip, order unchanged, retried on the next run
                end
            end
        end
    end
```

**Notes**
- **Can't race a pay:** an in-flight `/pay` holds `payment_lock_until`, which the job's `SELECT` and `UPDATE` both exclude; the `version` check means the job can never overwrite a `CONFIRMED` written by a concurrent pay; and releasing **before** cancelling means inventory itself tells the job (`409 RESERVATION_NOT_ACTIVE`) when stock was already committed by a payment.
- An order skipped because of `409` is re-read on the next run: by then it is normally `CONFIRMED` (pay finished) or has `payment_status = SUCCEEDED` and goes through the recovery branch.
- `fixedDelay` (not `fixedRate`) so runs never overlap on one instance; multiple instances are safe because every write is conditional.
- `order_expiry_job_processed_total{outcome}` counts `cancelled`, `recovered_confirmed`, `recovered_refunded`, `skipped_committed`, `skipped_unavailable`, `skipped_lost_race`.

### 6.2 IdempotencyCleanupJob

```mermaid
sequenceDiagram
    autonumber
    participant J as IdempotencyCleanupJob
    participant DB as order_db
    loop every hour
        loop until fewer than 1000 rows deleted
            J->>DB: DELETE FROM idempotency_records WHERE expires_at before now LIMIT 1000
            DB-->>J: n rows
        end
    end
```

---

## 7. Compensation matrix

| # | Flow | Step that failed | State at failure | Compensating actions | Client sees | Idempotency record |
|---|---|---|---|---|---|---|
| 1 | checkout | cart / address / product lookup | nothing written | none | 409 / 404 / 503 | deleted |
| 2 | checkout | insert order (DB error) | tx rolled back | none | 500 | deleted |
| 3 | checkout | reserve → 409 `INSUFFICIENT_STOCK` | order `PENDING_PAYMENT`, no reservation | order + items → `CANCELLED (OUT_OF_STOCK)` + history | 409 `INSUFFICIENT_STOCK` | deleted |
| 4 | checkout | reserve → 503/timeout (after 1 retry) | order saved, reservation unknown | order → `CANCELLED` (reason NULL); orphan reservation expired by inventory sweeper | 503 / 504 | deleted |
| 5 | checkout | clear cart | order + reservation OK | none (best effort, WARN) | 201 | stored |
| 6 | checkout | notification | — | none (fire-and-forget) | 201 | stored |
| 7 | pay | payment 503/timeout | lease taken, outcome unknown | clear lease; **nothing else** (charge may exist) | 503 / 504 → retry with same key | **not stored** |
| 8 | pay | payment `FAILED` | lease taken | order → `PAYMENT_FAILED` + history; reservation kept | 402 | stored |
| 9 | pay | commit → 409 `RESERVATION_NOT_ACTIVE` | money captured, stock gone | refund (`refund:{orderId}`) → order `CANCELLED (PAYMENT_TIMEOUT)`, `payment_status REFUNDED` | 409 `ORDER_EXPIRED` | stored |
| 10 | pay | commit → 503 after retries | money captured, reservation still held | keep `PENDING_PAYMENT` with `payment_id` + `SUCCEEDED`; client retry or expiry-job recovery commits or refunds | 503 | not stored |
| 11 | pay | refund in row 9 fails | money captured, stock gone | keep `payment_status SUCCEEDED`; retry or expiry-job recovery refunds | 503 | not stored |
| 12 | cancel (unpaid) | release → 503/timeout | order unchanged (release runs first) | none | 503 / 504, safe to retry | — |
| 12a | cancel (unpaid) / expiry job | release → 409 `RESERVATION_NOT_ACTIVE` (already `COMMITTED`) | a payment won the race | **do not cancel**; re-read the order (job skips until next run) | 409 `INVALID_ORDER_STATE` | — |
| 13 | cancel (confirmed) | refund | items locked `CANCELLED` | items `CANCELLED → PENDING`; order stays `CONFIRMED` | 503 / 504 | — |
| 14 | cancel (confirmed) | stock return (404 / 409 / 400, or 503 after retries) | refunded | none automatic: ERROR log + `order_compensation_failures_total{step="stock_return"}`; vendor/admin adjusts stock (`/returns` is replay-safe, so ops can re-send it) | 200 | — |
| 15 | ship | optimistic lock conflict | item update rolled back | retry tx up to 3× | 200, or 409 after 3 | — |
| 16 | expiry job | release → 503/timeout | order unchanged | skip; retried on the next run (inventory sweeper may expire the reservation meanwhile, then release returns `EXPIRED`) | — | — |
| 17 | expiry job | refund (recovery branch) | money captured | retried on the next run (refund key is idempotent) | — | — |
| 18 | any | notification | — | none | unchanged | — |
