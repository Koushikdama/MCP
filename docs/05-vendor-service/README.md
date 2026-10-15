# 05 — Vendor Service

## 1. Purpose

vendor-service owns **vendor applications and store profiles**. A signed‑in user applies to become a seller. An admin (any caller holding `vendors:manage`: system `ADMIN` or a custom role such as `VENDOR_MANAGER`) approves, rejects, suspends or reactivates the store. The service grants the `VENDOR` role through user-service, hides or shows the vendor's products through product-service, and tells the people involved through notification-service. Other services ask it two questions: *"which vendor is this user?"* and *"what are these vendors' names and statuses?"*.

## 2. Responsibilities

**Owns**
- The vendor application lifecycle: `PENDING → APPROVED / REJECTED`, `APPROVED ⇄ SUSPENDED`, and re‑application after rejection.
- The store profile: store name, slug, description, business contact details, GSTIN, pickup address.
- A full audit trail of every status change (`vendor_status_history`).
- The public store directory (approved stores only, without private contact or tax details).
- The `userId → vendor` lookup used by product, inventory and order services for vendor‑scoped endpoints.

**Not responsible for**
- Roles and JWTs. user-service stores roles. vendor-service only **asks** it to grant `VENDOR`.
- Products, stock and orders. product-service, inventory-service and order-service check `VendorStatus == APPROVED` themselves through `GET /internal/v1/vendors/by-user/{userId}`.
- Product visibility flags. product-service stores `vendor_active` on each product. vendor-service only calls the visibility endpoint.
- Delivering notifications. notification-service builds and stores them.
- Ratings, payouts and settlements (non‑goals in this phase). Public responses carry a rating placeholder.

## 3. At a glance

| Item | Value |
|---|---|
| Port | `8082` |
| Database | `vendor_db` (MySQL 8.4, user `vendor_svc`) |
| Base package | `com.shopmcp.vendor` |
| Eureka name | `vendor-service` (callers use `lb://vendor-service`) |
| Gateway prefixes | `/api/v1/vendors/**`, `/api/v1/admin/vendors/**` |
| Internal prefix | `/internal/v1/vendors/**` (blocked by the gateway) |
| Owned enum | `VendorStatus` = `PENDING`, `APPROVED`, `REJECTED`, `SUSPENDED` |

## 4. Dependencies

### 4.1 Services this service calls

| Downstream | Endpoint | When | Failure handling |
|---|---|---|---|
| user-service | `POST /internal/v1/users/{userId}/roles` `{ "role": "VENDOR", "action": "GRANT" }` | Admin approves | Called **before** the DB update. Idempotent, so retried (max 2) on transient errors. Failure → `503 DOWNSTREAM_UNAVAILABLE` / `504 DOWNSTREAM_TIMEOUT`, vendor stays `PENDING` |
| product-service | `PATCH /internal/v1/products/by-vendor/{vendorId}/visibility` `{ "vendorActive": false \| true }` | Admin suspends / reactivates | Called **before** the DB update. Idempotent (sets a flag), retried (max 2). Failure → 503/504, vendor status unchanged |
| notification-service | `POST /internal/v1/notifications` | Apply, approve, reject, suspend, reactivate | Fire‑and‑forget after the DB commit. Never retried, never fails the request |

### 4.2 Services that call this service

| Caller | Endpoint | Why |
|---|---|---|
| product-service | `GET /internal/v1/vendors/by-user/{userId}` | Resolve the vendor (and check `APPROVED`) on vendor product writes |
| product-service | `POST /internal/v1/vendors/batch` | Store names for product listings |
| inventory-service | `GET /internal/v1/vendors/by-user/{userId}` | Ownership on vendor inventory endpoints |
| order-service | `GET /internal/v1/vendors/by-user/{userId}` | Ownership on vendor order endpoints |
| notification-service | `POST /internal/v1/vendors/batch` | Resolve `recipientType=VENDOR` → `userId` |
| mcp-server | Public/admin API through the gateway with the user's JWT | Chat tools for browsing stores and admin vendor actions |

> **Cycle rule:** vendor-service always sends its own notifications with `recipientType: "USER"` (it already knows the `userId`). That way notification-service never has to call back into vendor-service for a notification that vendor-service started.

## 5. Configuration

```yaml
server:
  port: 8082
  shutdown: graceful

spring:
  application:
    name: vendor-service
  r2dbc:
    url: r2dbc:mysql://${DB_HOST:localhost}:3306/vendor_db?serverZoneId=UTC
    username: ${DB_USER:vendor_svc}
    password: ${DB_PASSWORD:vendor_pwd}
    pool:
      initial-size: 5
      max-size: 20
      max-idle-time: 30m
      validation-query: SELECT 1
  flyway:
    url: jdbc:mysql://${DB_HOST:localhost}:3306/vendor_db
    user: ${DB_USER:vendor_svc}
    password: ${DB_PASSWORD:vendor_pwd}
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
  vendor:
    search-max-length: 100          # longest accepted ?search= value

resilience4j:
  circuitbreaker:
    instances:
      user:         { sliding-window-size: 20, failure-rate-threshold: 50, wait-duration-in-open-state: 30s }
      product:      { sliding-window-size: 20, failure-rate-threshold: 50, wait-duration-in-open-state: 30s }
      notification: { sliding-window-size: 20, failure-rate-threshold: 50, wait-duration-in-open-state: 30s }

management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health.probes.enabled: true
```

| Env variable | Default | Description |
|---|---|---|
| `DB_HOST` | `localhost` | MySQL host |
| `DB_USER` | `vendor_svc` | DB user, granted only on `vendor_db` |
| `DB_PASSWORD` | `vendor_pwd` | DB password (local only; inject a secret elsewhere) |
| `AUTH_JWKS_URI` | `http://localhost:8081/.well-known/jwks.json` | JWKS URL of user-service (a real URL, not `lb://`) |
| `EUREKA_URL` | `http://localhost:8761/eureka` | Eureka server |
| `INTERNAL_TOKEN` | `change-me-local-only` | Shared secret for `/internal/**`, sent and checked |
| `SPRING_PROFILES_ACTIVE` | `local` | `local` = console logs + seed data. Others = JSON logs |

## 6. Package structure

```
vendor-service/src/main/java/com/shopmcp/vendor/
├── VendorServiceApplication.java
├── controller/
│   ├── VendorController.java              # /api/v1/vendors (public list/detail, apply, me)
│   ├── AdminVendorController.java         # /api/v1/admin/vendors (+ approve/reject/suspend/reactivate)
│   └── InternalVendorController.java      # /internal/v1/vendors (by-user, batch)
├── service/
│   ├── VendorService.java                 # public reads, apply/re-apply, own profile, internal lookups
│   ├── VendorAdminService.java            # admin reads and status transitions (orchestrates clients + TX)
│   ├── VendorNotifier.java                # builds NotificationRequestDto, fire-and-forget
│   └── SlugGenerator.java                 # "Acme Audio" → "acme-audio"
├── repository/
│   ├── VendorRepository.java              # R2dbcRepository<Vendor, String> + derived queries
│   ├── VendorSearchRepository.java        # dynamic filter + paging (R2dbcEntityTemplate + Criteria)
│   └── VendorStatusHistoryRepository.java
├── entity/
│   ├── BaseEntity.java                    # Persistable<String>, id, createdAt, updatedAt
│   ├── Vendor.java
│   ├── VendorStatusHistory.java
│   └── VendorStatus.java                  # enum + allowed transitions
├── dto/
│   ├── request/
│   │   ├── ApplyVendorRequest.java
│   │   ├── UpdateVendorProfileRequest.java
│   │   ├── PickupAddressRequest.java
│   │   ├── VendorStatusReasonRequest.java # reject / suspend body
│   │   └── VendorBatchRequest.java        # internal
│   └── response/
│       ├── VendorPublicResponse.java
│       ├── VendorResponse.java            # owner view (GET/PUT /vendors/me, apply)
│       ├── VendorAdminResponse.java       # admin view (+ status history)
│       ├── VendorStatusHistoryResponse.java
│       ├── PickupAddressResponse.java
│       └── VendorSummaryResponse.java     # internal VendorSummaryDto shape
├── mapper/
│   └── VendorMapper.java
├── client/
│   ├── UserClient.java
│   ├── ProductClient.java
│   ├── NotificationClient.java
│   └── dto/
│       ├── RoleChangeRequestDto.java
│       ├── UserSummaryDto.java
│       ├── VendorVisibilityRequestDto.java
│       ├── VisibilityUpdateResultDto.java
│       └── NotificationRequestDto.java
├── exception/
│   ├── VendorNotFoundException.java
│   ├── VendorApplicationExistsException.java
│   ├── StoreNameTakenException.java
│   ├── InvalidVendorStateException.java
│   ├── VendorNotActiveException.java
│   └── LinkedUserNotFoundException.java
├── security/
│   └── SecurityConfig.java
└── config/
    ├── VendorProperties.java              # @ConfigurationProperties("shopmcp.vendor")
    ├── WebClientConfig.java               # one WebClient per downstream from the common builder
    └── OpenApiConfig.java
```

`src/main/resources/db/migration/V1__create_tables.sql` holds the schema. `db/local/R__seed.sql` holds local sample vendors.

## 7. Business rules

1. **One vendor row per user.** Enforced by the unique key `uk_vendors_user_id`. Re‑applying never creates a second row.
2. **Apply** is allowed when the user has no row (create, `PENDING`) or the row is `REJECTED` (same row back to `PENDING`, `rejection_reason` cleared, history kept). Any other status → `409 VENDOR_APPLICATION_EXISTS`.
3. **Store names are unique, case‑ and accent‑insensitive** (collation `utf8mb4_0900_ai_ci`). The slug is derived from the store name and is unique too. A clash on either → `409 STORE_NAME_TAKEN`.
4. **GSTIN** must match `^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$`. Input is trimmed and upper‑cased before validation.
5. The **pickup address country is always `IN`**. Clients cannot set it.
6. **Public endpoints only ever show `APPROVED` vendors** and never expose `businessEmail`, `businessPhone`, `gstin` or the street lines of the pickup address. A non‑approved or unknown id → `404 VENDOR_NOT_FOUND`.
7. **`PUT /vendors/me` requires the `VENDOR` role and status `APPROVED`.** Otherwise `403 VENDOR_NOT_ACTIVE`. Changing the store name re‑checks uniqueness (excluding the vendor's own row) and regenerates the slug. The GSTIN is **not** editable after applying (it was verified at approval).
8. **Allowed transitions** (anything else → `409 INVALID_VENDOR_STATE`):

   | Action | From | To | Reason |
   |---|---|---|---|
   | apply | *(none)* / `REJECTED` | `PENDING` | — |
   | approve | `PENDING` | `APPROVED` | — |
   | reject | `PENDING` | `REJECTED` | required |
   | suspend | `APPROVED` | `SUSPENDED` | required |
   | reactivate | `SUSPENDED` | `APPROVED` | — |

9. **Every status change writes one `vendor_status_history` row** in the **same DB transaction** as the `vendors` update (`changed_by` = acting user id from the JWT).
10. **Never make an HTTP call inside a DB transaction.** For admin actions with a remote side effect, the remote (idempotent) call runs first, then the local transaction commits. A failure between the two leaves the system *closer to the admin's intended state*, and re‑running the same action is allowed (local status is unchanged) and converges. See [04-sequence-flows.md §3](04-sequence-flows.md#3-approve-vendor).
11. **The `VENDOR` role is kept on suspension.** Other services block suspended vendors by checking `status == APPROVED`, which takes effect immediately, whereas a role change would only apply on the next token refresh.
12. **Optimistic locking** (`version`) protects concurrent admin actions. A lost race → `409 INVALID_VENDOR_STATE`.
13. **Notifications are fire‑and‑forget after commit:**

    | Event | Type | Recipient | Channels |
    |---|---|---|---|
    | Apply / re‑apply | `VENDOR_APPLICATION_RECEIVED` | `ADMINS` | `IN_APP` |
    | Approve | `VENDOR_APPROVED` | `USER` (vendor owner) | `IN_APP`, `EMAIL` |
    | Reject | `VENDOR_REJECTED` | `USER` | `IN_APP`, `EMAIL` |
    | Suspend | `VENDOR_SUSPENDED` | `USER` | `IN_APP`, `EMAIL` |
    | Reactivate | `VENDOR_APPROVED` (title "Your store is active again") | `USER` | `IN_APP`, `EMAIL` |

14. **Admin endpoints are permission‑gated, not role‑gated.** `GET /admin/vendors[/{vendorId}]` needs `vendors:read`; approve / reject / suspend / reactivate need `vendors:manage` (`@PreAuthorize("hasAuthority('…')")` per method). System `ADMIN` holds every permission; custom roles hold a subset. Missing permission → `403 FORBIDDEN`. `approved_by` / `changed_by` store the acting user's id whatever role granted the permission. See [07-roles-and-permissions.md](../01-cross-cutting/07-roles-and-permissions.md).
15. Internal `POST /internal/v1/vendors/batch` accepts at most 100 ids and silently omits unknown ones. Internal lookups return the vendor **in any status**. Callers decide what each status means.

## 8. Scheduled jobs

None.

## 9. Observability

| Signal | Detail |
|---|---|
| INFO logs | `Vendor applied`, `Vendor approved`, `Vendor rejected`, `Vendor suspended`, `Vendor reactivated`, with `vendorId`, `userId`, `adminId` key‑values |
| WARN logs | Downstream failure during approve/suspend/reactivate, notification send failure, optimistic‑lock conflict |
| Never logged | `businessPhone` unmasked (`+91******3210`), full pickup address, `X-Internal-Token`, JWT |
| Metrics | `vendor_applications_total`, `vendor_status_changes_total{to}`, WebClient latency per downstream, circuit breaker state |

## 10. Links

- [01-entities-and-er-diagram.md](01-entities-and-er-diagram.md): tables, ER diagram, Flyway DDL, sample data
- [02-class-diagram.md](02-class-diagram.md): classes, DTO catalog, exceptions, mapper
- [03-api-endpoints.md](03-api-endpoints.md): every endpoint in detail
- [04-sequence-flows.md](04-sequence-flows.md): sequence diagrams and the vendor status state machine
