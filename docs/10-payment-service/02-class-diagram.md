# 10.2 — Payment Service: Class Diagram

Base package `com.shopmcp.payment`. Layered packages: `controller → service → repository / client`, plus `entity`, `dto`, `mapper`, `exception`, `security`, `config`. Every method that does I/O returns `Mono<…>` or `Flux<…>`.

## 1. Layered class diagram

### 1.1 Controllers → services → repositories / provider

```mermaid
classDiagram
    direction LR

    class PaymentController {
        <<RestController>>
        -PaymentQueryService queryService
        -CurrentUserResolver currentUserResolver
        +list(PaymentSearchRequest request) Mono~PageResponse~PaymentResponse~~
        +getById(String paymentId) Mono~PaymentResponse~
        -listOwn(String userId, PaymentSearchRequest request) Mono~PageResponse~PaymentResponse~~
    }
    note for PaymentController "gateway rule payments-read. payments:read in X-User-Permissions selects the ledger view, otherwise own view"
    class InternalPaymentController {
        <<RestController>>
        -PaymentService paymentService
        -RefundService refundService
        +charge(ChargePaymentRequest request) Mono~ResponseEntity~PaymentDto~~
        +refund(String paymentId, RefundPaymentRequest request) Mono~PaymentDto~
    }

    class PaymentService {
        <<Service>>
        +charge(ChargePaymentRequest request) Mono~ChargeOutcome~
        -replay(Payment existing, ChargePaymentRequest request) ChargeOutcome
        -chargeAndInsert(ChargePaymentRequest request) Mono~ChargeOutcome~
        -sameFingerprint(Payment existing, ChargePaymentRequest request) boolean
    }
    class RefundService {
        <<Service>>
        +refund(String paymentId, RefundPaymentRequest request) Mono~PaymentDto~
        -replayRefund(Refund existing, String paymentId) Mono~PaymentDto~
        -assertRefundable(Payment payment, BigDecimal amount) void
        -persist(Payment payment, RefundPaymentRequest request, RefundResult result) Mono~Payment~
    }
    class PaymentQueryService {
        <<Service>>
        +findOwnByOrder(String userId, String orderId, PageQuery page) Mono~PageResponse~PaymentResponse~~
        +findOwnById(String userId, String paymentId) Mono~PaymentResponse~
        +findById(String paymentId) Mono~PaymentResponse~
        +search(PaymentSearchRequest request) Mono~PageResponse~PaymentResponse~~
        -refundsByPayment(List~String~ paymentIds) Mono~Map~
    }
    class PaymentDetailsValidator {
        <<Component>>
        +validate(ChargePaymentRequest request) void
    }
    class UpiMasker {
        <<Component>>
        +mask(String upiId) String
    }
    class PaymentMetrics {
        <<Component>>
        +paymentSucceeded() void
        +paymentFailed(PaymentFailureCode code) void
        +refundCompleted() void
    }
    class ChargeOutcome {
        <<record>>
        +PaymentDto payment
        +boolean created
    }

    class PaymentRepository {
        <<interface>>
        +findByIdempotencyKey(String key) Mono~Payment~
        +findByIdAndUserId(String id, String userId) Mono~Payment~
        +findByOrderIdAndUserIdOrderByCreatedAtDesc(String orderId, String userId) Flux~Payment~
        +save(Payment payment) Mono~Payment~
        +findById(String id) Mono~Payment~
    }
    class RefundRepository {
        <<interface>>
        +findByIdempotencyKey(String key) Mono~Refund~
        +findByPaymentIdOrderByCreatedAtAsc(String paymentId) Flux~Refund~
        +findByPaymentIdIn(Collection~String~ paymentIds) Flux~Refund~
        +save(Refund refund) Mono~Refund~
    }
    class PaymentQueryRepository {
        <<Repository>>
        -R2dbcEntityTemplate template
        +search(PaymentSearchCriteria criteria, Pageable pageable) Flux~Payment~
        +count(PaymentSearchCriteria criteria) Mono~Long~
    }
    class DbErrors {
        <<utility>>
        +isDuplicateKey(Throwable error)$ boolean
    }

    class PaymentProvider {
        <<interface>>
        +charge(ChargeCommand command) Mono~ChargeResult~
        +refund(RefundCommand command) Mono~RefundResult~
    }
    class MockPaymentProvider {
        <<Component>>
        -PaymentProperties properties
        -ProviderReferenceGenerator references
        +charge(ChargeCommand command) Mono~ChargeResult~
        +refund(RefundCommand command) Mono~RefundResult~
        -decide(ChargeCommand command) ChargeResult
    }
    class ProviderReferenceGenerator {
        <<Component>>
        +chargeReference() String
        +refundReference() String
    }
    class PaymentMapper {
        <<Component>>
        +toDto(Payment payment) PaymentDto
        +toResponse(Payment payment, List~Refund~ refunds) PaymentResponse
        +toOwnResponse(Payment payment, List~Refund~ refunds) PaymentResponse
        +toRefundResponse(Refund refund) RefundResponse
        +toChargeCommand(ChargePaymentRequest request) ChargeCommand
        +toNewPayment(ChargePaymentRequest request, ChargeResult result, String upiIdMasked) Payment
        +toRefundCommand(Payment payment, RefundPaymentRequest request) RefundCommand
    }

    PaymentController --> PaymentQueryService
    InternalPaymentController --> PaymentService
    InternalPaymentController --> RefundService

    PaymentService --> PaymentDetailsValidator
    PaymentService --> UpiMasker
    PaymentService --> PaymentRepository
    PaymentService --> PaymentProvider
    PaymentService --> PaymentMapper
    PaymentService --> PaymentMetrics
    PaymentService ..> ChargeOutcome : returns
    PaymentService ..> DbErrors : uses

    RefundService --> PaymentRepository
    RefundService --> RefundRepository
    RefundService --> PaymentProvider
    RefundService --> PaymentMapper
    RefundService --> PaymentMetrics
    RefundService ..> DbErrors : uses

    PaymentQueryService --> PaymentRepository
    PaymentQueryService --> RefundRepository
    PaymentQueryService --> PaymentQueryRepository
    PaymentQueryService --> PaymentMapper

    PaymentProvider <|.. MockPaymentProvider
    MockPaymentProvider --> ProviderReferenceGenerator
```

> **Access and scoping:** both `PaymentController` endpoints sit behind gateway rule `payments-read` (`payments:read` or `payments:read:own`, see [07-roles-and-permissions.md §3](../01-cross-cutting/07-roles-and-permissions.md#3-permission-catalog-master-list)). `SecurityConfig` is `anyExchange().permitAll()` with no method security; the service has no role or permission guards. `CurrentUserResolver.currentUser()` returns the caller that `GatewayUserFilter` built from the gateway's `X-User-*` headers, including the permissions in `X-User-Permissions` (see §1.1a). `CurrentUser.hasPermission(Permission.PAYMENTS_READ)` picks the ledger view (`search`, `findById`); otherwise the own view (`findOwnByOrder`, `findOwnById`) filters by `userId`.
>
> `PaymentRepository` and `RefundRepository` extend `R2dbcRepository` for their entity with a `String` id. `save` and `findById` come from that interface. `PaymentQueryRepository` is a plain `@Repository` class for the ledger filters, so the dynamic SQL still lives in `repository/`.
>
> `PaymentProvider` is the one interface in the service (the layering rule allows an interface when there are two or more implementations, and Razorpay/Stripe are planned). Controllers and services never see `MockPaymentProvider` directly.

### 1.1a Caller identity (`security/`)

Payment-service validates no token and checks no internal token. The api-gateway validates the Firebase ID token, runs the session check and its rule table, strips client-sent `X-User-*` headers and sets them from the verified token.

```mermaid
classDiagram
    direction LR
    class GatewayUserFilter {
        <<WebFilter, at AUTHENTICATION in the security chain>>
        +filter(ServerWebExchange exchange, WebFilterChain chain) Mono~Void~
        +currentUser(HttpHeaders headers)$ Optional~CurrentUser~
    }
    class GatewayHeaders {
        <<constants>>
        USER_ID = X-User-Id
        USER_EMAIL = X-User-Email
        USER_NAME = X-User-Name
        USER_ROLES = X-User-Roles
        USER_PERMISSIONS = X-User-Permissions
    }
    class GatewayAuthentication {
        <<AbstractAuthenticationToken>>
        +getPrincipal() CurrentUser
        +getName() String
    }
    class CurrentUser {
        <<record>>
        String userId
        String email
        String name
        Set~String~ roles
        Set~String~ permissions
        +hasPermission(Permission p) boolean
    }
    class CurrentUserResolver {
        +currentUser() Mono~CurrentUser~
        +optionalCurrentUser() Mono~CurrentUser~
        +permissions() Mono~Set~
    }
    class SecurityConfig {
        <<anyExchange permitAll>>
        +securityWebFilterChain(ServerHttpSecurity http, ShopSecurity shopSecurity) SecurityWebFilterChain
    }
    class ShopSecurity {
        +statelessGatewayTrust(ServerHttpSecurity http) ServerHttpSecurity
    }
    SecurityConfig --> ShopSecurity
    ShopSecurity --> GatewayUserFilter
    GatewayUserFilter ..> GatewayHeaders
    GatewayUserFilter ..> GatewayAuthentication : X-User-Id present
    GatewayAuthentication --> CurrentUser
    CurrentUserResolver ..> GatewayAuthentication
```

- `X-User-Id` present → `CurrentUser` (email and name URL-decoded, roles and permissions split on `,`); `GatewayAuthentication` grants `ROLE_<role>` authorities.
- No `X-User-Id` → anonymous: `currentUser()` → `401 UNAUTHORIZED` on both public endpoints. Permissions live only on `CurrentUser`, so `X-User-Permissions` without `X-User-Id` is ignored (`permissions()` is empty).
- `/internal/**` uses no `CurrentUser`; `X-User-Id` there is informational only.

### 1.2 Entities, provider DTOs and exceptions

```mermaid
classDiagram
    direction TB

    class BaseEntity {
        <<abstract>>
        -String id
        -Instant createdAt
        -Instant updatedAt
        -boolean isNew
        #markNew() void
        +getId() String
        +isNew() boolean
    }
    class Payment {
        -String orderId
        -String userId
        -BigDecimal amount
        -String currency
        -PaymentMethod method
        -PaymentStatus status
        -PaymentFailureCode failureCode
        -String failureReason
        -String providerReference
        -CardBrand cardBrand
        -String cardLast4
        -String upiIdMasked
        -String idempotencyKey
        -BigDecimal refundedAmount
        -Instant refundedAt
        -Long version
        +newCharge(String orderId, String userId, BigDecimal amount, PaymentMethod method, String idempotencyKey)$ Payment
        +refundableAmount() BigDecimal
        +markRefunded(BigDecimal amount, Instant at) void
    }
    class Refund {
        -String id
        -String paymentId
        -BigDecimal amount
        -String reason
        -String idempotencyKey
        -String providerReference
        -Instant createdAt
        -boolean isNew
        +newRefund(String paymentId, BigDecimal amount, String reason, String idempotencyKey, String providerReference)$ Refund
        +isNew() boolean
    }
    class Persistable {
        <<interface>>
        +getId() String
        +isNew() boolean
    }
    class PaymentMethod {
        <<enumeration>>
        CARD
        UPI
    }
    class PaymentStatus {
        <<enumeration>>
        SUCCEEDED
        FAILED
        REFUNDED
        +canRefund() boolean
    }
    class CardBrand {
        <<enumeration>>
        VISA
        MASTERCARD
        RUPAY
        UNKNOWN
    }
    class PaymentFailureCode {
        <<enumeration>>
        CARD_DECLINED
        INSUFFICIENT_FUNDS
        UPI_DECLINED
    }

    class ChargeCommand {
        <<record>>
        +String idempotencyKey
        +BigDecimal amount
        +String currency
        +PaymentMethod method
        +String cardToken
        +String upiId
    }
    class ChargeResult {
        <<record>>
        +boolean approved
        +String providerReference
        +CardBrand cardBrand
        +String cardLast4
        +PaymentFailureCode failureCode
        +String failureReason
        +approved(String ref, CardBrand brand, String last4)$ ChargeResult
        +declined(String ref, PaymentFailureCode code, String reason)$ ChargeResult
    }
    class RefundCommand {
        <<record>>
        +String idempotencyKey
        +String paymentProviderReference
        +BigDecimal amount
        +String reason
    }
    class RefundResult {
        <<record>>
        +String providerReference
    }

    class ShopException {
        <<abstract>>
        +String code
        +HttpStatus status
    }
    class PaymentNotFoundException
    class RefundNotAllowedException {
        +notSucceeded(Payment payment)$ RefundNotAllowedException
        +amountMismatch(Payment payment, BigDecimal requested)$ RefundNotAllowedException
        +alreadyRefunded(Payment payment)$ RefundNotAllowedException
    }
    class InvalidPaymentDetailsException
    class IdempotencyKeyReusedException

    Persistable <|.. BaseEntity
    Persistable <|.. Refund
    BaseEntity <|-- Payment
    Payment "1" --> "0..*" Refund : paymentId
    Payment --> PaymentMethod
    Payment --> PaymentStatus
    Payment --> CardBrand
    Payment --> PaymentFailureCode
    ChargeCommand --> PaymentMethod
    ChargeResult --> CardBrand
    ChargeResult --> PaymentFailureCode

    ShopException <|-- PaymentNotFoundException
    ShopException <|-- RefundNotAllowedException
    ShopException <|-- InvalidPaymentDetailsException
    ShopException <|-- IdempotencyKeyReusedException
```

> `Refund` implements `Persistable<String>` itself instead of extending `BaseEntity`, because `BaseEntity` carries `updatedAt` and the `refunds` table is append‑only with no `updated_at` column ([01 §3](01-entities-and-er-diagram.md#3-table-refunds)).
>
> The provider records reuse the service's own enums (`PaymentMethod`, `CardBrand`, `PaymentFailureCode`). A real provider client translates its wire format (e.g. Razorpay `"card.network": "Visa"`) into these inside `client/`.

## 2. DTO catalog

All DTOs are Java **records**. UUID fields use `@Pattern(regexp = ValidationPatterns.UUID)` where `UUID = "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"`. `null` fields are omitted from JSON (`non_null`).

### 2.1 Request DTOs

**`ChargePaymentRequest`** (`POST /internal/payments`, exact §5.6 field names)

| Field | Type | Annotations | Notes |
|---|---|---|---|
| `orderId` | `String` | `@NotBlank @Pattern(UUID)` | |
| `userId` | `String` | `@NotBlank @Pattern(UUID)` | Comes from order-service (the order's owner), never from a public client |
| `amount` | `BigDecimal` | `@NotNull @Positive @Digits(integer = 10, fraction = 2)` | `0`, `-1`, `12.345` → `VALIDATION_FAILED` |
| `currency` | `String` | `@NotNull @Pattern(regexp = "INR")` | |
| `method` | `PaymentMethod` | `@NotNull` | An unknown value (`"NETBANKING"`) fails JSON parsing → `400 MALFORMED_REQUEST` |
| `cardToken` | `String` | none | Checked by `PaymentDetailsValidator` (`^tok_[A-Za-z0-9_]{1,60}$`) when `method = CARD` |
| `upiId` | `String` | none | Checked by `PaymentDetailsValidator` (`^[a-zA-Z0-9.\-_]{2,256}@[a-zA-Z]{2,64}$`) when `method = UPI` |
| `idempotencyKey` | `String` | `@NotBlank @Size(max = 100)` | order-service sends 77 chars |

> **Why `cardToken` and `upiId` have no Bean Validation annotations:** a Bean Validation failure echoes the value in `errors[].rejectedValue` of the 400 body and often in logs. Checking them in `PaymentDetailsValidator` gives a dedicated `INVALID_PAYMENT_DETAILS` code and a `detail` that never contains the value. The record also **overrides `toString()`** to print `cardToken=***` and `upiId=<masked>`, so an accidental `log.debug("{}", request)` cannot leak them. `ChargeCommand` does the same.

**`RefundPaymentRequest`** (`POST /internal/payments/{paymentId}/refunds`)

| Field | Type | Annotations | Notes |
|---|---|---|---|
| `amount` | `BigDecimal` | `@NotNull @Positive @Digits(integer = 10, fraction = 2)` | v1: must equal the refundable amount (checked in `RefundService`) |
| `reason` | `String` | `@NotBlank @Size(max = 255)` | Stored in `refunds.reason` |
| `idempotencyKey` | `String` | `@NotBlank @Size(max = 100)` | order-service sends `refund:{orderId}` |

**`PaymentSearchRequest`** (query parameters of `GET /api/payments`, bound with `@Valid @ModelAttribute`; validated in both views. The own view requires `orderId`, applies `page`/`size` and ignores the other filters and `sort`)

| Field | Type | Annotations | Default |
|---|---|---|---|
| `status` | `PaymentStatus` | — (unknown value → binding error → `VALIDATION_FAILED`) | — |
| `orderId` | `String` | `@Pattern(UUID)` | — |
| `userId` | `String` | `@Pattern(UUID)` | — |
| `from` | `Instant` | ISO‑8601 instant, inclusive on `created_at` | — |
| `to` | `Instant` | ISO‑8601 instant, exclusive on `created_at` | — |
| `page` | `Integer` | `@Min(0)` | `0` |
| `size` | `Integer` | `@Min(1) @Max(100)` | `20` |
| `sort` | `String` | `@Pattern(regexp = "^(createdAt|amount)(,(asc|desc))?$")` | `createdAt,desc` |

Plus `@AssertTrue(message = "from must be before to") boolean isRangeValid()` (true when either bound is missing). Defaults are applied in the record's compact constructor. `PaymentQueryService` turns `page`/`size` into a `PageQuery` and `sort` into a `SortQuery` (`createdAt` or `amount`).

### 2.2 Response DTOs

**`PaymentDto`** (internal response, exact §5.6 shape: these 11 fields and no others)

| Field | Type | Example |
|---|---|---|
| `id` | `String` | `4a3b2c1d-9e8f-4a7b-8c6d-5e4f3a2b1c0d` |
| `orderId` | `String` | `7c9e6679-7425-40de-944b-e07fc1f90ae7` |
| `userId` | `String` | `3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22` |
| `amount` | `BigDecimal` | `2647.00` |
| `currency` | `String` | `INR` |
| `method` | `PaymentMethod` | `CARD` |
| `status` | `PaymentStatus` | `SUCCEEDED` |
| `failureCode` | `PaymentFailureCode` | omitted unless `FAILED` |
| `failureReason` | `String` | omitted unless `FAILED` |
| `providerReference` | `String` | `MOCK-8F3K2L` |
| `createdAt` | `Instant` | `2026-10-14T10:16:02Z` |

> order-service's `client/dto/PaymentDto` must match these names. Refund details are not in `PaymentDto`: order-service only needs `status: REFUNDED`.

**`PaymentResponse`** (one record for both views of `/api/payments`)

| Field | Type | Notes |
|---|---|---|
| `id`, `orderId` | `String` | |
| `userId` | `String` | Only with `payments:read`; null (omitted) in the own view |
| `amount` | `BigDecimal` | |
| `currency` | `String` | |
| `method` | `PaymentMethod` | |
| `status` | `PaymentStatus` | |
| `failureCode`, `failureReason` | `PaymentFailureCode`, `String` | Only for `FAILED` |
| `providerReference` | `String` | Useful for support queries |
| `cardBrand`, `cardLast4` | `CardBrand`, `String` | `CARD` only. Display as "VISA •••• 4242" |
| `upiIdMasked` | `String` | `UPI` only, e.g. `as****@okicici` |
| `refundedAmount` | `BigDecimal` | Always present, `0.00` if never refunded |
| `refundedAt` | `Instant` | Only when `REFUNDED` |
| `refunds` | `List<RefundResponse>` | Oldest first. Empty list if none |
| `createdAt`, `updatedAt` | `Instant` | |

**`RefundResponse`**

| Field | Type |
|---|---|
| `id` | `String` |
| `amount` | `BigDecimal` |
| `reason` | `String` |
| `providerReference` | `String` |
| `createdAt` | `Instant` |

> No response DTO has `cardToken`, `upiId` or `idempotencyKey`. They have no field to leak into.

## 3. Exceptions

| Exception (package `exception`) | Code | HTTP | Thrown by | When |
|---|---|---|---|---|
| `PaymentNotFoundException` | `PAYMENT_NOT_FOUND` | 404 | `PaymentQueryService`, `RefundService` | Unknown id, or (public API) not owned by the caller |
| `RefundNotAllowedException` | `REFUND_NOT_ALLOWED` | 409 | `RefundService` | Status ≠ `SUCCEEDED`, amount ≠ refundable amount, or lost a concurrent refund race (`OptimisticLockingFailureException`) |
| `InvalidPaymentDetailsException` | `INVALID_PAYMENT_DETAILS` | 400 | `PaymentDetailsValidator` | `CARD` without a valid `cardToken`, `UPI` without a valid `upiId` |
| `IdempotencyKeyReusedException` | `IDEMPOTENCY_KEY_REUSED` (common) | 422 | `PaymentService`, `RefundService` | Charge key reused with another fingerprint, or refund key reused for another payment |

All extend `ShopException(code, HttpStatus, detail)` in the service's `exception` package. `GlobalExceptionHandler` turns them into RFC 9457 Problem Details. Errors produced by common code:

| Source | Code | HTTP |
|---|---|---|
| `WebExchangeBindException`, `HandlerMethodValidationException` | `VALIDATION_FAILED` | 400 |
| Unreadable JSON, unknown enum value in the body | `MALFORMED_REQUEST` | 400 |
| `CurrentUserResolver.currentUser()` on a public endpoint without `X-User-Id` | `UNAUTHORIZED` | 401 |
| Anything else (including a violated DB `CHECK`) | `INTERNAL_ERROR` | 500 |

Example `detail` texts (never include tokens, UPI ids or keys):

| Code | `detail` |
|---|---|
| `PAYMENT_NOT_FOUND` | `Payment 4a3b2c1d-9e8f-4a7b-8c6d-5e4f3a2b1c0d was not found.` |
| `REFUND_NOT_ALLOWED` | `Payment 4a3b2c1d-… is FAILED. Only SUCCEEDED payments can be refunded.` / `Refund amount 1000.00 must equal the refundable amount 2647.00 (full refunds only).` / `Payment 4a3b2c1d-… has already been refunded.` |
| `INVALID_PAYMENT_DETAILS` | `A valid cardToken is required for CARD payments.` / `A valid upiId is required for UPI payments.` |
| `IDEMPOTENCY_KEY_REUSED` | `This idempotency key was already used for a different payment request.` |

## 4. Mapper responsibilities (`PaymentMapper`)

| Method | From → To | Rules |
|---|---|---|
| `toDto` | `Payment` → `PaymentDto` | Exactly the 11 §5.6 fields. No card/UPI details, no key |
| `toResponse` | `Payment` + `List<Refund>` → `PaymentResponse` | `payments:read` view: includes `userId`. Refunds sorted by `createdAt` ascending. `refundedAmount` always set |
| `toOwnResponse` | `Payment` + `List<Refund>` → `PaymentResponse` | Own view: same as `toResponse` with `userId` null |
| `toRefundResponse` | `Refund` → `RefundResponse` | Never includes `idempotencyKey` |
| `toChargeCommand` | `ChargePaymentRequest` → `ChargeCommand` | Passes `idempotencyKey` through so a real provider can deduplicate. Sends only the field that matches `method` (`cardToken` **or** `upiId`) |
| `toNewPayment` | request + `ChargeResult` + masked UPI → `Payment` | `Payment.newCharge(…)`, then status `SUCCEEDED`/`FAILED`, provider reference, brand/last4 (CARD), `upiIdMasked` (UPI), failure code/reason. **Never** copies `cardToken` or the raw `upiId` |
| `toRefundCommand` | `Payment` + `RefundPaymentRequest` → `RefundCommand` | Uses the payment's `providerReference` and the refund key |

The mapper is a stateless `@Component` with no I/O. Assembling refunds onto payments (one `findByPaymentIdIn` query per page) is done in `PaymentQueryService`, not in the mapper.

## 5. Implementation sketches

### 5.1 `PaymentService.charge`

```java
public Mono<ChargeOutcome> charge(ChargePaymentRequest req) {
    return Mono.fromRunnable(() -> detailsValidator.validate(req))          // 400 INVALID_PAYMENT_DETAILS
        .then(paymentRepository.findByIdempotencyKey(req.idempotencyKey()))
        .map(existing -> replay(existing, req))                             // 200 or 422
        .switchIfEmpty(Mono.defer(() -> detached(chargeAndInsert(req))));   // 201
}

private ChargeOutcome replay(Payment existing, ChargePaymentRequest req) {
    if (!sameFingerprint(existing, req)) {
        throw new IdempotencyKeyReusedException();
    }
    return new ChargeOutcome(mapper.toDto(existing), false);
}

private boolean sameFingerprint(Payment p, ChargePaymentRequest r) {
    return p.getOrderId().equals(r.orderId())
        && p.getUserId().equals(r.userId())
        && p.getAmount().compareTo(r.amount()) == 0                        // 2647.0 == 2647.00
        && p.getMethod() == r.method();
}

private Mono<ChargeOutcome> chargeAndInsert(ChargePaymentRequest req) {
    return provider.charge(mapper.toChargeCommand(req))                     // outside any transaction
        .map(result -> mapper.toNewPayment(req, result, upiMasker.mask(req.upiId())))
        .flatMap(paymentRepository::save)                                   // single INSERT
        .doOnNext(this::logAndCount)                                        // INFO or WARN + metrics
        .map(saved -> new ChargeOutcome(mapper.toDto(saved), true))
        .onErrorResume(DbErrors::isDuplicateKey, e ->                       // lost a same-key race
            paymentRepository.findByIdempotencyKey(req.idempotencyKey())
                .map(existing -> replay(existing, req)));
}

/** Keeps the provider call + insert running if order-service cancels (5 s timeout). */
private <T> Mono<T> detached(Mono<T> work) {
    return Mono.deferContextual(ctx ->
        Mono.fromFuture(work.contextWrite(ctx).toFuture(), true));          // suppressCancel = true
}
```

> **Why `detached`:** when order-service's WebClient times out at 5 s it closes the connection, and Reactor Netty cancels the server‑side chain. Without `detached`, a `tok_slow` charge would be cancelled at 5 s and never inserted, while a real provider might already have taken the money. `toFuture()` subscribes on its own, and `suppressCancel = true` stops the caller's cancellation from reaching it. `contextWrite(ctx)` keeps the correlation id in the logs. `RefundService` wraps its provider call + transaction the same way.

### 5.2 `RefundService.refund`

```java
public Mono<PaymentDto> refund(String paymentId, RefundPaymentRequest req) {
    return refundRepository.findByIdempotencyKey(req.idempotencyKey())
        .flatMap(existing -> replayRefund(existing, paymentId))             // 200 or 422
        .switchIfEmpty(Mono.defer(() -> detached(newRefund(paymentId, req))));
}

private Mono<PaymentDto> newRefund(String paymentId, RefundPaymentRequest req) {
    return paymentRepository.findById(paymentId)
        .switchIfEmpty(Mono.error(() -> new PaymentNotFoundException(paymentId)))
        .doOnNext(p -> assertRefundable(p, req.amount()))                   // 409 REFUND_NOT_ALLOWED
        .flatMap(p -> provider.refund(mapper.toRefundCommand(p, req))      // outside the transaction
            .flatMap(result -> persist(p, req, result)))
        .doOnNext(p -> metrics.refundCompleted())
        .map(mapper::toDto)
        .onErrorResume(DbErrors::isDuplicateKey, e ->                       // same key, concurrent
            refundRepository.findByIdempotencyKey(req.idempotencyKey())
                .flatMap(existing -> replayRefund(existing, paymentId)))
        .onErrorResume(OptimisticLockingFailureException.class, e ->        // different key won
            paymentRepository.findById(paymentId)
                .flatMap(p -> Mono.error(RefundNotAllowedException.alreadyRefunded(p))));
}

private Mono<Payment> persist(Payment p, RefundPaymentRequest req, RefundResult result) {
    Refund refund = Refund.newRefund(p.getId(), req.amount(), req.reason(),
                                     req.idempotencyKey(), result.providerReference());
    p.markRefunded(req.amount(), clock.instant());
    return refundRepository.save(refund)                                    // INSERT refunds (unique key)
        .then(paymentRepository.save(p))                                    // UPDATE … WHERE version = ?
        .as(transactionalOperator::transactional);                          // one transaction
}
```

> `TransactionalOperator` is used instead of `@Transactional` because `persist` is a private method called from inside the same bean, where a proxy‑based `@Transactional` would silently not apply. The refund row is inserted **before** the payment update, so a same‑key race fails on the unique index (→ replay) and a different‑key race fails on `@Version` (→ 409).

### 5.3 `MockPaymentProvider`

```java
@Component
@ConditionalOnProperty(prefix = "shopmcp.payment", name = "provider",
                       havingValue = "mock", matchIfMissing = true)
public class MockPaymentProvider implements PaymentProvider {

    public Mono<ChargeResult> charge(ChargeCommand cmd) {
        Duration delay = "tok_slow".equals(cmd.cardToken())
            ? properties.mock().slowLatency() : properties.mock().latency();
        return Mono.delay(delay).map(tick -> decide(cmd));                  // non-blocking timer
    }

    private ChargeResult decide(ChargeCommand cmd) {
        String ref = references.chargeReference();                          // MOCK-XXXXXX
        if (cmd.method() == PaymentMethod.UPI) {
            return "fail@upi".equals(cmd.upiId())
                ? ChargeResult.declined(ref, UPI_DECLINED, "The UPI payment was declined by the payer's bank.")
                : ChargeResult.approved(ref, null, null);
        }
        return switch (cmd.cardToken()) {
            case "tok_visa", "tok_slow" -> ChargeResult.approved(ref, CardBrand.VISA, "4242");
            case "tok_mastercard"       -> ChargeResult.approved(ref, CardBrand.MASTERCARD, "4444");
            case "tok_fail"             -> ChargeResult.declined(ref, CARD_DECLINED, "The card was declined by the issuing bank.");
            case "tok_insufficient"     -> ChargeResult.declined(ref, INSUFFICIENT_FUNDS, "The card has insufficient funds.");
            default                     -> ChargeResult.approved(ref, CardBrand.UNKNOWN, "0000");
        };
    }

    public Mono<RefundResult> refund(RefundCommand cmd) {
        return Mono.delay(properties.mock().latency())
            .map(tick -> new RefundResult(references.refundReference()));   // MOCKRF-XXXXXX, never fails
    }
}
```

At startup the mock logs one WARN: `Mock payment provider active. No real money moves.` A future `RazorpayPaymentProvider` uses `@ConditionalOnProperty(havingValue = "razorpay")`, sends `idempotencyKey` as the provider's idempotency header, and maps provider errors (not declines) to `503 DOWNSTREAM_UNAVAILABLE` / `504 DOWNSTREAM_TIMEOUT` without inserting a row.

### 5.4 `PaymentQueryRepository` (ledger filters, `payments:read` view)

```java
public Flux<Payment> search(PaymentSearchCriteria c, Pageable pageable) {
    return template.select(Payment.class).matching(Query.query(where(c)).with(pageable)).all();
}

public Mono<Long> count(PaymentSearchCriteria c) {
    return template.count(Query.query(where(c)), Payment.class);
}

private Criteria where(PaymentSearchCriteria c) {
    Criteria criteria = Criteria.empty();
    if (c.status() != null)  criteria = criteria.and("status").is(c.status().name());
    if (c.orderId() != null) criteria = criteria.and("orderId").is(c.orderId());
    if (c.userId() != null)  criteria = criteria.and("userId").is(c.userId());
    if (c.from() != null)    criteria = criteria.and("createdAt").greaterThanOrEquals(c.from());
    if (c.to() != null)      criteria = criteria.and("createdAt").lessThan(c.to());
    return criteria;                                                        // values are bound, never concatenated
}
```

`PaymentQueryService.search` zips the two: `Mono.zip(search(c, p).collectList(), count(c))`, loads refunds for the page with one `findByPaymentIdIn(ids)` query, and builds `PageResponse<PaymentResponse>` with `toResponse`. The own view (`findOwnByOrder`) does not use this repository: it loads the caller's attempts for one order with `findByOrderIdAndUserIdOrderByCreatedAtDesc`, cuts the requested `page`/`size` slice in memory and maps with `toOwnResponse`.
