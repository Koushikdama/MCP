# 07 — Inventory Service

## 1. Purpose

Inventory-service is the **single source of truth for stock**. It keeps one inventory record per product, holds stock for unpaid orders through **reservations** (all‑or‑nothing, time‑limited), and writes every stock change to an append‑only **stock movement** audit log. It also tells vendors when a product runs low.

## 2. Responsibilities

**Owns**
- Inventory records (`available`, `reserved`, low‑stock threshold) — one per product.
- Stock reservations for orders: reserve → commit (payment succeeded) or release (failure, cancel, timeout).
- Expiry of abandoned reservations (safety net behind order-service's own 15‑minute expiry).
- Stock returns after a confirmed order is cancelled, and partial returns after delivery.
- The stock movement audit log (who changed what, when, and why).
- Store stock management for shop owners (`store:manage`): restock, absolute adjustment, low‑stock threshold, on their own store only.
- Low‑stock detection and the `LOW_STOCK` notification trigger (at most once per dip below the threshold).
- Batch availability lookups for cart-service and product-service.

**Not responsible for**
| Concern | Owner |
|---|---|
| Product name, SKU, price, images, status | product-service (inventory stores **only** `productId` + `vendorId`) |
| Vendor identity and status (`APPROVED`, `SUSPENDED`) | vendor-service (resolved per request, cached 60 s) |
| Deciding when an order expires or is cancelled | order-service (inventory only reacts to commit / release / return calls) |
| Delivering notifications (in‑app, email) | notification-service |
| Multiple warehouses / locations | Non‑goal for this phase |

## 3. At a glance

| Item | Value |
|---|---|
| Port | `8084` |
| Database | `inventory_db` (MySQL 8.4, user `inventory_svc`) |
| Base package | `com.shopmcp.inventory` |
| Eureka name | `inventory-service` |
| Gateway prefixes | `GET /api/inventory`, `/api/inventory/*`, `/api/inventory/*/movements` (gateway rule `inventory-read`); `POST /api/inventory/*/restock`, `PUT /api/inventory/*/adjust`, `PATCH /api/inventory/*/threshold` (gateway rule `inventory-write`) |
| Internal prefix | `/internal/inventory/**` (not routed by the gateway, hidden from Swagger via `springdoc.paths-to-exclude`, no token: protected by the network, see §5.3) |
| Bind address | `127.0.0.1` (`server.address`); `0.0.0.0` inside a private container network |
| Caller identity | `X-User-*` headers set by the api-gateway, read by `GatewayUserFilter` (the service validates no token) |
| Scheduled jobs | `ReservationExpiryJob` (every 60 s) |

## 4. Dependencies

### 4.1 Services this service calls

| Service | Endpoint | Why | Failure behaviour |
|---|---|---|---|
| vendor-service | `GET /internal/vendors/by-user/{userId}` | Resolve the caller's own store (`vendorId`) and check it is `APPROVED` (own-store callers only: every write, and reads without `inventory:read`). Cached 60 s per `userId` | `503 DOWNSTREAM_UNAVAILABLE` (own-store callers only). Retried (idempotent GET) |
| notification-service | `POST /internal/notifications` | `LOW_STOCK` to the vendor | Fire‑and‑forget. Failure is logged at `WARN`, never fails the business request. No retry |
| product-service | `POST /internal/products/{productId}/back-in-stock` | Available stock went from 0 to more than 0 | Fire‑and‑forget after commit. Retried on transient errors, then logged at `WARN` |

> Outgoing calls (`InternalWebClientFactory`) send `X-Correlation-Id` and, only when the request came from a gateway user (`GatewayAuthentication`), that user's `X-User-Id`. They send no token.

> The call to product-service runs in the background after the transaction, and product-service answers `202` without calling back. No request therefore waits on a `product → inventory → product` cycle.

### 4.2 Services that call this service

| Caller | Endpoint(s) | When |
|---|---|---|
| product-service | `POST /internal/inventory` | A vendor creates a product |
| product-service | `POST /internal/inventory/availability` | Product search / detail pages show `inStock` |
| cart-service | `POST /internal/inventory/availability` | Cart read / add / update |
| order-service | `POST /internal/inventory/reservations` | Checkout |
| order-service | `POST /internal/inventory/reservations/{id}/commit` | Payment succeeded |
| order-service | `POST /internal/inventory/reservations/{id}/release` | Payment window expired, user/admin cancel before payment, checkout compensation |
| order-service | `POST /internal/inventory/returns` | Cancel of a `CONFIRMED` order; a return after delivery (with `returnId`) |
| api-gateway | `/api/inventory/**` | Reads (gateway rule `inventory-read`): `inventory:read` holders (system `ADMIN` or a custom role) see every store, `store:manage` holders (approved shop owners) see their own. Writes (gateway rule `inventory-write`): `store:manage`, own store only. Also via mcp-server tools |

## 5. Configuration

### 5.1 `application.yml`

`application.yml` holds literal values (no `${VAR:default}` placeholders):

```yaml
server:
  port: 8084
  address: 127.0.0.1

spring:
  application:
    name: inventory-service
  jackson:
    default-property-inclusion: non_null

shopmcp:
  firebase:
    project-id: <Firebase project id>
    credentials-path: <service-account JSON, git-ignored>
  services:
    vendor-service: http://localhost:8082
    notification-service: http://localhost:8088
    product-service: http://localhost:8083
  inventory:
    max-stock-per-product: 1000000        # upper bound for available after restock/adjust
    default-low-stock-threshold: 5
    reservation:
      default-ttl-minutes: 15             # used when the caller omits ttlMinutes
    expiry:
      enabled: true
      fixed-delay: 60s
      initial-delay: 30s
      grace-period: 5m
      batch-size: 100
    vendor-cache:
      ttl: 60s
      max-size: 10000

management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health.probes.enabled: true

springdoc:
  paths-to-exclude: /internal/**
  swagger-ui.path: /swagger-ui.html
```

There is no JWT / JWKS setting, no issuer or audience and no internal token: the api-gateway authenticates every request. `shopmcp.firebase.emulator-host` is not in the file; unset means real Firestore.

### 5.2 Overrides

Any property can be overridden with an environment variable named by Spring relaxed binding of its path:

| Env variable | Property | Example use |
|---|---|---|
| `SERVER_PORT` | `server.port` | Other HTTP port |
| `SERVER_ADDRESS` | `server.address` | `0.0.0.0` inside a container / Kubernetes network |
| `SHOPMCP_FIREBASE_PROJECTID` | `shopmcp.firebase.project-id` | Other Firebase project |
| `SHOPMCP_FIREBASE_CREDENTIALSPATH` | `shopmcp.firebase.credentials-path` | Mounted service-account file |
| `SHOPMCP_FIREBASE_EMULATORHOST` | `shopmcp.firebase.emulator-host` | Use the Firestore emulator (e.g. `localhost:8085`) |
| `SHOPMCP_SERVICES_VENDORSERVICE` | `shopmcp.services.vendor-service` | vendor-service base URL |
| `SHOPMCP_SERVICES_NOTIFICATIONSERVICE` | `shopmcp.services.notification-service` | notification-service base URL |
| `SHOPMCP_INVENTORY_EXPIRY_ENABLED` | `shopmcp.inventory.expiry.enabled` | Turn the expiry job off (e.g. in some tests) |
| `SHOPMCP_INVENTORY_EXPIRY_FIXEDDELAY` | `shopmcp.inventory.expiry.fixed-delay` | Delay between expiry job runs |
| `SHOPMCP_INVENTORY_EXPIRY_GRACEPERIOD` | `shopmcp.inventory.expiry.grace-period` | Extra time after `expires_at` before the job releases a reservation |

Properties are bound to `InventoryProperties` (`@ConfigurationProperties("shopmcp.inventory")`), `ServiceUrls` (`shopmcp.services`) and `FirebaseProperties` (`shopmcp.firebase`).

### 5.3 Security model

- The api-gateway is the only entry point and the only place that authenticates and authorises. It validates the Firebase ID token, runs the logout / disable session check, applies the access rules (`inventory-read`, `inventory-write`), strips any client-sent `X-User-*` header and sets `X-User-Id`, `X-User-Email`, `X-User-Name` (URL-encoded UTF-8, omitted if absent), `X-User-Roles` and `X-User-Permissions` (comma-joined, `ADMIN` already expanded).
- `GatewayUserFilter` turns those headers into a `CurrentUser` wrapped in a `GatewayAuthentication` (authorities `ROLE_<role>`). No `X-User-Id` → anonymous; `X-User-Permissions` alone is ignored. `SecurityConfig` permits every exchange; endpoints that need a user (1–6) fail with `401 UNAUTHORIZED` through `CurrentUserResolver.currentUser()`.
- `/internal/**` needs no token. Only the same machine can reach the service (`server.address: 127.0.0.1`); in a container / Kubernetes deployment the services run with `SERVER_ADDRESS=0.0.0.0` inside the private network and only the gateway is exposed.

## 6. Package structure

```
inventory-service/src/main/java/com/shopmcp/inventory/
├── InventoryServiceApplication.java
├── controller/
│   ├── InventoryController.java             # /api/inventory/** (reads scoped by permission, own-store writes)
│   ├── InternalInventoryController.java     # /internal/inventory, /availability, /returns
│   └── InternalReservationController.java   # /internal/inventory/reservations/**
├── service/
│   ├── InventoryAccessService.java          # permissions → InventoryScope (all stores or own store)
│   ├── InventoryScope.java                  # record: userId + vendorId (null = every store)
│   ├── StorePermissions.java                # "store:manage" constant
│   ├── InventoryService.java                # create, availability, scoped reads, restock, adjust, threshold
│   ├── ReservationService.java              # reserve, commit, release, expire
│   ├── StockReturnService.java              # returns after cancel of a confirmed order
│   ├── StockMovementService.java            # movement queries (paged, filtered)
│   ├── LowStockService.java                 # evaluate / reset low-stock flag, trigger notification
│   └── StoreContextService.java             # userId → APPROVED vendorId (cached)
├── repository/
│   ├── InventoryItemRepository.java         # Spring Data R2DBC (simple finders)
│   ├── StockUpdateRepository.java           # DatabaseClient: conditional atomic UPDATEs
│   ├── InventoryQueryRepository.java        # dynamic filters + counts (R2dbcEntityTemplate)
│   ├── StockReservationRepository.java
│   ├── ReservationItemRepository.java
│   └── StockMovementRepository.java
├── entity/
│   ├── BaseEntity.java
│   ├── InventoryItem.java
│   ├── StockReservation.java
│   ├── ReservationItem.java
│   ├── StockMovement.java
│   ├── ReservationStatus.java
│   ├── StockMovementType.java
│   └── MovementReferenceType.java
├── dto/
│   ├── request/   CreateInventoryRequest, AvailabilityRequest, CreateReservationRequest,
│   │              StockItemRequest, StockReturnRequest, RestockRequest, AdjustStockRequest,
│   │              UpdateThresholdRequest
│   └── response/  InventoryResponse, StockMovementResponse, InventoryDto, AvailabilityDto,
│                  ReservationDto, ReservationItemDto, StockReturnResponse, UnavailableItemDto
├── mapper/
│   ├── InventoryMapper.java
│   ├── ReservationMapper.java
│   └── StockMovementMapper.java
├── client/
│   ├── VendorClient.java
│   ├── NotificationClient.java
│   ├── InternalWebClientFactory.java        # WebClient per base URL; forwards X-Correlation-Id and the gateway user's X-User-Id
│   ├── InternalClientConfig.java
│   ├── DownstreamGuard.java  RetryPolicy.java
│   └── dto/  VendorSummaryDto, NotificationRequestDto
├── exception/
│   ├── InventoryNotFoundException.java
│   ├── InventoryAlreadyExistsException.java
│   ├── InsufficientStockException.java
│   ├── InvalidStockAdjustmentException.java
│   ├── ReservationNotFoundException.java
│   ├── ReservationNotActiveException.java
│   └── VendorNotActiveException.java
├── security/
│   ├── SecurityConfig.java                  # anyExchange().permitAll(); no token validation
│   ├── ShopSecurity.java                    # stateless chain + GatewayUserFilter at AUTHENTICATION
│   ├── GatewayUserFilter.java               # X-User-* headers → CurrentUser (no X-User-Id = anonymous)
│   ├── GatewayAuthentication.java           # Authentication holding the CurrentUser, ROLE_<role> authorities
│   ├── InternalHeaders.java                 # X-User-Id, X-User-Email, X-User-Name, X-User-Roles, X-User-Permissions
│   ├── CurrentUser.java  CurrentUserResolver.java
│   ├── ProblemDetailAuthenticationEntryPoint.java  ProblemDetailAccessDeniedHandler.java  SecuritySupportConfig.java
│   └── Permission.java  SystemRole.java
├── scheduler/
│   └── ReservationExpiryJob.java
└── config/
    ├── InventoryProperties.java
    ├── CacheConfig.java                     # Caffeine AsyncCache for vendor lookups
    ├── SchedulingConfig.java                # @EnableScheduling (conditional on expiry.enabled)
    └── OpenApiConfig.java

src/main/resources/
├── application.yml
└── firestore.indexes.json
```

## 7. Business rules

1. **One inventory record per product** (`UNIQUE product_id`). A second create returns `409 INVENTORY_ALREADY_EXISTS`.
2. `available_quantity ≥ 0` and `reserved_quantity ≥ 0` at all times (DB `CHECK` + conditional updates). Physical stock on hand = `available + reserved`.
3. **No overselling.** Every decrement of `available` is a conditional atomic `UPDATE … WHERE available_quantity >= :q`. Zero affected rows means "not enough stock". Reads are never used to decide a write.
4. **Reservations are all‑or‑nothing.** All items are reserved in **one DB transaction**. If any item is short, the transaction rolls back and nothing is held.
5. **Consistent lock order.** Items of a reservation (and of commit/release/return) are processed **sorted by `productId`**, so two concurrent multi‑item reservations always lock rows in the same order and cannot deadlock each other.
6. **One reservation per order** (`UNIQUE order_id`). Repeating a reserve call for the same `orderId` returns the existing reservation with `200` — no new stock is held.
7. Reservation state machine: `RESERVED → COMMITTED | RELEASED | EXPIRED`. `COMMITTED`, `RELEASED` and `EXPIRED` are final. Transitions use a conditional `UPDATE … WHERE status = 'RESERVED'`, so concurrent commit / release / expiry can never both win.
8. **Commit** is idempotent (`COMMITTED` → 200). Commit on `RELEASED`/`EXPIRED` → `409 RESERVATION_NOT_ACTIVE`.
9. **Release** is idempotent (`RELEASED`/`EXPIRED` → 200, unchanged). Release on `COMMITTED` → `409 RESERVATION_NOT_ACTIVE` and **no stock change**: the goods are sold, so the caller must use **returns** instead. This also tells order-service's expiry job that payment won a race.
10. A `RESERVED` reservation can still be committed after `expires_at` until the expiry job picks it up (`expires_at + 5 min` grace). order-service owns the payment deadline; inventory's job is only a safety net.
11. **Returns** are accepted only for a `COMMITTED` reservation of the same `orderId`, only for products in that reservation and never more than the reserved quantity. Without `returnId` each product is returned at most once per order. With `returnId` it is returned at most once per `returnId`, and the total of all returns never exceeds the reserved quantity (`returnedQuantities` on the reservation, updated in the same transaction).
12. **Every stock change writes exactly one stock movement per product** in the same transaction. Movements are never updated or deleted.
13. **Shop owners see and change only their own store.** A caller without `inventory:read` is scoped to their own `vendorId`; a product of another store returns `404 INVENTORY_NOT_FOUND` (never 403). Writes are always own-store, even for a caller who also holds `inventory:read`. The vendor must be `APPROVED`, else `403 VENDOR_NOT_ACTIVE`.
14. **Restock** adds `1..100000` units; **adjust** sets `available` to an absolute value `0..1,000,000` with a mandatory reason; a restock that would push available above `max-stock-per-product` (1,000,000) → `400 INVALID_STOCK_ADJUSTMENT`. Adjusting to the current value is rejected with `400 INVALID_STOCK_ADJUSTMENT` (nothing to record). Reserved quantity is never changed by shop owners.
15. **Low stock** = `available_quantity <= low_stock_threshold`. When a product becomes low and `low_stock_notified = false`, the flag is set atomically and **one** `LOW_STOCK` notification is sent (fire‑and‑forget). The flag is reset when `available` rises above the threshold, so the next dip notifies again.
16. Low‑stock evaluation runs after **commit, adjust, restock and threshold change**. Increases (release, expiry, return) only reset the flag. Reserve does not evaluate (the hold may be released).
17. Inventory stores no product names. List responses carry `productId`; clients combine them with product data from product-service (`GET /api/products`). See [03-api-endpoints.md §1](03-api-endpoints.md).
18. **No role-specific endpoints; access checks live in the api-gateway.** One set of endpoints under `/api/inventory`. Gateway rule `inventory-read` (`GET /api/inventory`, `/api/inventory/*`, `/api/inventory/*/movements`) needs `inventory:read` or `store:manage`; gateway rule `inventory-write` (`POST …/restock`, `PUT …/adjust`, `PATCH …/threshold`) needs `store:manage`. System `ADMIN` holds every delegable permission; a custom role such as `CATALOG_MANAGER` may hold `inventory:read`; approved shop owners hold `store:manage`. The service has no method security and no role checks: it reads the caller's permissions from the gateway-set `X-User-Permissions` (only together with `X-User-Id`; no `X-User-Id` → `401 UNAUTHORIZED`) to pick the scope. The service validates no token itself. `inventory:read` → every store (it wins when the caller holds both); otherwise `store:manage` → own store; neither → `403 FORBIDDEN`. There is no cross‑store stock write. See [07-roles-and-permissions.md](../01-cross-cutting/07-roles-and-permissions.md).
19. **Back in stock:** when restock, adjust, release, expiry or a return takes `available` from 0 to more than 0, product-service is told once per product after the transaction commits. A failed call never fails the request.

## 8. Scheduled jobs

| Job | Schedule | What it does |
|---|---|---|
| `ReservationExpiryJob` | `fixedDelay = 60s`, `initialDelay = 30s` | Finds up to **100** reservations with `status = RESERVED AND expires_at < now − 5 min` (oldest first). Each one is released as `EXPIRED` in **its own transaction**: `available += q`, `reserved -= q`, `RELEASE` movements with note `Reservation expired`. A conditional status update makes it safe with several instances and against a concurrent commit. |

**Why a 5‑minute grace period?** order-service runs its own expiry job: unpaid orders are cancelled after 15 minutes and order-service calls *release*. If inventory expired reservations at exactly the same moment, a payment that succeeds at minute 14:59 could reach *commit* after inventory has already put the stock back → `409`, money taken, no stock, refund needed. The grace period guarantees **order-service decides first** (commit or release). Inventory's job only cleans up reservations that order-service never released (crash, lost call, open circuit). Details: [04-sequence-flows.md §6](04-sequence-flows.md).

## 9. Links

| File | Content |
|---|---|
| [01-entities-and-er-diagram.md](01-entities-and-er-diagram.md) | Tables, ER diagram, enums, Flyway DDL, sample data |
| [02-class-diagram.md](02-class-diagram.md) | Class diagram, DTO catalog, exceptions, mappers |
| [03-api-endpoints.md](03-api-endpoints.md) | Inventory endpoints (scoped by permission) and internal endpoints |
| [04-sequence-flows.md](04-sequence-flows.md) | Reserve, commit, release, expiry, returns, restock + low stock, reservation state diagram |
