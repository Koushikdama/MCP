# 04 — User Service

> Binding foundation: [API conventions](../01-cross-cutting/01-api-conventions.md) · [Auth & authorization](../01-cross-cutting/02-authentication-authorization.md) · [Inter‑service communication](../01-cross-cutting/03-inter-service-communication.md) · [Database strategy](../01-cross-cutting/04-database-strategy.md) · [Error codes](../01-cross-cutting/05-error-codes.md) · [Logging](../01-cross-cutting/06-logging-observability.md) · [Roles & permissions](../01-cross-cutting/07-roles-and-permissions.md). If this folder conflicts with those files, they win.

## 1. Purpose

user-service is the **account and RBAC owner** of ShopMCP. It creates users in Firebase Auth (Admin SDK) together with their Firestore profile, keeps their `roles` / `permissions` custom claims in step, and revokes their sessions. **Public auth lives in the api-gateway**: `/api/auth/*` (signup, signin, refresh, signout) and the OAuth2 authorization‑code + PKCE endpoints `/oauth2/*` are served by the gateway, which calls Firebase's REST APIs with the Web API key and then calls user-service's internal auth endpoints (`/internal/auth/**`, §4.2) for everything that needs Admin credentials or Firestore. It also owns user profiles, shipping addresses and **RBAC**: system roles, admin‑defined custom roles made of catalog permissions, role assignments, and the expansion of a user's roles into the `permissions` custom claim that Firebase puts in every ID token.

## 2. Responsibilities

**Owns (source of truth)**

- User accounts: email (unique, lowercase), BCrypt password hash, name, phone, status (`ACTIVE` / `DISABLED`).
- Account creation for the gateway's signup (`POST /internal/auth/accounts`): password policy, Firebase user with a UUID uid and an unverified email, claims, profile document, compensation, welcome notification.
- Session establishment for the gateway's signin, refresh and OAuth2 flows (`POST /internal/auth/sessions`): active check, verified-email check on sign-in, stale‑claims push, last‑login record, effective permissions.
- "Continue with Google" account resolution (`POST /internal/auth/federated-sessions`): Google `sub` → user link (`federated_identities`), link by verified email or provision a passwordless user, session checks, Firebase custom token.
- Session revocation for the gateway's logout (`POST /internal/auth/users/{userId}/revocations`).
- Session status for the gateway's revocation check (`GET /internal/auth/users/{userId}/session-status`): Firebase `tokensValidAfterTimestamp` in epoch seconds and the disabled flag, so the gateway rejects access tokens after logout or disable.
- Roles: the three seeded system roles (`USER`, `VENDOR`, `ADMIN`) and up to 50 **custom roles** (name, description, 1–16 catalog permissions), plus who holds which role and who granted it.
- Permission expansion at token issue: `permissions` claim = sorted union of the user's custom roles' permissions; `ADMIN` = the full `Permission` enum ([07](../01-cross-cutting/07-roles-and-permissions.md)).
- Role audit trail: every role create / update / delete / grant / revoke writes a `role_audit_events` row (R12).
- Shipping addresses (max 5 per user, exactly one default).
- Admin user management: list/search and view (`users:read`), enable/disable (`users:manage`), grant/revoke `ADMIN` or custom roles (system `ADMIN` only).
- Role management API (system `ADMIN` only, non‑delegable): permission catalog, role CRUD, role holders.
- First admin bootstrap at startup, only when `SHOPMCP_BOOTSTRAP_ADMIN_EMAIL` and `SHOPMCP_BOOTSTRAP_ADMIN_PASSWORD` are set (they are not in `application.yml`).

**Not responsible for**

| Concern | Owner |
|---|---|
| Vendor applications, approval, store profiles (it only stores the `VENDOR` role when told) | vendor-service |
| Sending welcome emails / in‑app messages (it only fires a `WELCOME` request) | notification-service |
| Public auth endpoints `/api/auth/*` and `/oauth2/*` (OAuth2 authorization code + PKCE), calling Firebase REST (`accounts:signInWithPassword`, Secure Token refresh), returning tokens | api-gateway |
| Password checks, lockout / throttling, ID and refresh token issue | Firebase Auth (called by the gateway) |
| Rate limiting sign‑in / sign‑up attempts per IP | api-gateway |
| Validating Firebase ID tokens, the logout / disable session check, the access-rule table, and setting the `X-User-*` headers for every service (services validate nothing) | api-gateway |
| Copying the shipping address into an order (it only serves the address) | order-service |
| Defining the permission catalog (`Permission` enum, `ToolAccessRules`) | Code: the `Permission` enum, copied in every service's `security` package (a new permission = a new release of each service) |
| Enforcing roles and permissions on every endpoint, including user-service's own (`users-read`, `users-status`, `users-roles`, `roles`, `own-profile`, …) | api-gateway rule table `shopmcp.gateway.access` (user-service only stores roles and validates custom-role permission sets) |

## 3. At a glance

| Item | Value |
|---|---|
| Port | `8081` |
| Bind address | `127.0.0.1` (`server.address`); `SERVER_ADDRESS=0.0.0.0` inside a private container / Kubernetes network where only the gateway is exposed |
| Database | Firestore (`shopmcp.firebase.project-id`) |
| Base package | `com.shopmcp.user` |
| Service URL | `http://localhost:8081` |
| Gateway prefixes | `/api/users/**`, `/api/roles/**`, `/api/permissions` (`/api/auth/*` and `/oauth2/*` are served by the gateway itself) |
| Internal prefix | `/internal/users/**`, `/internal/auth/**` (never routed by the gateway; no token, protected by the network) |
| Tables | `users`, `roles`, `role_permissions`, `user_roles`, `role_audit_events`, `refresh_tokens`, `addresses` |
| Caller identity | `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles`, `X-User-Permissions`, set by the gateway (`GatewayUserFilter`) |

## 4. Dependencies

### 4.1 Services user-service calls

| Service | Endpoint | When | Style |
|---|---|---|---|
| notification-service | `POST /internal/notifications` (`type: WELCOME`, `recipientType: USER`) | After a successful signup commits | Fire‑and‑forget: separate subscription, 2 s timeout, **no retry**, circuit breaker `notification`, errors logged at WARN |

> user-service has **no synchronous dependency** in any request path. If notification-service is down, signup still returns `201`.

### 4.2 Services that call user-service

| Caller | Endpoint | Purpose |
|---|---|---|
| api-gateway | All public `/api/users/**`, `/api/roles/**`, `/api/permissions` routes | Routing and access control |
| api-gateway (auth) | `POST /internal/auth/accounts` · `POST /internal/auth/sessions` · `POST /internal/auth/federated-sessions` · `POST /internal/auth/users/{userId}/revocations` · `GET /internal/auth/users/{userId}/session-status` | Signup, session check after Firebase accepted credentials or a refresh token (`/api/auth/*` and `/oauth2/*`), Google sign-in / sign-up, logout, revocation check of access tokens (every authenticated request whose status is not cached, 30 s cache per user). See [03 §29–33](03-api-endpoints.md#29-create-an-account) |
| vendor-service | `POST /internal/users/{userId}/roles` | Grant `VENDOR` on approval (revoke if ever needed) |
| order-service | `GET /internal/users/{userId}/addresses/{addressId}` | Snapshot shipping address at checkout |
| notification-service | `GET /internal/users/{userId}` · `GET /internal/users/admins` | Resolve email / list active admins (system `ADMIN` holders only) for `ADMINS` recipients |
| mcp-server (via gateway, user JWT) | Public and admin endpoints | Chat tools such as `admin_list_users` (`users:read`), `admin_set_user_status` (`users:manage`), role‑management tools (`ADMIN` only), `get_my_addresses` |
| Every service with admin endpoints | — (reads the gateway's `X-User-*` headers only) | The gateway turns the `roles` / `permissions` custom claims this service maintains into `X-User-Roles` / `X-User-Permissions`; no service calls user-service for authorization |

## 5. Configuration

### 5.1 `application.yml`

The file holds **literal values only** (no `${VAR:default}` placeholders). Secrets are shown as `<…>` here; never copy them into docs or logs.

```yaml
server:
  port: 8081
  address: 127.0.0.1

spring:
  application:
    name: user-service
  jackson:
    default-property-inclusion: non_null

shopmcp:
  firebase:
    project-id: <user Firebase project id>
    credentials-path: <service account JSON path, git-ignored>
  firebase-auth:
    api-key: <user-service Firebase Web API key>
    identity-toolkit-url: https://identitytoolkit.googleapis.com
    timeout: 5s
  services:
    notification-service: http://localhost:8088
  rules:
    max-addresses-per-user: 5
    custom-role-limit: 50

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

- **No security settings.** There is no issuer, audience, JWKS URI, `auth-project-id` or internal token: the api-gateway validates the Firebase ID token and sets the `X-User-*` headers, and user-service only reads them (§6, `security/`).
- **No `emulator-host`.** Unset means the real Firestore and Firebase Auth project; set `SHOPMCP_FIREBASE_EMULATORHOST` to use the emulator.
- **No admin bootstrap values.** `shopmcp.bootstrap.admin.email` / `.password` are not in the file; the first admin is created only when both are supplied from outside (§5.2, rule 21).
- Tests load `src/test/resources/config/application.yml`, which overrides `shopmcp.firebase-auth.api-key` with a test value.

### 5.2 Overrides

Any property can be overridden with Spring's relaxed binding of its path (upper case, `.` → `_`, `-` removed). The old variable names (`INTERNAL_TOKEN`, `USER_SERVICE_FIRESTORE_EMULATOR_HOST`, `ADMIN_EMAIL`, `ADMIN_PASSWORD`, `JWT_*`, `DB_*`, `EUREKA_URL`) are no longer read.

| Name | Property | Default | Description |
|---|---|---|---|
| `SERVER_PORT` | `server.port` | `8081` | HTTP port |
| `SERVER_ADDRESS` | `server.address` | `127.0.0.1` | Bind address. Keep `127.0.0.1` on one machine so only the gateway and the other local services can reach `/internal/**`; use `0.0.0.0` only inside a private container / Kubernetes network where only the gateway is exposed |
| `SHOPMCP_FIREBASE_PROJECTID` | `shopmcp.firebase.project-id` | from yml | Firebase / Firestore project |
| `SHOPMCP_FIREBASE_CREDENTIALSPATH` | `shopmcp.firebase.credentials-path` | from yml | Service-account JSON (git-ignored) |
| `SHOPMCP_FIREBASE_EMULATORHOST` | `shopmcp.firebase.emulator-host` | *(unset)* | `host:port` of the Firebase emulator; unset = real Firestore / Firebase Auth |
| `SHOPMCP_FIREBASEAUTH_APIKEY` | `shopmcp.firebase-auth.api-key` | from yml | Firebase Web API key of user-service's project (Identity Toolkit calls) |
| `SHOPMCP_SERVICES_NOTIFICATIONSERVICE` | `shopmcp.services.notification-service` | `http://localhost:8088` | notification-service base URL |
| `SHOPMCP_RULES_MAXADDRESSESPERUSER` | `shopmcp.rules.max-addresses-per-user` | `5` | Address limit per user |
| `SHOPMCP_RULES_CUSTOMROLELIMIT` | `shopmcp.rules.custom-role-limit` | `50` | Max number of custom roles (R6). Keep at 50 unless the contract in 07 changes; lowering it never deletes roles, it only blocks new ones |
| `SHOPMCP_BOOTSTRAP_ADMIN_EMAIL` | `shopmcp.bootstrap.admin.email` | *(unset)* | Bootstrap admin email. Not in the yml |
| `SHOPMCP_BOOTSTRAP_ADMIN_PASSWORD` | `shopmcp.bootstrap.admin.password` | *(unset)* | Bootstrap admin password (must pass the password policy). Not in the yml |

> The admin bootstrap runs only when **both** `SHOPMCP_BOOTSTRAP_ADMIN_EMAIL` and `SHOPMCP_BOOTSTRAP_ADMIN_PASSWORD` are set and non-blank. Set them for the first start, then remove them.

## 6. Package structure

```
user-service/src/main/java/com/shopmcp/user/
├── UserServiceApplication.java
├── controller/
│   ├── InternalAuthController.java      # /internal/auth/** (accounts, sessions, federated-sessions, revocations, session-status) for api-gateway
│   ├── UserController.java              # /api/users/me, /me/password
│   ├── AddressController.java           # /api/users/me/addresses/**
│   ├── UserManagementController.java    # /api/users, /api/users/{userId}/** (gateway rules users-read, users-status, users-roles)
│   ├── RoleController.java              # /api/roles/** (gateway rule roles)
│   ├── PermissionController.java        # /api/permissions (gateway rule roles)
│   └── InternalUserController.java      # /internal/users/**
├── service/
│   ├── AuthService.java                 # create account, establishSession, establishFederatedSession, revokeSessions, sessionStatus
│   ├── UserProfileService.java          # profile read/update, change password
│   ├── AddressService.java              # CRUD, max 5, default handling
│   ├── UserManagementService.java       # list/search, detail, status (ADMIN-target and last-admin guards)
│   ├── RoleService.java                 # permission catalog, custom role CRUD, holders (R1-R6, R12)
│   ├── RoleAssignmentService.java       # grant/revoke: /api/users/{userId}/roles (R7-R11) + internal VENDOR, audit rows
│   ├── PermissionResolver.java  RolePermissions.java  PermissionSetValidator.java
│   ├── ClaimsSynchronizer.java          # pushes roles / permissions custom claims to Firebase
│   ├── RoleAuditEvents.java  RoleNames.java  PasswordPolicy.java  Emails.java  Texts.java
│   ├── InternalUserService.java         # summary, address snapshot, admins list
│   ├── BootstrapService.java            # seeds system roles, creates/promotes the first admin
│   └── NotificationPublisher.java       # fire-and-forget wrapper around NotificationClient
├── repository/
│   ├── UserRepository.java  UserQuery.java  FederatedIdentityRepository.java
│   ├── RoleRepository.java  RoleQuery.java  RoleAuditRepository.java  AddressRepository.java
│   ├── TransactionRunner.java  Tx.java  DocumentIds.java
│   └── support/  FirestoreConfig, FirestoreFactory, FirestoreReactive, FirestoreValues, FirebaseCredentials
├── entity/          User, Address, Role, RoleAuditEvent, FederatedIdentity, SystemRoles + enums
├── dto/
│   ├── request/   SignupRequest, SessionRequest (internal), FederatedSessionRequest (internal),
│   │              UpdateProfileRequest, ChangePasswordRequest, AddressRequest,
│   │              UserSearchRequest, UpdateUserStatusRequest, UpdateUserRoleRequest,
│   │              ChangeRoleRequest (internal), CreateRoleRequest, UpdateRoleRequest,
│   │              RoleSearchRequest, RoleHolderSearchRequest
│   └── response/  UserResponse, AuthUserResponse, SessionResponse (internal),
│                  FederatedSessionResponse (internal), SessionStatusResponse (internal), AddressResponse,
│                  ManagedUserSummaryResponse, ManagedUserDetailResponse,
│                  UserSummaryResponse, InternalAddressResponse, RoleResponse, PermissionResponse, PageResponse
├── mapper/          UserMapper, RoleMapper, AddressMapper
├── client/
│   ├── InternalWebClientFactory.java    # WebClient for other services: forwards X-Correlation-Id and X-User-Id (gateway user only), no token
│   ├── InternalClientConfig.java  DownstreamGuard.java  RetryPolicy.java
│   ├── NotificationClient.java
│   ├── FirebaseIdentityClient.java      # Firebase Admin SDK (users, claims, revocation, custom tokens)
│   ├── IdentityToolkitClient.java       # Firebase REST (password check for change password) with the Web API key
│   └── dto/
├── exception/       ShopException, ErrorCode, UserErrorCode, GlobalExceptionHandler, ProblemDetail* + user-service exceptions
├── security/
│   ├── SecurityConfig.java              # anyExchange().permitAll() (access rules live in the gateway)
│   ├── ShopSecurity.java                # stateless chain, ProblemDetail entry point / denied handler, adds GatewayUserFilter
│   ├── GatewayUserFilter.java           # X-User-* headers → CurrentUser + PreAuthenticatedAuthenticationToken (ROLE_<role>)
│   ├── GatewayHeaders.java              # X-User-Id, X-User-Email, X-User-Name, X-User-Roles, X-User-Permissions
│   ├── CurrentUser.java  CurrentUserResolver.java  SecuritySupportConfig.java
│   ├── ProblemDetailAuthenticationEntryPoint.java  ProblemDetailAccessDeniedHandler.java
│   └── Permission.java  SystemRole.java  ShopClaims.java
├── validation/      ValidPostalCode, PostalCodeValidator, ValidationPatterns, RoleText
├── web/             CorrelationIdFilter, CorrelationId, CorrelationContextPropagation, PageQuery, SortQuery
├── util/            Ids, Money, SearchTokens, Secrets
└── config/
    ├── FirebaseProperties.java          # @ConfigurationProperties("shopmcp.firebase")
    ├── FirebaseAuthProperties.java      # @ConfigurationProperties("shopmcp.firebase-auth")
    ├── ServiceUrls.java                 # @ConfigurationProperties("shopmcp.services")
    ├── UserRulesProperties.java         # @ConfigurationProperties("shopmcp.rules")
    ├── BootstrapAdminProperties.java    # @ConfigurationProperties("shopmcp.bootstrap.admin"), set from outside only
    ├── FirebaseAdminConfig.java  ClockConfig.java  WebSupportConfig.java  OpenApiConfig.java
    └── BootstrapRunner.java             # ApplicationRunner → BootstrapService
```

`src/main/resources` holds `application.yml` and `firestore.indexes.json`. There is no JWT decoder, `JwtRoleConverter`, `GatewayPermissionsFilter`, `InternalTokenFilter` or oauth2-resource-server dependency: the `Permission` enum and the header classes live in user-service's own `security` package.

## 7. Business rules

1. **Email** is trimmed and lowercased (`toLowerCase(Locale.ROOT)`) before every lookup and insert. It is unique and **cannot be changed** through the API.
2. **Signup never accepts a role.** Every new user gets exactly `USER` (`granted_by = 'SYSTEM'`) and status `ACTIVE`. Signup returns the user, **no tokens**.
3. **Password policy:** 8–64 characters, at least one letter and one digit, not equal to the email (case‑insensitive). Violations → `400 WEAK_PASSWORD`. A new password must also differ from the current one.
4. **BCrypt** (strength 12) always runs on `Schedulers.boundedElastic()`, never on the Netty event loop.
5. **Public auth is not here.** Sign‑in and refresh credentials are checked by Firebase, called by the api-gateway. user-service never receives a sign‑in password or a refresh token and has no `/api/auth/**` mapping.
6. **Session check order** (`POST /internal/auth/sessions`, after Firebase accepted the credentials): user document exists (`404 USER_NOT_FOUND`) → status `ACTIVE` (`403 ACCOUNT_DISABLED`) → only when `signIn` is `true`, the Firebase email is verified (`403 EMAIL_NOT_VERIFIED`) → push claims if `claimsStale` → record `lastLoginAt` only when `signIn` is `true`. A token refresh never checks verification.
6a. **Email verification is mandatory for password sign-in.** Signup creates the Firebase user with `emailVerified = false`; the gateway sends the Firebase verification link and the user cannot sign in with the password until they open it. Google sign-in does not need it: Google already verified the address.
7. **`claimsChanged`** is `true` only when a stale‑claims push succeeded. The gateway then refreshes the Firebase ID token once so the new `roles` / `permissions` claims appear. A failed push keeps `claimsStale` set and is retried at the next session.
8. **Session user** (`SessionResponse.user`): `id, email, firstName, lastName, roles` and the **effective** permissions (all catalog values for `ADMIN`), the same shape as `AuthUserResponse` everywhere else.
9. **Account creation** (`POST /internal/auth/accounts`) uses a new UUID as the Firebase uid, sets the claims `roles: [USER]`, `permissions: []`, writes the profile, and deletes the Firebase user again if the claims or profile write fails.
9a. **Continue with Google** (`POST /internal/auth/federated-sessions`). The gateway runs the Google OAuth code flow and validates Google's `id_token`; user-service never sees Google tokens. Only `provider = google.com` with `emailVerified = true` is accepted (`400 VALIDATION_FAILED` / `403 EMAIL_NOT_VERIFIED`). Resolution order: existing `federated_identities/{provider}:{subject}` link → Firebase user with the same email (linked; if its email was unverified, it is marked verified, its password is replaced with a random 32-byte secret and its refresh tokens are revoked, so whoever registered the address without proving it loses access) → new user created like signup but passwordless, `emailVerified = true`, first name falling back to the email local part. Firebase's own Google provider is **not** used, so the uid stays our UUID. Then the session rules of rule 6 apply (no verification check) and a Firebase custom token is returned for the gateway to exchange (`accounts:signInWithCustomToken`); the token carries no claims of its own, `roles` / `permissions` come from the user's stored custom claims. The custom token is never logged.
10. **Unknown user on revocation** counts as success.
11. **Sign‑out** (`POST /internal/auth/users/{userId}/revocations`) revokes every Firebase refresh token of the user and always returns `204`. Firebase moves the user's `tokensValidAfterTimestamp` to now; the gateway reads it through `GET /internal/auth/users/{userId}/session-status` and rejects every access token signed in earlier (`401 TOKEN_REVOKED`). The session status reads only Firebase (`getUser`), not the profile document; an unknown user → `404 USER_NOT_FOUND`.
12. **Change password** requires the current password and revokes **all** of the user's refresh tokens.
13. **Disabling a user** disables the Firebase user and revokes all of their refresh tokens. The gateway rejects their access token with `401 TOKEN_REVOKED` once its cached session status expires (≤ `SESSION_CHECK_CACHE_TTL`, 30 s). Re‑enabling also clears any lockout. Disabling is the **immediate kill switch** for every role and permission. Only `ADMIN` may change the status of a user who holds `ADMIN` (a `users:manage` custom role gets `403`), and the last active admin cannot be disabled (`409 LAST_ADMIN`).
14. **Admins cannot modify themselves:** disabling yourself or revoking your own `ADMIN` → `409 CANNOT_MODIFY_SELF` (R8).
15. **User role API (`PATCH /api/users/{userId}/roles`) grants/revokes `ADMIN` and custom roles only** (R7). `USER` or `VENDOR` → `400 ROLE_NOT_ASSIGNABLE`; unknown name → `404 ROLE_NOT_FOUND`. **Internal role API manages only `VENDOR`**; anything else (including `ADMIN` and custom roles) → `400 ROLE_NOT_ASSIGNABLE`. `USER` can never be revoked.
16. Role grant and revoke are **idempotent** (R10): granting an existing role or revoking a missing one is a no‑op that returns `200` with the current state and writes no audit row. Granting to a `DISABLED` user is allowed (R11).
17. **Addresses:** max **5** per user (`409 ADDRESS_LIMIT_REACHED` on the 6th). If a user has ≥ 1 address, **exactly one** is default. The first address becomes default automatically. Deleting the default promotes the **most recently created** remaining address. Address writes lock the user row (`SELECT … FOR UPDATE`) so concurrent requests cannot break these rules.
18. **Postal code:** for `country = "IN"` it must be 6 digits not starting with 0 (`^[1-9][0-9]{5}$`). `country` defaults to `IN`.
19. **Phone** (profile and address) must match `^\+?[1-9]\d{9,14}$`, e.g. `+919876543210`.
20. **Ownership:** address queries always filter by the `user_id` from the gateway's `X-User-Id` header (`CurrentUser.userId()`). Another user's address → `404 ADDRESS_NOT_FOUND`.
21. **Admin bootstrap:** the email and password are never in `application.yml`. At startup, if no active `ADMIN` exists and both `SHOPMCP_BOOTSTRAP_ADMIN_EMAIL` and `SHOPMCP_BOOTSTRAP_ADMIN_PASSWORD` are set, create that user with roles `USER, ADMIN` and `emailVerified = true` (or grant `ADMIN` if the email already exists, marking its email verified). If an active admin already exists and the bootstrap email's account holds `ADMIN` but is unverified, it is marked verified so it can still sign in. Never overwrites an existing password.
22. **Never log** passwords, hashes, JWTs, refresh tokens, Firebase custom tokens or the Web API key. Mask phones (`+91******3210`).
23. **Custom role name** (R1): `^[A-Z][A-Z0-9_]{2,39}$`, unique, not `USER`/`VENDOR`/`ADMIN`/`SYSTEM`/`ANONYMOUS` → `400 VALIDATION_FAILED` / `400 RESERVED_ROLE_NAME` / `409 ROLE_ALREADY_EXISTS`. The name is **immutable** (R3); only description and permissions change (PUT replaces the set).
24. **Permission set** (R2): 1–16 distinct values from the `Permission` catalog → else `400 INVALID_PERMISSION`. `roles:manage` is not in the catalog: it is a system permission the gateway grants only to `ADMIN` (gateway rules `users-roles` and `roles`), so role management and role assignment are non‑delegable (👑).
25. **System roles** `USER`, `VENDOR`, `ADMIN` are seeded by V1, can't be edited or deleted (R4, `409 SYSTEM_ROLE_IMMUTABLE`). `ADMIN` has no `role_permissions` rows; its permissions are the whole enum, expanded in code.
26. **Delete** only unassigned custom roles (R5, `409 ROLE_IN_USE`), backed by `fk_user_roles_role ON DELETE RESTRICT`. At most **50** custom roles (R6, `409 CUSTOM_ROLE_LIMIT_REACHED`, `CUSTOM_ROLE_LIMIT`).
27. **Last admin** (R9): revoking `ADMIN` from, or disabling, the last **active** admin → `409 LAST_ADMIN`, checked with a locking count (`SELECT COUNT(*) … FOR UPDATE`) in the same transaction as the change.
28. **Audit** (R12): every role create/update/delete/grant/revoke (`/api/roles`, `/api/users/{userId}/roles`, internal `VENDOR` grant, bootstrap) writes one `role_audit_events` row in the same transaction. The signup `USER` grant is not audited.
29. **Endpoints check permissions, never custom role names.** A new custom role works with no code change; a new permission needs a release.
30. **Identity comes only from gateway headers.** user-service validates no token and has no internal-token check. `GatewayUserFilter` builds the `CurrentUser` (`userId`, `email`, `name`, `roles`, `permissions`) from `X-User-Id`, `X-User-Email` / `X-User-Name` (URL-decoded), `X-User-Roles` and `X-User-Permissions`; authorities are `ROLE_<role>`. Without `X-User-Id` the request is anonymous and **`X-User-Permissions` is ignored** (`CurrentUserResolver.permissions()` reads the `CurrentUser` only); an endpoint that needs a user returns `401 UNAUTHORIZED`. The gateway strips any client-sent `X-User-*` headers, and `/internal/**` is reachable only from the same machine (`server.address: 127.0.0.1`) or the private network.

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

- **Claim vs response:** the JWT `permissions` claim carries only custom‑role permissions (`RolePermissions.claims`); for `ADMIN` it is empty, because the gateway grants `ADMIN` its permissions (the 11 catalog values plus `roles:manage`) from its own yml and filters custom‑role claims to the 11 delegable values, then sends the result to every service as `X-User-Permissions`. Response DTOs (`user.permissions`) still list the full catalog for `ADMIN` (`RolePermissions.effective`).
- **When:** at sign‑in and refresh (and when building `GET /api/users/me` and `/api/users` responses). A grant, revoke or role edit is therefore visible at the holder's **next** token issue, ≤ 15 minutes later. To cut access immediately, disable the user.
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
| [03-api-endpoints.md](03-api-endpoints.md) | Every public, admin (users, roles, permissions) and internal endpoint, including the internal auth endpoints used by the gateway |
| [04-sequence-flows.md](04-sequence-flows.md) | Signup, signin (password and OAuth2 + PKCE), Continue with Google, email verification, refresh, signout through the gateway, password, addresses, admin users, custom roles (create, edit, delete, grant, revoke `ADMIN`), permission expansion, support agent end to end, internal, caller identity from gateway headers, bootstrap |
