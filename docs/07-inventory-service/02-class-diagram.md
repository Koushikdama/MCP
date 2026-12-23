# Inventory Service — Class Diagram

## 1. Layered class diagram

### 1.1 Controllers → services → repositories / clients

```mermaid
classDiagram
    direction LR

    class InventoryController {
        <<RestController>>
        +list(boolean lowStockOnly, String vendorId, Pageable page) Mono~PageResponse~InventoryResponse~~
        +get(String productId) Mono~InventoryResponse~
        +movements(String productId, MovementFilter filter, Pageable page) Mono~PageResponse~StockMovementResponse~~
        +restock(String productId, RestockRequest req) Mono~InventoryResponse~
        +adjust(String productId, AdjustStockRequest req) Mono~InventoryResponse~
        +updateThreshold(String productId, UpdateThresholdRequest req) Mono~InventoryResponse~
    }
    note for InventoryController "/api/inventory\nreads: gateway rule inventory-read\nwrites: gateway rule inventory-write"
    class InternalInventoryController {
        <<RestController>>
        +create(CreateInventoryRequest req) Mono~ResponseEntity~InventoryDto~~
        +availability(AvailabilityRequest req) Flux~AvailabilityDto~
        +returns(StockReturnRequest req) Mono~StockReturnResponse~
    }
    class InternalReservationController {
        <<RestController>>
        +reserve(CreateReservationRequest req) Mono~ResponseEntity~ReservationDto~~
        +commit(String reservationId) Mono~ReservationDto~
        +release(String reservationId) Mono~ReservationDto~
    }

    class InventoryService {
        <<Service>>
        +create(CreateInventoryRequest req, String performedBy) Mono~InventoryDto~
        +availability(List~String~ productIds) Flux~AvailabilityDto~
        +list(InventoryScope scope, String vendorId, boolean lowStockOnly, Pageable page) Mono~PageResponse~InventoryResponse~~
        +get(InventoryScope scope, String productId) Mono~InventoryResponse~
        +restock(String vendorId, String productId, RestockRequest req, String userId) Mono~InventoryResponse~
        +adjust(String vendorId, String productId, AdjustStockRequest req, String userId) Mono~InventoryResponse~
        +updateThreshold(String vendorId, String productId, UpdateThresholdRequest req) Mono~InventoryResponse~
    }
    class ReservationService {
        <<Service>>
        +reserve(CreateReservationRequest req, String performedBy) Mono~ReservationResult~
        +commit(String reservationId, String performedBy) Mono~ReservationDto~
        +release(String reservationId, String performedBy) Mono~ReservationDto~
        +expire(StockReservation reservation) Mono~Boolean~
        +findExpirable(Instant cutoff, int limit) Flux~StockReservation~
    }
    class StockReturnService {
        <<Service>>
        +returnStock(StockReturnRequest req, String performedBy) Mono~StockReturnResponse~
    }
    class StockMovementService {
        <<Service>>
        +find(InventoryScope scope, String productId, MovementFilter f, Pageable p) Mono~PageResponse~StockMovementResponse~~
    }
    class LowStockService {
        <<Service>>
        +evaluate(String productId) Mono~Void~
        +resetIfRecovered(String productId) Mono~Void~
    }
    class StoreContextService {
        <<Service>>
        +requireStoreId(String userId) Mono~String~
    }
    class InventoryAccessService {
        <<Service>>
        +readScope() Mono~InventoryScope~
        +writeScope() Mono~InventoryScope~
    }
    class InventoryScope {
        <<record>>
        +String userId
        +String vendorId
        +allStores(String userId)$ InventoryScope
        +ownStore(String userId, String vendorId)$ InventoryScope
        +coversAllStores() boolean
        +covers(InventoryItem item) boolean
        +vendorFilter(String requestedVendorId) String
    }

    class InventoryItemRepository {
        <<ReactiveCrudRepository>>
        +findByProductId(String productId) Mono~InventoryItem~
        +findByProductIdAndVendorId(String productId, String vendorId) Mono~InventoryItem~
        +findByProductIdIn(Collection~String~ ids) Flux~InventoryItem~
        +existsByProductId(String productId) Mono~Boolean~
    }
    class StockUpdateRepository {
        <<Repository DatabaseClient>>
        +reserve(String productId, int qty) Mono~Long~
        +commit(String productId, int qty) Mono~Long~
        +release(String productId, int qty) Mono~Long~
        +increaseAvailable(String productId, String vendorId, int qty, int maxStock) Mono~Long~
        +setAvailable(String productId, String vendorId, int newQty) Mono~Long~
        +setThreshold(String productId, String vendorId, int threshold) Mono~Long~
        +lockForUpdate(String productId, String vendorId) Mono~InventoryItem~
        +readQuantities(String productId) Mono~StockSnapshot~
        +claimLowStockNotification(String productId) Mono~Long~
        +resetLowStockFlag(String productId) Mono~Long~
        +transitionReservation(String id, ReservationStatus to, Instant at) Mono~Long~
    }
    class InventoryQueryRepository {
        <<Repository R2dbcEntityTemplate>>
        +findInventory(String vendorId, boolean lowStockOnly, Pageable p) Flux~InventoryItem~
        +countInventory(String vendorId, boolean lowStockOnly) Mono~Long~
        +findMovements(String productId, String vendorId, MovementFilter f, Pageable p) Flux~StockMovement~
        +countMovements(String productId, String vendorId, MovementFilter f) Mono~Long~
    }
    class StockReservationRepository {
        <<ReactiveCrudRepository>>
        +findByOrderId(String orderId) Mono~StockReservation~
        +findExpirable(Instant cutoff, int limit) Flux~StockReservation~
    }
    class ReservationItemRepository {
        <<ReactiveCrudRepository>>
        +findByReservationIdOrderByProductId(String reservationId) Flux~ReservationItem~
    }
    class StockMovementRepository {
        <<ReactiveCrudRepository>>
        +existsByReferenceIdAndProductIdAndType(String refId, String productId, StockMovementType t) Mono~Boolean~
    }

    class VendorClient {
        <<Component>>
        +findByUserId(String userId) Mono~VendorSummaryDto~
    }
    class NotificationClient {
        <<Component>>
        +send(NotificationRequestDto dto) Mono~Void~
    }

    class ReservationExpiryJob {
        <<Component>>
        +releaseExpired() Mono~Void~
    }

    InventoryController --> InventoryAccessService
    InventoryController --> InventoryService
    InventoryController --> StockMovementService
    InventoryAccessService --> StoreContextService
    InventoryAccessService ..> InventoryScope
    InternalInventoryController --> InventoryService
    InternalInventoryController --> StockReturnService
    InternalReservationController --> ReservationService
    ReservationExpiryJob --> ReservationService

    InventoryService --> InventoryItemRepository
    InventoryService --> StockUpdateRepository
    InventoryService --> InventoryQueryRepository
    InventoryService --> StockMovementRepository
    InventoryService --> LowStockService
    ReservationService --> StockReservationRepository
    ReservationService --> ReservationItemRepository
    ReservationService --> InventoryItemRepository
    ReservationService --> StockUpdateRepository
    ReservationService --> StockMovementRepository
    ReservationService --> LowStockService
    StockReturnService --> StockReservationRepository
    StockReturnService --> ReservationItemRepository
    StockReturnService --> StockUpdateRepository
    StockReturnService --> StockMovementRepository
    StockReturnService --> LowStockService
    StockMovementService --> InventoryItemRepository
    StockMovementService --> InventoryQueryRepository
    LowStockService --> StockUpdateRepository
    LowStockService --> NotificationClient
    StoreContextService --> VendorClient
```

> `ReservationResult` is a small internal record `(ReservationDto reservation, boolean created)` so the controller can pick `201` (new) or `200` (idempotent replay). `StockSnapshot` is `(String productId, String vendorId, int available, int reserved)`. `MovementFilter` is `(StockMovementType type, Instant from, Instant to)` bound from query parameters.
>
> **Access control:** there is no method security in this service and no role-specific controller (an ArchUnit rule forbids controllers named `Admin*` or `Vendor*`). `InventoryController` serves everyone under `/api/inventory`. Reads (`list`, `get`, `movements`) are guarded by gateway rule `inventory-read` (`inventory:read` or `store:manage`); writes (`restock`, `adjust`, `updateThreshold`) by gateway rule `inventory-write` (`store:manage`). Permissions, not roles; see [07-roles-and-permissions.md §3](../01-cross-cutting/07-roles-and-permissions.md#3-permission-catalog-master-list). `InventoryAccessService` turns the forwarded permissions into an `InventoryScope`: `inventory:read` → every store (wins when the caller holds both); otherwise `store:manage` → the caller's own store via `StoreContextService` (else `403 FORBIDDEN`). Writes always use the own-store scope. `store:manage` is not in the `Permission` enum; it is the constant `StorePermissions.STORE_MANAGE`. `SecurityConfig` uses `anyExchange().permitAll()` and validates no token; the gateway sets the caller's identity and effective permissions in the `X-User-*` headers, which `GatewayUserFilter` turns into the `CurrentUser` read through `CurrentUserResolver` (§1.4).

### 1.2 Entities, DTOs and exceptions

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
        +isNew() boolean
    }
    class InventoryItem {
        -String productId
        -String vendorId
        -int availableQuantity
        -int reservedQuantity
        -int lowStockThreshold
        -boolean lowStockNotified
        -Boolean lowStock
        -Long version
        +newItem(String productId, String vendorId, int qty, int threshold)$ InventoryItem
    }
    class StockReservation {
        -String orderId
        -ReservationStatus status
        -Instant expiresAt
        -Instant committedAt
        -Instant releasedAt
        +isActive() boolean
    }
    class ReservationItem {
        -String id
        -String reservationId
        -String productId
        -int quantity
        -Instant createdAt
    }
    class StockMovement {
        -String id
        -String productId
        -String vendorId
        -StockMovementType type
        -int quantityDelta
        -int reservedDelta
        -int availableAfter
        -int reservedAfter
        -MovementReferenceType referenceType
        -String referenceId
        -String note
        -String performedBy
        -Instant createdAt
    }
    class ReservationStatus {
        <<enumeration>>
        RESERVED
        COMMITTED
        RELEASED
        EXPIRED
    }
    class StockMovementType {
        <<enumeration>>
        INITIAL
        RESTOCK
        ADJUSTMENT
        RESERVE
        RELEASE
        COMMIT
        RETURN
    }
    class MovementReferenceType {
        <<enumeration>>
        ORDER
        RESERVATION
        MANUAL
        PRODUCT
    }
    BaseEntity <|-- InventoryItem
    BaseEntity <|-- StockReservation
    StockReservation "1" *-- "1..50" ReservationItem
    StockReservation --> ReservationStatus
    StockMovement --> StockMovementType
    StockMovement --> MovementReferenceType

    class InventoryResponse {
        <<record>>
        String productId
        String vendorId
        int availableQuantity
        int reservedQuantity
        int lowStockThreshold
        boolean lowStock
        Instant updatedAt
    }
    class ReservationDto {
        <<record>>
        String reservationId
        String orderId
        ReservationStatus status
        Instant expiresAt
        List~ReservationItemDto~ items
    }
    class InsufficientStockException {
        List~UnavailableItemDto~ unavailableItems
    }
    class ShopException {
        <<abstract common>>
        String code
        HttpStatus status
    }
    ShopException <|-- InsufficientStockException
    ShopException <|-- InventoryNotFoundException
    ShopException <|-- InventoryAlreadyExistsException
    ShopException <|-- InvalidStockAdjustmentException
    ShopException <|-- ReservationNotFoundException
    ShopException <|-- ReservationNotActiveException
    ShopException <|-- VendorNotActiveException

    class InventoryMapper {
        +toResponse(InventoryItem i)$ InventoryResponse
        +toDto(InventoryItem i)$ InventoryDto
        +toAvailability(InventoryItem i)$ AvailabilityDto
    }
    class ReservationMapper {
        +toDto(StockReservation r, List~ReservationItem~ items)$ ReservationDto
    }
    class StockMovementMapper {
        +toResponse(StockMovement m)$ StockMovementResponse
    }
    InventoryMapper ..> InventoryItem
    InventoryMapper ..> InventoryResponse
    ReservationMapper ..> ReservationDto
    StockMovementMapper ..> StockMovement
```

### 1.3 Transaction boundaries

| Method | Transaction | Notes |
|---|---|---|
| `InventoryService.create` | `@Transactional` | Insert item + `INITIAL` movement |
| `InventoryService.restock` / `adjust` / `updateThreshold` | `@Transactional`, then `LowStockService.evaluate` **after** commit | Notification is sent outside the transaction |
| `ReservationService.reserve` | `@Transactional` (one tx for all items) | Any exception → full rollback. Deadlock / lock‑wait timeout (`TransientDataAccessException`) → retry the whole method up to 2× |
| `ReservationService.commit` / `release` | `@Transactional` | `commit` then `evaluate` per product after the tx |
| `ReservationService.expire` | `TransactionalOperator` per reservation | Called by the job; one failure does not affect the others |
| `StockReturnService.returnStock` | `TransactionalOperator` **per product line** | A duplicate line (unique key) rolls back only that line and counts as "already returned" |

Reactive `@Transactional` works on methods returning `Mono`/`Flux` with the `R2dbcTransactionManager`. Do **not** call a `@Transactional` method of the same bean through `this` (proxy bypass); use `TransactionalOperator` for per‑item transactions inside one bean.

### 1.4 Security: identity from gateway headers

```mermaid
classDiagram
    direction LR

    class SecurityConfig {
        <<Configuration>>
        +securityWebFilterChain(ServerHttpSecurity http, ShopSecurity shopSecurity) SecurityWebFilterChain
    }
    class ShopSecurity {
        +statelessGatewayTrust(ServerHttpSecurity http) ServerHttpSecurity
    }
    class GatewayUserFilter {
        <<WebFilter>>
        +filter(ServerWebExchange exchange, WebFilterChain chain) Mono~Void~
        +currentUser(HttpHeaders headers)$ Optional~CurrentUser~
        +parseList(String header)$ Set~String~
    }
    class GatewayAuthentication {
        <<AbstractAuthenticationToken>>
        +getPrincipal() CurrentUser
        +getName() String
        +authorities(CurrentUser user)$ Set~GrantedAuthority~
    }
    class InternalHeaders {
        <<final>>
        +USER_ID$ String
        +USER_EMAIL$ String
        +USER_NAME$ String
        +USER_ROLES$ String
        +USER_PERMISSIONS$ String
    }
    class CurrentUser {
        <<record>>
        +String userId
        +String email
        +String name
        +Set~String~ roles
        +Set~String~ permissions
        +hasPermission(Permission permission) boolean
        +isAdmin() boolean
        +isVendor() boolean
    }
    class CurrentUserResolver {
        +currentUser() Mono~CurrentUser~
        +optionalCurrentUser() Mono~CurrentUser~
        +currentUserId() Mono~String~
        +permissions() Mono~Set~String~~
        +hasPermission(Permission permission) Mono~Boolean~
    }
    class InternalWebClientFactory {
        +create(String baseUrl) WebClient
        +create(String baseUrl, Duration responseTimeout) WebClient
    }

    SecurityConfig --> ShopSecurity
    ShopSecurity --> GatewayUserFilter : addFilterAt AUTHENTICATION
    GatewayUserFilter ..> InternalHeaders
    GatewayUserFilter ..> GatewayAuthentication : creates
    GatewayAuthentication --> CurrentUser
    CurrentUserResolver ..> CurrentUser
    InventoryAccessService --> CurrentUserResolver
    InternalWebClientFactory ..> GatewayAuthentication : forwards X-User-Id
```

- `GatewayUserFilter` reads `X-User-Id` (trimmed, required), `X-User-Email` / `X-User-Name` (URL-decoded UTF-8, blank → `null`), `X-User-Roles` and `X-User-Permissions` (comma-split). No `X-User-Id` → no authentication is set, so `X-User-Permissions` alone is ignored and `CurrentUserResolver.currentUser()` fails with `401 UNAUTHORIZED`.
- Authorities are `ROLE_<role>`; no endpoint checks them. Permissions come only from `X-User-Permissions`.
- The security context is never stored (`NoOpServerSecurityContextRepository`); CSRF, HTTP Basic, form login and logout are disabled.
- `InternalWebClientFactory` adds `X-Correlation-Id` and, only when the current authentication is a `GatewayAuthentication`, `X-User-Id` to outgoing calls (connect timeout 1 s, default response timeout 3 s). No token is sent.

## 2. DTO catalog

### 2.1 Requests (`dto/request`)

```java
// Internal: product-service creates the record
public record CreateInventoryRequest(
    @NotBlank @UUID String productId,
    @NotBlank @UUID String vendorId,
    @NotNull @Min(0) @Max(100000) Integer initialQuantity,
    @Min(0) @Max(10000) Integer lowStockThreshold          // null → 5
) {}

public record AvailabilityRequest(
    @NotEmpty @Size(max = 100) List<@NotBlank @UUID String> productIds   // duplicates are de-duplicated
) {}

public record StockItemRequest(
    @NotBlank @UUID String productId,
    @NotNull @Min(1) @Max(1000) Integer quantity
) {}

public record CreateReservationRequest(
    @NotBlank @UUID String orderId,
    @NotEmpty @Size(max = 50) List<@Valid StockItemRequest> items,   // productIds must be distinct
    @Min(1) @Max(60) Integer ttlMinutes                              // null → 15
) {}

public record StockReturnRequest(
    @NotBlank @UUID String orderId,
    @NotEmpty @Size(max = 50) List<@Valid StockItemRequest> items     // productIds must be distinct
) {}

// Vendor
public record RestockRequest(
    @NotNull @Min(1) @Max(100000) Integer quantity,
    @Size(max = 255) String note
) {}

public record AdjustStockRequest(
    @NotNull @Min(0) @Max(1000000) Integer availableQuantity,
    @NotBlank @Size(min = 3, max = 255) String reason
) {}

public record UpdateThresholdRequest(
    @NotNull @Min(0) @Max(10000) Integer lowStockThreshold
) {}
```

`@UUID` is `org.hibernate.validator.constraints.UUID`. "Distinct productIds" is checked by a class‑level constraint `@DistinctProductIds` (→ `400 VALIDATION_FAILED`, field `items`).

### 2.2 Responses (`dto/response`)

| Record | Fields | Used by |
|---|---|---|
| `InventoryResponse` | `productId`, `vendorId`, `availableQuantity`, `reservedQuantity`, `lowStockThreshold`, `lowStock` (bool, `available <= threshold`), `updatedAt` | `/api/inventory` list and get, for both scopes (same shape for staff and shop owners) |
| `StockMovementResponse` | `id`, `productId`, `type`, `quantityDelta`, `reservedDelta`, `availableAfter`, `reservedAfter`, `referenceType`, `referenceId`, `note`, `performedBy`, `createdAt` | Movement endpoints |
| `InventoryDto` | `productId`, `vendorId`, `availableQuantity`, `reservedQuantity`, `lowStockThreshold` | Internal create (contract §5.4) |
| `AvailabilityDto` | `productId`, `availableQuantity`, `inStock` (`available > 0`) | Internal availability |
| `ReservationDto` | `reservationId`, `orderId`, `status`, `expiresAt`, `items: ReservationItemDto[]` | Internal reservations |
| `ReservationItemDto` | `productId`, `quantity` | inside `ReservationDto` |
| `StockReturnResponse` | `orderId`, `returnedItems` (int) | Internal returns |
| `UnavailableItemDto` | `productId`, `requested`, `available` | `unavailableItems` property of `409 INSUFFICIENT_STOCK` |

### 2.3 Client DTOs (`client/dto`)

| Record | Fields | Remote endpoint |
|---|---|---|
| `VendorSummaryDto` | `id`, `userId`, `storeName`, `status` | `GET /internal/vendors/by-user/{userId}` |
| `NotificationRequestDto` | `recipientType`, `recipientId`, `type`, `title`, `message`, `channels`, `referenceType`, `referenceId` | `POST /internal/notifications` |

Client DTOs are local copies. Never import classes from another service.

## 3. Exceptions

All extend `ShopException` (the service's `exception` package) and are rendered as RFC 9457 Problem Details by `GlobalExceptionHandler`.

| Exception | Code | HTTP | Thrown when |
|---|---|---|---|
| `InventoryNotFoundException` | `INVENTORY_NOT_FOUND` | 404 | No record for product, or record belongs to another vendor |
| `InventoryAlreadyExistsException` | `INVENTORY_ALREADY_EXISTS` | 409 | Create for a product that already has a record (also on `DuplicateKeyException` of `uk_inventory_items_product`) |
| `InsufficientStockException` | `INSUFFICIENT_STOCK` | 409 | Reserve cannot hold every item. Carries `unavailableItems` (added as a ProblemDetail property) |
| `InvalidStockAdjustmentException` | `INVALID_STOCK_ADJUSTMENT` | 400 | Adjust to the current value, or restock would push available above `max-stock-per-product` |
| `ReservationNotFoundException` | `RESERVATION_NOT_FOUND` | 404 | Unknown `reservationId`; returns for an `orderId` without reservation |
| `ReservationNotActiveException` | `RESERVATION_NOT_ACTIVE` | 409 | Commit on `RELEASED`/`EXPIRED`; release on `COMMITTED`; returns when the reservation is not `COMMITTED` |
| `VendorNotActiveException` | `VENDOR_NOT_ACTIVE` | 403 | Caller's vendor is not `APPROVED` or has no vendor profile |
| `DownstreamUnavailableException` (common) | `DOWNSTREAM_UNAVAILABLE` | 503 | vendor-service down / circuit open (own-store callers of `/api/inventory`) |
| `DownstreamTimeoutException` (common) | `DOWNSTREAM_TIMEOUT` | 504 | vendor-service timed out after retries |
| Bean Validation (common handler) | `VALIDATION_FAILED` | 400 | Request DTO constraint violation, `from > to`, duplicate productIds |

Unexpected states (e.g. commit finds `reserved_quantity < q`, which the invariants make impossible) throw `IllegalStateException` → `500 INTERNAL_ERROR` and an `ERROR` log with `reservationId` and `productId`.

## 4. Mappers

| Mapper | Responsibility |
|---|---|
| `InventoryMapper` | `InventoryItem` → `InventoryResponse` (computes `lowStock = available <= threshold` in Java, so a freshly read row and the generated column always agree), → `InventoryDto`, → `AvailabilityDto` (`inStock = available > 0`) |
| `ReservationMapper` | `StockReservation` + its `ReservationItem`s (sorted by `productId`) → `ReservationDto` (`reservationId` = entity `id`) |
| `StockMovementMapper` | `StockMovement` → `StockMovementResponse` |
| (static) `NotificationFactory` in `LowStockService` | Builds the `LOW_STOCK` `NotificationRequestDto` |

Mappers are stateless static methods; they never call repositories or clients.
