# notification-service

notification-service stores in-app notifications for users, sends push notifications to their phones and browsers through Firebase Cloud Messaging (FCM), and sends (mock) emails. Other services tell it what happened with one internal call; signed-in users read their inbox and mark messages as read. It runs on port 8088.

## What it does

- **Accept a notification.** Other services send one internal request that says what happened (the type), who should get it, and on which channels. The service answers `202 Accepted` at once and does the real work in the background, so the caller never waits.
- **Find the recipients.** The recipient can be:
  - `USER`: one user, by user id.
  - `VENDOR`: a shop, by vendor id. The service asks vendor-service who owns the shop and notifies that user.
  - `ADMINS`: every active admin. The service asks user-service for the list.
- **Channels.** `IN_APP` saves one notification per recipient in the inbox. `EMAIL` sends one email per recipient. If the caller sends no channel, `IN_APP` is used.
- **Default texts.** If the caller sends no `title` or `message`, the service uses a default text for that notification type (for example "Order confirmed"). Email subjects start with `[ShopMCP] ` and the body has a short greeting with the user's first name.
- **Emails are not really sent.** The only email sender in the code is a mock. It writes a log line ("Mock email sent") with a masked address and the subject, and the service saves a row in `email_logs` with status `SENT_MOCK`. If the user has no email address, or the user lookup fails, the row gets status `FAILED` with the reason. Users with status `DISABLED` get no email (the in-app notification is still saved).
- **Addresses are always masked.** Full email addresses are never stored or logged, only a masked form such as `as***@` followed by the domain.
- **One channel does not block the other.** In-app notifications are saved first. Each email is handled on its own, so one failure does not stop the rest.
- **Push notifications (FCM).** A client app (Android, iOS or a website) registers its FCM token with the service. Each time a notification is saved to a user's inbox, the service also sends it as a push to every device that user registered. The push carries the title and message, plus `notificationId`, `type`, `referenceType` and `referenceId` as data, so the app can open the right screen. There is no push for email-only notifications.
- **Devices are kept tidy.** A user can have up to 10 devices; when an 11th is registered, the one not seen for the longest time is removed. When FCM says a token is no longer valid (the app was uninstalled, for example), the service deletes that device. Devices not seen for 60 days are deleted by the nightly clean-up.
- **A push failure never blocks anything.** If FCM is down or slow, the inbox notification and the emails are still saved. The failure is only logged and counted.
- **Inbox.** A user can list their notifications (newest first, optionally only unread ones), see how many are unread, mark one as read, or mark all as read.
- **Clean-up.** Old read notifications, old email logs and devices not seen for a long time are deleted every night (see Scheduled jobs).
- **Best effort, not guaranteed.** Work after the `202` happens in memory. If the service stops in the middle, that notification is lost. If a recipient cannot be found (for example vendor-service is down after retries), the notification is dropped and a warning is logged. Notifications are informational, so this is accepted for now.

Notification types: `WELCOME`, `ORDER_PLACED`, `ORDER_CONFIRMED`, `PAYMENT_FAILED`, `ORDER_CANCELLED`, `ORDER_SHIPPED`, `ORDER_DELIVERED`, `NEW_ORDER_FOR_VENDOR`, `VENDOR_APPLICATION_RECEIVED`, `VENDOR_APPROVED`, `VENDOR_REJECTED`, `VENDOR_SUSPENDED`, `LOW_STOCK`.

## Who can call it

- Clients call the inbox endpoints only through the api-gateway at `http://localhost:8080`, with a Firebase ID token in the `Authorization: Bearer ...` header.
- The gateway checks the token and the session, checks the access rules, and then sends the caller to this service in the headers `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions`. This service does no token check. It trusts these headers. A request without `X-User-Id` gets `401`.
- Permission that matters here: `notifications:manage:own`. Every normal user (role `USER`) has it. It allows reading and marking your own notifications, and managing your own push devices, only. There is no staff view of other users' inboxes.
- Another user's notification is reported as `404 NOTIFICATION_NOT_FOUND`.
- Sending notifications is not public. Only other services call the internal path.

## Endpoints

All paths are called through the gateway, for example `http://localhost:8080/api/notifications`.

### Inbox

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| GET | `/api/notifications` | Signed-in user (`notifications:manage:own`) | Lists the caller's notifications, newest first, one page at a time. |
| GET | `/api/notifications/unread-count` | Signed-in user (`notifications:manage:own`) | Returns the number of unread notifications, as `{"count": n}`. |
| PATCH | `/api/notifications/{notificationId}/read` | Signed-in user (`notifications:manage:own`) | Marks one of the caller's notifications as read and returns it. |
| PATCH | `/api/notifications/read-all` | Signed-in user (`notifications:manage:own`) | Marks all of the caller's unread notifications as read. Returns `{"updated": n}`. |

Things to know:

- **List parameters:** `unreadOnly` (`true` or `false`, default `false`), `page` (from 0, default 0), `size` (1 to 100, default 20). There is no sort option.
- Each notification has `id`, `type`, `title`, `message`, `referenceType` and `referenceId` (for example `ORDER` and the order id), `read`, `readAt` and `createdAt`.
- **Mark read is safe to repeat.** Marking a notification that is already read returns it unchanged, with its first `readAt`.
- `notificationId` must be a UUID, otherwise `400 VALIDATION_FAILED`. An unknown id, another user's id, or a notification already deleted by the clean-up job gives `404 NOTIFICATION_NOT_FOUND`.

### Push devices

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| POST | `/api/notifications/devices` | Signed-in user (`notifications:manage:own`) | Registers this app's FCM token for the caller. Returns `201` for a new device and `200` when the same token is sent again (it only updates the "last seen" time). |
| GET | `/api/notifications/devices` | Signed-in user (`notifications:manage:own`) | Lists the caller's devices, most recently seen first. |
| DELETE | `/api/notifications/devices/{deviceId}` | Signed-in user (`notifications:manage:own`) | Removes one of the caller's devices, so it gets no more pushes. Returns `204`. |

Things to know:

- **Body of POST:** `{"token": "<FCM registration token>", "platform": "ANDROID" | "IOS" | "WEB"}`. A missing or unknown platform, or a token with characters an FCM token never has, gives `400 VALIDATION_FAILED`.
- **When to call it:** after sign-in, and again whenever the app gets a new FCM token. Calling it again with the same token is safe.
- **On sign-out,** the app should call `DELETE` with its `deviceId`, so the next person who signs in on that phone does not get this user's pushes. If someone else signs in and registers the same token, the device moves to that new user automatically.
- A device is returned as `id`, `platform`, `createdAt` and `lastSeenAt`. The token itself is never returned. The `id` is a fixed fingerprint of the token (64 hex characters), so the app can keep it and use it for `DELETE`.
- Another user's device, or an unknown id, gives `404 DEVICE_NOT_FOUND`. A `deviceId` that is not 64 hex characters gives `400 VALIDATION_FAILED`.
- **The app must use this service's Firebase project for messaging.** FCM only accepts tokens that were created for the same Firebase project that sends the push. Your app should get its FCM token from notification-service's Firebase project, even though it signs in with the user-service project.

## Internal endpoints

This path is for service-to-service calls only. It is not reachable through the gateway (the gateway returns `404` for `/internal/**`), and there is no internal token: the network protects it.

| Method | Path | Called by | What it does |
|---|---|---|---|
| POST | `/internal/notifications` | user-service (`WELCOME`), vendor-service (`VENDOR_APPLICATION_RECEIVED` to admins, `VENDOR_APPROVED` / `VENDOR_REJECTED` / `VENDOR_SUSPENDED` to the owner), inventory-service (`LOW_STOCK` to a vendor), order-service (order events to the customer, `NEW_ORDER_FOR_VENDOR` and `ORDER_CANCELLED` to vendors) | Checks the request, answers `202` with `{"accepted": 1}`, then finds the recipients, saves in-app notifications, sends pushes to their devices and sends mock emails in the background. |

Things to know:

- **Body:** `recipientType` (`USER`, `VENDOR` or `ADMINS`, required), `recipientId` (a UUID; required for `USER` and `VENDOR`, must be empty for `ADMINS`), `type` (required), `title` (optional, up to 150 characters), `message` (optional, up to 1000 characters), `channels` (optional, `IN_APP` and/or `EMAIL`), `referenceType` (optional, capital letters and `_`, up to 30 characters) and `referenceId` (optional, up to 36 characters).
- A bad body gives `400 VALIDATION_FAILED`. Problems after the `202` are only logged, never returned to the caller.
- **Not idempotent.** The same request sent twice creates two notifications, so callers send it once and do not retry.

## Scheduled jobs

| Job | How often | What it does and why |
|---|---|---|
| `NotificationRetentionJob` | Every day at 03:00, Asia/Kolkata time | First deletes read notifications created more than 90 days ago, then deletes email logs created more than 30 days ago, then deletes push devices not seen for 60 days, 1000 at a time until none are left. Unread notifications are never deleted. Why: to keep the inbox and the email audit log small, not keep old personal data longer than needed, and stop sending to phones that are no longer used (FCM tokens go stale when an app is not opened for weeks). |

## Data it stores

Firestore, in notification-service's own Firebase project.

| Collection | What it holds |
|---|---|
| `notifications` | One document per in-app notification: user id, type, title, message, reference, read flag, read time, creation time. |
| `push_devices` | One document per registered device: id (fingerprint of the token), user id, FCM token, platform, created time, last seen time. |
| `email_logs` | One document per email attempt: user id, masked address, subject, the first 200 characters of the body, status (`SENT_MOCK` or `FAILED`), error reason, time. |

## Other services it talks to

All calls are read-only, with timeouts, up to 2 retries on temporary errors and a circuit breaker (it stops calling a service that keeps failing, for a short time).

- **user-service:**
  - `GET /internal/users/admins` to find all active admins for `ADMINS` notifications. If it keeps failing, the notification is dropped and a warning is logged.
  - `GET /internal/users/{userId}` to get the email address and first name for the `EMAIL` channel. If it fails or the user is not found, no email is sent and a `FAILED` row is saved in `email_logs`. The in-app notification is not affected.
- **Firebase Cloud Messaging:** sends pushes with the Firebase Admin SDK, using this service's own service-account key. If FCM fails, the push is skipped and logged; nothing else is affected.
- **vendor-service:** `POST /internal/vendors/batch` to find the owner of a shop for `VENDOR` notifications. If the shop is not found or the call keeps failing, the notification is dropped and a warning is logged.

## Configuration

- All settings are in `src/main/resources/application.yml`. The values there are literal (no placeholders).
- You can override any setting with an environment variable using Spring relaxed binding: write the property path in upper case, replace `.` with `_`, and drop `-`. Example: `shopmcp.firebase.emulator-host` becomes `SHOPMCP_FIREBASE_EMULATORHOST`.
- The service binds to `127.0.0.1` by default, so only the same machine can reach it. When you deploy in containers, set `SERVER_ADDRESS=0.0.0.0` inside a private network and never expose the service port. Anyone who can reach this port can read any user's inbox or send notifications.

| Setting | Override with | Default | What it controls |
|---|---|---|---|
| `server.port` | `SERVER_PORT` | `8088` | HTTP port |
| `server.address` | `SERVER_ADDRESS` | `127.0.0.1` | Network address the service listens on |
| `shopmcp.firebase.project-id` | `SHOPMCP_FIREBASE_PROJECTID` | notification-service's own project | Firebase project that holds the Firestore data |
| `shopmcp.firebase.credentials-path` | `SHOPMCP_FIREBASE_CREDENTIALSPATH` | `secrets/notification-service.json` | Service-account key file (relative to the folder you start the service from) |
| `shopmcp.firebase.emulator-host` | `SHOPMCP_FIREBASE_EMULATORHOST` | not set | `host:port` of a Firestore emulator; when set, no key file is needed |
| `shopmcp.services.user-service` | `SHOPMCP_SERVICES_USERSERVICE` | `http://localhost:8081` | Base URL of user-service |
| `shopmcp.services.vendor-service` | `SHOPMCP_SERVICES_VENDORSERVICE` | `http://localhost:8082` | Base URL of vendor-service |
| `shopmcp.notification.processing-timeout` | `SHOPMCP_NOTIFICATION_PROCESSINGTIMEOUT` | `30s` | Time limit for the background work of one notification |
| `shopmcp.notification.email-concurrency` | `SHOPMCP_NOTIFICATION_EMAILCONCURRENCY` | `4` | How many emails of one notification are handled at the same time |
| `shopmcp.notification.retention.cron` | `SHOPMCP_NOTIFICATION_RETENTION_CRON` | `0 0 3 * * *` | When the clean-up job runs |
| `shopmcp.notification.retention.zone` | `SHOPMCP_NOTIFICATION_RETENTION_ZONE` | `Asia/Kolkata` | Time zone of that schedule |
| `shopmcp.notification.retention.read-notification-days` | `SHOPMCP_NOTIFICATION_RETENTION_READNOTIFICATIONDAYS` | `90` | Age after which read notifications are deleted |
| `shopmcp.notification.retention.email-log-days` | `SHOPMCP_NOTIFICATION_RETENTION_EMAILLOGDAYS` | `30` | Age after which email logs are deleted |
| `shopmcp.push.sender` | `SHOPMCP_PUSH_SENDER` | `fcm` | `fcm` sends real pushes through Firebase Cloud Messaging. `mock` only writes a log line ("Mock push sent"); use it for local runs against the emulator and in tests |
| `shopmcp.push.max-devices-per-user` | `SHOPMCP_PUSH_MAXDEVICESPERUSER` | `10` | How many devices one user can have |
| `shopmcp.push.stale-device-days` | `SHOPMCP_PUSH_STALEDEVICEDAYS` | `60` | Devices not seen for this many days are deleted by the clean-up job |
| `shopmcp.push.concurrency` | `SHOPMCP_PUSH_CONCURRENCY` | `4` | How many users' pushes are sent at the same time |
| `shopmcp.email.sender` | `SHOPMCP_EMAIL_SENDER` | `mock` | Email sender. `mock` is the only one in the code |
| `shopmcp.email.from` | `SHOPMCP_EMAIL_FROM` | the configured sender address | "From" address used on emails |
| `shopmcp.email.preview-length` | `SHOPMCP_EMAIL_PREVIEWLENGTH` | `200` | How many body characters are saved in `email_logs` |

Warning: `application.yml` files in this repository contain real secrets and project settings. Do not commit them with real values.

## Run and test

Requires JDK 21.

```bash
./mvnw -pl notification-service -am package
cd notification-service && java -jar target/notification-service-0.1.0-SNAPSHOT.jar
```

Start the jar from the `notification-service` folder, because the credentials path `secrets/notification-service.json` is relative to the current folder. To run against a local Firestore emulator instead of the real project, set `SHOPMCP_FIREBASE_EMULATORHOST=127.0.0.1:9180`, and set `SHOPMCP_PUSH_SENDER=mock` so no real pushes are sent (there is no FCM emulator). Tests always use the mock push sender (`src/test/resources/config/application.yml`).

Tests need a running Firestore emulator:

```bash
FIRESTORE_EMULATOR_HOST=127.0.0.1:9180 ./mvnw -pl notification-service test
```

The API is documented in Swagger UI at the gateway: http://localhost:8080/swagger-ui.html. Internal paths are hidden there.

## More detail

- [Service overview](../docs/11-notification-service/README.md)
- [Entities and data model](../docs/11-notification-service/01-entities-and-er-diagram.md)
- [Class diagram](../docs/11-notification-service/02-class-diagram.md)
- [API endpoints (full request and response examples)](../docs/11-notification-service/03-api-endpoints.md)
- [Sequence flows](../docs/11-notification-service/04-sequence-flows.md)
- [Gateway trust model](../docs/01-cross-cutting/02-authentication-authorization.md#54-gateway-trust-model)
- [Roles and permissions](../docs/01-cross-cutting/07-roles-and-permissions.md)
