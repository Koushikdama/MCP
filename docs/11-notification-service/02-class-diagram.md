# 11.2 — Notification Service: Class Diagram

Layered structure: `controller → service → repository / client`. The email channel is an outbound integration and lives in `client/email/`. Every method is non‑blocking.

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
        <<shopmcp-common>>
        +current() Mono~CurrentUser~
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
    RecipientResolver --> UserClient
    RecipientResolver --> VendorClient
    NotificationRetentionJob --> NotificationRepository
    NotificationRetentionJob --> EmailLogRepository

    EmailSender <|.. MockEmailSender
    EmailSender <|.. SmtpEmailSender
    MockEmailSender ..> EmailMasker
```

> `NotificationRepository` and `EmailLogRepository` extend `R2dbcRepository<…, String>`. `markRead`, `markAllRead` and the purge methods are `@Modifying @Query` methods returning the affected row count (see §4).
>
> `MockEmailSender` only **logs** the (masked) email and reports `SENT_MOCK`. `NotificationDispatchService` writes the `email_logs` row from the `EmailSendResult`. This keeps database access out of `client/` (layer rule: clients translate I/O only) and means `SmtpEmailSender` gets the same audit log for free.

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
    Notification --> NotificationType
    EmailLog --> EmailStatus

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
        <<shopmcp-common>>
        -String code
        -HttpStatus status
    }
    class NotificationNotFoundException
    ShopException <|-- NotificationNotFoundException
```

## 2. DTO catalog

All DTOs are Java **records**.

### 2.1 Request DTOs (`dto/request`)

**`SendNotificationRequest`** — body of `POST /internal/v1/notifications`. Field names match the contract's `NotificationRequestDto` exactly.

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

### 2.2 Response DTOs (`dto/response`)

| Record | Fields | Used by |
|---|---|---|
| `NotificationResponse` | `id, type, title, message, referenceType, referenceId, read, readAt, createdAt` | List, mark read |
| `UnreadCountResponse` | `count` (long) | `GET /notifications/unread-count` |
| `MarkAllReadResponse` | `updated` (int) | `PATCH /notifications/read-all` |
| `NotificationAcceptedResponse` | `accepted` (int, always `1`) | `POST /internal/v1/notifications` (202) |
| `PageResponse<T>` | from `shopmcp-common` | Inbox list |

### 2.3 Client DTOs (`client/dto`) and internal value types

| Record | Fields | Source |
|---|---|---|
| `UserSummaryDto` | `id, email, firstName, lastName, phone, status, roles` | user-service `GET /internal/v1/users/{userId}`, `GET /internal/v1/users/admins` |
| `VendorSummaryDto` | `id, userId, storeName, status` | vendor-service `POST /internal/v1/vendors/batch` |
| `VendorBatchRequestDto` | `vendorIds` | request to vendor-service |
| `Recipient` (service) | `userId, email, firstName, status` (email/firstName/status may be `null` until `withEmail`) | `RecipientResolver` |
| `NotificationContent` (service) | `title, message` | `NotificationTemplateRegistry.content` |
| `EmailMessage` (client/email) | `from, to, subject, body` | `NotificationTemplateRegistry.email` |
| `EmailSendResult` (client/email) | `status, error` | `EmailSender.send` |

## 3. Exceptions

| Exception | Code | HTTP | Thrown when |
|---|---|---|---|
| `NotificationNotFoundException` | `NOTIFICATION_NOT_FOUND` | 404 | `PATCH /notifications/{id}/read` with an unknown id or one that belongs to another user |
| Bean Validation (common) | `VALIDATION_FAILED` | 400 | Invalid query params or internal body |
| `InvalidInternalTokenException` (common filter) | `INVALID_INTERNAL_TOKEN` | 401 | `/internal/**` without a valid token |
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

## 5. Mapper and helper responsibilities

| Class | Responsibility |
|---|---|
| `NotificationMapper.toResponse` | Entity → `NotificationResponse`. `readAt` omitted while unread (null) |
| `NotificationTemplateRegistry.content` | Applies the caller's `title`/`message` or falls back to the per‑type default (an `EnumMap<NotificationType, NotificationContent>`, checked at startup to cover every enum value) |
| `NotificationTemplateRegistry.email` | Builds `EmailMessage`: subject `[ShopMCP] {title}`, body `Hi {firstName},\n\n{message}\n\nRegards,\nTeam ShopMCP` |
| `EmailMasker.mask` | `asha@example.com` → `as***@example.com`. Local part of 1–2 chars keeps 1 char. Invalid input → `***` |
| `RecipientResolver` | `USER` → `[Recipient(recipientId)]`. `VENDOR` → `VendorClient.findByIds([id])` → `Recipient(userId)`, empty if omitted. `ADMINS` → `UserClient.findAdmins()` → recipients with email already set. `withEmail` fills email/firstName/status from `UserClient.findById` when missing |
