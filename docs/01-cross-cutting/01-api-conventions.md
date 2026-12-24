# 01 — API Conventions

Every service follows these rules. If a service doc conflicts with this file, **this file wins**.

## 1. URL design

| Audience | Prefix | Example | Routed by gateway? |
|---|---|---|---|
| Public, customer and staff | `/api/<resource>` | `GET /api/products`, `GET /api/users` | ✅ |
| Internal (service‑to‑service) | `/internal/<resource>` | `POST /internal/inventory/reservations` | ❌ **blocked (404)** |
| Infrastructure | `/actuator/**`, `/v3/api-docs`, `/swagger-ui.html` | | ❌ (the gateway has its own `/actuator/health` and a Swagger UI that reads each service's docs through `/docs/<service>/v3/api-docs`) |

Rules:
- Plural nouns, kebab‑case: `/order-items`, not `/orderItems`.
- The "current user" is `me`: `/api/users/me`. Never pass your own `userId` in a URL. The service takes it from `X-User-Id`, which the gateway sets from the JWT's `sub`.
- Actions that are not CRUD use a verb sub‑resource with `POST`: `/orders/{id}/cancel`, `/vendors/{id}/approve`.
- **One endpoint per resource, no admin prefix.** Staff and customers call the same URL (`GET /api/orders`). Who may call it is decided only by the gateway's rule table ([02 §5.3](02-authentication-authorization.md#53-gateway-rule-table)); the service then scopes the data by the forwarded permissions (with `orders:read` every order, otherwise the caller's own). Staff‑only actions are sub‑resources of the same resource (`POST /api/orders/{id}/deliver`, `PATCH /api/products/{id}/status`).
- **No role‑specific prefixes either.** A shop owner uses the same resources as everyone else: `POST /api/products` creates a product in the caller's store, `GET /api/products?vendorId=<own id>` lists the caller's products in any status, `GET /api/inventory` lists the caller's stock, and `GET /api/fulfilments` lists the caller's share of each order. These calls need `store:manage`, and the service scopes them to the caller's `APPROVED` vendor.
- A different resource gets its own name, not a role prefix: a vendor's share of an order is a **fulfilment** (`/api/fulfilments`), not `/api/vendor/orders`.
- No version segment in paths: public routes are `/api/<resource>` and internal routes are `/internal/<resource>`. A breaking change is made as a new resource or a new field, never as a `/v2` prefix.

### 1.1 Gateway path ownership (route table)

| Path prefix | Service |
|---|---|
| `/api/auth/**`, `/oauth2/**`, `/.well-known/oauth-authorization-server` | **api-gateway itself** (not routed; it calls user-service `/internal/auth/**`) |
| `/api/users/**`, `/api/roles/**`, `/api/permissions` | user-service |
| `/api/vendors/**` | vendor-service |
| `/api/products/**`, `/api/categories/**` | product-service |
| `/api/inventory/**` | inventory-service |
| `/api/cart/**` | cart-service |
| `/api/orders/**`, `/api/fulfilments/**`, `/api/dashboard/**` | order-service |
| `/api/payments/**` | payment-service |
| `/api/notifications/**` | notification-service |
| `/api/chat/**` | mcp-chat-client |

## 2. HTTP methods & status codes

| Method | Use | Success status |
|---|---|---|
| GET | Read | 200 |
| POST | Create | **201** + `Location` header + body |
| POST (action) | `/cancel`, `/approve`, `/pay` | 200 (returns updated resource) |
| PUT | Full update of an updatable resource | 200 |
| PATCH | Partial update (single field / status) | 200 |
| DELETE | Remove | **204** (no body) |

| Status | When |
|---|---|
| 400 | Validation failure, malformed JSON |
| 401 | Missing, invalid or expired token; bad credentials |
| 402 | Payment declined |
| 403 | Authenticated but not allowed: no gateway rule grants the caller's permissions, or no rule matches the request |
| 404 | Not found **or** exists but belongs to someone else (do not leak existence) |
| 409 | Business conflict (duplicate email, insufficient stock, invalid state transition) |
| 413 | Uploaded file too large |
| 422 | `Idempotency-Key` reused with a different request body |
| 423 | Account locked |
| 429 | Rate limited |
| 500 | Unexpected error |
| 502 | External dependency (GitHub) returned an error |
| 503 / 504 | Downstream service unavailable / timed out |

> **Ownership rule:** when a user requests a resource that exists but is not theirs (e.g. another user's order), return **404 `ORDER_NOT_FOUND`**, not 403. A 403 would confirm the ID exists.

## 3. Standard headers

| Header | Direction | Required | Purpose |
|---|---|---|---|
| `Authorization: Bearer <jwt>` | request | for non‑public endpoints | Access token. Validated only by the gateway; passed through to services, which ignore it |
| `Content-Type: application/json` | request/response | yes (except multipart) | |
| `X-Correlation-Id` | request & response | optional on request; always on response | Trace one request across all services. The gateway generates one if missing |
| `Idempotency-Key` | request | **required** on `POST /orders/checkout` and `POST /orders/{id}/pay` | UUID chosen by the client; the same key returns the same result |
| `X-User-Id` | gateway → service; service → service | set by the gateway on authenticated requests; forwarded on internal calls when there is a real user | The token's `sub`. Services build `CurrentUser` from it (no `X-User-Id` = anonymous → `401 UNAUTHORIZED` where a user is required) |
| `X-User-Email` · `X-User-Name` | gateway → service | set by the gateway on authenticated requests when the claim exists | `email` / `name` claims, URL‑encoded UTF‑8 (a space becomes `+`) |
| `X-User-Roles` | gateway → service | set by the gateway on authenticated requests | The `roles` claim, sorted and comma‑joined; services grant `ROLE_<role>` |
| `X-User-Permissions` | gateway → service | set by the gateway on authenticated requests | The caller's effective permissions, sorted and comma‑joined (`orders:read,orders:read:own,…`). Services use it only to scope data |

The gateway **strips all five `X-User-*` headers from every client request** and sets them itself, so a client cannot impersonate anyone. Services trust them without any check, so service ports must be reachable only from the gateway and other services. There is no `X-Internal-Token`. See [02 §5.4 Gateway trust model](02-authentication-authorization.md#54-gateway-trust-model).
| `Location` | response | on 201 | URL of the created resource |
| `Retry-After` | response | on 429 / 503 | Seconds to wait |

## 4. Request & response bodies

- JSON, **camelCase** field names.
- Request DTOs are Java **records** with Bean Validation (`@NotBlank`, `@Email`, `@Size`, `@Positive`, `@Digits`…).
- Unknown JSON fields are **ignored**. Fields the client must not set (`id`, `role`, `status`, `vendorId`, `userId`, `createdAt`) **do not exist** in request DTOs. This prevents mass‑assignment.
- Successful responses return the resource directly (no `{ "data": … }` envelope).
- `null` fields are omitted (`spring.jackson.default-property-inclusion: non_null`).

### 4.1 Pagination

Request: `?page=0&size=20&sort=createdAt,desc` (page is 0‑based, default size 20, **max 100**; each endpoint documents which sort fields it allows, so arbitrary columns are rejected).

Response — `PageResponse<T>` (each service's own `dto/response/PageResponse`):
```json
{
  "content": [ { "...": "..." } ],
  "page": 0,
  "size": 20,
  "totalElements": 134,
  "totalPages": 7,
  "first": true,
  "last": false
}
```
> R2DBC has no `Page<T>` support in repository return types. Run two queries, `findBy…(Pageable)` as `Flux<T>` and `countBy…()` as `Mono<Long>`, then `Mono.zip` them into `PageResponse`.

### 4.2 Error response — RFC 9457 Problem Details

Every error from every service uses this shape. Each service's own `exception/GlobalExceptionHandler` produces it.

```json
{
  "type": "https://shopmcp.dev/errors/insufficient-stock",
  "title": "Insufficient stock",
  "status": 409,
  "detail": "Only 2 unit(s) of 'Boat Airdopes 141' are available.",
  "instance": "/api/orders/checkout",
  "code": "INSUFFICIENT_STOCK",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "correlationId": "c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11",
  "timestamp": "2026-10-14T10:15:30.123Z",
  "errors": [
    { "field": "items[0].quantity", "message": "must be less than or equal to 2", "rejectedValue": 5 }
  ]
}
```
- `code` is the stable, machine‑readable contract (see [05-error-codes.md](05-error-codes.md)). Clients branch on `code`, never on `detail`.
- `errors` appears only for validation failures (and may carry extra details such as `unavailableItems`).
- Never put stack traces, SQL or internal hostnames in `detail`.

## 5. Data formats

| Type | Java | MySQL | JSON | Example |
|---|---|---|---|---|
| Identifier | `String` (UUID v4) | `CHAR(36)` | string | `"3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22"` |
| Human order number | `String` | `VARCHAR(20)` UNIQUE | string | `"ORD-20261014-7KQ2M9"` |
| Money | `BigDecimal` (scale 2) | `DECIMAL(12,2)` | number + separate `currency` | `"price": 1999.00, "currency": "INR"` |
| Currency | `String` | `CHAR(3)` | string | `"INR"` (only value for now) |
| Timestamp | `Instant` | `DATETIME(6)` stored in **UTC** | ISO‑8601 UTC string | `"2026-10-14T10:15:30.123Z"` |
| Enum | Java `enum` | `VARCHAR(30)` | UPPER_SNAKE string | `"PENDING_PAYMENT"` |
| Boolean | `boolean` | `TINYINT(1)` / `BOOLEAN` | boolean | `true` |
| Quantity | `int` | `INT` | number | `3` |

> **Why UUIDs and not auto‑increment?** Sequential IDs let attackers guess other people's resources (`/orders/1001`, `/orders/1002`…) and leak business volume. UUIDs also let a service create the ID **before** inserting, which order‑service needs so it can send `orderId` to inventory in the same flow.
>
> **R2DBC gotcha:** if an entity's `@Id` is already set, Spring Data R2DBC assumes the row exists and runs `UPDATE` (0 rows → error). Entities with app‑generated UUIDs must implement `Persistable<String>` with a `@Transient boolean isNew` flag, or be inserted with `R2dbcEntityTemplate.insert(...)`.

## 6. Shared enums (used across services — do not rename)

| Enum | Values | Owner |
|---|---|---|
| `SystemRole` | `USER`, `VENDOR`, `ADMIN` (custom roles are data, names match `^[A-Z][A-Z0-9_]{2,39}$`) | user-service |
| `Permission` | The `DELEGABLE` catalog ids: `users:read`, `users:manage`, `vendors:read`, `vendors:manage`, `categories:manage`, `products:read`, `products:moderate`, `inventory:read`, `orders:read`, `orders:manage`, `payments:read`. The full catalog, including `SYSTEM` and `OWN` ids, is in the gateway config (see [07](07-roles-and-permissions.md)) | gateway `shopmcp.gateway.access.permission-catalog`; each service's `security/Permission` |
| `UserStatus` | `ACTIVE`, `DISABLED` | user-service |
| `VendorStatus` | `PENDING`, `APPROVED`, `REJECTED`, `SUSPENDED` | vendor-service |
| `ProductStatus` | `ACTIVE`, `INACTIVE` | product-service |
| `ReservationStatus` | `RESERVED`, `COMMITTED`, `RELEASED`, `EXPIRED` | inventory-service |
| `StockMovementType` | `INITIAL`, `RESTOCK`, `ADJUSTMENT`, `RESERVE`, `RELEASE`, `COMMIT`, `RETURN` | inventory-service |
| `OrderStatus` | `PENDING_PAYMENT`, `PAYMENT_FAILED`, `CONFIRMED`, `PARTIALLY_SHIPPED`, `SHIPPED`, `DELIVERED`, `CANCELLED` | order-service |
| `FulfilmentStatus` (order item) | `PENDING`, `SHIPPED`, `DELIVERED`, `CANCELLED` | order-service |
| `CancellationReason` | `USER_REQUESTED`, `ADMIN_CANCELLED`, `PAYMENT_TIMEOUT`, `OUT_OF_STOCK` | order-service |
| `PaymentMethod` | `CARD`, `UPI` | payment-service |
| `PaymentStatus` | `SUCCEEDED`, `FAILED`, `REFUNDED` | payment-service |
| `NotificationChannel` | `IN_APP`, `EMAIL` | notification-service |
| `RecipientType` | `USER`, `VENDOR`, `ADMINS` | notification-service |
| `NotificationType` | `WELCOME`, `ORDER_PLACED`, `ORDER_CONFIRMED`, `PAYMENT_FAILED`, `ORDER_CANCELLED`, `ORDER_SHIPPED`, `ORDER_DELIVERED`, `NEW_ORDER_FOR_VENDOR`, `VENDOR_APPLICATION_RECEIVED`, `VENDOR_APPROVED`, `VENDOR_REJECTED`, `VENDOR_SUSPENDED`, `LOW_STOCK` | notification-service |

### 6.1 Order status state machine (business rule shared by order‑service, MCP tools and docs)

```mermaid
stateDiagram-v2
    [*] --> PENDING_PAYMENT : checkout (stock reserved)
    [*] --> CANCELLED : checkout, reservation failed (OUT_OF_STOCK)
    PENDING_PAYMENT --> CONFIRMED : payment SUCCEEDED (reservation committed)
    PENDING_PAYMENT --> PAYMENT_FAILED : payment FAILED
    PAYMENT_FAILED --> CONFIRMED : retry payment SUCCEEDED
    PAYMENT_FAILED --> PAYMENT_FAILED : retry FAILED
    PENDING_PAYMENT --> CANCELLED : user/admin cancel, or 15‑min timeout (reservation released)
    PAYMENT_FAILED --> CANCELLED : user/admin cancel, or 15‑min timeout (reservation released)
    CONFIRMED --> PARTIALLY_SHIPPED : a vendor ships some items
    CONFIRMED --> SHIPPED : all items shipped
    PARTIALLY_SHIPPED --> SHIPPED : remaining items shipped
    CONFIRMED --> CANCELLED : user/admin cancel (refund + stock returned)
    SHIPPED --> DELIVERED : admin marks delivered
    DELIVERED --> [*]
    CANCELLED --> [*]
```

## 7. Idempotency

- `POST /api/orders/checkout` and `POST /api/orders/{id}/pay` require `Idempotency-Key` (UUID).
- Same user + same key + same body → return the **original** response (status and body), with no new side effects.
- Same key + different body → `422 IDEMPOTENCY_KEY_REUSED`.
- Keys are kept for 24 hours.
- Internal calls are idempotent by natural keys: reservations by `orderId`, payments by `idempotencyKey`, stock returns by `orderId + productId`.

## 8. OpenAPI

Each service exposes `/v3/api-docs` and `/swagger-ui.html` (springdoc). Every controller method has `@Operation(summary, description)`, `@ApiResponse` for each documented status, and `@SecurityRequirement(name = "bearerAuth")` when it needs a token. Internal endpoints are tagged `internal` and hidden in non‑local profiles.
