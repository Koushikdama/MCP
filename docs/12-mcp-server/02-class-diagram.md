# 12.02 — Class Diagram

mcp-server has no controller/service/repository layers. Its layers are **transport & security → tools → support (guard, formatter, error mapper) → gateway client**.

## 1. Layered class diagram

```mermaid
classDiagram
    direction TB

    class McpServerApplication {
        +main(String[] args) void
    }

    class McpSecurityConfig {
        +securityWebFilterChain(ServerHttpSecurity http) SecurityWebFilterChain
        +jwtDecoder(ShopSecurityProperties props) ReactiveJwtDecoder
        +authenticationEntryPoint() ServerAuthenticationEntryPoint
    }
    class OriginValidationFilter {
        -Set~String~ allowedOrigins
        +filter(ServerWebExchange ex, WebFilterChain chain) Mono~Void~
    }

    class ToolRegistrationConfig {
        +transportProvider(ObjectMapper om) WebFluxStreamableServerTransportProvider
        +mcpRouter(WebFluxStreamableServerTransportProvider t) RouterFunction~ServerResponse~
        -extractContext(ServerRequest req) McpTransportContext
    }

    class RequestContextExtractor {
        -ReactiveJwtDecoder jwtDecoder
        +extract(McpTransportContext tc) Mono~ToolCallContext~
    }
    class ToolCallContext {
        <<record>>
        +String bearerToken
        +String userId
        +String firstName
        +Set~String~ roles
        +Set~String~ permissions
        +String chatMessageId
        +String correlationId
        +hasRole(String role) boolean
        +hasPermission(String permission) boolean
        +toString() String
    }

    class CatalogTools {
        +searchProducts(McpAsyncRequestContext c, String query, String categoryId, BigDecimal minPrice, BigDecimal maxPrice, String sort, Integer page, Integer size) Mono~CallToolResult~
        +getProductDetails(McpAsyncRequestContext c, String productId) Mono~CallToolResult~
        +listCategories(McpAsyncRequestContext c) Mono~CallToolResult~
    }
    class AccountTools {
        +getMyProfile(McpAsyncRequestContext c) Mono~CallToolResult~
        +listMyAddresses(McpAsyncRequestContext c) Mono~CallToolResult~
        +getMyVendorStatus(McpAsyncRequestContext c) Mono~CallToolResult~
        +applyAsVendor(McpAsyncRequestContext c, ApplyVendorInput in, Boolean confirm) Mono~CallToolResult~
    }
    class CartTools {
        +viewCart(McpAsyncRequestContext c) Mono~CallToolResult~
        +addToCart(McpAsyncRequestContext c, String productId, Integer quantity) Mono~CallToolResult~
        +updateCartItem(McpAsyncRequestContext c, String productId, Integer quantity) Mono~CallToolResult~
        +removeFromCart(McpAsyncRequestContext c, String productId) Mono~CallToolResult~
        +clearCart(McpAsyncRequestContext c, Boolean confirm) Mono~CallToolResult~
    }
    class OrderTools {
        +checkout(McpAsyncRequestContext c, String addressId, String note, Boolean confirm) Mono~CallToolResult~
        +payOrder(McpAsyncRequestContext c, String orderId, String method, String cardToken, String upiId, Boolean confirm) Mono~CallToolResult~
        +listMyOrders(McpAsyncRequestContext c, String status, Integer page) Mono~CallToolResult~
        +getOrderDetails(McpAsyncRequestContext c, String orderId) Mono~CallToolResult~
        +cancelOrder(McpAsyncRequestContext c, String orderId, String reason, Boolean confirm) Mono~CallToolResult~
    }
    class NotificationTools {
        +listMyNotifications(McpAsyncRequestContext c, Boolean unreadOnly) Mono~CallToolResult~
    }
    class VendorTools {
        +listMyProducts(McpAsyncRequestContext c, String status, String query, Integer page) Mono~CallToolResult~
        +getInventory(McpAsyncRequestContext c, Boolean lowStockOnly, Integer page) Mono~CallToolResult~
        +restockProduct(McpAsyncRequestContext c, String productId, Integer quantity, String note, Boolean confirm) Mono~CallToolResult~
        +listMyOrders(McpAsyncRequestContext c, String fulfilmentStatus, Integer page) Mono~CallToolResult~
        +shipOrderItem(McpAsyncRequestContext c, String orderId, String itemId, String carrier, String trackingNumber, Boolean confirm) Mono~CallToolResult~
    }
    class AdminTools {
        +listUsers(McpAsyncRequestContext c, String search, String role, String status, Integer page) Mono~CallToolResult~
        +getUser(McpAsyncRequestContext c, String userId) Mono~CallToolResult~
        +setUserStatus(McpAsyncRequestContext c, String userId, String status, String reason, Boolean confirm) Mono~CallToolResult~
        +listVendorApplications(McpAsyncRequestContext c, String status, Integer page) Mono~CallToolResult~
        +approveVendor(McpAsyncRequestContext c, String vendorId, Boolean confirm) Mono~CallToolResult~
        +rejectVendor(McpAsyncRequestContext c, String vendorId, String reason, Boolean confirm) Mono~CallToolResult~
        +listOrders(McpAsyncRequestContext c, String status, LocalDate from, LocalDate to, Integer page) Mono~CallToolResult~
        +markOrderDelivered(McpAsyncRequestContext c, String orderId, Boolean confirm) Mono~CallToolResult~
        +lowStockReport(McpAsyncRequestContext c) Mono~CallToolResult~
    }
    class RoleTools {
        +listRoles(McpAsyncRequestContext c, String type, String search, Integer page) Mono~CallToolResult~
        +listPermissions(McpAsyncRequestContext c) Mono~CallToolResult~
        +createRole(McpAsyncRequestContext c, String name, String description, List~String~ permissions, Boolean confirm) Mono~CallToolResult~
        +updateRolePermissions(McpAsyncRequestContext c, String roleId, List~String~ permissions, String description, Boolean confirm) Mono~CallToolResult~
        +assignRole(McpAsyncRequestContext c, String userId, String role, String action, Boolean confirm) Mono~CallToolResult~
        -previewCreate(ToolCallContext ctx, CreateRoleBody body) Mono~Preview~
        -previewUpdate(ToolCallContext ctx, String roleId, List~String~ permissions) Mono~Preview~
        -previewAssign(ToolCallContext ctx, String userId, String role, String action) Mono~Preview~
    }

    class ToolPolicy {
        <<enumeration>>
        SEARCH_PRODUCTS
        CHECKOUT
        PAY_ORDER
        ADMIN_LIST_USERS
        ADMIN_ASSIGN_ROLE
        OTHER_32_TOOLS
        +String toolName
        +boolean destructive
    }
    class ToolAccessRules {
        <<shopmcp-common>>
        -Map~String,ToolRequirement~ RULES
        +requirementFor(String toolName)$ Optional~ToolRequirement~
        +isAllowed(String toolName, Set~String~ roles, Set~String~ permissions)$ boolean
        +toolsUnlockedBy(Permission p)$ Set~String~
    }
    class ToolRequirement {
        <<interface>>
        +isSatisfiedBy(Set~String~ roles, Set~String~ permissions) boolean
        +describe() String
    }
    class Permission {
        <<enumeration>>
        USERS_READ
        USERS_MANAGE
        ORDERS_READ
        OTHER_8_PERMISSIONS
        +String value
        +String description
    }
    class ToolGuard {
        +check(ToolPolicy p, ToolCallContext ctx) Mono~Void~
        +requireConfirmation(ToolPolicy p, Boolean confirm, Supplier~Mono~Preview~~ preview) Mono~Void~
        +requireUuid(String field, String value) Mono~Void~
        +requireRange(String field, Integer v, int min, int max) Mono~Void~
        +requireOneOf(String field, String v, Class~Enum~ e) Mono~Void~
    }
    class ToolErrorMapper {
        +map(Throwable t) ToolError
        -fromProblem(GatewayException e) ToolError
        -hintFor(String code, ToolPolicy p) String
    }
    class ToolResultFormatter {
        -ObjectMapper mapper
        -int maxListItems
        -int maxTextChars
        +success(Object summary) CallToolResult
        +error(ToolError e) CallToolResult
        +page(PageDto~T~ p, Function fn) ListSummary~R~
        +maskPhone(String phone) String
    }
    class IdempotencyKeyFactory {
        -NameBasedGenerator generator
        +forTool(ToolCallContext ctx, String tool, String orderId) String
        -fallbackName(ToolCallContext ctx, String tool, String orderId, String argsJson) String
    }

    class GatewayClient {
        -WebClient webClient
        +get(String path, QueryParams query, Class~T~ type, ToolCallContext ctx) Mono~T~
        +get(String path, QueryParams query, ParameterizedTypeReference~T~ type, ToolCallContext ctx) Mono~T~
        +post(String path, Object body, Class~T~ type, ToolCallContext ctx, String idempotencyKey) Mono~T~
        +patch(String path, Object body, Class~T~ type, ToolCallContext ctx) Mono~T~
        +delete(String path, ToolCallContext ctx) Mono~Void~
    }
    class GatewayClientConfig {
        +gatewayWebClient(McpServerProperties p, WebClientBuilder plain, WebClientBuilder loadBalanced) WebClient
    }
    class GatewayException {
        +int status
        +ProblemDto problem
        +Duration retryAfter
    }
    class ToolRejectedException {
        +ToolError error
    }
    class ToolError {
        <<record>>
        +String code
        +String message
        +String hint
        +boolean retryable
        +Map details
        +String correlationId
    }

    McpServerApplication ..> ToolRegistrationConfig
    McpSecurityConfig --> OriginValidationFilter
    ToolRegistrationConfig ..> RequestContextExtractor : transport context keys

    CatalogTools --> ToolGuard
    AccountTools --> ToolGuard
    CartTools --> ToolGuard
    OrderTools --> ToolGuard
    NotificationTools --> ToolGuard
    VendorTools --> ToolGuard
    AdminTools --> ToolGuard
    RoleTools --> ToolGuard
    OrderTools --> IdempotencyKeyFactory

    CatalogTools --> GatewayClient
    AccountTools --> GatewayClient
    CartTools --> GatewayClient
    OrderTools --> GatewayClient
    NotificationTools --> GatewayClient
    VendorTools --> GatewayClient
    AdminTools --> GatewayClient
    RoleTools --> GatewayClient
    RoleTools ..> ToolAccessRules : chatTools per permission

    CatalogTools --> RequestContextExtractor
    OrderTools --> RequestContextExtractor
    AdminTools --> RequestContextExtractor
    CatalogTools --> ToolResultFormatter
    OrderTools --> ToolResultFormatter
    AdminTools --> ToolResultFormatter
    OrderTools --> ToolErrorMapper

    ToolGuard --> ToolPolicy
    ToolGuard --> ToolAccessRules : requirementFor(tool)
    ToolAccessRules --> ToolRequirement
    ToolRequirement ..> Permission
    ToolGuard ..> ToolRejectedException : throws
    RequestContextExtractor ..> ToolCallContext : creates
    GatewayClient ..> GatewayException : throws
    GatewayClientConfig ..> GatewayClient : provides WebClient
    ToolErrorMapper ..> ToolError : creates
    ToolErrorMapper ..> GatewayException : reads
    ToolResultFormatter ..> ToolError : formats
```

(All eight tool classes use `RequestContextExtractor`, `ToolResultFormatter` and `ToolErrorMapper`. Only some arrows are drawn, to keep the diagram readable. `ToolAccessRules`, `ToolRequirement` and `Permission` live in **shopmcp-common** and are shared with mcp-chat-client.)

## 2. Class responsibilities

| Class | Responsibility | Key notes |
|---|---|---|
| `McpServerApplication` | Boot entry point | Calls `Hooks.enableAutomaticContextPropagation()` so MDC (`correlationId`, `userId`) follows the reactive chain |
| `McpSecurityConfig` | `SecurityWebFilterChain`: `/actuator/health/**`, `/actuator/info` → permitAll. `/actuator/prometheus` → permitAll locally, internal network in prod. **`/mcp` and `/mcp/**` → authenticated**. Everything else → `denyAll`. JWT resource server with `JwtRoleConverter` + issuer/audience validators. Entry point writes a `401` ProblemDetail (`TOKEN_EXPIRED` when the `JwtValidationException` mentions `exp`, else `UNAUTHORIZED`) + `WWW-Authenticate: Bearer` | CSRF, basic auth and form login disabled. No sessions |
| `OriginValidationFilter` | If an `Origin` header is present and not in `allowed-origins` → `403` (MCP spec: prevents DNS rebinding from a browser). No `Origin` → pass | Ordered before the security filter |
| `ToolRegistrationConfig` | Declares the `WebFluxStreamableServerTransportProvider` with a **`contextExtractor`** that copies `Authorization`, `X-Chat-Message-Id`, `X-Correlation-Id` (generated UUID if absent) into `McpTransportContext`. Exposes its `RouterFunction` at `/mcp`. Registers optional resources/prompts | ⚠️ VERIFY whether defining your own transport bean makes the Boot auto‑config back off, and whether you must expose `getRouterFunction()` yourself (snippet in §5) |
| `RequestContextExtractor` | Reads the raw header from the transport context, strips `Bearer `, **decodes it again** with the same `ReactiveJwtDecoder` (local signature check against the cached JWKS, sub‑millisecond), builds `ToolCallContext` (`sub`, `name` → first name, `roles`, `permissions`; a missing `permissions` claim → empty set) | Decoding again means an expiry that happens *between* the HTTP filter and the tool is caught → `TOKEN_EXPIRED` tool error. It also means the tool never trusts unverified claims |
| `ToolCallContext` | Per‑call immutable context | `toString()` masks the token (`Bearer eyJ…(redacted)`). Never serialised |
| `*Tools` | One `@McpTool` method per tool. `AdminTools` = the 9 permission‑based admin tools. `RoleTools` = the 5 role‑management tools (`ADMIN` only), with local pre‑checks (role name pattern, reserved names, `Permission` enum membership, self‑revoke of `ADMIN`) and read‑only previews. Pattern: extract context → guard → (preview) → gateway → format. `onErrorResume` → tool error. **Never throws** to the SDK | Methods return `Mono<CallToolResult>` (ASYNC server). Sync methods would be ignored on an ASYNC server (verified Spring AI 2.0.1 behaviour) |
| `ToolPolicy` | Enum: tool name → destructive flag (drives `requireConfirmation` and the `destructiveHint`). **No access data**: that lives in `ToolAccessRules` | Unit test: every `@McpTool` name has a `ToolPolicy` constant **and** a `ToolAccessRules` entry |
| `ToolAccessRules` *(shopmcp-common)* | Static map tool name → `ToolRequirement` (`AnyUser`, `SystemRole(VENDOR/ADMIN)`, `HasPermission(Permission)`). `isAllowed` returns `false` for unknown tools. `toolsUnlockedBy(Permission)` feeds `admin_list_permissions.chatTools` and the chat system prompt | Same class in mcp-chat-client (layer 1) and here (layer 2), so the two layers can't drift. Catalog [§2.1](01-tools-catalog.md#21-toolaccessrules-shared-in-shopmcp-common) |
| `Permission` *(shopmcp-common)* | The 11 catalog permissions (`value` = `users:read` …, `description`) | Also used by `RoleTools` to validate permission names locally |
| `ToolGuard` | `check`: `ToolAccessRules.requirementFor(p.toolName())` → absent or `!isSatisfiedBy(ctx.roles(), ctx.permissions())` → `TOOL_FORBIDDEN` with `details.required` (`requirement.describe()`), WARN log + `mcp_tool_forbidden_total`. Always called **first**. Then `confirm` check (builds preview lazily, only when `confirm != true`) and input validation helpers | Returns `Mono.error(new ToolRejectedException(ToolError))` |
| `ToolErrorMapper` | `GatewayException` → `ToolError` using the table in [01-tools-catalog §4](01-tools-catalog.md#4-error-mapping-gateway--tool-error). `TimeoutException`, `WebClientRequestException` (connect), `CallNotPermittedException` (circuit open) → `DOWNSTREAM_*`. Anything else → `INTERNAL_ERROR` (logged at ERROR with stack trace, never returned) | Passes `errors[]` and `unavailableItems` through as `details` |
| `ToolResultFormatter` | Builds compact JSON text content. Enforces ≤ 10 items and the 6,000‑char cap, masks phones and GSTINs | `CallToolResult.builder().addTextContent(json).isError(false).build()` ⚠️ VERIFY builder method names |
| `IdempotencyKeyFactory` | UUIDv5 from `userId:chatMessageId:tool:orderId`. Fallback name when there's no message id | JUG `Generators.nameBasedGenerator(UUID ns)` |
| `GatewayClient` | WebClient wrapper: sets `Authorization` (from context), `X-Correlation-Id`, `Idempotency-Key` (when given), `Accept: application/json`. Timeouts (read 5 s / write 10 s), retry policy, circuit breaker `gateway`. Non‑2xx → reads body as `ProblemDto` → `GatewayException(status, problem, Retry-After)` | Does **not** send `X-Internal-Token` or `X-User-Id`. Logs method, path template, status, duration. Never logs headers |
| `GatewayClientConfig` | Builds the WebClient. `lb://` base URL → `@LoadBalanced` builder; `http(s)://` → plain builder. Connect timeout 1 s | Both builders are local beans, not the shopmcp-common internal one |

## 3. DTO catalog

### 3.1 Context and errors

| Record | Fields |
|---|---|
| `ToolCallContext` | `String bearerToken`, `String userId`, `String firstName`, `Set<String> roles` (system + custom names, e.g. `USER`, `SUPPORT_AGENT`), `Set<String> permissions` (JWT `permissions` claim), `String chatMessageId` (nullable), `String correlationId` |
| `ToolError` | `String code`, `String message`, `String hint`, `boolean retryable`, `Map<String,Object> details` (nullable), `String correlationId` |
| `Preview` | `String action`, `Map<String,Object> fields`. Serialised flat into `details.preview` |
| `ProblemDto` (client) | `String type`, `String title`, `int status`, `String detail`, `String code`, `String correlationId`, `List<FieldErrorDto> errors`, `List<UnavailableItemDto> unavailableItems` |

### 3.2 Tool inputs (only where a record helps; most tools take flat `@McpToolParam` args)

| Record | Fields & validation (enforced by `ToolGuard`) |
|---|---|
| `ApplyVendorInput` | `storeName` 3–80, `description` ≤ 1000, `gstin` GSTIN regex (trim + upper), `businessEmail` email ≤ 254, `businessPhone` `^\+91[6-9]\d{9}$`, `pickupAddress` (`PickupAddressInput`) |
| `PickupAddressInput` | `line1` ≤ 120 required, `line2` ≤ 120, `city` ≤ 60 required, `state` ≤ 60 required, `postalCode` `^[1-9]\d{5}$` required |
| *(role tools, flat args)* | `name` `^[A-Z][A-Z0-9_]{2,39}$` not reserved, `description` 3–200, `permissions` 1–11 distinct `Permission` values, `role` same pattern and not `USER`/`VENDOR` for assignment, `action` `GRANT`/`REVOKE` |

### 3.3 Gateway request bodies (client side, `client/dto`)

| Record | Fields | Endpoint |
|---|---|---|
| `AddCartItemBody` | `productId`, `quantity` | `POST /api/v1/cart/items` |
| `UpdateCartItemBody` | `quantity` | `PATCH /api/v1/cart/items/{productId}` |
| `CheckoutBody` | `addressId`, `note` | `POST /api/v1/orders/checkout` |
| `PayOrderBody` | `method`, `cardToken`, `upiId` | `POST /api/v1/orders/{id}/pay` |
| `CancelOrderBody` | `reason` | `POST /api/v1/orders/{id}/cancel` |
| `ApplyVendorBody` | as `ApplyVendorInput` | `POST /api/v1/vendors/apply` |
| `RestockBody` | `quantity`, `note` | `POST /api/v1/vendor/inventory/{productId}/restock` |
| `ShipItemBody` | `carrier`, `trackingNumber` | `POST /api/v1/vendor/orders/{o}/items/{i}/ship` |
| `UserStatusBody` | `status`, `reason` | `PATCH /api/v1/admin/users/{id}/status` |
| `VendorReasonBody` | `reason` | `POST /api/v1/admin/vendors/{id}/reject` |
| `CreateRoleBody` | `name`, `description`, `permissions` | `POST /api/v1/admin/roles` |
| `UpdateRoleBody` | `description`, `permissions` (full replacement) | `PUT /api/v1/admin/roles/{roleId}` |
| `AssignRoleBody` | `role`, `action` | `PATCH /api/v1/admin/users/{userId}/roles` |

### 3.4 Gateway response DTOs (client side, tolerant: `@JsonIgnoreProperties(ignoreUnknown = true)`)

`PageDto<T>` (= `PageResponse` shape), `ProductDto`, `CategoryDto`, `UserMeDto`, `AddressDto`, `CartDto`/`CartLineDto` (public enriched cart), `OrderDto`/`OrderItemDto`, `PaymentDto`, `NotificationDto`, `UnreadCountDto`, `VendorMeDto`, `VendorAdminDto`, `InventoryDto`, `VendorOrderDto`, `AdminUserDto`, `RoleDto`, `PermissionDto`. Each declares **only the fields the formatter uses**, so additive changes in services never break the MCP server.

### 3.5 Tool outputs (`tool/dto`)

`ListSummary<T>(int total, int page, boolean hasMore, List<T> items, Boolean truncated)`, `ProductSummary`, `ProductDetail`, `CartView`, `CartLineView`, `OrderSummary`, `OrderView`, `OrderItemView`, `PaymentView`, `CheckoutResult`, `PaymentResult`, `NotificationView`, `VendorStatusView`, `InventoryView`, `VendorOrderView`, `AdminUserView`, `VendorApplicationView`, `RoleView`, `PermissionView` (adds `chatTools`), `RoleChangeResult`, `RoleAssignmentResult`. Shapes are exactly the JSON examples in the catalog.

## 4. Error → tool code table

mcp-server returns **no HTTP errors from tools**. Only the transport layer does (§ [03-api-endpoints](03-api-endpoints.md)).

| Exception / condition | Where raised | Tool `code` | HTTP (transport) |
|---|---|---|---|
| Missing/invalid JWT on `/mcp` | Security filter | — | **401** `UNAUTHORIZED` |
| Expired JWT on `/mcp` | Security filter | — | **401** `TOKEN_EXPIRED` |
| Disallowed `Origin` | `OriginValidationFilter` | — | **403** `FORBIDDEN` |
| JWT expired between filter and tool | `RequestContextExtractor` | `TOKEN_EXPIRED` | 200 (tool result) |
| `ToolRejectedException` (access: role or permission missing, unknown tool) | `ToolGuard.check` | `TOOL_FORBIDDEN` | 200 |
| `ToolRejectedException` (role‑tool pre‑check) | `RoleTools` | `RESERVED_ROLE_NAME` / `INVALID_PERMISSION` / `ROLE_NOT_ASSIGNABLE` / `CANNOT_MODIFY_SELF` | 200 |
| `ToolRejectedException` (confirm) | `ToolGuard.requireConfirmation` | `CONFIRMATION_REQUIRED` | 200 |
| `ToolRejectedException` (input) | `ToolGuard.require*` | `VALIDATION_FAILED` | 200 |
| `GatewayException` | `GatewayClient` | gateway `code` (catalog §4) | 200 |
| `TimeoutException` | WebClient `.timeout()` | `DOWNSTREAM_TIMEOUT` | 200 |
| `WebClientRequestException` / `CallNotPermittedException` | WebClient / Resilience4j | `DOWNSTREAM_UNAVAILABLE` | 200 |
| Any other `Throwable` | anywhere | `INTERNAL_ERROR` | 200 |
| Unknown tool name / malformed JSON‑RPC | MCP SDK | JSON‑RPC error (`-32602` / `-32600`) | 200 / 400 per SDK |

## 5. Mapper / formatter responsibilities and key snippets

### 5.1 Transport context extraction (`ToolRegistrationConfig`)

```java
@Bean
WebFluxStreamableServerTransportProvider transportProvider(ObjectMapper objectMapper) {
    return WebFluxStreamableServerTransportProvider.builder()
        // .objectMapper(...) / .messageEndpoint("/mcp")   ⚠️ VERIFY builder options in your version
        .contextExtractor(request -> {
            Map<String, Object> values = new HashMap<>();      // Map.of() would NPE on missing headers
            putIfPresent(values, "authorization", request.headers().firstHeader(HttpHeaders.AUTHORIZATION));
            putIfPresent(values, "chatMessageId", request.headers().firstHeader("X-Chat-Message-Id"));
            String cid = request.headers().firstHeader("X-Correlation-Id");
            values.put("correlationId", cid != null ? cid : UUID.randomUUID().toString());
            return McpTransportContext.create(values);
        })
        .build();
}

@Bean
RouterFunction<?> mcpRouterFunction(WebFluxStreamableServerTransportProvider transport) {
    return transport.getRouterFunction();                      // ⚠️ VERIFY: needed only if auto-config backs off
}
```
The pattern (builder + `contextExtractor` + `McpTransportContext.create(Map)`) is shown in the Spring AI 2.x MCP server docs. The tool reads the values with `requestContext.transportContext().get("authorization")`.

> **Fallback if your version has no `contextExtractor`:** a `WebFilter` copies the headers into the Reactor `Context` (`contextWrite`), and `RequestContextExtractor` reads them with `Mono.deferContextual`. This works only if the SDK subscribes to the tool's `Mono` inside the HTTP request's reactive chain. Test it with the Inspector before you rely on it. As a last resort, use `@Tool` methods + `MethodToolCallbackProvider` and `McpToolUtils.getMcpExchange(toolContext)` to reach the exchange (⚠️ VERIFY header access there).

### 5.2 `ToolResultFormatter` rules
1. Map client DTO → tool output record (only the fields in the catalog examples).
2. Truncate lists to `max-list-items`, set `hasMore = (page+1)*size < total || items.size() > max`.
3. Mask: phone → `+91******3210`, GSTIN → `29ABCDE****F1Z5`, never output emails of other users unless the tool is `admin_*` (which the caller only reaches with the matching permission or `ADMIN`).
4. Serialise with a dedicated `ObjectMapper` (`NON_NULL`, no indentation, `BigDecimal` as plain number, `Instant` as ISO string).
5. If the JSON exceeds `max-text-chars`, drop list items from the end until it fits and set `truncated: true`.

### 5.3 `ToolErrorMapper` rules
1. `GatewayException` with a known `code` → catalog §4 row, `message = problem.detail` (fallback `title`).
2. Unknown code → by status class (4xx → pass the code through with a generic hint, 5xx → `DOWNSTREAM_UNAVAILABLE`).
3. `retryable` from the table. `Retry-After` is copied into the hint for 429/503.
4. `correlationId` = problem's `correlationId` if present, else the context's.
