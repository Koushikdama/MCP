# 11 — Notification Service

## 1. Purpose

notification-service delivers **in‑app notifications** and (mock) **emails** to users. Other services tell it *what happened* with one internal call (`POST /internal/v1/notifications`). It accepts immediately with `202`, works out *who* should receive it (a user, a vendor's owner, or all admins) and stores or sends the message in the background. Signed‑in users read their inbox, see an unread count and mark notifications as read.

## 2. Responsibilities

**Owns**
- The `notifications` inbox per user (create, list, unread count, mark read, mark all read).
- Recipient resolution: `USER` → that user, `VENDOR` → the vendor's owner, `ADMINS` → every active admin.
- Default titles and messages per `NotificationType`, and the email layout.
- The email channel behind an `EmailSender` interface. `MockEmailSender` now (logs only), SMTP later.
- An `email_logs` audit table with masked addresses.
- Retention: purging old read notifications and old email logs.

**Not responsible for**
- Deciding *when* to notify. user-, vendor-, inventory- and order-service decide and call the internal endpoint.
- User and vendor data. Emails, names and admin lists are fetched from user-service; vendor owners from vendor-service. Nothing is cached or copied permanently (only the masked address in `email_logs`).
- Guaranteed delivery. Processing after the `202` is in‑memory (see §7.1). Kafka is planned for later.
- Real email delivery, SMS or push (future).

## 3. At a glance

| Item | Value |
|---|---|
| Port | `8088` |
| Database | `notification_db` (MySQL 8.4, user `notification_svc`) |
| Base package | `com.shopmcp.notification` |
| Eureka name | `notification-service` (callers use `lb://notification-service`) |
| Gateway prefix | `/api/v1/notifications/**` |
| Internal prefix | `/internal/v1/notifications` (blocked by the gateway) |
| Owned enums | `NotificationType`, `NotificationChannel`, `RecipientType` (shared). `EmailStatus` (local) |

## 4. Dependencies

### 4.1 Services this service calls

| Downstream | Endpoint | When | Failure handling |
|---|---|---|---|
| user-service | `GET /internal/v1/users/admins` | `recipientType = ADMINS` | Retried (max 2). Still failing → notification dropped, logged at WARN with correlation id |
| user-service | `GET /internal/v1/users/{userId}` | `EMAIL` channel for a `USER`/`VENDOR` recipient | Retried (max 2). 404 or failure → email skipped and an `email_logs` row with `FAILED` is written. In‑app part is unaffected |
| vendor-service | `POST /internal/v1/vendors/batch` `{ "vendorIds": [recipientId] }` | `recipientType = VENDOR` | Retried (max 2). Vendor omitted from the result or call failing → notification dropped, WARN log |

All three are read‑only, so retries are allowed. Each downstream has its own circuit breaker (`user`, `vendor`).

### 4.2 Services that call this service

| Caller | Typical types | Recipient |
|---|---|---|
| user-service | `WELCOME` | `USER` |
| vendor-service | `VENDOR_APPLICATION_RECEIVED` | `ADMINS` |
| vendor-service | `VENDOR_APPROVED`, `VENDOR_REJECTED`, `VENDOR_SUSPENDED` | `USER` (the owner's `userId`) |
| inventory-service | `LOW_STOCK` | `VENDOR` |
| order-service | `ORDER_PLACED`, `ORDER_CONFIRMED`, `PAYMENT_FAILED`, `ORDER_CANCELLED`, `ORDER_SHIPPED`, `ORDER_DELIVERED` | `USER` |
| order-service | `NEW_ORDER_FOR_VENDOR` | `VENDOR` |
| mcp-server | Public inbox endpoints through the gateway with the user's JWT (chat tools that read or mark notifications) | — |

Callers send fire‑and‑forget (`.subscribe()` with `onErrorResume(log)`) and **never retry** this call, because it is not idempotent.

## 5. Configuration

```yaml
server:
  port: 8088
  shutdown: graceful

spring:
  application:
    name: notification-service
  r2dbc:
    url: r2dbc:mysql://${DB_HOST:localhost}:3306/notification_db?serverZoneId=UTC
    username: ${DB_USER:notification_svc}
    password: ${DB_PASSWORD:notification_pwd}
    pool:
      initial-size: 5
      max-size: 20
      max-idle-time: 30m
      validation-query: SELECT 1
  flyway:
    url: jdbc:mysql://${DB_HOST:localhost}:3306/notification_db
    user: ${DB_USER:notification_svc}
    password: ${DB_PASSWORD:notification_pwd}
    locations: classpath:db/migration
  jackson:
    default-property-inclusion: non_null
  security:
    oauth2:
      resourceserver:
        jwt:
          jwk-set-uri: ${AUTH_JWKS_URI:http://localhost:8081/.well-known/jwks.json}

eureka:
  client:
    service-url:
      defaultZone: ${EUREKA_URL:http://localhost:8761/eureka}

shopmcp:
  security:
    issuer: shopmcp-auth
    audience: shopmcp-api
    internal-token: ${INTERNAL_TOKEN:change-me-local-only}
  notification:
    processing-timeout: 30s            # max time for one detached dispatch chain
    email-concurrency: 4               # parallel email sends per dispatch (ADMINS fan-out)
    retention:
      cron: "0 0 3 * * *"              # daily 03:00
      zone: ${RETENTION_ZONE:Asia/Kolkata}
      read-notification-days: 90
      email-log-days: 30
      delete-batch-size: 1000
  email:
    sender: ${EMAIL_SENDER:mock}       # mock | smtp (later)
    from: "ShopMCP <no-reply@shopmcp.dev>"
    preview-length: 200

resilience4j:
  circuitbreaker:
    instances:
      user:   { sliding-window-size: 20, failure-rate-threshold: 50, wait-duration-in-open-state: 30s }
      vendor: { sliding-window-size: 20, failure-rate-threshold: 50, wait-duration-in-open-state: 30s }

management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health.probes.enabled: true
```

| Env variable | Default | Description |
|---|---|---|
| `DB_HOST` | `localhost` | MySQL host |
| `DB_USER` | `notification_svc` | DB user, granted only on `notification_db` |
| `DB_PASSWORD` | `notification_pwd` | DB password (local only) |
| `AUTH_JWKS_URI` | `http://localhost:8081/.well-known/jwks.json` | JWKS URL of user-service |
| `EUREKA_URL` | `http://localhost:8761/eureka` | Eureka server |
| `INTERNAL_TOKEN` | `change-me-local-only` | Shared secret for `/internal/**` |
| `EMAIL_SENDER` | `mock` | Which `EmailSender` bean is active |
| `RETENTION_ZONE` | `Asia/Kolkata` | Time zone for the 03:00 retention cron (DB timestamps stay UTC) |
| `SPRING_PROFILES_ACTIVE` | `local` | `local` = console logs + seed data |

## 6. Package structure

```
notification-service/src/main/java/com/shopmcp/notification/
├── NotificationServiceApplication.java      # @EnableScheduling
├── controller/
│   ├── NotificationController.java          # /api/v1/notifications (inbox)
│   └── InternalNotificationController.java  # /internal/v1/notifications (202)
├── service/
│   ├── NotificationService.java             # list, unread count, mark read, read-all
│   ├── NotificationDispatchService.java     # accept → detached process (resolve, store, email)
│   ├── RecipientResolver.java               # USER / VENDOR / ADMINS → List<Recipient>
│   ├── Recipient.java                       # record(userId, email, firstName, status) — internal value type
│   ├── NotificationContent.java             # record(title, message) after template fallback
│   └── NotificationTemplateRegistry.java    # default title/message per type + email layout
├── repository/
│   ├── NotificationRepository.java          # R2dbcRepository + @Modifying queries
│   └── EmailLogRepository.java
├── entity/
│   ├── Notification.java
│   ├── EmailLog.java
│   ├── NotificationType.java
│   ├── NotificationChannel.java
│   ├── RecipientType.java
│   └── EmailStatus.java
├── dto/
│   ├── request/
│   │   └── SendNotificationRequest.java     # = contract's NotificationRequestDto
│   └── response/
│       ├── NotificationResponse.java
│       ├── UnreadCountResponse.java
│       ├── MarkAllReadResponse.java
│       └── NotificationAcceptedResponse.java
├── mapper/
│   └── NotificationMapper.java
├── client/
│   ├── UserClient.java
│   ├── VendorClient.java
│   ├── dto/
│   │   ├── UserSummaryDto.java
│   │   ├── VendorSummaryDto.java
│   │   └── VendorBatchRequestDto.java
│   └── email/
│       ├── EmailSender.java                 # interface (2 impls: mock now, SMTP later)
│       ├── MockEmailSender.java             # @ConditionalOnProperty(shopmcp.email.sender=mock)
│       ├── EmailMessage.java                # record(to, subject, body)
│       ├── EmailSendResult.java             # record(EmailStatus status, String error)
│       └── EmailMasker.java                 # "asha@example.com" → "as***@example.com"
├── exception/
│   └── NotificationNotFoundException.java
├── scheduler/
│   └── NotificationRetentionJob.java
├── security/
│   └── SecurityConfig.java
└── config/
    ├── NotificationProperties.java          # @ConfigurationProperties("shopmcp.notification")
    ├── EmailProperties.java                 # @ConfigurationProperties("shopmcp.email")
    ├── WebClientConfig.java
    └── OpenApiConfig.java
```

> **Why an interface for `EmailSender`?** The project rule is "add an interface only if there are 2+ implementations". Here there are two by design: `MockEmailSender` (now) and `SmtpEmailSender` (planned). Switching is one property (`shopmcp.email.sender`). `EmailSender` lives in `client/email/` because it is an outbound integration, like any other client.

## 7. Business rules

1. **`POST /internal/v1/notifications` returns `202 { "accepted": 1 }` right after validating the body.** Resolution, storage and email happen afterwards on a detached reactive chain.
2. **Recipient resolution**

   | `recipientType` | `recipientId` | Resolved to |
   |---|---|---|
   | `USER` | userId (required) | `[recipientId]` (no remote call) |
   | `VENDOR` | vendorId (required) | vendor-service `POST /internal/v1/vendors/batch` → `[vendor.userId]` |
   | `ADMINS` | must be `null` | user-service `GET /internal/v1/users/admins` → every active admin (with email) |

3. **Channels:** `channels` defaults to `["IN_APP"]` when missing or empty. `IN_APP` → one `notifications` row per recipient. `EMAIL` → one email per recipient through `EmailSender` and one `email_logs` row (`SENT_MOCK` or `FAILED`).
4. **Email address lookup:** for `USER`/`VENDOR` recipients the email comes from user-service `GET /internal/v1/users/{userId}`. `ADMINS` already include it. Users with status `DISABLED` get no email (in‑app is still stored).
5. **Title/message:** if the caller sends `title`/`message`, they are used. Otherwise the defaults from the template table (§9) are used. Email subject and body always use the email layout.
6. **One channel failing never cancels the other.** In‑app rows are written first. Each email is independent.
7. **Inbox ownership:** every public query filters by `user_id = JWT sub` **in SQL**. Another user's notification id → `404 NOTIFICATION_NOT_FOUND`.
8. **Mark read is idempotent.** Marking an already read notification returns `200` with the original `readAt`.
9. **List order is always newest first** (`created_at DESC`). No `sort` parameter.
10. **Hard delete** (no soft delete). Read notifications older than 90 days and email logs older than 30 days are purged daily. Unread notifications are kept until read.
11. **Never log or store a full email address.** Logs and `email_logs` contain only the masked form.
12. The internal endpoint is **not idempotent**. Callers must not retry it (a retry could create duplicates).

### 7.1 Trade‑off: accept‑then‑process (no broker yet)

| Aspect | Effect | Mitigation now | Later |
|---|---|---|---|
| Caller latency | Callers get `202` in a few ms, independent of user-/vendor-service latency | — | — |
| Crash / restart after `202` | In‑flight notifications are **lost** (they only exist in memory) | Graceful shutdown waits for HTTP requests but not for detached chains. Accept the loss: notifications are informational, never part of a business transaction | Kafka: callers publish events through an outbox, this service consumes them with at‑least‑once delivery |
| Downstream outage | Resolution fails → notification dropped after retries | WARN log with `correlationId`, metric `notifications_dispatch_failed_total` | Consumer retries with a dead‑letter topic |
| Overload | Unbounded detached chains under a burst | Per‑chain timeout (30 s), bounded email concurrency (4) | Consumer concurrency limits / backpressure |
| Duplicates | Not idempotent. A retried call creates two notifications | Callers never retry | Idempotency by event id in the consumer |

## 8. Scheduled jobs

| Job | Schedule | What it does |
|---|---|---|
| `NotificationRetentionJob.purgeReadNotifications` | `0 0 3 * * *` (daily 03:00, zone `Asia/Kolkata`) | `DELETE FROM notifications WHERE is_read = TRUE AND created_at < now − 90 days LIMIT 1000`, repeated until 0 rows |
| `NotificationRetentionJob.purgeEmailLogs` | same trigger, runs after the first | `DELETE FROM email_logs WHERE created_at < now − 30 days LIMIT 1000`, repeated until 0 rows |

- Spring Framework 6.1+ supports `@Scheduled` methods that return a `Publisher`, so the job returns `Mono<Void>` and never blocks a thread.
- Deleting in batches keeps each statement short (small undo log, short locks).
- With several instances each runs the job. That's harmless because the deletes are idempotent. Add ShedLock (R2DBC provider) if it ever matters.

## 9. Templates per `NotificationType`

Defaults used when the caller omits `title` / `message`. Callers usually send a specific text (e.g. with an order number), which takes precedence.

| Type | Typical sender | Default title | Default message | Suggested channels | `referenceType` |
|---|---|---|---|---|---|
| `WELCOME` | user | Welcome to ShopMCP | Your account is ready. Browse products or just chat with our shopping assistant. | `IN_APP`, `EMAIL` | `USER` |
| `ORDER_PLACED` | order | Order placed | Your order has been placed. Complete payment within 15 minutes to confirm it. | `IN_APP` | `ORDER` |
| `ORDER_CONFIRMED` | order | Order confirmed | Payment received. Your order is confirmed and the sellers have been notified. | `IN_APP`, `EMAIL` | `ORDER` |
| `PAYMENT_FAILED` | order | Payment failed | We couldn't process your payment. You can retry until the order expires. | `IN_APP`, `EMAIL` | `ORDER` |
| `ORDER_CANCELLED` | order | Order cancelled | Your order has been cancelled. Any amount paid will be refunded to the original method. | `IN_APP`, `EMAIL` | `ORDER` |
| `ORDER_SHIPPED` | order | Order shipped | Good news! Items from your order are on their way. | `IN_APP`, `EMAIL` | `ORDER` |
| `ORDER_DELIVERED` | order | Order delivered | Your order has been delivered. Thank you for shopping with ShopMCP. | `IN_APP` | `ORDER` |
| `NEW_ORDER_FOR_VENDOR` | order | New order received | You have a new order to fulfil. Ship the items from your vendor orders page. | `IN_APP`, `EMAIL` | `ORDER` |
| `VENDOR_APPLICATION_RECEIVED` | vendor | New vendor application | A new vendor application is waiting for review. | `IN_APP` | `VENDOR` |
| `VENDOR_APPROVED` | vendor | Your store is approved | Congratulations! Your store is live. Sign in again to start listing products. | `IN_APP`, `EMAIL` | `VENDOR` |
| `VENDOR_REJECTED` | vendor | Vendor application not approved | Your application was not approved. See the reason on your vendor profile and re-apply. | `IN_APP`, `EMAIL` | `VENDOR` |
| `VENDOR_SUSPENDED` | vendor | Your store is suspended | Your store has been suspended and your products are hidden. Contact support for details. | `IN_APP`, `EMAIL` | `VENDOR` |
| `LOW_STOCK` | inventory | Low stock alert | One of your products is running low. Restock soon to avoid missing orders. | `IN_APP`, `EMAIL` | `PRODUCT` |

**Email layout** (all types)

| Part | Template |
|---|---|
| From | `shopmcp.email.from` (`ShopMCP <no-reply@shopmcp.dev>`) |
| Subject | `[ShopMCP] {title}` |
| Body | `Hi {firstName},` ⏎⏎ `{message}` ⏎⏎ `Regards,` ⏎ `Team ShopMCP` (`{firstName}` falls back to `there`) |
| `body_preview` | First 200 characters of the body |

## 10. Observability

| Signal | Detail |
|---|---|
| INFO logs | `Notification accepted` (type, recipientType), `Notifications stored` (count), `Mock email sent` (masked to, subject), `Retention purge` (deleted counts) |
| WARN logs | Recipient not resolved, downstream failure, email failure, dispatch timeout |
| Never logged | Full email addresses, phone numbers, `X-Internal-Token`, JWT, full message bodies at INFO |
| Metrics | `notifications_accepted_total{type}`, `notifications_created_total{type}`, `notifications_dispatch_failed_total{reason}`, `emails_total{status}`, `notifications_purged_total{table}` |

## 11. Links

- [01-entities-and-er-diagram.md](01-entities-and-er-diagram.md): tables, ER diagram, Flyway DDL, sample data
- [02-class-diagram.md](02-class-diagram.md): classes, DTO catalog, exceptions, mapper
- [03-api-endpoints.md](03-api-endpoints.md): every endpoint in detail
- [04-sequence-flows.md](04-sequence-flows.md): dispatch, inbox and retention flows
