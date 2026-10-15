# 04 — User Service

> Binding foundation: [API conventions](../01-cross-cutting/01-api-conventions.md) · [Auth & authorization](../01-cross-cutting/02-authentication-authorization.md) · [Inter‑service communication](../01-cross-cutting/03-inter-service-communication.md) · [Database strategy](../01-cross-cutting/04-database-strategy.md) · [Error codes](../01-cross-cutting/05-error-codes.md) · [Logging](../01-cross-cutting/06-logging-observability.md) · [Roles & permissions](../01-cross-cutting/07-roles-and-permissions.md). If this folder conflicts with those files, they win.

## 1. Purpose

user-service is the **identity provider** of ShopMCP. It registers users, checks passwords, issues RS256 access tokens and rotating refresh tokens, and publishes the public signing keys (JWKS) that the gateway and every other service use to validate tokens. It also owns user profiles, shipping addresses and **RBAC**: system roles, admin‑defined custom roles made of catalog permissions, role assignments, and the expansion of a user's roles into the `permissions` claim of every token it issues.

## 2. Responsibilities

**Owns (source of truth)**

- User accounts: email (unique, lowercase), BCrypt password hash, name, phone, status (`ACTIVE` / `DISABLED`).
- Credentials security: account lockout (5 failed sign‑ins → locked 15 minutes), constant‑time "unknown email" handling.
- Roles: the three seeded system roles (`USER`, `VENDOR`, `ADMIN`) and up to 50 **custom roles** (name, description, 1–11 catalog permissions), plus who holds which role and who granted it.
- Permission expansion at token issue: `permissions` claim = sorted union of the user's custom roles' permissions; `ADMIN` = the full `Permission` enum ([07](../01-cross-cutting/07-roles-and-permissions.md)).
- Role audit trail: every role create / update / delete / grant / revoke writes a `role_audit_events` row (R12).
- Access tokens (JWT, RS256, 15 min) and refresh tokens (opaque, 7 days, SHA‑256 hashed, rotated, reuse detection by family).
- JWT signing keys and the public JWKS at `GET /.well-known/jwks.json`.
- Shipping addresses (max 5 per user, exactly one default).
- Admin user management: list/search and view (`users:read`), enable/disable (`users:manage`), grant/revoke `ADMIN` or custom roles (system `ADMIN` only).
- Role management API (system `ADMIN` only, non‑delegable): permission catalog, role CRUD, role holders.
- First admin bootstrap at startup (`ADMIN_EMAIL` / `ADMIN_PASSWORD`).

**Not responsible for**

| Concern | Owner |
|---|---|
| Vendor applications, approval, store profiles (it only stores the `VENDOR` role when told) | vendor-service |
| Sending welcome emails / in‑app messages (it only fires a `WELCOME` request) | notification-service |
| Rate limiting sign‑in / sign‑up attempts per IP | api-gateway |
| Validating JWTs for other services (each service validates on its own via JWKS) | every service |
| Copying the shipping address into an order (it only serves the address) | order-service |
| Defining the permission catalog (`Permission` enum, `ToolAccessRules`) | `shopmcp-common` (a new permission = a new release) |
| Enforcing permissions on other services' admin endpoints (`@PreAuthorize("hasAuthority('orders:read')")`) | each service (user-service only issues the claim) |

## 3. At a glance

| Item | Value |
|---|---|
| Port | `8081` |
| Database | `user_db` (MySQL 8.4, DB user `user_svc`) |
| Base package | `com.shopmcp.user` |
| Eureka name | `user-service` (`lb://user-service`) |
| Gateway prefixes | `/api/v1/auth/**`, `/api/v1/users/**`, `/api/v1/admin/users/**`, `/api/v1/admin/roles/**`, `/api/v1/admin/permissions`, `/.well-known/jwks.json` |
| Internal prefix | `/internal/v1/users/**` (never routed by the gateway) |
| Tables | `users`, `roles`, `role_permissions`, `user_roles`, `role_audit_events`, `refresh_tokens`, `addresses` |
| Token issuer / audience | `shopmcp-auth` / `shopmcp-api` |
| Active signing key id | `shopmcp-2026-10` (example) |

## 4. Dependencies

### 4.1 Services user-service calls

| Service | Endpoint | When | Style |
|---|---|---|---|
| notification-service | `POST /internal/v1/notifications` (`type: WELCOME`, `recipientType: USER`) | After a successful signup commits | Fire‑and‑forget: separate subscription, 2 s timeout, **no retry**, circuit breaker `notification`, errors logged at WARN |

> user-service has **no synchronous dependency** in any request path. If notification-service is down, signup still returns `201`.

### 4.2 Services that call user-service

| Caller | Endpoint | Purpose |
|---|---|---|
| api-gateway | All public routes + `GET /.well-known/jwks.json` | Routing; JWT validation via JWKS |
| Every service with a resource server | `GET /.well-known/jwks.json` | Fetch public keys (cached, re‑fetched on unknown `kid`) |
| vendor-service | `POST /internal/v1/users/{userId}/roles` | Grant `VENDOR` on approval (revoke if ever needed) |
| order-service | `GET /internal/v1/users/{userId}/addresses/{addressId}` | Snapshot shipping address at checkout |
| notification-service | `GET /internal/v1/users/{userId}` · `GET /internal/v1/users/admins` | Resolve email / list active admins (system `ADMIN` holders only) for `ADMINS` recipients |
| mcp-server (via gateway, user JWT) | Public and admin endpoints | Chat tools such as `admin_list_users` (`users:read`), `admin_set_user_status` (`users:manage`), role‑management tools (`ADMIN` only), `get_my_addresses` |
| Every service with admin endpoints | — (reads the JWT only) | Checks the `permissions` claim this service issued; never calls user-service for authorization |

## 5. Configuration

### 5.1 `application.yml` (excerpt)

```yaml
server:
  port: ${SERVER_PORT:8081}

spring:
  application:
    name: user-service
  r2dbc:
    url: r2dbc:mysql://${DB_HOST:localhost}:3306/user_db?serverZoneId=UTC
    username: ${DB_USER:user_svc}
    password: ${DB_PASSWORD:user_pwd}
    pool:
      initial-size: 5
      max-size: 20
      max-idle-time: 30m
      validation-query: SELECT 1
  flyway:                                   # JDBC, used once at startup
    url: jdbc:mysql://${DB_HOST:localhost}:3306/user_db
    user: ${DB_USER:user_svc}
    password: ${DB_PASSWORD:user_pwd}
    locations: classpath:db/migration
  jackson:
    default-property-inclusion: non_null

eureka:
  client:
    service-url:
      defaultZone: ${EUREKA_URL:http://localhost:8761/eureka}

shopmcp:
  security:
    issuer: shopmcp-auth
    audience: shopmcp-api
    internal-token: ${INTERNAL_TOKEN:change-me-local-only}
  jwt:
    key-id: ${JWT_KEY_ID:shopmcp-2026-10}
    private-key-path: ${JWT_PRIVATE_KEY_PATH:keys/private.pem}
    public-key-path: ${JWT_PUBLIC_KEY_PATH:keys/public.pem}
    previous-key-id: ${JWT_PREVIOUS_KEY_ID:}                  # only during key rotation
    previous-public-key-path: ${JWT_PREVIOUS_PUBLIC_KEY_PATH:}
    access-token-ttl: 15m
    jwks-cache-max-age: 5m
  auth:
    refresh-token-ttl: 7d
    bcrypt-strength: 12
    lockout:
      max-attempts: 5
      duration: 15m
  address:
    max-per-user: 5
  roles:
    custom-role-limit: ${CUSTOM_ROLE_LIMIT:50}                 # R6; contract value is 50
    permission-cache-ttl: ${ROLE_PERMISSION_CACHE_TTL:60s}     # PermissionResolver role -> permissions cache
    permission-cache-max-size: 100                             # > 53 possible roles
  bootstrap:
    admin:
      email: ${ADMIN_EMAIL:}
      password: ${ADMIN_PASSWORD:}
  jobs:
    refresh-token-cleanup:
      cron: "0 0 3 * * *"          # 03:00 UTC daily
      retention: 7d

resilience4j:
  circuitbreaker:
    instances:
      notification:
        sliding-window-size: 20
        failure-rate-threshold: 50
        wait-duration-in-open-state: 30s

management:
  endpoints:
    web:
      exposure:
        include: health, info, prometheus
```

> **No `jwk-set-uri` here.** user-service is the issuer, so it builds its `ReactiveJwtDecoder` from the **in‑memory key set** it already loaded (the same keys it publishes). This avoids an HTTP call to itself at startup. Every other service uses `jwk-set-uri` as shown in [02-authentication-authorization.md §2.2](../01-cross-cutting/02-authentication-authorization.md).

### 5.2 Environment variables

| Name | Default (local) | Description |
|---|---|---|
| `SERVER_PORT` | `8081` | HTTP port |
| `DB_HOST` | `localhost` | MySQL host |
| `DB_USER` | `user_svc` | MySQL user, granted only on `user_db` |
| `DB_PASSWORD` | `user_pwd` | MySQL password |
| `EUREKA_URL` | `http://localhost:8761/eureka` | Eureka server |
| `INTERNAL_TOKEN` | `change-me-local-only` | Shared secret checked on `/internal/**` and sent to notification-service |
| `JWT_KEY_ID` | `shopmcp-2026-10` | `kid` of the active signing key |
| `JWT_PRIVATE_KEY_PATH` | `keys/private.pem` | PKCS#8 PEM RSA‑2048 private key (git‑ignored) |
| `JWT_PUBLIC_KEY_PATH` | `keys/public.pem` | X.509 (SPKI) PEM public key matching the private key |
| `JWT_PREVIOUS_KEY_ID` | *(empty)* | `kid` of the retiring key, set only during rotation |
| `JWT_PREVIOUS_PUBLIC_KEY_PATH` | *(empty)* | Public PEM of the retiring key, still published in JWKS during rotation |
| `ADMIN_EMAIL` | *(empty)* | Bootstrap admin email. Ignored if an active admin already exists |
| `ADMIN_PASSWORD` | *(empty)* | Bootstrap admin password (must pass the password policy) |
| `CUSTOM_ROLE_LIMIT` | `50` | Max number of custom roles (R6). Keep at 50 unless the contract in 07 changes; lowering it never deletes roles, it only blocks new ones |
| `ROLE_PERMISSION_CACHE_TTL` | `60s` | How long `PermissionResolver` caches a role's permission set. Local writes invalidate immediately; this TTL bounds staleness on **other** instances |

Generate a local key pair:

```bash
mkdir -p user-service/keys && cd user-service/keys
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out private.pem
openssl rsa -in private.pem -pubout -out public.pem
```

## 6. Package structure

```
user-service/
├── keys/                                    # git-ignored PEM files (local only)
└── src/main/java/com/shopmcp/user/
    ├── UserServiceApplication.java
    ├── controller/
    │   ├── AuthController.java              # /api/v1/auth/** (signup, signin, refresh, signout)
    │   ├── UserController.java              # /api/v1/users/me, /me/password
    │   ├── AddressController.java           # /api/v1/users/me/addresses/**
    │   ├── AdminUserController.java         # /api/v1/admin/users/** (users:read / users:manage / ADMIN for roles)
    │   ├── AdminRoleController.java         # /api/v1/admin/roles/** (hasRole ADMIN)
    │   ├── AdminPermissionController.java   # /api/v1/admin/permissions (hasRole ADMIN)
    │   ├── InternalUserController.java      # /internal/v1/users/**
    │   ├── JwksController.java              # /.well-known/jwks.json
    │   └── ClientInfoExtractor.java         # User-Agent + client IP → ClientInfo (keeps HTTP out of services)
    ├── service/
    │   ├── AuthService.java                 # signup, signin (lockout), refresh, signout
    │   ├── TokenService.java                # signs access JWTs with NimbusJwtEncoder (RS256, kid)
    │   ├── RefreshTokenService.java         # issue, rotate, reuse detection, revoke family / all
    │   ├── PasswordService.java             # BCrypt on boundedElastic, dummy hash, password policy
    │   ├── UserService.java                 # profile read/update, change password
    │   ├── AddressService.java              # CRUD, max 5, default handling
    │   ├── AdminUserService.java            # list/search, detail, status (ADMIN-target and last-admin guards)
    │   ├── RoleService.java                 # permission catalog, custom role CRUD, holders (R1-R6, R12)
    │   ├── RoleAssignmentService.java       # grant/revoke: admin API (R7-R11) + internal VENDOR, audit rows
    │   ├── UserAuthorityLoader.java         # a user's roles + effective permissions; user_roles insert/delete
    │   ├── PermissionResolver.java          # roles -> permissions (ADMIN = all), Caffeine cache, invalidate
    │   ├── RoleAuditWriter.java             # role_audit_events rows inside the caller's transaction
    │   ├── InternalUserService.java         # summary, address snapshot, admins list
    │   ├── JwksService.java                 # builds the public JWK set JSON
    │   ├── AdminBootstrapService.java       # creates/promotes the first admin
    │   └── NotificationPublisher.java       # fire-and-forget wrapper around NotificationClient
    ├── repository/
    │   ├── UserRepository.java              # ReactiveCrudRepository<User,String> + UserRepositoryCustom
    │   ├── UserRepositoryCustom.java
    │   ├── UserRepositoryCustomImpl.java    # DatabaseClient: admin search, row lock, failed-login update
    │   ├── UserRoleRepository.java          # DatabaseClient (composite PK not supported by Spring Data R2DBC)
    │   ├── RoleRepository.java              # R2dbcRepository<Role,String> + FOR UPDATE / FOR SHARE / search queries
    │   ├── RolePermissionRepository.java    # DatabaseClient (composite PK), multi-row insert
    │   ├── RoleAuditRepository.java         # R2dbcRepository<RoleAuditEvent,String>, append-only
    │   ├── RefreshTokenRepository.java
    │   └── AddressRepository.java
    ├── entity/
    │   ├── BaseEntity.java                  # id + createdAt + updatedAt + Persistable
    │   ├── User.java
    │   ├── UserRole.java                    # plain row record (no @Id)
    │   ├── RefreshToken.java
    │   ├── Address.java
    │   ├── Role.java                        # roles row (custom + system)
    │   ├── RolePermission.java              # plain row record (no @Id)
    │   ├── RoleAuditEvent.java
    │   ├── SystemRole.java  RoleAuditAction.java  RoleType.java
    │   ├── UserStatus.java  AddressLabel.java  RoleAction.java  RevocationReason.java
    ├── dto/
    │   ├── ClientInfo.java                  # userAgent + ipAddress value object (not JSON)
    │   ├── ValidationPatterns.java          # PHONE, COUNTRY, PIN_CODE_IN regex constants
    │   ├── ValidPostalCode.java             # class-level constraint (+ validator) for AddressRequest
    │   ├── request/   SignupRequest, SigninRequest, RefreshTokenRequest, SignoutRequest,
    │   │              UpdateProfileRequest, ChangePasswordRequest, AddressRequest,
    │   │              AdminUserSearchRequest, UpdateUserStatusRequest, UpdateUserRoleRequest,
    │   │              ChangeRoleRequest (internal), CreateRoleRequest, UpdateRoleRequest,
    │   │              RoleSearchRequest, RoleHolderSearchRequest
    │   └── response/  UserResponse, AuthUserResponse, TokenResponse, AddressResponse,
    │                  AdminUserSummaryResponse, AdminUserDetailResponse,
    │                  UserSummaryResponse, InternalAddressResponse, RoleResponse, PermissionResponse
    ├── mapper/
    │   ├── UserMapper.java
    │   ├── RoleMapper.java
    │   └── AddressMapper.java
    ├── client/
    │   ├── NotificationClient.java
    │   └── dto/  NotificationRequestDto, NotificationAcceptedDto
    ├── exception/                           # extend com.shopmcp.common.error.ShopException
    │   ├── EmailAlreadyExistsException, InvalidCredentialsException, AccountDisabledException,
    │   ├── AccountLockedException, InvalidRefreshTokenException, WeakPasswordException,
    │   ├── CurrentPasswordIncorrectException, UserNotFoundException, AddressNotFoundException,
    │   ├── AddressLimitReachedException, CannotModifySelfException, RoleNotAssignableException,
    │   ├── RoleNotFoundException, RoleAlreadyExistsException, ReservedRoleNameException,
    │   ├── InvalidPermissionException, SystemRoleImmutableException, RoleInUseException,
    │   ├── CustomRoleLimitReachedException, LastAdminException,
    │   └── InvalidSortParameterException, SigningKeyLoadException
    ├── security/
    │   ├── SecurityConfig.java              # path rules (/admin/** = AdminAccess::adminOrAnyPermission), local decoder, method security
    │   ├── RsaKeyLoader.java                # PEM → RSAPrivateKey / RSAPublicKey
    │   └── SigningKeyStore.java             # active RSAKey (private) + published JWKSet (public)
    ├── scheduler/
    │   └── RefreshTokenCleanupJob.java
    └── config/
        ├── JwtProperties.java               # @ConfigurationProperties("shopmcp.jwt")
        ├── AuthProperties.java              # @ConfigurationProperties("shopmcp.auth")
        ├── AddressProperties.java           # @ConfigurationProperties("shopmcp.address")
        ├── RoleProperties.java              # @ConfigurationProperties("shopmcp.roles")
        ├── AdminBootstrapProperties.java    # @ConfigurationProperties("shopmcp.bootstrap.admin")
        ├── JwtConfig.java                   # JwtEncoder (NimbusJwtEncoder) + ReactiveJwtDecoder beans
        ├── PasswordEncoderConfig.java       # BCryptPasswordEncoder(12)
        ├── NotificationClientConfig.java    # WebClient for lb://notification-service
        ├── R2dbcConfig.java                 # @EnableR2dbcAuditing, Instant converters
        ├── OpenApiConfig.java
        └── AdminBootstrapRunner.java        # ApplicationRunner → AdminBootstrapService
```

`src/main/resources/db/migration/V1__create_tables.sql` holds the schema **and seeds the three system roles** with fixed ids ([01-entities-and-er-diagram.md](01-entities-and-er-diagram.md)). Local seed data (users, the example `SUPPORT_AGENT` role) goes in `db/local/R__seed.sql`. `JwtRoleConverter`, `AdminAccess` and the `Permission` enum come from `shopmcp-common`.

## 7. Business rules

1. **Email** is trimmed and lowercased (`toLowerCase(Locale.ROOT)`) before every lookup and insert. It is unique and **cannot be changed** through the API.
2. **Signup never accepts a role.** Every new user gets exactly `USER` (`granted_by = 'SYSTEM'`) and status `ACTIVE`. Signup returns the user, **no tokens**.
3. **Password policy:** 8–64 characters, at least one letter and one digit, not equal to the email (case‑insensitive). Violations → `400 WEAK_PASSWORD`. A new password must also differ from the current one.
4. **BCrypt** (strength 12) always runs on `Schedulers.boundedElastic()`, never on the Netty event loop.
5. **Unknown email on sign‑in** runs a BCrypt check against a fixed dummy hash, then returns the same `401 INVALID_CREDENTIALS` as a wrong password.
6. **Sign‑in check order:** user exists → not locked → not disabled → password matches. A locked account returns `423 ACCOUNT_LOCKED` even with the right password.
7. **Lockout:** each wrong password increments `failed_login_attempts` atomically. The **5th** failure sets `locked_until = now + 15 min` and resets the counter to 0 (that response is still `401`). A successful sign‑in resets the counter and clears `locked_until`.
8. **Access token:** RS256, header `kid`, 15 minutes, claims `iss, aud, sub, email, name, roles, permissions, iat, exp, jti`. No `vendorId`. Roles, permissions and status are read from the DB on every sign‑in **and refresh**, so role and permission changes apply on the next refresh (see §7.1).
9. **Refresh token:** 256‑bit `SecureRandom` value, base64url (43 chars). Only its SHA‑256 hex hash is stored. Valid 7 days from issue. **Single use**: each refresh revokes it (`replaced_by` = new token id) and issues a new one in the **same `family_id`**.
10. **Reuse detection:** presenting a token that was already rotated revokes **every** token in its family and returns `401 INVALID_REFRESH_TOKEN` (logged at WARN).
11. **Sign‑out** revokes the presented token's whole family. It always returns `204`, even for unknown tokens or tokens of another user (it then does nothing).
12. **Change password** requires the current password and revokes **all** of the user's refresh tokens.
13. **Disabling a user** revokes all of their refresh tokens. Their access token stays valid until it expires (≤ 15 min). Re‑enabling also clears any lockout. Disabling is the **immediate kill switch** for every role and permission. Only `ADMIN` may change the status of a user who holds `ADMIN` (a `users:manage` custom role gets `403`), and the last active admin cannot be disabled (`409 LAST_ADMIN`).
14. **Admins cannot modify themselves:** disabling yourself or revoking your own `ADMIN` → `409 CANNOT_MODIFY_SELF` (R8).
15. **Admin role API grants/revokes `ADMIN` and custom roles only** (R7). `USER` or `VENDOR` → `400 ROLE_NOT_ASSIGNABLE`; unknown name → `404 ROLE_NOT_FOUND`. **Internal role API manages only `VENDOR`**; anything else (including `ADMIN` and custom roles) → `400 ROLE_NOT_ASSIGNABLE`. `USER` can never be revoked.
16. Role grant and revoke are **idempotent** (R10): granting an existing role or revoking a missing one is a no‑op that returns `200` with the current state and writes no audit row. Granting to a `DISABLED` user is allowed (R11).
17. **Addresses:** max **5** per user (`409 ADDRESS_LIMIT_REACHED` on the 6th). If a user has ≥ 1 address, **exactly one** is default. The first address becomes default automatically. Deleting the default promotes the **most recently created** remaining address. Address writes lock the user row (`SELECT … FOR UPDATE`) so concurrent requests cannot break these rules.
18. **Postal code:** for `country = "IN"` it must be 6 digits not starting with 0 (`^[1-9][0-9]{5}$`). `country` defaults to `IN`.
19. **Phone** (profile and address) must match `^\+?[1-9]\d{9,14}$`, e.g. `+919876543210`.
20. **Ownership:** address queries always filter by `user_id` from the JWT (`findByIdAndUserId`). Another user's address → `404 ADDRESS_NOT_FOUND`.
21. **Admin bootstrap:** at startup, if no active `ADMIN` exists and `ADMIN_EMAIL` + `ADMIN_PASSWORD` are set, create that user with roles `USER, ADMIN` (or grant `ADMIN` if the email already exists). Never overwrites an existing password.
22. **Never log** passwords, hashes, JWTs, refresh tokens or the internal token. Mask phones (`+91******3210`).
23. **Custom role name** (R1): `^[A-Z][A-Z0-9_]{2,39}$`, unique, not `USER`/`VENDOR`/`ADMIN`/`SYSTEM`/`ANONYMOUS` → `400 VALIDATION_FAILED` / `400 RESERVED_ROLE_NAME` / `409 ROLE_ALREADY_EXISTS`. The name is **immutable** (R3); only description and permissions change (PUT replaces the set).
24. **Permission set** (R2): 1–11 distinct values from the `Permission` catalog → else `400 INVALID_PERMISSION`. There is no `roles:manage` permission: role management and role assignment are non‑delegable, system `ADMIN` only (👑).
25. **System roles** `USER`, `VENDOR`, `ADMIN` are seeded by V1, can't be edited or deleted (R4, `409 SYSTEM_ROLE_IMMUTABLE`). `ADMIN` has no `role_permissions` rows; its permissions are the whole enum, expanded in code.
26. **Delete** only unassigned custom roles (R5, `409 ROLE_IN_USE`), backed by `fk_user_roles_role ON DELETE RESTRICT`. At most **50** custom roles (R6, `409 CUSTOM_ROLE_LIMIT_REACHED`, `CUSTOM_ROLE_LIMIT`).
27. **Last admin** (R9): revoking `ADMIN` from, or disabling, the last **active** admin → `409 LAST_ADMIN`, checked with a locking count (`SELECT COUNT(*) … FOR UPDATE`) in the same transaction as the change.
28. **Audit** (R12): every role create/update/delete/grant/revoke (admin API, internal `VENDOR` grant, bootstrap) writes one `role_audit_events` row in the same transaction. The signup `USER` grant is not audited.
29. **Endpoints check permissions, never custom role names.** A new custom role works with no code change; a new permission needs a release.

### 7.1 How permissions reach a token

```mermaid
flowchart LR
    UR[user_roles rows] --> R[role names]
    R -->|contains ADMIN| ALL[all Permission enum values]
    R -->|custom roles| PR[PermissionResolver]
    PR -->|hit| C[(cache role to permissions, TTL 60s)]
    PR -->|miss| DB[(roles + role_permissions)]
    R -->|USER, VENDOR| NONE[no catalog permissions]
    ALL --> U[sorted union]
    PR --> U
    NONE --> U
    U --> JWT[JWT permissions claim + user.permissions in responses]
```

- **When:** at sign‑in and refresh (and when building `GET /users/me` and admin user responses). A grant, revoke or role edit is therefore visible at the holder's **next** token issue, ≤ 15 minutes later. To cut access immediately, disable the user.
- **`PermissionResolver`:** `ADMIN` → `Permission.values()` without any lookup. Custom roles → cached `role name → Set<Permission>` (Caffeine, `ROLE_PERMISSION_CACHE_TTL` = 60 s), loaded in one query for all misses. `USER` / `VENDOR` add nothing. Result is sorted.
- **Invalidation:** `RoleService` calls `invalidate(roleName)` **after commit** of a role update or delete. Role **assignments** (`user_roles`) are never cached, so grants/revokes are exact on every instance.
- **Single instance:** fine as is. **Several instances:** the other instances' caches serve the old permission set until the TTL expires, so worst‑case staleness is TTL + 15 min access‑token TTL. A shared cache or pub/sub invalidation is future work.

## 8. Scheduled jobs

| Job | Schedule | What it does |
|---|---|---|
| `RefreshTokenCleanupJob` | `0 0 3 * * *` (03:00 UTC daily) | `DELETE FROM refresh_tokens WHERE expires_at < now - 7 days` in batches of 1,000. Safe to run on several instances at once (idempotent delete). Logs the deleted count at INFO |

## 9. Links

| File | Content |
|---|---|
| [01-entities-and-er-diagram.md](01-entities-and-er-diagram.md) | ER diagram, tables, entities, enums, Flyway DDL, sample data |
| [02-class-diagram.md](02-class-diagram.md) | Layered class diagram, DTO catalog, exceptions, mappers |
| [03-api-endpoints.md](03-api-endpoints.md) | Every public, admin (users, roles, permissions), JWKS and internal endpoint |
| [04-sequence-flows.md](04-sequence-flows.md) | Signup, signin, refresh, signout, password, addresses, admin users, custom roles (create, edit, delete, grant, revoke `ADMIN`), permission expansion, support agent end to end, internal, JWKS, bootstrap |
