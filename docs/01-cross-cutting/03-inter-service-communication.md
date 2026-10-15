# 03 — Inter‑Service Communication

No Kafka in this phase. Services talk **synchronously** with Spring **WebClient** (non‑blocking), discover each other through **Eureka**, and protect themselves with **timeouts, retries and circuit breakers** (Resilience4j).

## 1. Who calls whom

```mermaid
flowchart LR
    OS[order-service] --> CS[cart-service]
    OS --> US[user-service]
    OS --> PS[product-service]
    OS --> IS[inventory-service]
    OS --> PY[payment-service]
    OS --> NS[notification-service]
    OS --> VS
    CS --> PS
    CS --> IS
    PS --> VS[vendor-service]
    PS --> IS
    IS --> VS
    IS --> NS
    VS --> US
    VS --> PS
    VS --> NS
    NS --> US
    NS --> VS
    US -. fire-and-forget .-> NS
```

> **Cycle check:** product ↔ vendor and inventory/vendor/notification have calls both ways, but **never inside the same request chain** (e.g. vendor → product only on suspend/reactivate; product → vendor only on vendor product writes). Keep it that way. A synchronous cycle within one request is a deadlock and latency trap.

## 2. WebClient setup (`shopmcp-common` → `InternalWebClientConfig`)

```java
@Bean
@LoadBalanced                                   // resolves lb://product-service via Eureka
WebClient.Builder internalWebClientBuilder(InternalProperties props) {
    HttpClient http = HttpClient.create()
        .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 1_000)
        .responseTimeout(Duration.ofSeconds(3));
    return WebClient.builder()
        .clientConnector(new ReactorClientHttpConnector(http))
        .defaultHeader("X-Internal-Token", props.internalToken())
        .filter(CorrelationIdExchangeFilter.propagate());   // copies X-Correlation-Id from Reactor Context
}
```

Each client class lives in `client/` and owns its error mapping:

```java
@Component
public class ProductClient {
    private final WebClient webClient;
    public ProductClient(WebClient.Builder builder) {
        this.webClient = builder.baseUrl("lb://product-service").build();
    }

    @CircuitBreaker(name = "product")      // resilience4j-reactor operators work too
    public Flux<ProductSnapshotDto> findByIds(Collection<String> ids) {
        return webClient.post().uri("/internal/v1/products/batch")
            .bodyValue(new ProductBatchRequest(List.copyOf(ids)))
            .retrieve()
            .bodyToFlux(ProductSnapshotDto.class)
            .timeout(Duration.ofSeconds(2))
            .retryWhen(Retry.backoff(2, Duration.ofMillis(200)).filter(RetryPolicy::isTransient))
            .onErrorMap(RetryPolicy::isTransient, e -> new DownstreamUnavailableException("product-service", e));
    }
}
```

## 3. Resilience rules

| Rule | Value |
|---|---|
| Connect timeout | 1 s |
| Default call timeout | 2 s (`payment-service` 5 s; GitHub 10 s) |
| Retries | **Only idempotent calls** (GET, batch reads, availability) and calls idempotent by key (reservation by orderId, payment by idempotencyKey). Max 2, exponential backoff from 200 ms, only on connect errors, timeouts or 503 |
| Never retry | 4xx responses; non‑idempotent writes without a key |
| Circuit breaker | One per downstream (`product`, `inventory`, …): 50 % failure rate over 20 calls → open 30 s |
| Error mapping | Downstream 4xx → map to our own domain error (e.g. inventory `409 INSUFFICIENT_STOCK` → `InsufficientStockException` carrying the details). Timeout/5xx/open circuit → `503 DOWNSTREAM_UNAVAILABLE` / `504 DOWNSTREAM_TIMEOUT` |
| Fire‑and‑forget | Notifications: `.subscribe()` on a separate chain with `onErrorResume(log)` so a notification failure never fails the business request |
| Degraded reads | Cart GET / product detail: if inventory is down, return items with `availableQuantity: null, inStock: null` instead of failing |

## 4. Internal authentication

- Every `/internal/**` request must carry `X-Internal-Token: ${INTERNAL_TOKEN}`. `InternalTokenFilter` (common) rejects others with `401`. Compare with `MessageDigest.isEqual` (constant time).
- The gateway **removes** `X-Internal-Token` and `X-User-Id` from external requests and **returns 404** for `/internal/**`.
- `X-User-Id` is informational (logs and audit columns such as `changed_by`).
- Future: OAuth2 client‑credentials (each service has its own identity and scopes).

## 5. Internal API contract (master list)

These are the **only** internal endpoints. Field names are binding. Client DTOs in callers must match them.

### 5.1 user-service
| Method & path | Request | Response | Errors | Called by |
|---|---|---|---|---|
| `GET /internal/v1/users/{userId}` | — | `UserSummaryDto` | 404 `USER_NOT_FOUND` | notification |
| `GET /internal/v1/users/{userId}/addresses/{addressId}` | — | `AddressDto` | 404 `ADDRESS_NOT_FOUND` (also if the address is not this user's) | order |
| `POST /internal/v1/users/{userId}/roles` | `{ "role": "VENDOR", "action": "GRANT" \| "REVOKE" }` | `UserSummaryDto` (**idempotent**: granting an existing role / revoking a missing one is a 200 no‑op, so callers may retry) | 404 `USER_NOT_FOUND`, 400 `ROLE_NOT_ASSIGNABLE` if role ≠ `VENDOR` | vendor |
| `GET /internal/v1/users/admins` | — | `UserSummaryDto[]` (active admins) | — | notification |

```json
// UserSummaryDto
{ "id": "uuid", "email": "asha@example.com", "firstName": "Asha", "lastName": "Rao",
  "phone": "+919876543210", "status": "ACTIVE", "roles": ["USER","VENDOR"] }   // roles may include custom role names (e.g. "SUPPORT_AGENT"). Consumers must tolerate unknown values
// AddressDto
{ "id": "uuid", "fullName": "Asha Rao", "phone": "+919876543210", "line1": "12 MG Road",
  "line2": "Apt 4B", "city": "Bengaluru", "state": "Karnataka", "postalCode": "560001", "country": "IN" }
```

### 5.2 vendor-service
| Method & path | Request | Response | Errors | Called by |
|---|---|---|---|---|
| `GET /internal/v1/vendors/by-user/{userId}` | — | `VendorSummaryDto` | 404 `VENDOR_NOT_FOUND` | product, inventory, order (vendor endpoints) |
| `POST /internal/v1/vendors/batch` | `{ "vendorIds": ["uuid", …] }` (max 100) | `VendorSummaryDto[]` (unknown ids omitted) | — | notification, product (store names) |

```json
// VendorSummaryDto
{ "id": "uuid", "userId": "uuid", "storeName": "Acme Audio", "status": "APPROVED" }
```

### 5.3 product-service
| Method & path | Request | Response | Errors | Called by |
|---|---|---|---|---|
| `POST /internal/v1/products/batch` | `{ "productIds": ["uuid", …] }` (max 100) | `ProductSnapshotDto[]` (unknown ids omitted) | — | cart, order |
| `PATCH /internal/v1/products/by-vendor/{vendorId}/visibility` | `{ "vendorActive": false }` | `{ "updatedCount": 12 }` | — | vendor |

```json
// ProductSnapshotDto
{ "id": "uuid", "vendorId": "uuid", "sku": "ACME-EB-141", "name": "Boat Airdopes 141",
  "price": 1299.00, "currency": "INR", "status": "ACTIVE",
  "purchasable": true,                      // status == ACTIVE && vendorActive
  "primaryImageUrl": "https://raw.githubusercontent.com/.../main.jpg" }
```

### 5.4 inventory-service
| Method & path | Request | Response | Errors | Called by |
|---|---|---|---|---|
| `POST /internal/v1/inventory` | `{ "productId", "vendorId", "initialQuantity": 50, "lowStockThreshold": 5 }` | 201 `InventoryDto` | 409 `INVENTORY_ALREADY_EXISTS` | product |
| `POST /internal/v1/inventory/availability` | `{ "productIds": [...] }` (max 100) | `AvailabilityDto[]` | — | cart, product |
| `POST /internal/v1/inventory/reservations` | `{ "orderId", "items": [{ "productId", "quantity" }], "ttlMinutes": 15 }` | 201 `ReservationDto` (200 with the existing one if `orderId` was already reserved) | 409 `INSUFFICIENT_STOCK` + `unavailableItems` | order |
| `POST /internal/v1/inventory/reservations/{reservationId}/commit` | — | `ReservationDto` (idempotent) | 404 `RESERVATION_NOT_FOUND`, 409 `RESERVATION_NOT_ACTIVE` | order |
| `POST /internal/v1/inventory/reservations/{reservationId}/release` | — | `ReservationDto` (idempotent if RELEASED/EXPIRED) | 404 `RESERVATION_NOT_FOUND`, **409 `RESERVATION_NOT_ACTIVE` if already COMMITTED** (payment won the race; stock is returned only via `/returns`) | order |
| `POST /internal/v1/inventory/returns` | `{ "orderId", "items": [{ "productId", "quantity" }] }` | `{ "orderId", "returnedItems": n }` (idempotent per `orderId+productId`; a replay returns the same response) | 404 `RESERVATION_NOT_FOUND`, 409 `RESERVATION_NOT_ACTIVE` (reservation not COMMITTED), 400 `VALIDATION_FAILED` (line not in reservation / qty > reserved) | order (cancel after confirm) |

```json
// InventoryDto
{ "productId": "uuid", "vendorId": "uuid", "availableQuantity": 48, "reservedQuantity": 2, "lowStockThreshold": 5 }
// AvailabilityDto
{ "productId": "uuid", "availableQuantity": 48, "inStock": true }
// ReservationDto
{ "reservationId": "uuid", "orderId": "uuid", "status": "RESERVED", "expiresAt": "2026-10-14T10:30:30Z",
  "items": [ { "productId": "uuid", "quantity": 2 } ] }
// 409 INSUFFICIENT_STOCK extra property
"unavailableItems": [ { "productId": "uuid", "requested": 5, "available": 2 } ]
```
**All‑or‑nothing:** a reservation either holds every item or none.

### 5.5 cart-service
| Method & path | Request | Response | Called by |
|---|---|---|---|
| `GET /internal/v1/carts/{userId}` | — | `CartDto` (raw lines, not enriched; empty `items` if no cart) | order |
| `DELETE /internal/v1/carts/{userId}` | — | 204 | order |

```json
// CartDto
{ "userId": "uuid", "items": [ { "productId": "uuid", "quantity": 2, "addedAt": "2026-10-14T09:00:00Z" } ] }
```

### 5.6 payment-service
| Method & path | Request | Response | Called by |
|---|---|---|---|
| `POST /internal/v1/payments` | `{ "orderId", "userId", "amount": 2647.00, "currency": "INR", "method": "CARD", "cardToken": "tok_visa", "upiId": null, "idempotencyKey": "uuid" }` | 201 `PaymentDto`. **A decline is not an HTTP error**: it returns 201 with `status: FAILED`. Same `idempotencyKey` → 200 with the original payment | order |
| `POST /internal/v1/payments/{paymentId}/refunds` | `{ "amount", "reason", "idempotencyKey" }` | `PaymentDto` (`status: REFUNDED`); 409 `REFUND_NOT_ALLOWED` | order |

```json
// PaymentDto
{ "id": "uuid", "orderId": "uuid", "userId": "uuid", "amount": 2647.00, "currency": "INR",
  "method": "CARD", "status": "SUCCEEDED", "failureCode": null, "failureReason": null,
  "providerReference": "MOCK-8F3K2L", "createdAt": "2026-10-14T10:16:02Z" }
```

### 5.7 notification-service
| Method & path | Request | Response | Called by |
|---|---|---|---|
| `POST /internal/v1/notifications` | `NotificationRequestDto` | **202** `{ "accepted": 1 }` | user, vendor, inventory, order |

```json
// NotificationRequestDto
{ "recipientType": "VENDOR",            // USER | VENDOR | ADMINS
  "recipientId": "vendor-uuid",         // userId for USER, vendorId for VENDOR, null for ADMINS
  "type": "LOW_STOCK",
  "title": "Low stock alert",
  "message": "Product 9b1e…c2 has only 3 unit(s) left. Restock soon.",
  "channels": ["IN_APP", "EMAIL"],
  "referenceType": "PRODUCT", "referenceId": "product-uuid" }
```
Notification-service resolves `VENDOR → userId` via vendor-service and `ADMINS → user ids` via user-service.

## 6. Correlation & context propagation
- The gateway sets `X-Correlation-Id` (if absent). `CorrelationIdFilter` puts it into the **Reactor Context**, not a ThreadLocal, because WebFlux hops threads.
- `CorrelationIdExchangeFilter` copies it onto every outgoing WebClient call.
- Enable `Hooks.enableAutomaticContextPropagation()` at startup so MDC and tracing follow the reactive chain.
