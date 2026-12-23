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
| Product data, prices, purchasability | product-service (`POST /internal/products/batch`) |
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
| Application name | `cart-service` (callers use `shopmcp.services.cart-service`, locally `http://localhost:8085`) |
| Gateway prefixes | `/api/cart/**` |
| Internal prefix | `/internal/carts/**` (not routed by the gateway) |
| Scheduled jobs | none |

## 4. Dependencies

### 4.1 Services this service calls

| Service | Endpoint | Used by | Failure behaviour |
|---|---|---|---|
| product-service | `POST /internal/products/batch` | GET cart, add item, increase quantity | **Required.** Down / circuit open → `503 DOWNSTREAM_UNAVAILABLE`; timeout → `504 DOWNSTREAM_TIMEOUT` (the cart cannot be priced) |
| inventory-service | `POST /internal/inventory/availability` | GET cart, add item, increase quantity | **Optional (degraded).** GET: `availableQuantity: null`, `inStock: null`, no stock issues. Add/update: the stock check is skipped (checkout re‑checks) and a `WARN` is logged |

Both calls are idempotent reads: timeout 2 s, max 2 retries with backoff from 200 ms on transient errors, one circuit breaker per downstream (`product`, `inventory`).

### 4.2 Services that call this service

| Caller | Endpoint | When |
|---|---|---|
| order-service | `GET /internal/carts/{userId}` | Checkout: read raw lines |
| order-service | `DELETE /internal/carts/{userId}` | After the reservation succeeded |
| api-gateway | `/api/cart/**` | Customers (REST, and mcp-server cart tools through the gateway). The gateway validates the token and forwards the caller as `X-User-*` headers |

## 5. Configuration

`application.yml` holds literal values only (no `${VAR:default}` placeholders). Any key can be overridden with Spring's relaxed binding of its property path (upper case, `.` → `_`, `-` dropped), e.g. `SERVER_ADDRESS`, `SHOPMCP_FIREBASE_EMULATORHOST`, `SHOPMCP_CART_MAXLINES`. There are no security properties: the service validates no token (the gateway does, see §7 rule 15).

```yaml
server:
  port: 8085
  address: 127.0.0.1

spring:
  application:
    name: cart-service
  jackson:
    default-property-inclusion: non_null

shopmcp:
  firebase:
    project-id: <cart-service Firebase project id>
    credentials-path: secrets/cart-service.json
  services:
    product-service: http://localhost:8083
    inventory-service: http://localhost:8084
  cart:
    max-lines: 50
    max-quantity-per-line: 10
    downstream-timeout: 2s

management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health.probes.enabled: true

springdoc:
  paths-to-exclude: /internal/**
  swagger-ui.path: /swagger-ui.html
```

| Property (env override) | Default | Description |
|---|---|---|
| `server.port` (`SERVER_PORT`) | `8085` | HTTP port |
| `server.address` (`SERVER_ADDRESS`) | `127.0.0.1` | Bind address. Only the same machine (gateway, other services) can reach the service, which is what protects `/internal/**`. In a container / Kubernetes deployment set `0.0.0.0` inside the private network and expose only the gateway |
| `shopmcp.firebase.project-id` (`SHOPMCP_FIREBASE_PROJECTID`) | the service's own project | Firebase / Firestore project of cart-service |
| `shopmcp.firebase.credentials-path` (`SHOPMCP_FIREBASE_CREDENTIALSPATH`) | `secrets/cart-service.json` | Service-account JSON (kept out of git). Not read when an emulator is used |
| `shopmcp.firebase.emulator-host` (`SHOPMCP_FIREBASE_EMULATORHOST`) | unset | `host:port` of a Firestore emulator. Not in `application.yml`; unset = real Firestore |
| `shopmcp.firebase.database-id` (`SHOPMCP_FIREBASE_DATABASEID`) | `(default)` | Firestore database id |
| `shopmcp.services.product-service` (`SHOPMCP_SERVICES_PRODUCTSERVICE`) | `http://localhost:8083` | Base URL of product-service |
| `shopmcp.services.inventory-service` (`SHOPMCP_SERVICES_INVENTORYSERVICE`) | `http://localhost:8084` | Base URL of inventory-service |
| `shopmcp.cart.max-lines` (`SHOPMCP_CART_MAXLINES`) | `50` | Max distinct products per cart (≤ 100, the product batch limit) |
| `shopmcp.cart.max-quantity-per-line` (`SHOPMCP_CART_MAXQUANTITYPERLINE`) | `10` | Max quantity per line |
| `shopmcp.cart.downstream-timeout` (`SHOPMCP_CART_DOWNSTREAMTIMEOUT`) | `2s` | Timeout of the product / inventory calls |

Bound to `CartProperties` (`@ConfigurationProperties("shopmcp.cart")`), `FirebaseProperties` (`shopmcp.firebase`) and `ServiceUrls` (`shopmcp.services`).

## 6. Package structure

```
cart-service/src/main/java/com/shopmcp/cart/
├── CartServiceApplication.java
├── controller/
│   ├── CartController.java              # /api/cart/**
│   └── InternalCartController.java      # /internal/carts/{userId}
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
│   ├── InternalWebClientFactory.java    # adds X-Correlation-Id and, for a gateway user, X-User-Id
│   └── dto/  ProductBatchRequest, ProductSnapshotDto, AvailabilityRequest, AvailabilityDto
├── exception/
│   ├── CartItemNotFoundException.java
│   ├── CartLimitReachedException.java
│   ├── MaxQuantityExceededException.java
│   ├── ProductNotFoundException.java
│   ├── ProductNotPurchasableException.java
│   └── InsufficientStockException.java
├── security/
│   ├── GatewayUserFilter.java           # X-User-* headers → CurrentUser + GatewayAuthentication
│   ├── GatewayHeaders.java              # X-User-Id, X-User-Email, X-User-Name, X-User-Roles, X-User-Permissions
│   ├── GatewayAuthentication.java       # authorities ROLE_<role>
│   ├── GatewayPermissions.java          # X-User-Permissions in the Reactor context
│   ├── CurrentUser.java  CurrentUserResolver.java
│   ├── SecurityConfig.java              # anyExchange().permitAll(), stateless
│   └── ShopSecurity.java  SecuritySupportConfig.java  ProblemDetail* handlers
└── config/
    ├── CartProperties.java
    └── OpenApiConfig.java

src/main/resources/
├── application.yml
└── firestore.indexes.json
```

## 7. Business rules

1. **One cart per user** (`UNIQUE carts.user_id`). The user is always `X-User-Id`, which the gateway sets from the token's `sub`; no endpoint takes a cart id or user id from the client.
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
13. Delete operations are idempotent where the contract allows: `DELETE /api/cart` and `DELETE /internal/carts/{userId}` return `204` even when there is no cart. Removing a line that is not in the cart returns `404 CART_ITEM_NOT_FOUND`.
14. Response conventions for this service: `POST /cart/items` and `PATCH /cart/items/{productId}` return **`200` with the full enriched cart**; every `DELETE` returns **`204`** with no body.
15. **The gateway authenticates and authorises; cart-service only reads the caller.** The api-gateway validates the Firebase ID token, runs the session check and its rule table, strips client-sent `X-User-*` headers and sets `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles`, `X-User-Permissions`. `GatewayUserFilter` turns them into the `CurrentUser`; `SecurityConfig` permits every exchange. No `X-User-Id` → anonymous → `401 UNAUTHORIZED` on every `/api/cart/**` endpoint. `/internal/**` has no token check: it is protected by the network (`server.address: 127.0.0.1`, or a private network where only the gateway is exposed).

## 8. Scheduled jobs

None. (Abandoned‑cart cleanup is future work: delete carts with `updated_at` older than 90 days.)

## 9. Links

| File | Content |
|---|---|
| [01-entities-and-er-diagram.md](01-entities-and-er-diagram.md) | Tables, ER diagram, Flyway DDL, sample data |
| [02-class-diagram.md](02-class-diagram.md) | Class diagram, DTO catalog, exceptions, mappers |
| [03-api-endpoints.md](03-api-endpoints.md) | Customer and internal endpoints |
| [04-sequence-flows.md](04-sequence-flows.md) | Get with enrichment, add item, update, remove, internal get/clear |
