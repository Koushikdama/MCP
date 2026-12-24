# 11.2 — Notification Service: Class Diagram

Layered structure: `controller → service → repository / client`. The email and push channels are outbound integrations and live in `client/email/` and `client/push/`. Every method is non‑blocking.

## 1. Layered class diagram

### 1.1 Controllers, services, repositories, clients

```mermaid
classDiagram
    direction TB

    class NotificationController {
        <<RestController>>
        +list(boolean unreadOnly, int page, int size) Mono~PageResponse~NotificationResponse~~
        +unreadCount() Mono~UnreadCountResponse~
        +markRead(String notificationId) Mono~NotificationResponse~
        +markAllRead() Mono~MarkAllReadResponse~
    }
    class InternalNotificationController {
        <<RestController>>
        +send(SendNotificationRequest request) Mono~ResponseEntity~NotificationAcceptedResponse~~
    }

    class NotificationService {
        <<Service>>
        +list(String userId, boolean unreadOnly, Pageable pageable) Mono~PageResponse~NotificationResponse~~
        +countUnread(String userId) Mono~UnreadCountResponse~
        +markRead(String userId, String notificationId) Mono~NotificationResponse~
        +markAllRead(String userId) Mono~MarkAllReadResponse~
    }
    class NotificationDispatchService {
        <<Service>>
        +accept(SendNotificationRequest request) Mono~NotificationAcceptedResponse~
        -process(SendNotificationRequest request) Mono~Void~
        -storeInApp(List~Recipient~ recipients, NotificationContent content, SendNotificationRequest request) Mono~Long~
        -sendEmails(List~Recipient~ recipients, NotificationContent content) Mono~Long~
        -sendEmail(Recipient recipient, NotificationContent content) Mono~EmailLog~
        -deliver(SendNotificationRequest request, NotificationContent content, List~Recipient~ recipients) Mono~DispatchResult~
    }
    class RecipientResolver {
        <<Component>>
        +resolve(RecipientType type, String recipientId) Mono~List~Recipient~~
        +withEmail(Recipient recipient) Mono~Recipient~
    }
    class NotificationTemplateRegistry {
        <<Component>>
        +content(NotificationType type, String title, String message) NotificationContent
        +email(Recipient recipient, NotificationContent content) EmailMessage
    }
    class NotificationRetentionJob {
        <<Component>>
        +purge() Mono~Void~
        -purgeReadNotifications(Instant cutoff) Mono~Long~
        -purgeEmailLogs(Instant cutoff) Mono~Long~
        -purgeStaleDevices(Instant cutoff) Mono~Long~
    }

    class NotificationRepository {
        <<interface>>
        +findByUserIdOrderByCreatedAtDesc(String userId, Pageable pageable) Flux~Notification~
        +findByUserIdAndReadFalseOrderByCreatedAtDesc(String userId, Pageable pageable) Flux~Notification~
        +countByUserId(String userId) Mono~Long~
        +countByUserIdAndReadFalse(String userId) Mono~Long~
        +findByIdAndUserId(String id, String userId) Mono~Notification~
        +markRead(String id, String userId, Instant readAt) Mono~Integer~
        +markAllRead(String userId, Instant readAt) Mono~Integer~
        +deleteReadCreatedBefore(Instant cutoff, int limit) Mono~Integer~
        +saveAll(Iterable~Notification~ rows) Flux~Notification~
    }
    class EmailLogRepository {
        <<interface>>
        +save(EmailLog log) Mono~EmailLog~
        +deleteCreatedBefore(Instant cutoff, int limit) Mono~Integer~
    }

    class UserClient {
        <<Component>>
        +findById(String userId) Mono~UserSummaryDto~
        +findAdmins() Flux~UserSummaryDto~
    }
    class VendorClient {
        <<Component>>
        +findByIds(List~String~ vendorIds) Flux~VendorSummaryDto~
    }
    class EmailSender {
        <<interface>>
        +send(EmailMessage message) Mono~EmailSendResult~
    }
    class MockEmailSender {
        <<Component>>
        +send(EmailMessage message) Mono~EmailSendResult~
    }
    class SmtpEmailSender {
        <<planned>>
        +send(EmailMessage message) Mono~EmailSendResult~
    }
    class EmailMasker {
        <<utility>>
        +mask(String email)$ String
    }
    class CurrentUserResolver {
        <<support>>
        +currentUser() Mono~CurrentUser~
        +currentUserId() Mono~String~
    }

    NotificationController --> NotificationService
    NotificationController --> CurrentUserResolver
    InternalNotificationController --> NotificationDispatchService

    NotificationService --> NotificationRepository
    NotificationDispatchService --> RecipientResolver
    NotificationDispatchService --> NotificationTemplateRegistry
    NotificationDispatchService --> NotificationRepository
    NotificationDispatchService --> EmailLogRepository
    NotificationDispatchService --> EmailSender
    NotificationDispatchService ..> EmailMasker
    NotificationDispatchService --> PushDispatcher
    RecipientResolver --> UserClient
    RecipientResolver --> VendorClient
    NotificationRetentionJob --> NotificationRepository
    NotificationRetentionJob --> EmailLogRepository
    NotificationRetentionJob --> PushDeviceRepository

    EmailSender <|.. MockEmailSender
    EmailSender <|.. SmtpEmailSender
    MockEmailSender ..> EmailMasker
```

> `NotificationRepository` and `EmailLogRepository` extend `R2dbcRepository<…, String>`. `markRead`, `markAllRead` and the purge methods are `@Modifying @Query` methods returning the affected row count (see §4).
>
> `MockEmailSender` only **logs** the (masked) email and reports `SENT_MOCK`. `NotificationDispatchService` writes the `email_logs` row from the `EmailSendResult`. This keeps database access out of `client/` (layer rule: clients translate I/O only) and means `SmtpEmailSender` gets the same audit log for free.
>
> `PushDispatcher` and `PushDeviceRepository` are shown in §1.1b.

### 1.1b Push channel

```mermaid
classDiagram
    direction TB

    class PushDeviceController {
        <<RestController>>
        +register(RegisterDeviceRequest request) Mono~ResponseEntity~PushDeviceResponse~~
        +list() Mono~List~PushDeviceResponse~~
        +remove(String deviceId) Mono~Void~
    }
    class PushDeviceService {
        <<Service>>
        +register(String userId, RegisterDeviceRequest request) Mono~DeviceRegistration~
        +list(String userId) Mono~List~PushDeviceResponse~~
        +remove(String userId, String deviceId) Mono~Void~
        -moved(PushDevice existing, String userId, RegisterDeviceRequest request, Instant now) Pending
        -trim(String userId) Mono~Integer~
    }
    class PushDispatcher {
        <<Service>>
        +push(List~Notification~ notifications) Mono~PushOutcome~
        -pushOne(Notification notification) Mono~PushOutcome~
        -send(Notification notification, List~String~ tokens) Mono~PushOutcome~
        -removeInvalid(String userId, PushSendResult result) Mono~Integer~
        +data(Notification notification)$ Map
    }
    class PushDeviceRepository {
        <<Repository>>
        +findById(String id) Mono~PushDevice~
        +save(PushDevice device) Mono~PushDevice~
        +findByUserId(String userId) Flux~PushDevice~
        +deleteOwned(String id, String userId) Mono~Boolean~
        +deleteByIds(List~String~ ids) Mono~Integer~
        +deleteSeenBefore(Instant cutoff, int limit) Mono~Integer~
    }
    class PushSender {
        <<interface>>
        +send(PushMessage message) Mono~PushSendResult~
    }
    class FcmPushSender {
        <<Component, sender=fcm>>
        +send(PushMessage message) Mono~PushSendResult~
        +toMulticast(PushMessage message)$ MulticastMessage
        +toResult(List~String~ tokens, List~SendResponse~ responses)$ PushSendResult
    }
    class MockPushSender {
        <<Component, sender=mock>>
        +send(PushMessage message) Mono~PushSendResult~
    }
    class FirebaseMessagingConfig {
        <<Configuration, sender=fcm>>
        +pushFirebaseApp(FirebaseProperties properties) FirebaseApp
        +firebaseMessaging(FirebaseApp pushFirebaseApp) FirebaseMessaging
    }
    class FirebaseMessaging {
        <<Firebase Admin SDK>>
        +sendEachForMulticastAsync(MulticastMessage message) ApiFuture~BatchResponse~
    }
    class PushProperties {
        <<ConfigurationProperties shopmcp.push>>
        String sender
        int maxDevicesPerUser
        int staleDeviceDays
        int concurrency
    }

    PushDeviceController --> PushDeviceService
    PushDeviceController --> CurrentUserResolver
    PushDeviceService --> PushDeviceRepository
    PushDeviceService --> PushProperties
    PushDispatcher --> PushDeviceRepository
    PushDispatcher --> PushSender
    PushDispatcher --> PushProperties
    PushSender <|.. FcmPushSender
    PushSender <|.. MockPushSender
    FcmPushSender --> FirebaseMessaging
    FirebaseMessagingConfig ..> FirebaseMessaging : creates
```

- Exactly one `PushSender` bean is active, chosen by `shopmcp.push.sender`. `MockPushSender` is also used when the property is missing (`matchIfMissing`). `FirebaseMessagingConfig` and `FcmPushSender` exist only with `sender=fcm`.
- `FirebaseMessagingConfig` builds a **named** `FirebaseApp` (`notification-push-<id>`) from `shopmcp.firebase.project-id` and the service-account key (`FirebaseCredentials.load`), and deletes it on shutdown. With `sender=fcm` the key file is read even when the Firestore emulator is used.
- `FcmPushSender` turns the SDK's `ApiFuture` into a `Mono` (cancelling the future when the `Mono` is cancelled). It marks a token as invalid when its `SendResponse` failed with `UNREGISTERED`, `INVALID_ARGUMENT` or `SENDER_ID_MISMATCH`.
- `MockPushSender` logs `Mock push sent` with the device count and title, and reports every token as sent.
- `PushDispatcher` catches every error per recipient, so a push problem never reaches `NotificationDispatchService`'s error handler.

### 1.1a Caller identity (`security/`)

The service validates no token and checks no internal token. The api-gateway validates the Firebase ID token, runs the session check and its rule table, strips client-sent `X-User-*` headers and sets them from the verified token; `GatewayUserFilter` only reads them.

```mermaid
classDiagram
    direction LR
    class GatewayUserFilter {
        <<WebFilter, at AUTHENTICATION in the security chain>>
        +filter(ServerWebExchange exchange, WebFilterChain chain) Mono~Void~
        +currentUser(HttpHeaders headers, Set permissions)$ Optional~CurrentUser~
        +authenticate(CurrentUser user)$ Authentication
    }
    class GatewayHeaders {
        <<constants>>
        USER_ID = X-User-Id
        USER_EMAIL = X-User-Email
        USER_NAME = X-User-Name
        USER_ROLES = X-User-Roles
        USER_PERMISSIONS = X-User-Permissions
    }
    class GatewayPermissions {
        +parse(String header)$ Set~String~
        +withPermissions(Context ctx, Set permissions)$ Context
        +current()$ Mono~Set~
    }
    class CurrentUser {
        <<record, AuthenticatedPrincipal>>
        String userId
        String email
        String name
        Set~String~ roles
        Set~String~ permissions
    }
    class PreAuthenticatedAuthenticationToken {
        <<Spring Security>>
    }
    class SecurityConfig {
        <<anyExchange permitAll>>
        +securityWebFilterChain(ServerHttpSecurity http, ShopSecurity shopSecurity) SecurityWebFilterChain
    }
    class ShopSecurity {
        +stateless(ServerHttpSecurity http) ServerHttpSecurity
    }
    SecurityConfig --> ShopSecurity
    ShopSecurity --> GatewayUserFilter
    GatewayUserFilter ..> GatewayHeaders
    GatewayUserFilter ..> GatewayPermissions
    GatewayUserFilter ..> PreAuthenticatedAuthenticationToken : X-User-Id present
    PreAuthenticatedAuthenticationToken --> CurrentUser
```

- `X-User-Id` present → `CurrentUser` (email and name URL-decoded, roles and permissions split on `,`) wrapped in a `PreAuthenticatedAuthenticationToken` with `ROLE_<role>` authorities. There is no separate `GatewayAuthentication` class in this service.
- No `X-User-Id` → anonymous; `CurrentUserResolver.currentUser()` → `401 UNAUTHORIZED` on every `/api/notifications/**` endpoint.
- `X-User-Permissions` is always copied into the Reactor context (`GatewayPermissions`), even without `X-User-Id`, so `CurrentUserResolver.permissions()` returns it for an anonymous call too. Notification-service makes no decision on permissions, so this changes nothing in practice.
- `InternalWebClientFactory` adds `X-Correlation-Id` and, only for a gateway user, `X-User-Id` to calls to user-service and vendor-service. The detached dispatch chain carries only the correlation id, so those calls send no `X-User-Id`. No internal token is sent.

### 1.2 Entities, DTOs, value types and exceptions

```mermaid
classDiagram
    direction LR

    class Notification {
        -String id
        -String userId
        -NotificationType type
        -String title
        -String message
        -String referenceType
        -String referenceId
        -boolean read
        -Instant readAt
        -Instant createdAt
        -boolean isNew
        +create(String userId, NotificationType type, String title, String message, String referenceType, String referenceId)$ Notification
        +isNew() boolean
    }
    class EmailLog {
        -String id
        -String userId
        -String toEmailMasked
        -String subject
        -String bodyPreview
        -EmailStatus status
        -String error
        -Instant createdAt
        -boolean isNew
        +of(String userId, String maskedTo, String subject, String preview, EmailStatus status, String error)$ EmailLog
    }
    class NotificationType {
        <<enumeration>>
        WELCOME
        ORDER_PLACED
        ORDER_CONFIRMED
        PAYMENT_FAILED
        ORDER_CANCELLED
        ORDER_SHIPPED
        ORDER_DELIVERED
        NEW_ORDER_FOR_VENDOR
        VENDOR_APPLICATION_RECEIVED
        VENDOR_APPROVED
        VENDOR_REJECTED
        VENDOR_SUSPENDED
        LOW_STOCK
        REVIEW_RECEIVED
        BACK_IN_STOCK
        RETURN_REQUESTED
        RETURN_COMPLETED
        RETURN_REJECTED
        SUPPORT_QUERY_RECEIVED
        SUPPORT_REPLY
        SUPPORT_CLOSED
        PAYOUT_PAID
    }
    class NotificationChannel {
        <<enumeration>>
        IN_APP
        EMAIL
    }
    class RecipientType {
        <<enumeration>>
        USER
        VENDOR
        ADMINS
    }
    class EmailStatus {
        <<enumeration>>
        SENT_MOCK
        FAILED
    }
    class PushDevice {
        <<record>>
        String id
        String userId
        String token
        PushPlatform platform
        Instant createdAt
        Instant lastSeenAt
        +create(String userId, String token, PushPlatform platform, Instant now)$ PushDevice
        +idFor(String token)$ String
        +seen(PushPlatform currentPlatform, Instant now) PushDevice
        +belongsTo(String candidateUserId) boolean
    }
    class PushPlatform {
        <<enumeration>>
        ANDROID
        IOS
        WEB
    }
    Notification --> NotificationType
    EmailLog --> EmailStatus
    PushDevice --> PushPlatform

    class SendNotificationRequest {
        <<record>>
        RecipientType recipientType
        String recipientId
        NotificationType type
        String title
        String message
        List~NotificationChannel~ channels
        String referenceType
        String referenceId
        +isRecipientIdValid() boolean
    }
    class NotificationResponse {
        <<record>>
        String id
        NotificationType type
        String title
        String message
        String referenceType
        String referenceId
        boolean read
        Instant readAt
        Instant createdAt
    }
    class UnreadCountResponse {
        <<record>>
        long count
    }
    class MarkAllReadResponse {
        <<record>>
        int updated
    }
    class NotificationAcceptedResponse {
        <<record>>
        int accepted
    }
    class RegisterDeviceRequest {
        <<record>>
        String token
        PushPlatform platform
    }
    class PushDeviceResponse {
        <<record>>
        String id
        PushPlatform platform
        Instant createdAt
        Instant lastSeenAt
    }
    class DeviceRegistration {
        <<record>>
        PushDeviceResponse device
        boolean created
    }
    class DispatchResult {
        <<record>>
        int recipients
        int stored
        int emailsSent
        int emailsFailed
        int pushSent
        int pushFailed
    }
    class PushOutcome {
        <<record>>
        int sent
        int failed
        +none()$ PushOutcome
        +plus(PushOutcome other) PushOutcome
    }
    class PushMessage {
        <<record>>
        List~String~ tokens
        String title
        String body
        Map data
    }
    class PushSendResult {
        <<record>>
        int sent
        int failed
        List~String~ invalidTokens
        +allSent(int count)$ PushSendResult
    }
    class PushDeviceMapper {
        <<utility>>
        +toResponse(PushDevice device)$ PushDeviceResponse
    }
    PushDeviceMapper ..> PushDevice
    PushDeviceMapper ..> PushDeviceResponse
    DeviceRegistration --> PushDeviceResponse
    class Recipient {
        <<record>>
        String userId
        String email
        String firstName
        String status
    }
    class NotificationContent {
        <<record>>
        String title
        String message
    }
    class EmailMessage {
        <<record>>
        String from
        String to
        String subject
        String body
    }
    class EmailSendResult {
        <<record>>
        EmailStatus status
        String error
    }
    class NotificationMapper {
        <<Component>>
        +toResponse(Notification n)$ NotificationResponse
    }
    NotificationMapper ..> Notification
    NotificationMapper ..> NotificationResponse
    SendNotificationRequest --> RecipientType
    SendNotificationRequest --> NotificationChannel
    EmailSendResult --> EmailStatus

    class ShopException {
        <<support>>
        -String code
        -HttpStatus status
    }
    class NotificationNotFoundException
    class PushDeviceNotFoundException
    ShopException <|-- NotificationNotFoundException
    ShopException <|-- PushDeviceNotFoundException
```

## 2. DTO catalog

All DTOs are Java **records**.

### 2.1 Request DTOs (`dto/request`)

**`SendNotificationRequest`** — body of `POST /internal/notifications`. Field names match the contract's `NotificationRequestDto` exactly.

| Field | Type | Validation | Notes |
|---|---|---|---|
| `recipientType` | `RecipientType` | `@NotNull` | `USER`, `VENDOR`, `ADMINS` |
| `recipientId` | `String` | `@Pattern(UUID)` + class‑level rule below | userId for `USER`, vendorId for `VENDOR`, must be `null` for `ADMINS` |
| `type` | `NotificationType` | `@NotNull` | Unknown value → 400 |
| `title` | `String` | `@Size(max = 150)` | Optional. Blank → `null` → template default |
| `message` | `String` | `@Size(max = 1000)` | Optional. Blank → `null` → template default |
| `channels` | `List<NotificationChannel>` | `@Size(max = 2)`, elements `@NotNull` | Optional. `null`/empty → `[IN_APP]`. Duplicates removed |
| `referenceType` | `String` | `@Size(max = 30) @Pattern(regexp = "^[A-Z_]+$")` | Optional, e.g. `ORDER` |
| `referenceId` | `String` | `@Size(max = 36)` | Optional |

```java
public record SendNotificationRequest(
        @NotNull RecipientType recipientType,
        @Pattern(regexp = UUID_REGEX) String recipientId,
        @NotNull NotificationType type,
        @Size(max = 150) String title,
        @Size(max = 1000) String message,
        @Size(max = 2) List<@NotNull NotificationChannel> channels,
        @Size(max = 30) @Pattern(regexp = "^[A-Z_]+$") String referenceType,
        @Size(max = 36) String referenceId) {

    public SendNotificationRequest {
        title = (title == null || title.isBlank()) ? null : title.trim();
        message = (message == null || message.isBlank()) ? null : message.trim();
        channels = (channels == null || channels.isEmpty())
                ? List.of(NotificationChannel.IN_APP)
                : channels.stream().filter(Objects::nonNull).distinct().toList();
    }

    @AssertTrue(message = "recipientId is required for USER and VENDOR and must be null for ADMINS")
    public boolean isRecipientIdValid() {
        return recipientType == null
            || (recipientType == RecipientType.ADMINS) == (recipientId == null);
    }
}
```

**`RegisterDeviceRequest`** — body of `POST /api/notifications/devices`.

| Field | Type | Validation | Notes |
|---|---|---|---|
| `token` | `String` | `@NotBlank`, `@Size(max = 4096)`, `@Pattern(ValidationPatterns.PUSH_TOKEN)` = `^[A-Za-z0-9._:\-]+$` | The FCM registration token from the app. Message on a bad pattern: `must be an FCM registration token` |
| `platform` | `PushPlatform` | `@NotNull` | `ANDROID`, `IOS`, `WEB`. An unknown value is read as `null` (`READ_UNKNOWN_ENUM_VALUES_AS_NULL`), so it fails `@NotNull` with `400 VALIDATION_FAILED` instead of a parse error |

```java
public record RegisterDeviceRequest(
        @NotBlank
        @Size(max = MAX_TOKEN_LENGTH)
        @Pattern(regexp = ValidationPatterns.PUSH_TOKEN, message = ValidationPatterns.PUSH_TOKEN_MESSAGE)
        String token,
        @NotNull
        @JsonFormat(with = JsonFormat.Feature.READ_UNKNOWN_ENUM_VALUES_AS_NULL)
        PushPlatform platform) {

    public static final int MAX_TOKEN_LENGTH = 4096;
}
```

The `deviceId` path variable of `DELETE /api/notifications/devices/{deviceId}` is checked with `@Pattern(ValidationPatterns.DEVICE_ID)` = `^[0-9a-f]{64}$` (message `must be a device id`).

### 2.2 Response DTOs (`dto/response`)

| Record | Fields | Used by |
|---|---|---|
| `NotificationResponse` | `id, type, title, message, referenceType, referenceId, read, readAt, createdAt` | List, mark read |
| `UnreadCountResponse` | `count` (long) | `GET /notifications/unread-count` |
| `MarkAllReadResponse` | `updated` (int) | `PATCH /notifications/read-all` |
| `NotificationAcceptedResponse` | `accepted` (int, always `1`) | `POST /internal/notifications` (202) |
| `PageResponse<T>` | the service's own `dto/response/PageResponse` | Inbox list |
| `PushDeviceResponse` | `id, platform, createdAt, lastSeenAt` (never the token) | Register device (`201`/`200`), list devices |

### 2.3 Client DTOs (`client/dto`) and internal value types

| Record | Fields | Source |
|---|---|---|
| `UserSummaryDto` | `id, email, firstName, lastName, phone, status, roles` | user-service `GET /internal/users/{userId}`, `GET /internal/users/admins` |
| `VendorSummaryDto` | `id, userId, storeName, status` | vendor-service `POST /internal/vendors/batch` |
| `VendorBatchRequestDto` | `vendorIds` | request to vendor-service |
| `Recipient` (service) | `userId, email, firstName, status` (email/firstName/status may be `null` until `withEmail`) | `RecipientResolver` |
| `NotificationContent` (service) | `title, message` | `NotificationTemplateRegistry.content` |
| `EmailMessage` (client/email) | `from, to, subject, body` | `NotificationTemplateRegistry.email` |
| `EmailSendResult` (client/email) | `status, error` | `EmailSender.send` |
| `PushMessage` (client/push) | `tokens, title, body, data` (copied to immutable collections) | `PushDispatcher`, one per recipient |
| `PushSendResult` (client/push) | `sent, failed, invalidTokens` | `PushSender.send`. `allSent(n)` for the mock |
| `PushOutcome` (service) | `sent, failed` | `PushDispatcher`, summed over recipients with `plus` |
| `DeviceRegistration` (service) | `device` (`PushDeviceResponse`), `created` | `PushDeviceService.register`. `created` decides `201` or `200` |
| `DispatchResult` (service) | `recipients, stored, emailsSent, emailsFailed, pushSent, pushFailed` | Result of one detached dispatch, written to the `Notification dispatched` debug log |

## 3. Exceptions

| Exception | Code | HTTP | Thrown when |
|---|---|---|---|
| `NotificationNotFoundException` | `NOTIFICATION_NOT_FOUND` | 404 | `PATCH /notifications/{id}/read` with an unknown id or one that belongs to another user |
| `PushDeviceNotFoundException` | `DEVICE_NOT_FOUND` | 404 | `DELETE /notifications/devices/{deviceId}` with an unknown id or one that belongs to another user. Title `Device not found` |
| Bean Validation (common) | `VALIDATION_FAILED` | 400 | Invalid query params, internal body, device body or `deviceId` path variable |
| `ShopException(UNAUTHORIZED)` from `CurrentUserResolver.currentUser()` | `UNAUTHORIZED` | 401 | Public endpoint called without `X-User-Id` (`/internal/**` has no token check) |
| `DownstreamUnavailableException` / `DownstreamTimeoutException` (common) | `DOWNSTREAM_UNAVAILABLE` / `DOWNSTREAM_TIMEOUT` | — | Raised by clients **inside the detached chain only**. Never reach an HTTP response. Logged and, for email, written to `email_logs.error` |

## 4. Repository notes

```java
public interface NotificationRepository extends R2dbcRepository<Notification, String> {
    Flux<Notification> findByUserIdOrderByCreatedAtDesc(String userId, Pageable pageable);
    Flux<Notification> findByUserIdAndReadFalseOrderByCreatedAtDesc(String userId, Pageable pageable);
    Mono<Long> countByUserId(String userId);
    Mono<Long> countByUserIdAndReadFalse(String userId);
    Mono<Notification> findByIdAndUserId(String id, String userId);

    @Modifying
    @Query("UPDATE notifications SET is_read = TRUE, read_at = :readAt WHERE id = :id AND user_id = :userId AND is_read = FALSE")
    Mono<Integer> markRead(String id, String userId, Instant readAt);

    @Modifying
    @Query("UPDATE notifications SET is_read = TRUE, read_at = :readAt WHERE user_id = :userId AND is_read = FALSE")
    Mono<Integer> markAllRead(String userId, Instant readAt);

    @Modifying
    @Query("DELETE FROM notifications WHERE is_read = TRUE AND created_at < :cutoff LIMIT :limit")
    Mono<Integer> deleteReadCreatedBefore(Instant cutoff, int limit);
}

public interface EmailLogRepository extends R2dbcRepository<EmailLog, String> {
    @Modifying
    @Query("DELETE FROM email_logs WHERE created_at < :cutoff LIMIT :limit")
    Mono<Integer> deleteCreatedBefore(Instant cutoff, int limit);
}
```

The entity property is `read` (column `is_read`, mapped with `@Column("is_read")`), so derived queries use `ReadFalse`.

**`PushDeviceRepository`** is a plain `@Repository` class over the Firestore collection `push_devices` (see [01 §7](01-entities-and-er-diagram.md#7-collection-push_devices-firestore)).

| Method | Firestore operation |
|---|---|
| `findById(id)` | Document read by id |
| `save(device)` | `set` of the whole document (create or overwrite); `updatedAt` = `lastSeenAt` |
| `findByUserId(userId)` | `whereEqualTo(userId).orderBy(lastSeenAt, DESC)`; needs the composite index `userId ASC, lastSeenAt DESC` |
| `deleteOwned(id, userId)` | Transaction: read the document, delete it only if it exists and `userId` matches. Returns `false` otherwise |
| `deleteByIds(ids)` | Batch delete (`FirestoreBatches.write`, up to 500 deletes per commit). Returns the number of ids |
| `deleteSeenBefore(cutoff, limit)` | `whereLessThan(lastSeenAt, cutoff).limit(limit)`, then a batch delete. Returns the number deleted |

## 5. Mapper and helper responsibilities

| Class | Responsibility |
|---|---|
| `NotificationMapper.toResponse` | Entity → `NotificationResponse`. `readAt` omitted while unread (null) |
| `NotificationTemplateRegistry.content` | Applies the caller's `title`/`message` or falls back to the per‑type default (an `EnumMap<NotificationType, NotificationContent>`, checked at startup to cover every enum value) |
| `NotificationTemplateRegistry.email` | Builds `EmailMessage`: subject `[ShopMCP] {title}`, body `Hi {firstName},\n\n{message}\n\nRegards,\nTeam ShopMCP` |
| `EmailMasker.mask` | `asha@example.com` → `as***@example.com`. Local part of 1–2 chars keeps 1 char. Invalid input → `***` |
| `PushDeviceMapper.toResponse` | `PushDevice` → `PushDeviceResponse`. Drops the token and `userId` |
| `PushDevice.idFor` | SHA‑256 of the token as lowercase hex (`Hashes.sha256Hex`) |
| `PushDispatcher.data` | Data map of a push: `notificationId`, `type`, and `referenceType` / `referenceId` only when not `null` |
| `FcmPushSender.toMulticast` | `MulticastMessage` with all tokens, a `Notification(title, body)` and the data map |
| `FcmPushSender.toResult` | Counts successful responses as `sent`, the rest as `failed`; collects the tokens whose error code means the token is no longer valid |
| `RecipientResolver` | `USER` → `[Recipient(recipientId)]`. `VENDOR` → `VendorClient.findByIds([id])` → `Recipient(userId)`, empty if omitted. `ADMINS` → `UserClient.findAdmins()` → recipients with email already set. `withEmail` fills email/firstName/status from `UserClient.findById` when missing |
