# 02 — Class Diagram (user-service)

Layered design: **controller → service → repository / client**. Controllers never touch repositories or entities; services never see `ServerHttpRequest`; repositories hold every SQL statement. All I/O methods return `Mono<…>` / `Flux<…>`.

The full diagram is split into four views so each stays readable:

1. [Web layer → services](#11-web-layer-to-services)
2. [Services → repositories, clients, security](#12-services-to-repositories-clients-and-security)
3. [Entities and enums](#13-entities-and-enums)
4. [Security (gateway trust)](#16-security-gateway-trust)
5. [Exceptions](#3-exceptions)

## 1. Layered class diagram

### 1.1 Web layer to services

```mermaid
classDiagram
    direction LR

    class InternalAuthController {
        <<RestController>>
        +createAccount(SignupRequest req) Mono~UserResponse~
        +establishSession(SessionRequest req) Mono~SessionResponse~
        +sessionStatus(String userId) Mono~SessionStatusResponse~
        +revokeSessions(String userId) Mono~Void~
    }
    class UserController {
        <<RestController>>
        +getMe() Mono~UserResponse~
        +updateMe(UpdateProfileRequest req) Mono~UserResponse~
        +changePassword(ChangePasswordRequest req) Mono~Void~
    }
    class AddressController {
        <<RestController>>
        +list() Flux~AddressResponse~
        +create(AddressRequest req) Mono~ResponseEntity~AddressResponse~~
        +update(String addressId, AddressRequest req) Mono~AddressResponse~
        +delete(String addressId) Mono~Void~
        +makeDefault(String addressId) Mono~AddressResponse~
    }
    class UserManagementController {
        <<RestController>>
        +list(UserSearchRequest query) Mono~PageResponse~ManagedUserSummaryResponse~~
        +get(String userId) Mono~ManagedUserDetailResponse~
        +updateStatus(String userId, UpdateUserStatusRequest req) Mono~ManagedUserDetailResponse~
        +changeRole(String userId, UpdateUserRoleRequest req) Mono~ManagedUserDetailResponse~
    }
    class RoleController {
        <<RestController>>
        +list(RoleSearchRequest query) Mono~PageResponse~RoleResponse~~
        +get(String roleId) Mono~RoleResponse~
        +create(CreateRoleRequest req) Mono~ResponseEntity~RoleResponse~~
        +update(String roleId, UpdateRoleRequest req) Mono~RoleResponse~
        +delete(String roleId) Mono~ResponseEntity~Void~~
        +listUsers(String roleId, RoleHolderSearchRequest query) Mono~PageResponse~ManagedUserSummaryResponse~~
    }
    class PermissionController {
        <<RestController>>
        +list() Flux~PermissionResponse~
    }
    class InternalUserController {
        <<RestController>>
        +getUser(String userId) Mono~UserSummaryResponse~
        +getAddress(String userId, String addressId) Mono~InternalAddressResponse~
        +changeRole(String userId, ChangeRoleRequest req, String xUserId) Mono~UserSummaryResponse~
        +listAdmins() Flux~UserSummaryResponse~
    }
    class ClientInfoExtractor {
        <<Component>>
        +extract(ServerHttpRequest http) ClientInfo
    }
    class CurrentUserResolver {
        <<support>>
        +currentUser() Mono~CurrentUser~
        +permissions() Mono~Set~String~~
        +hasPermission(Permission permission) Mono~Boolean~
    }

    class AuthService {
        +signup(SignupRequest req) Mono~UserResponse~
        +establishSession(SessionRequest req) Mono~SessionResponse~
        +sessionStatus(String userId) Mono~SessionStatusResponse~
        +revokeSessions(String userId) Mono~Void~
    }
    class UserService {
        +getProfile(String userId) Mono~UserResponse~
        +updateProfile(String userId, UpdateProfileRequest req) Mono~UserResponse~
        +changePassword(String userId, ChangePasswordRequest req) Mono~Void~
    }
    class AddressService {
        +list(String userId) Flux~AddressResponse~
        +create(String userId, AddressRequest req) Mono~AddressResponse~
        +update(String userId, String addressId, AddressRequest req) Mono~AddressResponse~
        +delete(String userId, String addressId) Mono~Void~
        +makeDefault(String userId, String addressId) Mono~AddressResponse~
    }
    class UserManagementService {
        +search(UserSearchRequest query) Mono~PageResponse~ManagedUserSummaryResponse~~
        +getDetail(String userId) Mono~ManagedUserDetailResponse~
        +updateStatus(CurrentUser actor, String userId, UpdateUserStatusRequest req) Mono~ManagedUserDetailResponse~
    }
    class RoleAssignmentService {
        +changeUserRole(CurrentUser admin, String userId, UpdateUserRoleRequest req) Mono~ManagedUserDetailResponse~
        +changeVendorRole(String userId, ChangeRoleRequest req, String actorId) Mono~UserSummaryResponse~
    }
    class RoleService {
        +catalog() Flux~PermissionResponse~
        +search(RoleSearchRequest query) Mono~PageResponse~RoleResponse~~
        +get(String roleId) Mono~RoleResponse~
        +create(CurrentUser admin, CreateRoleRequest req) Mono~RoleResponse~
        +update(CurrentUser admin, String roleId, UpdateRoleRequest req) Mono~RoleResponse~
        +delete(CurrentUser admin, String roleId) Mono~Void~
        +holders(String roleId, RoleHolderSearchRequest query) Mono~PageResponse~ManagedUserSummaryResponse~~
    }
    class InternalUserService {
        +getSummary(String userId) Mono~UserSummaryResponse~
        +getAddress(String userId, String addressId) Mono~InternalAddressResponse~
        +listActiveAdmins() Flux~UserSummaryResponse~
    }

    InternalAuthController --> AuthService
    UserController --> UserService
    UserController --> CurrentUserResolver
    AddressController --> AddressService
    AddressController --> CurrentUserResolver
    UserManagementController --> UserManagementService
    UserManagementController --> RoleAssignmentService
    UserManagementController --> CurrentUserResolver
    RoleController --> RoleService
    RoleController --> CurrentUserResolver
    PermissionController --> RoleService
    InternalUserController --> InternalUserService
    InternalUserController --> RoleAssignmentService
```

### 1.2 Services to repositories, clients and security

```mermaid
classDiagram
    direction TB

    class AuthService
    class UserService
    class AddressService
    class UserManagementService
    class InternalUserService
    class RoleService
    class RoleAssignmentService
    class BootstrapService {
        +bootstrap() Mono~BootstrapResult~
    }
    class BootstrapRunner {
        <<ApplicationRunner>>
        +run(ApplicationArguments args) void
    }

    class PermissionResolver {
        <<Component>>
        +resolve(Set~String~ roleNames) Mono~UserAuthorities~
        +permissionsOfRole(String roleName) Mono~Set~Permission~~
        +invalidate(String roleName) void
        +invalidateAll() void
    }
    class UserAuthorityLoader {
        <<Component>>
        +load(String userId) Mono~UserAuthorities~
        +loadAll(Collection~String~ userIds) Mono~Map~
        +grant(String userId, String role, String grantedBy) Mono~Boolean~
        +revoke(String userId, String role) Mono~Boolean~
    }
    class RefreshTokenService {
        +issue(String userId, String familyId, ClientInfo client) Mono~IssuedRefreshToken~
        +validateForRotation(String rawToken) Mono~RefreshToken~
        +rotate(RefreshToken current, ClientInfo client) Mono~IssuedRefreshToken~
        +revokeFamily(String familyId, RevocationReason reason) Mono~Integer~
        +revokeAllForUser(String userId, RevocationReason reason) Mono~Integer~
        +findByRawToken(String rawToken) Mono~RefreshToken~
        +purgeExpired(Instant cutoff) Mono~Long~
        -generateRawToken() String
        -sha256Hex(String raw) String
    }
    class PasswordService {
        +hash(String raw) Mono~String~
        +matches(String raw, String hash) Mono~Boolean~
        +dummyCheck(String raw) Mono~Boolean~
        +validatePolicy(String password, String email) Mono~Void~
    }
    class RoleAuditWriter {
        <<Component>>
        +record(String actorId, RoleAuditAction action, String roleName, String targetUserId, Object details) Mono~Void~
    }
    class NotificationPublisher {
        +sendWelcome(User user) void
    }

    class UserRepository {
        <<R2dbcRepository>>
        +findByEmail(String email) Mono~User~
        +existsByEmail(String email) Mono~Boolean~
    }
    class UserRepositoryCustom {
        <<interface>>
        +search(UserSearchCriteria c, Pageable p) Flux~User~
        +count(UserSearchCriteria c) Mono~Long~
        +lockById(String userId) Mono~String~
        +registerFailedLogin(String userId, int maxAttempts, Instant lockUntil, Instant now) Mono~Integer~
        +registerSuccessfulLogin(String userId, Instant now) Mono~Integer~
        +findActiveAdmins() Flux~User~
        +existsActiveAdmin() Mono~Boolean~
        +countActiveAdminsForUpdate() Mono~Long~
    }
    class UserRoleRepository {
        <<DatabaseClient>>
        +findRolesByUserId(String userId) Flux~String~
        +findByUserIds(Collection~String~ userIds) Flux~UserRole~
        +insertIgnore(UserRole row) Mono~Integer~
        +delete(String userId, String role) Mono~Integer~
        +countByRole(String role) Mono~Long~
        +countByRoles(Collection~String~ roles) Flux~RoleCount~
    }
    class RoleRepository {
        <<R2dbcRepository>>
        +findByName(String name) Mono~Role~
        +findByNameForShare(String name) Mono~Role~
        +existsByName(String name) Mono~Boolean~
        +findByIdForUpdate(String id) Mono~Role~
        +countCustomForUpdate() Mono~Long~
        +search(RoleSearchCriteria c, Pageable p) Flux~Role~
        +count(RoleSearchCriteria c) Mono~Long~
    }
    class RolePermissionRepository {
        <<DatabaseClient>>
        +findByRoleId(String roleId) Flux~Permission~
        +findByRoleIds(Collection~String~ roleIds) Flux~RolePermission~
        +findByRoleNames(Collection~String~ names) Flux~RolePermissionRow~
        +insertAll(String roleId, Set~Permission~ perms, Instant now) Mono~Integer~
        +deleteByRoleId(String roleId) Mono~Integer~
    }
    class RoleAuditRepository {
        <<R2dbcRepository>>
        +save(RoleAuditEvent e) Mono~RoleAuditEvent~
    }
    class RefreshTokenRepository {
        <<R2dbcRepository>>
        +findByTokenHash(String hash) Mono~RefreshToken~
        +markRotated(String id, String replacedBy, Instant now) Mono~Integer~
        +revokeFamily(String familyId, String reason, Instant now) Mono~Integer~
        +revokeAllByUserId(String userId, String reason, Instant now) Mono~Integer~
        +deleteExpiredBefore(Instant cutoff, int limit) Mono~Integer~
    }
    class AddressRepository {
        <<R2dbcRepository>>
        +findByIdAndUserId(String id, String userId) Mono~Address~
        +findAllForUser(String userId) Flux~Address~
        +countByUserId(String userId) Mono~Long~
        +clearDefault(String userId) Mono~Integer~
        +setDefault(String id, String userId) Mono~Integer~
        +findMostRecentByUserId(String userId) Mono~Address~
        +deleteByIdAndUserId(String id, String userId) Mono~Integer~
    }
    class NotificationClient {
        <<WebClient>>
        +send(NotificationRequestDto req) Mono~NotificationAcceptedDto~
    }
    class RefreshTokenCleanupJob {
        <<Scheduled>>
        +purge() void
    }

    UserRepository ..|> UserRepositoryCustom

    AuthService --> UserRepository
    AuthService --> FirebaseIdentityClient
    AuthService --> PasswordPolicy
    AuthService --> PermissionResolver
    AuthService --> ClaimsSynchronizer
    AuthService --> NotificationPublisher
    UserService --> UserRepository
    UserService --> PasswordService
    UserService --> UserAuthorityLoader
    UserService --> RefreshTokenService
    AddressService --> AddressRepository
    AddressService --> UserRepository
    UserManagementService --> UserRepository
    UserManagementService --> UserAuthorityLoader
    UserManagementService --> AddressRepository
    UserManagementService --> RefreshTokenService
    RoleAssignmentService --> UserRepository
    RoleAssignmentService --> RoleRepository
    RoleAssignmentService --> UserAuthorityLoader
    RoleAssignmentService --> RoleAuditWriter
    RoleAssignmentService --> UserManagementService : builds detail response
    RoleService --> RoleRepository
    RoleService --> RolePermissionRepository
    RoleService --> UserRoleRepository
    RoleService --> UserRepository
    RoleService --> UserAuthorityLoader
    RoleService --> PermissionResolver
    RoleService --> RoleAuditWriter
    InternalUserService --> UserRepository
    InternalUserService --> AddressRepository
    InternalUserService --> UserAuthorityLoader
    BootstrapRunner --> BootstrapService
    BootstrapService --> UserRepository
    BootstrapService --> UserAuthorityLoader
    BootstrapService --> RoleAuditWriter
    BootstrapService --> PasswordService
    UserAuthorityLoader --> UserRoleRepository
    UserAuthorityLoader --> PermissionResolver
    PermissionResolver --> RolePermissionRepository
    RoleAuditWriter --> RoleAuditRepository
    RefreshTokenService --> RefreshTokenRepository
    NotificationPublisher --> NotificationClient
    RefreshTokenCleanupJob --> RefreshTokenService
```

> **Who owns what.** `RoleService` manages role **definitions** (catalog, CRUD, holders). `RoleAssignmentService` manages **who holds which role** and enforces R7–R11 (admin API) and the `VENDOR`‑only rule (internal API). `UserAuthorityLoader` is the shared low‑level helper every service uses to read a user's roles and effective permissions and to insert/delete `user_roles` rows (it replaces the old role helper that only knew the `Role` enum). `PermissionResolver` turns role names into permissions and owns the in‑memory cache.

### 1.3 Entities and enums

```mermaid
classDiagram
    direction LR

    class Persistable {
        <<interface>>
        +getId() String
        +isNew() boolean
    }
    class BaseEntity {
        <<abstract>>
        -String id
        -Instant createdAt
        -Instant updatedAt
        -boolean isNew
        #markNew() void
    }
    class User {
        -String email
        -String passwordHash
        -String firstName
        -String lastName
        -String phone
        -UserStatus status
        -int failedLoginAttempts
        -Instant lockedUntil
        -Instant lastLoginAt
        -Long version
        -Set~String~ roles
        +newUser(String email, String hash, String first, String last, String phone) User$
        +isLocked(Instant now) boolean
        +isActive() boolean
        +displayName() String
    }
    class Address {
        -String userId
        -AddressLabel label
        -String fullName
        -String phone
        -String line1
        -String line2
        -String city
        -String state
        -String postalCode
        -String country
        -boolean defaultAddress
        +newFor(String userId) Address$
    }
    class RefreshToken {
        -String id
        -String userId
        -String tokenHash
        -String familyId
        -Instant expiresAt
        -Instant revokedAt
        -RevocationReason revokedReason
        -String replacedBy
        -String userAgent
        -String ipAddress
        -Instant createdAt
        +issue(String userId, String hash, String familyId, Instant expiresAt, ClientInfo c) RefreshToken$
        +isExpired(Instant now) boolean
        +isRevoked() boolean
    }
    class UserRole {
        <<record>>
        +String userId
        +String role
        +Instant grantedAt
        +String grantedBy
    }
    class Role {
        -String name
        -String description
        -boolean system
        -String createdBy
        -Long version
        -Set~Permission~ permissions
        +newCustom(String name, String description, String createdBy) Role$
        +isAdmin() boolean
    }
    class RolePermission {
        <<record>>
        +String roleId
        +Permission permission
        +Instant createdAt
    }
    class RoleAuditEvent {
        -String id
        -String actorId
        -RoleAuditAction action
        -String roleName
        -String targetUserId
        -String details
        -Instant createdAt
        +of(String actorId, RoleAuditAction action, String roleName, String targetUserId, String json) RoleAuditEvent$
    }
    class SystemRole {
        <<enumeration>>
        USER
        VENDOR
        ADMIN
        +assignableViaAdminApi() boolean
    }
    class Permission {
        <<enumeration>>
        USERS_READ
        USERS_MANAGE
        VENDORS_READ
        VENDORS_MANAGE
        CATEGORIES_MANAGE
        PRODUCTS_READ
        PRODUCTS_MODERATE
        INVENTORY_READ
        ORDERS_READ
        ORDERS_MANAGE
        PAYMENTS_READ
        +value() String
        +resource() String
        +action() String
        +description() String
    }
    class RoleAuditAction {
        <<enumeration>>
        ROLE_CREATED
        ROLE_UPDATED
        ROLE_DELETED
        ROLE_GRANTED
        ROLE_REVOKED
    }
    class RoleType {
        <<enumeration>>
        SYSTEM
        CUSTOM
    }
    class UserStatus {
        <<enumeration>>
        ACTIVE
        DISABLED
    }
    class AddressLabel {
        <<enumeration>>
        HOME
        WORK
        OTHER
    }
    class RoleAction {
        <<enumeration>>
        GRANT
        REVOKE
    }
    class RevocationReason {
        <<enumeration>>
        ROTATED
        SIGNOUT
        REUSE_DETECTED
        PASSWORD_CHANGED
        USER_DISABLED
    }

    BaseEntity ..|> Persistable
    RefreshToken ..|> Persistable
    RoleAuditEvent ..|> Persistable
    User --|> BaseEntity
    Address --|> BaseEntity
    Role --|> BaseEntity
    User "1" --> "1..*" UserRole : roles
    User "1" --> "0..5" Address : addresses
    User "1" --> "0..*" RefreshToken : sessions
    User --> UserStatus
    UserRole "0..*" --> "1" Role : role = name
    Role "1" --> "0..11" RolePermission : permissions
    RolePermission --> Permission
    Role ..> SystemRole : system rows match
    RoleAuditEvent --> RoleAuditAction
    Address --> AddressLabel
    RefreshToken --> RevocationReason
```

### 1.4 Internal value types (not JSON)

| Type | Package | Fields | Purpose |
|---|---|---|---|
| `ClientInfo` | `dto` | `userAgent`, `ipAddress` | Built by `ClientInfoExtractor` from `User-Agent` and the first `X-Forwarded-For` hop (else remote address). Keeps HTTP types out of services |
| `IssuedRefreshToken` | `service` | `rawToken`, `entity` | Raw value is returned to the client once and never stored |
| `UserSearchCriteria` | `repository` | `search`, `role` (any role name), `status`, `sortColumn`, `sortDirection` | Validated, whitelisted input for the admin search SQL. Also used by `RoleService.holders` with `role` fixed |
| `UserAuthorities` | `service` | `roles: List<String>` (sorted: system roles in enum order, then custom A→Z), `permissions: List<String>` (sorted A→Z) | Output of `PermissionResolver.resolve`. Input of every `UserMapper` method |
| `RoleSearchCriteria` | `repository` | `type` (`SYSTEM`/`CUSTOM`/null), `search`, `sortColumn`, `sortDirection` | Whitelisted input for the role list SQL (`name → name`, `createdAt → created_at`) |
| `RoleCount` / `RolePermissionRow` | `repository` | `role, count` / `roleName, permission` | Row types of the grouped count and of the name‑keyed permission query |
| `BootstrapResult` | `service` | enum `CREATED`, `PROMOTED`, `SKIPPED_ADMIN_EXISTS`, `SKIPPED_NOT_CONFIGURED`, `SKIPPED_WEAK_PASSWORD` | Logged by `BootstrapRunner` |

### 1.5 Key implementation notes

| Class | Note |
|---|---|
| `PermissionResolver` | `resolve(roles)`: if `roles` contains `ADMIN` → `permissions = Permission.values()` (all, **not** read from DB). Otherwise the sorted union of `permissionsOfRole(r)` for each custom role (`USER` / `VENDOR` contribute nothing and are never looked up). `permissionsOfRole` reads a Caffeine `AsyncCache<String, Set<Permission>>` (`expireAfterWrite = shopmcp.roles.permission-cache-ttl`, default 60 s, max 100 entries); misses for several roles load in **one** query `SELECT r.name, rp.permission FROM roles r LEFT JOIN role_permissions rp ON rp.role_id = r.id WHERE r.name IN (…)`. A DB value that is no longer in the enum (permission removed in a later release) is skipped with a WARN. `invalidate(name)` is called by `RoleService` **after commit** of an update or delete. Single instance: holders see the change at their next token issue. **Several instances:** other instances keep the old entry until the TTL expires, so worst‑case staleness is TTL + 15 min access‑token TTL. A shared cache or a pub/sub invalidation is future work |
| `UserAuthorityLoader` | `load(userId)` = `findRolesByUserId` → `PermissionResolver.resolve`. `loadAll(ids)` uses one `findByUserIds` query for a whole page (no N+1); permissions come from the cache. `grant` = `INSERT IGNORE` (1 = granted, 0 = already held); `revoke` = `DELETE` (1 = revoked, 0 = not held) |
| `RoleService` | Every write is `@Transactional` and writes its `role_audit_events` row through `RoleAuditWriter` in the same transaction (R12). `create` takes the custom‑role count with `countCustomForUpdate()` (`SELECT COUNT(*) FROM roles WHERE is_system = FALSE FOR UPDATE`, which locks the scanned index range and so serialises concurrent creates) before checking R6. `update` / `delete` start with `findByIdForUpdate` (`SELECT … FROM roles WHERE id = ? FOR UPDATE`): a concurrent grant of the same role waits on that row because the `user_roles` FK check takes a shared lock on the parent row |
| `RoleService.delete` | `countByRole(name) > 0` → `RoleInUseException`. A MySQL error 1451 (FK `fk_user_roles_role` violation) from the `DELETE` is also mapped to `RoleInUseException`, as a backstop. `role_permissions` rows go with `ON DELETE CASCADE` |
| `RoleAssignmentService` | `changeUserRole` runs in `@Transactional`: role read `FOR SHARE` (see `UserRoleRepository`), grant/revoke, audit row. For `ADMIN` + `REVOKE` it calls `countActiveAdminsForUpdate()` = `SELECT COUNT(*) FROM user_roles r JOIN users u ON u.id = r.user_id WHERE r.role = 'ADMIN' AND u.status = 'ACTIVE' FOR UPDATE`. The locking read sees the latest committed rows and blocks a concurrent revoke/disable of another admin until this transaction ends, so two admins demoting each other at the same time cannot leave zero admins (R9) |
| `RolePermissionRepository` | Plain `@Repository` with `DatabaseClient` (composite PK). `insertAll` builds one multi‑row `INSERT INTO role_permissions (role_id, permission, created_at) VALUES (?, ?, ?), …` with bound parameters |
| `RoleAuditWriter` | Serialises `details` with the application `ObjectMapper` (sorted permission lists) and saves a `RoleAuditEvent`. Must be called inside the caller's transaction; it never opens its own |
| `PasswordService` | `Mono.fromCallable(() -> encoder.encode(raw)).subscribeOn(Schedulers.boundedElastic())`. The dummy hash is computed once at startup from a random value |
| `UserRoleRepository` | Plain `@Repository` class with `DatabaseClient` because `user_roles` has a composite PK. Grant = `INSERT IGNORE INTO user_roles …` (1 row = granted now, 0 = already had it). **Careful:** `INSERT IGNORE` also turns an FK violation into a warning (0 rows), which would look like "already held". So `RoleAssignmentService` first reads the role with `findByNameForShare` (`SELECT … FROM roles WHERE name = ? FOR SHARE`) **in the same transaction**: a concurrent `DELETE` of that role (which needs `FOR UPDATE`) waits until the grant commits and then fails with `ROLE_IN_USE`; if the delete committed first, the read is empty → `ROLE_NOT_FOUND`. System roles are never deleted, so signup / bootstrap / the internal `VENDOR` grant need no lock |
| Access checks | None in user-service: no `@PreAuthorize`, no method security, no token validation; `SecurityConfig` permits every exchange. The gateway decides: `UserManagementController` `list`/`get` → gateway rule `users-read` (`users:read`), `updateStatus` → gateway rule `users-status` (`users:manage`), `changeRole` → gateway rule `users-roles` (`roles:manage`). `RoleController` and `PermissionController` → gateway rule `roles` (`roles:manage`, granted only to `ADMIN`, non‑delegable, [07 §4](../01-cross-cutting/07-roles-and-permissions.md)). `ArchitectureTest` fails the build if any class or method carries `@PreAuthorize` or a controller name starts with `Admin`. Effective permissions forwarded by the gateway (`X-User-Permissions`, read only when `X-User-Id` is present) are available through `CurrentUserResolver.permissions()` / `CurrentUser.permissions()` |
| `UserRepositoryCustomImpl` | Builds admin search SQL with **bound parameters only**. Sort column comes from a whitelist map (`createdAt → created_at`, `email → email`, `firstName → first_name`). `LIKE` input escapes `\`, `%` and `_` |
| `UserRepositoryCustomImpl.registerFailedLogin` | Single atomic statement. MySQL evaluates `SET` left to right, so `locked_until` is computed **before** the counter changes: `UPDATE users SET locked_until = IF(failed_login_attempts + 1 >= :max, :lockUntil, locked_until), failed_login_attempts = IF(failed_login_attempts + 1 >= :max, 0, failed_login_attempts + 1), updated_at = :now, version = version + 1 WHERE id = :id` |
| `AddressService` | Every write runs in `@Transactional` and starts with `userRepository.lockById(userId)` (`SELECT id FROM users WHERE id = :id FOR UPDATE`) to serialise one user's address writes |
| `NotificationPublisher` | `client.send(dto).timeout(2s).onErrorResume(e -> log WARN, Mono.empty()).subscribe()`. Called **after** the signup transaction commits. Never retried (non‑idempotent write) |
| `BootstrapRunner` | Subscribes to `BootstrapService.run()` at startup (seed system roles, then the admin bootstrap); errors are logged and never stop the service. The admin step runs only when `shopmcp.bootstrap.admin.email` and `.password` are supplied from outside the yml (`SHOPMCP_BOOTSTRAP_ADMIN_EMAIL` / `SHOPMCP_BOOTSTRAP_ADMIN_PASSWORD`) |

### 1.6 Security (gateway trust)

user-service validates no token and checks no internal token. The api-gateway validates the Firebase ID token, runs the logout / disable session check and the rule table, strips client-sent `X-User-*` headers and sets them itself. `GatewayUserFilter` turns those headers into the request's `CurrentUser`.

```mermaid
classDiagram
    direction LR

    class SecurityConfig {
        <<Configuration>>
        +securityWebFilterChain(ServerHttpSecurity http, ShopSecurity shopSecurity) SecurityWebFilterChain
    }
    class ShopSecurity {
        +statelessGatewayTrust(ServerHttpSecurity http) ServerHttpSecurity
    }
    class GatewayUserFilter {
        <<WebFilter>>
        +filter(ServerWebExchange exchange, WebFilterChain chain) Mono~Void~
        +currentUser(HttpHeaders headers)$ Optional~CurrentUser~
        +authentication(CurrentUser user)$ Authentication
    }
    class GatewayHeaders {
        <<constants>>
        USER_ID = "X-User-Id"
        USER_EMAIL = "X-User-Email"
        USER_NAME = "X-User-Name"
        USER_ROLES = "X-User-Roles"
        USER_PERMISSIONS = "X-User-Permissions"
    }
    class CurrentUser {
        <<record>>
        +userId String
        +email String
        +name String
        +roles Set~String~
        +permissions Set~String~
        +isAdmin() boolean
        +hasPermission(Permission permission) boolean
    }
    class CurrentUserResolver {
        +currentUser() Mono~CurrentUser~
        +optionalCurrentUser() Mono~CurrentUser~
        +currentUserId() Mono~String~
        +permissions() Mono~Set~String~~
        +hasPermission(Permission permission) Mono~Boolean~
    }
    class InternalWebClientFactory {
        +create(String baseUrl) WebClient
    }
    class ProblemDetailAuthenticationEntryPoint
    class ProblemDetailAccessDeniedHandler

    SecurityConfig --> ShopSecurity
    ShopSecurity --> GatewayUserFilter : addFilterAt AUTHENTICATION
    ShopSecurity --> ProblemDetailAuthenticationEntryPoint
    ShopSecurity --> ProblemDetailAccessDeniedHandler
    GatewayUserFilter ..> GatewayHeaders
    GatewayUserFilter ..> CurrentUser : builds
    CurrentUserResolver ..> CurrentUser : reads from security context
    InternalWebClientFactory ..> GatewayHeaders : forwards X-User-Id
```

| Class | Note |
|---|---|
| `ShopSecurity` | Stateless chain: CSRF, basic, form login and logout off; no-op security context repository and request cache; ProblemDetail entry point (`401 UNAUTHORIZED`) and denied handler; `GatewayUserFilter` at the `AUTHENTICATION` position. No `oauth2ResourceServer`, no JWT decoder |
| `SecurityConfig` | `anyExchange().permitAll()`; every access rule lives in the gateway |
| `GatewayUserFilter` | With a non-blank `X-User-Id` it builds `CurrentUser(userId, email, name, roles, permissions)`: `X-User-Email` / `X-User-Name` are URL-decoded (UTF-8), `X-User-Roles` / `X-User-Permissions` are split on `,`. The authentication is a `PreAuthenticatedAuthenticationToken` with authorities `ROLE_<role>`. Without `X-User-Id` nothing is set: the request is anonymous and `X-User-Permissions` is ignored |
| `CurrentUserResolver` | `currentUser()` → `401 UNAUTHORIZED` when there is no `CurrentUser`. `permissions()` reads only `CurrentUser.permissions()`, so it is empty for an anonymous request |
| `InternalWebClientFactory` | WebClient for calls to other services (notification-service): forwards `X-Correlation-Id` and, when the request has a gateway user, `X-User-Id`. No `X-Internal-Token`. 1 s connect timeout, 3 s default response timeout |

## 2. DTO catalog

All DTOs are Java **records**. Request DTOs never contain `id`, `userId`, `status` (except the admin status DTO), `roles`, `system`, `createdBy` or timestamps (mass‑assignment protection). Unknown JSON fields are ignored (so a `name` sent to the role PUT is silently dropped, which is how R3 "name is immutable" holds); `null` fields are omitted from responses.

Shared constants (`dto/ValidationPatterns.java`):

```java
public static final String PHONE       = "^\\+?[1-9]\\d{9,14}$";
public static final String COUNTRY     = "^[A-Z]{2}$";
public static final String PIN_CODE_IN = "^[1-9][0-9]{5}$";
public static final String ROLE_NAME   = "^[A-Z][A-Z0-9_]{2,39}$";   // R1
```

### 2.1 Request DTOs

#### `SignupRequest`
| Field | Type | Annotations | Notes |
|---|---|---|---|
| `firstName` | `String` | `@NotBlank @Size(max = 50)` | Trimmed |
| `lastName` | `String` | `@Size(max = 50)` | Optional |
| `email` | `String` | `@NotBlank @Email @Size(max = 254)` | Lowercased by the service |
| `password` | `String` | `@NotBlank` | Policy (8–64, letter + digit, ≠ email) checked by `PasswordService` → `WEAK_PASSWORD` |
| `phone` | `String` | `@Pattern(regexp = PHONE)` | Optional |

`SignupRequest` is the body of the internal `POST /internal/auth/accounts`, sent by the api-gateway's public signup.

#### `SessionRequest` (internal API only, `POST /internal/auth/sessions`)
| Field | Type | Annotations | Notes |
|---|---|---|---|
| `userId` | `String` | `@NotBlank` | Firebase `localId` / `user_id` returned by Firebase REST to the gateway (equal to the user id) |
| `signIn` | `boolean` | primitive (required) | `true` = password or OAuth2 sign‑in (records `lastLoginAt`), `false` = token refresh. Missing or `null` → `400 MALFORMED_REQUEST` |

There are no sign‑in, refresh or sign‑out request DTOs: public auth lives in the api-gateway (`/api/auth/*`, `/oauth2/*`).

#### `UpdateProfileRequest` (full replace of editable fields)
| Field | Type | Annotations | Notes |
|---|---|---|---|
| `firstName` | `String` | `@NotBlank @Size(max = 50)` | |
| `lastName` | `String` | `@Size(max = 50)` | `null` clears it |
| `phone` | `String` | `@Pattern(regexp = PHONE)` | `null` clears it |

#### `ChangePasswordRequest`
| Field | Type | Annotations | Notes |
|---|---|---|---|
| `currentPassword` | `String` | `@NotBlank @Size(max = 128)` | |
| `newPassword` | `String` | `@NotBlank` | Policy → `WEAK_PASSWORD`; must differ from current |

#### `AddressRequest` (used by create and update) — class‑level `@ValidPostalCode`
| Field | Type | Annotations | Notes |
|---|---|---|---|
| `label` | `AddressLabel` | — | Defaults to `HOME` |
| `fullName` | `String` | `@NotBlank @Size(max = 100)` | |
| `phone` | `String` | `@NotBlank @Pattern(regexp = PHONE)` | |
| `line1` | `String` | `@NotBlank @Size(max = 200)` | |
| `line2` | `String` | `@Size(max = 200)` | Optional |
| `city` | `String` | `@NotBlank @Size(max = 100)` | |
| `state` | `String` | `@NotBlank @Size(max = 100)` | |
| `postalCode` | `String` | `@NotBlank @Size(max = 10)` | `@ValidPostalCode`: `^[1-9][0-9]{5}$` when country is `IN` |
| `country` | `String` | `@Pattern(regexp = COUNTRY)` | Defaults to `IN` |
| `isDefault` | `Boolean` | `@JsonProperty("isDefault")` | `true` → make this the default. `false`/absent → no change (the first address is always default) |

#### `UserSearchRequest` (bound from query parameters with `@ModelAttribute @Valid`)
| Field | Type | Annotations | Default |
|---|---|---|---|
| `page` | `Integer` | `@Min(0)` | `0` |
| `size` | `Integer` | `@Min(1) @Max(100)` | `20` |
| `sort` | `String` | `@Pattern(regexp = "^(createdAt\|email\|firstName)(,(asc\|desc))?$")` | `createdAt,desc` |
| `search` | `String` | `@Size(max = 100)` | — |
| `role` | `String` | `@Pattern(regexp = ROLE_NAME)` | — (any system or custom role name; an unknown name just returns an empty page) |
| `status` | `UserStatus` | — | — |

#### `UpdateUserStatusRequest`
| Field | Type | Annotations | Notes |
|---|---|---|---|
| `status` | `UserStatus` | `@NotNull` | `ACTIVE` or `DISABLED` |
| `reason` | `String` | `@Size(max = 255)` | Written to the audit log line, not stored |

#### `UpdateUserRoleRequest` (admin API, `PATCH /api/users/{userId}/roles`)
| Field | Type | Annotations | Notes |
|---|---|---|---|
| `role` | `String` | `@NotBlank @Size(max = 40)` | Trimmed and upper‑cased (`Locale.ROOT`). `ADMIN` or any custom role name. `USER` / `VENDOR` → `ROLE_NOT_ASSIGNABLE`; unknown → `ROLE_NOT_FOUND` |
| `action` | `RoleAction` | `@NotNull` | `GRANT` / `REVOKE` |

#### `ChangeRoleRequest` (internal API only, `POST /internal/users/{userId}/roles`)
| Field | Type | Annotations | Notes |
|---|---|---|---|
| `role` | `String` | `@NotBlank @Size(max = 40)` | Only `VENDOR`. Anything else (including `ADMIN` and custom roles) → `ROLE_NOT_ASSIGNABLE` |
| `action` | `RoleAction` | `@NotNull` | `GRANT` / `REVOKE` |

> `role` is a `String`, not an enum, in both DTOs: custom role names are data, and a bad value must produce the documented business code instead of `MALFORMED_REQUEST`.

#### `CreateRoleRequest`
| Field | Type | Annotations | Notes |
|---|---|---|---|
| `name` | `String` | `@NotBlank @Pattern(regexp = ROLE_NAME)` | Trimmed, **not** upper‑cased (lower case → `VALIDATION_FAILED`). Reserved → `RESERVED_ROLE_NAME`; taken → `ROLE_ALREADY_EXISTS` |
| `description` | `String` | `@Size(max = 255)` | Optional, trimmed; blank → `null` |
| `permissions` | `List<String>` | `@NotNull` | 1–16 distinct catalog values (R2), checked by `RoleService` → `INVALID_PERMISSION` (empty, duplicate or unknown). Strings, not enums, for the same reason as `role` |

#### `UpdateRoleRequest` (full replace of the editable fields)
| Field | Type | Annotations | Notes |
|---|---|---|---|
| `description` | `String` | `@Size(max = 255)` | `null` / absent clears it |
| `permissions` | `List<String>` | `@NotNull` | Same rules as create. **Replaces** the whole set |

#### `RoleSearchRequest` (query parameters, `@ModelAttribute @Valid`)
| Field | Type | Annotations | Default |
|---|---|---|---|
| `page` | `Integer` | `@Min(0)` | `0` |
| `size` | `Integer` | `@Min(1) @Max(100)` | `20` |
| `sort` | `String` | `@Pattern(regexp = "^(name\|createdAt)(,(asc\|desc))?$")` | `name,asc` |
| `type` | `RoleType` | — | — (both) |
| `search` | `String` | `@Size(max = 100)` | — |

#### `RoleHolderSearchRequest` (query parameters of `GET /api/roles/{roleId}/users`)
| Field | Type | Annotations | Default |
|---|---|---|---|
| `page` | `Integer` | `@Min(0)` | `0` |
| `size` | `Integer` | `@Min(1) @Max(100)` | `20` |
| `sort` | `String` | `@Pattern(regexp = "^(createdAt\|email\|firstName)(,(asc\|desc))?$")` | `createdAt,desc` |
| `status` | `UserStatus` | — | — |

### 2.2 Response DTOs

| Record | Fields | Returned by |
|---|---|---|
| `UserResponse` | `id, email, firstName, lastName, phone, status, roles: List<String>, permissions: List<String>, lastLoginAt, createdAt, updatedAt` | internal `POST /internal/auth/accounts`, `GET/PUT /users/me` |
| `AuthUserResponse` | `id, email, firstName, lastName, roles, permissions` (effective) | Nested in `SessionResponse.user` |
| `SessionResponse` | `user: AuthUserResponse, claimsChanged: boolean` | internal `POST /internal/auth/sessions`. `claimsChanged = true` when stale claims were pushed; the gateway then refreshes the Firebase ID token |
| `SessionStatusResponse` | `tokensValidAfter: long` (epoch seconds), `disabled: boolean` | internal `GET /internal/auth/users/{userId}/session-status`, built from `FirebaseIdentityClient.sessionValidity` (`SessionValidity`: Firebase `tokensValidAfterTimestamp` / 1000, `isDisabled()`). The gateway rejects tokens with `auth_time < tokensValidAfter` or when `disabled` |
| `AddressResponse` | `id, label, fullName, phone, line1, line2, city, state, postalCode, country, isDefault (@JsonProperty("isDefault")), createdAt, updatedAt` | address endpoints |
| `ManagedUserSummaryResponse` | `id, email, firstName, lastName, phone, status, roles, permissions, lockedUntil, lastLoginAt, createdAt` | admin list, role holders list (inside `PageResponse`) |
| `ManagedUserDetailResponse` | `id, email, firstName, lastName, phone, status, roles, permissions, failedLoginAttempts, lockedUntil, lastLoginAt, addressCount, createdAt, updatedAt` | admin detail, status, roles |
| `UserSummaryResponse` | `id, email, firstName, lastName, phone, status, roles` | internal. **JSON = `UserSummaryDto`** of the contract (unchanged: no `permissions`; `roles` may now contain custom names) |
| `RoleResponse` | `id, name, type: RoleType (SYSTEM \| CUSTOM), description, permissions: List<String>, implicitPermissions (boolean), userCount (long), createdBy, createdAt, updatedAt` | all `/api/roles` reads and writes. `type` is derived from `roles.is_system`. For `ADMIN`: `permissions` = full catalog, `implicitPermissions = true`. For `USER`/`VENDOR`: `[]`, `false`. `createdBy` omitted for system roles |
| `PermissionResponse` | `permission, resource, action, description` | `GET /api/permissions` |
| `InternalAddressResponse` | `id, fullName, phone, line1, line2, city, state, postalCode, country` | internal. **JSON = `AddressDto`** of the contract |
| `PageResponse<T>` | `content, page, size, totalElements, totalPages, first, last` | the service's own `dto/response/PageResponse` |

`roles` are always sorted system roles first in enum order (`USER`, `VENDOR`, `ADMIN`), then custom roles alphabetically. `permissions` are the user's **effective** permissions (same rule as the JWT claim, computed from the DB at response time), sorted alphabetically.

### 2.3 Client DTOs (`client/dto`)

| Record | Fields |
|---|---|
| `NotificationRequestDto` | `recipientType ("USER"), recipientId, type ("WELCOME"), title, message, channels: List<String>, referenceType, referenceId` |
| `NotificationAcceptedDto` | `accepted: int` |

## 3. Exceptions

All extend `com.shopmcp.user.exception.ShopException(code, HttpStatus, detail)`. `GlobalExceptionHandler` (in the same `exception` package) turns them into RFC 9457 Problem Details with `type = https://shopmcp.dev/errors/<kebab-code>`.

```java
public class UserNotFoundException extends ShopException {
    public UserNotFoundException(String userId) {
        super("USER_NOT_FOUND", HttpStatus.NOT_FOUND, "User '%s' was not found.".formatted(userId));
    }
}
```

| Exception | Code | HTTP | Thrown by |
|---|---|---|---|
| `EmailAlreadyExistsException` | `EMAIL_ALREADY_EXISTS` | 409 | `AuthService.signup` (Firebase reports the email as taken) |
| `InvalidCredentialsException` | `INVALID_CREDENTIALS` | 401 | `IdentityToolkitClient.signInWithPassword`, used only to verify the current password in `changePassword` (mapped to `CURRENT_PASSWORD_INCORRECT`) |
| `AccountDisabledException` | `ACCOUNT_DISABLED` | 403 | `AuthService.establishSession` (user document not `ACTIVE`), `IdentityToolkitClient` (`USER_DISABLED`) |
| `AccountLockedException` | `ACCOUNT_LOCKED` | 423 | `IdentityToolkitClient` (`TOO_MANY_ATTEMPTS_TRY_LATER` while verifying the current password) |
| `WeakPasswordException` | `WEAK_PASSWORD` | 400 | `PasswordService.validatePolicy` |
| `CurrentPasswordIncorrectException` | `CURRENT_PASSWORD_INCORRECT` | 400 | `UserService.changePassword` |
| `UserNotFoundException` | `USER_NOT_FOUND` | 404 | admin + internal services, `AuthService.establishSession` (no user document) |
| `AddressNotFoundException` | `ADDRESS_NOT_FOUND` | 404 | `AddressService`, `InternalUserService.getAddress` |
| `AddressLimitReachedException` | `ADDRESS_LIMIT_REACHED` | 409 | `AddressService.create` |
| `CannotModifySelfException` | `CANNOT_MODIFY_SELF` | 409 | `UserManagementService.updateStatus`, `RoleAssignmentService.changeUserRole` (own `ADMIN` revoke, R8) |
| `RoleNotAssignableException` | `ROLE_NOT_ASSIGNABLE` | 400 | `RoleAssignmentService.changeUserRole` (`USER`/`VENDOR`, R7) / `changeVendorRole` (anything but `VENDOR`) |
| `RoleNotFoundException` | `ROLE_NOT_FOUND` | 404 | `RoleService.get/update/delete/holders` (unknown id), `RoleAssignmentService.changeUserRole` (unknown name) |
| `RoleAlreadyExistsException` | `ROLE_ALREADY_EXISTS` | 409 | `RoleService.create` (also on `DuplicateKeyException` from `uk_roles_name`) |
| `ReservedRoleNameException` | `RESERVED_ROLE_NAME` | 400 | `RoleService.create` |
| `InvalidPermissionException` | `INVALID_PERMISSION` | 400 | `RoleService.create/update` (empty, duplicate or unknown value; `errors[]` lists the bad values) |
| `SystemRoleImmutableException` | `SYSTEM_ROLE_IMMUTABLE` | 409 | `RoleService.update/delete` (R4) |
| `RoleInUseException` | `ROLE_IN_USE` | 409 | `RoleService.delete` (R5; detail includes the holder count) |
| `CustomRoleLimitReachedException` | `CUSTOM_ROLE_LIMIT_REACHED` | 409 | `RoleService.create` (R6) |
| `LastAdminException` | `LAST_ADMIN` | 409 | `RoleAssignmentService.changeUserRole` (R9), `UserManagementService.updateStatus` (disabling the last active admin) |
| `InvalidSortParameterException` | `VALIDATION_FAILED` (common) | 400 | defensive check in `UserManagementService.search` |

Common codes produced by the service's shared error and security classes, not by user-service classes: `VALIDATION_FAILED`, `MALFORMED_REQUEST`, `UNAUTHORIZED` (no `X-User-Id` on an endpoint that needs a user), `FORBIDDEN`, `INTERNAL_ERROR`. `TOKEN_EXPIRED` and `TOKEN_REVOKED` come only from the api-gateway; there is no `INVALID_INTERNAL_TOKEN`. `UserManagementService.updateStatus` also throws `AdminTargetForbiddenException` (→ `403 FORBIDDEN`) when a caller without the `ADMIN` role (`CurrentUser.isAdmin()`) tries to change the status of a user who holds `ADMIN`. This is a business rule, not an access rule, so it stays in user-service.

```mermaid
classDiagram
    direction LR
    class RuntimeException
    class ShopException {
        <<support>>
        -String code
        -HttpStatus status
        +getCode() String
        +getStatus() HttpStatus
    }
    RuntimeException <|-- ShopException
    ShopException <|-- EmailAlreadyExistsException
    ShopException <|-- InvalidCredentialsException
    ShopException <|-- AccountDisabledException
    ShopException <|-- AccountLockedException
    ShopException <|-- InvalidRefreshTokenException
    ShopException <|-- WeakPasswordException
    ShopException <|-- CurrentPasswordIncorrectException
    ShopException <|-- UserNotFoundException
    ShopException <|-- AddressNotFoundException
    ShopException <|-- AddressLimitReachedException
    ShopException <|-- CannotModifySelfException
    ShopException <|-- RoleNotAssignableException
    ShopException <|-- RoleNotFoundException
    ShopException <|-- RoleAlreadyExistsException
    ShopException <|-- ReservedRoleNameException
    ShopException <|-- InvalidPermissionException
    ShopException <|-- SystemRoleImmutableException
    ShopException <|-- RoleInUseException
    ShopException <|-- CustomRoleLimitReachedException
    ShopException <|-- LastAdminException
    ShopException <|-- InvalidSortParameterException
```

## 4. Mappers

Hand‑written `@Component` classes in `mapper/`. They are pure (no I/O) and never read the security context.

| Mapper | Method | Responsibility |
|---|---|---|
| `UserMapper` | `toUserResponse(User, UserAuthorities)` | Profile response. Never exposes `passwordHash`, `failedLoginAttempts`, `version` |
| | `toAuthUser(User, UserAuthorities)` | Compact user inside `SessionResponse` (roles + effective permissions) |
| | `toManagedSummary(User, UserAuthorities)` | Row of the admin list / role holders list |
| | `toManagedDetail(User, UserAuthorities, long addressCount)` | Admin detail |
| | `toSummary(User, UserAuthorities)` | Internal `UserSummaryDto` shape (roles only, permissions dropped) |
| `RoleMapper` | `toResponse(Role, Set<Permission>, long userCount)` | `RoleResponse`. Maps `system` → `type` (`SYSTEM` / `CUSTOM`). For `ADMIN` writes the full catalog and `implicitPermissions = true`. Sorts permissions by value |
| | `toPermissionResponse(Permission)` | One catalog row (`value`, `resource`, `action`, `description`) |
| `RoleNames` (static helper) | `sorted(Collection<String>)` | System roles in enum order, then custom names A→Z. Used by `PermissionResolver` and mappers |
| `AddressMapper` | `toResponse(Address)` | Public address response (`defaultAddress` → `isDefault`) |
| | `toInternal(Address)` | Internal `AddressDto` shape (no label, no default flag, no timestamps) |
| | `apply(Address target, AddressRequest req)` | Copies request fields onto the entity. Trims strings, uppercases `country`, defaults `country` to `IN` and `label` to `HOME`. Does **not** touch `id`, `userId` or `defaultAddress` (the service decides the default) |
