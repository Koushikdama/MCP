# 10 — Payment Service (mock)

## 1. Purpose

payment-service owns **payments and refunds**. order-service asks it to charge an order (card token or UPI id) and, when a confirmed order is cancelled, to refund it. In this phase the money movement is simulated by a `MockPaymentProvider` behind a `PaymentProvider` interface, so a real gateway (Razorpay, Stripe) can replace it later without touching controllers, services or the schema. Customers and staff can read payment history through the gateway.

## 2. Responsibilities

**Owns**
- Charging an order through the payment provider and recording **every attempt** (`SUCCEEDED` or `FAILED`) in `payments`.
- **Idempotency by key**: one payment row per `idempotencyKey`. A repeated call with the same key replays the original result and never charges twice.
- Full refunds of succeeded payments, recorded append‑only in `refunds`, with the payment moved to `REFUNDED`.
- Validation and **safe storage of instrument details**: only card brand + last 4 digits and a masked UPI id are stored. Card tokens are never stored or logged.
- Read APIs on one resource, `/api/payments`: with `payments:read` the full payment ledger with filters and any payment by id; otherwise the caller's own payments (by order or by id).
- The `PaymentMethod` and `PaymentStatus` shared enums.

**Not responsible for**
- Order state. order-service decides what a `FAILED` or `SUCCEEDED` payment means for the order (`PAYMENT_FAILED`, `CONFIRMED`) and maps a decline to `402 PAYMENT_DECLINED` for the customer.
- Stock. order-service commits or releases inventory reservations.
- The customer‑facing `Idempotency-Key` header. order-service validates it and derives the internal key it sends here.
- Preventing two successful payments for one order. order-service's state machine and optimistic lock do that (see rule 9).
- Notifications. order-service sends `ORDER_CONFIRMED` / `PAYMENT_FAILED`.
- Paying money out to vendors (order-service only records payouts), settlements, multi‑currency (non‑goals in v1).
- Card tokenisation. A real provider's client SDK produces the token. In the mock, the token is one of the test tokens in §8.

## 3. At a glance

| Item | Value |
|---|---|
| Port | `8087` |
| Database | `payment_db` (MySQL 8.4, user `payment_svc`) |
| Base package | `com.shopmcp.payment` |
| Application name | `payment-service` (order-service calls `shopmcp.services.payment-service`, locally `http://localhost:8087`) |
| Gateway prefixes | `/api/payments/**` (gateway rule `payments-read`) |
| Internal prefix | `/internal/payments/**` (blocked by the gateway) |
| Owned enums | `PaymentMethod` = `CARD`, `UPI` · `PaymentStatus` = `SUCCEEDED`, `FAILED`, `REFUNDED` |
| Provider | `MockPaymentProvider` (default, `shopmcp.payment.provider=mock`) |
| Currency | `INR` only |

## 4. Dependencies

### 4.1 Services this service calls

**None.** payment-service is a leaf service. It makes no internal HTTP calls, so it needs no Resilience4j circuit breakers. The only "downstream" is the in‑process `PaymentProvider`. A real provider implementation would add its own timeout, retry and circuit breaker in `client/`.

### 4.2 Services that call this service

| Caller | Endpoint | Why |
|---|---|---|
| order-service | `POST /internal/payments` | `POST /api/orders/{orderId}/pay`. Key = `"pay:" + orderId + ":" + clientIdempotencyKey` (77 chars). 5 s timeout, **no automatic retry** |
| order-service | `POST /internal/payments/{paymentId}/refunds` | Cancelling a `CONFIRMED` order. Key = `"refund:" + orderId` |
| mcp-server | `GET /api/payments…` through the gateway with the user's token (the gateway forwards the caller as `X-User-*` headers) | Chat tools such as "show my payment for order ORD‑20261014‑7KQ2M9" |
| Clients / staff | `GET /api/payments`, `GET /api/payments/{paymentId}` through the gateway | Own payment history (`payments:read:own`), or the full ledger (`payments:read`: system `ADMIN` or a custom role holding it) |

> order-service does not auto‑retry payment calls, even though [03 §3](../01-cross-cutting/03-inter-service-communication.md#3-resilience-rules) would allow it for calls that are idempotent by key. Its 5 s budget leaves no room for a retry inside the customer's request. When the customer retries `POST /orders/{id}/pay` with the same `Idempotency-Key`, order-service builds the same internal key and this service replays the stored result.

## 5. Configuration

`application.yml` holds literal values only (no `${VAR:default}` placeholders). Any key can be overridden with Spring's relaxed binding of its property path (upper case, `.` → `_`, `-` dropped), e.g. `SERVER_ADDRESS`, `SHOPMCP_FIREBASE_EMULATORHOST`, `SHOPMCP_PAYMENT_PROVIDER`. There are no security properties: payment-service validates no token and checks no internal token (see §7 rule 17).

```yaml
server:
  port: 8087
  address: 127.0.0.1
  shutdown: graceful

spring:
  application:
    name: payment-service
  jackson:
    default-property-inclusion: non_null

shopmcp:
  firebase:
    project-id: <payment-service Firebase project id>
    credentials-path: secrets/payment-service.json
  payment:
    provider: mock            # selects the PaymentProvider bean
    mock:
      latency: 300ms          # simulated provider round trip
      slow-latency: 6s        # tok_slow, > order-service's 5 s timeout

management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health.probes.enabled: true

springdoc:
  paths-to-exclude: /internal/**
  swagger-ui.path: /swagger-ui.html
```

| Property (env override) | Default | Description |
|---|---|---|
| `server.port` (`SERVER_PORT`) | `8087` | HTTP port |
| `server.address` (`SERVER_ADDRESS`) | `127.0.0.1` | Bind address. Only the same machine (gateway, order-service) can reach the service, which is what protects `/internal/**`. In a container / Kubernetes deployment set `0.0.0.0` inside the private network and expose only the gateway |
| `shopmcp.firebase.project-id` (`SHOPMCP_FIREBASE_PROJECTID`) | the service's own project | Firebase / Firestore project of payment-service |
| `shopmcp.firebase.credentials-path` (`SHOPMCP_FIREBASE_CREDENTIALSPATH`) | `secrets/payment-service.json` | Service-account JSON (kept out of git). Not read when an emulator is used |
| `shopmcp.firebase.emulator-host` (`SHOPMCP_FIREBASE_EMULATORHOST`) | unset | `host:port` of a Firestore emulator. Not in `application.yml`; unset = real Firestore |
| `shopmcp.firebase.database-id` (`SHOPMCP_FIREBASE_DATABASEID`) | `(default)` | Firestore database id |
| `shopmcp.payment.provider` (`SHOPMCP_PAYMENT_PROVIDER`) | `mock` | `mock` activates `MockPaymentProvider`. Future values: `razorpay`, `stripe` |
| `shopmcp.payment.mock.latency` (`SHOPMCP_PAYMENT_MOCK_LATENCY`) | `300ms` | Delay of every mock charge and refund |
| `shopmcp.payment.mock.slow-latency` (`SHOPMCP_PAYMENT_MOCK_SLOWLATENCY`) | `6s` | Delay for `tok_slow`. Keep it above order-service's 5 s payment timeout |
| `SPRING_PROFILES_ACTIVE` | — | Standard Spring profile switch |

`PaymentProperties` binds `shopmcp.payment`:

```java
@ConfigurationProperties("shopmcp.payment")
public record PaymentProperties(
        @DefaultValue("mock") String provider,
        @DefaultValue Mock mock) {
    public record Mock(
            @DefaultValue("300ms") Duration latency,
            @DefaultValue("6s") Duration slowLatency) {}
}
```

## 6. Package structure

```
payment-service/src/main/java/com/shopmcp/payment/
├── PaymentServiceApplication.java
├── controller/
│   ├── PaymentController.java             # /api/payments (list, by id; payments:read → all, else own)
│   └── InternalPaymentController.java     # /internal/payments (charge, refund)
├── service/
│   ├── PaymentService.java                # charge: validate → idempotency → provider → insert
│   ├── RefundService.java                 # refund: idempotency → rules → provider → TX(insert refund + update payment)
│   ├── PaymentQueryService.java           # own and ledger reads, assembles refunds
│   ├── PaymentDetailsValidator.java       # CARD needs a valid cardToken, UPI a valid upiId
│   ├── UpiMasker.java                     # asha.rao@okicici → as****@okicici
│   ├── PaymentMetrics.java                # Micrometer counters
│   └── ChargeOutcome.java                 # record(PaymentDto payment, boolean created) → 201 vs 200
├── repository/
│   ├── PaymentRepository.java             # R2dbcRepository<Payment, String> + derived queries
│   ├── RefundRepository.java              # R2dbcRepository<Refund, String>
│   ├── PaymentQueryRepository.java        # ledger dynamic filters + paging (payments:read view)
│   ├── PaymentSearchCriteria.java         # record of optional filters passed to PaymentQueryRepository
│   └── DbErrors.java                      # isDuplicateKey(Throwable): MySQL 1062 detection in one place
├── entity/
│   ├── BaseEntity.java                    # Persistable<String>, id, createdAt, updatedAt, isNew
│   ├── Payment.java
│   ├── Refund.java                        # append-only: implements Persistable directly (no updatedAt)
│   ├── PaymentMethod.java                 # CARD, UPI
│   ├── PaymentStatus.java                 # SUCCEEDED, FAILED, REFUNDED
│   ├── CardBrand.java                     # VISA, MASTERCARD, RUPAY, UNKNOWN
│   └── PaymentFailureCode.java            # CARD_DECLINED, INSUFFICIENT_FUNDS, UPI_DECLINED
├── dto/
│   ├── request/
│   │   ├── ChargePaymentRequest.java      # internal charge body (§5.6)
│   │   ├── RefundPaymentRequest.java      # internal refund body (§5.6)
│   │   ├── PaymentSearchRequest.java      # GET /api/payments query params
│   │   └── ValidationPatterns.java        # UUID, card token, UPI id regex constants
│   └── response/
│       ├── PaymentDto.java                # internal response, exact §5.6 shape
│       ├── PaymentResponse.java           # public view; userId only with payments:read
│       └── RefundResponse.java
├── mapper/
│   └── PaymentMapper.java
├── client/
│   ├── PaymentProvider.java               # interface: charge, refund
│   ├── MockPaymentProvider.java           # @ConditionalOnProperty(provider=mock, matchIfMissing=true)
│   ├── ProviderReferenceGenerator.java    # MOCK-XXXXXX / MOCKRF-XXXXXX (Crockford base32)
│   └── dto/
│       ├── ChargeCommand.java
│       ├── ChargeResult.java
│       ├── RefundCommand.java
│       └── RefundResult.java
├── exception/
│   ├── PaymentNotFoundException.java
│   ├── RefundNotAllowedException.java
│   ├── InvalidPaymentDetailsException.java
│   └── IdempotencyKeyReusedException.java # uses common code IDEMPOTENCY_KEY_REUSED
├── security/
│   ├── GatewayUserFilter.java             # X-User-* headers → CurrentUser + GatewayAuthentication (in the security chain)
│   ├── GatewayHeaders.java                # X-User-Id, X-User-Email, X-User-Name, X-User-Roles, X-User-Permissions
│   ├── GatewayAuthentication.java         # authorities ROLE_<role>
│   ├── CurrentUser.java  CurrentUserResolver.java  Permission.java  SystemRole.java
│   ├── SecurityConfig.java                # anyExchange().permitAll(), no method security
│   └── ShopSecurity.java  SecuritySupportConfig.java  ProblemDetail* handlers
└── config/
    ├── PaymentProperties.java             # @ConfigurationProperties("shopmcp.payment")
    ├── PersistenceConfig.java             # @EnableR2dbcAuditing, TransactionalOperator, Clock
    └── OpenApiConfig.java
```

`src/main/resources/db/migration/V1__create_tables.sql` holds the schema. `db/local/R__seed.sql` holds the sample rows from [01 §6](01-entities-and-er-diagram.md#6-sample-data).

> There is no `scheduler/` package and no `WebClient` configuration: the service calls nobody.

## 7. Business rules

1. **INR only.** `currency` must be `"INR"`. Amounts are `DECIMAL(12,2)`, strictly positive, at most 10 integer digits and 2 decimals.
2. **Instrument rules.** `CARD` needs `cardToken` matching `^tok_[A-Za-z0-9_]{1,60}$`. `UPI` needs `upiId` matching `^[a-zA-Z0-9.\-_]{2,256}@[a-zA-Z]{2,64}$`. Otherwise `400 INVALID_PAYMENT_DETAILS`. The field that does not belong to the chosen method is ignored (never stored, never logged).
3. **Card tokens are never stored or logged.** A payment row keeps only `card_brand` + `card_last4` (from the provider) or `upi_id_masked` (first 2 characters of the handle + `****@` + PSP, e.g. `as****@okicici`). Full UPI ids appear in no log line either.
4. **One payment per idempotency key, forever.** `payments.idempotency_key` is `UNIQUE`. Keys are not expired (the 24 h rule in [01 §7](../01-cross-cutting/01-api-conventions.md#7-idempotency) applies to order-service's public keys; internal keys embed the `orderId`, so they never collide across orders).
5. **Replay.** Same key and the same fingerprint (`orderId`, `userId`, `amount` compared with `compareTo`, `method`) → `200` with the original `PaymentDto`, no provider call. Same key, different fingerprint → `422 IDEMPOTENCY_KEY_REUSED`.
6. **A decline is a business outcome, not an error.** The charge returns `201` with `status: FAILED`, `failureCode` and `failureReason`. A failed payment row is final. Retrying the order's payment needs a **new** key (order-service gets one because the customer sends a new `Idempotency-Key`).
7. **Provider first, insert second.** The provider is called **before** the row is inserted, and never inside a DB transaction. The insert stores the final outcome in one statement. A crash between the two leaves no row, and the retry with the same key charges again at the provider, which a real provider must deduplicate by the same key (see [04 §5](04-sequence-flows.md#5-slow-token-vs-order-service-5-s-timeout)).
8. **A charge runs to completion even if the caller hangs up.** The provider call + insert are detached from the HTTP subscription, so order-service's 5 s timeout does not cancel a charge that the provider already accepted.
9. **Several payments per order are allowed** (a failed attempt followed by a successful one). payment-service does **not** enforce "at most one `SUCCEEDED` per order". order-service only calls charge for orders in `PENDING_PAYMENT` / `PAYMENT_FAILED` and moves the order under an optimistic lock.
10. **Status transitions:** `SUCCEEDED → REFUNDED` only. `FAILED` and `REFUNDED` are terminal. See [04 §10](04-sequence-flows.md#10-payment-status-state-machine).
11. **Partial refunds.** A refund needs `status = SUCCEEDED` **and** `amount <= payments.amount - refunded_amount`. Anything else → `409 REFUND_NOT_ALLOWED`. The payment stays `SUCCEEDED` until the whole amount is refunded, then becomes `REFUNDED`.
12. **Refund idempotency.** `refunds.idempotency_key` is `UNIQUE`. Same key for the same payment → `200` with the current `PaymentDto`, no new refund. Same key for another payment → `422 IDEMPOTENCY_KEY_REUSED`.
13. **One refund transaction.** Insert the `refunds` row and update the payment (`status`, `refunded_amount`, `refunded_at`, `version`) atomically. `@Version` turns a concurrent refund with a different key into `409 REFUND_NOT_ALLOWED`.
14. **Refund rows are append‑only.** They are never updated or deleted, so `refunds` deliberately has **no `updated_at`** column (an exception to the "every table has `updated_at`" convention in [04 §3](../01-cross-cutting/04-database-strategy.md#3-schema-conventions)).
15. **Ownership in the query.** Public reads filter by `user_id = X-User-Id` (the token `sub`, set by the gateway) in the query (`findByIdAndUserId`, `findByOrderIdAndUserId…`). Someone else's payment → `404 PAYMENT_NOT_FOUND`; someone else's order → empty page. Callers whose forwarded permissions include `payments:read` skip the ownership filter.
16. **Responses never contain** card tokens, full UPI ids or idempotency keys. `userId` only appears in the internal `PaymentDto` and in `PaymentResponse` for callers with `payments:read`.
17. **Access is checked at the gateway, scope in the service.** Gateway rule `payments-read` admits `GET /api/payments` and `GET /api/payments/*` for callers holding `payments:read` or `payments:read:own`; anyone else gets `403 FORBIDDEN` at the gateway. Payment-service validates no token: the gateway validates the Firebase ID token, runs the session check, strips client-sent `X-User-*` headers and sets `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles`, `X-User-Permissions`. `GatewayUserFilter` builds the `CurrentUser` from them; no `X-User-Id` → `401 UNAUTHORIZED`, and `X-User-Permissions` is ignored without `X-User-Id`. `/internal/**` needs no token: it is protected by the network (`server.address: 127.0.0.1`, or a private network where only the gateway is exposed). `payments:read` (system `ADMIN`, or a custom role such as `SUPPORT_AGENT`) → ledger view with filters, any payment by id, `userId` included. Otherwise → own view (`orderId` required on the list). No role or permission guards exist in the service itself. See [07-roles-and-permissions.md](../01-cross-cutting/07-roles-and-permissions.md).

## 8. Mock provider and developer test tokens

`MockPaymentProvider` implements `PaymentProvider` and is active when `shopmcp.payment.provider=mock` (also when the property is missing). Every call waits `shopmcp.payment.mock.latency` (default 300 ms) using `Mono.delay`, which does not block a thread.

### 8.1 Card tokens (`method: CARD`)

| `cardToken` | Delay | Result | `failureCode` | `cardBrand` | `cardLast4` | Use it to test |
|---|---|---|---|---|---|---|
| `tok_visa` | 300 ms | `SUCCEEDED` | — | `VISA` | `4242` | Happy path |
| `tok_mastercard` | 300 ms | `SUCCEEDED` | — | `MASTERCARD` | `4444` | Second brand |
| `tok_fail` | 300 ms | `FAILED` | `CARD_DECLINED` | — | — | Decline → order `PAYMENT_FAILED`, `402` to the customer |
| `tok_insufficient` | 300 ms | `FAILED` | `INSUFFICIENT_FUNDS` | — | — | Second decline reason |
| `tok_slow` | **6 s** | `SUCCEEDED` | — | `VISA` | `4242` | order-service's 5 s timeout, then retry with the same key |
| any other `tok_*` (e.g. `tok_rupay_test`) | 300 ms | `SUCCEEDED` | — | `UNKNOWN` | `0000` | Unknown token falls back to success |
| `4111111111111111`, `tok-visa`, `""` | — | `400 INVALID_PAYMENT_DETAILS` | — | — | — | Bad format never reaches the provider |

### 8.2 UPI ids (`method: UPI`)

| `upiId` | Result | `failureCode` | Stored `upi_id_masked` |
|---|---|---|---|
| `asha.rao@okicici` | `SUCCEEDED` | — | `as****@okicici` |
| `9876543210@ybl` | `SUCCEEDED` | — | `98****@ybl` |
| `fail@upi` | `FAILED` | `UPI_DECLINED` | `fa****@upi` |
| `asha@` / `a@okicici` / `asha.rao@ok1cici` | `400 INVALID_PAYMENT_DETAILS` | — | — |

### 8.3 Provider references

| Kind | Format | Example |
|---|---|---|
| Charge (succeeded **and** failed) | `MOCK-` + 6 characters | `MOCK-7QH2ZD` |
| Refund | `MOCKRF-` + 6 characters | `MOCKRF-4N9TXB` |

`ProviderReferenceGenerator` draws the 6 characters from the Crockford base32 alphabet `0123456789ABCDEFGHJKMNPQRSTVWXYZ` (no `I`, `L`, `O`, `U`) with `SecureRandom`. References are not unique by constraint. Treat them as opaque strings. (The contract example `MOCK-8F3K2L` is kept as‑is across the docs. Crockford decoders read `L` as `1`, but the generator never emits it.)

## 9. Scheduled jobs

None. Payments have no expiry. Expiring unpaid orders is order-service's job.

## 10. Observability

| Signal | Detail |
|---|---|
| INFO logs | `Payment succeeded`, `Refund completed`, `Payment replayed` with `paymentId`, `orderId`, `userId`, `amount`, `method`, `providerReference` key‑values |
| WARN logs | `Payment declined` with `failureCode` (expected but notable, per [06 §3](../01-cross-cutting/06-logging-observability.md#3-levels)), `Idempotency key reused with a different request`, `Refund rejected` (state or amount), optimistic‑lock conflict on refund |
| Never logged | `cardToken` (not even masked), full `upiId` (only `upi_id_masked`), idempotency keys at INFO (DEBUG only, local). Payment-service never receives the bearer token |
| Metrics | `payments_succeeded_total`, `payments_failed_total{failureCode}`, `refunds_total` (Micrometer names `payments.succeeded`, `payments.failed`, `refunds`, exported with `_total`). Incremented for **new** rows only, never for replays |
| Health | `/actuator/health/readiness` includes the R2DBC connection |

## 11. Links

- [01-entities-and-er-diagram.md](01-entities-and-er-diagram.md): tables, ER diagram, enums, Flyway DDL, sample data
- [02-class-diagram.md](02-class-diagram.md): classes, DTO catalog, exceptions, mapper
- [03-api-endpoints.md](03-api-endpoints.md): every endpoint in detail
- [04-sequence-flows.md](04-sequence-flows.md): charge, decline, replay, timeout, refund and read flows, payment state machine
