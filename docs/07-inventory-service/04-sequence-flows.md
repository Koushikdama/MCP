# Inventory Service — Sequence Flows

Participants: **OS** order-service · **PS** product-service · **CS** cart-service · **IS** inventory-service (controller + service) · **DB** `inventory_db` · **VS** vendor-service · **NS** notification-service · **GW** api-gateway.

## 1. Reserve — success (all items available)

```mermaid
sequenceDiagram
    autonumber
    participant OS as order-service
    participant IS as inventory-service
    participant DB as inventory_db

    OS->>IS: POST /internal/inventory/reservations {orderId, items[P2 x1, P1 x2], ttlMinutes 15}
    IS->>IS: validate (distinct productIds, 1..50 items)
    IS->>DB: BEGIN
    IS->>DB: SELECT * FROM stock_reservations WHERE order_id = ?
    DB-->>IS: no row
    IS->>DB: SELECT product_id, available_quantity FROM inventory_items WHERE product_id IN (P1, P2)
    DB-->>IS: P1 avail 50, P2 avail 20
    IS->>IS: pre-check OK, sort items by productId → [P1, P2]
    IS->>DB: UPDATE inventory_items SET available-=2, reserved+=2 WHERE product_id=P1 AND available ≥ 2
    DB-->>IS: 1 row (row lock on P1 held)
    IS->>DB: SELECT available, reserved WHERE product_id=P1
    IS->>DB: UPDATE inventory_items SET available-=1, reserved+=1 WHERE product_id=P2 AND available ≥ 1
    DB-->>IS: 1 row (row lock on P2 held)
    IS->>DB: SELECT available, reserved WHERE product_id=P2
    IS->>DB: INSERT stock_reservations (RESERVED, expires_at = now + 15 min)
    IS->>DB: INSERT reservation_items x2
    IS->>DB: INSERT stock_movements RESERVE x2 (ref RESERVATION, reservationId)
    IS->>DB: COMMIT (locks released)
    IS-->>OS: 201 ReservationDto {reservationId, status RESERVED, expiresAt}
```

**Notes**
- One transaction for the whole reservation. Locks are taken in ascending `productId` order (P1 before P2 even though the request listed P2 first), so concurrent reservations cannot deadlock.
- Conditional `UPDATE` + affected‑row count is the oversell guard; the pre‑check `SELECT` is advisory only.
- `expires_at = now + ttlMinutes` (default 15, matching order-service's payment window).
- order-service calls this with a 2 s timeout and may retry (idempotent by `orderId`).

## 2. Reserve — insufficient stock (pre‑check and race)

```mermaid
sequenceDiagram
    autonumber
    participant OS as order-service
    participant IS as inventory-service
    participant DB as inventory_db

    OS->>IS: POST /internal/inventory/reservations {orderId, items[P1 x2, P2 x5]}
    IS->>DB: BEGIN
    IS->>DB: SELECT reservation by order_id
    DB-->>IS: none
    IS->>DB: SELECT available FOR P1, P2
    DB-->>IS: P1 avail 48, P2 avail 3
    alt pre-check finds shortage
        IS->>IS: unavailableItems = [{P2, requested 5, available 3}]
        IS->>DB: ROLLBACK (nothing was changed)
        IS-->>OS: 409 INSUFFICIENT_STOCK + unavailableItems
    else pre-check OK but stock taken concurrently
        IS->>DB: UPDATE ... WHERE product_id=P1 AND available ≥ 2
        DB-->>IS: 1 row
        IS->>DB: UPDATE ... WHERE product_id=P2 AND available ≥ 5
        DB-->>IS: 0 rows (another order took P2 meanwhile)
        IS->>DB: SELECT available WHERE product_id=P2
        DB-->>IS: 1
        IS->>IS: throw InsufficientStockException([{P2, requested 5, available 1}])
        IS->>DB: ROLLBACK (P1 decrement undone)
        IS-->>OS: 409 INSUFFICIENT_STOCK + unavailableItems
    end
    OS->>OS: order → CANCELLED (OUT_OF_STOCK), return 409 to user
```

**Notes**
- **All‑or‑nothing**: the exception propagates out of the `@Transactional` method, so every `UPDATE` already executed in this call is rolled back. No compensation code is needed.
- A product with no inventory record is reported with `available: 0`.
- `stock_reservation_failures_total` is incremented; log level `INFO` (expected business outcome).
- order-service must **not** retry a `409` (4xx are never retried).

## 3. Reserve — idempotent replay and concurrent duplicate

```mermaid
sequenceDiagram
    autonumber
    participant OS as order-service
    participant IS as inventory-service
    participant DB as inventory_db

    Note over OS,IS: First call succeeded, but the 201 response was lost (timeout). order-service retries.
    OS->>IS: POST /internal/inventory/reservations {orderId O1, ...} (retry)
    IS->>DB: SELECT * FROM stock_reservations WHERE order_id = O1
    alt reservation exists
        DB-->>IS: row (any status) + items
        IS-->>OS: 200 ReservationDto (unchanged, no new stock held)
    else two calls race (both found no row)
        IS->>DB: tx A and tx B both UPDATE stock and INSERT reservation O1
        DB-->>IS: tx A commits
        DB-->>IS: tx B fails with duplicate key uk_stock_reservations_order
        IS->>DB: tx B ROLLBACK (its stock updates undone)
        IS->>DB: SELECT reservation WHERE order_id = O1
        DB-->>IS: tx A's reservation
        IS-->>OS: 200 ReservationDto (tx A's)
    end
```

**Notes**
- The natural key `orderId` (unique) makes the call safe to retry; replays never double‑reserve.
- A replay returns the **current** state, which may be `RELEASED`/`EXPIRED`/`COMMITTED`; order-service checks `status`.
- If the replayed items differ from the stored ones, inventory still returns the stored reservation and logs `WARN` (`orderId`, both item lists) — it indicates a bug in the caller.

## 4. Commit (payment succeeded)

```mermaid
sequenceDiagram
    autonumber
    participant OS as order-service
    participant IS as inventory-service
    participant DB as inventory_db
    participant NS as notification-service

    OS->>IS: POST /internal/inventory/reservations/{id}/commit
    IS->>DB: BEGIN, SELECT reservation by id
    alt not found
        IS-->>OS: 404 RESERVATION_NOT_FOUND
    else status COMMITTED
        IS-->>OS: 200 ReservationDto (idempotent, no change)
    else status RELEASED or EXPIRED
        IS-->>OS: 409 RESERVATION_NOT_ACTIVE
        Note over OS: order-service refunds the payment and cancels the order
    else status RESERVED
        IS->>DB: UPDATE stock_reservations SET status=COMMITTED, committed_at=now WHERE id=? AND status='RESERVED'
        alt 0 rows (concurrent release/expiry won)
            IS->>DB: re-read reservation
            IS-->>OS: 200 if now COMMITTED, else 409 RESERVATION_NOT_ACTIVE
        else 1 row
            loop items sorted by productId
                IS->>DB: UPDATE inventory_items SET reserved -= q WHERE product_id=? AND reserved ≥ q
                IS->>DB: INSERT stock_movements COMMIT (delta 0, reserved_delta -q)
            end
            IS->>DB: COMMIT
            IS-->>OS: 200 ReservationDto (COMMITTED)
            loop each product (after tx, async)
                IS->>DB: UPDATE low_stock_notified=TRUE WHERE product_id=? AND NOT notified AND available ≤ threshold
                opt 1 row (became low)
                    IS--)NS: POST /internal/notifications LOW_STOCK (fire-and-forget)
                end
            end
        end
    end
```

**Notes**
- The status compare‑and‑set (`WHERE status = 'RESERVED'`) is what makes commit, release and expiry mutually exclusive.
- `available` does not change on commit (it already dropped at reserve). The low‑stock check still runs here because the sale is now final.
- order-service retries commit on timeout (idempotent). The low‑stock evaluation runs after the response chain and never affects the result.

## 5. Release (cancel before payment, order expiry, compensation)

```mermaid
sequenceDiagram
    autonumber
    participant OS as order-service
    participant IS as inventory-service
    participant DB as inventory_db

    OS->>IS: POST /internal/inventory/reservations/{id}/release
    IS->>DB: BEGIN, SELECT reservation by id
    alt not found
        IS-->>OS: 404 RESERVATION_NOT_FOUND
    else status RELEASED or EXPIRED
        IS-->>OS: 200 ReservationDto (idempotent, stock already back)
    else status COMMITTED
        IS-->>OS: 409 RESERVATION_NOT_ACTIVE (no stock change)
        Note over OS: payment won the race. Keep order CONFIRMED, or cancel it with refund + returns
    else status RESERVED
        IS->>DB: UPDATE stock_reservations SET status=RELEASED, released_at=now WHERE id=? AND status='RESERVED'
        loop items sorted by productId
            IS->>DB: UPDATE inventory_items SET available += q, reserved -= q WHERE product_id=? AND reserved ≥ q
            IS->>DB: INSERT stock_movements RELEASE (delta +q, reserved_delta -q)
            IS->>DB: UPDATE low_stock_notified=FALSE WHERE product_id=? AND available > threshold
        end
        IS->>DB: COMMIT
        IS-->>OS: 200 ReservationDto (RELEASED)
    end
```

**Notes**
- Release never sends notifications (stock only goes up); it only resets the low‑stock flag.
- If the status CAS returns 0 rows, the service re‑reads and applies the same rules (idempotent `200` for `RELEASED`/`EXPIRED`, `409` for `COMMITTED`).
- order-service may retry release on timeout; replays are harmless.

## 6. Reservation expiry job (safety net)

```mermaid
sequenceDiagram
    autonumber
    participant JOB as ReservationExpiryJob
    participant RS as ReservationService
    participant DB as inventory_db
    participant OS as order-service

    Note over OS: order-service expiry job cancels unpaid orders at 15 min and calls release (normal path)
    loop every 60 s (fixedDelay, initialDelay 30 s)
        JOB->>RS: findExpirable(cutoff = now - 5 min grace, limit 100)
        RS->>DB: SELECT * FROM stock_reservations WHERE status='RESERVED' AND expires_at < cutoff ORDER BY expires_at LIMIT 100
        DB-->>RS: reservations R1..Rn
        loop each reservation (own transaction, concatMap)
            RS->>DB: BEGIN
            RS->>DB: UPDATE stock_reservations SET status=EXPIRED, released_at=now WHERE id=? AND status='RESERVED'
            alt 1 row
                RS->>DB: per item sorted: available += q, reserved -= q
                RS->>DB: INSERT RELEASE movements (note "Reservation expired", performed_by system:reservation-expiry-job)
                RS->>DB: reset low_stock_notified where recovered
                RS->>DB: COMMIT
            else 0 rows (committed or released meanwhile)
                RS->>DB: ROLLBACK (skip)
            end
        end
        JOB->>JOB: log INFO expiredCount, WARN if expiredCount > 0
    end
```

**Notes**
- **Grace period:** order-service owns the payment deadline (15 min). Inventory waits until `expires_at + 5 min` so that a payment completing at minute 14:59 can still commit at 15:01. Without the grace, inventory could put the stock back first → commit `409` → money taken without stock → refund. With it, inventory only cleans up reservations order-service **never** released (order-service crash, release call lost after retries, open circuit).
- `EXPIRED` is reported to order-service only indirectly: a later commit gets `409 RESERVATION_NOT_ACTIVE`, a later release gets `200` (idempotent).
- Each reservation has its own transaction, so one failure (logged `ERROR`) does not stop the batch. Up to 100 per run; a backlog drains over the next runs.
- Safe with several instances: the status CAS lets exactly one instance expire a reservation; the loser skips. No distributed lock is needed.
- The job method returns `Mono<Void>`; Spring subscribes to it, and with `fixedDelay` the next run starts 60 s after the previous one completes, so runs never overlap within an instance.
- A non‑zero `expiredCount` is logged at `WARN` because it means order-service missed a release.

## 7. Returns (cancel of a confirmed order)

```mermaid
sequenceDiagram
    autonumber
    participant OS as order-service
    participant IS as inventory-service
    participant DB as inventory_db

    OS->>IS: POST /internal/inventory/returns {orderId, items[P1 x2, P3 x1]}
    IS->>DB: SELECT reservation WHERE order_id = ? (+ items)
    alt no reservation
        IS-->>OS: 404 RESERVATION_NOT_FOUND
    else status not COMMITTED
        IS-->>OS: 409 RESERVATION_NOT_ACTIVE
    else line not in reservation or quantity above reserved
        IS-->>OS: 400 VALIDATION_FAILED
    else valid
        loop lines sorted by productId (own transaction per line)
            IS->>DB: SELECT 1 FROM stock_movements WHERE reference_id=orderId AND product_id=? AND type='RETURN'
            alt already returned
                IS->>IS: count as returned, skip
            else not yet returned
                IS->>DB: BEGIN
                IS->>DB: UPDATE inventory_items SET available += q WHERE product_id=?
                IS->>DB: INSERT stock_movements RETURN (ref ORDER, orderId)
                alt duplicate key (concurrent replay)
                    IS->>DB: ROLLBACK (increment undone), count as returned
                else inserted
                    IS->>DB: reset low_stock_notified where recovered
                    IS->>DB: COMMIT
                end
            end
        end
        IS-->>OS: 200 {orderId, returnedItems 2}
    end
```

**Notes**
- Idempotency comes from the unique key `(reference_id, product_id, type)`: one `RETURN` row per `orderId + productId`. The `SELECT` check is an optimisation; the key is the guarantee.
- One transaction per line: if line 2 fails unexpectedly, line 1 stays returned and a retry finishes line 2 only.
- `returnedItems` counts newly **and** previously returned lines, so retries get the same response.
- order-service calls returns **after** the refund succeeds and may retry on timeout.
- A return after delivery sends a `returnId`. The movement key then uses it instead of `orderId`, so one order can have several partial returns. All lines and the `returnedQuantities` of the reservation are written in one Firestore transaction, so concurrent returns can never exceed the reserved quantity.
- Products that went from 0 to more than 0 are announced to product-service (`POST /internal/products/{productId}/back-in-stock`) after the commit.

## 8. Shop owner restock + low‑stock notification (adjust path)

```mermaid
sequenceDiagram
    autonumber
    actor V as Shop owner (Rohit Sharma)
    participant GW as api-gateway
    participant IS as inventory-service
    participant VS as vendor-service
    participant DB as inventory_db
    participant NS as notification-service

    V->>GW: PUT /api/inventory/{P2}/adjust {availableQuantity 3, reason} (Bearer ID token)
    GW->>GW: validate token, session check, gateway rule inventory-write (store:manage present)
    GW->>IS: forward (client X-User-* stripped; X-User-Id, X-User-Roles, X-User-Permissions store:manage)
    IS->>IS: GatewayUserFilter: CurrentUser from headers, caller userId = X-User-Id (none → 401 UNAUTHORIZED)
    IS->>IS: InventoryAccessService.writeScope(): store:manage present, else 403 FORBIDDEN
    IS->>IS: vendor cache lookup (userId)
    alt cache miss
        IS->>VS: GET /internal/vendors/by-user/{userId}
        alt vendor-service down
            IS-->>V: 503 DOWNSTREAM_UNAVAILABLE
        else 404 or status not APPROVED
            IS-->>V: 403 VENDOR_NOT_ACTIVE
        else APPROVED
            VS-->>IS: VendorSummaryDto {id 9b2d.., status APPROVED}
            IS->>IS: cache 60 s
        end
    end
    IS->>DB: BEGIN, SELECT ... FROM inventory_items WHERE product_id=P2 AND vendor_id=? FOR UPDATE
    alt no row, or the product belongs to another store
        IS-->>V: 404 INVENTORY_NOT_FOUND
    else new value equals current
        IS-->>V: 400 INVALID_STOCK_ADJUSTMENT
    else ok (old 5, new 3)
        IS->>DB: UPDATE available_quantity = 3
        IS->>DB: INSERT stock_movements ADJUSTMENT (delta -2, note reason, performed_by userId)
        IS->>DB: COMMIT
        IS->>DB: UPDATE low_stock_notified=TRUE WHERE product_id=P2 AND NOT notified AND available ≤ threshold
        alt 1 row (just became low)
            IS--)NS: POST /internal/notifications {VENDOR, 9b2d.., LOW_STOCK, "Low stock alert"}
            Note over IS,NS: subscribe() on a separate chain, errors logged at WARN, never affect the response
        else 0 rows (not low, or already notified)
            IS->>DB: UPDATE low_stock_notified=FALSE WHERE available > threshold
        end
        IS-->>V: 200 InventoryResponse {available 3, lowStock true}
    end
```

Restock (`POST /api/inventory/{productId}/restock`) and threshold (`PATCH /api/inventory/{productId}/threshold`) follow the same path (gateway rule `inventory-write`, own store only). Restock uses an atomic `available = available + q` instead of `SELECT … FOR UPDATE`, a `RESTOCK` movement, and usually ends in the "reset flag" branch.

**Notes**
- `LOW_STOCK` is sent **at most once per dip**: the conditional flag update returns 1 row to exactly one caller, even under concurrency. The flag resets when stock rises above the threshold.
- The notification is fire‑and‑forget with no retry (non‑idempotent write). If it fails, the flag stays set and the vendor is not re‑notified until the next dip — an accepted trade‑off for v1 (the outbox pattern with Kafka will make it reliable).
- Notification payload: `recipientType VENDOR`, `recipientId = vendorId`, `type LOW_STOCK`, `title "Low stock alert"`, `message "Only 3 unit(s) left for product 6b2d4f8a-… (threshold 5). Restock soon."`, `channels [IN_APP, EMAIL]`, `referenceType PRODUCT`, `referenceId = productId`. notification-service resolves vendor → user.
- Vendor resolution is cached per `userId` for 60 s (only `APPROVED` results are cached), so a suspension takes effect within a minute.

## 9. Create inventory record (product creation)

```mermaid
sequenceDiagram
    autonumber
    participant PS as product-service
    participant IS as inventory-service
    participant DB as inventory_db

    PS->>IS: POST /internal/inventory {productId, vendorId, initialQuantity 50, lowStockThreshold 5}
    IS->>DB: BEGIN, SELECT 1 FROM inventory_items WHERE product_id = ?
    alt exists
        IS-->>PS: 409 INVENTORY_ALREADY_EXISTS
        Note over PS: treated as success on retry
    else new
        IS->>DB: INSERT inventory_items (available 50, reserved 0)
        IS->>DB: INSERT stock_movements INITIAL (+50, ref PRODUCT)
        alt duplicate key (concurrent create)
            IS->>DB: ROLLBACK
            IS-->>PS: 409 INVENTORY_ALREADY_EXISTS
        else ok
            IS->>DB: COMMIT
            IS-->>PS: 201 InventoryDto
        end
    end
```

**Notes**
- No low‑stock evaluation at creation.
- product-service owns the compensation if this call fails (e.g. mark the product inactive or retry); inventory has no knowledge of the product row.

## 10. Batch availability (cart / product pages)

```mermaid
sequenceDiagram
    autonumber
    participant C as cart-service or product-service
    participant IS as inventory-service
    participant DB as inventory_db

    C->>IS: POST /internal/inventory/availability {productIds [P1, P2, P9]}
    IS->>IS: validate (1..100), de-duplicate
    IS->>DB: SELECT product_id, available_quantity FROM inventory_items WHERE product_id IN (P1, P2, P9)
    DB-->>IS: rows for P1, P2 (P9 unknown)
    IS-->>C: 200 [{P1, 48, inStock true}, {P2, 3, inStock true}]
    Note over C: P9 omitted, caller treats it as not sellable
```

**Notes**
- Read‑only, single query, no locks. Callers may retry; if inventory is down they degrade (`availableQuantity: null`).

## 11. Reservation state diagram

```mermaid
stateDiagram-v2
    [*] --> RESERVED : reserve (all items held, expires_at = now + ttl)
    RESERVED --> COMMITTED : commit (payment succeeded)
    RESERVED --> RELEASED : release (cancel, order timeout, compensation)
    RESERVED --> EXPIRED : expiry job (expires_at + 5 min grace passed)
    COMMITTED --> COMMITTED : commit again (idempotent 200)
    RELEASED --> RELEASED : release again (idempotent 200)
    EXPIRED --> EXPIRED : release again (idempotent 200)
    COMMITTED --> [*]
    RELEASED --> [*]
    EXPIRED --> [*]
    note right of COMMITTED
        release → 409 RESERVATION_NOT_ACTIVE
        stock goes back only via returns
    end note
    note right of EXPIRED
        commit → 409 RESERVATION_NOT_ACTIVE
    end note
```

| From | Action | Result | Stock effect |
|---|---|---|---|
| — | reserve | `RESERVED` (201) / existing (200) | `available −q`, `reserved +q` |
| `RESERVED` | commit | `COMMITTED` | `reserved −q` |
| `RESERVED` | release | `RELEASED` | `available +q`, `reserved −q` |
| `RESERVED` | expiry job | `EXPIRED` | `available +q`, `reserved −q` |
| `COMMITTED` | commit | 200, unchanged | none |
| `COMMITTED` | release | 409 `RESERVATION_NOT_ACTIVE` | none |
| `COMMITTED` | returns | 200 (status stays `COMMITTED`) | `available +q` (once per product) |
| `RELEASED` / `EXPIRED` | commit | 409 `RESERVATION_NOT_ACTIVE` | none |
| `RELEASED` / `EXPIRED` | release | 200, unchanged | none |

## 12. Low‑stock flag

```mermaid
stateDiagram-v2
    [*] --> OK : created (low_stock_notified = false)
    OK --> NOTIFIED : commit / adjust / restock / threshold change leaves available ≤ threshold (send LOW_STOCK once)
    NOTIFIED --> NOTIFIED : more sales while still low (no new notification)
    NOTIFIED --> OK : available rises above threshold (restock, adjust, release, expiry, return, threshold lowered)
```

## 13. Scoped read: staff and shop owner on the same endpoint

```mermaid
sequenceDiagram
    autonumber
    actor A as Staff (inventory:read)
    actor V as Shop owner (store:manage)
    participant GW as api-gateway
    participant IS as inventory-service
    participant VS as vendor-service
    participant DB as Firestore

    A->>GW: GET /api/inventory/{P2} (Bearer ID token)
    GW->>GW: validate token, session check, gateway rule inventory-read (inventory:read present)
    GW->>IS: forward (X-User-Id, X-User-Roles, X-User-Permissions inventory:read)
    IS->>IS: GatewayUserFilter → CurrentUser; readScope() = all stores (no vendor-service call)
    IS->>DB: read inventory_items/P2
    IS-->>A: 200 InventoryResponse (any store)

    V->>GW: GET /api/inventory/{P2} (Bearer ID token)
    GW->>GW: validate token, session check, gateway rule inventory-read (store:manage present)
    GW->>IS: forward (X-User-Id, X-User-Roles, X-User-Permissions store:manage)
    IS->>IS: GatewayUserFilter → CurrentUser
    IS->>VS: GET /internal/vendors/by-user/{userId} (cached 60 s; headers X-User-Id, X-Correlation-Id, no token)
    VS-->>IS: {id 9b2d.., status APPROVED}
    IS->>IS: readScope() = own store 9b2d..
    IS->>DB: read inventory_items/P2
    alt P2.vendorId = 9b2d..
        IS-->>V: 200 InventoryResponse
    else another store
        IS-->>V: 404 INVENTORY_NOT_FOUND
    end
```

**Notes**
- `GET /api/inventory` and `GET /api/inventory/{productId}/movements` resolve the scope the same way. For `GET /api/inventory`, the `vendorId` query filter is honoured for `inventory:read` callers and ignored for own-store callers (always their own store).
- A caller holding both `inventory:read` and `store:manage` reads every store; writes still go through the own-store path of flow 8.
- Both scopes get the same response records; there are no staff-only fields.
- inventory-service validates no token. It trusts the `X-User-*` headers because only the gateway (which strips client-sent copies) and the other services can reach it (`server.address: 127.0.0.1`, or a private container network). `X-User-Permissions` without `X-User-Id` is ignored.
