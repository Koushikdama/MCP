# 05 — Vendor Service

## 1. Purpose

vendor-service owns **vendor applications and store profiles**. A signed‑in user applies to become a seller. An admin (any caller holding `vendors:manage`: system `ADMIN` or a custom role such as `VENDOR_MANAGER`) approves, rejects, suspends or reactivates the store. The service grants the `VENDOR` role through user-service, hides or shows the vendor's products through product-service, and tells the people involved through notification-service. Other services ask it two questions: *"which vendor is this user?"* and *"what are these vendors' names and statuses?"*.

## 2. Responsibilities

**Owns**
- The vendor application lifecycle: `PENDING → APPROVED / REJECTED`, `APPROVED ⇄ SUSPENDED`, and re‑application after rejection.
- The store profile: store name, slug, description, business contact details, GSTIN, pickup address.
- A full audit trail of every status change (`vendor_status_history`).
- The store directory: approved stores without private contact or tax details for everyone, and every vendor with all fields for callers whose forwarded permissions include `vendors:read`.
- The `userId → vendor` lookup used by product, inventory and order services for vendor‑scoped endpoints.

**Not responsible for**
- Roles and tokens. user-service stores roles, the api-gateway validates the Firebase ID token. vendor-service only **asks** user-service to grant `VENDOR`.
- Products, stock and orders. product-service, inventory-service and order-service check `VendorStatus == APPROVED` themselves through `GET /internal/vendors/by-user/{userId}`.
- Product visibility flags. product-service stores `vendor_active` on each product. vendor-service only calls the visibility endpoint.
- Delivering notifications. notification-service builds and stores them.
- Reviews. product-service owns them and pushes the store's average and count here; this service only stores and shows them.
- Payouts and settlements (order-service).

## 3. At a glance

| Item | Value |
|---|---|
| Port | `8082` |
| Database | Firestore, project `shopmcp.firebase.project-id` |
| Base package | `com.shopmcp.vendor` |
| Service URL | `http://localhost:8082`, bound to `127.0.0.1` (callers read it from their `shopmcp.services.vendor-service`) |
| Gateway prefix | `/api/vendors/**` (no `/api/admin/**` paths) |
| Internal prefix | `/internal/vendors/**` (blocked by the gateway, no token: reachable only on the private network) |
| Owned enum | `VendorStatus` = `PENDING`, `APPROVED`, `REJECTED`, `SUSPENDED` |

## 4. Dependencies

### 4.1 Services this service calls

| Downstream | Endpoint | When | Failure handling |
|---|---|---|---|
| user-service | `POST /internal/users/{userId}/roles` `{ "role": "VENDOR", "action": "GRANT" }` | Admin approves | Called **before** the DB update. Idempotent, so retried (max 2) on transient errors. Failure → `503 DOWNSTREAM_UNAVAILABLE` / `504 DOWNSTREAM_TIMEOUT`, vendor stays `PENDING` |
| product-service | `PATCH /internal/products/by-vendor/{vendorId}/visibility` `{ "vendorActive": false \| true }` | Admin suspends / reactivates | Called **before** the DB update. Idempotent (sets a flag), retried (max 2). Failure → 503/504, vendor status unchanged |
| notification-service | `POST /internal/notifications` | Apply, approve, reject, suspend, reactivate | Fire‑and‑forget after the DB commit. Never retried, never fails the request |

### 4.2 Services that call this service

| Caller | Endpoint | Why |
|---|---|---|
| product-service | `GET /internal/vendors/by-user/{userId}` | Resolve the vendor (and check `APPROVED`) on vendor product writes |
| product-service | `POST /internal/vendors/batch` | Store names for product listings |
| product-service | `PUT /internal/vendors/{vendorId}/rating` | Store the average and count of the visible reviews after a review changes |
| inventory-service | `GET /internal/vendors/by-user/{userId}` | Ownership on vendor inventory endpoints |
| order-service | `GET /internal/vendors/by-user/{userId}` | Ownership on vendor order endpoints |
| notification-service | `POST /internal/vendors/batch` | Resolve `recipientType=VENDOR` → `userId` |
| mcp-server | `/api/vendors/**` through the gateway with the user's Firebase ID token | Chat tools for browsing stores and vendor moderation actions |

> **Cycle rule:** vendor-service always sends its own notifications with `recipientType: "USER"` (it already knows the `userId`). That way notification-service never has to call back into vendor-service for a notification that vendor-service started.

## 5. Configuration

`src/main/resources/application.yml` holds literal values (no `${VAR:default}` placeholders):

```yaml
server:
  port: 8082
  address: 127.0.0.1
  shutdown: graceful

spring:
  application:
    name: vendor-service
  jackson:
    default-property-inclusion: non_null

shopmcp:
  firebase:
    project-id: <vendor Firebase project id>
    credentials-path: <service account JSON path, git-ignored>
  services:
    user-service: http://localhost:8081
    product-service: http://localhost:8083
    notification-service: http://localhost:8088
  downstream:
    timeout: 5s

management:
  endpoints:
    web:
      exposure:
        include: health,info,prometheus
  endpoint:
    health:
      probes:
        enabled: true

springdoc:
  paths-to-exclude: /internal/**
  swagger-ui:
    path: /swagger-ui.html
```

There is no JWT, JWKS, issuer/audience or internal-token setting: the api-gateway authenticates every request and vendor-service trusts the `X-User-*` headers it sets (§7 rule 14). `server.address: 127.0.0.1` is what protects `/internal/**`: only processes on the same machine (the gateway and the other services) can reach the port.

Overrides use Spring relaxed binding of the property path (environment variable = path upper-cased, `.` → `_`, `-` removed):

| Env variable | Property | Description |
|---|---|---|
| `SERVER_PORT` | `server.port` | HTTP port (`8082`) |
| `SERVER_ADDRESS` | `server.address` | Bind address. `127.0.0.1` locally; `0.0.0.0` inside a container / Kubernetes private network where only the gateway is exposed |
| `SHOPMCP_FIREBASE_PROJECTID` | `shopmcp.firebase.project-id` | Firebase / Firestore project |
| `SHOPMCP_FIREBASE_CREDENTIALSPATH` | `shopmcp.firebase.credentials-path` | Service-account JSON (git-ignored `secrets/` folder) |
| `SHOPMCP_FIREBASE_EMULATORHOST` | `shopmcp.firebase.emulator-host` | Firestore emulator `host:port`. Not in the yml; unset = real Firestore |
| `SHOPMCP_SERVICES_USERSERVICE` / `_PRODUCTSERVICE` / `_NOTIFICATIONSERVICE` | `shopmcp.services.*` | Base URLs of the downstream services |
| `SHOPMCP_DOWNSTREAM_TIMEOUT` | `shopmcp.downstream.timeout` | Response timeout of downstream calls |
| `SPRING_PROFILES_ACTIVE` | — | `local` = console logs + seed data. Others = JSON logs |

## 6. Package structure

```
vendor-service/src/main/java/com/shopmcp/vendor/
├── VendorServiceApplication.java
├── controller/
│   ├── VendorController.java              # /api/vendors (list/detail scoped by vendors:read, apply, me)
│   ├── VendorModerationController.java    # /api/vendors/{vendorId}/approve|reject|suspend|reactivate
│   └── InternalVendorController.java      # /internal/vendors (by-user, batch)
├── service/
│   ├── VendorService.java                 # public reads, apply/re-apply, own profile, internal lookups
│   ├── VendorModerationService.java       # full-view reads and status transitions (orchestrates clients + TX)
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
│       ├── VendorDetailResponse.java      # directory + moderation view; public part or all fields (+ status history)
│       ├── VendorResponse.java            # owner view (GET/PUT /vendors/me, apply)
│       ├── VendorStatusHistoryResponse.java
│       ├── PickupAddressResponse.java
│       └── VendorSummaryResponse.java     # internal VendorSummaryDto shape
├── mapper/
│   └── VendorMapper.java
├── client/
│   ├── InternalWebClientFactory.java      # WebClient per downstream; forwards X-User-Id + X-Correlation-Id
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
│   ├── SecurityConfig.java                # permitAll, no method security
│   ├── ShopSecurity.java                  # stateless chain, ProblemDetail 401/403, adds GatewayUserFilter
│   ├── GatewayUserFilter.java             # X-User-* headers → GatewayAuthentication + permissions in the reactive context
│   ├── GatewayAuthentication.java         # authenticated token, principal CurrentUser, authorities ROLE_<role>
│   ├── GatewayPermissions.java            # reactive-context holder of the X-User-Permissions set
│   ├── InternalHeaders.java               # X-User-Id, X-User-Email, X-User-Name, X-User-Roles, X-User-Permissions
│   ├── CurrentUser.java                   # userId, email, name, roles, permissions
│   └── CurrentUserResolver.java           # currentUser(), hasPermission(Permission)
└── config/
    ├── FirebaseProperties.java            # @ConfigurationProperties("shopmcp.firebase"): project-id, credentials-path, emulator-host
    ├── ServiceUrls.java                   # @ConfigurationProperties("shopmcp.services")
    ├── DownstreamProperties.java          # @ConfigurationProperties("shopmcp.downstream")
    ├── ClockConfig.java
    ├── WebSupportConfig.java
    └── OpenApiConfig.java
```

`src/main/resources/db/migration/V1__create_tables.sql` holds the schema. `db/local/R__seed.sql` holds local sample vendors.

## 7. Business rules

1. **One vendor row per user.** Enforced by the unique key `uk_vendors_user_id`. Re‑applying never creates a second row.
2. **Apply** is allowed when the user has no row (create, `PENDING`) or the row is `REJECTED` (same row back to `PENDING`, `rejection_reason` cleared, history kept). Any other status → `409 VENDOR_APPLICATION_EXISTS`.
3. **Store names are unique, case‑ and accent‑insensitive** (collation `utf8mb4_0900_ai_ci`). The slug is derived from the store name and is unique too. A clash on either → `409 STORE_NAME_TAKEN`.
4. **GSTIN** must match `^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$`. Input is trimmed and upper‑cased before validation.
5. The **pickup address country is always `IN`**. Clients cannot set it.
6. **`GET /api/vendors[/{vendorId}]` is one endpoint with two views.** Without `vendors:read` in the forwarded permissions (anonymous callers included) it only shows `APPROVED` vendors and never exposes `businessEmail`, `businessPhone`, `gstin`, `status` or the street lines of the pickup address; a non‑approved or unknown id → `404 VENDOR_NOT_FOUND`, and `status` / `sort` are ignored. With `vendors:read` it shows every status, honours `status` and `sort`, and fills every field of `VendorDetailResponse` (detail adds `statusHistory`).
7. **`PUT /vendors/me` needs status `APPROVED`.** The gateway rule `vendor-store-update` already requires `store:manage`; the service only checks the caller's own row, otherwise `403 VENDOR_NOT_ACTIVE`. Changing the store name re‑checks uniqueness (excluding the vendor's own row) and regenerates the slug. The GSTIN is **not** editable after applying (it was verified at approval).
8. **Allowed transitions** (anything else → `409 INVALID_VENDOR_STATE`):

   | Action | From | To | Reason |
   |---|---|---|---|
   | apply | *(none)* / `REJECTED` | `PENDING` | — |
   | approve | `PENDING` | `APPROVED` | — |
   | reject | `PENDING` | `REJECTED` | required |
   | suspend | `APPROVED` | `SUSPENDED` | required |
   | reactivate | `SUSPENDED` | `APPROVED` | — |

   An admin cannot approve or reactivate the store they own → `409 CANNOT_APPROVE_OWN_STORE`.

9. **Every status change writes one `vendor_status_history` row** in the **same DB transaction** as the `vendors` update (`changed_by` = acting user id from `X-User-Id`).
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

14. **Access is decided at the gateway, not in this service.** Rules: `catalog-public` (GET `/api/vendors`, `/api/vendors/*`, public; the service widens the view when `vendors:read` is forwarded), `vendor-apply` (POST `/api/vendors/apply`, `vendors:apply:own`), `vendor-application-read` (GET `/api/vendors/me`, `vendors:apply:own`), `vendor-store-update` (PUT `/api/vendors/me`, `store:manage`), `vendors-manage` (POST `/api/vendors/{vendorId}/approve|reject|suspend|reactivate`, `vendors:manage`). A missing permission → `403 FORBIDDEN` from the gateway. vendor-service has no `@PreAuthorize` or role checks and validates no token. `GatewayUserFilter` builds the `CurrentUser` from the headers the gateway sets (`X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles`, `X-User-Permissions`); without `X-User-Id` the caller is anonymous and `apply` / `me` return `401 UNAUTHORIZED`. `X-User-Permissions` is read even without `X-User-Id`, so it alone widens the directory view; this is safe only because the gateway strips client-sent `X-User-*` headers and `server.address: 127.0.0.1` keeps the service off the public network. `approved_by` / `changed_by` store the acting user's id whatever role granted the permission. See [07-roles-and-permissions.md](../01-cross-cutting/07-roles-and-permissions.md).
15. Internal `POST /internal/vendors/batch` accepts at most 100 ids and silently omits unknown ones. Internal lookups return the vendor **in any status**. Callers decide what each status means.
16. **The store rating is written only by `PUT /internal/vendors/{vendorId}/rating`.** The values are absolute, so a repeat is harmless. The write does not raise `version`, and every other vendor write keeps the stored rating, so a profile edit or a moderation action never overwrites a newer rating. A store without reviews shows `0.0` and `0`.

## 8. Scheduled jobs

None.

## 9. Observability

| Signal | Detail |
|---|---|
| INFO logs | `Vendor applied`, `Vendor approved`, `Vendor rejected`, `Vendor suspended`, `Vendor reactivated`, with `vendorId`, `userId`, `adminId` key‑values |
| WARN logs | Downstream failure during approve/suspend/reactivate, notification send failure, optimistic‑lock conflict |
| Never logged | `businessPhone` unmasked (`+91******3210`), full pickup address, `Authorization` header |
| Metrics | `vendor_applications_total`, `vendor_status_changes_total{to}`, WebClient latency per downstream, circuit breaker state |

## 10. Links

- [01-entities-and-er-diagram.md](01-entities-and-er-diagram.md): tables, ER diagram, Flyway DDL, sample data
- [02-class-diagram.md](02-class-diagram.md): classes, DTO catalog, exceptions, mapper
- [03-api-endpoints.md](03-api-endpoints.md): every endpoint in detail
- [04-sequence-flows.md](04-sequence-flows.md): sequence diagrams and the vendor status state machine
