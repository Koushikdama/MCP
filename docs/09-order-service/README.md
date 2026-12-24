# 09 — Order Service

## 1. Purpose

Order-service owns **orders, order items and their status history**, and is the **orchestrator** of the purchase saga. It turns a cart into an order, holds stock through inventory-service, charges the customer through payment-service, and runs **compensations** (release stock, refund, return stock) when a step fails. It also exposes **fulfilments**, the order lines a shop has to ship: a shop owner sees and ships only the lines of their own shop, staff with `orders:read` see the lines of every shop.

## 2. Responsibilities

**Owns**
- Checkout: cart → order snapshot (prices, names, address copied at checkout time), with `Idempotency-Key`.
- Payment orchestration: charge → commit reservation → `CONFIRMED`, or `PAYMENT_FAILED` / compensation.
- Order lifecycle and the state machine in [API conventions §6.1](../01-cross-cutting/01-api-conventions.md#61-order-status-state-machine-business-rule-shared-by-orderservice-mcp-tools-and-docs).
- Per-item fulfilment (`PENDING → SHIPPED → DELIVERED`, or `CANCELLED`) and derived order status (`PARTIALLY_SHIPPED`, `SHIPPED`), exposed as the role-neutral resource `/api/fulfilments`.
- Cancellation by the order owner or by any caller holding `orders:manage` (staff), including refund + stock return after confirmation.
- Order number generation (`ORD-yyyyMMdd-XXXXXX`).
- Idempotency records for `checkout` and `pay` (24 h).
- Expiry of unpaid orders (15 minutes) and clean-up of idempotency records.
- Sending order notifications (fire-and-forget).
- Coupons: rules, usage counting and the discount on each order line.
- Customer returns: request, decision, refund and stock return.
- Vendor earnings, commission and the record of payouts.
- Customer queries and feedback.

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
| Application name | `order-service` |
| Gateway prefixes | `/api/orders/**`, `/api/fulfilments/**` |
| Internal endpoints | **None.** Order-service is a pure caller; no other service calls it |
| Scheduled jobs | `OrderExpiryJob` (every 60 s), `IdempotencyCleanupJob` (hourly) |

## 4. Dependencies

### 4.1 Services it calls (base URLs from `shopmcp.services.*`; headers `X-Correlation-Id` and, for a gateway user, `X-User-Id`; no internal token)

| Downstream | Endpoint | Used by | Timeout / retry | Failure handling |
|---|---|---|---|---|
| cart-service | `GET /internal/carts/{userId}` | checkout | 2 s, 2 retries | 503/504 → checkout fails, nothing persisted |
| cart-service | `DELETE /internal/carts/{userId}` | checkout | 2 s, 1 retry | **Best effort.** Logged at WARN, order still succeeds |
| user-service | `GET /internal/users/{userId}/addresses/{addressId}` | checkout | 2 s, 2 retries | 404 → `ADDRESS_NOT_FOUND` |
| product-service | `POST /internal/products/batch` | checkout | 2 s, 2 retries | Missing / not purchasable → `PRODUCT_NOT_PURCHASABLE` |
| inventory-service | `POST /internal/inventory/reservations` | checkout | 2 s, **1 retry** (idempotent by `orderId`) | 409 → `INSUFFICIENT_STOCK`; 503 → order `CANCELLED`, 503 |
| inventory-service | `POST /internal/inventory/reservations/{id}/commit` | pay, expiry recovery | 2 s, 2 retries (idempotent) | 409 `RESERVATION_NOT_ACTIVE` → refund + `CANCELLED` |
| inventory-service | `POST /internal/inventory/reservations/{id}/release` | cancel (unpaid), expiry | 2 s, 2 retries (idempotent if `RELEASED`/`EXPIRED`) | Called **before** the order is cancelled. 404 → nothing held, continue; **409 `RESERVATION_NOT_ACTIVE` = already `COMMITTED` (payment won the race) → do not cancel, re-read the order**; 503 → order left unchanged (user gets 503, job retries next run) |
| inventory-service | `POST /internal/inventory/returns` | cancel after confirm | 2 s, 2 retries on 503/timeout only (replay-safe per `orderId+productId`) | Requires the order's reservation to be `COMMITTED`. 404 `RESERVATION_NOT_FOUND` / 409 `RESERVATION_NOT_ACTIVE` / 400 `VALIDATION_FAILED` are not retried. Any failure → ERROR log + metric; manual follow-up |
| payment-service | `POST /internal/payments` | pay | **5 s, no automatic retry** | 503/504 → "unknown outcome", client retries with same key |
| payment-service | `POST /internal/payments/{paymentId}/refunds` | cancel after confirm, expired-reservation race, expiry recovery | 5 s, 2 retries (idempotent by key) | 503 → cancel aborted and rolled back |
| vendor-service | `GET /internal/vendors/by-user/{userId}` | `/api/fulfilments/**` for callers without `orders:read` (own shop), and every ship | 2 s, 2 retries, **cached 60 s** | 404 or status ≠ `APPROVED` → 403 `VENDOR_NOT_ACTIVE` |
| notification-service | `POST /internal/notifications` | all state changes | 2 s, no retry | **Fire-and-forget.** Never fails the business request |

### 4.2 Who calls order-service
| Caller | How |
|---|---|
| api-gateway | Customer, staff and shop-owner routes. The gateway validates the token and forwards the caller as `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions` (effective permissions) |
| mcp-server | Through the gateway with the user's token (`checkout`, `pay_order`, `cancel_order`, `list_orders`, `vendor_ship_item`, `admin_*`) |
| product-service | `GET /internal/orders/deliveries` before it accepts a review |

### 4.3 Notifications sent

| Event | `type` | `recipientType` → `recipientId` | Channels |
|---|---|---|---|
| Checkout succeeded | `ORDER_PLACED` | `USER` → order `user_id` | `IN_APP` |
| Payment succeeded | `ORDER_CONFIRMED` | `USER` → `user_id` | `IN_APP`, `EMAIL` |
| Payment succeeded | `NEW_ORDER_FOR_VENDOR` | `VENDOR` → each **distinct** `vendor_id` in the order | `IN_APP`, `EMAIL` |
| Payment declined | `PAYMENT_FAILED` | `USER` → `user_id` | `IN_APP` |
| Order cancelled (any reason) | `ORDER_CANCELLED` | `USER` → `user_id`; plus `VENDOR` → each vendor **if the order had been confirmed** | `IN_APP`, `EMAIL` |
| Item shipped | `ORDER_SHIPPED` | `USER` → `user_id` | `IN_APP`, `EMAIL` |
| Staff marks delivered | `ORDER_DELIVERED` | `USER` → `user_id` | `IN_APP` |
| Return requested | `RETURN_REQUESTED` | `VENDOR` → the line's `vendorId` | `IN_APP`, `EMAIL` |
| Return finished or rejected | `RETURN_COMPLETED`, `RETURN_REJECTED` | `USER` → the buyer | `IN_APP`, `EMAIL` |
| Customer writes | `SUPPORT_QUERY_RECEIVED` | `ADMINS` | `IN_APP` |
| Staff answers / closes | `SUPPORT_REPLY` / `SUPPORT_CLOSED` | `USER` → the writer | `IN_APP`, `EMAIL` / `IN_APP` |
| Payout recorded | `PAYOUT_PAID` | `VENDOR` | `IN_APP`, `EMAIL` |

Order notifications use `referenceType: "ORDER"`, `referenceId: <orderId>`; the others refer to their return, query or payout.

## 5. Configuration

`application.yml` holds literal values only (no `${VAR:default}` placeholders). Any key can be overridden with Spring's relaxed binding of its property path (upper case, `.` → `_`, `-` dropped), e.g. `SERVER_ADDRESS`, `SHOPMCP_FIREBASE_EMULATORHOST`, `SHOPMCP_SCHEDULING_ENABLED`. There are no security properties: order-service validates no token and checks no internal token (see §7 rule 20).

```yaml
server:
  port: 8086
  address: 127.0.0.1

spring:
  application:
    name: order-service
  jackson:
    default-property-inclusion: non_null

shopmcp:
  firebase:
    project-id: <order-service Firebase project id>
    credentials-path: secrets/order-service.json
  services:
    cart-service: http://localhost:8085
    user-service: http://localhost:8081
    product-service: http://localhost:8083
    inventory-service: http://localhost:8084
    payment-service: http://localhost:8087
    notification-service: http://localhost:8088
    vendor-service: http://localhost:8082
  scheduling:
    enabled: true                       # false = no OrderExpiryJob / IdempotencyCleanupJob on this instance
  order:
    payment-window: 15m                 # expires_at = created_at + 15 min (then aligned to reservation expiresAt)
    payment-lock-lease: 30s             # max time one /pay call may hold the order
    reservation-ttl-minutes: 15
    shipping:
      free-threshold: 499.00            # subtotal >= 499 → free shipping
      fee: 49.00
    expiry-job:
      fixed-delay: 60s
      initial-delay: 30s
      batch-size: 100
      concurrency: 4
    idempotency:
      ttl: 24h
      stale-claim-after: 2m             # an unfinished claim older than this may be taken over
      cleanup-cron: "0 0 * * * *"       # hourly
      cleanup-batch-size: 1000
  clients:
    default-timeout: 5s
    payment-timeout: 5s
    vendor-cache-ttl: 60s
    vendor-cache-size: 10000

management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health.probes.enabled: true

springdoc:
  paths-to-exclude: /internal/**
  swagger-ui.path: /swagger-ui.html
```

| Property (env override) | Default | Description |
|---|---|---|
| `server.port` (`SERVER_PORT`) | `8086` | HTTP port |
| `server.address` (`SERVER_ADDRESS`) | `127.0.0.1` | Bind address. Only the same machine (the gateway) can reach the service. In a container / Kubernetes deployment set `0.0.0.0` inside the private network and expose only the gateway |
| `shopmcp.firebase.project-id` (`SHOPMCP_FIREBASE_PROJECTID`) | the service's own project | Firebase / Firestore project of order-service |
| `shopmcp.firebase.credentials-path` (`SHOPMCP_FIREBASE_CREDENTIALSPATH`) | `secrets/order-service.json` | Service-account JSON (kept out of git). Not read when an emulator is used |
| `shopmcp.firebase.emulator-host` (`SHOPMCP_FIREBASE_EMULATORHOST`) | unset | `host:port` of a Firestore emulator. Not in `application.yml`; unset = real Firestore |
| `shopmcp.firebase.database-id` (`SHOPMCP_FIREBASE_DATABASEID`) | `(default)` | Firestore database id |
| `shopmcp.services.<name>` (e.g. `SHOPMCP_SERVICES_PAYMENTSERVICE`) | `http://localhost:<port>` | Base URL of each downstream service (cart, user, product, inventory, payment, notification, vendor) |
| `shopmcp.scheduling.enabled` (`SHOPMCP_SCHEDULING_ENABLED`) | `true` | `false` turns off `@EnableScheduling` (`SchedulingConfig`), so neither job runs on this instance (tests, extra replicas) |
| `shopmcp.order.idempotency.cleanup-cron` (`SHOPMCP_ORDER_IDEMPOTENCY_CLEANUPCRON`) | `0 0 * * * *` | Schedule of `IdempotencyCleanupJob` |
| `shopmcp.order.expiry-job.fixed-delay` (`SHOPMCP_ORDER_EXPIRYJOB_FIXEDDELAY`) | `60s` | Delay between `OrderExpiryJob` runs |
| `SPRING_PROFILES_ACTIVE` | — | Standard Spring profile switch |

Bound to `OrderProperties` (`shopmcp.order`), `ClientProperties` (`shopmcp.clients`), `ServiceUrls` (`shopmcp.services`) and `FirebaseProperties` (`shopmcp.firebase`).

## 6. Package structure

```
order-service/src/main/java/com/shopmcp/order/
├── OrderServiceApplication.java
├── controller/
│   ├── OrderController.java                  # /api/orders/**          gateway rules orders-place, orders-read, orders-cancel, orders-deliver
│   └── FulfilmentController.java             # /api/fulfilments/**     gateway rules fulfilments-read, fulfilments-ship
├── service/
│   ├── CheckoutService.java                  # checkout saga
│   ├── PaymentOrchestrationService.java      # pay saga
│   ├── OrderCancellationService.java         # own / staff (orders:manage) / system cancellation + compensation
│   ├── FulfilmentService.java                # fulfilment list/get/ship (own shop or orders:read), staff deliver, status roll-up
│   ├── FulfilmentFilter.java                 # fulfilment filters: vendorId (orders:read only), orderId, status, from, to
│   ├── OrderQueryService.java                # own / all-orders (orders:read) reads
│   ├── OrderFilter.java                      # list filters: status, userId, vendorId, from, to
│   ├── OrderStateMachine.java                # allowed transitions (§6.1) — single source of truth
│   ├── OrderPersistenceService.java          # transactional writes: order + items + history
│   ├── IdempotencyService.java               # claim / replay / complete / abandon
│   ├── StoreContextService.java              # caller's own shop: userId → APPROVED vendorId (cached 60 s)
│   ├── OrderNotifier.java                    # builds NotificationRequestDto, fire-and-forget
│   ├── PricingCalculator.java                # subtotal, shipping fee, total
│   └── OrderNumberGenerator.java             # ORD-yyyyMMdd-XXXXXX
├── repository/
│   ├── OrderRepository.java                  # R2dbcRepository<Order, String>
│   ├── OrderItemRepository.java
│   ├── OrderStatusHistoryRepository.java
│   ├── IdempotencyRecordRepository.java
│   ├── OrderQueryRepository.java             # DatabaseClient: dynamic filters, conditional updates
│   ├── FulfilmentRepository.java             # Firestore `fulfilments` projection: find by id, search, count
│   └── FulfilmentDocumentMapper.java         # Fulfilment <-> Firestore document
├── entity/
│   ├── BaseEntity.java                       # Persistable<String>, created_at/updated_at
│   ├── Order.java  OrderItem.java  OrderStatusHistory.java  IdempotencyRecord.java  Fulfilment.java
│   └── OrderStatus.java  FulfilmentStatus.java  CancellationReason.java
│       ChangedByRole.java  IdempotencyScope.java  PaymentStatusSnapshot.java
├── dto/
│   ├── request/   CheckoutRequest, PayOrderRequest, CancelOrderRequest, ShipItemRequest
│   └── response/  OrderResponse, OrderSummaryResponse, OrderItemResponse, ShippingAddressResponse,
│                  PaymentSummaryResponse, StatusHistoryResponse, FulfilmentResponse, PageResponse,
│                  UnavailableItemResponse
├── mapper/
│   └── OrderMapper.java  FulfilmentMapper.java
├── client/
│   ├── CartClient.java  UserClient.java  ProductClient.java  InventoryClient.java
│   ├── PaymentClient.java  VendorClient.java  NotificationClient.java
│   ├── InternalWebClientFactory.java         # adds X-Correlation-Id and, for a gateway user, X-User-Id
│   └── dto/  CartDto, CartLineDto, AddressDto, ProductBatchRequest, ProductSnapshotDto,
│             ReservationRequest, ReservationItemDto, ReservationDto, StockReturnRequest, StockReturnResultDto,
│             ChargeRequest, RefundRequest, PaymentDto, VendorSummaryDto, NotificationRequestDto
├── exception/
│   ├── OrderNotFoundException, FulfilmentNotFoundException, InvalidOrderStateException, OrderExpiredException,
│   ├── PaymentDeclinedException, CartEmptyException, AddressNotFoundException, ProductNotPurchasableException,
│   ├── InsufficientStockException, VendorNotActiveException, InvalidPaymentDetailsException,
│   ├── IdempotencyKeyReusedException, IdempotencyRequestInProgressException,
│   └── ReservationNotActiveException, StockReturnRejectedException (client-level, never returned to callers)
├── security/
│   ├── GatewayUserFilter.java                # X-User-* headers → CurrentUser + GatewayAuthentication (in the security chain)
│   ├── UserHeaders.java                      # X-User-Id, X-User-Email, X-User-Name, X-User-Roles, X-User-Permissions
│   ├── GatewayAuthentication.java            # authorities ROLE_<role>
│   ├── CurrentUser.java  CurrentUserResolver.java  Permission.java  SystemRole.java
│   ├── SecurityConfig.java                   # anyExchange().permitAll(), no method security
│   └── ShopSecurity.java  SecuritySupportConfig.java  ProblemDetail* handlers
├── scheduler/
│   ├── OrderExpiryJob.java
│   └── IdempotencyCleanupJob.java
└── config/
    ├── OrderProperties.java                  # @ConfigurationProperties("shopmcp.order")
    ├── ClientProperties.java                 # @ConfigurationProperties("shopmcp.clients")
    ├── ServiceUrls.java                      # @ConfigurationProperties("shopmcp.services"), base URL per downstream
    ├── SchedulingConfig.java                 # @EnableScheduling unless shopmcp.scheduling.enabled=false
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
10. **Payment idempotency key sent to payment-service** = `"pay:" + orderId + ":" + clientIdempotencyKey`. Refund key = `"refund:" + orderId` (full refund on cancellation). A return refunds its own part with `"refund:return:" + returnId`.
11. **Cancellation rules** (owner and staff): `PENDING_PAYMENT` / `PAYMENT_FAILED` (with no captured payment and no payment in progress) → release reservation **first**, then cancel; if inventory says the reservation is already `COMMITTED` (409 `RESERVATION_NOT_ACTIVE`) a payment won the race, so the order is **not** cancelled; `CONFIRMED` with **no** shipped item → refund + stock return; anything else → `409 INVALID_ORDER_STATE`. A caller holding `orders:manage` may cancel any order and must give a reason (5–255 characters, checked in `OrderCancellationService`); everyone else may cancel only their own orders and the reason is optional.
12. **A fulfilment is one order line a shop must ship.** Its id is the order item id (a UUID). Fulfilments exist only for paid orders (`confirmedAt` set); an unpaid order has none. A caller with `orders:read` sees every shop's lines and the buyer (`userId`); any other caller sees only the lines of their own shop, never the buyer, other shops' lines, the order total or payment data. A line of another shop, or of an unpaid order → `404 FULFILMENT_NOT_FOUND`.
13. **Own shop** = the vendor record of the caller in vendor-service, which must be `APPROVED` (cached 60 s). Otherwise `403 VENDOR_NOT_ACTIVE`. `/api/orders` keeps meaning "orders I placed": a shop owner is also a customer.
14. **Shipping a fulfilment** is for the owner of the line only (staff cannot ship) and requires the line `PENDING` and the order `CONFIRMED` or `PARTIALLY_SHIPPED`, else `409 INVALID_ORDER_STATE`. After each shipment the order becomes `SHIPPED` when every non-cancelled item is shipped, else `PARTIALLY_SHIPPED`; a status-history entry (`VENDOR`) is written and the buyer gets `ORDER_SHIPPED`.
15. **Delivery** is marked by staff (any caller holding `orders:manage`, gateway rule `orders-deliver`) for the whole order (`SHIPPED → DELIVERED`, all shipped items → `DELIVERED`).
16. **Ownership** is enforced in the service: without `orders:read` (reads) or `orders:manage` (cancel) a caller only reaches their own orders, and without `orders:read` a fulfilment only when it belongs to the caller's own shop. Someone else's order or line → `404`, never `403`.
17. **Every status change** writes one `order_status_history` row in the same transaction (who, role, reason). `changed_by_role` stays `USER | VENDOR | ADMIN | SYSTEM`; `ADMIN` means "caller acting with `orders:manage`" (system `ADMIN` **or** a custom role such as `ORDER_MANAGER`), and `changed_by` identifies the person.
18. **Notifications never fail a request** (fire-and-forget with `onErrorResume` + WARN log).
19. **Compensation failures are loud:** logged at ERROR with `orderId`, counted in `order_compensation_failures_total{step}`.
20. **Access is decided by the gateway, scope by order-service.** The gateway rule table (`shopmcp.gateway.access`) admits a request; order-service has no method-level security and no role checks. It validates no token: the gateway validates the Firebase ID token, runs the session check, strips client-sent `X-User-*` headers and sets `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles`, `X-User-Permissions`; `GatewayUserFilter` builds the `CurrentUser` from them (no `X-User-Id` → `401 UNAUTHORIZED`; `X-User-Permissions` is ignored without `X-User-Id`). It reads the forwarded permissions to pick the scope: gateway rule `orders-read` admits `GET /api/orders[/{orderId}]` with `orders:read` or `orders:read:own`, and only `orders:read` widens the result to all orders with staff fields (`userId`, `reservationId`, `changedBy`, ...); gateway rule `orders-cancel` admits `POST /api/orders/{orderId}/cancel` with `orders:manage` or `orders:cancel:own`, and only `orders:manage` allows cancelling any order; gateway rule `orders-deliver` admits `POST /api/orders/{orderId}/deliver` with `orders:manage`; gateway rule `orders-place` covers checkout and pay; gateway rule `fulfilments-read` admits `GET /api/fulfilments[/{fulfilmentId}]` with `orders:read` or `store:manage`, and only `orders:read` widens the result to every shop with the buyer and the `vendorId` filter; gateway rule `fulfilments-ship` admits `POST /api/fulfilments/{fulfilmentId}/ship` with `store:manage` only. Order-service never sees the token itself, only the headers. A `SUPPORT_AGENT` (custom role with `orders:read`) sees every order but cancels only its own and is stopped by the gateway on deliver. See [07-roles-and-permissions.md](../01-cross-cutting/07-roles-and-permissions.md) and [04-sequence-flows.md §5.3](04-sequence-flows.md#53-support-agent-sees-all-orders-cannot-deliver).

21. **Internal endpoints are hidden from OpenAPI** (`springdoc.paths-to-exclude: /internal/**`).
22. **No internal token.** Calls to other services carry only `X-Correlation-Id` and, when acting for a gateway user, `X-User-Id` (jobs send none). `/internal/**` everywhere is protected by the network: each service binds `server.address: 127.0.0.1` (or runs inside a private network where only the gateway is exposed).
23. **Coupons** are paid by the shop: vendors earn on the full line price. The discount is spread over the lines in proportion to their price and an order always costs at least ₹1. The shipping fee is judged on the subtotal before the discount. The coupon is counted in the same transaction that creates the order, so limits hold under load, and given back in the transaction that cancels it.
24. **Returns** are possible for 7 days after delivery (`shopmcp.order.returns.window`), per unit, one open return per line. The refund is the price paid for those units after the discount; shipping is not refunded. The refund and stock calls carry the return id, so a repeat never pays twice. If accepting is interrupted, `ReturnRecoveryJob` finishes it. A line whose units are all returned becomes `RETURNED` and leaves the dashboard sales; a partly returned line still counts in full.
25. **Earnings** are created on delivery with the commission of that moment (`shopmcp.order.payouts.commission-percent`, 10 %). They can be paid out after the return period, are held while a return is open, shrink with accepted returns and are paid at most once. Once paid out, the item can no longer be returned. Orders delivered before this feature have no earnings.
26. **Nobody decides about themselves:** an admin cannot decide their own return or pay their own store.

## 8. Scheduled jobs

| Job | Schedule | What it does |
|---|---|---|
| `OrderExpiryJob` | `fixedDelay = 60 s` | Picks up to **100** orders with `status IN (PENDING_PAYMENT, PAYMENT_FAILED) AND expires_at < now AND (payment_lock_until IS NULL OR payment_lock_until < now)`, oldest first. For each: release the reservation first (`RELEASED`/`EXPIRED`/404 → continue; **409 `RESERVATION_NOT_ACTIVE` = already `COMMITTED`, a payment won → skip, never cancel a paid order**; 503 → skip, retry next run), then conditional update to `CANCELLED (PAYMENT_TIMEOUT)` guarded by `version` + unpaid status + free lease (so it can never overwrite a concurrent successful pay), then notify `ORDER_CANCELLED`. **Recovery branch:** if the order already has `payment_status = SUCCEEDED` (payment captured but commit failed earlier), it tries commit → `CONFIRMED`; if the reservation is gone it refunds → `CANCELLED (PAYMENT_TIMEOUT)`. Processes with `flatMap(..., concurrency 4)`; one failing order never stops the batch. |
| `IdempotencyCleanupJob` | `cron = 0 0 * * * *` (hourly) | `DELETE FROM idempotency_records WHERE expires_at < now LIMIT 1000`, repeated until fewer than 1000 rows are deleted. |
| `ReturnRecoveryJob` | `fixedDelay = 60 s` | Finishes returns that stayed `ACCEPTED` for more than 2 minutes (refund, stock, `COMPLETED`), up to 50 per run |

Both jobs run on every instance where `shopmcp.scheduling.enabled` is `true` (the default). That is safe because every write is conditional (`WHERE version = ?` / `WHERE expires_at < now`). With several instances, add ShedLock later to avoid duplicate work.

**Metrics:** `orders_placed_total`, `orders_confirmed_total`, `orders_cancelled_total{reason}`, `payments_failed_total`, `stock_reservation_failures_total`, `order_compensation_failures_total{step}`, `order_expiry_job_processed_total`, `idempotency_replays_total{scope}`.

## 9. Links

| File | Content |
|---|---|
| [01-entities-and-er-diagram.md](01-entities-and-er-diagram.md) | Tables, ER diagram, Flyway DDL, sample data |
| [02-class-diagram.md](02-class-diagram.md) | Class diagrams, DTO catalog, exceptions, mappers |
| [03-api-endpoints.md](03-api-endpoints.md) | Every endpoint with flows, errors and curl |
| [04-sequence-flows.md](04-sequence-flows.md) | Saga sequence diagrams, state diagrams, compensation matrix |
