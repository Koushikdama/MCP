# 09 — Order Service: Class Diagram

The diagrams are split by layer so each stays readable. Arrows point from caller to callee. All I/O methods are non-blocking and return `Mono` / `Flux`.

## 1. Controllers → services

```mermaid
classDiagram
    direction LR

    class OrderController {
        <<RestController>>
        +checkout(String idempotencyKey, CheckoutRequest req) Mono~ResponseEntity~OrderResponse~~
        +pay(String orderId, String idempotencyKey, PayOrderRequest req) Mono~ResponseEntity~OrderResponse~~
        +listOrders(OrderStatus status, String userId, String vendorId, Instant from, Instant to, int page, int size, String sort) Mono~PageResponse~OrderSummaryResponse~~
        +getOrder(String orderId) Mono~OrderResponse~
        +cancel(String orderId, CancelOrderRequest req) Mono~OrderResponse~
        +deliver(String orderId) Mono~OrderResponse~
    }
    note for OrderController "gateway rules:\ncheckout, pay = orders-place\nlistOrders, getOrder = orders-read\ncancel = orders-cancel\ndeliver = orders-deliver"
    class FulfilmentController {
        <<RestController>>
        +listFulfilments(String vendorId, String orderId, FulfilmentStatus status, Instant from, Instant to, int page, int size) Mono~PageResponse~FulfilmentResponse~~
        +getFulfilment(String fulfilmentId) Mono~FulfilmentResponse~
        +ship(String fulfilmentId, ShipItemRequest req) Mono~FulfilmentResponse~
    }
    note for FulfilmentController "gateway rules:\nlistFulfilments, getFulfilment = fulfilments-read\nship = fulfilments-ship"
    class CheckoutService {
        +checkout(CurrentUser user, String key, CheckoutRequest req) Mono~IdempotentResult~
    }
    class PaymentOrchestrationService {
        +pay(CurrentUser user, String orderId, String key, PayOrderRequest req) Mono~IdempotentResult~
    }
    class OrderQueryService {
        +list(CurrentUser caller, OrderFilter f, PageQuery p, SortQuery s) Mono~PageResponse~OrderSummaryResponse~~
        +get(CurrentUser caller, String orderId) Mono~OrderResponse~
        +listForUser(String userId, OrderStatus status, PageQuery p, SortQuery s) Mono~PageResponse~OrderSummaryResponse~~
        +getForUser(String userId, String orderId) Mono~OrderResponse~
        +search(OrderFilter f, PageQuery p, SortQuery s) Mono~PageResponse~OrderSummaryResponse~~
        +getAny(String orderId) Mono~OrderResponse~
    }
    note for OrderQueryService "list / get: orders:read -> search / getAny (full view)\notherwise listForUser / getForUser (own view)\nuserId, vendorId, from, to without orders:read -> 400"
    class OrderCancellationService {
        +cancel(CurrentUser caller, String orderId, String reason) Mono~OrderResponse~
        +cancelByUser(CurrentUser user, String orderId, String reason) Mono~OrderResponse~
        +cancelAny(CurrentUser manager, String orderId, String reason) Mono~OrderResponse~
        +expire(Order order) Mono~Void~
    }
    note for OrderCancellationService "cancel: orders:manage -> cancelAny (reason 5-255 required)\notherwise cancelByUser (own orders, reason optional)"
    class FulfilmentService {
        +list(CurrentUser caller, FulfilmentFilter f, PageQuery p) Mono~PageResponse~FulfilmentResponse~~
        +get(CurrentUser caller, String fulfilmentId) Mono~FulfilmentResponse~
        +ship(CurrentUser caller, String fulfilmentId, ShipItemRequest req) Mono~FulfilmentResponse~
        +deliver(CurrentUser manager, String orderId) Mono~OrderResponse~
    }
    note for FulfilmentService "list / get: orders:read -> every shop, full view (userId)\notherwise own shop only (StoreContextService), vendorId filter -> 400\nship: own shop only, other shop's line -> 404"
    class StoreContextService {
        +requireOwnStoreId(String userId) Mono~String~
    }
    class CurrentUserResolver {
        <<support>>
        +currentUser() Mono~CurrentUser~
        +optionalCurrentUser() Mono~CurrentUser~
        +permissions() Mono~Set~
    }

    OrderController --> CheckoutService
    OrderController --> PaymentOrchestrationService
    OrderController --> OrderQueryService
    OrderController --> OrderCancellationService
    OrderController --> FulfilmentService
    OrderController --> CurrentUserResolver
    FulfilmentController --> FulfilmentService
    FulfilmentController --> CurrentUserResolver
    FulfilmentService --> StoreContextService
```

> **Access control lives in the gateway** (permission rules, see [07-roles-and-permissions.md §3](../01-cross-cutting/07-roles-and-permissions.md#3-permission-catalog-master-list)). Order-service validates no token and has no method-level security; `SecurityConfig` permits every exchange, and the services only narrow the **scope** using the permissions the gateway forwards in `X-User-Permissions` (`CurrentUser.permissions()`, see §1.1):
>
> | Endpoint | Gateway rule | Scope decided in order-service |
> |---|---|---|
> | `POST /api/orders/checkout`, `POST /api/orders/{orderId}/pay` | gateway rule `orders-place` (`orders:place:own`) | caller's own cart / order |
> | `GET /api/orders`, `GET /api/orders/{orderId}` | gateway rule `orders-read` (`orders:read` or `orders:read:own`) | `orders:read` → all orders, full view; otherwise own orders, own view |
> | `POST /api/orders/{orderId}/cancel` | gateway rule `orders-cancel` (`orders:manage` or `orders:cancel:own`) | `orders:manage` → any order, reason required; otherwise own orders |
> | `POST /api/orders/{orderId}/deliver` | gateway rule `orders-deliver` (`orders:manage`) | any order |
> | `GET /api/fulfilments`, `GET /api/fulfilments/{fulfilmentId}` | gateway rule `fulfilments-read` (`orders:read` or `store:manage`) | `orders:read` → every shop's lines, full view (`userId`), `vendorId` filter allowed; otherwise the caller's own `APPROVED` shop (`StoreContextService`), `vendorId` filter → 400 |
> | `POST /api/fulfilments/{fulfilmentId}/ship` | gateway rule `fulfilments-ship` (`store:manage`) | the caller's own shop only; another shop's line → 404 |

### 1.1 Caller identity (`security/`)

```mermaid
classDiagram
    direction LR
    class GatewayUserFilter {
        <<WebFilter, at AUTHENTICATION in the security chain>>
        +filter(ServerWebExchange exchange, WebFilterChain chain) Mono~Void~
        +resolve(HttpHeaders headers)$ Optional~CurrentUser~
    }
    class UserHeaders {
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
    class SecurityConfig {
        <<anyExchange permitAll>>
        +securityWebFilterChain(ServerHttpSecurity http, ShopSecurity shopSecurity) SecurityWebFilterChain
    }
    class ShopSecurity {
        +stateless(ServerHttpSecurity http) ServerHttpSecurity
    }
    SecurityConfig --> ShopSecurity
    ShopSecurity --> GatewayUserFilter
    GatewayUserFilter ..> UserHeaders
    GatewayUserFilter ..> GatewayAuthentication : X-User-Id present
    GatewayAuthentication --> CurrentUser
    CurrentUserResolver ..> GatewayAuthentication
```

- The api-gateway validates the Firebase ID token, runs the session check and its rule table, strips client-sent `X-User-*` headers and sets `X-User-Id` (token `sub`), `X-User-Email` / `X-User-Name` (URL-encoded UTF-8, omitted if absent), `X-User-Roles` and `X-User-Permissions` (comma-joined, `ADMIN` already expanded).
- `X-User-Id` present → `CurrentUser` built from the headers; `GatewayAuthentication` grants `ROLE_<role>` authorities. No `X-User-Id` → anonymous, and `CurrentUserResolver.currentUser()` returns `401 UNAUTHORIZED` (every public endpoint needs it).
- Permissions live only on `CurrentUser`: without `X-User-Id`, `X-User-Permissions` is ignored (`permissions()` is empty).
- `InternalWebClientFactory` adds `X-Correlation-Id` and, only for a gateway user, `X-User-Id` (from the authentication's name) to every downstream call. No internal token is sent.

> `IdempotentResult(int status, Object body, String resourceId)` lets the controller return either a fresh result or a replayed one with the original status (`201` for checkout, `200`/`402`/`409` for pay). A replayed `402`/`409` body is a stored `ProblemDetail` and is written as-is with `Content-Type: application/problem+json`.

## 2. Services → helpers, repositories, clients

```mermaid
classDiagram
    direction TB

    class CheckoutService {
        -IdempotencyService idempotency
        -CartClient cartClient
        -UserClient userClient
        -ProductClient productClient
        -InventoryClient inventoryClient
        -PricingCalculator pricing
        -OrderNumberGenerator numberGenerator
        -OrderPersistenceService persistence
        -OrderNotifier notifier
        +checkout(CurrentUser user, String key, CheckoutRequest req) Mono~IdempotentResult~
        -buildOrder(CurrentUser user, AddressDto addr, List~CartLineDto~ lines, Map products) Order
        -reserve(Order order, List~OrderItem~ items) Mono~ReservationDto~
    }
    class PaymentOrchestrationService {
        -IdempotencyService idempotency
        -OrderRepository orderRepository
        -OrderQueryRepository orderQueryRepository
        -PaymentClient paymentClient
        -InventoryClient inventoryClient
        -OrderPersistenceService persistence
        -OrderStateMachine stateMachine
        -OrderNotifier notifier
        +pay(CurrentUser user, String orderId, String key, PayOrderRequest req) Mono~IdempotentResult~
        -onSucceeded(Order order, PaymentDto payment) Mono~Order~
        -onFailed(Order order, PaymentDto payment) Mono~Order~
        -compensateExpiredReservation(Order order, PaymentDto payment) Mono~Order~
        +paymentKey(String orderId, String clientKey) String
    }
    class OrderCancellationService {
        -OrderRepository orderRepository
        -OrderItemRepository itemRepository
        -OrderQueryRepository orderQueryRepository
        -InventoryClient inventoryClient
        -PaymentClient paymentClient
        -OrderPersistenceService persistence
        -OrderStateMachine stateMachine
        -OrderNotifier notifier
        +cancel(CurrentUser caller, String orderId, String reason) Mono~OrderResponse~
        +cancelByUser(CurrentUser user, String orderId, String reason) Mono~OrderResponse~
        +cancelAny(CurrentUser manager, String orderId, String reason) Mono~OrderResponse~
        +expire(Order order) Mono~Void~
        -cancelUnpaid(Order order, CancellationReason r, Actor actor) Mono~Order~
        -cancelConfirmed(Order order, CancellationReason r, Actor actor) Mono~Order~
    }
    class FulfilmentService {
        -OrderRepository orderRepository
        -FulfilmentRepository fulfilmentRepository
        -StoreContextService storeContext
        -OrderStateMachine stateMachine
        -OrderNotifier notifier
        -OrderMapper orderMapper
        -FulfilmentMapper fulfilmentMapper
        +list(CurrentUser caller, FulfilmentFilter f, PageQuery p) Mono~PageResponse~FulfilmentResponse~~
        +get(CurrentUser caller, String fulfilmentId) Mono~FulfilmentResponse~
        +ship(CurrentUser caller, String fulfilmentId, ShipItemRequest req) Mono~FulfilmentResponse~
        +deliver(CurrentUser manager, String orderId) Mono~OrderResponse~
        +deriveStatus(List~OrderItem~ items) OrderStatus
    }
    class OrderQueryService {
        -OrderRepository orderRepository
        -OrderItemRepository itemRepository
        -OrderStatusHistoryRepository historyRepository
        -OrderQueryRepository orderQueryRepository
        -OrderMapper orderMapper
    }
    class IdempotencyService {
        -IdempotencyRecordRepository repository
        -ObjectMapper canonicalMapper
        +claim(String userId, IdempotencyScope scope, String key, String requestHash) Mono~ClaimResult~
        +complete(String recordId, int status, Object body, String resourceId) Mono~Void~
        +abandon(String recordId) Mono~Void~
        +hash(String method, String path, Object body) String
        +deleteExpired(Instant now) Mono~Long~
    }
    class OrderPersistenceService {
        <<Transactional>>
        +insertNew(Order order, List~OrderItem~ items, OrderStatusHistory history) Mono~Order~
        +transition(Order order, OrderStatus to, String reason, Actor actor) Mono~Order~
        +save(Order order) Mono~Order~
    }
    class OrderStateMachine {
        +canTransition(OrderStatus from, OrderStatus to) boolean
        +requireTransition(Order order, OrderStatus to) void
        +isPayable(OrderStatus s) boolean
        +isUnpaidCancellable(OrderStatus s) boolean
    }
    class PricingCalculator {
        -OrderProperties props
        +lineTotal(BigDecimal unitPrice, int qty) BigDecimal
        +shippingFee(BigDecimal subtotal) BigDecimal
        +totals(List~OrderItem~ items) OrderTotals
    }
    class OrderNumberGenerator {
        -SecureRandom random
        -Clock clock
        +next() String
    }
    class OrderNotifier {
        -NotificationClient client
        +orderPlaced(Order o) void
        +orderConfirmed(Order o, Set~String~ vendorIds) void
        +paymentFailed(Order o, String failureCode) void
        +orderCancelled(Order o, Set~String~ vendorIds) void
        +orderShipped(Order o, OrderItem item) void
        +orderDelivered(Order o) void
    }
    class StoreContextService {
        -VendorClient vendorClient
        -AsyncCache cache
        +requireOwnStoreId(String userId) Mono~String~
    }

    CheckoutService --> IdempotencyService
    CheckoutService --> PricingCalculator
    CheckoutService --> OrderNumberGenerator
    CheckoutService --> OrderPersistenceService
    CheckoutService --> OrderNotifier
    PaymentOrchestrationService --> IdempotencyService
    PaymentOrchestrationService --> OrderPersistenceService
    PaymentOrchestrationService --> OrderStateMachine
    PaymentOrchestrationService --> OrderNotifier
    OrderCancellationService --> OrderPersistenceService
    OrderCancellationService --> OrderStateMachine
    OrderCancellationService --> OrderNotifier
    FulfilmentService --> StoreContextService
    FulfilmentService --> FulfilmentRepository
    FulfilmentService --> OrderPersistenceService
    FulfilmentService --> OrderStateMachine
    FulfilmentService --> OrderNotifier
```

> **Notifications are `void` on purpose.** `OrderNotifier` builds the request and calls `client.send(dto).subscribe()` on a detached chain with `onErrorResume(log WARN)`. The business `Mono` never waits for it.

## 3. Repositories, clients and scheduler

```mermaid
classDiagram
    direction LR

    class OrderRepository {
        <<R2dbcRepository>>
        +findByIdAndUserId(String id, String userId) Mono~Order~
        +findByUserIdOrderByCreatedAtDesc(String userId, Pageable p) Flux~Order~
        +findByUserIdAndStatusOrderByCreatedAtDesc(String userId, OrderStatus s, Pageable p) Flux~Order~
        +countByUserId(String userId) Mono~Long~
        +countByUserIdAndStatus(String userId, OrderStatus s) Mono~Long~
    }
    class OrderItemRepository {
        <<R2dbcRepository>>
        +findByOrderId(String orderId) Flux~OrderItem~
        +findByOrderIdIn(Collection~String~ orderIds) Flux~OrderItem~
    }
    class OrderStatusHistoryRepository {
        <<R2dbcRepository>>
        +findByOrderIdOrderByCreatedAtAsc(String orderId) Flux~OrderStatusHistory~
    }
    class IdempotencyRecordRepository {
        <<R2dbcRepository>>
        +findByUserIdAndScopeAndIdempotencyKey(String userId, IdempotencyScope s, String key) Mono~IdempotencyRecord~
    }
    class FulfilmentRepository {
        <<Firestore>>
        +findById(String fulfilmentId) Mono~Fulfilment~
        +search(FulfilmentSearchCriteria c, PageQuery p) Flux~Fulfilment~
        +countMatching(FulfilmentSearchCriteria c) Mono~Long~
    }
    note for FulfilmentRepository "collection fulfilments, document id = order item id\nwritten by OrderRepository in the same transaction as the order\nsorted placedAt DESC"
    class OrderQueryRepository {
        <<DatabaseClient>>
        +acquirePaymentLock(String orderId, String userId, Instant now, Instant until) Mono~Integer~
        +releasePaymentLock(String orderId) Mono~Integer~
        +cancelIfUnpaid(String orderId, long version, CancellationReason r, Instant now) Mono~Integer~
        +markItemShipped(String itemId, String vendorId, String carrier, String tracking, Instant now) Mono~Integer~
        +cancelPendingItems(String orderId) Mono~Integer~
        +restorePendingItems(String orderId) Mono~Integer~
        +deliverShippedItems(String orderId, Instant now) Mono~Integer~
        +findExpired(Instant now, int limit) Flux~Order~
        +search(OrderSearchCriteria c, OrderSort s, PageQuery p) Flux~Order~
        +countMatching(OrderSearchCriteria c) Mono~Long~
        +deleteExpiredIdempotency(Instant now, int limit) Mono~Long~
    }

    class CartClient {
        +getCart(String userId) Mono~CartDto~
        +clearCart(String userId) Mono~Void~
    }
    class UserClient {
        +getAddress(String userId, String addressId) Mono~AddressDto~
    }
    class ProductClient {
        +findByIds(Collection~String~ productIds) Flux~ProductSnapshotDto~
    }
    class InventoryClient {
        +reserve(ReservationRequest req) Mono~ReservationDto~
        +commit(String reservationId) Mono~ReservationDto~
        +release(String reservationId) Mono~ReservationDto~
        +returnStock(StockReturnRequest req) Mono~StockReturnResultDto~
    }
    class PaymentClient {
        +charge(ChargeRequest req) Mono~PaymentDto~
        +refund(String paymentId, RefundRequest req) Mono~PaymentDto~
    }
    class VendorClient {
        +findByUserId(String userId) Mono~VendorSummaryDto~
    }
    class NotificationClient {
        +send(NotificationRequestDto req) Mono~Void~
    }

    class OrderExpiryJob {
        <<Scheduled fixedDelay 60s>>
        +run() void
        -processBatch(Instant now) Mono~Long~
    }
    class IdempotencyCleanupJob {
        <<Scheduled cron hourly>>
        +run() void
    }
    OrderExpiryJob --> OrderQueryRepository
    OrderExpiryJob --> OrderCancellationService
    IdempotencyCleanupJob --> IdempotencyService
```

**Client conventions** (all in `client/`, base URL from `shopmcp.services.<service-name>`, WebClients built by `InternalWebClientFactory`, which adds `X-Correlation-Id` and, for a gateway user, `X-User-Id`; no internal token):

| Client | Circuit breaker | Timeout | Retry | Error mapping |
|---|---|---|---|---|
| `CartClient` | `cart` | 2 s | GET: 2 (backoff 200 ms); DELETE: 1 | 5xx/timeout → `DownstreamUnavailableException` / `DownstreamTimeoutException` |
| `UserClient` | `user` | 2 s | 2 | 404 → `AddressNotFoundException` |
| `ProductClient` | `product` | 2 s | 2 | — (missing ids are simply omitted) |
| `InventoryClient` | `inventory` | 2 s | reserve: **1**; commit/release/returns: 2 | reserve 409 → `InsufficientStockException(unavailableItems)`; commit / release 409 `RESERVATION_NOT_ACTIVE` → `ReservationNotActiveException`; commit 404 → `ReservationNotActiveException`; release 404 → empty `Mono` (nothing held); returns 404 / 409 / 400 → `StockReturnRejectedException` (internal, logged ERROR, never returned to callers) |
| `PaymentClient` | `payment` | **5 s** | charge: **0**; refund: 2 | 400 `INVALID_PAYMENT_DETAILS` → `InvalidPaymentDetailsException`; refund 409 → `IllegalStateException` (logged ERROR → 500) |
| `VendorClient` | `vendor` | 2 s | 2 | 404 → `VendorNotActiveException` |
| `NotificationClient` | `notification` | 2 s | 0 | swallowed by `OrderNotifier` |

Retries only fire on connect errors, timeouts and `503` (`RetryPolicy::isTransient`), never on 4xx.

## 4. Entities and enums

```mermaid
classDiagram
    direction LR
    class BaseEntity {
        <<abstract>>
        #String id
        #Instant createdAt
        #Instant updatedAt
        -boolean isNew
        #markNew() void
        +isNew() boolean
    }
    class Order {
        String orderNumber
        String userId
        OrderStatus status
        CancellationReason cancellationReason
        BigDecimal subtotal
        BigDecimal shippingFee
        BigDecimal totalAmount
        String currency
        int itemCount
        String shippingFullName
        String shippingCity
        String reservationId
        String paymentId
        PaymentStatusSnapshot paymentStatus
        Instant paymentLockUntil
        Instant expiresAt
        Instant confirmedAt
        Instant shippedAt
        Instant deliveredAt
        Instant cancelledAt
        Long version
        +newPending(String userId, AddressDto a, String note, Instant now, Duration window) Order
        +isPaymentLocked(Instant now) boolean
    }
    class OrderItem {
        String orderId
        String productId
        String vendorId
        String sku
        String productName
        String imageUrl
        BigDecimal unitPrice
        int quantity
        BigDecimal lineTotal
        FulfilmentStatus fulfilmentStatus
        String carrier
        String trackingNumber
        Instant shippedAt
        Instant deliveredAt
    }
    class OrderStatusHistory {
        String id
        String orderId
        OrderStatus fromStatus
        OrderStatus toStatus
        String reason
        String changedBy
        ChangedByRole changedByRole
        Instant createdAt
    }
    class IdempotencyRecord {
        String userId
        IdempotencyScope scope
        String idempotencyKey
        String requestHash
        Integer responseStatus
        String responseBody
        String resourceId
        Instant expiresAt
        +isCompleted() boolean
    }
    class OrderStatus {
        <<enumeration>>
        PENDING_PAYMENT
        PAYMENT_FAILED
        CONFIRMED
        PARTIALLY_SHIPPED
        SHIPPED
        DELIVERED
        CANCELLED
    }
    class FulfilmentStatus {
        <<enumeration>>
        PENDING
        SHIPPED
        DELIVERED
        CANCELLED
    }
    class CancellationReason {
        <<enumeration>>
        USER_REQUESTED
        ADMIN_CANCELLED
        PAYMENT_TIMEOUT
        OUT_OF_STOCK
    }
    class ChangedByRole {
        <<enumeration>>
        USER
        VENDOR
        ADMIN
        SYSTEM
    }
    class IdempotencyScope {
        <<enumeration>>
        CHECKOUT
        PAY
    }
    class PaymentStatusSnapshot {
        <<enumeration>>
        SUCCEEDED
        FAILED
        REFUNDED
    }
    BaseEntity <|-- Order
    BaseEntity <|-- OrderItem
    BaseEntity <|-- IdempotencyRecord
    Order "1" *-- "1..*" OrderItem : orderId
    Order "1" *-- "1..*" OrderStatusHistory : orderId
    Order --> OrderStatus
    Order --> CancellationReason
    Order --> PaymentStatusSnapshot
    OrderItem --> FulfilmentStatus
    OrderStatusHistory --> ChangedByRole
    IdempotencyRecord --> IdempotencyScope
```

`Actor(String id, ChangedByRole role)` is a small record in `service/` used to fill `changed_by` / `changed_by_role` (`Actor.system()` = `("SYSTEM", SYSTEM)`). `OrderCancellationService.cancelAny` and `FulfilmentService.deliver` build `Actor(caller.userId(), ADMIN)` for **any** caller acting with `orders:manage`, whether system `ADMIN` or a custom role (e.g. `ORDER_MANAGER`): `ChangedByRole.ADMIN` means "`orders:manage` holder", not the literal role.

## 5. Exceptions

```mermaid
classDiagram
    direction LR
    class ShopException {
        <<support>>
        +String code
        +HttpStatus status
        +Map properties
    }
    ShopException <|-- OrderNotFoundException
    ShopException <|-- FulfilmentNotFoundException
    ShopException <|-- InvalidOrderStateException
    ShopException <|-- OrderExpiredException
    ShopException <|-- PaymentDeclinedException
    ShopException <|-- CartEmptyException
    ShopException <|-- AddressNotFoundException
    ShopException <|-- ProductNotPurchasableException
    ShopException <|-- InsufficientStockException
    ShopException <|-- VendorNotActiveException
    ShopException <|-- InvalidPaymentDetailsException
    ShopException <|-- IdempotencyKeyReusedException
    ShopException <|-- IdempotencyRequestInProgressException
    class PaymentDeclinedException {
        +String paymentId
        +String failureCode
        +String failureReason
    }
    class InsufficientStockException {
        +List~UnavailableItemResponse~ unavailableItems
    }
    class ProductNotPurchasableException {
        +List~UnpurchasableItem~ items
    }
    class ReservationNotActiveException {
        <<RuntimeException - internal only>>
        +String reservationId
    }
    class StockReturnRejectedException {
        <<RuntimeException - internal only>>
        +String orderId
        +String code
    }
```

| Exception | `code` | HTTP | Extra Problem Detail properties | Thrown when |
|---|---|---|---|---|
| `OrderNotFoundException` | `ORDER_NOT_FOUND` | 404 | — | Unknown id or not the caller's order |
| `FulfilmentNotFoundException` | `FULFILMENT_NOT_FOUND` | 404 | — | Unknown fulfilment id, a line of an unpaid order, or (without `orders:read`) a line of another shop |
| `InvalidOrderStateException` | `INVALID_ORDER_STATE` | 409 | `currentStatus` | Transition not allowed, lost optimistic-lock race, payment in progress |
| `OrderExpiredException` | `ORDER_EXPIRED` | 409 | `expiresAt` | Pay after `expires_at`, or reservation expired during pay (refunded) |
| `PaymentDeclinedException` | `PAYMENT_DECLINED` | 402 | `paymentId`, `failureCode`, `failureReason` | Payment-service returned `status: FAILED` |
| `CartEmptyException` | `CART_EMPTY` | 409 | — | Cart has no lines |
| `AddressNotFoundException` | `ADDRESS_NOT_FOUND` | 404 | — | user-service 404 |
| `ProductNotPurchasableException` | `PRODUCT_NOT_PURCHASABLE` | 409 | `unpurchasableItems[] {productId, reason}` | Product missing (`NOT_FOUND`) or `purchasable=false` (`NOT_PURCHASABLE`) |
| `InsufficientStockException` | `INSUFFICIENT_STOCK` | 409 | `orderId`, `unavailableItems[] {productId, productName, requested, available}` | Inventory 409 |
| `VendorNotActiveException` | `VENDOR_NOT_ACTIVE` | 403 | — | No vendor profile, or status ≠ `APPROVED` |
| `InvalidPaymentDetailsException` | `INVALID_PAYMENT_DETAILS` | 400 | — | `CARD` without `cardToken`, `UPI` without valid `upiId` (local check or payment-service 400) |
| `IdempotencyKeyReusedException` | `IDEMPOTENCY_KEY_REUSED` | 422 | — | Same key, different request hash |
| `IdempotencyRequestInProgressException` | `IDEMPOTENCY_REQUEST_IN_PROGRESS` | 409 | header `Retry-After: 1` | Same key still being processed (**new code — see contract notes**) |
| common `ShopException(IDEMPOTENCY_KEY_MISSING)` | `IDEMPOTENCY_KEY_MISSING` | 400 | — | Header absent on checkout / pay |
| common `ShopException(VALIDATION_FAILED)` | `VALIDATION_FAILED` | 400 | `errors[]` | Bean Validation, or `Idempotency-Key` not a UUID |
| common `DownstreamUnavailableException` | `DOWNSTREAM_UNAVAILABLE` | 503 | header `Retry-After: 5` | Downstream 5xx / circuit open |
| common `DownstreamTimeoutException` | `DOWNSTREAM_TIMEOUT` | 504 | — | Downstream timed out |
| `ReservationNotActiveException` | — | — | — | Thrown by `InventoryClient.commit` (caught by `PaymentOrchestrationService` → refund → `ORDER_EXPIRED`) and by `InventoryClient.release` when the reservation is already `COMMITTED` (caught by `OrderCancellationService` → order **not** cancelled, re-read; user gets `409 INVALID_ORDER_STATE`) |
| `StockReturnRejectedException` | — | — | — | Thrown by `InventoryClient.returnStock` on 404 / 409 / 400; caught by `OrderCancellationService` (ERROR log + `order_compensation_failures_total{step="stock_return"}`) |
| `OptimisticLockingFailureException` (Spring) | `INVALID_ORDER_STATE` | 409 | — | Retried 3× in ship / transitions; mapped if still failing |

## 6. DTO catalog

### 6.1 Request DTOs (`dto/request`)

```java
public record CheckoutRequest(
    @NotBlank @Pattern(regexp = UUID_REGEX, message = "must be a UUID") String addressId,
    @Size(max = 500) String note) {}

@ValidPaymentDetails                                  // class-level: CARD → cardToken, UPI → upiId
public record PayOrderRequest(
    @NotNull PaymentMethod method,                    // local enum CARD | UPI
    @Size(max = 64) @Pattern(regexp = "^tok_[A-Za-z0-9_]{1,60}$") String cardToken,
    @Size(max = 321) @Pattern(regexp = "^[a-zA-Z0-9.\\-_]{2,256}@[a-zA-Z]{2,64}$") String upiId) {}

public record CancelOrderRequest(@Size(max = 255) String reason) {}   // body optional; with orders:manage the service requires 5-255 chars

public record ShipItemRequest(
    @NotBlank @Size(max = 50) String carrier,
    @NotBlank @Size(min = 5, max = 50) @Pattern(regexp = "^[A-Za-z0-9-]+$") String trackingNumber) {}

public record OrderFilter(                            // service/, bound from query params; userId, vendorId, from, to need orders:read
    OrderStatus status,
    String userId,                                    // UUID
    String vendorId,                                  // UUID
    Instant from,
    Instant to) {}

public record FulfilmentFilter(
    String vendorId,
    String orderId,
    FulfilmentStatus status,
    Instant from,
    Instant to) {}
```

`FulfilmentFilter` lives in `service/` and is bound from the `/api/fulfilments` query parameters. `vendorId` needs `orders:read` (otherwise `400 VALIDATION_FAILED` on `vendorId`); `orderId`, `status`, `from` and `to` are open to the shop owner too. `from` / `to` bound the order's `placedAt`.

| DTO | Field | Type | Validation |
|---|---|---|---|
| `CheckoutRequest` | `addressId` | String | `@NotBlank`, UUID |
| | `note` | String | optional, `@Size(max=500)` |
| `PayOrderRequest` | `method` | `CARD` \| `UPI` | `@NotNull` |
| | `cardToken` | String | required if `CARD`; `^tok_[A-Za-z0-9_]{1,60}$` |
| | `upiId` | String | required if `UPI`; `^[a-zA-Z0-9.\-_]{2,256}@[a-zA-Z]{2,64}$` |
| `CancelOrderRequest` | `reason` | String | `@Size(max=255)`; body itself optional. Own cancel: optional. With `orders:manage`: required, 5–255 (checked in `OrderCancellationService`, `400 VALIDATION_FAILED` on `reason`) |
| `ShipItemRequest` | `carrier` | String | `@NotBlank`, ≤ 50 |
| | `trackingNumber` | String | `@NotBlank`, 5–50, `[A-Za-z0-9-]` |

`FulfilmentResponse` is one order line. `userId` (the buyer) is filled only in the `orders:read` view and omitted otherwise (`non_null`). It never carries the order total, payment data or other shops' lines.

`@ValidPaymentDetails` reports a field error on `cardToken` or `upiId` and is mapped to `400 INVALID_PAYMENT_DETAILS` (not `VALIDATION_FAILED`) so clients and MCP tools get the same code payment-service would return.

### 6.2 Response DTOs (`dto/response`)

```java
public record OrderResponse(                          // one record, two views; null fields are omitted (non_null)
    String id, String orderNumber,
    String userId,                                     // full view only (orders:read / orders:manage)
    OrderStatus status, CancellationReason cancellationReason,
    BigDecimal subtotal, BigDecimal shippingFee, BigDecimal totalAmount, String currency, int itemCount,
    List<OrderItemResponse> items,
    ShippingAddressResponse shippingAddress,
    PaymentSummaryResponse payment,                    // null until the first pay attempt
    String reservationId,                              // full view only
    String note,
    Instant expiresAt, Instant confirmedAt, Instant shippedAt, Instant deliveredAt, Instant cancelledAt,
    Instant createdAt, Instant updatedAt,
    List<StatusHistoryResponse> statusHistory) {}

public record OrderItemResponse(
    String id, String productId, String vendorId, String sku, String productName, String imageUrl,
    BigDecimal unitPrice, int quantity, BigDecimal lineTotal, FulfilmentStatus fulfilmentStatus,
    String carrier, String trackingNumber, Instant shippedAt, Instant deliveredAt) {}

public record ShippingAddressResponse(
    String fullName, String phone, String line1, String line2,
    String city, String state, String postalCode, String country) {}

public record PaymentSummaryResponse(String paymentId, PaymentStatusSnapshot status) {}

public record StatusHistoryResponse(
    OrderStatus fromStatus, OrderStatus toStatus, String reason,
    String changedBy,                                  // full view only
    ChangedByRole changedByRole, Instant createdAt) {}

public record OrderSummaryResponse(                   // one record, two views
    String id, String orderNumber,
    String userId,                                     // full view only
    OrderStatus status,
    CancellationReason cancellationReason,             // full view only
    BigDecimal totalAmount, String currency, int itemCount, String firstItemName, String firstItemImageUrl,
    Instant expiresAt, Instant createdAt,
    Instant updatedAt) {}                              // full view only

public record FulfilmentResponse(
    String id, String orderId, String orderNumber, OrderStatus orderStatus,
    Instant placedAt, Instant confirmedAt, String vendorId,
    String userId,
    String productId, String productName, String imageUrl, String sku, int quantity,
    BigDecimal unitPrice, BigDecimal lineTotal, String currency,
    FulfilmentStatus status, String carrier, String trackingNumber, Instant shippedAt, Instant deliveredAt,
    ShippingAddressResponse shippingAddress) {}

public record UnavailableItemResponse(String productId, String productName, int requested, int available) {}
```

### 6.3 Client DTOs (`client/dto`) — must match [inter-service contract §5](../01-cross-cutting/03-inter-service-communication.md#5-internal-api-contract-master-list)

| DTO | Fields | Endpoint |
|---|---|---|
| `CartDto` / `CartLineDto` | `userId`, `items[]` / `productId`, `quantity`, `addedAt` | `GET /internal/carts/{userId}` |
| `AddressDto` | `id`, `fullName`, `phone`, `line1`, `line2`, `city`, `state`, `postalCode`, `country` | `GET /internal/users/{userId}/addresses/{addressId}` |
| `ProductBatchRequest` | `productIds[]` (≤ 100) | `POST /internal/products/batch` |
| `ProductSnapshotDto` | `id`, `vendorId`, `sku`, `name`, `price`, `currency`, `status`, `purchasable`, `primaryImageUrl` | same |
| `ReservationRequest` / `ReservationItemDto` | `orderId`, `items[] {productId, quantity}`, `ttlMinutes` (15) | `POST /internal/inventory/reservations` |
| `ReservationDto` | `reservationId`, `orderId`, `status`, `expiresAt`, `items[]` | reserve / commit / release |
| `StockReturnRequest` / `StockReturnResultDto` | `orderId`, `items[]` / `orderId`, `returnedItems` | `POST /internal/inventory/returns` |
| `ChargeRequest` | `orderId`, `userId`, `amount`, `currency`, `method`, `cardToken`, `upiId`, `idempotencyKey` | `POST /internal/payments` |
| `RefundRequest` | `amount`, `reason`, `idempotencyKey` | `POST /internal/payments/{paymentId}/refunds` |
| `PaymentDto` | `id`, `orderId`, `userId`, `amount`, `currency`, `method`, `status`, `failureCode`, `failureReason`, `providerReference`, `createdAt` | both payment endpoints |
| `VendorSummaryDto` | `id`, `userId`, `storeName`, `status` | `GET /internal/vendors/by-user/{userId}` |
| `NotificationRequestDto` | `recipientType`, `recipientId`, `type`, `title`, `message`, `channels[]`, `referenceType`, `referenceId` | `POST /internal/notifications` |

## 7. Mappers

| Mapper | Responsibility |
|---|---|
| `OrderMapper` | `toResponse`: `Order + items + history → OrderResponse` own view (no `userId`, no `reservationId`, history without `changedBy`); `toFullResponse`: same record with `userId`, `reservationId`, `changedBy`; `toSummary`: `Order → OrderSummaryResponse` own view (first item name/image); `toFullSummary`: same record plus `userId`, `cancellationReason`, `updatedAt`; address columns ↔ `ShippingAddressResponse`; `paymentId + paymentStatus → PaymentSummaryResponse` (null when `paymentId` is null). |
| `FulfilmentMapper` | `Fulfilment → FulfilmentResponse`. `toResponse` is the shop-owner view (no `userId`); `toFullResponse` adds `userId` for `orders:read`. `Fulfilment.of(order, item)` builds the projection from an order line. |
| `FulfilmentDocumentMapper` | `Fulfilment ↔` Firestore `fulfilments` document (money in minor units, address as a map). |
| `CheckoutService#buildOrder` (not a mapper class) | `CartLineDto + ProductSnapshotDto → OrderItem` snapshot (`name → productName`, `primaryImageUrl → imageUrl`, `price → unitPrice`, `vendorId`, `sku`). |
| `IdempotencyService` | `IdempotentResult ↔ response_status + response_body` (JSON with the canonical `ObjectMapper`; ProblemDetail bodies keep `code`, `detail`, extra properties). |
