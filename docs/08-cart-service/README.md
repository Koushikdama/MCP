# 08 — Cart Service

## 1. Purpose

Cart-service keeps **one shopping cart per user**, holding only `productId + quantity` per line. Every time the cart is read it is **enriched live** with name, price and image from product-service and stock from inventory-service, so customers never see stale prices. Order-service reads the raw cart at checkout and clears it after the order is placed.

## 2. Responsibilities

**Owns**
- Carts (one per user, created lazily on the first add) and cart lines.
- Line rules: quantity `1..10` per product, at most **50 distinct products**, one line per product (adding again increments).
- Pre‑add checks: product exists and is purchasable, requested total ≤ current available stock.
- The enriched cart view: unit price, line totals, subtotal of valid lines, per‑line issues (`OUT_OF_STOCK`, `QUANTITY_EXCEEDS_STOCK`, `NOT_PURCHASABLE`, `PRODUCT_REMOVED`).
- Internal raw cart read and cart clear for order-service.

**Not responsible for**
| Concern | Owner |
|---|---|
| Product data, prices, purchasability | product-service (`POST /internal/v1/products/batch`) |
| Stock levels and **holding stock** | inventory-service. The cart **never reserves**; stock is reserved only at checkout |
| Order totals, checkout, payment | order-service |
| Taxes, coupons, shipping fees | Non‑goals (prices are tax‑inclusive INR) |

### Why the cart does not reserve stock
1. **Carts are mostly abandoned.** Holding stock for every cart would make products look sold out while nobody is buying.
2. **Abuse.** A user (or a bot) could add 10 units of every product and block real buyers. Reservations need a short TTL and a paying intent, which only checkout has.
3. **Lifecycle.** A reservation belongs to an order (`orderId` is its idempotency key, it expires with the payment window, it is committed by payment). A cart has no such lifecycle.
4. **Simplicity.** The cart shows live availability as a **hint** (`availableQuantity`, `issues`). Order-service reserves atomically at checkout and returns `409 INSUFFICIENT_STOCK` if things changed.

## 3. At a glance

| Item | Value |
|---|---|
| Port | `8085` |
| Database | `cart_db` (MySQL 8.4, user `cart_svc`) |
| Base package | `com.shopmcp.cart` |
| Eureka name | `cart-service` |
| Gateway prefixes | `/api/v1/cart/**` |
| Internal prefix | `/internal/v1/carts/**` (not routed by the gateway) |
| Scheduled jobs | none |

## 4. Dependencies

### 4.1 Services this service calls

| Service | Endpoint | Used by | Failure behaviour |
|---|---|---|---|
| product-service | `POST /internal/v1/products/batch` | GET cart, add item, increase quantity | **Required.** Down / circuit open → `503 DOWNSTREAM_UNAVAILABLE`; timeout → `504 DOWNSTREAM_TIMEOUT` (the cart cannot be priced) |
| inventory-service | `POST /internal/v1/inventory/availability` | GET cart, add item, increase quantity | **Optional (degraded).** GET: `availableQuantity: null`, `inStock: null`, no stock issues. Add/update: the stock check is skipped (checkout re‑checks) and a `WARN` is logged |

Both calls are idempotent reads: timeout 2 s, max 2 retries with backoff from 200 ms on transient errors, one circuit breaker per downstream (`product`, `inventory`).

### 4.2 Services that call this service

| Caller | Endpoint | When |
|---|---|---|
| order-service | `GET /internal/v1/carts/{userId}` | Checkout: read raw lines |
| order-service | `DELETE /internal/v1/carts/{userId}` | After the reservation succeeded |
| api-gateway | `/api/v1/cart/**` | Customers (REST, and mcp-server cart tools with the user's JWT) |

## 5. Configuration

```yaml
server:
  port: ${SERVER_PORT:8085}

spring:
  application:
    name: cart-service
  r2dbc:
    url: r2dbc:mysql://${DB_HOST:localhost}:3306/cart_db?serverZoneId=UTC
    username: ${DB_USER:cart_svc}
    password: ${DB_PASSWORD:cart_pwd}
    pool:
      initial-size: 5
      max-size: 20
      max-idle-time: 30m
      validation-query: SELECT 1
  flyway:
    url: jdbc:mysql://${DB_HOST:localhost}:3306/cart_db
    user: ${DB_USER:cart_svc}
    password: ${DB_PASSWORD:cart_pwd}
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
  cart:
    max-lines: ${CART_MAX_LINES:50}
    max-quantity-per-line: ${CART_MAX_QTY:10}
    currency: INR
    downstream-timeout: 2s

resilience4j:
  circuitbreaker:
    instances:
      product:   { sliding-window-size: 20, failure-rate-threshold: 50, wait-duration-in-open-state: 30s }
      inventory: { sliding-window-size: 20, failure-rate-threshold: 50, wait-duration-in-open-state: 30s }

management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health.probes.enabled: true
```

| Env variable | Default | Description |
|---|---|---|
| `SERVER_PORT` | `8085` | HTTP port |
| `DB_HOST` | `localhost` | MySQL host |
| `DB_USER` | `cart_svc` | DB user (granted on `cart_db` only) |
| `DB_PASSWORD` | `cart_pwd` | DB password (local only) |
| `EUREKA_URL` | `http://localhost:8761/eureka` | Eureka server |
| `AUTH_JWKS_URI` | `http://localhost:8081/.well-known/jwks.json` | JWKS for JWT validation |
| `INTERNAL_TOKEN` | `change-me-local-only` | Shared secret for `/internal/**` |
| `CART_MAX_LINES` | `50` | Max distinct products per cart (≤ 100, the product batch limit) |
| `CART_MAX_QTY` | `10` | Max quantity per line |

Bound to `CartProperties` (`@ConfigurationProperties("shopmcp.cart")`).

## 6. Package structure

```
cart-service/src/main/java/com/shopmcp/cart/
├── CartServiceApplication.java
├── controller/
│   ├── CartController.java              # /api/v1/cart/**
│   └── InternalCartController.java      # /internal/v1/carts/{userId}
├── service/
│   ├── CartService.java                 # add, update, remove, clear, raw read (transactions)
│   └── CartViewService.java             # loads lines + product/inventory data → CartResponse
├── repository/
│   ├── CartRepository.java
│   └── CartItemRepository.java          # incl. @Modifying conditional updates
├── entity/
│   ├── BaseEntity.java
│   ├── Cart.java
│   └── CartItem.java
├── dto/
│   ├── request/   AddCartItemRequest, UpdateCartItemRequest
│   └── response/  CartResponse, CartItemResponse, CartItemIssue, CartDto, CartLineDto,
│                  UnavailableItemDto
├── mapper/
│   ├── CartMapper.java                  # entities → CartDto (internal)
│   └── CartViewAssembler.java           # lines + snapshots + availability → CartResponse
├── client/
│   ├── ProductClient.java
│   ├── InventoryClient.java
│   └── dto/  ProductBatchRequest, ProductSnapshotDto, AvailabilityRequest, AvailabilityDto
├── exception/
│   ├── CartItemNotFoundException.java
│   ├── CartLimitReachedException.java
│   ├── MaxQuantityExceededException.java
│   ├── ProductNotFoundException.java
│   ├── ProductNotPurchasableException.java
│   └── InsufficientStockException.java
├── security/
│   └── SecurityConfig.java
└── config/
    ├── CartProperties.java
    └── OpenApiConfig.java

src/main/resources/
├── application.yml
├── application-local.yml
├── db/migration/V1__create_tables.sql
└── db/local/R__seed.sql
```

## 7. Business rules

1. **One cart per user** (`UNIQUE carts.user_id`). The user is always the JWT `sub`; no endpoint takes a cart id or user id from the client.
2. The cart is **created lazily** on the first successful add. Reading a user's non‑existent cart returns `200` with an empty cart (never `404`).
3. The cart stores **only `productId` and `quantity`** (+ timestamps). Name, price, image and stock are fetched live on every read.
4. Quantity per line `1..10`. Adding a product already in the cart **increments** its line; if the new total exceeds 10 → `400 MAX_QUANTITY_EXCEEDED`.
5. At most **50 distinct products** per cart → `409 CART_LIMIT_REACHED` on the 51st.
6. **Add** requires the product to exist (`404 PRODUCT_NOT_FOUND`) and be purchasable (`409 PRODUCT_NOT_PURCHASABLE`), and the new line total to be ≤ available stock (`409 INSUFFICIENT_STOCK` with `unavailableItems`).
7. **Increasing** a quantity re‑checks purchasability and stock; **decreasing** never calls downstream services, so a user can always fix a `QUANTITY_EXCEEDS_STOCK` line.
8. If inventory-service is unavailable, adds/updates still succeed without the stock check (checkout is the real gate) and reads show `availableQuantity: null`. If product-service is unavailable, reads and adds fail with `503` because the cart cannot be priced or validated.
9. `subtotal` sums only **valid lines** (no issues). Lines with issues are still shown with their `lineTotal` (if priced) so the user can fix them.
10. The cart **never reserves stock** (see §2).
11. All writes for one cart are serialised by locking the cart row (`SELECT … FOR UPDATE`) inside a short transaction. **No HTTP call is made while a DB transaction is open.**
12. Every write updates `carts.updated_at`.
13. Delete operations are idempotent where the contract allows: `DELETE /api/v1/cart` and `DELETE /internal/v1/carts/{userId}` return `204` even when there is no cart. Removing a line that is not in the cart returns `404 CART_ITEM_NOT_FOUND`.
14. Response conventions for this service: `POST /cart/items` and `PATCH /cart/items/{productId}` return **`200` with the full enriched cart**; every `DELETE` returns **`204`** with no body.

## 8. Scheduled jobs

None. (Abandoned‑cart cleanup is future work: delete carts with `updated_at` older than 90 days.)

## 9. Links

| File | Content |
|---|---|
| [01-entities-and-er-diagram.md](01-entities-and-er-diagram.md) | Tables, ER diagram, Flyway DDL, sample data |
| [02-class-diagram.md](02-class-diagram.md) | Class diagram, DTO catalog, exceptions, mappers |
| [03-api-endpoints.md](03-api-endpoints.md) | Customer and internal endpoints |
| [04-sequence-flows.md](04-sequence-flows.md) | Get with enrichment, add item, update, remove, internal get/clear |
