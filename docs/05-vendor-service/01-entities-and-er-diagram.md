# 05.1 — Vendor Service: Entities & ER Diagram

Database: `vendor_db` · Engine InnoDB · Charset `utf8mb4` · Collation `utf8mb4_0900_ai_ci` · All timestamps UTC `DATETIME(6)`.

## 1. ER diagram

```mermaid
erDiagram
    vendors ||--o{ vendor_status_history : "has status changes"

    vendors {
        CHAR(36) id PK "UUID v4, app-generated"
        CHAR(36) user_id UK "user-service users.id, no FK"
        VARCHAR(100) store_name UK "case-insensitive unique"
        VARCHAR(120) slug UK "derived from store_name"
        VARCHAR(1000) description "nullable"
        VARCHAR(254) business_email "private"
        VARCHAR(13) business_phone "private, +91XXXXXXXXXX"
        CHAR(15) gstin "private"
        VARCHAR(120) pickup_line1 "private"
        VARCHAR(120) pickup_line2 "nullable, private"
        VARCHAR(60) pickup_city
        VARCHAR(60) pickup_state
        CHAR(6) pickup_postal_code
        CHAR(2) pickup_country "always IN"
        VARCHAR(30) status "VendorStatus"
        VARCHAR(500) rejection_reason "nullable"
        VARCHAR(500) suspension_reason "nullable"
        DATETIME(6) approved_at "nullable"
        CHAR(36) approved_by "admin users.id, no FK"
        DATETIME(6) created_at
        DATETIME(6) updated_at
        BIGINT version "optimistic lock"
    }

    vendor_status_history {
        CHAR(36) id PK "UUID v4"
        CHAR(36) vendor_id FK "vendors.id"
        VARCHAR(30) from_status "null on first application"
        VARCHAR(30) to_status
        VARCHAR(500) reason "nullable"
        CHAR(36) changed_by "users.id of applicant or admin, no FK"
        DATETIME(6) created_at
    }
```

> `user_id`, `approved_by` and `changed_by` point to **user-service** users. They are plain indexed `CHAR(36)` columns with **no foreign key** (cross‑database references are never constrained). The only FK is `vendor_status_history.vendor_id → vendors.id`, which lives in the same database.

## 2. Table `vendors`

One row per user who has ever applied. The row is updated in place through the whole lifecycle, including re‑application after rejection.

| Column | Type | Null | Default | Constraints | Description |
|---|---|---|---|---|---|
| `id` | `CHAR(36)` | NO | — | PK | Vendor id (UUID v4, generated in Java) |
| `user_id` | `CHAR(36)` | NO | — | UNIQUE `uk_vendors_user_id` | Owner. One vendor per user |
| `store_name` | `VARCHAR(100)` | NO | — | UNIQUE `uk_vendors_store_name` | Display name. Uniqueness is case‑ and accent‑insensitive through the collation |
| `slug` | `VARCHAR(120)` | NO | — | UNIQUE `uk_vendors_slug` | URL‑friendly name, e.g. `acme-audio` |
| `description` | `VARCHAR(1000)` | YES | `NULL` | — | Store description shown publicly |
| `ratingAverage`, `ratingCount` | number | YES | absent = `0.0` / `0` | — | Rating of the visible reviews, pushed by product-service |
| `business_email` | `VARCHAR(254)` | NO | — | — | Contact email. **Never public** |
| `business_phone` | `VARCHAR(13)` | NO | — | — | `+91` followed by 10 digits. **Never public** |
| `gstin` | `CHAR(15)` | NO | — | — | GST identification number, upper‑case. **Never public** |
| `pickup_line1` | `VARCHAR(120)` | NO | — | — | Pickup address line 1. **Never public** |
| `pickup_line2` | `VARCHAR(120)` | YES | `NULL` | — | Pickup address line 2. **Never public** |
| `pickup_city` | `VARCHAR(60)` | NO | — | — | City (public, "ships from") |
| `pickup_state` | `VARCHAR(60)` | NO | — | — | State (public) |
| `pickup_postal_code` | `CHAR(6)` | NO | — | — | Indian PIN code |
| `pickup_country` | `CHAR(2)` | NO | `'IN'` | — | ISO 3166‑1 alpha‑2. Always `IN` |
| `status` | `VARCHAR(30)` | NO | `'PENDING'` | — | `VendorStatus` (validated in Java) |
| `rejection_reason` | `VARCHAR(500)` | YES | `NULL` | — | Set on reject. Cleared on re‑apply |
| `suspension_reason` | `VARCHAR(500)` | YES | `NULL` | — | Set on suspend. Cleared on reactivate |
| `approved_at` | `DATETIME(6)` | YES | `NULL` | — | First approval time. Kept across suspend/reactivate |
| `approved_by` | `CHAR(36)` | YES | `NULL` | — | Admin user id who approved |
| `created_at` | `DATETIME(6)` | NO | — | — | First application time (`@CreatedDate`) |
| `updated_at` | `DATETIME(6)` | NO | — | — | Last change (`@LastModifiedDate`) |
| `version` | `BIGINT` | NO | `0` | — | Optimistic lock (`@Version`) |

**Indexes**

| Name | Columns | Purpose |
|---|---|---|
| `PRIMARY` | `id` | Lookup by id |
| `uk_vendors_user_id` | `user_id` | One vendor per user. Also serves `GET /internal/vendors/by-user/{userId}` |
| `uk_vendors_store_name` | `store_name` | Unique store names |
| `uk_vendors_slug` | `slug` | Unique slugs |
| `idx_vendors_status_store_name` | `status, store_name` | Public list (`status = 'APPROVED' ORDER BY store_name`) |
| `idx_vendors_status_created_at` | `status, created_at` | `GET /api/vendors` with `vendors:read`, filtered by status, newest first |

> **Search note:** `?search=` uses `store_name LIKE CONCAT('%', :term, '%')`. A leading wildcard can't use an index, which is fine at marketplace scale (hundreds to low thousands of vendors). Escape `%`, `_` and `\` in the term before binding it.

**Java entity sketch**

```java
@Table("vendors")
@Getter @Setter
public class Vendor extends BaseEntity {          // BaseEntity: id, createdAt, updatedAt, isNew (Persistable<String>)
    private String userId;
    private String storeName;
    private String slug;
    private String description;
    private String businessEmail;
    private String businessPhone;
    private String gstin;
    private String pickupLine1;
    private String pickupLine2;
    private String pickupCity;
    private String pickupState;
    private String pickupPostalCode;
    private String pickupCountry = "IN";
    private VendorStatus status;                  // stored as VARCHAR via enum name
    private String rejectionReason;
    private String suspensionReason;
    private Instant approvedAt;
    private String approvedBy;
    @Version private Long version;

    public static Vendor newApplication(String userId) {
        Vendor v = new Vendor();
        v.markNew();                              // sets UUID id + isNew = true
        v.setUserId(userId);
        v.setStatus(VendorStatus.PENDING);
        return v;
    }
}
```

> R2DBC has no `@Embedded` support that we rely on, so the pickup address is stored as flat `pickup_*` columns and assembled into `PickupAddressResponse` by `VendorMapper`.

## 3. Table `vendor_status_history`

Append‑only audit trail. One row per status change, written in the same transaction as the `vendors` update.

| Column | Type | Null | Default | Constraints | Description |
|---|---|---|---|---|---|
| `id` | `CHAR(36)` | NO | — | PK | UUID v4 |
| `vendor_id` | `CHAR(36)` | NO | — | FK `fk_vsh_vendor` → `vendors(id)` | The vendor |
| `from_status` | `VARCHAR(30)` | YES | `NULL` | — | Previous status. `NULL` for the very first application |
| `to_status` | `VARCHAR(30)` | NO | — | — | New status |
| `reason` | `VARCHAR(500)` | YES | `NULL` | — | Reject/suspend reason. `NULL` otherwise |
| `changed_by` | `CHAR(36)` | NO | — | — | Acting user id (applicant on apply, admin otherwise) |
| `created_at` | `DATETIME(6)` | NO | — | — | When the change happened |

**Indexes**

| Name | Columns | Purpose |
|---|---|---|
| `PRIMARY` | `id` | — |
| `idx_vsh_vendor_created_at` | `vendor_id, created_at` | History of one vendor in order (also backs the FK) |

> Rows are never updated, so the table has no `updated_at` column. This is a deliberate exception to the "every table has `updated_at`" convention.

**Java entity sketch**

```java
@Table("vendor_status_history")
@Getter @Setter
public class VendorStatusHistory implements Persistable<String> {
    @Id private String id;
    private String vendorId;
    private VendorStatus fromStatus;              // null on first application
    private VendorStatus toStatus;
    private String reason;
    private String changedBy;
    @CreatedDate private Instant createdAt;
    @Transient private boolean isNew;

    public static VendorStatusHistory of(String vendorId, VendorStatus from, VendorStatus to,
                                         String reason, String changedBy) {
        VendorStatusHistory h = new VendorStatusHistory();
        h.id = UUID.randomUUID().toString();
        h.isNew = true;
        h.vendorId = vendorId; h.fromStatus = from; h.toStatus = to;
        h.reason = reason; h.changedBy = changedBy;
        return h;
    }
    @Override public boolean isNew() { return isNew; }
}
```

## 4. Enums

### `VendorStatus` (shared enum, owned by vendor-service; do not rename)

| Value | Meaning | Public visible? | Can sell? |
|---|---|---|---|
| `PENDING` | Application submitted, waiting for an admin | No | No |
| `APPROVED` | Active store | **Yes** | **Yes** |
| `REJECTED` | Application refused. The user may re‑apply | No | No |
| `SUSPENDED` | Store blocked by an admin. Products hidden | No | No |

```java
public enum VendorStatus {
    PENDING, APPROVED, REJECTED, SUSPENDED;

    private static final Map<VendorStatus, Set<VendorStatus>> ALLOWED = Map.of(
        PENDING,   EnumSet.of(APPROVED, REJECTED),
        APPROVED,  EnumSet.of(SUSPENDED),
        SUSPENDED, EnumSet.of(APPROVED),
        REJECTED,  EnumSet.of(PENDING));          // re-apply

    public boolean canTransitionTo(VendorStatus target) {
        return ALLOWED.getOrDefault(this, Set.of()).contains(target);
    }
}
```

## 5. Flyway `V1__create_tables.sql`

`vendor-service/src/main/resources/db/migration/V1__create_tables.sql`

```sql
-- V1__create_tables.sql — vendor-service (vendor_db)

CREATE TABLE vendors (
    id                  CHAR(36)      NOT NULL,
    user_id             CHAR(36)      NOT NULL,
    store_name          VARCHAR(100)  NOT NULL,
    slug                VARCHAR(120)  NOT NULL,
    description         VARCHAR(1000) NULL,
    business_email      VARCHAR(254)  NOT NULL,
    business_phone      VARCHAR(13)   NOT NULL,
    gstin               CHAR(15)      NOT NULL,
    pickup_line1        VARCHAR(120)  NOT NULL,
    pickup_line2        VARCHAR(120)  NULL,
    pickup_city         VARCHAR(60)   NOT NULL,
    pickup_state        VARCHAR(60)   NOT NULL,
    pickup_postal_code  CHAR(6)       NOT NULL,
    pickup_country      CHAR(2)       NOT NULL DEFAULT 'IN',
    status              VARCHAR(30)   NOT NULL DEFAULT 'PENDING',
    rejection_reason    VARCHAR(500)  NULL,
    suspension_reason   VARCHAR(500)  NULL,
    approved_at         DATETIME(6)   NULL,
    approved_by         CHAR(36)      NULL,
    created_at          DATETIME(6)   NOT NULL,
    updated_at          DATETIME(6)   NOT NULL,
    version             BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT pk_vendors PRIMARY KEY (id),
    CONSTRAINT uk_vendors_user_id    UNIQUE (user_id),
    CONSTRAINT uk_vendors_store_name UNIQUE (store_name),
    CONSTRAINT uk_vendors_slug       UNIQUE (slug)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_vendors_status_store_name ON vendors (status, store_name);
CREATE INDEX idx_vendors_status_created_at ON vendors (status, created_at);

CREATE TABLE vendor_status_history (
    id           CHAR(36)     NOT NULL,
    vendor_id    CHAR(36)     NOT NULL,
    from_status  VARCHAR(30)  NULL,
    to_status    VARCHAR(30)  NOT NULL,
    reason       VARCHAR(500) NULL,
    changed_by   CHAR(36)     NOT NULL,
    created_at   DATETIME(6)  NOT NULL,
    CONSTRAINT pk_vendor_status_history PRIMARY KEY (id),
    CONSTRAINT fk_vsh_vendor FOREIGN KEY (vendor_id) REFERENCES vendors (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_vsh_vendor_created_at ON vendor_status_history (vendor_id, created_at);
```

> The unique‑constraint names matter: `VendorService` maps a `DuplicateKeyException` to a domain error by checking which constraint the MySQL message names (`uk_vendors_user_id` → `VENDOR_APPLICATION_EXISTS`, `uk_vendors_store_name` / `uk_vendors_slug` → `STORE_NAME_TAKEN`). This covers the race where two requests pass the pre‑checks at the same time.

## 6. Sample data

`db/local/R__seed.sql` (local profile only). User ids match the user-service seed.

**`vendors`**

| id | user_id | store_name | slug | gstin | pickup_city | pickup_state | status | rejection_reason | approved_at |
|---|---|---|---|---|---|---|---|---|---|
| `5e8f2a7b-1c3d-4e9f-a0b1-c2d3e4f5a6b7` | `3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22` (Asha Rao) | Acme Audio | `acme-audio` | `29ABCDE1234F1Z5` | Bengaluru | Karnataka | `APPROVED` | — | `2026-09-02T06:30:00Z` |
| `8d4c2b1a-9e7f-4a6b-b5c4-d3e2f1a0b9c8` | `9b1d3c5e-2f4a-4b6c-8d7e-1a2b3c4d5e6f` (Priya Nair) | Kaveri Handlooms | `kaveri-handlooms` | `29AAKCK4521M1ZQ` | Mysuru | Karnataka | `PENDING` | — | — |
| `2a3b4c5d-6e7f-4801-9a2b-3c4d5e6f7a8b` | `c4d5e6f7-a8b9-4c0d-9e1f-2a3b4c5d6e7f` (Rohan Mehta) | Mumbai Masala Co | `mumbai-masala-co` | `27AAPFU0939F1ZV` | Mumbai | Maharashtra | `REJECTED` | GSTIN does not match the business name on the GST portal | — |

**`vendor_status_history`** (Acme Audio and Mumbai Masala Co)

| vendor_id | from_status | to_status | reason | changed_by | created_at |
|---|---|---|---|---|---|
| `5e8f2a7b-…a6b7` | — | `PENDING` | — | `3f2b8c1e-…1a22` (Asha) | `2026-09-01T11:05:12Z` |
| `5e8f2a7b-…a6b7` | `PENDING` | `APPROVED` | — | `a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d` (admin Rahul Verma) | `2026-09-02T06:30:00Z` |
| `2a3b4c5d-…7a8b` | — | `PENDING` | — | `c4d5e6f7-…6e7f` (Rohan) | `2026-10-10T08:12:44Z` |
| `2a3b4c5d-…7a8b` | `PENDING` | `REJECTED` | GSTIN does not match the business name on the GST portal | `a1b2c3d4-…4c5d` | `2026-10-11T04:40:03Z` |

```sql
-- excerpt of R__seed.sql
INSERT INTO vendors (id, user_id, store_name, slug, description, business_email, business_phone, gstin,
    pickup_line1, pickup_line2, pickup_city, pickup_state, pickup_postal_code, pickup_country,
    status, approved_at, approved_by, created_at, updated_at, version)
VALUES ('5e8f2a7b-1c3d-4e9f-a0b1-c2d3e4f5a6b7', '3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22',
    'Acme Audio', 'acme-audio', 'Earbuds, headphones and speakers from top Indian brands.',
    'sales@acmeaudio.in', '+919876543210', '29ABCDE1234F1Z5',
    '42, 2nd Cross, Koramangala 5th Block', 'Near Forum Mall', 'Bengaluru', 'Karnataka', '560095', 'IN',
    'APPROVED', '2026-09-02 06:30:00.000000', 'a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d',
    '2026-09-01 11:05:12.000000', '2026-09-02 06:30:00.000000', 1)
ON DUPLICATE KEY UPDATE id = id;
```
