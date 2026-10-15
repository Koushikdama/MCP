# 09 — Order Service

## 1. Purpose

Order-service owns **orders, order items and their status history**, and is the **orchestrator** of the purchase saga. It turns a cart into an order, holds stock through inventory-service, charges the customer through payment-service, and runs **compensations** (release stock, refund, return stock) when a step fails. It also gives vendors a view of *only their own* items and lets them ship them.

## 2. Responsibilities

**Owns**
- Checkout: cart → order snapshot (prices, names, address copied at checkout time), with `Idempotency-Key`.
- Payment orchestration: charge → commit reservation → `CONFIRMED`, or `PAYMENT_FAILED` / compensation.
- Order lifecycle and the state machine in [API conventions §6.1](../01-cross-cutting/01-api-conventions.md#61-order-status-state-machine-business-rule-shared-by-orderservice-mcp-tools-and-docs).
- Per-item fulfilment (`PENDING → SHIPPED → DELIVERED`, or `CANCELLED`) and derived order status (`PARTIALLY_SHIPPED`, `SHIPPED`).
- Cancellation by user or admin (any caller holding `orders:manage`), including refund + stock return after confirmation.
- Order number generation (`ORD-yyyyMMdd-XXXXXX`).
- Idempotency records for `checkout` and `pay` (24 h).
- Expiry of unpaid orders (15 minutes) and clean-up of idempotency records.
- Sending order notifications (fire-and-forget).

**Not responsible for**
| Concern | Owner |
|---|---|
| Cart contents | cart-service |
| Live product prices, names, purchasability | product-service |
| Stock levels, reservations, reservation TTL sweeper | inventory-service |
| Charging / refunding money, card and UPI details | payment-service |
| Addresses | user-service |
| Vendor status (`APPROVED`, `SUSPENDED`) and `userId → vendorId` | vendor-service |
| Delivering notifications (in-app, email) | notification-service |

## 3. At a glance

| Item | Value |
|---|---|
| Port | `8086` |
| Database | `order_db` (MySQL 8.4, user `order_svc`) |
| Base package | `com.shopmcp.order` |
| Eureka name | `order-service` |
| Gateway prefixes | `/api/v1/orders/**`, `/api/v1/vendor/orders/**`, `/api/v1/admin/orders/**` |
| Internal endpoints | **None.** Order-service is a pure caller; no other service calls it |
| Scheduled jobs | `OrderExpiryJob` (every 60 s), `IdempotencyCleanupJob` (hourly) |

## 4. Dependencies

### 4.1 Services it calls (all via `lb://`, `X-Internal-Token`, `X-Correlation-Id`, `X-User-Id`)

| Downstream | Endpoint | Used by | Timeout / retry | Failure handling |
|---|---|---|---|---|
| cart-service | `GET /internal/v1/carts/{userId}` | checkout | 2 s, 2 retries | 503/504 → checkout fails, nothing persisted |
| cart-service | `DELETE /internal/v1/carts/{userId}` | checkout | 2 s, 1 retry | **Best effort.** Logged at WARN, order still succeeds |
| user-service | `GET /internal/v1/users/{userId}/addresses/{addressId}` | checkout | 2 s, 2 retries | 404 → `ADDRESS_NOT_FOUND` |
| product-service | `POST /internal/v1/products/batch` | checkout | 2 s, 2 retries | Missing / not purchasable → `PRODUCT_NOT_PURCHASABLE` |
| inventory-service | `POST /internal/v1/inventory/reservations` | checkout | 2 s, **1 retry** (idempotent by `orderId`) | 409 → `INSUFFICIENT_STOCK`; 503 → order `CANCELLED`, 503 |
| inventory-service | `POST /internal/v1/inventory/reservations/{id}/commit` | pay, expiry recovery | 2 s, 2 retries (idempotent) | 409 `RESERVATION_NOT_ACTIVE` → refund + `CANCELLED` |
| inventory-service | `POST /internal/v1/inventory/reservations/{id}/release` | cancel (unpaid), expiry | 2 s, 2 retries (idempotent if `RELEASED`/`EXPIRED`) | Called **before** the order is cancelled. 404 → nothing held, continue; **409 `RESERVATION_NOT_ACTIVE` = already `COMMITTED` (payment won the race) → do not cancel, re-read the order**; 503 → order left unchanged (user gets 503, job retries next run) |
| inventory-service | `POST /internal/v1/inventory/returns` | cancel after confirm | 2 s, 2 retries on 503/timeout only (replay-safe per `orderId+productId`) | Requires the order's reservation to be `COMMITTED`. 404 `RESERVATION_NOT_FOUND` / 409 `RESERVATION_NOT_ACTIVE` / 400 `VALIDATION_FAILED` are not retried. Any failure → ERROR log + metric; manual follow-up |
| payment-service | `POST /internal/v1/payments` | pay | **5 s, no automatic retry** | 503/504 → "unknown outcome", client retries with same key |
| payment-service | `POST /internal/v1/payments/{paymentId}/refunds` | cancel after confirm, expired-reservation race, expiry recovery | 5 s, 2 retries (idempotent by key) | 503 → cancel aborted and rolled back |
| vendor-service | `GET /internal/v1/vendors/by-user/{userId}` | all `/vendor/**` endpoints | 2 s, 2 retries, **cached 60 s** | 404 or status ≠ `APPROVED` → 403 `VENDOR_NOT_ACTIVE` |
| notification-service | `POST /internal/v1/notifications` | all state changes | 2 s, no retry | **Fire-and-forget.** Never fails the business request |

### 4.2 Who calls order-service
| Caller | How |
|---|---|
| api-gateway | Public, vendor and admin routes (JWT relayed) |
| mcp-server | Through the gateway with the user's JWT (`checkout`, `pay_order`, `cancel_order`, `list_orders`, `vendor_ship_item`, `admin_*`) |

### 4.3 Notifications sent

| Event | `type` | `recipientType` → `recipientId` | Channels |
|---|---|---|---|
| Checkout succeeded | `ORDER_PLACED` | `USER` → order `user_id` | `IN_APP` |
| Payment succeeded | `ORDER_CONFIRMED` | `USER` → `user_id` | `IN_APP`, `EMAIL` |
| Payment succeeded | `NEW_ORDER_FOR_VENDOR` | `VENDOR` → each **distinct** `vendor_id` in the order | `IN_APP`, `EMAIL` |
| Payment declined | `PAYMENT_FAILED` | `USER` → `user_id` | `IN_APP` |
| Order cancelled (any reason) | `ORDER_CANCELLED` | `USER` → `user_id`; plus `VENDOR` → each vendor **if the order had been confirmed** | `IN_APP`, `EMAIL` |
| Item shipped | `ORDER_SHIPPED` | `USER` → `user_id` | `IN_APP`, `EMAIL` |
| Admin marks delivered | `ORDER_DELIVERED` | `USER` → `user_id` | `IN_APP` |

All notifications use `referenceType: "ORDER"`, `referenceId: <orderId>`.

## 5. Configuration

```yaml
server:
  port: 8086

spring:
  application:
    name: order-service
  r2dbc:
    url: r2dbc:mysql://${DB_HOST:localhost}:3306/order_db?serverZoneId=UTC
    username: ${DB_USER:order_svc}
    password: ${DB_PASSWORD:order_pwd}
    pool: { initial-size: 5, max-size: 20, max-idle-time: 30m, validation-query: SELECT 1 }
  flyway:
    url: jdbc:mysql://${DB_HOST:localhost}:3306/order_db
    user: ${DB_USER:order_svc}
    password: ${DB_PASSWORD:order_pwd}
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
  order:
    currency: INR
    payment-window: 15m                 # expires_at = created_at + 15 min (then aligned to reservation expiresAt)
    payment-lock-lease: 30s             # max time one /pay call may hold the order
    shipping:
      free-threshold: 499.00            # subtotal >= 499 → free shipping
      fee: 49.00
    expiry-job:
      fixed-delay: 60s
      batch-size: 100
      concurrency: 4
    idempotency:
      ttl: 24h
      stale-claim-after: 2m             # an unfinished claim older than this may be taken over
      cleanup-cron: "0 0 * * * *"       # hourly
  clients:
    payment-timeout: 5s
    default-timeout: 2s
    vendor-cache-ttl: 60s

resilience4j:
  circuitbreaker:
    configs:
      default:
        sliding-window-type: COUNT_BASED
        sliding-window-size: 20
        failure-rate-threshold: 50
        wait-duration-in-open-state: 30s
        permitted-number-of-calls-in-half-open-state: 3
    instances:
      cart: { base-config: default }
      user: { base-config: default }
      product: { base-config: default }
      inventory: { base-config: default }
      payment: { base-config: default }
      vendor: { base-config: default }
      notification: { base-config: default }

management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health.probes.enabled: true
```

| Env var | Default | Description |
|---|---|---|
| `DB_HOST` | `localhost` | MySQL host |
| `DB_USER` | `order_svc` | DB user (granted on `order_db` only) |
| `DB_PASSWORD` | `order_pwd` | DB password |
| `AUTH_JWKS_URI` | `http://localhost:8081/.well-known/jwks.json` | JWKS used to validate JWTs |
| `EUREKA_URL` | `http://localhost:8761/eureka` | Eureka server |
| `INTERNAL_TOKEN` | `change-me-local-only` | Shared secret sent as `X-Internal-Token` |
| `SPRING_PROFILES_ACTIVE` | `local` | `local` = console logs + seed data |

## 6. Package structure

```
order-service/src/main/java/com/shopmcp/order/
├── OrderServiceApplication.java              # @EnableScheduling, @EnableR2dbcAuditing
├── controller/
│   ├── OrderController.java                  # /api/v1/orders/**
│   ├── VendorOrderController.java            # /api/v1/vendor/orders/**   @PreAuthorize VENDOR
│   └── AdminOrderController.java             # /api/v1/admin/orders/**    @PreAuthorize hasAuthority orders:read | orders:manage
├── service/
│   ├── CheckoutService.java                  # checkout saga
│   ├── PaymentOrchestrationService.java      # pay saga
│   ├── OrderCancellationService.java         # user / admin / system cancellation + compensation
│   ├── FulfilmentService.java                # vendor ship, admin deliver, order status recompute
│   ├── OrderQueryService.java                # user / vendor / admin reads
│   ├── OrderStateMachine.java                # allowed transitions (§6.1) — single source of truth
│   ├── OrderPersistenceService.java          # transactional writes: order + items + history
│   ├── IdempotencyService.java               # claim / replay / complete / abandon
│   ├── VendorContextService.java             # userId → APPROVED vendorId (cached 60 s)
│   ├── OrderNotifier.java                    # builds NotificationRequestDto, fire-and-forget
│   ├── PricingCalculator.java                # subtotal, shipping fee, total
│   └── OrderNumberGenerator.java             # ORD-yyyyMMdd-XXXXXX
├── repository/
│   ├── OrderRepository.java                  # R2dbcRepository<Order, String>
│   ├── OrderItemRepository.java
│   ├── OrderStatusHistoryRepository.java
│   ├── IdempotencyRecordRepository.java
│   └── OrderQueryRepository.java             # DatabaseClient: dynamic filters, vendor scoping, conditional updates
├── entity/
│   ├── BaseEntity.java                       # Persistable<String>, created_at/updated_at
│   ├── Order.java  OrderItem.java  OrderStatusHistory.java  IdempotencyRecord.java
│   └── OrderStatus.java  FulfilmentStatus.java  CancellationReason.java
│       ChangedByRole.java  IdempotencyScope.java  PaymentStatusSnapshot.java
├── dto/
│   ├── request/   CheckoutRequest, PayOrderRequest, CancelOrderRequest, AdminCancelOrderRequest, ShipItemRequest
│   └── response/  OrderResponse, OrderSummaryResponse, OrderItemResponse, ShippingAddressResponse,
│                  PaymentSummaryResponse, StatusHistoryResponse, AdminOrderResponse, AdminOrderSummaryResponse,
│                  VendorOrderResponse, VendorOrderItemResponse, UnavailableItemResponse
├── mapper/
│   └── OrderMapper.java  VendorOrderMapper.java
├── client/
│   ├── CartClient.java  UserClient.java  ProductClient.java  InventoryClient.java
│   ├── PaymentClient.java  VendorClient.java  NotificationClient.java
│   └── dto/  CartDto, CartLineDto, AddressDto, ProductBatchRequest, ProductSnapshotDto,
│             ReservationRequest, ReservationItemDto, ReservationDto, StockReturnRequest, StockReturnResultDto,
│             ChargeRequest, RefundRequest, PaymentDto, VendorSummaryDto, NotificationRequestDto
├── exception/
│   ├── OrderNotFoundException, OrderItemNotFoundException, InvalidOrderStateException, OrderExpiredException,
│   ├── PaymentDeclinedException, CartEmptyException, AddressNotFoundException, ProductNotPurchasableException,
│   ├── InsufficientStockException, VendorNotActiveException, InvalidPaymentDetailsException,
│   ├── IdempotencyKeyReusedException, IdempotencyRequestInProgressException,
│   └── ReservationNotActiveException, StockReturnRejectedException (client-level, never returned to callers)
├── security/
│   └── SecurityConfig.java                   # path rules + @EnableReactiveMethodSecurity
├── scheduler/
│   ├── OrderExpiryJob.java
│   └── IdempotencyCleanupJob.java
└── config/
    ├── OrderProperties.java                  # @ConfigurationProperties("shopmcp.order")
    ├── ClientProperties.java                 # @ConfigurationProperties("shopmcp.clients")
    ├── WebClientConfig.java                  # one WebClient per downstream, base URL lb://<name>
    ├── IdempotencyKeyArgumentResolver.java   # @IdempotencyKey String header → 400 if missing / not UUID
    └── OpenApiConfig.java
```

## 7. Business rules

1. **Prices are snapshotted at checkout** from product-service's *current* price (`ProductSnapshotDto.price`), never from the client or the cart. Prices are tax-inclusive.
2. **Shipping fee:** `subtotal >= 499.00` → `0.00`, otherwise `49.00`. `total_amount = subtotal + shipping_fee`. All money `DECIMAL(12,2)`, `RoundingMode.HALF_UP`, currency `INR` only.
3. **Order number** = `ORD-` + UTC date `yyyyMMdd` + `-` + 6 random Crockford base32 characters (`0-9 A-Z` without `I L O U`), e.g. `ORD-20261014-7KQ2M9`. Unique index; on collision regenerate (max 3 attempts).
4. **Shipping address is copied** onto the order. Later address edits never change an order.
5. **Payment deadline:** `expires_at = created_at + 15 min`, then overwritten with the reservation's `expiresAt` so both clocks agree. A pay attempt after `expires_at` → `409 ORDER_EXPIRED`.
6. **State machine** ([§6.1](../01-cross-cutting/01-api-conventions.md)) is enforced by `OrderStateMachine` **and** by conditional SQL (`WHERE status IN (...) AND version = ?`). A lost race → `409 INVALID_ORDER_STATE`.
7. **Idempotency** on `checkout` and `pay`: key = `(user_id, scope, Idempotency-Key)`. Same request hash → original status and body replayed; different hash → `422 IDEMPOTENCY_KEY_REUSED`; same key still running → `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`. Records live 24 h.
8. **Only final outcomes are stored** for replay (see [03-api-endpoints §0.3](03-api-endpoints.md#03-idempotency-what-is-stored)). "Unknown outcome" errors (payment 503/504) are never stored, so the client's retry with the *same* key re-executes and payment-service replays the original charge.
9. **One payment at a time per order.** `/pay` takes a 30-second lease (`payment_lock_until`) with a conditional update; a second concurrent `/pay` (any key) or a cancel during payment → `409 INVALID_ORDER_STATE`. The expiry job skips leased orders.
10. **Payment idempotency key sent to payment-service** = `"pay:" + orderId + ":" + clientIdempotencyKey`. Refund key = `"refund:" + orderId` (one full refund per order in v1).
11. **Cancellation rules** (user and admin): `PENDING_PAYMENT` / `PAYMENT_FAILED` (with no captured payment and no payment in progress) → release reservation **first**, then cancel; if inventory says the reservation is already `COMMITTED` (409 `RESERVATION_NOT_ACTIVE`) a payment won the race, so the order is **not** cancelled; `CONFIRMED` with **no** shipped item → refund + stock return; anything else → `409 INVALID_ORDER_STATE`. Admin cancel requires a reason.
12. **Vendors only see their own items**, and only for orders that were paid (`confirmed_at IS NOT NULL`). They never see other vendors' items, the order total, or payment data. An order with no items for the vendor → `404 ORDER_NOT_FOUND`.
13. **Vendor must be `APPROVED`** (resolved from vendor-service, cached 60 s). Otherwise `403 VENDOR_NOT_ACTIVE`.
14. **Shipping an item** requires item `PENDING` and order `CONFIRMED` or `PARTIALLY_SHIPPED`. After each shipment the order becomes `SHIPPED` when every non-cancelled item is shipped, else `PARTIALLY_SHIPPED`.
15. **Delivery** is marked by an admin (any caller holding `orders:manage`) for the whole order (`SHIPPED → DELIVERED`, all shipped items → `DELIVERED`).
16. **Ownership** is enforced in SQL: `findByIdAndUserId`, `vendor_id = :vendorId`. Someone else's order → `404`, never `403`.
17. **Every status change** writes one `order_status_history` row in the same transaction (who, role, reason). `changed_by_role` stays `USER | VENDOR | ADMIN | SYSTEM`; `ADMIN` means "admin‑permission holder acting via `/api/v1/admin/**`" (system `ADMIN` **or** a custom role such as `ORDER_MANAGER`), and `changed_by` identifies the person.
18. **Notifications never fail a request** (fire-and-forget with `onErrorResume` + WARN log).
19. **Compensation failures are loud:** logged at ERROR with `orderId`, counted in `order_compensation_failures_total{step}`.
20. **Admin endpoints are permission‑gated, not role‑gated.** `GET /admin/orders[/{orderId}]` needs `orders:read`; `POST /admin/orders/{orderId}/deliver` and `/cancel` need `orders:manage` (`@PreAuthorize("hasAuthority('…')")`). System `ADMIN` holds every permission; custom roles hold a subset (a `SUPPORT_AGENT` can view but gets `403 FORBIDDEN` on deliver/cancel). See [07-roles-and-permissions.md](../01-cross-cutting/07-roles-and-permissions.md) and [04-sequence-flows.md §5.3](04-sequence-flows.md#53-support-agent-can-view-cannot-deliver-permission-check).

## 8. Scheduled jobs

| Job | Schedule | What it does |
|---|---|---|
| `OrderExpiryJob` | `fixedDelay = 60 s` | Picks up to **100** orders with `status IN (PENDING_PAYMENT, PAYMENT_FAILED) AND expires_at < now AND (payment_lock_until IS NULL OR payment_lock_until < now)`, oldest first. For each: release the reservation first (`RELEASED`/`EXPIRED`/404 → continue; **409 `RESERVATION_NOT_ACTIVE` = already `COMMITTED`, a payment won → skip, never cancel a paid order**; 503 → skip, retry next run), then conditional update to `CANCELLED (PAYMENT_TIMEOUT)` guarded by `version` + unpaid status + free lease (so it can never overwrite a concurrent successful pay), then notify `ORDER_CANCELLED`. **Recovery branch:** if the order already has `payment_status = SUCCEEDED` (payment captured but commit failed earlier), it tries commit → `CONFIRMED`; if the reservation is gone it refunds → `CANCELLED (PAYMENT_TIMEOUT)`. Processes with `flatMap(..., concurrency 4)`; one failing order never stops the batch. |
| `IdempotencyCleanupJob` | `cron = 0 0 * * * *` (hourly) | `DELETE FROM idempotency_records WHERE expires_at < now LIMIT 1000`, repeated until fewer than 1000 rows are deleted. |

Both jobs run on every instance. That is safe because every write is conditional (`WHERE version = ?` / `WHERE expires_at < now`). With several instances, add ShedLock later to avoid duplicate work.

**Metrics:** `orders_placed_total`, `orders_confirmed_total`, `orders_cancelled_total{reason}`, `payments_failed_total`, `stock_reservation_failures_total`, `order_compensation_failures_total{step}`, `order_expiry_job_processed_total`, `idempotency_replays_total{scope}`.

## 9. Links

| File | Content |
|---|---|
| [01-entities-and-er-diagram.md](01-entities-and-er-diagram.md) | Tables, ER diagram, Flyway DDL, sample data |
| [02-class-diagram.md](02-class-diagram.md) | Class diagrams, DTO catalog, exceptions, mappers |
| [03-api-endpoints.md](03-api-endpoints.md) | Every endpoint with flows, errors and curl |
| [04-sequence-flows.md](04-sequence-flows.md) | Saga sequence diagrams, state diagrams, compensation matrix |
