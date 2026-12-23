# Cart Service — Class Diagram

## 1. Layered class diagram

```mermaid
classDiagram
    direction LR

    class CartController {
        <<RestController>>
        +getCart() Mono~CartResponse~
        +addItem(AddCartItemRequest req) Mono~CartResponse~
        +updateItem(String productId, UpdateCartItemRequest req) Mono~CartResponse~
        +removeItem(String productId) Mono~ResponseEntity~Void~~
        +clear() Mono~ResponseEntity~Void~~
    }
    class InternalCartController {
        <<RestController>>
        +getRawCart(String userId) Mono~CartDto~
        +clearCart(String userId) Mono~ResponseEntity~Void~~
    }

    class CartService {
        <<Service>>
        +addItem(String userId, AddCartItemRequest req) Mono~Void~
        +updateItem(String userId, String productId, int quantity) Mono~Void~
        +removeItem(String userId, String productId) Mono~Void~
        +clear(String userId) Mono~Void~
        +getRaw(String userId) Mono~CartDto~
    }
    class CartViewService {
        <<Service>>
        +view(String userId) Mono~CartResponse~
    }

    class CartRepository {
        <<ReactiveCrudRepository>>
        +findByUserId(String userId) Mono~Cart~
        +lockByUserId(String userId) Mono~String~
        +touch(String cartId, Instant now) Mono~Integer~
        +deleteByUserId(String userId) Mono~Integer~
    }
    class CartItemRepository {
        <<ReactiveCrudRepository>>
        +findByCartIdOrderByAddedAt(String cartId) Flux~CartItem~
        +findByCartIdAndProductId(String cartId, String productId) Mono~CartItem~
        +countByCartId(String cartId) Mono~Long~
        +incrementQuantity(String cartId, String productId, int delta, int max, Instant now) Mono~Integer~
        +setQuantity(String cartId, String productId, int qty, Instant now) Mono~Integer~
        +deleteByCartIdAndProductId(String cartId, String productId) Mono~Integer~
    }

    class ProductClient {
        <<Component>>
        +findByIds(Collection~String~ productIds) Flux~ProductSnapshotDto~
    }
    class InventoryClient {
        <<Component>>
        +availability(Collection~String~ productIds) Flux~AvailabilityDto~
    }

    class CartMapper {
        +toDto(String userId, List~CartItem~ items)$ CartDto
    }
    class CartViewAssembler {
        <<Component>>
        +assemble(Cart cart, List~CartItem~ items, Map products, Optional availability) CartResponse
        +empty()$ CartResponse
    }

    class Cart {
        -String id
        -String userId
        -Instant createdAt
        -Instant updatedAt
    }
    class CartItem {
        -String id
        -String cartId
        -String productId
        -int quantity
        -Instant addedAt
        -Instant updatedAt
    }
    Cart "1" *-- "0..50" CartItem

    class CartResponse {
        <<record>>
        List~CartItemResponse~ items
        int itemCount
        int totalQuantity
        BigDecimal subtotal
        String currency
        boolean hasIssues
        Instant updatedAt
    }
    class CartItemResponse {
        <<record>>
        String productId
        String name
        String sku
        String primaryImageUrl
        BigDecimal unitPrice
        String currency
        int quantity
        BigDecimal lineTotal
        Boolean purchasable
        Integer availableQuantity
        Boolean inStock
        List~CartItemIssue~ issues
    }
    class CartItemIssue {
        <<enumeration>>
        OUT_OF_STOCK
        QUANTITY_EXCEEDS_STOCK
        NOT_PURCHASABLE
        PRODUCT_REMOVED
    }
    CartResponse *-- CartItemResponse
    CartItemResponse --> CartItemIssue

    class ShopException {
        <<abstract common>>
        String code
        HttpStatus status
    }
    ShopException <|-- CartItemNotFoundException
    ShopException <|-- CartLimitReachedException
    ShopException <|-- MaxQuantityExceededException
    ShopException <|-- ProductNotFoundException
    ShopException <|-- ProductNotPurchasableException
    ShopException <|-- InsufficientStockException

    CartController --> CartService
    CartController --> CartViewService
    InternalCartController --> CartService
    CartService --> CartRepository
    CartService --> CartItemRepository
    CartService --> ProductClient
    CartService --> InventoryClient
    CartService --> CartMapper
    CartViewService --> CartRepository
    CartViewService --> CartItemRepository
    CartViewService --> ProductClient
    CartViewService --> InventoryClient
    CartViewService --> CartViewAssembler
    CartRepository ..> Cart
    CartItemRepository ..> CartItem
```

> `CartViewAssembler.assemble` receives `Map<String, ProductSnapshotDto>` and `Optional<Map<String, AvailabilityDto>>` (`Optional.empty()` = inventory unavailable). Generic maps are written without type arguments in the diagram because Mermaid does not support commas inside generics.

### 1.1 How the controller composes service calls

| Endpoint | Controller code (sketch) |
|---|---|
| `GET /cart` | `currentUser.flatMap(u -> cartViewService.view(u.userId()))` |
| `POST /cart/items` | `cartService.addItem(uid, req).then(cartViewService.view(uid))` → `200` |
| `PATCH /cart/items/{productId}` | `cartService.updateItem(uid, productId, req.quantity()).then(cartViewService.view(uid))` → `200` |
| `DELETE /cart/items/{productId}` | `cartService.removeItem(uid, productId).thenReturn(ResponseEntity.noContent().build())` |
| `DELETE /cart` | `cartService.clear(uid).thenReturn(ResponseEntity.noContent().build())` |

`userId` always comes from `CurrentUserResolver` (`X-User-Id`, set by the gateway from the token's `sub`), never from the request body or path.

### 1.1a Caller identity (`security/`)

The service validates no token. The api-gateway authenticates and authorises every request, strips client-sent `X-User-*` headers and sets them from the verified token; `GatewayUserFilter` only reads them.

```mermaid
classDiagram
    direction LR
    class GatewayUserFilter {
        <<WebFilter, order HIGHEST_PRECEDENCE+20>>
        +filter(ServerWebExchange exchange, WebFilterChain chain) Mono~Void~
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
    class GatewayPermissions {
        +withPermissions(Context ctx, Set permissions)$ Context
        +current()$ Mono~Set~
    }
    class CurrentUser {
        <<record>>
        String userId
        String email
        String name
        Set~String~ roles
        Set~String~ permissions
    }
    class CurrentUserResolver {
        +currentUser() Mono~CurrentUser~
        +optionalCurrentUser() Mono~CurrentUser~
        +currentUserId() Mono~String~
        +permissions() Mono~Set~
    }
    class SecurityConfig {
        <<anyExchange permitAll>>
        +securityWebFilterChain(ServerHttpSecurity http, ShopSecurity shopSecurity) SecurityWebFilterChain
    }
    GatewayUserFilter ..> GatewayHeaders
    GatewayUserFilter ..> GatewayAuthentication : X-User-Id present
    GatewayUserFilter ..> GatewayPermissions
    GatewayAuthentication --> CurrentUser
    CurrentUserResolver ..> GatewayAuthentication
    CurrentUserResolver ..> GatewayPermissions
```

- `X-User-Id` present → `CurrentUser(userId, email, name, roles, permissions)` with email and name URL-decoded, roles and permissions split on `,`; `GatewayAuthentication` grants `ROLE_<role>` authorities and is put in the reactive security context.
- No `X-User-Id` → anonymous. `CurrentUserResolver.currentUser()` → `401 UNAUTHORIZED` (every `/api/cart/**` endpoint needs it).
- `X-User-Permissions` is always copied into the Reactor context (`GatewayPermissions`), even without `X-User-Id`, so `CurrentUserResolver.permissions()` returns it for an anonymous call too. Cart-service makes no decision on permissions, so this changes nothing in practice.
- `InternalWebClientFactory` (client package) adds `X-Correlation-Id` and, only when the request has a gateway user, `X-User-Id` to calls to product-service and inventory-service. No internal token is sent.

### 1.2 Transaction boundaries

| Method | Transaction | Notes |
|---|---|---|
| `CartService.addItem` | Downstream checks **first, outside any tx**; then `@Transactional` write: create cart if absent, `lockByUserId`, re‑check limits, upsert line, `touch` | Never hold a DB lock during an HTTP call |
| `CartService.updateItem` / `removeItem` | `@Transactional` (lock cart → change line → touch) | Increase path does downstream checks before the tx |
| `CartService.clear` | single `DELETE` (cascade) | Idempotent |
| `CartViewService.view` | none (reads) | Product + inventory calls run in parallel |

## 2. DTO catalog

### 2.1 Requests (`dto/request`)

```java
public record AddCartItemRequest(
    @NotBlank @UUID String productId,
    @NotNull @Min(1) @Max(10) Integer quantity        // quantity to ADD to the line
) {}

public record UpdateCartItemRequest(
    @NotNull @Min(1) @Max(10) Integer quantity        // new absolute quantity (use DELETE to remove)
) {}
```

### 2.2 Responses (`dto/response`)

| Record | Fields | Notes |
|---|---|---|
| `CartResponse` | `items: CartItemResponse[]`, `itemCount` (lines), `totalQuantity` (sum of all quantities), `subtotal` (valid lines only, scale 2), `currency` (`INR`), `hasIssues`, `updatedAt` | `updatedAt` omitted for a never‑created cart |
| `CartItemResponse` | `productId`, `name`, `sku`, `primaryImageUrl`, `unitPrice`, `currency`, `quantity`, `lineTotal`, `purchasable`, `availableQuantity`, `inStock`, `issues` | Product fields are `null`/omitted for `PRODUCT_REMOVED`; stock fields `null` when inventory is down |
| `CartItemIssue` | enum `OUT_OF_STOCK`, `QUANTITY_EXCEEDS_STOCK`, `NOT_PURCHASABLE`, `PRODUCT_REMOVED` | Computed, never stored |
| `CartDto` | `userId`, `items: CartLineDto[]` | Internal raw cart (contract §5.5) |
| `CartLineDto` | `productId`, `quantity`, `addedAt` | |
| `UnavailableItemDto` | `productId`, `requested`, `available` | `unavailableItems` property of `409 INSUFFICIENT_STOCK` |

> With `non_null` serialisation, `issues` is always present (empty list `[]`), while `null` stock and product fields are omitted. Clients must treat a missing `availableQuantity` as "unknown".

### 2.3 Client DTOs (`client/dto`)

| Record | Fields | Remote endpoint |
|---|---|---|
| `ProductBatchRequest` | `productIds` (≤ 100) | `POST /internal/products/batch` |
| `ProductSnapshotDto` | `id`, `vendorId`, `sku`, `name`, `price`, `currency`, `status`, `purchasable`, `primaryImageUrl` | response (unknown ids omitted) |
| `AvailabilityRequest` | `productIds` (≤ 100) | `POST /internal/inventory/availability` |
| `AvailabilityDto` | `productId`, `availableQuantity`, `inStock` | response (unknown ids omitted) |

## 3. Exceptions

| Exception | Code | HTTP | Thrown when |
|---|---|---|---|
| `CartItemNotFoundException` | `CART_ITEM_NOT_FOUND` | 404 | PATCH/DELETE of a product that is not in the cart (or no cart) |
| `CartLimitReachedException` | `CART_LIMIT_REACHED` | 409 | Adding a 51st distinct product |
| `MaxQuantityExceededException` | `MAX_QUANTITY_EXCEEDED` | 400 | Existing quantity + added quantity > 10 |
| `ProductNotFoundException` | `PRODUCT_NOT_FOUND` | 404 | Product batch did not return the product (add, or increase of a removed product) |
| `ProductNotPurchasableException` | `PRODUCT_NOT_PURCHASABLE` | 409 | `purchasable = false` (inactive product or suspended vendor) on add / increase |
| `InsufficientStockException` | `INSUFFICIENT_STOCK` | 409 | Requested line total > available. Carries `unavailableItems` |
| `DownstreamUnavailableException` (common) | `DOWNSTREAM_UNAVAILABLE` | 503 | product-service down / circuit open (GET, add, increase) |
| `DownstreamTimeoutException` (common) | `DOWNSTREAM_TIMEOUT` | 504 | product-service timed out after retries |
| Bean Validation (common) | `VALIDATION_FAILED` | 400 | Body constraints (`quantity` outside `1..10`, bad UUID) |

`ProductNotFoundException` and `InsufficientStockException` are cart‑local classes that reuse the registry codes owned by product-service and inventory-service, so clients see one code per meaning across the platform.

Inventory failures never surface as errors: `InventoryClient` errors (`DownstreamUnavailableException`, `DownstreamTimeoutException`) are caught with `onErrorResume` in `CartViewService` / `CartService` and turned into "availability unknown".

## 4. Mappers

| Mapper | Responsibility |
|---|---|
| `CartMapper` | `userId` + `CartItem` list → internal `CartDto` (lines ordered by `addedAt`) |
| `CartViewAssembler` | Builds `CartResponse`: per line, look up the snapshot and availability, compute `unitPrice`, `lineTotal = unitPrice × quantity` (scale 2, `HALF_UP`), `issues`, then `itemCount`, `totalQuantity`, `subtotal`, `hasIssues`. Pure function, unit‑tested without Spring |

### 4.1 Issue rules (implemented in `CartViewAssembler`)

| Condition (evaluated per line) | Issue | Effect |
|---|---|---|
| Product missing from the batch response | `PRODUCT_REMOVED` | Only this issue. `name`, `sku`, `unitPrice`, `lineTotal`, `purchasable` omitted |
| `purchasable == false` | `NOT_PURCHASABLE` | May combine with a stock issue |
| Availability known and `availableQuantity == 0` (or product omitted by inventory) | `OUT_OF_STOCK` | `inStock: false` |
| Availability known and `0 < availableQuantity < quantity` | `QUANTITY_EXCEEDS_STOCK` | `inStock: true` |
| Inventory unavailable | — (no stock issues) | `availableQuantity`, `inStock` omitted |

A line is **valid** when `issues` is empty. `subtotal = Σ lineTotal` of valid lines; `hasIssues = any line has issues`.
