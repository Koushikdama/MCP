# 11 — Notification Service

## 1. Purpose

notification-service delivers **in‑app notifications**, **push notifications** through Firebase Cloud Messaging (FCM) and (mock) **emails** to users. Other services tell it *what happened* with one internal call (`POST /internal/notifications`). It accepts immediately with `202`, works out *who* should receive it (a user, a vendor's owner, or all admins) and stores or sends the message in the background. Signed‑in users read their inbox, see an unread count and mark notifications as read. Client apps register their FCM token so that every new inbox notification also reaches the phone or browser as a push.

## 2. Responsibilities

**Owns**
- The `notifications` inbox per user (create, list, unread count, mark read, mark all read).
- Recipient resolution: `USER` → that user, `VENDOR` → the vendor's owner, `ADMINS` → every active admin.
- Default titles and messages per `NotificationType`, and the email layout.
- The email channel behind an `EmailSender` interface. `MockEmailSender` now (logs only), SMTP later.
- An `email_logs` audit table with masked addresses.
- The `push_devices` registry: one document per FCM token, owned by one user (register, list, remove). At most 10 devices per user.
- The push channel behind a `PushSender` interface. `FcmPushSender` sends real pushes with the Firebase Admin SDK; `MockPushSender` only logs (tests and emulator runs).
- Clean‑up of invalid tokens: a token that FCM rejects as no longer valid is deleted right away.
- Retention: purging old read notifications, old email logs and devices not seen for 60 days.

**Not responsible for**
- Deciding *when* to notify. user-, vendor-, inventory- and order-service decide and call the internal endpoint.
- User and vendor data. Emails, names and admin lists are fetched from user-service; vendor owners from vendor-service. Nothing is cached or copied permanently (only the masked address in `email_logs`).
- Guaranteed delivery. Processing after the `202` is in‑memory (see §7.1). Kafka is planned for later.
- Real email delivery or SMS (future).
- Getting the FCM token. The client app gets it from the Firebase SDK and registers it here. The token must come from notification-service's Firebase project (see §7 rule 18).
- Guaranteed push delivery. FCM delivers on a best‑effort basis, and a push that fails is only logged and counted.

## 3. At a glance

| Item | Value |
|---|---|
| Port | `8088` |
| Database | `notification_db` (MySQL 8.4, user `notification_svc`) |
| Base package | `com.shopmcp.notification` |
| Application name | `notification-service` (callers use `shopmcp.services.notification-service`, locally `http://localhost:8088`) |
| Gateway prefix | `/api/notifications/**` |
| Internal prefix | `/internal/notifications` (blocked by the gateway) |
| Owned enums | `NotificationType`, `NotificationChannel`, `RecipientType` (shared). `EmailStatus`, `PushPlatform` (local) |
| Push | Firebase Cloud Messaging through the Firebase Admin SDK, with notification-service's own Firebase project and service-account key |
| Device endpoints | `/api/notifications/devices` (same gateway rule as the inbox) |

## 4. Dependencies

### 4.1 Services this service calls

| Downstream | Endpoint | When | Failure handling |
|---|---|---|---|
| user-service | `GET /internal/users/admins` | `recipientType = ADMINS` | Retried (max 2). Still failing → notification dropped, logged at WARN with correlation id |
| user-service | `GET /internal/users/{userId}` | `EMAIL` channel for a `USER`/`VENDOR` recipient | Retried (max 2). 404 or failure → email skipped and an `email_logs` row with `FAILED` is written. In‑app part is unaffected |
| vendor-service | `POST /internal/vendors/batch` `{ "vendorIds": [recipientId] }` | `recipientType = VENDOR` | Retried (max 2). Vendor omitted from the result or call failing → notification dropped, WARN log |
| Firebase Cloud Messaging | `FirebaseMessaging.sendEachForMulticastAsync` (Firebase Admin SDK) | A notification was stored in the inbox (`IN_APP`) and the recipient has at least one device | No retry. Failure → WARN `Push not sent`, metric `notifications_push_total{status=error}`. Tokens FCM reports as invalid are deleted. Inbox and email are unaffected |

The three service calls are read‑only, so retries are allowed. Each downstream service has its own circuit breaker (`user`, `vendor`). The FCM call is not retried and has no circuit breaker.

### 4.2 Services that call this service

| Caller | Typical types | Recipient |
|---|---|---|
| user-service | `WELCOME` | `USER` |
| vendor-service | `VENDOR_APPLICATION_RECEIVED` | `ADMINS` |
| vendor-service | `VENDOR_APPROVED`, `VENDOR_REJECTED`, `VENDOR_SUSPENDED` | `USER` (the owner's `userId`) |
| inventory-service | `LOW_STOCK` | `VENDOR` |
| order-service | `ORDER_PLACED`, `ORDER_CONFIRMED`, `PAYMENT_FAILED`, `ORDER_CANCELLED`, `ORDER_SHIPPED`, `ORDER_DELIVERED` | `USER` |
| order-service | `NEW_ORDER_FOR_VENDOR` | `VENDOR` |
| order-service | `RETURN_REQUESTED`, `PAYOUT_PAID` | `VENDOR` |
| order-service | `RETURN_COMPLETED`, `RETURN_REJECTED`, `SUPPORT_REPLY`, `SUPPORT_CLOSED` | `USER` |
| order-service | `SUPPORT_QUERY_RECEIVED` | `ADMINS` |
| product-service | `REVIEW_RECEIVED` | `VENDOR` |
| product-service | `BACK_IN_STOCK` | `USER` |
| mcp-server | Public inbox endpoints through the gateway with the user's token (chat tools that read or mark notifications); the gateway forwards the caller as `X-User-*` headers | — |

Callers send fire‑and‑forget (`.subscribe()` with `onErrorResume(log)`) and **never retry** this call, because it is not idempotent.

## 5. Configuration

`application.yml` holds literal values only (no `${VAR:default}` placeholders). Any key can be overridden with Spring's relaxed binding of its property path (upper case, `.` → `_`, `-` dropped), e.g. `SERVER_ADDRESS`, `SHOPMCP_FIREBASE_EMULATORHOST`, `SHOPMCP_NOTIFICATION_RETENTION_CRON`. There are no security properties: notification-service validates no token and checks no internal token (see §7 rule 13).

```yaml
server:
  port: 8088
  address: 127.0.0.1
  shutdown: graceful

spring:
  application:
    name: notification-service
  jackson:
    default-property-inclusion: non_null

shopmcp:
  firebase:
    project-id: <notification-service Firebase project id>
    credentials-path: secrets/notification-service.json
  services:
    user-service: http://localhost:8081
    vendor-service: http://localhost:8082
  notification:
    processing-timeout: 30s            # max time for one detached dispatch chain
    email-concurrency: 4               # parallel email sends per dispatch (ADMINS fan-out)
    retention:
      cron: "0 0 3 * * *"              # daily 03:00
      zone: Asia/Kolkata
      read-notification-days: 90
      email-log-days: 30
      delete-batch-size: 1000
  push:
    sender: fcm                        # fcm | mock
    max-devices-per-user: 10
    stale-device-days: 60              # purged by NotificationRetentionJob
    concurrency: 4                     # users pushed in parallel per dispatch
  email:
    sender: mock                       # mock | smtp (later)
    from: <the configured sender address>
    preview-length: 200

management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health.probes.enabled: true

springdoc:
  paths-to-exclude: /internal/**
  swagger-ui.path: /swagger-ui.html
```

| Property (env override) | Default | Description |
|---|---|---|
| `server.port` (`SERVER_PORT`) | `8088` | HTTP port |
| `server.address` (`SERVER_ADDRESS`) | `127.0.0.1` | Bind address. Only the same machine (gateway, other services) can reach the service, which is what protects `/internal/**`. In a container / Kubernetes deployment set `0.0.0.0` inside the private network and expose only the gateway |
| `shopmcp.firebase.project-id` (`SHOPMCP_FIREBASE_PROJECTID`) | the service's own project | Firebase / Firestore project of notification-service |
| `shopmcp.firebase.credentials-path` (`SHOPMCP_FIREBASE_CREDENTIALSPATH`) | `secrets/notification-service.json` | Service-account JSON (kept out of git). Not read when an emulator is used |
| `shopmcp.firebase.emulator-host` (`SHOPMCP_FIREBASE_EMULATORHOST`) | unset | `host:port` of a Firestore emulator. Not in `application.yml`; unset = real Firestore |
| `shopmcp.firebase.database-id` (`SHOPMCP_FIREBASE_DATABASEID`) | `(default)` | Firestore database id |
| `shopmcp.services.user-service` (`SHOPMCP_SERVICES_USERSERVICE`) | `http://localhost:8081` | Base URL of user-service |
| `shopmcp.services.vendor-service` (`SHOPMCP_SERVICES_VENDORSERVICE`) | `http://localhost:8082` | Base URL of vendor-service |
| `shopmcp.email.sender` (`SHOPMCP_EMAIL_SENDER`) | `mock` | Which `EmailSender` bean is active |
| `shopmcp.email.from` (`SHOPMCP_EMAIL_FROM`) | the configured sender address | `From` of every email |
| `shopmcp.notification.retention.cron` (`SHOPMCP_NOTIFICATION_RETENTION_CRON`) | `0 0 3 * * *` | Schedule of `NotificationRetentionJob` |
| `shopmcp.notification.retention.zone` (`SHOPMCP_NOTIFICATION_RETENTION_ZONE`) | `Asia/Kolkata` | Time zone for the retention cron (stored timestamps stay UTC) |
| `shopmcp.push.sender` (`SHOPMCP_PUSH_SENDER`) | `fcm` | Which `PushSender` bean is active. `fcm` sends real pushes and reads the service-account key at startup, even when the Firestore emulator is used. `mock` only logs `Mock push sent` (device count and title). Tests use `mock` (`src/test/resources/config/application.yml`); use it too for local emulator runs, because there is no FCM emulator |
| `shopmcp.push.max-devices-per-user` (`SHOPMCP_PUSH_MAXDEVICESPERUSER`) | `10` | Most devices one user can have. On registration, devices beyond this number are deleted, oldest `lastSeenAt` first |
| `shopmcp.push.stale-device-days` (`SHOPMCP_PUSH_STALEDEVICEDAYS`) | `60` | Devices whose `lastSeenAt` is older than this are deleted by `NotificationRetentionJob` |
| `shopmcp.push.concurrency` (`SHOPMCP_PUSH_CONCURRENCY`) | `4` | How many recipients' pushes one dispatch sends at the same time |
| `SPRING_PROFILES_ACTIVE` | — | Standard Spring profile switch |

Bound to `NotificationProperties` (`shopmcp.notification`), `EmailProperties` (`shopmcp.email`), `PushProperties` (`shopmcp.push`, all four values required and positive), `ServiceUrls` (`shopmcp.services`) and `FirebaseProperties` (`shopmcp.firebase`).

> **One project for data and push.** Firestore and FCM both use `shopmcp.firebase.project-id` and the same service-account key. Firestore is built directly with `FirestoreOptions`. With `sender: fcm`, `FirebaseMessagingConfig` creates a separate **named** `FirebaseApp` (`notification-push-<id>`) only for messaging, so it never clashes with a default `FirebaseApp`.

## 6. Package structure

```
notification-service/src/main/java/com/shopmcp/notification/
├── NotificationServiceApplication.java      # @EnableScheduling
├── controller/
│   ├── NotificationController.java          # /api/notifications (inbox)
│   ├── InternalNotificationController.java  # /internal/notifications (202)
│   └── PushDeviceController.java            # /api/notifications/devices (register, list, remove)
├── service/
│   ├── NotificationService.java             # list, unread count, mark read, read-all
│   ├── NotificationDispatchService.java     # accept → detached process (resolve, store, then email and push in parallel)
│   ├── DispatchResult.java                  # record(recipients, stored, emailsSent, emailsFailed, pushSent, pushFailed)
│   ├── PushDispatcher.java                  # stored notifications → one FCM multicast per recipient
│   ├── PushOutcome.java                     # record(sent, failed), summed over recipients
│   ├── PushDeviceService.java               # register (with move and trim), list, remove
│   ├── DeviceRegistration.java              # record(PushDeviceResponse device, boolean created) → 201 or 200
│   ├── RecipientResolver.java               # USER / VENDOR / ADMINS → List<Recipient>
│   ├── Recipient.java                       # record(userId, email, firstName, status) — internal value type
│   ├── NotificationContent.java             # record(title, message) after template fallback
│   └── NotificationTemplateRegistry.java    # default title/message per type + email layout
├── repository/
│   ├── NotificationRepository.java          # R2dbcRepository + @Modifying queries
│   ├── EmailLogRepository.java
│   └── PushDeviceRepository.java            # Firestore collection push_devices
├── entity/
│   ├── Notification.java
│   ├── EmailLog.java
│   ├── NotificationType.java
│   ├── NotificationChannel.java
│   ├── RecipientType.java
│   ├── EmailStatus.java
│   ├── PushDevice.java                      # record; id = SHA-256 hex of the token
│   └── PushPlatform.java                    # ANDROID, IOS, WEB
├── dto/
│   ├── request/
│   │   ├── SendNotificationRequest.java     # = contract's NotificationRequestDto
│   │   └── RegisterDeviceRequest.java       # record(token, platform)
│   └── response/
│       ├── NotificationResponse.java
│       ├── UnreadCountResponse.java
│       ├── MarkAllReadResponse.java
│       ├── NotificationAcceptedResponse.java
│       └── PushDeviceResponse.java          # record(id, platform, createdAt, lastSeenAt), never the token
├── mapper/
│   ├── NotificationMapper.java
│   └── PushDeviceMapper.java
├── client/
│   ├── UserClient.java
│   ├── VendorClient.java
│   ├── InternalWebClientFactory.java        # adds X-Correlation-Id and, for a gateway user, X-User-Id
│   ├── dto/
│   │   ├── UserSummaryDto.java
│   │   ├── VendorSummaryDto.java
│   │   └── VendorBatchRequestDto.java
│   ├── email/
│   │   ├── EmailSender.java                 # interface (2 impls: mock now, SMTP later)
│   │   ├── MockEmailSender.java             # @ConditionalOnProperty(shopmcp.email.sender=mock)
│   │   ├── EmailMessage.java                # record(to, subject, body)
│   │   ├── EmailSendResult.java             # record(EmailStatus status, String error)
│   │   └── EmailMasker.java                 # "asha@example.com" → "as***@example.com"
│   └── push/
│       ├── PushSender.java                  # interface (2 impls: FCM and mock)
│       ├── FcmPushSender.java               # @ConditionalOnProperty(shopmcp.push.sender=fcm)
│       ├── MockPushSender.java              # @ConditionalOnProperty(shopmcp.push.sender=mock, matchIfMissing)
│       ├── FirebaseMessagingConfig.java     # named FirebaseApp + FirebaseMessaging (only with sender=fcm)
│       ├── PushMessage.java                 # record(tokens, title, body, data)
│       └── PushSendResult.java              # record(sent, failed, invalidTokens)
├── exception/
│   ├── NotificationNotFoundException.java
│   └── PushDeviceNotFoundException.java     # 404 DEVICE_NOT_FOUND
├── scheduler/
│   └── NotificationRetentionJob.java
├── security/
│   ├── GatewayUserFilter.java               # X-User-* headers → CurrentUser (PreAuthenticatedAuthenticationToken, in the security chain)
│   ├── GatewayHeaders.java                  # X-User-Id, X-User-Email, X-User-Name, X-User-Roles, X-User-Permissions
│   ├── GatewayPermissions.java              # X-User-Permissions in the Reactor context
│   ├── CurrentUser.java  CurrentUserResolver.java  Permission.java  SystemRole.java
│   ├── SecurityConfig.java                  # anyExchange().permitAll(), stateless
│   └── ShopSecurity.java  SecuritySupportConfig.java  ProblemDetail* handlers
└── config/
    ├── NotificationProperties.java          # @ConfigurationProperties("shopmcp.notification")
    ├── EmailProperties.java                 # @ConfigurationProperties("shopmcp.email")
    ├── PushProperties.java                  # @ConfigurationProperties("shopmcp.push")
    ├── ServiceUrls.java                     # @ConfigurationProperties("shopmcp.services")
    └── OpenApiConfig.java
```

> **Why an interface for `EmailSender`?** The project rule is "add an interface only if there are 2+ implementations". Here there are two by design: `MockEmailSender` (now) and `SmtpEmailSender` (planned). Switching is one property (`shopmcp.email.sender`). `EmailSender` lives in `client/email/` because it is an outbound integration, like any other client.
>
> **Why an interface for `PushSender`?** Same rule: two implementations exist today. `FcmPushSender` sends real pushes; `MockPushSender` only logs and is used by tests and emulator runs. Switching is one property (`shopmcp.push.sender`).

## 7. Business rules

1. **`POST /internal/notifications` returns `202 { "accepted": 1 }` right after validating the body.** Resolution, storage, email and push happen afterwards on a detached reactive chain.
2. **Recipient resolution**

   | `recipientType` | `recipientId` | Resolved to |
   |---|---|---|
   | `USER` | userId (required) | `[recipientId]` (no remote call) |
   | `VENDOR` | vendorId (required) | vendor-service `POST /internal/vendors/batch` → `[vendor.userId]` |
   | `ADMINS` | must be `null` | user-service `GET /internal/users/admins` → every active admin (with email) |

3. **Channels:** `channels` defaults to `["IN_APP"]` when missing or empty. `IN_APP` → one `notifications` row per recipient. `EMAIL` → one email per recipient through `EmailSender` and one `email_logs` row (`SENT_MOCK` or `FAILED`). Every stored `IN_APP` row is also sent as a push (rule 14). There is no separate push channel value.
4. **Email address lookup:** for `USER`/`VENDOR` recipients the email comes from user-service `GET /internal/users/{userId}`. `ADMINS` already include it. Users with status `DISABLED` get no email (in‑app is still stored).
5. **Title/message:** if the caller sends `title`/`message`, they are used. Otherwise the defaults from the template table (§9) are used. Email subject and body always use the email layout.
6. **One channel failing never cancels the other.** In‑app rows are written first. Then emails and pushes run in parallel (`Mono.zip`). Each email and each recipient's push is independent.
7. **Inbox ownership:** every public query filters by `user_id = X-User-Id` (the token `sub`, set by the gateway) in the query. Another user's notification id → `404 NOTIFICATION_NOT_FOUND`.
8. **Mark read is idempotent.** Marking an already read notification returns `200` with the original `readAt`.
9. **List order is always newest first** (`created_at DESC`). No `sort` parameter.
10. **Hard delete** (no soft delete). Read notifications older than 90 days and email logs older than 30 days are purged daily. Unread notifications are kept until read.
11. **Never log or store a full email address.** Logs and `email_logs` contain only the masked form.
12. The internal endpoint is **not idempotent**. Callers must not retry it (a retry could create duplicates).
13. **The gateway authenticates and authorises; notification-service only reads the caller.** The api-gateway validates the Firebase ID token, runs the session check and its rule table, strips client-sent `X-User-*` headers and sets `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles`, `X-User-Permissions`. `GatewayUserFilter` builds the `CurrentUser` from them; `SecurityConfig` permits every exchange. No `X-User-Id` → `401 UNAUTHORIZED` on every `/api/notifications/**` endpoint. `/internal/**` has no token check: it is protected by the network (`server.address: 127.0.0.1`, or a private network where only the gateway is exposed). Calls to user-service and vendor-service send `X-Correlation-Id` only (dispatch runs without a gateway user, so no `X-User-Id`).
14. **Push follows the inbox.** Every notification stored in the inbox (`IN_APP`) is also sent as a push to every device of its recipient. A request with only `EMAIL` sends no push. If the inbox rows cannot be stored, no push is sent either. A recipient with no devices is skipped.
15. **Push content.** One FCM multicast per recipient (`sendEachForMulticastAsync`), to all of that user's tokens. The visible part is the stored `title` and `message`. The data part holds `notificationId`, `type`, `referenceType` and `referenceId`; `referenceType` and `referenceId` are left out when empty. Up to `shopmcp.push.concurrency` (4) recipients are pushed at the same time.
16. **A push failure never blocks anything.** A failed lookup or FCM call is logged (`Push not sent`) and counted (`notifications_push_total{status=error}`). It never changes the inbox, the emails or the `202`. Per‑token results are counted as `sent` or `failed`, and `DispatchResult` carries `pushSent` and `pushFailed` for the debug log.
17. **Invalid tokens are deleted at once.** When FCM answers `UNREGISTERED`, `INVALID_ARGUMENT` or `SENDER_ID_MISMATCH` for a token, that device is deleted (metric `notifications_push_devices_removed_total`). Other errors (for example FCM unavailable) keep the device.
18. **Tokens must come from notification-service's Firebase project.** FCM only accepts tokens created for the project that sends the push. The client app signs in with user-service's project, but must get its FCM token from notification-service's project. A token from any other project fails with `SENDER_ID_MISMATCH` and is deleted (rule 17).
19. **Device registration.** The device id is the SHA‑256 hex of the token (64 lowercase hex characters), so the same token always maps to the same document.
    - New token → device created, `201`.
    - Same token, same user → only `lastSeenAt` (and `platform`) are updated, `200`.
    - Same token, another user → the device moves to the caller with a new `createdAt`, `201` (INFO `Push device moved to another user`). This covers a shared phone where a new person signs in.
    - After every registration the user keeps at most `shopmcp.push.max-devices-per-user` (10) devices. Extra devices are deleted, oldest `lastSeenAt` first.
20. **Device ownership.** List and remove only see the caller's devices. Remove checks the owner inside a Firestore transaction. An unknown id or another user's id → `404 DEVICE_NOT_FOUND`. The token is never returned and never logged; only the device id is.
21. **Stale devices are purged.** Devices whose `lastSeenAt` is older than `shopmcp.push.stale-device-days` (60) are deleted by the nightly job. Apps should register again after sign‑in and whenever FCM gives them a new token, which refreshes `lastSeenAt`.

### 7.1 Trade‑off: accept‑then‑process (no broker yet)

| Aspect | Effect | Mitigation now | Later |
|---|---|---|---|
| Caller latency | Callers get `202` in a few ms, independent of user-/vendor-service latency | — | — |
| Crash / restart after `202` | In‑flight notifications are **lost** (they only exist in memory) | Graceful shutdown waits for HTTP requests but not for detached chains. Accept the loss: notifications are informational, never part of a business transaction | Kafka: callers publish events through an outbox, this service consumes them with at‑least‑once delivery |
| Downstream outage | Resolution fails → notification dropped after retries | WARN log with `correlationId`, metric `notifications_dispatch_failed_total` | Consumer retries with a dead‑letter topic |
| Overload | Unbounded detached chains under a burst | Per‑chain timeout (30 s), bounded email concurrency (4) and push concurrency (4) | Consumer concurrency limits / backpressure |
| Duplicates | Not idempotent. A retried call creates two notifications | Callers never retry | Idempotency by event id in the consumer |

## 8. Scheduled jobs

| Job | Schedule | What it does |
|---|---|---|
| `NotificationRetentionJob.purgeReadNotifications` | `0 0 3 * * *` (daily 03:00, zone `Asia/Kolkata`) | `DELETE FROM notifications WHERE is_read = TRUE AND created_at < now − 90 days LIMIT 1000`, repeated until 0 rows |
| `NotificationRetentionJob.purgeEmailLogs` | same trigger, runs after the first | `DELETE FROM email_logs WHERE created_at < now − 30 days LIMIT 1000`, repeated until 0 rows |
| `NotificationRetentionJob.purgeStaleDevices` | same trigger, runs after the second | Firestore query on `push_devices` with `lastSeenAt < now − 60 days` (`shopmcp.push.stale-device-days`), limit 1000 (`delete-batch-size`), deleted in a batch write. Repeated until a batch deletes fewer than 1000. Metric `notifications_purged_total{table=push_devices}` |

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
| `REVIEW_RECEIVED` | product | New review | A customer reviewed one of your products. | `IN_APP` | `PRODUCT` |
| `BACK_IN_STOCK` | product | Back in stock | A product on your wishlist is available again. | `IN_APP`, `EMAIL` | `PRODUCT` |
| `RETURN_REQUESTED` | order | Return requested | A customer wants to return an item. Accept or reject it from your returns page. | `IN_APP`, `EMAIL` | `RETURN` |
| `RETURN_COMPLETED` | order | Return accepted | Your return was accepted and the refund is on its way to your original payment method. | `IN_APP`, `EMAIL` | `RETURN` |
| `RETURN_REJECTED` | order | Return not accepted | Your return was not accepted. See the reason on your returns page. | `IN_APP`, `EMAIL` | `RETURN` |
| `SUPPORT_QUERY_RECEIVED` | order | Customer message | A customer is waiting for an answer. | `IN_APP` | `SUPPORT_QUERY` |
| `SUPPORT_REPLY` | order | We replied to your message | There is a new reply to your message. | `IN_APP`, `EMAIL` | `SUPPORT_QUERY` |
| `SUPPORT_CLOSED` | order | Your message was closed | Your message is now closed. Send a new one if you still need help. | `IN_APP` | `SUPPORT_QUERY` |
| `PAYOUT_PAID` | order | Payout sent | A payout was recorded for your store. | `IN_APP`, `EMAIL` | `PAYOUT` |

**Email layout** (all types)

| Part | Template |
|---|---|
| From | `shopmcp.email.from` (the configured sender address) |
| Subject | `[ShopMCP] {title}` |
| Body | `Hi {firstName},` ⏎⏎ `{message}` ⏎⏎ `Regards,` ⏎ `Team ShopMCP` (`{firstName}` falls back to `there`) |
| `body_preview` | First 200 characters of the body |

## 10. Observability

| Signal | Detail |
|---|---|
| INFO logs | `Notification accepted` (type, recipientType), `Notifications stored` (count), `Mock email sent` (masked to, subject), `Mock push sent` (device count, title), `Push device moved to another user` (deviceId), `Invalid push devices removed` (userId, count), `Retention purge` (deleted counts, including `pushDevices`) |
| WARN logs | Recipient not resolved, downstream failure, email failure, dispatch timeout, `Push not sent` (userId, notificationId, cause) |
| DEBUG logs | `Notification dispatched` (recipients, stored, emailsSent, emailsFailed, pushSent, pushFailed) |
| Never logged | Full email addresses, phone numbers, full message bodies at INFO, FCM tokens (only the device id). The service never receives the bearer token |
| Metrics | `notifications_accepted_total{type}`, `notifications_created_total{type}`, `notifications_dispatch_failed_total{reason}`, `emails_total{status}`, `notifications_push_total{status}` (`sent`, `failed`, `error`), `notifications_push_devices_removed_total`, `notifications_purged_total{table}` (`notifications`, `email_logs`, `push_devices`) |

## 11. Links

- [01-entities-and-er-diagram.md](01-entities-and-er-diagram.md): tables, ER diagram, Flyway DDL, sample data, `push_devices` collection
- [02-class-diagram.md](02-class-diagram.md): classes, DTO catalog, exceptions, mapper
- [03-api-endpoints.md](03-api-endpoints.md): every endpoint in detail, including the push device endpoints
- [04-sequence-flows.md](04-sequence-flows.md): dispatch, inbox, push, device and retention flows
