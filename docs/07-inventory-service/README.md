# 07 — Inventory Service

## 1. Purpose

Inventory-service is the **single source of truth for stock**. It keeps one inventory record per product, holds stock for unpaid orders through **reservations** (all‑or‑nothing, time‑limited), and writes every stock change to an append‑only **stock movement** audit log. It also tells vendors when a product runs low.

## 2. Responsibilities

**Owns**
- Inventory records (`available`, `reserved`, low‑stock threshold) — one per product.
- Stock reservations for orders: reserve → commit (payment succeeded) or release (failure, cancel, timeout).
- Expiry of abandoned reservations (safety net behind order-service's own 15‑minute expiry).
- Stock returns after a confirmed order is cancelled.
- The stock movement audit log (who changed what, when, and why).
- Vendor stock management: restock, absolute adjustment, low‑stock threshold.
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
| Gateway prefixes | `/api/v1/vendor/inventory/**`, `/api/v1/admin/inventory/**` |
| Internal prefix | `/internal/v1/inventory/**` (not routed by the gateway) |
| Scheduled jobs | `ReservationExpiryJob` (every 60 s) |

## 4. Dependencies

### 4.1 Services this service calls

| Service | Endpoint | Why | Failure behaviour |
|---|---|---|---|
| vendor-service | `GET /internal/v1/vendors/by-user/{userId}` | Resolve the caller's `vendorId` and check it is `APPROVED` (vendor endpoints only). Cached 60 s per `userId` | `503 DOWNSTREAM_UNAVAILABLE` (vendor endpoints only). Retried (idempotent GET) |
| notification-service | `POST /internal/v1/notifications` | `LOW_STOCK` to the vendor | Fire‑and‑forget. Failure is logged at `WARN`, never fails the business request. No retry |

> Inventory-service **never** calls product-service. The architecture allows only `inventory → vendor` and `inventory → notification`, which keeps the `product → inventory` call (create record on product creation) free of cycles.

### 4.2 Services that call this service

| Caller | Endpoint(s) | When |
|---|---|---|
| product-service | `POST /internal/v1/inventory` | A vendor creates a product |
| product-service | `POST /internal/v1/inventory/availability` | Product search / detail pages show `inStock` |
| cart-service | `POST /internal/v1/inventory/availability` | Cart read / add / update |
| order-service | `POST /internal/v1/inventory/reservations` | Checkout |
| order-service | `POST /internal/v1/inventory/reservations/{id}/commit` | Payment succeeded |
| order-service | `POST /internal/v1/inventory/reservations/{id}/release` | Payment window expired, user/admin cancel before payment, checkout compensation |
| order-service | `POST /internal/v1/inventory/returns` | Cancel of a `CONFIRMED` order |
| api-gateway | vendor + admin routes | Vendors and `inventory:read` holders, i.e. system `ADMIN` or a custom role (also via mcp-server tools) |

## 5. Configuration

```yaml
server:
  port: ${SERVER_PORT:8084}

spring:
  application:
    name: inventory-service
  r2dbc:
    url: r2dbc:mysql://${DB_HOST:localhost}:3306/inventory_db?serverZoneId=UTC
    username: ${DB_USER:inventory_svc}
    password: ${DB_PASSWORD:inventory_pwd}
    pool:
      initial-size: 5
      max-size: 20
      max-idle-time: 30m
      validation-query: SELECT 1
  flyway:
    url: jdbc:mysql://${DB_HOST:localhost}:3306/inventory_db
    user: ${DB_USER:inventory_svc}
    password: ${DB_PASSWORD:inventory_pwd}
    locations: classpath:db/migration
  jackson:
    default-property-inclusion: non_null
  security:
    oauth2:
      resourceserver:
        jwt:
          jwk-set-uri: ${AUTH_JWKS_URI:http://localhost:8081/.well-known/jwks.json}

eureka:
  client:
    service-url:
      defaultZone: ${EUREKA_URL:http://localhost:8761/eureka}

shopmcp:
  security:
    issuer: shopmcp-auth
    audience: shopmcp-api
    internal-token: ${INTERNAL_TOKEN:change-me-local-only}
  inventory:
    max-stock-per-product: 1000000        # upper bound for available after restock/adjust
    reservation:
      default-ttl-minutes: 15             # used when the caller omits ttlMinutes
      max-ttl-minutes: 60
    expiry:
      enabled: ${RESERVATION_EXPIRY_ENABLED:true}
      fixed-delay: ${RESERVATION_EXPIRY_DELAY:60s}
      initial-delay: 30s
      grace-period: ${RESERVATION_EXPIRY_GRACE:5m}
      batch-size: 100
    vendor-cache:
      ttl: 60s
      max-size: 10000

resilience4j:
  circuitbreaker:
    instances:
      vendor:       { sliding-window-size: 20, failure-rate-threshold: 50, wait-duration-in-open-state: 30s }
      notification: { sliding-window-size: 20, failure-rate-threshold: 50, wait-duration-in-open-state: 30s }

management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health.probes.enabled: true
```

| Env variable | Default | Description |
|---|---|---|
| `SERVER_PORT` | `8084` | HTTP port |
| `DB_HOST` | `localhost` | MySQL host |
| `DB_USER` | `inventory_svc` | DB user (granted on `inventory_db` only) |
| `DB_PASSWORD` | `inventory_pwd` | DB password (local only; inject a secret elsewhere) |
| `EUREKA_URL` | `http://localhost:8761/eureka` | Eureka server |
| `AUTH_JWKS_URI` | `http://localhost:8081/.well-known/jwks.json` | JWKS for JWT validation |
| `INTERNAL_TOKEN` | `change-me-local-only` | Shared secret for `/internal/**` (must match every service) |
| `RESERVATION_EXPIRY_ENABLED` | `true` | Turn the expiry job off (e.g. in some tests) |
| `RESERVATION_EXPIRY_DELAY` | `60s` | Delay between expiry job runs |
| `RESERVATION_EXPIRY_GRACE` | `5m` | Extra time after `expires_at` before the job releases a reservation |

Properties are bound to `InventoryProperties` (`@ConfigurationProperties("shopmcp.inventory")`).

## 6. Package structure

```
inventory-service/src/main/java/com/shopmcp/inventory/
├── InventoryServiceApplication.java
├── controller/
│   ├── VendorInventoryController.java       # /api/v1/vendor/inventory/**
│   ├── AdminInventoryController.java        # /api/v1/admin/inventory/**
│   ├── InternalInventoryController.java     # /internal/v1/inventory, /availability, /returns
│   └── InternalReservationController.java   # /internal/v1/inventory/reservations/**
├── service/
│   ├── InventoryService.java                # create, availability, vendor/admin reads, restock, adjust, threshold
│   ├── ReservationService.java              # reserve, commit, release, expire
│   ├── StockReturnService.java              # returns after cancel of a confirmed order
│   ├── StockMovementService.java            # movement queries (paged, filtered)
│   ├── LowStockService.java                 # evaluate / reset low-stock flag, trigger notification
│   └── VendorContextService.java            # userId → APPROVED vendorId (cached)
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
│   └── SecurityConfig.java
├── scheduler/
│   └── ReservationExpiryJob.java
└── config/
    ├── InventoryProperties.java
    ├── CacheConfig.java                     # Caffeine AsyncCache for vendor lookups
    ├── SchedulingConfig.java                # @EnableScheduling (conditional on expiry.enabled)
    └── OpenApiConfig.java

src/main/resources/
├── application.yml
├── application-local.yml
├── db/migration/V1__create_tables.sql
└── db/local/R__seed.sql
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
11. **Returns** are accepted only for a `COMMITTED` reservation of the same `orderId`, only for products in that reservation and never more than the reserved quantity. Each product is returned at most once per order (unique movement key `(reference_id = orderId, product_id, type = RETURN)`).
12. **Every stock change writes exactly one stock movement per product** in the same transaction. Movements are never updated or deleted.
13. **Vendors see and change only their own inventory.** Every vendor query filters by `vendor_id` in SQL; a product of another vendor returns `404 INVENTORY_NOT_FOUND` (never 403). The vendor must be `APPROVED`, else `403 VENDOR_NOT_ACTIVE`.
14. **Restock** adds `1..100000` units; **adjust** sets `available` to an absolute value `0..1,000,000` with a mandatory reason; a restock that would push available above `max-stock-per-product` (1,000,000) → `400 INVALID_STOCK_ADJUSTMENT`. Adjusting to the current value is rejected with `400 INVALID_STOCK_ADJUSTMENT` (nothing to record). Reserved quantity is never changed by vendors.
15. **Low stock** = `available_quantity <= low_stock_threshold`. When a product becomes low and `low_stock_notified = false`, the flag is set atomically and **one** `LOW_STOCK` notification is sent (fire‑and‑forget). The flag is reset when `available` rises above the threshold, so the next dip notifies again.
16. Low‑stock evaluation runs after **commit, adjust, restock and threshold change**. Increases (release, expiry, return) only reset the flag. Reserve does not evaluate (the hold may be released).
17. Inventory stores no product names. Vendor/admin list responses carry `productId`; clients combine them with product data from product-service (`GET /api/v1/vendor/products` / `GET /api/v1/admin/products`). See [03-api-endpoints.md §1](03-api-endpoints.md).
18. **Admin endpoints are permission‑gated, not role‑gated.** `GET /admin/inventory` and `GET /admin/inventory/{productId}/movements` need `inventory:read` (`@PreAuthorize("hasAuthority('inventory:read')")`). System `ADMIN` holds every permission; a custom role such as `CATALOG_MANAGER` may hold it. Missing permission → `403 FORBIDDEN`. Admin endpoints are read‑only: there is no admin stock write. See [07-roles-and-permissions.md](../01-cross-cutting/07-roles-and-permissions.md).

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
| [03-api-endpoints.md](03-api-endpoints.md) | Vendor, admin and internal endpoints |
| [04-sequence-flows.md](04-sequence-flows.md) | Reserve, commit, release, expiry, returns, restock + low stock, reservation state diagram |
