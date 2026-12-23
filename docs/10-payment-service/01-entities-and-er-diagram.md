# 10.1 — Payment Service: Entities & ER Diagram

Database: `payment_db` · Engine InnoDB · Charset `utf8mb4` · Collation `utf8mb4_0900_ai_ci` · All timestamps UTC `DATETIME(6)` · Money `DECIMAL(12,2)`.

## 1. ER diagram

```mermaid
erDiagram
    payments ||--o{ refunds : "is refunded by"

    payments {
        CHAR(36) id PK "UUID v4, app-generated"
        CHAR(36) order_id "order-service orders.id, no FK"
        CHAR(36) user_id "user-service users.id, no FK"
        DECIMAL amount "precision 12 scale 2, greater than 0"
        CHAR(3) currency "always INR"
        VARCHAR(30) method "PaymentMethod"
        VARCHAR(30) status "PaymentStatus"
        VARCHAR(30) failure_code "nullable, PaymentFailureCode"
        VARCHAR(255) failure_reason "nullable"
        VARCHAR(64) provider_reference "MOCK-XXXXXX"
        VARCHAR(30) card_brand "nullable, CardBrand"
        CHAR(4) card_last4 "nullable"
        VARCHAR(80) upi_id_masked "nullable, as****@okicici"
        VARCHAR(100) idempotency_key UK "pay:orderId:clientKey"
        DECIMAL refunded_amount "precision 12 scale 2, default 0.00"
        DATETIME(6) refunded_at "nullable"
        DATETIME(6) created_at
        DATETIME(6) updated_at
        BIGINT version "optimistic lock"
    }

    refunds {
        CHAR(36) id PK "UUID v4"
        CHAR(36) payment_id FK "payments.id"
        DECIMAL amount "precision 12 scale 2, greater than 0"
        VARCHAR(255) reason
        VARCHAR(100) idempotency_key UK "refund:orderId"
        VARCHAR(64) provider_reference "MOCKRF-XXXXXX"
        DATETIME(6) created_at "append-only, no updated_at"
    }
```

> `order_id` and `user_id` point to **order-service** and **user-service**. They are plain indexed `CHAR(36)` columns with **no foreign key** (cross‑database references are never constrained). The only FK is `refunds.payment_id → payments.id`, inside `payment_db`.
>
> There is **no column for the card token** and no column for the full UPI id. That is deliberate: data you never store cannot leak.

## 2. Table `payments`

One row per charge attempt that reached the provider, successful or declined. A row is never deleted. After insert, only the refund transition changes it (`status`, `refunded_amount`, `refunded_at`, `updated_at`, `version`).

| Column | Type | Null | Default | Constraints | Description |
|---|---|---|---|---|---|
| `id` | `CHAR(36)` | NO | — | PK | Payment id (UUID v4, generated in Java) |
| `order_id` | `CHAR(36)` | NO | — | INDEX | Order being paid (order-service). Several rows per order are possible (declined attempt, then success) |
| `user_id` | `CHAR(36)` | NO | — | INDEX | Customer who pays. Used for ownership on public reads |
| `amount` | `DECIMAL(12,2)` | NO | — | CHECK `> 0` | Charged amount (tax‑inclusive order total) |
| `currency` | `CHAR(3)` | NO | `'INR'` | — | ISO 4217. Always `INR` in v1 |
| `method` | `VARCHAR(30)` | NO | — | — | `PaymentMethod` (validated in Java) |
| `status` | `VARCHAR(30)` | NO | — | — | `PaymentStatus` (validated in Java) |
| `failure_code` | `VARCHAR(30)` | YES | `NULL` | — | `PaymentFailureCode` when `status = FAILED` |
| `failure_reason` | `VARCHAR(255)` | YES | `NULL` | — | Human‑readable decline reason from the provider |
| `provider_reference` | `VARCHAR(64)` | NO | — | — | Provider's transaction id (`MOCK-8F3K2L`). 64 chars leaves room for real providers (`pay_PxYz…`) |
| `card_brand` | `VARCHAR(30)` | YES | `NULL` | — | `CardBrand`. Set for succeeded `CARD` payments |
| `card_last4` | `CHAR(4)` | YES | `NULL` | — | Last 4 digits reported by the provider (`4242`) |
| `upi_id_masked` | `VARCHAR(80)` | YES | `NULL` | — | Masked UPI id for `UPI` payments (succeeded or failed). Max = 2 + 4 + 1 + 64 = 71 chars |
| `idempotency_key` | `VARCHAR(100)` | NO | — | UNIQUE `uk_payments_idempotency_key` | Caller's key. order-service sends `pay:{orderId}:{clientKey}` (77 chars) |
| `refunded_amount` | `DECIMAL(12,2)` | NO | `0.00` | CHECK `0 ≤ refunded_amount ≤ amount` | Sum of refunds. Equals `amount` after the v1 full refund |
| `refunded_at` | `DATETIME(6)` | YES | `NULL` | — | When the payment became `REFUNDED` |
| `created_at` | `DATETIME(6)` | NO | — | — | Charge time (`@CreatedDate`) |
| `updated_at` | `DATETIME(6)` | NO | — | — | Last change (`@LastModifiedDate`) |
| `version` | `BIGINT` | NO | `0` | — | Optimistic lock (`@Version`). Protects the refund transition |

**Indexes**

| Name | Columns | Purpose |
|---|---|---|
| `PRIMARY` | `id` | Lookup by id (`findByIdAndUserId` uses the PK, then checks `user_id`) |
| `uk_payments_idempotency_key` | `idempotency_key` | One payment per key. Serves the replay lookup and turns a concurrent duplicate into MySQL error 1062 |
| `idx_payments_order_id` | `order_id` | `GET /api/payments?orderId=` own view (few rows per order, `user_id` filtered after the seek) and the `orderId` filter of the `payments:read` ledger view |
| `idx_payments_user_id` | `user_id` | `userId` filter of the ledger view (`GET /api/payments` with `payments:read`) |
| `idx_payments_status_created_at` | `status, created_at` | Ledger view (`payments:read`): `WHERE status = ? AND created_at BETWEEN ? AND ? ORDER BY created_at DESC` |

> A ledger listing **without** a status filter sorts on `created_at` with a filesort. That is fine at mock scale. Add `idx_payments_created_at` in a `V2__` migration if the ledger grows large.

**Java entity sketch**

```java
@Table("payments")
@Getter @Setter
public class Payment extends BaseEntity {          // BaseEntity: id, createdAt, updatedAt, isNew (Persistable<String>)
    private String orderId;
    private String userId;
    private BigDecimal amount;
    private String currency;
    private PaymentMethod method;                  // stored as VARCHAR via enum name
    private PaymentStatus status;
    private PaymentFailureCode failureCode;
    private String failureReason;
    private String providerReference;
    private CardBrand cardBrand;
    private String cardLast4;
    private String upiIdMasked;
    private String idempotencyKey;
    private BigDecimal refundedAmount = BigDecimal.ZERO.setScale(2);
    private Instant refundedAt;
    @Version private Long version;                 // null on insert → template sets 0

    public static Payment newCharge(String orderId, String userId, BigDecimal amount,
                                    PaymentMethod method, String idempotencyKey) {
        Payment p = new Payment();
        p.markNew();                               // sets UUID id + isNew = true
        p.setOrderId(orderId);
        p.setUserId(userId);
        p.setAmount(amount);
        p.setCurrency("INR");
        p.setMethod(method);
        p.setIdempotencyKey(idempotencyKey);
        return p;
    }

    public BigDecimal refundableAmount() {
        return amount.subtract(refundedAmount);
    }

    public void markRefunded(BigDecimal refund, Instant at) {
        this.refundedAmount = refundedAmount.add(refund);
        this.status = PaymentStatus.REFUNDED;
        this.refundedAt = at;
    }
}
```

> `Payment` deliberately has no `cardToken` or `upiId` field. `PaymentMapper` builds it from the request, the `ChargeResult` and the masked UPI id, so the raw values never reach the entity.

## 3. Table `refunds`

Append‑only ledger of refunds. In v1 a payment has at most one refund (full refund), but the 1‑to‑many shape is ready for partial refunds.

| Column | Type | Null | Default | Constraints | Description |
|---|---|---|---|---|---|
| `id` | `CHAR(36)` | NO | — | PK | Refund id (UUID v4) |
| `payment_id` | `CHAR(36)` | NO | — | FK `fk_refunds_payment` → `payments(id)` | Refunded payment |
| `amount` | `DECIMAL(12,2)` | NO | — | CHECK `> 0` | Refunded amount |
| `reason` | `VARCHAR(255)` | NO | — | — | Why, e.g. `Order cancelled by customer (USER_REQUESTED)` |
| `idempotency_key` | `VARCHAR(100)` | NO | — | UNIQUE `uk_refunds_idempotency_key` | order-service sends `refund:{orderId}` (43 chars) |
| `provider_reference` | `VARCHAR(64)` | NO | — | — | Provider refund id (`MOCKRF-4N9TXB`) |
| `created_at` | `DATETIME(6)` | NO | — | — | Refund time (`@CreatedDate`) |

> **Deliberate convention exception:** [04 §3](../01-cross-cutting/04-database-strategy.md#3-schema-conventions) says every table has `updated_at`. `refunds` does not, because a refund row is **never updated**. A financial ledger entry that can change is a bug. Corrections would be new rows. Without `updated_at` there is no `version` either.

**Indexes**

| Name | Columns | Purpose |
|---|---|---|
| `PRIMARY` | `id` | Lookup by id |
| `uk_refunds_idempotency_key` | `idempotency_key` | Refund replay lookup and concurrent‑duplicate detection |
| `idx_refunds_payment_id` | `payment_id` | FK index. Loads refunds for one payment or a page of payments (`WHERE payment_id IN (…)`) |

**Java entity sketch**

```java
@Table("refunds")
@Getter @Setter
public class Refund implements Persistable<String> {   // not BaseEntity: no updatedAt on purpose
    @Id private String id;
    private String paymentId;
    private BigDecimal amount;
    private String reason;
    private String idempotencyKey;
    private String providerReference;
    @CreatedDate private Instant createdAt;
    @Transient private boolean isNew;

    public static Refund newRefund(String paymentId, BigDecimal amount, String reason,
                                   String idempotencyKey, String providerReference) {
        Refund r = new Refund();
        r.id = UUID.randomUUID().toString();
        r.isNew = true;
        r.paymentId = paymentId;
        r.amount = amount;
        r.reason = reason;
        r.idempotencyKey = idempotencyKey;
        r.providerReference = providerReference;
        return r;
    }

    @Override public boolean isNew() { return isNew; }
}
```

## 4. Enums

| Enum | Values | Stored as | Notes |
|---|---|---|---|
| `PaymentMethod` | `CARD`, `UPI` | `VARCHAR(30)` | Shared enum ([01 §6](../01-cross-cutting/01-api-conventions.md#6-shared-enums-used-across-services--do-not-rename)). order-service's client DTO uses the same names |
| `PaymentStatus` | `SUCCEEDED`, `FAILED`, `REFUNDED` | `VARCHAR(30)` | Shared enum. `canRefund()` returns `this == SUCCEEDED` |
| `CardBrand` | `VISA`, `MASTERCARD`, `RUPAY`, `UNKNOWN` | `VARCHAR(30)` | From the provider. The mock never returns `RUPAY` (a real provider will) |
| `PaymentFailureCode` | `CARD_DECLINED`, `INSUFFICIENT_FUNDS`, `UPI_DECLINED` | `VARCHAR(30)` | Provider decline reasons. **Not** API error codes: they appear inside a `201` body as `failureCode` |

| `PaymentFailureCode` | Default `failureReason` | Produced by |
|---|---|---|
| `CARD_DECLINED` | `The card was declined by the issuing bank.` | `tok_fail` |
| `INSUFFICIENT_FUNDS` | `The card has insufficient funds.` | `tok_insufficient` |
| `UPI_DECLINED` | `The UPI payment was declined by the payer's bank.` | `fail@upi` |

```java
public enum PaymentStatus {
    SUCCEEDED, FAILED, REFUNDED;
    public boolean canRefund() { return this == SUCCEEDED; }
}
```

> Adding a value (e.g. `NETBANKING`, `EXPIRED_CARD`) needs no DDL change, only a Java change and a docs update. That is why enums are `VARCHAR(30)` and there are no `CHECK … IN (…)` constraints on them.

## 5. Flyway `V1__create_tables.sql`

```sql
-- payment-service schema v1
-- src/main/resources/db/migration/V1__create_tables.sql

CREATE TABLE payments (
    id                  CHAR(36)       NOT NULL,
    order_id            CHAR(36)       NOT NULL,
    user_id             CHAR(36)       NOT NULL,
    amount              DECIMAL(12,2)  NOT NULL,
    currency            CHAR(3)        NOT NULL DEFAULT 'INR',
    method              VARCHAR(30)    NOT NULL,
    status              VARCHAR(30)    NOT NULL,
    failure_code        VARCHAR(30)    NULL,
    failure_reason      VARCHAR(255)   NULL,
    provider_reference  VARCHAR(64)    NOT NULL,
    card_brand          VARCHAR(30)    NULL,
    card_last4          CHAR(4)        NULL,
    upi_id_masked       VARCHAR(80)    NULL,
    idempotency_key     VARCHAR(100)   NOT NULL,
    refunded_amount     DECIMAL(12,2)  NOT NULL DEFAULT 0.00,
    refunded_at         DATETIME(6)    NULL,
    created_at          DATETIME(6)    NOT NULL,
    updated_at          DATETIME(6)    NOT NULL,
    version             BIGINT         NOT NULL DEFAULT 0,
    CONSTRAINT pk_payments PRIMARY KEY (id),
    CONSTRAINT uk_payments_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT chk_payments_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_payments_refunded_range CHECK (refunded_amount >= 0 AND refunded_amount <= amount),
    CONSTRAINT chk_payments_card_last4 CHECK (card_last4 IS NULL OR card_last4 REGEXP '^[0-9]{4}$'),
    CONSTRAINT chk_payments_failure_consistent CHECK (
        (status = 'FAILED' AND failure_code IS NOT NULL)
        OR (status <> 'FAILED' AND failure_code IS NULL)),
    CONSTRAINT chk_payments_refunded_at CHECK (
        (status = 'REFUNDED' AND refunded_at IS NOT NULL)
        OR (status <> 'REFUNDED' AND refunded_at IS NULL))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_payments_order_id ON payments (order_id);
CREATE INDEX idx_payments_user_id ON payments (user_id);
CREATE INDEX idx_payments_status_created_at ON payments (status, created_at);

CREATE TABLE refunds (
    id                  CHAR(36)       NOT NULL,
    payment_id          CHAR(36)       NOT NULL,
    amount              DECIMAL(12,2)  NOT NULL,
    reason              VARCHAR(255)   NOT NULL,
    idempotency_key     VARCHAR(100)   NOT NULL,
    provider_reference  VARCHAR(64)    NOT NULL,
    created_at          DATETIME(6)    NOT NULL,      -- append-only: no updated_at, no version
    CONSTRAINT pk_refunds PRIMARY KEY (id),
    CONSTRAINT uk_refunds_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT fk_refunds_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    CONSTRAINT chk_refunds_amount_positive CHECK (amount > 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_refunds_payment_id ON refunds (payment_id);
```

> The `CHECK` constraints back up rules the Java code already enforces (positive amounts, refund never above the charge, failure code only on `FAILED`, `refunded_at` only on `REFUNDED`). MySQL 8.0.16+ enforces `CHECK`. A violation surfaces as a 500 `INTERNAL_ERROR`, because it means a bug, not bad input.
>
> `fk_refunds_payment` has no `ON DELETE CASCADE`: payments are never deleted.

## 6. Sample data

`db/local/R__seed.sql` (local profile only). Users: Asha Rao `3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22`, Vikram Nair `8d4e2f1a-6b3c-4d5e-a7f8-9b0c1d2e3f4a`.

**`payments`**

| id | order_id | user_id | amount | method | status | failure_code | provider_reference | card_brand | card_last4 | upi_id_masked | idempotency_key | refunded_amount | refunded_at | created_at |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| `4a3b2c1d-9e8f-4a7b-8c6d-5e4f3a2b1c0d` | `7c9e6679-7425-40de-944b-e07fc1f90ae7` (ORD‑20261014‑7KQ2M9) | Asha | 2647.00 | CARD | SUCCEEDED | — | `MOCK-8F3K2L` | VISA | 4242 | — | `pay:7c9e6679-7425-40de-944b-e07fc1f90ae7:2d9f6b3a-4c5e-4f70-8b1c-8d9e0f1a2b3c` | 0.00 | — | 2026-10-14 10:16:02.000000 |
| `c2d3e4f5-6a7b-4c8d-9e0f-1a2b3c4d5e6f` | `b1f4e7a2-3c5d-4e8f-9a0b-1c2d3e4f5a6b` | Asha | 1299.00 | UPI | FAILED | UPI_DECLINED | `MOCK-7QH2ZD` | — | — | `fa****@upi` | `pay:b1f4e7a2-3c5d-4e8f-9a0b-1c2d3e4f5a6b:5e6f7a8b-9c0d-4e1f-8a2b-3c4d5e6f7a8b` | 0.00 | — | 2026-10-13 18:42:10.000000 |
| `5f6e7d8c-1b2a-4c3d-9e8f-7a6b5c4d3e2f` | `e3a9c1d7-5b2f-4a6e-8c0d-2f4b6d8e0a1c` | Vikram | 4999.00 | CARD | REFUNDED | — | `MOCK-3RW8KC` | MASTERCARD | 4444 | — | `pay:e3a9c1d7-5b2f-4a6e-8c0d-2f4b6d8e0a1c:0a1b2c3d-4e5f-4a6b-9c7d-8e9f0a1b2c3d` | 4999.00 | 2026-10-12 15:30:00.000000 | 2026-10-12 09:05:44.000000 |

The failed row has `failure_reason = 'The UPI payment was declined by the payer''s bank.'`. All rows have `currency = 'INR'`. `version` is 0 for the first two rows and 1 for the refunded one.

**`refunds`**

| id | payment_id | amount | reason | idempotency_key | provider_reference | created_at |
|---|---|---|---|---|---|---|
| `9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b` | `5f6e7d8c-1b2a-4c3d-9e8f-7a6b5c4d3e2f` | 4999.00 | Order cancelled by customer (USER_REQUESTED) | `refund:e3a9c1d7-5b2f-4a6e-8c0d-2f4b6d8e0a1c` | `MOCKRF-4N9TXB` | 2026-10-12 15:30:00.000000 |

```sql
-- db/local/R__seed.sql (excerpt)
INSERT INTO payments (id, order_id, user_id, amount, currency, method, status, failure_code, failure_reason,
                      provider_reference, card_brand, card_last4, upi_id_masked, idempotency_key,
                      refunded_amount, refunded_at, created_at, updated_at, version)
VALUES ('4a3b2c1d-9e8f-4a7b-8c6d-5e4f3a2b1c0d', '7c9e6679-7425-40de-944b-e07fc1f90ae7',
        '3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22', 2647.00, 'INR', 'CARD', 'SUCCEEDED', NULL, NULL,
        'MOCK-8F3K2L', 'VISA', '4242', NULL,
        'pay:7c9e6679-7425-40de-944b-e07fc1f90ae7:2d9f6b3a-4c5e-4f70-8b1c-8d9e0f1a2b3c',
        0.00, NULL, '2026-10-14 10:16:02.000000', '2026-10-14 10:16:02.000000', 0)
ON DUPLICATE KEY UPDATE id = id;
```
