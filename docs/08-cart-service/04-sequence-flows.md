# Cart Service — Sequence Flows

Participants: **U** customer · **GW** api-gateway · **CS** cart-service · **DB** `cart_db` · **PS** product-service · **IS** inventory-service · **OS** order-service.

## 1. Get cart with live enrichment (happy path, inventory down, product down)

```mermaid
sequenceDiagram
    autonumber
    actor U as Customer (Asha)
    participant GW as api-gateway
    participant CS as cart-service
    participant DB as cart_db
    participant PS as product-service
    participant IS as inventory-service

    U->>GW: GET /api/cart (Bearer Firebase ID token)
    GW->>GW: validate token, session check, rule cart
    GW->>CS: forward with X-User-Id, X-User-Roles, X-User-Permissions
    CS->>CS: GatewayUserFilter, userId = X-User-Id
    CS->>DB: SELECT * FROM carts WHERE user_id = ?
    alt no cart
        CS-->>U: 200 empty cart (items [], subtotal 0.00)
    else cart exists
        CS->>DB: SELECT * FROM cart_items WHERE cart_id = ? ORDER BY added_at
        DB-->>CS: 3 lines (P1 x2, P3 x1, P2 x5)
        par product data (required)
            CS->>PS: POST /internal/products/batch {productIds [P1, P3, P2]}
        and stock (optional)
            CS->>IS: POST /internal/inventory/availability {productIds [P1, P3, P2]}
        end
        alt product-service down or circuit open
            PS--xCS: timeout / 5xx (after 2 retries)
            CS-->>U: 503 DOWNSTREAM_UNAVAILABLE (cannot price the cart)
        else products OK and inventory OK
            PS-->>CS: 3 snapshots (name, sku, price, purchasable, image)
            IS-->>CS: P1 48, P3 20, P2 3
            CS->>CS: assemble lines, P2 gets QUANTITY_EXCEEDS_STOCK
            CS->>CS: subtotal = 2598.00 + 3499.00 (valid lines only)
            CS-->>U: 200 CartResponse (hasIssues true, subtotal 6097.00)
        else products OK but inventory down
            PS-->>CS: 3 snapshots
            IS--xCS: timeout / 5xx / circuit open
            CS->>CS: availability = Optional.empty() (log WARN)
            CS->>CS: assemble without stock fields or stock issues
            CS-->>U: 200 CartResponse (availableQuantity omitted, subtotal 15092.00, all lines valid)
        end
    end
```

**Notes**
- Product and inventory calls run in parallel (`Mono.zip`), so latency ≈ the slower one (≤ 2 s timeout each).
- Product data is mandatory: without prices the cart cannot be shown honestly → `503`/`504`.
- Inventory is optional: "degraded read" per [inter‑service §3](../01-cross-cutting/03-inter-service-communication.md). Stock issues are not computed; checkout remains the real gate.
- A product missing from the batch response → line with `PRODUCT_REMOVED` (no price). A product missing from the availability response (inventory up) → `OUT_OF_STOCK`.
- No DB writes on read. Nothing is cached: prices are always live.

## 2. Add item — all branches

```mermaid
sequenceDiagram
    autonumber
    actor U as Customer (Asha)
    participant CS as cart-service
    participant DB as cart_db
    participant PS as product-service
    participant IS as inventory-service

    U->>CS: POST /api/cart/items {productId P2, quantity 2} (via gateway, X-User-Id)
    CS->>CS: Bean Validation (quantity 1..10)
    CS->>DB: find cart by user_id, find line (cart_id, P2), count lines
    DB-->>CS: existing line P2 qty 5 (or none)
    CS->>CS: newQty = existing + 2 = 7
    alt newQty > 10
        CS-->>U: 400 MAX_QUANTITY_EXCEEDED
    else new line and cart has 50 lines
        CS-->>U: 409 CART_LIMIT_REACHED
    else limits OK
        CS->>PS: POST /internal/products/batch {productIds [P2]}
        alt product-service down
            CS-->>U: 503 DOWNSTREAM_UNAVAILABLE
        else product not returned
            CS-->>U: 404 PRODUCT_NOT_FOUND
        else purchasable false
            CS-->>U: 409 PRODUCT_NOT_PURCHASABLE
        else purchasable
            CS->>IS: POST /internal/inventory/availability {productIds [P2]}
            alt inventory reachable and newQty > available
                IS-->>CS: P2 available 3
                CS-->>U: 409 INSUFFICIENT_STOCK {unavailableItems [P2 requested 7 available 3]}
            else enough stock, or inventory down (check skipped, WARN)
                CS->>DB: BEGIN
                opt no cart yet
                    CS->>DB: INSERT carts (user_id) (duplicate key → reload)
                end
                CS->>DB: SELECT id FROM carts WHERE user_id = ? FOR UPDATE
                CS->>DB: re-read line and count (under lock), re-check 10 / 50
                alt existing line
                    CS->>DB: UPDATE cart_items SET quantity = quantity + 2 WHERE ... AND quantity + 2 ≤ 10
                else new line
                    CS->>DB: INSERT cart_items (P2, 2)
                end
                CS->>DB: UPDATE carts SET updated_at = now
                CS->>DB: COMMIT
                CS->>CS: build enriched cart (flow 1)
                CS-->>U: 200 CartResponse
            end
        end
    end
```

**Notes**
- Cheap local checks (max quantity, line limit) run **before** any HTTP call; they are repeated under the cart lock because a parallel request (two browser tabs, chat + app) may have changed the cart.
- **No HTTP call happens while the transaction is open**: product and stock checks run first, then a short DB transaction.
- The stock check is a hint, not a hold: no reservation is made (see [README §2](README.md#why-the-cart-does-not-reserve-stock)).
- Response is always `200` + full cart, whether the line was created or incremented.
- Not idempotent: a retried add increments again (bounded by 10). The chat assistant should read the cart before re‑adding after an error.

## 3. Update quantity (increase vs decrease)

```mermaid
sequenceDiagram
    autonumber
    actor U as Customer (Asha)
    participant CS as cart-service
    participant DB as cart_db
    participant PS as product-service
    participant IS as inventory-service

    U->>CS: PATCH /api/cart/items/{P2} {quantity q}
    CS->>DB: find cart + line (P2)
    alt line not found
        CS-->>U: 404 CART_ITEM_NOT_FOUND
    else q equals current
        CS-->>U: 200 CartResponse (no write)
    else q greater than current (increase)
        CS->>PS: POST /internal/products/batch {productIds [P2]}
        alt product missing
            CS-->>U: 404 PRODUCT_NOT_FOUND
        else not purchasable
            CS-->>U: 409 PRODUCT_NOT_PURCHASABLE
        else purchasable
            CS->>IS: POST /internal/inventory/availability {productIds [P2]}
            alt q > available
                CS-->>U: 409 INSUFFICIENT_STOCK + unavailableItems
            else enough (or inventory down, check skipped)
                CS->>DB: BEGIN, lock cart, UPDATE quantity = q, touch cart, COMMIT
                CS-->>U: 200 CartResponse
            end
        end
    else q less than current (decrease)
        Note over CS: no downstream checks, always allowed
        CS->>DB: BEGIN, lock cart, UPDATE quantity = q, touch cart, COMMIT
        CS-->>U: 200 CartResponse
    end
```

**Notes**
- Decreasing never depends on other services, so users can always fix `QUANTITY_EXCEEDS_STOCK` or `NOT_PURCHASABLE` lines (building the response still needs product-service).
- `setQuantity` returning 0 rows (line deleted concurrently) → `404 CART_ITEM_NOT_FOUND`.
- PATCH is idempotent: the same `quantity` twice leaves the same state.

## 4. Remove item and clear cart

```mermaid
sequenceDiagram
    autonumber
    actor U as Customer (Asha)
    participant CS as cart-service
    participant DB as cart_db

    alt remove one line
        U->>CS: DELETE /api/cart/items/{P2}
        CS->>DB: BEGIN, SELECT id FROM carts WHERE user_id = ? FOR UPDATE
        alt no cart
            CS-->>U: 404 CART_ITEM_NOT_FOUND
        else cart exists
            CS->>DB: DELETE FROM cart_items WHERE cart_id = ? AND product_id = P2
            alt 0 rows
                CS->>DB: ROLLBACK
                CS-->>U: 404 CART_ITEM_NOT_FOUND
            else 1 row
                CS->>DB: UPDATE carts SET updated_at = now, COMMIT
                CS-->>U: 204 No Content
            end
        end
    else clear the cart
        U->>CS: DELETE /api/cart
        CS->>DB: DELETE FROM carts WHERE user_id = ? (lines cascade)
        CS-->>U: 204 No Content (also when there was no cart)
    end
```

**Notes**
- No downstream calls on deletes.
- Clearing is idempotent; removing a missing line is a `404` so the client learns its view was stale.

## 5. Internal get and clear (checkout, called by order-service)

```mermaid
sequenceDiagram
    autonumber
    participant OS as order-service
    participant CS as cart-service
    participant DB as cart_db
    participant IS as inventory-service

    OS->>CS: GET /internal/carts/{userId} (X-Correlation-Id, X-User-Id, no token)
    Note over OS,CS: reachable only from the same machine / private network
    CS->>DB: SELECT cart by user_id, lines ORDER BY added_at
    alt no cart or no lines
        CS-->>OS: 200 {userId, items []}
        Note over OS: order-service returns 409 CART_EMPTY to the user
    else lines
        CS-->>OS: 200 CartDto {userId, items [{productId, quantity, addedAt}]}
    end
    OS->>OS: product batch, totals, save order PENDING_PAYMENT
    OS->>IS: POST /internal/inventory/reservations
    alt reservation succeeded
        OS->>CS: DELETE /internal/carts/{userId}
        CS->>DB: DELETE FROM carts WHERE user_id = ? (cascade)
        CS-->>OS: 204
        Note over OS,CS: on timeout order-service retries (idempotent delete)
    else insufficient stock
        Note over OS,CS: cart is NOT cleared, the user can fix it and retry
    end
```

**Notes**
- The internal read is raw (no enrichment, no downstream calls): order-service fetches its own product snapshots for pricing, so checkout does not depend on cart-service calling product-service.
- `DELETE` is idempotent (`204` even when already cleared), so order-service can retry it safely. If clearing fails permanently, the order is still valid; the user simply sees the old lines in the cart.
- Checkout re‑validates everything the cart only hinted at (price, purchasability, stock). Cart issues are advisory.
