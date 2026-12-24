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
    IS --> PS
    PS --> OS
    PS --> NS
    VS --> US
    VS --> PS
    VS --> NS
    NS --> US
    NS --> VS
    US -. fire-and-forget .-> NS
    GW["api-gateway (auth)"] -->|"/internal/auth/**"| US
```

> Besides proxying `/api/**`, the **api-gateway makes its own internal calls** for the auth endpoints it serves (`/api/auth/*`, `/oauth2/*`) and for its revocation check on every authenticated request (`GET /internal/auth/users/{userId}/session-status`, cached 30 s per user): user-service `/internal/auth/**` (§5.1), Firebase's public REST APIs and, for Continue with Google, Google's OAuth endpoints (§5.8). The gateway is never called by a service.

> **Cycle check:** product ↔ vendor and inventory/vendor/notification have calls both ways, but **never inside the same request chain** (e.g. vendor → product only on suspend/reactivate; product → vendor only on vendor product writes). Keep it that way. A synchronous cycle within one request is a deadlock and latency trap.

## 2. WebClient setup (`client/InternalWebClientFactory` in each service)

There is no shared library. Every service has its own copy of `InternalWebClientFactory`, `DownstreamGuard` and `RetryPolicy` in its `client` package, wired by its own `client/InternalClientConfig`. Base URLs come from `shopmcp.services.<service>` in the service's `application.yml` (`http://localhost:808x` locally; service names such as `http://order-service:8086` in Docker Compose / Kubernetes; override e.g. with `SHOPMCP_SERVICES_ORDERSERVICE`). No Eureka, no `lb://`.

```java
public WebClient create(String baseUrl, Duration responseTimeout) {
    HttpClient httpClient = HttpClient.create()
            .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, CONNECT_TIMEOUT_MILLIS)
            .responseTimeout(responseTimeout);
    return builder.clone()
            .baseUrl(baseUrl)
            .clientConnector(new ReactorClientHttpConnector(httpClient))
            .filter(propagateContext())
            .build();
}
```

`propagateContext()` copies `X-Correlation-Id` from the Reactor context and, only when the request has a real gateway user, `X-User-Id` from the security context onto every internal call. No token is sent.

Each client class lives in `client/` and owns its error mapping:

```java
@Component
public class ProductClient {
    private final WebClient webClient;
    public ProductClient(InternalWebClientFactory webClientFactory, ServiceUrls serviceUrls) {
        this.webClient = webClientFactory.create(serviceUrls.productService());
    }

    @CircuitBreaker(name = "product")      // resilience4j-reactor operators work too
    public Flux<ProductSnapshotDto> findByIds(Collection<String> ids) {
        return webClient.post().uri("/internal/products/batch")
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
| Default call timeout | 2 s (`payment-service` 5 s; calls from vendor-service and order-service 5 s; stock record creation by product-service 5 s; GitHub 10 s) |
| Retries | **Only idempotent calls** (GET, batch reads, availability) and calls idempotent by key (reservation by orderId, payment by idempotencyKey). Max 2, exponential backoff from 200 ms, only on connect errors, timeouts or 503 |
| Never retry | 4xx responses; non‑idempotent writes without a key |
| Circuit breaker | One per downstream (`product`, `inventory`, …): 50 % failure rate over 20 calls → open 30 s |
| Error mapping | Downstream 4xx → map to our own domain error (e.g. inventory `409 INSUFFICIENT_STOCK` → `InsufficientStockException` carrying the details). Timeout/5xx/open circuit → `503 DOWNSTREAM_UNAVAILABLE` / `504 DOWNSTREAM_TIMEOUT` |
| Fire‑and‑forget | Notifications: `.subscribe()` on a separate chain with `onErrorResume(log)` so a notification failure never fails the business request |
| Degraded reads | Cart GET / product detail: if inventory is down, return items with `availableQuantity: null, inStock: null` instead of failing |

## 4. Internal authentication (network only)

- **There is no internal token.** `/internal/**` endpoints check no credential; they are protected by the network. Every service binds `server.address: 127.0.0.1` (ports 8081–8088), so only processes on the same machine (the gateway, other services) can reach them. In Docker Compose / Kubernetes services run with `SERVER_ADDRESS=0.0.0.0` on a private network and only the gateway is published; on Cloud Run services use internal‑only ingress. See [02 §5.4 Gateway trust model](02-authentication-authorization.md#54-gateway-trust-model).
- The gateway **returns 404** for `/internal/**` from outside and **removes** client‑sent `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions` from every request.
- The gateway is itself an internal caller: `UserAuthClient` calls user-service `/internal/auth/**` (accounts, sessions, federated‑sessions, revocations, session‑status) with no token.
- **Session‑status call is fail‑open.** `GET /internal/auth/users/{userId}/session-status` sits in front of every authenticated request, so the gateway never fails a request because of it: a timeout (`shopmcp.gateway.firebase-auth.timeout`, 1 s connect), connect error, `5xx`, `401` or any error code other than `404 USER_NOT_FOUND` → the signed token is accepted and a WARN is logged. No retries, no circuit breaker; only successful answers are cached. A wrong `shopmcp.gateway.services.user-service` URL therefore silently disables revocation: watch for the WARN.
- Service‑to‑service calls carry `X-User-Id` (only when there is a real gateway user) and `X-Correlation-Id`. The callee's `GatewayUserFilter` reads `X-User-Id` like any other request; it is used for logs and audit columns such as `changed_by`.
- **Consequence:** anyone who can reach a service port can call `/internal/**` and send any `X-User-*` headers. Never publish 8081–8088.
- Future: OAuth2 client‑credentials or mTLS (each service has its own identity and scopes).

## 5. Internal API contract (master list)

These are the **only** internal endpoints. Field names are binding. Client DTOs in callers must match them.

### 5.1 user-service
| Method & path | Request | Response | Errors | Called by |
|---|---|---|---|---|
| `GET /internal/users/{userId}` | — | `UserSummaryDto` | 404 `USER_NOT_FOUND` | notification |
| `GET /internal/users/{userId}/addresses/{addressId}` | — | `AddressDto` | 404 `ADDRESS_NOT_FOUND` (also if the address is not this user's) | order |
| `POST /internal/users/{userId}/roles` | `{ "role": "VENDOR", "action": "GRANT" \| "REVOKE" }` | `UserSummaryDto` (**idempotent**: granting an existing role / revoking a missing one is a 200 no‑op, so callers may retry) | 404 `USER_NOT_FOUND`, 400 `ROLE_NOT_ASSIGNABLE` if role ≠ `VENDOR` | vendor |
| `GET /internal/users/admins` | — | `UserSummaryDto[]` (active admins) | — | notification |
| `POST /internal/auth/accounts` | `SignupRequest` `{ "firstName", "lastName", "email", "password", "phone" }` (email already normalised) | 201 `UserResponse` | 400 `VALIDATION_FAILED` / `WEAK_PASSWORD`, 409 `EMAIL_ALREADY_EXISTS` | api-gateway (`POST /api/auth/signup`) |
| `POST /internal/auth/sessions` | `{ "userId": "uuid", "signIn": true }` (`userId` = Firebase `localId` / `user_id`; `signIn` false on refresh) | `{ "user": AuthUserDto, "claimsChanged": false }` | 404 `USER_NOT_FOUND`, 403 `ACCOUNT_DISABLED`, 403 `EMAIL_NOT_VERIFIED` (only when `signIn` is true) | api-gateway (password sign‑in on `POST /oauth2/authorize`, refresh grant on `POST /oauth2/token`) |
| `POST /internal/auth/federated-sessions` | `{ "provider": "google.com", "subject", "email", "emailVerified", "firstName", "lastName" }` (from the verified Google `id_token`) | `{ "customToken": "…", "user": AuthUserDto, "created": true }` (`created` = the account was made by this call) | 400 `VALIDATION_FAILED`, 403 `EMAIL_NOT_VERIFIED` / `ACCOUNT_DISABLED`, 404 `USER_NOT_FOUND` | api-gateway (`GET /oauth2/google/callback`) |
| `POST /internal/auth/users/{userId}/revocations` | — | 204 (also for an unknown user) | — | api-gateway (`POST /api/auth/logout`) |
| `GET /internal/auth/users/{userId}/session-status` | — | `{ "tokensValidAfter": 1798000000, "disabled": false }` (`tokensValidAfter` = Firebase `tokensValidAfterTimestamp` in epoch seconds) | 404 `USER_NOT_FOUND` | api-gateway `SessionGuard` (every request with a bearer token whose user's status is not cached; cache `shopmcp.gateway.session-check.cache-ttl` 30 s per user, cleared by logout) |

```json
// UserSummaryDto
{ "id": "uuid", "email": "asha@example.com", "firstName": "Asha", "lastName": "Rao",
  "phone": "+919876543210", "status": "ACTIVE", "roles": ["USER","VENDOR"] }   // roles may include custom role names (e.g. "SUPPORT_AGENT"). Consumers must tolerate unknown values
// AddressDto
{ "id": "uuid", "fullName": "Asha Rao", "phone": "+919876543210", "line1": "12 MG Road",
  "line2": "Apt 4B", "city": "Bengaluru", "state": "Karnataka", "postalCode": "560001", "country": "IN" }
```

`AuthUserDto`, the `user` of the sessions response: `{ "id", "email", "firstName", "lastName", "roles": [...], "permissions": [...] }` (effective permissions).

**Gateway auth calls.** `UserAuthClient` uses a 1 s connect timeout and `shopmcp.gateway.firebase-auth.timeout` (15 s) response timeout, no retries (none of the four is safe to repeat blindly: an account create could double, a session call records a login, a federated session may create an account). Error mapping: a ProblemDetail with a `code` is passed through to the client with its status, `title`, `detail` and `errors[]`; `USER_NOT_FOUND` from `/sessions` becomes `INVALID_CREDENTIALS` (sign‑in) or `INVALID_REFRESH_TOKEN` (refresh); `401` or `5xx` → `503 DOWNSTREAM_UNAVAILABLE`; connect error → `503`; timeout → `504 DOWNSTREAM_TIMEOUT`. When `claimsChanged` is `true` the gateway refreshes the ID token once at Firebase before answering. Full contract: [user-service 03 §29–32](../04-user-service/03-api-endpoints.md#29-create-an-account).

### 5.2 vendor-service
| Method & path | Request | Response | Errors | Called by |
|---|---|---|---|---|
| `GET /internal/vendors/by-user/{userId}` | — | `VendorSummaryDto` | 404 `VENDOR_NOT_FOUND` | product, inventory, order (vendor endpoints) |
| `PUT /internal/vendors/{vendorId}/rating` | `{ "ratingAverage", "ratingCount" }` | 204 | 404 `VENDOR_NOT_FOUND` | product |
| `POST /internal/vendors/batch` | `{ "vendorIds": ["uuid", …] }` (max 100) | `VendorSummaryDto[]` (unknown ids omitted) | — | notification, product (store names) |

```json
// VendorSummaryDto
{ "id": "uuid", "userId": "uuid", "storeName": "Acme Audio", "status": "APPROVED" }
```

### 5.3 product-service
| Method & path | Request | Response | Errors | Called by |
|---|---|---|---|---|
| `POST /internal/products/batch` | `{ "productIds": ["uuid", …] }` (max 100) | `ProductSnapshotDto[]` (unknown ids omitted) | — | cart, order |
| `POST /internal/products/{productId}/back-in-stock` | — | 202 (customers are alerted in the background) | — | inventory |
| `PATCH /internal/products/by-vendor/{vendorId}/visibility` | `{ "vendorActive": false }` | `{ "updatedCount": 12 }` | — | vendor |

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
| `POST /internal/inventory` | `{ "productId", "vendorId", "initialQuantity": 50, "lowStockThreshold": 5 }` | 201 `InventoryDto` | 409 `INVENTORY_ALREADY_EXISTS` | product |
| `POST /internal/inventory/availability` | `{ "productIds": [...] }` (max 100) | `AvailabilityDto[]` | — | cart, product |
| `POST /internal/inventory/reservations` | `{ "orderId", "items": [{ "productId", "quantity" }], "ttlMinutes": 15 }` | 201 `ReservationDto` (200 with the existing one if `orderId` was already reserved) | 409 `INSUFFICIENT_STOCK` + `unavailableItems` | order |
| `POST /internal/inventory/reservations/{reservationId}/commit` | — | `ReservationDto` (idempotent) | 404 `RESERVATION_NOT_FOUND`, 409 `RESERVATION_NOT_ACTIVE` | order |
| `POST /internal/inventory/reservations/{reservationId}/release` | — | `ReservationDto` (idempotent if RELEASED/EXPIRED) | 404 `RESERVATION_NOT_FOUND`, **409 `RESERVATION_NOT_ACTIVE` if already COMMITTED** (payment won the race; stock is returned only via `/returns`) | order |
| `POST /internal/inventory/returns` | `{ "orderId", "returnId" (optional, for customer returns; idempotent per return), "items": [{ "productId", "quantity" }] }` | `{ "orderId", "returnedItems": n }` (idempotent per `orderId+productId`; a replay returns the same response) | 404 `RESERVATION_NOT_FOUND`, 409 `RESERVATION_NOT_ACTIVE` (reservation not COMMITTED), 400 `VALIDATION_FAILED` (line not in reservation / qty > reserved) | order (cancel after confirm) |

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
| `GET /internal/carts/{userId}` | — | `CartDto` (raw lines, not enriched; empty `items` if no cart) | order |
| `DELETE /internal/carts/{userId}` | — | 204 | order |

```json
// CartDto
{ "userId": "uuid", "items": [ { "productId": "uuid", "quantity": 2, "addedAt": "2026-10-14T09:00:00Z" } ] }
```

### 5.6 payment-service
| Method & path | Request | Response | Called by |
|---|---|---|---|
| `POST /internal/payments` | `{ "orderId", "userId", "amount": 2647.00, "currency": "INR", "method": "CARD", "cardToken": "tok_visa", "upiId": null, "idempotencyKey": "uuid" }` | 201 `PaymentDto`. **A decline is not an HTTP error**: it returns 201 with `status: FAILED`. Same `idempotencyKey` → 200 with the original payment | order |
| `POST /internal/payments/{paymentId}/refunds` | `{ "amount", "reason", "idempotencyKey" }` | `PaymentDto` (partial refunds allowed; `status` stays `SUCCEEDED` until everything is refunded, then `REFUNDED`); 409 `REFUND_NOT_ALLOWED` | order |

```json
// PaymentDto
{ "id": "uuid", "orderId": "uuid", "userId": "uuid", "amount": 2647.00, "currency": "INR",
  "method": "CARD", "status": "SUCCEEDED", "failureCode": null, "failureReason": null,
  "providerReference": "MOCK-8F3K2L", "createdAt": "2026-10-14T10:16:02Z" }
```

### 5.6a order-service
| Method & path | Request | Response | Called by |
|---|---|---|---|
| `GET /internal/orders/deliveries?userId=&productId=` | — | `{ "delivered": true, "deliveredAt": "2026-10-14T11:02:40Z" }` | product (may this customer review the product?) |

### 5.7 notification-service
| Method & path | Request | Response | Called by |
|---|---|---|---|
| `POST /internal/notifications` | `NotificationRequestDto` | **202** `{ "accepted": 1 }` | user, vendor, product, inventory, order |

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

### 5.8 api-gateway external calls (Firebase REST, Google)

Not internal endpoints, but part of the gateway's auth chain. All use a 1 s connect timeout and no retries. Firebase calls send `?key=<shopmcp.gateway.firebase-auth.api-key>` and time out after `shopmcp.gateway.firebase-auth.timeout` (15 s); Google calls time out after `shopmcp.gateway.google.timeout` (5 s).

| Call | Client | Used by | Purpose |
|---|---|---|---|
| `POST {identity-toolkit-url}/v1/accounts:signInWithPassword` `{email, password, returnSecureToken: true}` | `IdentityToolkitClient` | `POST /oauth2/authorize`; `POST /api/auth/signup`, `/signup/verification-email` and `POST /oauth2/email-action/resend` (only to get an ID token for the next call) | Password check, ID + refresh token |
| `POST {identity-toolkit-url}/v1/accounts:sendOobCode` `{requestType: "VERIFY_EMAIL", idToken, continueUrl}` | `IdentityToolkitClient` | `POST /api/auth/signup`, `POST /api/auth/signup/verification-email`, `POST /oauth2/email-action/resend` | Firebase emails the verification link. `continueUrl` = `{issuer}/oauth2/email-action?issued=<epoch s>&sig=<HMAC‑SHA256>` (`EmailLinkSigner`). `TOO_MANY_ATTEMPTS_TRY_LATER` → `429 RATE_LIMITED` |
| `POST {identity-toolkit-url}/v1/accounts:resetPassword` `{oobCode}` (no `newPassword`) | `IdentityToolkitClient.checkActionCode` | `GET /oauth2/email-action` | Check the action code without using it → `{email, requestType}`. `EXPIRED_OOB_CODE` → `VERIFICATION_LINK_EXPIRED`, other `4xx` → `VERIFICATION_LINK_INVALID` (both shown as pages) |
| `POST {identity-toolkit-url}/v1/accounts:update` `{oobCode}` | `IdentityToolkitClient.applyActionCode` | `GET /oauth2/email-action`, only for a valid, unexpired, correctly signed link | Apply the code: the email becomes verified |
| `POST {identity-toolkit-url}/v1/accounts:signInWithCustomToken` `{token, returnSecureToken: true}` | `IdentityToolkitClient` | `GET /oauth2/google/callback` | Exchange user-service's custom token for an ID + refresh token |
| `POST {secure-token-url}/v1/token` `grant_type=refresh_token` | `IdentityToolkitClient` | `POST /oauth2/token` (refresh grant), and after a sign‑in when `claimsChanged` | Refresh |
| `POST {google.token-uri}` (`https://oauth2.googleapis.com/token`) `grant_type=authorization_code, code, redirect_uri, client_id, client_secret, code_verifier` | `GoogleOAuthClient` | `GET /oauth2/google/callback` | Google `id_token`. `4xx` → `GOOGLE_SIGN_IN_FAILED`, `5xx` → `DOWNSTREAM_UNAVAILABLE` |
| `GET {google.jwk-set-uri}` (`https://www.googleapis.com/oauth2/v3/certs`) | `GoogleIdTokenVerifier` (Nimbus, cached) | `GET /oauth2/google/callback` | Keys to verify Google's `id_token` |

Firebase `5xx` → `503 DOWNSTREAM_UNAVAILABLE`; other Firebase `4xx` codes are mapped to `INVALID_CREDENTIALS`, `ACCOUNT_DISABLED`, `ACCOUNT_LOCKED`, `INVALID_REFRESH_TOKEN`, `VERIFICATION_LINK_EXPIRED` / `VERIFICATION_LINK_INVALID` (action‑code calls) or `502 IDENTITY_PROVIDER_ERROR`.

## 6. Correlation & context propagation
- The gateway sets `X-Correlation-Id` (if absent). `CorrelationIdFilter` puts it into the **Reactor Context**, not a ThreadLocal, because WebFlux hops threads.
- `CorrelationIdExchangeFilter` copies it onto every outgoing WebClient call.
- Enable `Hooks.enableAutomaticContextPropagation()` at startup so MDC and tracing follow the reactive chain.
