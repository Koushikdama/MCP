# 10.4 — Payment Service: Sequence Flows

Participants used below:

| Alias | Who |
|---|---|
| `C` | Customer (Postman, MCP chat) |
| `GW` | api-gateway |
| `OS` | order-service (the only internal caller) |
| `IC` | `InternalPaymentController` |
| `PS` / `RS` / `QS` | `PaymentService` / `RefundService` / `PaymentQueryService` |
| `PV` | `MockPaymentProvider` (behind `PaymentProvider`) |
| `DB` | `payment_db` |

## 1. Charge: success

```mermaid
sequenceDiagram
    autonumber
    participant OS as order-service
    participant IC as InternalPaymentController
    participant PS as PaymentService
    participant PV as MockPaymentProvider
    participant DB as payment_db

    OS->>IC: POST /internal/payments (X-Correlation-Id, X-User-Id, no token) CARD tok_visa 2647.00 INR
    IC->>IC: Bean Validation
    alt body invalid
        IC-->>OS: 400 VALIDATION_FAILED
    else valid
        IC->>PS: charge(request)
        PS->>PS: PaymentDetailsValidator (cardToken format)
        alt cardToken missing or bad format
            PS--xIC: InvalidPaymentDetailsException
            IC-->>OS: 400 INVALID_PAYMENT_DETAILS
        else details valid
            PS->>DB: SELECT * FROM payments WHERE idempotency_key = ?
            DB-->>PS: no row
            Note over PS,DB: Detached from the HTTP subscription from here on
            PS->>PV: charge(ChargeCommand incl. idempotencyKey)
            Note over PV: Mono.delay 300 ms
            PV-->>PS: approved, VISA, 4242, MOCK-8F3K2L
            PS->>DB: INSERT payments (SUCCEEDED, VISA, 4242, no token)
            DB-->>PS: 1 row
            PS->>PS: INFO Payment succeeded, payments_succeeded_total +1
            PS-->>IC: ChargeOutcome(created = true)
            IC-->>OS: 201 Created, Location /api/payments/4a3b2c1d..., PaymentDto SUCCEEDED
        end
    end
```

**Notes**
- No DB transaction is open while the provider works. The insert is a single statement.
- The token is passed to the provider in memory and dropped. Only `card_brand` and `card_last4` reach the row.
- order-service then commits the inventory reservation and moves the order to `CONFIRMED` (see the order-service docs).

## 2. Charge: decline

```mermaid
sequenceDiagram
    autonumber
    actor C as Customer
    participant GW as api-gateway
    participant OS as order-service
    participant PS as PaymentService
    participant PV as MockPaymentProvider
    participant DB as payment_db

    C->>GW: POST /api/orders/7c9e6679.../pay (Idempotency-Key, cardToken tok_fail)
    GW->>OS: forward (token validated by GW, X-User-* headers)
    OS->>PS: POST /internal/payments key pay:7c9e6679...:8c1d2e3f...
    PS->>DB: SELECT by idempotency_key
    DB-->>PS: no row
    PS->>PV: charge(tok_fail)
    PV-->>PS: declined, CARD_DECLINED, MOCK-K5V1MP
    PS->>DB: INSERT payments (FAILED, failure_code CARD_DECLINED)
    DB-->>PS: 1 row
    PS->>PS: WARN Payment declined failureCode=CARD_DECLINED
    PS->>PS: payments_failed_total with failureCode CARD_DECLINED +1
    PS-->>OS: 201 Created, PaymentDto status FAILED
    OS->>OS: order PAYMENT_FAILED (reservation kept until expiry)
    OS-->>C: 402 PAYMENT_DECLINED
```

**Notes**
- **A decline is a business outcome, not an HTTP error.** payment-service answers `201` with `status: FAILED`. order-service turns it into `402 PAYMENT_DECLINED` for the customer.
- The failed row is final. To retry, the customer sends a new `Idempotency-Key`, so order-service sends a new internal key and a new payment row is created.
- Declines are logged at WARN (expected but notable) and counted per `failureCode`.

## 3. Idempotent replay: same key (match and mismatch)

```mermaid
sequenceDiagram
    autonumber
    participant OS as order-service
    participant PS as PaymentService
    participant PV as MockPaymentProvider
    participant DB as payment_db

    OS->>PS: POST /internal/payments key pay:7c9e6679...:2d9f6b3a...
    PS->>PS: Bean Validation + PaymentDetailsValidator
    PS->>DB: SELECT by idempotency_key
    DB-->>PS: existing payment 4a3b2c1d... (SUCCEEDED)
    alt orderId, userId, amount and method all match
        Note over PS,PV: No provider call, no INSERT, no metrics
        PS-->>OS: 200 OK, original PaymentDto (same id, same createdAt)
    else any of them differs (e.g. amount 2500.00)
        PS->>PS: WARN Idempotency key reused with a different request
        PS-->>OS: 422 IDEMPOTENCY_KEY_REUSED
    end
```

**Notes**
- The fingerprint is `orderId`, `userId`, `amount` (`BigDecimal.compareTo`, so `2647.0` equals `2647.00`) and `method`. The card token is not part of it (it is never stored).
- A replay returns whatever the original outcome was, including `FAILED`. It never re‑tries a declined payment.
- order-service builds the key as `"pay:" + orderId + ":" + clientIdempotencyKey`, so a customer's retry with the same `Idempotency-Key` always lands here.

## 4. Concurrent duplicate charge (same key, both in flight)

```mermaid
sequenceDiagram
    autonumber
    participant A as order-service call A
    participant B as order-service call B
    participant PS as PaymentService
    participant PV as MockPaymentProvider
    participant DB as payment_db

    par call A
        A->>PS: charge key K
        PS->>DB: SELECT by K
        DB-->>PS: no row
        PS->>PV: charge (A)
    and call B, a few ms later
        B->>PS: charge key K
        PS->>DB: SELECT by K
        DB-->>PS: no row (A not inserted yet)
        PS->>PV: charge (B)
    end
    PV-->>PS: A approved, MOCK-8F3K2L
    PS->>DB: INSERT payments key K (A)
    DB-->>PS: 1 row
    PS-->>A: 201 Created, PaymentDto 4a3b2c1d...
    PV-->>PS: B approved, MOCK-3RW8KC
    PS->>DB: INSERT payments key K (B)
    DB-->>PS: error 1062 Duplicate entry on uk_payments_idempotency_key
    PS->>DB: SELECT by K
    DB-->>PS: row inserted by A
    PS->>PS: fingerprint check (same request, so it matches)
    PS-->>B: 200 OK, PaymentDto 4a3b2c1d... (A's payment)
```

**Notes**
- The unique index is the real guard. The `SELECT` before the provider call is only an optimisation for the common replay case.
- B's provider charge was a second mock charge. That is harmless for the mock. A real provider receives the same key from both calls and returns A's charge to B, so the customer is charged once.
- `DbErrors.isDuplicateKey` recognises Spring's `DuplicateKeyException` and, as a fallback, a `DataIntegrityViolationException` whose cause carries MySQL error 1062. Other integrity errors are not swallowed.

## 5. Slow token vs order-service 5 s timeout

```mermaid
sequenceDiagram
    autonumber
    actor C as Customer
    participant OS as order-service
    participant PY as payment-service
    participant PV as MockPaymentProvider
    participant DB as payment_db

    C->>OS: POST /api/orders/7c9e6679.../pay (Idempotency-Key 2d9f6b3a..., tok_slow)
    OS->>PY: POST /internal/payments key pay:7c9e6679...:2d9f6b3a... (timeout 5 s, no retry)
    PY->>DB: SELECT by key
    DB-->>PY: no row
    PY->>PV: charge(tok_slow), detached from the HTTP request
    Note over PV: Mono.delay 6 s
    Note over OS: t = 5 s, WebClient timeout, connection closed
    OS-->>C: 504 DOWNSTREAM_TIMEOUT (order stays PENDING_PAYMENT)
    PV-->>PY: approved, VISA, 4242 (t about 6 s)
    PY->>DB: INSERT payments SUCCEEDED
    Note over PY,DB: Row committed although nobody is listening. The response is discarded.

    C->>OS: retry POST /pay with the SAME Idempotency-Key
    OS->>PY: POST /internal/payments, same key
    alt first charge already committed (usual case)
        PY->>DB: SELECT by key
        DB-->>PY: SUCCEEDED row 4a3b2c1d...
        PY-->>OS: 200 OK, replayed PaymentDto SUCCEEDED (fast, no provider call)
        OS->>OS: commit reservation, order CONFIRMED
        OS-->>C: 200 order CONFIRMED
    else retry arrives while the first charge is still in flight
        PY->>DB: SELECT by key
        DB-->>PY: no row yet
        PY->>PV: charge(tok_slow) again, 6 s
        Note over OS: this call also times out at 5 s, so the customer gets 504 again
        PV-->>PY: approved
        PY->>DB: INSERT, error 1062 (first insert won)
        PY->>DB: SELECT by key, existing SUCCEEDED row, response discarded
        Note over C,OS: The next retry with the same key hits the usual case above
    end
```

**Notes**
- **Why `tok_slow` exists:** it is the only way to reproduce "payment-service is slower than order-service's 5 s budget" on a laptop. `shopmcp.payment.mock.slow-latency` (6 s) must stay above order-service's payment timeout.
- **Detached charge:** the provider call + insert run on their own subscription (`Mono.fromFuture(work.toFuture(), true)`), so order-service's disconnect does not cancel them. Without this, the 6 s charge would be cancelled at 5 s and no row would exist, while a real provider might already have taken the money.
- **No double charge:** both calls carry the same key. The unique index lets only one row exist, and a real provider deduplicates the second charge by the same key.
- order-service does **not** auto‑retry (its 5 s budget has no room). The customer retries with the same `Idempotency-Key`. order-service must not store the 504 as the final result for that key, otherwise the retry would never reach payment-service (see the order-service docs).
- The customer never sees a "pending" payment here: either the replay returns `SUCCEEDED`, or the order later expires (15 minutes) and order-service releases the stock. In the unlikely case that an order expires with a `SUCCEEDED` payment row, the payment ledger (`GET /api/payments` with `payments:read`) shows it and order-service's expiry handling decides on a refund.

## 6. Refund: success

```mermaid
sequenceDiagram
    autonumber
    participant OS as order-service
    participant IC as InternalPaymentController
    participant RS as RefundService
    participant PV as MockPaymentProvider
    participant DB as payment_db

    OS->>IC: POST /internal/payments/4a3b2c1d.../refunds 2647.00 key refund:7c9e6679... (no token)
    IC->>IC: Bean Validation
    IC->>RS: refund(paymentId, request)
    RS->>DB: SELECT * FROM refunds WHERE idempotency_key = ?
    DB-->>RS: no row
    RS->>DB: SELECT * FROM payments WHERE id = ?
    alt payment not found
        RS--xIC: PaymentNotFoundException
        IC-->>OS: 404 PAYMENT_NOT_FOUND
    else found (SUCCEEDED, amount 2647.00, refunded 0.00, version 0)
        RS->>RS: status SUCCEEDED and 2647.00 equals 2647.00 minus 0.00
        RS->>PV: refund(MOCK-8F3K2L, 2647.00, key)
        Note over PV: Mono.delay 300 ms
        PV-->>RS: MOCKRF-K5V1MP
        Note over RS,DB: One transaction (TransactionalOperator)
        RS->>DB: INSERT refunds (2647.00, reason, key, MOCKRF-K5V1MP)
        RS->>DB: UPDATE payments SET status REFUNDED, refunded_amount 2647.00, refunded_at, version 1 WHERE id = ? AND version = 0
        DB-->>RS: 1 row, COMMIT
        RS->>RS: INFO Refund completed, refunds_total +1
        RS-->>IC: PaymentDto REFUNDED
        IC-->>OS: 200 OK, PaymentDto status REFUNDED
    end
```

**Notes**
- The provider is called **before** the transaction and never inside it. The transaction covers only the two local writes.
- The refund row is inserted before the payment update on purpose: a same‑key race then fails on the unique index (replay), a different‑key race on `@Version` (409). See §8.
- order-service sends `"refund:" + orderId`. One order is refunded at most once, so the key is stable across order-service retries.

## 7. Refund: idempotent replay and REFUND_NOT_ALLOWED

```mermaid
sequenceDiagram
    autonumber
    participant OS as order-service
    participant RS as RefundService
    participant PV as MockPaymentProvider
    participant DB as payment_db

    OS->>RS: POST /internal/payments/{paymentId}/refunds key refund:7c9e6679...
    RS->>DB: SELECT refunds by idempotency_key
    alt refund exists for this paymentId
        RS->>DB: SELECT payment by id
        DB-->>RS: payment (REFUNDED)
        Note over RS,PV: No provider call, no new refund row
        RS-->>OS: 200 OK, current PaymentDto REFUNDED
    else refund exists for another payment
        RS-->>OS: 422 IDEMPOTENCY_KEY_REUSED
    else no refund with this key
        RS->>DB: SELECT payment by id
        alt status FAILED (no money was taken)
            RS-->>OS: 409 REFUND_NOT_ALLOWED
        else status REFUNDED (refunded earlier with another key)
            RS-->>OS: 409 REFUND_NOT_ALLOWED
        else SUCCEEDED but amount is not the full refundable amount (e.g. 1000.00 of 2647.00)
            RS-->>OS: 409 REFUND_NOT_ALLOWED
        else SUCCEEDED and full amount
            Note over RS,DB: continue as in section 6
        end
    end
```

**Notes**
- Replays return the payment's **current** state, not a stored response. For a refund that is always `REFUNDED`, which is exactly what order-service needs.
- `REFUND_NOT_ALLOWED` is logged at WARN with `paymentId`, `status` and the requested amount.
- Partial refunds are out of scope for v1. The `refunded_amount` column and the 1‑to‑many `refunds` table let v2 relax rule 11 without a schema change.

## 8. Concurrent refunds

```mermaid
sequenceDiagram
    autonumber
    participant A as caller A
    participant B as caller B
    participant RS as RefundService
    participant DB as payment_db

    Note over A,DB: Both read the payment at version 0 and both called the provider
    A->>RS: refund, key K1
    B->>RS: refund, key K2 or K1
    RS->>DB: TX A - INSERT refunds K1, UPDATE payments WHERE version = 0
    DB-->>RS: TX A committed, version 1
    alt B uses the same key K1
        RS->>DB: TX B - INSERT refunds K1
        DB-->>RS: error 1062 on uk_refunds_idempotency_key, rollback
        RS->>DB: SELECT refund by K1, then payment
        RS-->>B: 200 OK, PaymentDto REFUNDED
    else B uses a different key K2
        RS->>DB: TX B - INSERT refunds K2, UPDATE payments WHERE version = 0
        DB-->>RS: 0 rows updated, OptimisticLockingFailureException, rollback (K2 row gone)
        RS->>DB: SELECT payment
        DB-->>RS: REFUNDED
        RS-->>B: 409 REFUND_NOT_ALLOWED (already refunded)
    end
```

**Notes**
- The rollback removes B's `refunds` row, so the ledger never shows a refund that did not happen locally.
- In the different‑key case the mock provider was called twice. A real provider rejects the second full refund because nothing is left to refund. In production, alert on this case (WARN `Refund lost optimistic lock`).

## 9. Reads: own view and `payments:read` view

Both reads go through gateway rule `payments-read` (`payments:read` or `payments:read:own`). The gateway validates the token, strips client-sent `X-User-*` headers and forwards `X-User-Id`, `X-User-Roles` and `X-User-Permissions` (plus `X-User-Email` / `X-User-Name` when present); `GatewayUserFilter` builds the `CurrentUser` and `PaymentController` picks the view from its permissions. There is no role or permission guard inside payment-service.

### 9.1 Customer reads own payments

```mermaid
sequenceDiagram
    autonumber
    actor C as Customer (Asha)
    participant GW as api-gateway
    participant PC as PaymentController
    participant QS as PaymentQueryService
    participant DB as payments store

    C->>GW: GET /api/payments/4a3b2c1d... (Bearer TOKEN)
    GW->>GW: validate token, rule payments-read, Asha holds payments:read:own, else 401 or 403
    GW->>PC: forward with X-User-Id 3f2b8c1e..., X-User-Permissions payments:read:own,...
    PC->>PC: CurrentUserResolver, userId = X-User-Id 3f2b8c1e..., no payments:read
    PC->>QS: findOwnById(userId, paymentId)
    QS->>DB: payment by id, kept only if userId matches
    alt not found (unknown id or another user's payment)
        QS--xPC: PaymentNotFoundException
        PC-->>C: 404 PAYMENT_NOT_FOUND
    else found
        QS->>DB: refunds of the payment, oldest first
        QS-->>PC: PaymentResponse (no userId, brand and last4 only, no key)
        PC-->>C: 200 OK
    end

    C->>GW: GET /api/payments?orderId=7c9e6679...
    GW->>PC: forward with X-User-Id, X-User-Permissions
    alt orderId missing
        PC-->>C: 400 VALIDATION_FAILED (field orderId)
    else orderId present
        PC->>QS: findOwnByOrder(userId, orderId, page)
        QS->>DB: payments where orderId and userId, newest first
        QS->>QS: cut page and size slice
        QS->>DB: refunds where paymentId in (slice ids)
        QS-->>PC: PageResponse, empty if the order is not Asha's
        PC-->>C: 200 OK, PageResponse
    end
```

### 9.2 Caller with `payments:read` lists payments

```mermaid
sequenceDiagram
    autonumber
    actor A as Staff (payments:read)
    participant GW as api-gateway
    participant PC as PaymentController
    participant QS as PaymentQueryService
    participant QR as PaymentQueryRepository
    participant DB as payments store

    A->>GW: GET /api/payments (status FAILED, from, to, page 0, size 20)
    GW->>GW: rule payments-read, caller holds payments:read, else 401 or 403
    GW->>PC: forward with X-User-Id, X-User-Permissions payments:read,...
    alt invalid params (bad sort field, size over 100, from not before to)
        PC-->>A: 400 VALIDATION_FAILED with errors
    else valid
        PC->>PC: CurrentUser.hasPermission(PAYMENTS_READ) is true
        PC->>QS: search(request)
        par page
            QS->>QR: search(criteria, sort, page)
            QR->>DB: payments matching filters, sorted, offset and limit
        and count
            QS->>QR: count(criteria)
            QR->>DB: count with the same filters
        end
        QS->>QS: Mono.zip(page, count)
        QS->>DB: refunds where paymentId in (page ids)
        QS-->>PC: PageResponse of PaymentResponse (with userId)
        PC-->>A: 200 OK
    end
```

`GET /api/payments/{paymentId}` with `payments:read` follows the same pattern: `PaymentController.getById` calls `findById(paymentId)` with no ownership filter and the response includes `userId`.

**Notes**
- Ownership is part of the query on every own-view read. The `payments:read` view has no ownership filter. Whether a caller may reach the endpoint at all is gateway rule `payments-read`; `payments:read` is held by system `ADMIN` and by any custom role granted it (e.g. `SUPPORT_AGENT`).
- Payment-service trusts the `X-User-*` headers as they arrive; it validates no token. The protection is that only the gateway can reach it (`server.address: 127.0.0.1`, or a private network where only the gateway is exposed) and the gateway strips client-sent `X-User-*` headers. `X-User-Permissions` without `X-User-Id` is ignored, so such a call gets `401 UNAUTHORIZED`.
- Refunds are fetched with one `IN (…)` query per page, never one query per payment.
- The status + date range index serves the ledger filters. The `orderId` + `userId` + `createdAt` index serves the own by‑order list.

## 10. Payment status state machine

```mermaid
stateDiagram-v2
    [*] --> SUCCEEDED : provider approved (201)
    [*] --> FAILED : provider declined (201)
    SUCCEEDED --> REFUNDED : full refund (200)
    SUCCEEDED --> [*]
    FAILED --> [*]
    REFUNDED --> [*]
    note right of FAILED : Terminal. A retry is a new payment with a new key.
    note right of REFUNDED : Terminal. refunded_amount equals amount.
```

| From | To | Trigger | Guard | Side effects |
|---|---|---|---|---|
| — | `SUCCEEDED` | `POST /internal/payments` | Provider approved | Insert row with brand/last4 or masked UPI, `payments_succeeded_total` +1 |
| — | `FAILED` | `POST /internal/payments` | Provider declined | Insert row with `failure_code`/`failure_reason`, WARN log, `payments_failed_total{failureCode}` +1 |
| `SUCCEEDED` | `REFUNDED` | `POST /internal/payments/{id}/refunds` | Amount = `amount − refunded_amount`, `@Version` matches | Insert `refunds` row, set `refunded_amount`, `refunded_at`, `refunds_total` +1 |
| `FAILED` / `REFUNDED` | anything | refund | — | `409 REFUND_NOT_ALLOWED` |

There is no `PENDING` state: the row is written only once the provider has answered ([README rule 7](README.md#7-business-rules)).
