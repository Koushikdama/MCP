# 11.1 — Notification Service: Entities & ER Diagram

Database: `notification_db` · Engine InnoDB · Charset `utf8mb4` · Collation `utf8mb4_0900_ai_ci` · All timestamps UTC `DATETIME(6)`.

## 1. ER diagram

```mermaid
erDiagram
    notifications {
        CHAR(36) id PK "UUID v4, app-generated"
        CHAR(36) user_id "recipient, user-service users.id, no FK"
        VARCHAR(30) type "NotificationType"
        VARCHAR(150) title
        VARCHAR(1000) message
        VARCHAR(30) reference_type "ORDER, PRODUCT, VENDOR, USER (nullable)"
        VARCHAR(36) reference_id "id in the owning service (nullable)"
        BOOLEAN is_read "default false"
        DATETIME(6) read_at "nullable"
        DATETIME(6) created_at
    }

    email_logs {
        CHAR(36) id PK "UUID v4"
        CHAR(36) user_id "recipient, user-service users.id, no FK"
        VARCHAR(254) to_email_masked "e.g. as***@example.com (nullable)"
        VARCHAR(200) subject
        VARCHAR(200) body_preview "first 200 chars (nullable)"
        VARCHAR(30) status "EmailStatus"
        VARCHAR(500) error "nullable"
        DATETIME(6) created_at
    }
```

> The two tables are independent: an email is not tied to an in‑app row (a request may use only one channel). `user_id` references a **user-service** user and `reference_id` points to a resource in another service (order, product, vendor). Neither has a foreign key, as cross‑database references are never constrained.

## 2. Table `notifications`

One row per (recipient user × `IN_APP` notification). Rows are hard‑deleted by the retention job.

| Column | Type | Null | Default | Constraints | Description |
|---|---|---|---|---|---|
| `id` | `CHAR(36)` | NO | — | PK | UUID v4 generated in Java |
| `user_id` | `CHAR(36)` | NO | — | indexed | Recipient (resolved user id) |
| `type` | `VARCHAR(30)` | NO | — | — | `NotificationType` (validated in Java) |
| `title` | `VARCHAR(150)` | NO | — | — | Short headline |
| `message` | `VARCHAR(1000)` | NO | — | — | Body text (plain text, no HTML) |
| `reference_type` | `VARCHAR(30)` | YES | `NULL` | — | What `reference_id` points to: `ORDER`, `PRODUCT`, `VENDOR`, `USER` |
| `reference_id` | `VARCHAR(36)` | YES | `NULL` | — | Id of the referenced resource, so a client can deep‑link |
| `is_read` | `BOOLEAN` (`TINYINT(1)`) | NO | `FALSE` | — | Read flag |
| `read_at` | `DATETIME(6)` | YES | `NULL` | — | When it was first marked read |
| `created_at` | `DATETIME(6)` | NO | — | — | Creation time (`@CreatedDate`) |

**Indexes**

| Name | Columns | Purpose |
|---|---|---|
| `PRIMARY` | `id` | Mark one read (`WHERE id = ? AND user_id = ?`) |
| `idx_notifications_user_read_created` | `user_id, is_read, created_at` | Unread list (`unreadOnly=true`), unread count, read‑all |
| `idx_notifications_user_created` | `user_id, created_at` | Full inbox list `ORDER BY created_at DESC` without a filesort |
| `idx_notifications_read_created` | `is_read, created_at` | Retention purge (`is_read = TRUE AND created_at < ?`) |

> The table has no `updated_at` or `version`. The only mutation is the one‑way `is_read false → true` transition, recorded by `read_at`, and it is written with a conditional `UPDATE ... WHERE is_read = FALSE`, so there is nothing to lock optimistically.

**Java entity sketch**

```java
@Table("notifications")
@Getter @Setter
public class Notification implements Persistable<String> {
    @Id private String id;
    private String userId;
    private NotificationType type;
    private String title;
    private String message;
    private String referenceType;
    private String referenceId;
    @Column("is_read") private boolean read;
    private Instant readAt;
    @CreatedDate private Instant createdAt;
    @Transient private boolean isNew;

    public static Notification create(String userId, NotificationType type, String title, String message,
                                      String referenceType, String referenceId) {
        Notification n = new Notification();
        n.id = UUID.randomUUID().toString();
        n.isNew = true;
        n.userId = userId; n.type = type; n.title = title; n.message = message;
        n.referenceType = referenceType; n.referenceId = referenceId;
        n.read = false;
        return n;
    }
    @Override public boolean isNew() { return isNew; }
}
```

## 3. Table `email_logs`

Audit trail of every email attempt. Contains **no full email address** and only a short body preview.

| Column | Type | Null | Default | Constraints | Description |
|---|---|---|---|---|---|
| `id` | `CHAR(36)` | NO | — | PK | UUID v4 |
| `user_id` | `CHAR(36)` | NO | — | indexed | Recipient user |
| `to_email_masked` | `VARCHAR(254)` | YES | `NULL` | — | Masked address (`as***@example.com`). `NULL` when the address could not be resolved |
| `subject` | `VARCHAR(200)` | NO | — | — | `[ShopMCP] {title}` |
| `body_preview` | `VARCHAR(200)` | YES | `NULL` | — | First 200 characters of the body |
| `status` | `VARCHAR(30)` | NO | — | — | `EmailStatus`: `SENT_MOCK` or `FAILED` |
| `error` | `VARCHAR(500)` | YES | `NULL` | — | Short failure reason (no stack trace), e.g. `USER_NOT_FOUND`, `DOWNSTREAM_TIMEOUT: user-service` |
| `created_at` | `DATETIME(6)` | NO | — | — | Attempt time |

**Indexes**

| Name | Columns | Purpose |
|---|---|---|
| `PRIMARY` | `id` | — |
| `idx_email_logs_created_at` | `created_at` | Retention purge (30 days) |
| `idx_email_logs_user_created` | `user_id, created_at` | Support lookups ("did user X get an email?") |

> Append‑only: no `updated_at`.

**Java entity sketch**

```java
@Table("email_logs")
@Getter @Setter
public class EmailLog implements Persistable<String> {
    @Id private String id;
    private String userId;
    private String toEmailMasked;
    private String subject;
    private String bodyPreview;
    private EmailStatus status;
    private String error;
    @CreatedDate private Instant createdAt;
    @Transient private boolean isNew;

    public static EmailLog of(String userId, String maskedTo, String subject, String preview,
                              EmailStatus status, String error) { /* id = UUID, isNew = true, ... */ }
    @Override public boolean isNew() { return isNew; }
}
```

## 4. Enums

| Enum | Values | Scope | Stored in |
|---|---|---|---|
| `NotificationType` | `WELCOME`, `ORDER_PLACED`, `ORDER_CONFIRMED`, `PAYMENT_FAILED`, `ORDER_CANCELLED`, `ORDER_SHIPPED`, `ORDER_DELIVERED`, `NEW_ORDER_FOR_VENDOR`, `VENDOR_APPLICATION_RECEIVED`, `VENDOR_APPROVED`, `VENDOR_REJECTED`, `VENDOR_SUSPENDED`, `LOW_STOCK` | Shared (do not rename) | `notifications.type` |
| `NotificationChannel` | `IN_APP`, `EMAIL` | Shared | request only |
| `RecipientType` | `USER`, `VENDOR`, `ADMINS` | Shared | request only |
| `EmailStatus` | `SENT_MOCK`, `FAILED` (`SENT` will be added with SMTP) | Local to this service | `email_logs.status` |

Default titles/messages per `NotificationType` are listed in [README §9](README.md#9-templates-per-notificationtype).

## 5. Flyway `V1__create_tables.sql`

`notification-service/src/main/resources/db/migration/V1__create_tables.sql`

```sql
-- V1__create_tables.sql — notification-service (notification_db)

CREATE TABLE notifications (
    id              CHAR(36)      NOT NULL,
    user_id         CHAR(36)      NOT NULL,
    type            VARCHAR(30)   NOT NULL,
    title           VARCHAR(150)  NOT NULL,
    message         VARCHAR(1000) NOT NULL,
    reference_type  VARCHAR(30)   NULL,
    reference_id    VARCHAR(36)   NULL,
    is_read         BOOLEAN       NOT NULL DEFAULT FALSE,
    read_at         DATETIME(6)   NULL,
    created_at      DATETIME(6)   NOT NULL,
    CONSTRAINT pk_notifications PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_notifications_user_read_created ON notifications (user_id, is_read, created_at);
CREATE INDEX idx_notifications_user_created      ON notifications (user_id, created_at);
CREATE INDEX idx_notifications_read_created      ON notifications (is_read, created_at);

CREATE TABLE email_logs (
    id               CHAR(36)     NOT NULL,
    user_id          CHAR(36)     NOT NULL,
    to_email_masked  VARCHAR(254) NULL,
    subject          VARCHAR(200) NOT NULL,
    body_preview     VARCHAR(200) NULL,
    status           VARCHAR(30)  NOT NULL,
    error            VARCHAR(500) NULL,
    created_at       DATETIME(6)  NOT NULL,
    CONSTRAINT pk_email_logs PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_email_logs_created_at   ON email_logs (created_at);
CREATE INDEX idx_email_logs_user_created ON email_logs (user_id, created_at);
```

## 6. Sample data

`db/local/R__seed.sql` (local profile only). User ids match the user-service seed (Asha Rao `3f2b8c1e-…1a22` is also the owner of vendor *Acme Audio*).

**`notifications`**

| id | user_id | type | title | message | reference_type | reference_id | is_read | read_at | created_at |
|---|---|---|---|---|---|---|---|---|---|
| `6f1e2d3c-4b5a-4968-8776-5a4b3c2d1e0f` | `3f2b8c1e-…1a22` | `ORDER_CONFIRMED` | Order ORD-20261014-7KQ2M9 confirmed | Payment of ₹2,647.00 received. Your order is confirmed. | `ORDER` | `0b7e5c3a-9d1f-4e2b-8a6c-4f3e2d1c0b9a` | `false` | — | `2026-10-14T10:16:03.120Z` |
| `1a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5e` | `3f2b8c1e-…1a22` | `LOW_STOCK` | Low stock: Boat Airdopes 141 | Only 3 left. Restock soon. | `PRODUCT` | `e2d4f6a8-1b3c-4d5e-9f70-8a9b0c1d2e3f` | `true` | `2026-10-13T12:01:44.000Z` | `2026-10-13T11:58:20.000Z` |
| `9c8b7a6d-5e4f-4321-a0b9-c8d7e6f5a4b3` | `a1b2c3d4-…4c5d` (admin Rahul) | `VENDOR_APPLICATION_RECEIVED` | New vendor application | Kaveri Handlooms has applied to sell on ShopMCP. | `VENDOR` | `8d4c2b1a-9e7f-4a6b-b5c4-d3e2f1a0b9c8` | `false` | — | `2026-10-13T07:45:10.530Z` |

**`email_logs`**

| user_id | to_email_masked | subject | status | error | created_at |
|---|---|---|---|---|---|
| `3f2b8c1e-…1a22` | `as***@example.com` | [ShopMCP] Order ORD-20261014-7KQ2M9 confirmed | `SENT_MOCK` | — | `2026-10-14T10:16:03.410Z` |
| `3f2b8c1e-…1a22` | `as***@example.com` | [ShopMCP] Low stock: Boat Airdopes 141 | `SENT_MOCK` | — | `2026-10-13T11:58:20.380Z` |
| `9b1d3c5e-…5e6f` | — | [ShopMCP] Your store is approved | `FAILED` | `DOWNSTREAM_TIMEOUT: user-service` | `2026-10-14T10:20:07.902Z` |

```sql
-- excerpt of R__seed.sql
INSERT INTO notifications (id, user_id, type, title, message, reference_type, reference_id, is_read, read_at, created_at)
VALUES ('6f1e2d3c-4b5a-4968-8776-5a4b3c2d1e0f', '3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22', 'ORDER_CONFIRMED',
        'Order ORD-20261014-7KQ2M9 confirmed', 'Payment of ₹2,647.00 received. Your order is confirmed.',
        'ORDER', '0b7e5c3a-9d1f-4e2b-8a6c-4f3e2d1c0b9a', FALSE, NULL, '2026-10-14 10:16:03.120000')
ON DUPLICATE KEY UPDATE id = id;
```
