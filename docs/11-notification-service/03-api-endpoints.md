# 11.3 — Notification Service: API Endpoints

Legend: 🌐 public · 👤 USER (any signed‑in user) · 🏪 VENDOR · **(own)** = ownership enforced.
All errors use RFC 9457 Problem Details (see [01-api-conventions.md §4.2](../01-cross-cutting/01-api-conventions.md#42-error-response--rfc-9457-problem-details)). Fields that are `null` are omitted.

## Summary

| # | Method | Path | Access | Description |
|---|---|---|---|---|
| 1 | GET | `/api/notifications` | 👤 (own) | My notifications, newest first (optionally unread only) |
| 2 | GET | `/api/notifications/unread-count` | 👤 (own) | Number of my unread notifications |
| 3 | PATCH | `/api/notifications/{notificationId}/read` | 👤 (own) | Mark one notification as read (idempotent) |
| 4 | PATCH | `/api/notifications/read-all` | 👤 (own) | Mark all my unread notifications as read |
| 5 | POST | `/api/notifications/devices` | 👤 (own) | Register this app's FCM token for push (`201` new, `200` again) |
| 6 | GET | `/api/notifications/devices` | 👤 (own) | My registered devices, most recently seen first |
| 7 | DELETE | `/api/notifications/devices/{deviceId}` | 👤 (own) | Remove one of my devices (no more pushes to it) |
| 8 | POST | `/internal/notifications` | Internal | Accept a notification for async delivery (`202`) |

### Security configuration notes

```java
.authorizeExchange(exchange -> exchange.anyExchange().permitAll())
```
Who may call an endpoint is decided by the api-gateway's rule table: `notifications` (`/api/notifications/**`) requires `notifications:manage:own`, which every `USER` holds. The service validates no token: the gateway validates the Firebase ID token, runs the session check, strips client-sent `X-User-*` headers and forwards `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions`. `GatewayUserFilter` builds the `CurrentUser` from them, and `CurrentUserResolver.currentUser()` returns `401` when there is no `X-User-Id`. `/internal/**` has no token check; it is protected by the network (`server.address: 127.0.0.1`, or a private network where only the gateway is exposed). All public endpoints work for any role (vendors and admins have the `USER` role too). Ownership is enforced by `WHERE user_id = :userId` (`X-User-Id`) in every query. The user id is never taken from the URL or body. The device endpoints (`/api/notifications/devices/**`) are covered by the same gateway rule and need no new permission; their Firestore queries and the delete transaction filter by `userId = X-User-Id` in the same way.

### Common error rows (not repeated below)

| Status | Code | When |
|---|---|---|
| 401 | `UNAUTHORIZED` | No `X-User-Id` on the request. (A missing, invalid, expired or revoked token is rejected by the gateway with `UNAUTHORIZED` / `TOKEN_EXPIRED` before notification-service is called) |
| 500 | `INTERNAL_ERROR` | Unexpected failure |

---

## Public endpoints

### 1. List my notifications

| | |
|---|---|
| Method & path | `GET /api/notifications` |
| Via gateway | `http://localhost:8080/api/notifications` |
| Access | 👤 (own: only the caller's notifications) |
| Idempotent | yes (read‑only) |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes (client → gateway) | `Bearer <Firebase ID token>`. Validated by the gateway only |
| `X-User-Id` | set by the gateway | Token `sub`; the inbox owner. Missing → `401 UNAUTHORIZED` |
| `X-Correlation-Id` | no | UUID |

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `unreadOnly` | boolean | no | `false` | `true` / `false` |
| `page` | int | no | `0` | `>= 0` |
| `size` | int | no | `20` | `1..100` |

Sort is fixed: `createdAt,desc` (newest first). A `sort` parameter is ignored.

**Request body** — none.

**Processing flow**
1. Validate params (`@Validated` controller, `@Min`/`@Max`).
2. Resolve `CurrentUser` (`userId = sub`).
3. `unreadOnly = true` → `findByUserIdAndReadFalseOrderByCreatedAtDesc` + `countByUserIdAndReadFalse` (index `user_id, is_read, created_at`). Otherwise → `findByUserIdOrderByCreatedAtDesc` + `countByUserId` (index `user_id, created_at`).
4. `Mono.zip(content.collectList(), count)` → `PageResponse<NotificationResponse>` via `NotificationMapper`.

**Success response** — `200 OK`

```json
{
  "content": [
    {
      "id": "6f1e2d3c-4b5a-4968-8776-5a4b3c2d1e0f",
      "type": "ORDER_CONFIRMED",
      "title": "Order ORD-20261014-7KQ2M9 confirmed",
      "message": "Payment of ₹2,647.00 received. Your order is confirmed.",
      "referenceType": "ORDER",
      "referenceId": "0b7e5c3a-9d1f-4e2b-8a6c-4f3e2d1c0b9a",
      "read": false,
      "createdAt": "2026-10-14T10:16:03.120Z"
    },
    {
      "id": "1a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5e",
      "type": "LOW_STOCK",
      "title": "Low stock: Boat Airdopes 141",
      "message": "Only 3 left. Restock soon.",
      "referenceType": "PRODUCT",
      "referenceId": "e2d4f6a8-1b3c-4d5e-9f70-8a9b0c1d2e3f",
      "read": true,
      "readAt": "2026-10-13T12:01:44Z",
      "createdAt": "2026-10-13T11:58:20Z"
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 2,
  "totalPages": 1,
  "first": true,
  "last": true
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | `page < 0`, `size` outside 1..100, `unreadOnly` not a boolean |

**curl example**

```bash
curl -s "http://localhost:8080/api/notifications?unreadOnly=true&page=0&size=10" \
  -H "Authorization: Bearer $TOKEN"
```

---

### 2. Get my unread count

| | |
|---|---|
| Method & path | `GET /api/notifications/unread-count` |
| Via gateway | `http://localhost:8080/api/notifications/unread-count` |
| Access | 👤 (own) |
| Idempotent | yes |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes (client → gateway) | `Bearer <Firebase ID token>`. Validated by the gateway only |
| `X-User-Id` | set by the gateway | Token `sub`; the inbox owner. Missing → `401 UNAUTHORIZED` |
| `X-Correlation-Id` | no | UUID |

**Path / query parameters** — none.

**Request body** — none.

**Processing flow**
1. Resolve `CurrentUser`.
2. `countByUserIdAndReadFalse(userId)` (`SELECT COUNT(*) ... WHERE user_id = ? AND is_read = FALSE`, covered by the composite index).
3. Return `UnreadCountResponse`.

**Success response** — `200 OK`

```json
{ "count": 3 }
```

**Error responses** — only the common rows.

**curl example**

```bash
curl -s http://localhost:8080/api/notifications/unread-count -H "Authorization: Bearer $TOKEN"
```

---

### 3. Mark one notification as read

| | |
|---|---|
| Method & path | `PATCH /api/notifications/{notificationId}/read` |
| Via gateway | `http://localhost:8080/api/notifications/{notificationId}/read` |
| Access | 👤 (own: another user's id → 404) |
| Idempotent | **yes**. Marking an already read notification returns `200` with the original `readAt` |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes (client → gateway) | `Bearer <Firebase ID token>`. Validated by the gateway only |
| `X-User-Id` | set by the gateway | Token `sub`; the inbox owner. Missing → `401 UNAUTHORIZED` |
| `X-Correlation-Id` | no | UUID |

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `notificationId` | UUID string | yes | — | UUID format |

**Request body** — none.

**Processing flow**
1. Validate `notificationId`.
2. Resolve `CurrentUser`.
3. `markRead(id, userId, now)`: `UPDATE notifications SET is_read = TRUE, read_at = :now WHERE id = :id AND user_id = :userId AND is_read = FALSE`. Returns 1 (just marked) or 0 (already read, not mine, or unknown).
4. `findByIdAndUserId(id, userId)` → empty → `404 NOTIFICATION_NOT_FOUND`. The ownership filter is in the SQL, so another user's id looks exactly like an unknown id.
5. Return the row (its `readAt` is the first time it was marked read).

**Success response** — `200 OK`

```json
{
  "id": "6f1e2d3c-4b5a-4968-8776-5a4b3c2d1e0f",
  "type": "ORDER_CONFIRMED",
  "title": "Order ORD-20261014-7KQ2M9 confirmed",
  "message": "Payment of ₹2,647.00 received. Your order is confirmed.",
  "referenceType": "ORDER",
  "referenceId": "0b7e5c3a-9d1f-4e2b-8a6c-4f3e2d1c0b9a",
  "read": true,
  "readAt": "2026-10-14T10:42:11.087Z",
  "createdAt": "2026-10-14T10:16:03.120Z"
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | `notificationId` is not a UUID |
| 404 | `NOTIFICATION_NOT_FOUND` | Unknown id, belongs to another user, or already purged |

**curl example**

```bash
curl -s -X PATCH http://localhost:8080/api/notifications/6f1e2d3c-4b5a-4968-8776-5a4b3c2d1e0f/read \
  -H "Authorization: Bearer $TOKEN"
```

---

### 4. Mark all my notifications as read

| | |
|---|---|
| Method & path | `PATCH /api/notifications/read-all` |
| Via gateway | `http://localhost:8080/api/notifications/read-all` |
| Access | 👤 (own) |
| Idempotent | yes. A second call returns `{ "updated": 0 }` |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes (client → gateway) | `Bearer <Firebase ID token>`. Validated by the gateway only |
| `X-User-Id` | set by the gateway | Token `sub`; the inbox owner. Missing → `401 UNAUTHORIZED` |
| `X-Correlation-Id` | no | UUID |

**Path / query parameters** — none.

**Request body** — none.

**Processing flow**
1. Resolve `CurrentUser`.
2. `markAllRead(userId, now)`: `UPDATE notifications SET is_read = TRUE, read_at = :now WHERE user_id = :userId AND is_read = FALSE` (single statement, uses the composite index).
3. Return `{ "updated": <affected rows> }`.

**Success response** — `200 OK`

```json
{ "updated": 3 }
```

**Error responses** — only the common rows.

**curl example**

```bash
curl -s -X PATCH http://localhost:8080/api/notifications/read-all -H "Authorization: Bearer $TOKEN"
```

---

### 5. Register a device for push

| | |
|---|---|
| Method & path | `POST /api/notifications/devices` |
| Via gateway | `http://localhost:8080/api/notifications/devices` |
| Access | 👤 (own: the device is always registered for the caller) |
| Idempotent | **yes** for the same user and token: a repeat returns `200` and only refreshes `lastSeenAt` |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes (client → gateway) | `Bearer <Firebase ID token>`. Validated by the gateway only |
| `X-User-Id` | set by the gateway | Token `sub`; the device owner. Missing → `401 UNAUTHORIZED` |
| `Content-Type` | yes | `application/json` |
| `X-Correlation-Id` | no | UUID |

**Path / query parameters** — none.

**Request body** (`RegisterDeviceRequest`)

```json
{
  "token": "cXk3RmFrZVRva2Vu:APA91bH_example_only_not_a_real_token",
  "platform": "ANDROID"
}
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `token` | string | yes | The FCM registration token the app got from the Firebase SDK. Not blank, max 4096, only `A‑Z a‑z 0‑9 . _ : -` (`^[A-Za-z0-9._:\-]+$`) |
| `platform` | enum | yes | `ANDROID`, `IOS` or `WEB`. An unknown value counts as missing |

The token must be created for **notification-service's Firebase project**, not the user-service project used for sign‑in. FCM refuses tokens of another project (`SENDER_ID_MISMATCH`), and such a device is deleted on the first push.

**Processing flow**
1. Validate the body.
2. Resolve `CurrentUser`.
3. `id = SHA‑256 hex of the token`. `findById(id)`:
   - not found → new `PushDevice` (`createdAt = lastSeenAt = now`) → `201`.
   - found, same user → `lastSeenAt = now`, `platform` updated → `200`.
   - found, another user → new `PushDevice` for the caller (new `createdAt`), INFO `Push device moved to another user` → `201`.
4. `save` (Firestore `set`).
5. Trim: list the caller's devices by `lastSeenAt` DESC and delete every device after the 10th (`shopmcp.push.max-devices-per-user`).
6. Return `PushDeviceResponse`.

**Success response** — `201 Created` (new or moved device) or `200 OK` (same token again). No `Location` header.

```json
{
  "id": "8ed3c2d58b3317286d57beb451cde339a21006d977c29474747875f046976314",
  "platform": "ANDROID",
  "createdAt": "2026-10-14T09:02:11.400Z",
  "lastSeenAt": "2026-10-14T10:15:58.020Z"
}
```

The token is never returned. The app keeps `id` to remove the device later.

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | `token` missing, blank, longer than 4096 or with other characters; `platform` missing or unknown |
| 400 | `MALFORMED_REQUEST` | Unreadable JSON |

**curl example**

```bash
curl -s -i -X POST http://localhost:8080/api/notifications/devices \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"token":"<FCM registration token>","platform":"ANDROID"}'
```

---

### 6. List my devices

| | |
|---|---|
| Method & path | `GET /api/notifications/devices` |
| Via gateway | `http://localhost:8080/api/notifications/devices` |
| Access | 👤 (own) |
| Idempotent | yes (read‑only) |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes (client → gateway) | `Bearer <Firebase ID token>`. Validated by the gateway only |
| `X-User-Id` | set by the gateway | Token `sub`; the device owner. Missing → `401 UNAUTHORIZED` |
| `X-Correlation-Id` | no | UUID |

**Path / query parameters** — none. There is no paging (a user has at most 10 devices).

**Request body** — none.

**Processing flow**
1. Resolve `CurrentUser`.
2. `findByUserId(userId)`: `userId == ?` ordered by `lastSeenAt` DESC (composite index `userId ASC, lastSeenAt DESC`).
3. Map each device to `PushDeviceResponse` (no token).

**Success response** — `200 OK` (a plain array; empty when no device is registered)

```json
[
  {
    "id": "8ed3c2d58b3317286d57beb451cde339a21006d977c29474747875f046976314",
    "platform": "ANDROID",
    "createdAt": "2026-10-14T09:02:11.400Z",
    "lastSeenAt": "2026-10-14T10:15:58.020Z"
  }
]
```

**Error responses** — only the common rows.

**curl example**

```bash
curl -s http://localhost:8080/api/notifications/devices -H "Authorization: Bearer $TOKEN"
```

---

### 7. Remove a device

| | |
|---|---|
| Method & path | `DELETE /api/notifications/devices/{deviceId}` |
| Via gateway | `http://localhost:8080/api/notifications/devices/{deviceId}` |
| Access | 👤 (own: another user's id → 404) |
| Idempotent | no. A second call gives `404 DEVICE_NOT_FOUND` |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes (client → gateway) | `Bearer <Firebase ID token>`. Validated by the gateway only |
| `X-User-Id` | set by the gateway | Token `sub`; the device owner. Missing → `401 UNAUTHORIZED` |
| `X-Correlation-Id` | no | UUID |

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `deviceId` | string | yes | — | Exactly 64 lowercase hex characters (`^[0-9a-f]{64}$`) |

**Request body** — none.

**Processing flow**
1. Validate `deviceId`.
2. Resolve `CurrentUser`.
3. `deleteOwned(deviceId, userId)`: a Firestore transaction reads the document and deletes it only if it exists and belongs to the caller.
4. Not deleted → `404 DEVICE_NOT_FOUND`. Another user's device looks exactly like an unknown id.

Apps should call this on sign‑out, so the next person who signs in on the same phone does not get this user's pushes.

**Success response** — `204 No Content`, no body.

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | `deviceId` is not 64 lowercase hex characters |
| 404 | `DEVICE_NOT_FOUND` | Unknown id, belongs to another user, or already removed (by the app, an invalid‑token cleanup or the stale‑device purge) |

**curl example**

```bash
curl -s -i -X DELETE http://localhost:8080/api/notifications/devices/8ed3c2d58b3317286d57beb451cde339a21006d977c29474747875f046976314 \
  -H "Authorization: Bearer $TOKEN"
```

---

## Internal endpoints (Internal — not routed by gateway)

The gateway returns `404` for `/internal/**`. Call the service directly. There is no token check: the endpoint is reachable only from the same machine (`server.address: 127.0.0.1`) or, in a container / Kubernetes deployment, from inside the private network where only the gateway is exposed.

### 8. Send a notification (accept for async delivery)

| | |
|---|---|
| Method & path | `POST /internal/notifications` |
| Via gateway | — (blocked). Direct: `http://localhost:8088/internal/notifications` |
| Access | Internal, no token (network-protected). Called by user, vendor, inventory, order |
| Idempotent | **no**. Each call creates new notifications. Callers must not retry |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Content-Type` | yes | `application/json` |
| `X-Correlation-Id` | no | Propagated by the caller. Copied into the detached chain for logging |
| `X-User-Id` | no | Sent by the caller when it acts for a gateway user (logging only; the recipient comes from the body) |

**Path / query parameters** — none.

**Request body** (`NotificationRequestDto` in the contract, `SendNotificationRequest` in this service)

```json
{
  "recipientType": "VENDOR",
  "recipientId": "5e8f2a7b-1c3d-4e9f-a0b1-c2d3e4f5a6b7",
  "type": "LOW_STOCK",
  "title": "Low stock: Boat Airdopes 141",
  "message": "Only 3 left. Restock soon.",
  "channels": ["IN_APP", "EMAIL"],
  "referenceType": "PRODUCT",
  "referenceId": "e2d4f6a8-1b3c-4d5e-9f70-8a9b0c1d2e3f"
}
```

Other valid shapes:

```json
{ "recipientType": "ADMINS", "type": "VENDOR_APPLICATION_RECEIVED",
  "title": "New vendor application", "message": "Kaveri Handlooms has applied to sell on ShopMCP.",
  "channels": ["IN_APP"], "referenceType": "VENDOR", "referenceId": "8d4c2b1a-9e7f-4a6b-b5c4-d3e2f1a0b9c8" }
```
```json
{ "recipientType": "USER", "recipientId": "9b1d3c5e-2f4a-4b6c-8d7e-1a2b3c4d5e6f", "type": "VENDOR_APPROVED",
  "channels": ["IN_APP", "EMAIL"], "referenceType": "VENDOR", "referenceId": "8d4c2b1a-9e7f-4a6b-b5c4-d3e2f1a0b9c8" }
```
(The last one has no `title`/`message`, so the `VENDOR_APPROVED` template defaults are used.)

| Field | Type | Required | Rules |
|---|---|---|---|
| `recipientType` | enum | yes | `USER`, `VENDOR`, `ADMINS` |
| `recipientId` | UUID string | for `USER`/`VENDOR` | Must be `null`/absent for `ADMINS` |
| `type` | enum | yes | A `NotificationType` value |
| `title` | string | no | Max 150. Blank → template default |
| `message` | string | no | Max 1000. Blank → template default |
| `channels` | string[] | no | Subset of `IN_APP`, `EMAIL`, max 2. Default `["IN_APP"]`. `IN_APP` also sends a push to the recipient's registered devices; there is no separate push value |
| `referenceType` | string | no | Max 30, `^[A-Z_]+$` |
| `referenceId` | string | no | Max 36 |

**Processing flow**

*Synchronous (before the response):*
1. No token check (network-protected).
2. Bean Validation of the body (including `isRecipientIdValid`) → `400 VALIDATION_FAILED`.
3. `NotificationDispatchService.accept(request)`: captures the Reactor Context (correlation id), starts `process(request)` on a **detached** chain (`.subscribe(...)` with an error consumer, `timeout(30 s)`), and returns immediately.
4. Respond `202 Accepted` `{ "accepted": 1 }`.

*Asynchronous (detached chain, after the response):*

5. **Resolve recipients** (`RecipientResolver`):
   - `USER` → `[recipientId]`.
   - `VENDOR` → vendor-service `POST /internal/vendors/batch {"vendorIds":[recipientId]}` → `[vendor.userId]`. Vendor missing → WARN, stop.
   - `ADMINS` → user-service `GET /internal/users/admins` → all active admins (with email). Empty → WARN, stop.
6. **Content**: `NotificationTemplateRegistry.content(type, title, message)` → caller text or template default.
7. **IN_APP** (if requested): build one `Notification` per recipient and `saveAll` (one round trip per row, in one reactive pipeline). Metric `notifications_created_total`.
8. **EMAIL** (if requested), per recipient with concurrency 4:
   1. `RecipientResolver.withEmail(recipient)` → user-service `GET /internal/users/{userId}` when the email isn't known yet (not needed for admins).
   2. User `DISABLED` → skip, no log row. Lookup failed/404 → `email_logs` row `FAILED` with `error`, continue with the next recipient.
   3. `NotificationTemplateRegistry.email(...)` → `EmailMessage`.
   4. `EmailSender.send(message)` → `MockEmailSender` logs `Mock email sent to=as***@example.com subject=...` and returns `SENT_MOCK`.
   5. Insert `email_logs` (`to_email_masked`, `subject`, `body_preview` (first 200 chars), `status`, `error`).
9. **PUSH** (for the notifications stored in step 7; runs in parallel with step 8 through `Mono.zip`), per recipient with concurrency 4 (`shopmcp.push.concurrency`):
   1. `PushDeviceRepository.findByUserId(userId)` → the user's tokens. No device → skip.
   2. Build `PushMessage`: title and body = the stored title and message; data = `notificationId`, `type`, `referenceType`, `referenceId` (empty ones left out).
   3. `PushSender.send(message)` → `FcmPushSender` calls `FirebaseMessaging.sendEachForMulticastAsync` (one multicast to all tokens). With `sender=mock`, `MockPushSender` logs `Mock push sent` instead.
   4. Tokens that failed with `UNREGISTERED`, `INVALID_ARGUMENT` or `SENDER_ID_MISMATCH` → those devices are deleted (metric `notifications_push_devices_removed_total`).
   5. Metric `notifications_push_total{status=sent|failed}` per token. Any error for this recipient → WARN `Push not sent`, `notifications_push_total{status=error}`, and the next recipient continues. Push errors never reach step 10.
10. Any error in steps 5–8 is caught at the end of the chain: WARN log with `correlationId`, metric `notifications_dispatch_failed_total{reason}`. Nothing is propagated (the caller already has its `202`).

**Success response** — `202 Accepted` (no `Location`, nothing is addressable yet)

```json
{ "accepted": 1 }
```

**Error responses** (only synchronous errors are possible. Failures after the `202` are logged, never returned)

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Missing `recipientType`/`type`, unknown enum value, `recipientId` missing for `USER`/`VENDOR` or present for `ADMINS`, field too long, more than 2 channels |
| 400 | `MALFORMED_REQUEST` | Unreadable JSON |

**curl example**

```bash
curl -s -i -X POST http://localhost:8088/internal/notifications \
  -H "X-Correlation-Id: 7d2c9a40-1e3b-4f5a-8c6d-2b1a0f9e8d7c" \
  -H "Content-Type: application/json" \
  -d '{
    "recipientType": "VENDOR",
    "recipientId": "5e8f2a7b-1c3d-4e9f-a0b1-c2d3e4f5a6b7",
    "type": "LOW_STOCK",
    "title": "Low stock: Boat Airdopes 141",
    "message": "Only 3 left. Restock soon.",
    "channels": ["IN_APP", "EMAIL"],
    "referenceType": "PRODUCT",
    "referenceId": "e2d4f6a8-1b3c-4d5e-9f70-8a9b0c1d2e3f"
  }'
# HTTP/1.1 202 Accepted
# {"accepted":1}
```

### Implementation sketch: accept and detach

```java
public Mono<NotificationAcceptedResponse> accept(SendNotificationRequest request) {
    return Mono.deferContextual(ctx -> {
        process(request)
            .timeout(props.processingTimeout())                       // 30 s safety net
            .contextWrite(c -> c.putAll(ctx.readOnly()))              // keep correlationId / trace for logs
            .subscribe(
                unused -> { },
                error -> {
                    failures.increment();                             // notifications_dispatch_failed_total
                    log.atWarn().setMessage("Notification dispatch failed")
                       .addKeyValue("type", request.type())
                       .addKeyValue("recipientType", request.recipientType())
                       .setCause(error).log();
                });
        return Mono.just(new NotificationAcceptedResponse(1));
    });
}
```
> `process(...)` itself handles per‑recipient email failures (writes `FAILED` rows and continues) so that only resolution failures or the timeout reach the error consumer. Never call `.block()` here, and never use `subscribe()` without an error consumer (that drops errors silently).
