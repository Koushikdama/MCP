# 11.4 — Notification Service: Sequence Flows

Participants: `NS` = notification-service, `DB` = notification_db, `US` = user-service, `VS` = vendor-service, `ES` = `EmailSender` (`MockEmailSender`), `FS` = Firestore collection `push_devices`, `PS` = `PushSender` (`FcmPushSender` or `MockPushSender`), `FCM` = Firebase Cloud Messaging. Every internal call carries `X-Correlation-Id` (and `X-User-Id` when the caller acts for a gateway user); there is no internal token, `/internal/**` is reachable only from the same machine / private network. Public inbox calls arrive from the gateway with `X-User-Id` (and the other `X-User-*` headers); notification-service validates no token.

## 1. Accept and dispatch: `USER` recipient, `IN_APP` + `EMAIL`

Example: order-service tells a customer their order is confirmed.

```mermaid
sequenceDiagram
    autonumber
    participant OS as order-service (caller)
    participant NS as notification-service
    participant DB as notification_db
    participant US as user-service
    participant ES as MockEmailSender

    OS->>NS: POST /internal/notifications {USER, userId, ORDER_CONFIRMED, [IN_APP, EMAIL]}
    NS->>NS: Bean Validation (no token check)
    alt body invalid
        NS-->>OS: 400 VALIDATION_FAILED
    else valid
        NS->>NS: start detached chain (context copied, timeout 30 s)
        NS-->>OS: 202 {"accepted": 1}
        Note over OS,NS: Caller is done. Everything below runs after the response.
        NS->>NS: resolve USER → [userId] (no remote call)
        NS->>NS: content = caller title/message or template default
        NS->>DB: INSERT notifications (user_id, ORDER_CONFIRMED, is_read = false)
        NS->>US: GET /internal/users/{userId}
        alt user found and ACTIVE
            US-->>NS: 200 UserSummaryDto {email, firstName, status ACTIVE}
            NS->>NS: build EmailMessage (subject "[ShopMCP] title", body "Hi Asha, ...")
            NS->>ES: send(EmailMessage)
            ES->>ES: log "Mock email sent" to=as***@example.com
            ES-->>NS: EmailSendResult SENT_MOCK
            NS->>DB: INSERT email_logs (as***@example.com, SENT_MOCK)
        else user DISABLED
            US-->>NS: 200 UserSummaryDto {status DISABLED}
            NS->>NS: skip email (in-app row already stored)
        else 404, timeout or 5xx after 2 retries
            US-->>NS: error
            NS->>DB: INSERT email_logs (to_email_masked NULL, FAILED, error)
        end
    end
```

**Notes**
- The `202` is returned **before** any database or remote work. The caller's latency doesn't depend on user-service or MySQL.
- The in‑app row is written first, so an email problem never loses the in‑app notification.
- No transaction spans the steps. Each insert is independent, so a crash halfway leaves whatever was already written. Notifications are informational, which makes this acceptable.
- `GET /internal/users/{userId}` is read‑only, so `UserClient` retries it (max 2, backoff from 200 ms, only on connect errors, timeouts or 503) behind the `user` circuit breaker.
- The full email address exists only in memory during the send. Logs and `email_logs` hold the masked form only.
- Once the in‑app row is stored, the push to the user's devices runs in parallel with the email (flow 9). It is left out of this diagram to keep it readable.

---

## 2. `VENDOR` recipient resolution

Example: inventory-service reports low stock for one of Acme Audio's products.

```mermaid
sequenceDiagram
    autonumber
    participant IS as inventory-service (caller)
    participant NS as notification-service
    participant VS as vendor-service
    participant DB as notification_db

    IS->>NS: POST /internal/notifications {VENDOR, vendorId, LOW_STOCK, [IN_APP, EMAIL]}
    NS-->>IS: 202 {"accepted": 1}
    NS->>VS: POST /internal/vendors/batch {"vendorIds": [vendorId]}
    alt vendor returned
        VS-->>NS: 200 [{id, userId, storeName "Acme Audio", status}]
        NS->>NS: recipients = [vendor.userId]
        NS->>DB: INSERT notifications (user_id = vendor.userId, LOW_STOCK)
        Note over NS,DB: EMAIL channel continues exactly as in flow 1 (user lookup, send, email_logs)
    else vendor id unknown (omitted from result)
        VS-->>NS: 200 []
        NS->>NS: WARN "Recipient not resolved" (vendorId, correlationId), stop
    else vendor-service down, timeout or circuit open (after 2 retries)
        VS-->>NS: error
        NS->>NS: WARN + notifications_dispatch_failed_total{reason=vendor}, stop
    end
```

**Notes**
- The vendor's status is not checked. A suspended vendor still gets operational notifications (e.g. low stock) in their inbox.
- vendor-service never sends `recipientType: VENDOR` itself (it uses `USER` with the known owner id), so this lookup can't loop back into a vendor-service request.
- A failed resolution drops the notification. With Kafka, the event would be retried from the topic instead.

---

## 3. `ADMINS` fan‑out

Example: vendor-service reports a new vendor application.

```mermaid
sequenceDiagram
    autonumber
    participant VSC as vendor-service (caller)
    participant NS as notification-service
    participant US as user-service
    participant DB as notification_db
    participant ES as MockEmailSender

    VSC->>NS: POST /internal/notifications {ADMINS, VENDOR_APPLICATION_RECEIVED, [IN_APP]}
    NS-->>VSC: 202 {"accepted": 1}
    NS->>US: GET /internal/users/admins
    alt one or more active admins
        US-->>NS: 200 [UserSummaryDto admin1, UserSummaryDto admin2]
        NS->>DB: INSERT notifications x2 (saveAll, one row per admin)
        opt EMAIL also requested
            par admin 1
                NS->>ES: send (email already known from admins list)
                NS->>DB: INSERT email_logs (SENT_MOCK)
            and admin 2
                NS->>ES: send
                NS->>DB: INSERT email_logs (SENT_MOCK)
            end
        end
    else no active admins
        US-->>NS: 200 []
        NS->>NS: WARN "No admins to notify", stop
    else user-service unavailable (after 2 retries)
        US-->>NS: error
        NS->>NS: WARN + notifications_dispatch_failed_total{reason=user}, stop
    end
```

**Notes**
- The admins list already contains email and first name, so no per‑admin lookup is needed.
- Email sends run with bounded concurrency (`shopmcp.notification.email-concurrency`, default 4) using `flatMap(..., 4)`.
- Every admin gets their **own** notification row, so each admin's read state is independent.

---

## 4. Detached chain failure modes (timeout and crash)

```mermaid
sequenceDiagram
    autonumber
    participant C as caller service
    participant NS as notification-service
    participant US as user-service
    participant DB as notification_db

    C->>NS: POST /internal/notifications {ADMINS, ...}
    NS-->>C: 202 {"accepted": 1}
    NS->>US: GET /internal/users/admins
    alt user-service hangs and the 30 s chain timeout fires
        NS->>NS: TimeoutException reaches the error consumer
        NS->>NS: WARN "Notification dispatch failed" + metric
        Note over NS,DB: Nothing stored. The caller is never told.
    else instance crashes or restarts before step 3 finishes
        Note over NS,DB: In-memory work is lost. No row, no retry.
    else normal
        US-->>NS: 200 admins
        NS->>DB: INSERT notifications
    end
```

**Notes**
- This is the accepted trade‑off of "202 then process in memory": low caller latency and simple code, at the cost of losing notifications on crashes and downstream outages.
- Mitigations now: per‑call timeouts (2 s) and retries inside the chain, an overall 30 s timeout, WARN logs with `correlationId` so support can find what was lost, and the `notifications_dispatch_failed_total` metric for alerting.
- Later: callers write an outbox row in their own transaction and publish to Kafka. notification-service consumes with at‑least‑once delivery and de‑duplicates by event id.

---

## 5. List inbox and unread count

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant GW as api-gateway
    participant NS as notification-service
    participant DB as notification_db

    U->>GW: GET /api/notifications?unreadOnly=true&page=0&size=10 (Bearer token)
    GW->>GW: validate token, session check, rule notifications
    GW->>NS: forward with X-User-Id, X-User-Roles, X-User-Permissions
    NS->>NS: GatewayUserFilter, validate params, userId = X-User-Id
    alt params invalid (size above 100)
        NS-->>U: 400 VALIDATION_FAILED
    else valid
        par page
            NS->>DB: SELECT ... WHERE user_id = ? AND is_read = FALSE ORDER BY created_at DESC LIMIT 10 OFFSET 0
        and total
            NS->>DB: SELECT COUNT(*) WHERE user_id = ? AND is_read = FALSE
        end
        NS-->>U: 200 PageResponse of NotificationResponse
    end

    U->>GW: GET /api/notifications/unread-count (Bearer token)
    GW->>NS: forward with X-User-Id
    NS->>DB: SELECT COUNT(*) WHERE user_id = ? AND is_read = FALSE
    NS-->>U: 200 {"count": 3}
```

**Notes**
- `user_id = X-User-Id` is part of every query, so no other user's data can ever be returned.
- Both queries run in parallel (`Mono.zip`) and are served by `idx_notifications_user_read_created`. The full list (`unreadOnly=false`) uses `idx_notifications_user_created`.

---

## 6. Mark one notification as read

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant NS as notification-service
    participant DB as notification_db

    U->>NS: PATCH /api/notifications/{id}/read (via gateway, X-User-Id)
    NS->>DB: UPDATE notifications SET is_read = TRUE, read_at = now WHERE id = ? AND user_id = ? AND is_read = FALSE
    DB-->>NS: affected rows (1 or 0)
    NS->>DB: SELECT * FROM notifications WHERE id = ? AND user_id = ?
    alt row found and update affected 1
        NS-->>U: 200 NotificationResponse (read true, readAt = now)
    else row found and update affected 0 (already read)
        NS-->>U: 200 NotificationResponse (original readAt)
    else no row (unknown id, other user's id, or purged)
        NS-->>U: 404 NOTIFICATION_NOT_FOUND
    end
```

**Notes**
- Idempotent: repeating the call changes nothing and returns the same body.
- The conditional `WHERE is_read = FALSE` makes concurrent calls safe. Only the first one sets `read_at`.
- Another user's id returns 404, not 403, so ids can't be probed.

---

## 7. Mark all as read

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant NS as notification-service
    participant DB as notification_db

    U->>NS: PATCH /api/notifications/read-all (via gateway, X-User-Id)
    NS->>DB: UPDATE notifications SET is_read = TRUE, read_at = now WHERE user_id = ? AND is_read = FALSE
    DB-->>NS: affected rows n
    alt n greater than 0
        NS-->>U: 200 {"updated": n}
    else nothing unread
        NS-->>U: 200 {"updated": 0}
    end
```

**Notes**
- One statement, no read‑modify‑write loop, so it is atomic for the user's rows.
- A notification that arrives during the call stays unread, which is the intended behaviour.

---

## 8. Retention job (daily 03:00)

```mermaid
sequenceDiagram
    autonumber
    participant SCH as Spring scheduler
    participant JOB as NotificationRetentionJob
    participant DB as notification_db

    SCH->>JOB: trigger cron "0 0 3 * * *" (Asia/Kolkata)
    JOB->>JOB: cutoffRead = now - 90 days, cutoffEmail = now - 30 days, cutoffDevice = now - 60 days
    loop until a batch deletes 0 rows
        JOB->>DB: DELETE FROM notifications WHERE is_read = TRUE AND created_at < cutoffRead LIMIT 1000
        DB-->>JOB: deleted count
    end
    loop until a batch deletes 0 rows
        JOB->>DB: DELETE FROM email_logs WHERE created_at < cutoffEmail LIMIT 1000
        DB-->>JOB: deleted count
    end
    loop until a batch deletes fewer than 1000
        JOB->>DB: push_devices where lastSeenAt < cutoffDevice, limit 1000, batch delete
        DB-->>JOB: deleted count
    end
    alt success
        JOB->>JOB: INFO "Retention purge" notifications=n1 emailLogs=n2 pushDevices=n3
    else DB error
        JOB->>JOB: ERROR log, metric. Next run tomorrow retries naturally
    end
```

**Notes**
- The job method returns `Mono<Void>`. Spring 6.1+ subscribes to it, so no thread is blocked. The batch loop is `Mono.defer(deleteBatch).repeat().takeUntil(count == 0)`, summed with `reduce`.
- Batches of 1000 keep each `DELETE` short and avoid long row locks on the inbox table during the purge.
- Unread notifications are never purged. Deletes are idempotent, so running on several instances at once is harmless.
- Cutoffs are computed in UTC (`Instant.now().minus(...)`). Only the trigger time uses `Asia/Kolkata`.
- Stale devices: `push_devices` whose `lastSeenAt` is older than `shopmcp.push.stale-device-days` (60) are deleted last, in batches of `delete-batch-size` (1000). Metric `notifications_purged_total{table=push_devices}`. FCM tokens of apps not opened for weeks stop working anyway, so this stops pushes to phones that are no longer used.

---

## 9. Push after an in‑app notification

Example: order-service confirms Asha's order with `[IN_APP, EMAIL]`. Asha has two devices registered. Flow 1 runs as before; this is the push branch that starts once the inbox rows are stored.

```mermaid
sequenceDiagram
    autonumber
    participant NS as notification-service
    participant FS as Firestore (push_devices)
    participant PS as PushSender
    participant FCM as Firebase Cloud Messaging

    Note over NS: Inbox rows stored (flow 1). Emails and pushes now run in parallel (Mono.zip).
    loop each stored notification, up to 4 recipients at a time
        NS->>FS: devices where userId = recipient, order by lastSeenAt desc
        alt no device
            FS-->>NS: []
            NS->>NS: skip (nothing counted)
        else devices found
            FS-->>NS: [device A, device B]
            NS->>NS: PushMessage(tokens, title, message, data notificationId, type, referenceType, referenceId)
            NS->>PS: send(PushMessage)
            alt sender = fcm
                PS->>FCM: sendEachForMulticastAsync (one multicast, 2 tokens)
                FCM-->>PS: BatchResponse [A ok, B UNREGISTERED]
                PS-->>NS: PushSendResult sent 1, failed 1, invalidTokens [B]
                NS->>FS: batch delete device B
                NS->>NS: INFO "Invalid push devices removed", notifications_push_devices_removed_total +1
            else sender = mock
                PS->>PS: INFO "Mock push sent" (devices 2, title)
                PS-->>NS: PushSendResult sent 2, failed 0
            end
            NS->>NS: notifications_push_total{status=sent} and {status=failed}
        end
    end
    alt Firestore or FCM error for one recipient
        NS->>NS: WARN "Push not sent" (userId, notificationId), notifications_push_total{status=error}
        Note over NS: Other recipients continue. Inbox and email are not touched.
    end
    NS->>NS: DEBUG "Notification dispatched" (pushSent, pushFailed, emailsSent, ...)
```

**Notes**
- Push needs a stored inbox row. A request with only `EMAIL`, or one whose inbox write failed, sends no push.
- The push data lets the app open the right screen: `notificationId` for the inbox entry, `referenceType` / `referenceId` for the order, product or vendor.
- Only `UNREGISTERED`, `INVALID_ARGUMENT` and `SENDER_ID_MISMATCH` delete a device. Other failures (for example FCM unavailable) are counted as `failed` and the device is kept for the next push.
- A push is not retried. A lost push is acceptable because the notification is still in the inbox.
- Pushes run inside the same detached chain, so the 30 s chain timeout also covers them.

---

## 10. Register, list and remove a device

```mermaid
sequenceDiagram
    autonumber
    actor A as Client app
    participant GW as api-gateway
    participant NS as notification-service
    participant FS as Firestore (push_devices)

    A->>A: get FCM token from notification-service's Firebase project
    A->>GW: POST /api/notifications/devices {token, platform} (Bearer token)
    GW->>GW: validate token, session check, rule notifications
    GW->>NS: forward with X-User-Id
    alt body invalid
        NS-->>A: 400 VALIDATION_FAILED
    else valid
        NS->>NS: id = SHA-256 hex of token
        NS->>FS: get push_devices/{id}
        alt not found
            NS->>FS: set {id, userId, token, platform, createdAt = lastSeenAt = now}
            NS->>FS: devices of user by lastSeenAt desc, delete beyond 10th
            NS-->>A: 201 {id, platform, createdAt, lastSeenAt}
        else found, same user
            NS->>FS: set (lastSeenAt = now, platform)
            NS->>FS: devices of user by lastSeenAt desc, delete beyond 10th
            NS-->>A: 200 {id, platform, createdAt, lastSeenAt}
        else found, another user
            NS->>NS: INFO "Push device moved to another user" (deviceId)
            NS->>FS: set {userId = caller, createdAt = lastSeenAt = now}
            NS->>FS: devices of user by lastSeenAt desc, delete beyond 10th
            NS-->>A: 201 {id, platform, createdAt, lastSeenAt}
        end
    end

    A->>GW: GET /api/notifications/devices
    GW->>NS: forward with X-User-Id
    NS->>FS: devices where userId = caller, order by lastSeenAt desc
    NS-->>A: 200 [{id, platform, createdAt, lastSeenAt}]

    A->>GW: DELETE /api/notifications/devices/{deviceId} (on sign-out)
    GW->>NS: forward with X-User-Id
    alt deviceId not 64 lowercase hex
        NS-->>A: 400 VALIDATION_FAILED
    else valid
        NS->>FS: transaction: read push_devices/{deviceId}, delete if userId = caller
        alt deleted
            NS-->>A: 204
        else unknown or another user's
            NS-->>A: 404 DEVICE_NOT_FOUND
        end
    end
```

**Notes**
- The app registers after every sign‑in and whenever the Firebase SDK reports a new token. Repeating it is safe and keeps `lastSeenAt` fresh, so the device is not purged after 60 days.
- The device that was just registered always has the newest `lastSeenAt`, so the trim to 10 never removes it.
- The token never leaves the service: responses and logs carry only the device id.
- Another user's device id returns 404, not 403, so ids can't be probed.
