# 04 — Sequence Flows (user-service)

Participants used below:

| Alias | Meaning |
|---|---|
| `C` | Client (Postman, web app, or mcp-server acting for a user) |
| `GW` | api-gateway `:8080` |
| `US` | user-service `:8081` (controller + service layers unless split out) |
| `PW` | `PasswordService` (BCrypt on `boundedElastic`) |
| `RT` | `RefreshTokenService` |
| `TS` | `TokenService` (RS256 via `NimbusJwtEncoder`) |
| `PR` | `PermissionResolver` (role → permissions, in‑memory cache) |
| `RS` | `RoleService` (role definitions) |
| `RA` | `RoleAssignmentService` (grant / revoke rules) |
| `DB` | `user_db` (MySQL via R2DBC) |
| `NS` | notification-service `:8088` |
| `VS` | vendor-service `:8082` |
| `OS` | order-service (example of another service enforcing a permission) |

Contents:
1. [Sign up](#1-sign-up)
2. [Sign in (password and OAuth2 + PKCE)](#2-sign-in-password-and-oauth2--pkce)
    - [2.1 Continue with Google](#21-continue-with-google)
3. [Refresh](#3-refresh)
4. [Sign out](#4-sign-out)
5. [Change password](#5-change-password)
6. [Add address (limit and default)](#6-add-address-limit-and-default)
7. [Delete address (default promotion)](#7-delete-address-default-promotion)
8. [Admin: list users](#8-admin-list-users)
9. [Admin: disable user](#9-admin-disable-user)
10. [Admin: create a custom role](#10-admin-create-a-custom-role)
11. [Admin: edit a role's permissions](#11-admin-edit-a-roles-permissions)
12. [Admin: delete a role (in use vs free)](#12-admin-delete-a-role-in-use-vs-free)
13. [Admin: grant a custom role to a user](#13-admin-grant-a-custom-role-to-a-user)
14. [Admin: revoke ADMIN (self and last-admin guards)](#14-admin-revoke-admin-self-and-last-admin-guards)
15. [Token issue with permission expansion](#15-token-issue-with-permission-expansion)
16. [Support agent end to end](#16-support-agent-end-to-end)
17. [Internal: grant VENDOR (from vendor-service)](#17-internal-grant-vendor-from-vendor-service)
18. [Caller identity from gateway headers](#18-caller-identity-from-gateway-headers)
19. [Admin bootstrap at startup](#19-admin-bootstrap-at-startup)
20. [State diagrams](#20-state-diagrams)

---

> **Public auth lives in the api-gateway.** Flows 1–4 start at the gateway's own `/api/auth/*` and `/oauth2/*` endpoints. The gateway calls Firebase's REST APIs (Identity Toolkit, Secure Token) with the Web API key, then calls user-service's internal auth endpoints directly (no token; `/internal/**` is protected by the network, see flow 18). user-service keeps everything that needs Firebase Admin credentials or Firestore. Endpoint details: [03 §29–32](03-api-endpoints.md#29-create-an-account). Extra participants in flows 1–4: `FB` = Firebase REST (Identity Toolkit `accounts:signInWithPassword`, Secure Token `token`), `FA` = Firebase Auth via the Admin SDK, `FS` = Firestore `users` collection.

## 1. Sign up

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant US as user-service
    participant FA as Firebase Auth (Admin SDK)
    participant FS as Firestore
    participant NS as notification-service

    C->>GW: POST /api/auth/signup {firstName, lastName, email, password, phone}
    GW->>US: POST /internal/auth/accounts same body (no token, network-protected)
    US->>US: Bean Validation, lowercase email
    alt invalid body
        US-->>GW: 400 VALIDATION_FAILED
    end
    US->>US: PasswordPolicy.check(password, email)
    alt policy not met
        US-->>GW: 400 WEAK_PASSWORD
    end
    US->>FA: createUser(uid = new UUID, email, password, displayName, emailVerified false)
    alt email already registered
        FA-->>US: EMAIL_EXISTS
        US-->>GW: 409 EMAIL_ALREADY_EXISTS
    else created
        US->>FA: setCustomUserClaims(uid, roles [USER], permissions [])
        US->>FS: create users/{uid} (status ACTIVE, roles [USER])
        alt claims or document write failed
            US->>FA: deleteUser(uid) (compensation, ERROR log if it fails)
            US-->>GW: original error (for example 503 DOWNSTREAM_UNAVAILABLE)
        else committed
            US--)NS: POST /internal/notifications WELCOME (fire-and-forget)
            US-->>GW: 201 UserResponse (no tokens)
        end
    end
    GW-->>C: gateway signup response (see api-gateway docs)
```

**Notes**
- The Firebase uid **is** the user id, so the gateway can map any Firebase `localId` / `user_id` straight to `/internal/auth/sessions`.
- The compensation keeps Firebase Auth and Firestore in step: no Firebase account without a profile document.
- The welcome call never changes the `201`.
- The new Firebase user's email is **not verified**. The gateway sends the Firebase verification link; until the user opens it, password sign-in is refused with `403 EMAIL_NOT_VERIFIED` (flow 2).

---

## 2. Sign in (password and OAuth2 + PKCE)

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant FB as Firebase REST
    participant US as user-service
    participant FS as Firestore
    participant FA as Firebase Auth (Admin SDK)

    C->>GW: POST /api/auth/signin {email, password} or /oauth2/* login step
    GW->>FB: accounts:signInWithPassword?key=WEB_API_KEY
    alt bad credentials, disabled in Firebase or throttled
        FB-->>GW: 400 INVALID_LOGIN_CREDENTIALS / USER_DISABLED / TOO_MANY_ATTEMPTS_TRY_LATER
        GW-->>C: gateway error (user-service is not called)
    else accepted
        FB-->>GW: {localId, idToken, refreshToken, expiresIn}
        GW->>US: POST /internal/auth/sessions {userId: localId, signIn: true}
        US->>FS: get users/{userId}
        alt no document
            US-->>GW: 404 USER_NOT_FOUND
        else status DISABLED
            US-->>GW: 403 ACCOUNT_DISABLED
        else active
            US->>FA: getUser(userId)
            alt email not verified
                US-->>GW: 403 EMAIL_NOT_VERIFIED (nothing recorded)
            end
            US->>US: PermissionResolver.load()
            opt claimsStale is true
                US->>FA: setCustomUserClaims(roles, permissions)
                US->>FS: claimsStale = false
            end
            US->>FS: lastLoginAt = now
            US-->>GW: 200 {user {id, email, firstName, lastName, roles, permissions}, claimsChanged}
            opt claimsChanged is true
                GW->>FB: token?key=WEB_API_KEY (grant_type refresh_token)
                FB-->>GW: new idToken with the new claims
            end
            GW-->>C: tokens + user (or the OAuth2 authorization code, exchanged later with the PKCE verifier)
        end
    end
```

**Notes**
- Password checks, lockout and throttling are Firebase's job; user-service never sees the password on sign‑in.
- `claimsChanged` is `true` only when a stale‑claims push succeeded. A failed push keeps `claimsStale` set (retried at the next session) and returns `false`.
- The `user` block holds the **effective** permissions, the same values as the `permissions` claim.
- **Verification rule:** with `signIn: true` the Firebase user's `emailVerified` must be `true`, else `403 EMAIL_NOT_VERIFIED` (title "Email not verified"). The disabled check comes first, so a disabled account always gets `ACCOUNT_DISABLED`. A refresh (`signIn: false`, flow 3) never checks verification.

---

## 2.1 Continue with Google

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant G as Google OAuth
    participant US as user-service
    participant FI as Firestore federated_identities
    participant FS as Firestore users
    participant FA as Firebase Auth (Admin SDK)
    participant FB as Firebase REST

    C->>GW: Continue with Google
    GW->>G: authorization code flow (gateway client id / secret)
    G-->>GW: code, then id_token (validated by the gateway)
    GW->>US: POST /internal/auth/federated-sessions {provider google.com, subject, email, emailVerified, firstName, lastName}
    alt provider is not google.com
        US-->>GW: 400 VALIDATION_FAILED
    else emailVerified is false
        US-->>GW: 403 EMAIL_NOT_VERIFIED
    else accepted
        US->>FI: get federated_identities/google.com:{subject}
        alt link exists
            US->>FS: get users/{userId}
        else no link
            US->>FA: getUserByEmail(email)
            alt Firebase user exists
                US->>FS: get users/{uid}
                opt its email is not verified
                    US->>FA: updateUser(emailVerified true, password = random 32-byte secret)
                    US->>FA: revokeRefreshTokens(uid)
                    US->>US: WARN log (userId only)
                end
                US->>FI: create link {userId, provider, subject, email, linkedAt}
            else unknown email
                US->>FA: createUser(uid = new UUID, email, no password, emailVerified true)
                US->>FA: setCustomUserClaims(roles [USER], permissions [])
                US->>FS: create users/{uid} (compensation: deleteUser on failure)
                US-)US: WELCOME notification (fire-and-forget)
                US->>FI: create link
            end
        end
        alt status DISABLED
            US-->>GW: 403 ACCOUNT_DISABLED
        else active
            opt claimsStale is true
                US->>FA: setCustomUserClaims(roles, permissions)
            end
            US->>FS: lastLoginAt = now
            US->>FA: createCustomToken(uid)
            US-->>GW: 200 {customToken, user, created}
            GW->>FB: accounts:signInWithCustomToken {token: customToken}
            FB-->>GW: idToken (with stored roles / permissions claims), refreshToken
            GW-->>C: tokens + user
        end
    end
```

**Notes**
- Firebase's own Google provider is not used: the Firebase uid stays our UUID and Google is only the proof of identity checked by the gateway.
- The custom token has no developer claims; the ID token's `roles` / `permissions` come from the custom claims stored on the Firebase user. The custom token is never logged.
- An unverified password account that holds the same email is taken over by the Google identity: the address is now proven, the unknown password is replaced and existing sessions are revoked.
- Later refreshes go through flow 3 like any other session.

---

## 3. Refresh

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant FB as Firebase REST
    participant US as user-service
    participant FS as Firestore
    participant FA as Firebase Auth (Admin SDK)

    C->>GW: POST /api/auth/refresh {refreshToken} or /oauth2 token refresh
    GW->>FB: token?key=WEB_API_KEY (grant_type refresh_token)
    alt expired, revoked or unknown token, or user disabled in Firebase
        FB-->>GW: 400 TOKEN_EXPIRED / INVALID_REFRESH_TOKEN / USER_DISABLED
        GW-->>C: gateway error (user-service is not called)
    else accepted
        FB-->>GW: {user_id, id_token, refresh_token, expires_in}
        GW->>US: POST /internal/auth/sessions {userId: user_id, signIn: false}
        US->>FS: get users/{userId}
        alt no document
            US-->>GW: 404 USER_NOT_FOUND
        else status DISABLED
            US-->>GW: 403 ACCOUNT_DISABLED
        else active
            opt claimsStale is true
                US->>FA: setCustomUserClaims(roles, permissions)
                US->>FS: claimsStale = false
            end
            US-->>GW: 200 {user, claimsChanged}
            opt claimsChanged is true
                GW->>FB: refresh once more for an ID token with the new claims
            end
            GW-->>C: new tokens + user
        end
    end
```

**Notes**
- `signIn: false` never writes `lastLoginAt`; a refresh only reads the user unless claims were stale.
- A user disabled in user-service but not yet in Firebase is stopped here with `403 ACCOUNT_DISABLED`.

---

## 4. Sign out

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant US as user-service
    participant FA as Firebase Auth (Admin SDK)

    C->>GW: POST /api/auth/logout (Bearer ID token)
    GW->>GW: validate the Firebase ID token and its session status, userId = sub
    GW->>US: POST /internal/auth/users/{userId}/revocations (no token, network-protected)
    US->>FA: revokeRefreshTokens(userId)
    Note over FA: tokensValidAfterTimestamp = now
    alt user not found in Firebase
        FA-->>US: USER_NOT_FOUND
        US->>US: treat as success
    end
    US-->>GW: 204 No Content
    GW->>GW: SessionGuard.forget(userId)
    GW-->>C: 204 No Content

    Note over C,FA: Next request with the same ID token
    C->>GW: GET /api/users/me (same Bearer ID token, before exp)
    GW->>US: GET /internal/auth/users/{userId}/session-status (no token, network-protected)
    US->>FA: getUser(userId)
    FA-->>US: tokensValidAfterTimestamp, disabled
    US-->>GW: 200 {tokensValidAfter, disabled}
    GW->>GW: auth_time (else iat) is before tokensValidAfter
    GW-->>C: 401 TOKEN_REVOKED
```

**Notes**
- Always `204`; calling twice is harmless.
- Revocation covers every refresh token of the user on every device, and every ID token signed in before the logout: the gateway checks `tokensValidAfter` on each request (cached 30 s per user, cleared by the logout). See [api-gateway flow 11.1](../03-api-gateway/04-sequence-flows.md#111-request-with-the-old-token-after-logout).
- Unknown user on the status endpoint → `404 USER_NOT_FOUND` → the gateway answers `401 TOKEN_REVOKED`. Firebase unreachable → `503` → the gateway accepts the signed token (fail‑open).

---

## 5. Change password

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant US as user-service
    participant PW as PasswordService
    participant DB as user_db
    participant RT as RefreshTokenService

    C->>US: PUT /api/users/me/password via gateway (X-User-Id) {currentPassword, newPassword}
    US->>DB: SELECT users WHERE id = sub
    US->>PW: matches(currentPassword, password_hash)
    alt current password wrong
        US-->>C: 400 CURRENT_PASSWORD_INCORRECT
    else correct
        US->>PW: validatePolicy(newPassword, email) and newPassword differs from current
        alt policy fails or same as current
            US-->>C: 400 WEAK_PASSWORD
        else ok
            US->>PW: hash(newPassword) on boundedElastic
            rect rgb(235, 245, 255)
                Note over US,DB: @Transactional
                US->>DB: UPDATE users SET password_hash, updated_at, version+1
                US->>RT: revokeAllForUser(userId, PASSWORD_CHANGED)
                RT->>DB: UPDATE refresh_tokens SET revoked_at now WHERE user_id = ? AND revoked_at IS NULL
            end
            US-->>C: 204 No Content
        end
    end
```

**Notes**
- Two BCrypt operations (verify + hash) both run on `boundedElastic`.
- All sessions on all devices end; the client should sign in again with the new password.
- Wrong current password does not touch the lockout counter (the caller is already authenticated); the gateway rate limit covers brute force.

---

## 6. Add address (limit and default)

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant US as user-service
    participant DB as user_db

    C->>US: POST /api/users/me/addresses via gateway (X-User-Id) AddressRequest
    US->>US: Bean Validation + ValidPostalCode (6 digits for IN)
    alt invalid
        US-->>C: 400 VALIDATION_FAILED
    end
    rect rgb(235, 245, 255)
        Note over US,DB: @Transactional
        US->>DB: SELECT id FROM users WHERE id = ? FOR UPDATE
        Note right of DB: serialises this user's address writes
        US->>DB: SELECT COUNT(*) FROM addresses WHERE user_id = ?
        alt count is 5
            US-->>C: 409 ADDRESS_LIMIT_REACHED (rollback)
        else count is 0
            US->>US: is_default = true (first address)
            US->>DB: INSERT addresses
        else count 1 to 4 and isDefault true
            US->>DB: UPDATE addresses SET is_default = false WHERE user_id = ? AND is_default
            US->>DB: INSERT addresses (is_default true)
        else count 1 to 4 and isDefault false or absent
            US->>DB: INSERT addresses (is_default false)
        end
    end
    US-->>C: 201 Created, Location /api/users/me/addresses/{id}, AddressResponse
```

**Notes**
- The row lock on `users` makes the "max 5" and "exactly one default" rules safe under concurrent requests from the same user (two tabs, chat + app).
- `uk_addresses_default_owner` (unique on a generated column) is a second guard: a bug that tries to create two defaults fails with a duplicate‑key error instead of corrupting data.
- Clear the old default **before** setting the new one inside the same transaction.

---

## 7. Delete address (default promotion)

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant US as user-service
    participant DB as user_db

    C->>US: DELETE /api/users/me/addresses/{addressId} via gateway (X-User-Id)
    rect rgb(235, 245, 255)
        Note over US,DB: @Transactional
        US->>DB: SELECT id FROM users WHERE id = ? FOR UPDATE
        US->>DB: SELECT addresses WHERE id = ? AND user_id = ?
        alt not found or not owned
            US-->>C: 404 ADDRESS_NOT_FOUND
        else found
            US->>DB: DELETE FROM addresses WHERE id = ? AND user_id = ?
            opt deleted address was the default
                US->>DB: SELECT addresses WHERE user_id = ? ORDER BY created_at DESC LIMIT 1
                opt another address exists
                    US->>DB: UPDATE addresses SET is_default = true WHERE id = ? AND user_id = ?
                end
            end
            US-->>C: 204 No Content
        end
    end
```

**Notes**
- The most **recently created** remaining address becomes default, per the business rule.
- Orders already placed keep their own address snapshot, so hard delete is safe.

---

## 8. Admin: list users

```mermaid
sequenceDiagram
    autonumber
    actor AD as Admin
    participant GW as api-gateway
    participant US as user-service
    participant DB as user_db

    AD->>GW: GET /api/users?search=rao&status=ACTIVE&sort=email,asc&page=0&size=20
    GW->>GW: Firebase ID token valid, session ok, gateway rule users-read needs users:read
    alt caller lacks users:read (plain customer, vendor, e.g. CATALOG_MANAGER)
        GW-->>AD: 403 FORBIDDEN
    else ADMIN or custom role holding users:read
        GW->>US: forward with X-User-Id, X-User-Roles, X-User-Permissions
        US->>US: validate params, whitelist sort column, escape LIKE input
        alt invalid sort, size over 100, unknown enum
            US-->>AD: 400 VALIDATION_FAILED
        else valid
            par page query
                US->>DB: SELECT users WHERE filters ORDER BY email ASC, id LIMIT 20 OFFSET 0
            and count query
                US->>DB: SELECT COUNT(*) FROM users WHERE filters
            end
            US->>DB: SELECT user_id, role FROM user_roles WHERE user_id IN (page ids)
            US->>US: PermissionResolver (cache) adds effective permissions per user
            US->>US: map to ManagedUserSummaryResponse, build PageResponse
            US-->>AD: 200 PageResponse
        end
    end
```

**Notes**
- R2DBC has no `Page<T>`; the two queries run in parallel with `Mono.zip`.
- Roles are fetched in **one** extra query for the whole page (no N+1).
- Roles are fetched in one query; permissions come from the `PermissionResolver` cache, so a page costs at most one extra `role_permissions` query on a cold cache.
- The same flow serves the MCP tool `admin_list_users` (mcp-server calls the gateway with the user's JWT). Anyone holding `users:read` (admin or e.g. `SUPPORT_AGENT`) may call it. A plain customer is refused by the gateway (gateway rule `users-read`); user-service has no second access check.

---

## 9. Admin: disable user

```mermaid
sequenceDiagram
    autonumber
    actor AD as Admin
    participant US as user-service
    participant DB as user_db
    participant RT as RefreshTokenService
    actor U as Target user

    AD->>US: PATCH /api/users/{userId}/status {status DISABLED, reason}
    Note over AD,US: gateway rule users-status (users:manage) already passed
    US->>US: validate body
    alt userId equals caller's own id
        US-->>AD: 409 CANNOT_MODIFY_SELF
    else other user
        US->>DB: SELECT users WHERE id = ? and its user_roles
        alt not found
            US-->>AD: 404 USER_NOT_FOUND
        else target holds ADMIN and caller is not ADMIN (CurrentUser.isAdmin)
            US-->>AD: 403 FORBIDDEN
        else already DISABLED
            US-->>AD: 200 ManagedUserDetailResponse (no change)
        else ACTIVE
            rect rgb(235, 245, 255)
                Note over US,DB: @Transactional
                opt target holds ADMIN
                    US->>DB: SELECT COUNT(*) active admins FOR UPDATE
                    alt count is 1 or less
                        US-->>AD: 409 LAST_ADMIN (rollback)
                    end
                end
                US->>DB: UPDATE users SET status DISABLED, version+1 (optimistic lock)
                US->>RT: revokeAllForUser(userId, USER_DISABLED)
                RT->>DB: UPDATE refresh_tokens SET revoked_at now WHERE user_id = ? AND revoked_at IS NULL
            end
            US->>US: log INFO audit (actorId, userId, ACTIVE to DISABLED, reason)
            US->>DB: load roles, permissions and address count
            US-->>AD: 200 ManagedUserDetailResponse (status DISABLED)
        end
    end

    Note over U,US: Afterwards
    U->>US: POST /api/auth/refresh {old refresh token}
    US-->>U: 401 INVALID_REFRESH_TOKEN (token revoked)
    U->>US: POST /api/auth/signin
    US-->>U: 403 ACCOUNT_DISABLED
    Note over U: In this build the Firebase user is disabled and its refresh tokens revoked, so the gateway rejects the existing access token with 401 TOKEN_REVOKED once its cached session status expires (max 30 s)
```

**Notes**
- Re‑enabling (`status ACTIVE`) also clears `failed_login_attempts` and `locked_until`; it does not restore revoked tokens.
- `reason` is not stored in the DB in this phase; it goes to the structured audit log.
- Disabling a vendor's user account does not suspend their store; that is an admin action in vendor-service.
- **Disabling is the immediate kill switch for roles and permissions.** Revoking a role or editing a custom role only reaches tokens at the next refresh; a disable stops every refresh at once, and the gateway's session check rejects the current access token within `SESSION_CHECK_CACHE_TTL` (30 s).
- A custom role with `users:manage` cannot touch users who hold `ADMIN` (403), and nobody can disable the last active admin (409 `LAST_ADMIN`, same locked count as flow 14).

---

## 10. Admin: create a custom role

```mermaid
sequenceDiagram
    autonumber
    actor AD as Admin
    participant GW as api-gateway
    participant RS as RoleService
    participant DB as user_db
    participant PR as PermissionResolver

    AD->>GW: POST /api/roles {name ORDER_MANAGER, description, permissions}
    GW->>GW: Firebase ID token valid, session ok, gateway rule roles needs roles:manage
    alt caller is not ADMIN (custom role holder)
        GW-->>AD: 403 FORBIDDEN
    end
    GW->>RS: forward (RoleController)
    RS->>RS: Bean Validation, name matches the R1 pattern
    alt invalid body
        RS-->>AD: 400 VALIDATION_FAILED
    else name reserved (USER VENDOR ADMIN SYSTEM ANONYMOUS)
        RS-->>AD: 400 RESERVED_ROLE_NAME
    else empty, duplicate or unknown permission
        RS-->>AD: 400 INVALID_PERMISSION (errors list)
    else valid
        rect rgb(235, 245, 255)
            Note over RS,DB: @Transactional
            RS->>DB: SELECT COUNT(*) FROM roles WHERE is_system = FALSE FOR UPDATE
            alt count reached CUSTOM_ROLE_LIMIT (50)
                RS-->>AD: 409 CUSTOM_ROLE_LIMIT_REACHED (rollback)
            else below limit
                RS->>DB: SELECT EXISTS roles WHERE name = ?
                alt name taken (or duplicate key on uk_roles_name)
                    RS-->>AD: 409 ROLE_ALREADY_EXISTS (rollback)
                else free
                    RS->>DB: INSERT roles (is_system FALSE, created_by adminId)
                    RS->>DB: INSERT role_permissions (multi-row)
                    RS->>DB: INSERT role_audit_events ROLE_CREATED {description, permissions}
                end
            end
        end
        RS->>PR: invalidate(ORDER_MANAGER) after commit
        RS-->>AD: 201 Created, Location /api/roles/{id}, RoleResponse type CUSTOM, userCount 0
    end
```

**Notes**
- Stateless checks (pattern, reserved name, permission set) run before the transaction, so bad input never takes a lock.
- The locking count serialises concurrent creates, so the 50‑role limit (R6) holds even if two admins create roles at the same moment.
- The audit row is in the same transaction as the role (R12). The new role works immediately: no code change, no redeploy. Endpoints check permissions, never role names.

---

## 11. Admin: edit a role's permissions

```mermaid
sequenceDiagram
    autonumber
    actor AD as Admin
    participant RS as user-service (RoleService)
    participant DB as user_db
    participant PR as PermissionResolver
    actor S as Holder (support agent)

    AD->>RS: PUT /api/roles/{roleId} {description, permissions + vendors:read}
    Note over AD,RS: gateway rule roles (roles:manage) already passed
    RS->>RS: validate body and permission set
    alt invalid permission set
        RS-->>AD: 400 INVALID_PERMISSION
    else valid
        rect rgb(235, 245, 255)
            Note over RS,DB: @Transactional
            RS->>DB: SELECT roles WHERE id = ? FOR UPDATE
            alt not found
                RS-->>AD: 404 ROLE_NOT_FOUND
            else is_system TRUE (USER VENDOR ADMIN)
                RS-->>AD: 409 SYSTEM_ROLE_IMMUTABLE
            else same description and same set
                RS->>RS: no write, no audit row
            else changed
                RS->>DB: DELETE FROM role_permissions WHERE role_id = ?
                RS->>DB: INSERT role_permissions (new set)
                RS->>DB: UPDATE roles SET description, updated_at, version+1
                RS->>DB: INSERT role_audit_events ROLE_UPDATED {before, after}
            end
        end
        RS->>PR: invalidate(SUPPORT_AGENT) after commit
        RS-->>AD: 200 RoleResponse (new permissions, userCount)
    end

    Note over S,RS: Holder keeps the old permissions until the next token issue
    Note over S: until the next refresh the old token lacks vendors:read, so the gateway does not put it in X-User-Permissions
    S->>RS: POST /api/auth/refresh (within 15 min)
    RS->>PR: resolve(USER, SUPPORT_AGENT), cache miss, reload from DB
    RS-->>S: 200 new token, permissions include vendors:read
```

**Notes**
- PUT **replaces** the set (R3): send the full list, not a delta. The name is immutable and ignored if sent.
- Holders get the change at their next sign‑in or refresh (≤ 15 min). Removing a permission is therefore **not** instant either: to cut access now, disable the user (flow 9).
- Multi‑instance caveat: `invalidate` only clears the local cache. Other instances serve the old set until `ROLE_PERMISSION_CACHE_TTL` (60 s) expires, so worst case is TTL + 15 min.

---

## 12. Admin: delete a role (in use vs free)

```mermaid
sequenceDiagram
    autonumber
    actor AD as Admin
    participant RS as RoleService
    participant DB as user_db
    participant PR as PermissionResolver

    AD->>RS: DELETE /api/roles/{roleId}
    Note over AD,RS: gateway rule roles (roles:manage) already passed
    rect rgb(235, 245, 255)
        Note over RS,DB: @Transactional
        RS->>DB: SELECT roles WHERE id = ? FOR UPDATE
        alt not found
            RS-->>AD: 404 ROLE_NOT_FOUND
        else is_system TRUE
            RS-->>AD: 409 SYSTEM_ROLE_IMMUTABLE
        else custom role
            RS->>DB: SELECT COUNT(*) FROM user_roles WHERE role = ?
            alt count above 0 (in use)
                RS-->>AD: 409 ROLE_IN_USE (detail has holder count)
                Note right of AD: list holders with GET /api/roles/{id}/users, revoke, retry
            else free
                RS->>DB: SELECT permission FROM role_permissions WHERE role_id = ?
                RS->>DB: DELETE FROM roles WHERE id = ? (role_permissions cascade)
                alt FK error 1451 from fk_user_roles_role (backstop)
                    RS-->>AD: 409 ROLE_IN_USE (rollback)
                else deleted
                    RS->>DB: INSERT role_audit_events ROLE_DELETED {description, permissions}
                    RS->>PR: invalidate(name) after commit
                    RS-->>AD: 204 No Content
                end
            end
        end
    end
```

**Notes**
- R5 is enforced twice: the count check gives a clear error, and `ON DELETE RESTRICT` on `fk_user_roles_role` makes it impossible for a holder to slip in between.
- The row lock taken with `FOR UPDATE` makes a concurrent grant of the same role wait (the grant reads the role `FOR SHARE`, flow 13). After the delete commits, that grant gets `404 ROLE_NOT_FOUND`.
- Audit rows have no FK, so the role's history survives. The name can be reused by a new role with a new id.

---

## 13. Admin: grant a custom role to a user

```mermaid
sequenceDiagram
    autonumber
    actor AD as Admin
    participant RA as RoleAssignmentService
    participant DB as user_db
    participant PR as PermissionResolver

    AD->>RA: PATCH /api/users/{userId}/roles {role SUPPORT_AGENT, action GRANT}
    Note over AD,RA: gateway rule users-roles (roles:manage) already passed
    RA->>RA: validate, trim and upper-case role
    alt role is USER or VENDOR
        RA-->>AD: 400 ROLE_NOT_ASSIGNABLE
    else assignable name
        RA->>DB: SELECT users WHERE id = ?
        alt user not found
            RA-->>AD: 404 USER_NOT_FOUND
        else found (ACTIVE or DISABLED, R11)
            rect rgb(235, 245, 255)
                Note over RA,DB: @Transactional
                RA->>DB: SELECT roles WHERE name = ? FOR SHARE
                alt role not found
                    RA-->>AD: 404 ROLE_NOT_FOUND
                else role exists
                    RA->>DB: INSERT IGNORE user_roles (userId, SUPPORT_AGENT, now, granted_by adminId)
                    alt 1 row inserted
                        RA->>DB: INSERT role_audit_events ROLE_GRANTED {source ADMIN_API}
                    else 0 rows (already held, R10)
                        RA->>RA: no-op, no audit row
                    end
                end
            end
            RA->>DB: load roles of the user
            RA->>PR: resolve(USER, SUPPORT_AGENT)
            RA-->>AD: 200 ManagedUserDetailResponse roles + permissions orders:read payments:read users:read
        end
    end
```

**Notes**
- Granting and role management are 👑 only: a custom role can never grant roles, whatever permissions it holds (no privilege escalation).
- The `FOR SHARE` read is required because `INSERT IGNORE` would silently turn an FK violation (role deleted concurrently) into "0 rows = already held".
- No refresh token is revoked. The user gets the role at their next sign‑in or refresh (flow 16).

---

## 14. Admin: revoke ADMIN (self and last-admin guards)

```mermaid
sequenceDiagram
    autonumber
    actor AD as Admin A
    participant RA as RoleAssignmentService
    participant DB as user_db

    AD->>RA: PATCH /api/users/{userId}/roles {role ADMIN, action REVOKE}
    Note over AD,RA: gateway rule users-roles (roles:manage) already passed
    RA->>RA: validate
    alt userId equals A's own id
        RA-->>AD: 409 CANNOT_MODIFY_SELF (R8)
    else other user
        RA->>DB: SELECT users WHERE id = ?
        alt not found
            RA-->>AD: 404 USER_NOT_FOUND
        else found
            rect rgb(235, 245, 255)
                Note over RA,DB: @Transactional
                RA->>DB: SELECT roles WHERE name = ADMIN FOR SHARE
                opt target holds ADMIN and is ACTIVE
                    RA->>DB: SELECT COUNT(*) FROM user_roles r JOIN users u WHERE r.role = ADMIN AND u.status = ACTIVE FOR UPDATE
                    alt count is 1 or less
                        RA-->>AD: 409 LAST_ADMIN (R9, rollback)
                    end
                end
                RA->>DB: DELETE FROM user_roles WHERE user_id = ? AND role = ADMIN
                alt 1 row deleted
                    RA->>DB: INSERT role_audit_events ROLE_REVOKED {source ADMIN_API}
                else 0 rows (did not hold ADMIN, R10)
                    RA->>RA: no-op
                end
            end
            RA-->>AD: 200 ManagedUserDetailResponse (roles and permissions without ADMIN)
        end
    end
```

**Why `LAST_ADMIN` is needed even though admins can't revoke themselves:** the acting admin's token can be up to 15 minutes stale. Example: B revokes A's `ADMIN`; A still holds an old token whose `roles` claim says `ADMIN`, so the gateway still grants `roles:manage` (gateway rule `users-roles`) and A revokes B. Without the check, nobody is admin any more.

```mermaid
sequenceDiagram
    autonumber
    actor A as Admin A (token still says ADMIN)
    actor B as Admin B
    participant RA as RoleAssignmentService
    participant DB as user_db

    B->>RA: REVOKE ADMIN from A
    RA->>DB: locked count = 2 active admins
    RA->>DB: DELETE user_roles (A, ADMIN), commit
    RA-->>B: 200
    A->>RA: REVOKE ADMIN from B (stale JWT passes gateway rule users-roles)
    RA->>DB: locked count = 1 active admin (B)
    RA-->>A: 409 LAST_ADMIN
```

**Notes**
- The count is a locking read inside the same transaction as the delete. If A and B revoke each other at the same instant, the second transaction waits on the first one's locks, then counts 1 and fails. The platform can never reach zero active admins through this API (or through disabling, flow 9).
- Revoking `ADMIN` from a **disabled** admin is allowed without the count: they are not an active admin.

---

## 15. Token issue with permission expansion

Used by sign‑in (flow 2) and refresh (flow 3).

```mermaid
sequenceDiagram
    autonumber
    participant US as AuthService
    participant DB as user_db
    participant PR as PermissionResolver
    participant CA as role cache
    participant TS as TokenService

    US->>DB: SELECT role FROM user_roles WHERE user_id = ?
    DB-->>US: roles e.g. USER, SUPPORT_AGENT
    US->>PR: resolve(roles)
    alt roles contain ADMIN
        PR->>PR: permissions = all Permission enum values (no DB, no cache)
    else custom roles present
        PR->>PR: skip USER and VENDOR (no catalog permissions)
        PR->>CA: get(SUPPORT_AGENT)
        alt cache hit (younger than TTL)
            CA-->>PR: orders:read, payments:read, users:read
        else miss or expired
            PR->>DB: SELECT r.name, rp.permission FROM roles r LEFT JOIN role_permissions rp WHERE r.name IN (misses)
            PR->>PR: drop values no longer in the enum (log WARN)
            PR->>CA: put per role (TTL 60 s)
        end
        PR->>PR: sorted union of all roles' permissions
    else only USER or VENDOR
        PR->>PR: permissions = empty list
    end
    PR-->>US: UserAuthorities {roles sorted, permissions sorted}
    US->>TS: createAccessToken(user, authorities)
    TS->>TS: claims roles USER SUPPORT_AGENT, permissions orders:read payments:read users:read
    TS-->>US: signed RS256 JWT (15 min)
```

**Notes**
- `ADMIN` has **no** `role_permissions` rows. Its permissions are expanded in code, so a permission added in a later release reaches every admin automatically; existing custom roles only get it when an admin edits them.
- The cache maps role name → permission set and is invalidated by `RoleService` after every role update/delete commit. Role **assignments** are never cached (always read from `user_roles`), so a grant or revoke is visible at the very next token issue on any instance.
- Single instance: a role edit is visible at the next token issue. Several instances: up to `ROLE_PERMISSION_CACHE_TTL` later on the other instances.
- Roles order: system roles in enum order, then custom roles A→Z. Permissions: A→Z.

---

## 16. Support agent end to end

```mermaid
sequenceDiagram
    autonumber
    actor S as Meera (support agent)
    participant GW as api-gateway
    participant US as user-service
    participant OS as order-service

    Note over S,US: Admin granted SUPPORT_AGENT after Meera's last sign-in (flow 13)
    S->>GW: POST /api/auth/refresh {refreshToken}
    GW->>US: forward (public route)
    US->>US: rotate refresh token, load roles USER SUPPORT_AGENT, resolve permissions
    US-->>S: 200 JWT roles USER SUPPORT_AGENT, permissions orders:read payments:read users:read

    S->>GW: GET /api/users?search=rao (JWT)
    GW->>GW: gateway rule users-read needs users:read, ok
    GW->>US: forward with X-User-Id, X-User-Roles, X-User-Permissions
    US-->>S: 200 PageResponse of users

    S->>GW: GET /api/orders/{orderId} (JWT)
    GW->>GW: gateway rule orders-read needs orders:read, ok
    GW->>OS: forward
    OS-->>S: 200 order

    S->>GW: PATCH /api/users/{userId}/status {status DISABLED}
    GW->>GW: gateway rule users-status needs users:manage, missing
    GW-->>S: 403 FORBIDDEN

    S->>GW: POST /api/roles {name SUPER_SUPPORT, ...}
    GW->>GW: gateway rule roles needs roles:manage, missing (ADMIN only, non-delegable)
    GW-->>S: 403 FORBIDDEN
```

**Notes**
- Every access decision is made by the gateway rule table (gateway rules `users-read`, `orders-read`, `users-status`, `roles`). Services carry no `@PreAuthorize` and validate no token; they read the caller from the gateway's `X-User-*` headers (`GatewayUserFilter`). user-service reads `X-User-Permissions` only together with `X-User-Id`.
- Meera can never escalate: role management and role assignment require `roles:manage`, which the gateway grants only to `ADMIN` and which it filters out of custom‑role claims (only the 11 delegable permissions pass).
- The same checks apply through chat: mcp-chat-client only offers `admin_*` tools whose permission is in her token, and mcp-server's `ToolGuard` re‑checks before calling the gateway with her JWT.

---

## 17. Internal: grant VENDOR (from vendor-service)

```mermaid
sequenceDiagram
    autonumber
    actor AD as Admin
    participant GW as api-gateway
    participant VS as vendor-service
    participant US as user-service
    participant DB as user_db
    actor V as Vendor user

    AD->>GW: POST /api/vendors/{vendorId}/approve
    GW->>GW: gateway rule vendors-manage needs vendors:manage
    GW->>VS: forward
    VS->>VS: vendor PENDING to APPROVED (own transaction)
    VS->>US: POST /internal/users/{userId}/roles {role VENDOR, action GRANT}
    Note right of VS: headers X-Correlation-Id, X-User-Id adminId (no token)
    US->>US: GatewayUserFilter, CurrentUser = adminId
    alt role is not VENDOR
        US-->>VS: 400 ROLE_NOT_ASSIGNABLE
    else user missing
        US-->>VS: 404 USER_NOT_FOUND
    else ok
        US->>DB: INSERT IGNORE user_roles (userId, VENDOR, now, granted_by adminId)
        opt 1 row inserted
            US->>DB: INSERT role_audit_events ROLE_GRANTED {source INTERNAL_API}
        end
        US->>DB: SELECT roles
        US-->>VS: 200 UserSummaryDto (roles USER, VENDOR)
    end
    alt user-service timeout or 5xx
        VS->>VS: retry up to 2 (safe, idempotent by userId and role)
    end
    VS-->>AD: 200 vendor APPROVED

    Note over V,US: Vendor's next refresh picks up the role
    V->>US: POST /api/auth/refresh
    US-->>V: 200 access token with roles USER, VENDOR
```

**Notes**
- No internal token: the call reaches user-service only because both run on the same machine (`127.0.0.1`) or the same private network. vendor-service forwards `X-User-Id` (the approving admin) because its own request came from a gateway user.
- The call is idempotent by natural key, so vendor-service may retry it (an exception to "never retry writes" that the resilience rules allow for natural‑key idempotent calls).
- The internal API refuses everything but `VENDOR` (`USER`, `ADMIN`, custom roles); elevation is only possible through `PATCH /api/users/{userId}/roles` (gateway rule `users-roles`).
- The grant and its audit row share one transaction (R12). `VENDOR` carries no catalog permissions; the gateway grants it `store:manage` from its yml (role `VENDOR` in `shopmcp.gateway.access.roles`).
- The MCP chat client refreshes automatically when a vendor tool returns `FORBIDDEN` right after approval.

---

## 18. Caller identity from gateway headers

user-service validates no token and publishes no keys (the old JWKS endpoint and key rotation are gone). Firebase Auth signs the ID tokens; the api-gateway is the only place that validates them.

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant F as GatewayUserFilter
    participant US as user-service controller
    participant NS as notification-service

    C->>GW: GET /api/users/me (Bearer Firebase ID token, maybe forged X-User-* headers)
    GW->>GW: validate the ID token (signature, expiry), session check (logout / disable), rule table
    alt missing, invalid or expired token
        GW-->>C: 401 UNAUTHORIZED / TOKEN_EXPIRED / TOKEN_REVOKED
    else rule not met
        GW-->>C: 403 FORBIDDEN
    end
    GW->>GW: strip every client-sent X-User-* header
    GW->>F: forward with X-User-Id (sub), X-User-Email, X-User-Name (URL-encoded), X-User-Roles, X-User-Permissions, X-Correlation-Id
    alt X-User-Id present
        F->>F: CurrentUser(userId, email, name, roles, permissions), authorities ROLE_<role>
    else no X-User-Id
        F->>F: anonymous, X-User-Permissions ignored
    end
    F->>US: continue (SecurityConfig permits every exchange)
    alt endpoint needs a user and there is none
        US-->>C: 401 UNAUTHORIZED (ProblemDetail)
    else user present
        US->>US: business rules only (own data by userId, ADMIN-target and last-admin guards)
        opt outgoing call, e.g. WELCOME notification
            US->>NS: X-Correlation-Id + X-User-Id (only for a gateway user), no token
        end
        US-->>C: 200
    end
```

**Notes**
- `/internal/**` carries no token either. It is protected by the network: user-service binds `server.address: 127.0.0.1`, so only the same machine (the gateway and the other services) can reach it. In a container / Kubernetes deployment it runs with `SERVER_ADDRESS=0.0.0.0` inside the private network and only the gateway is exposed.
- Never expose user-service's port directly: anyone who can reach it can set `X-User-*` headers.

---

## 19. Admin bootstrap at startup

```mermaid
sequenceDiagram
    autonumber
    participant APP as Spring Boot startup
    participant RUN as BootstrapRunner
    participant BS as BootstrapService
    participant FA as Firebase Auth (Admin SDK)
    participant FS as Firestore

    APP->>RUN: run(args)
    RUN->>BS: run().subscribe()
    BS->>FS: seed system roles USER, VENDOR, ADMIN if missing
    alt SHOPMCP_BOOTSTRAP_ADMIN_EMAIL or SHOPMCP_BOOTSTRAP_ADMIN_PASSWORD not set
        BS-->>RUN: done, no admin step
    else both set
        BS->>FS: is there an active ADMIN?
        alt an active admin exists
            BS->>FA: findByEmail(bootstrap email)
            opt the account holds ADMIN but its email is unverified
                BS->>FA: markEmailVerified(uid)
            end
            BS-->>RUN: done (skipped)
        else no active admin
            BS->>BS: PasswordPolicy.check(password, email)
            alt weak password
                BS-->>RUN: error, logged at ERROR, service keeps running
            else ok
                BS->>FA: findByEmail(email)
                alt Firebase user exists
                    BS->>FA: markEmailVerified(uid) if needed (password unchanged)
                else new
                    BS->>FA: createUser(new UUID, email, password, Admin, emailVerified true)
                end
                BS->>FS: transaction: add ADMIN to the user (or create users/{uid} with USER, ADMIN) + role audit ROLE_GRANTED {source BOOTSTRAP}
                BS->>FA: ClaimsSynchronizer.sync(uid)
                BS-->>RUN: done, log "Bootstrap admin ready"
            end
        end
    end
```

**Notes**
- The bootstrap email and password are **not** in `application.yml`. They are read from `shopmcp.bootstrap.admin.email` / `.password`, set only through `SHOPMCP_BOOTSTRAP_ADMIN_EMAIL` and `SHOPMCP_BOOTSTRAP_ADMIN_PASSWORD` (README §5.2). Unset → no admin is created.
- The runner subscribes and returns; errors are logged and never stop the service.
- Once one active admin exists, the values are ignored on every later start. Remove them from the environment after the first boot.
- Audit `actor_id` is `SYSTEM`. The password and email are never logged.

---

## 20. State diagrams

### 20.1 Refresh token lifecycle

```mermaid
stateDiagram-v2
    [*] --> Active : signin or rotation (INSERT)
    Active --> Rotated : refresh succeeds (replaced_by set)
    Active --> Revoked : signout, password change, user disabled
    Active --> Expired : expires_at passed
    Rotated --> FamilyRevoked : same token presented again (reuse detected)
    Revoked --> [*] : cleanup job after 7 days past expiry
    Expired --> [*] : cleanup job
    Rotated --> [*] : cleanup job
    FamilyRevoked --> [*] : cleanup job
```

| State | `revoked_at` | `revoked_reason` | Presented on refresh |
|---|---|---|---|
| Active | `NULL` | `NULL` | Rotated → `200` |
| Rotated | set | `ROTATED` | **Reuse** → whole family revoked → `401` |
| Revoked | set | `SIGNOUT` / `PASSWORD_CHANGED` / `USER_DISABLED` | `401` |
| FamilyRevoked | set | `REUSE_DETECTED` | `401` |
| Expired | `NULL` | `NULL` | `401` |

### 20.2 Custom role lifecycle

```mermaid
stateDiagram-v2
    [*] --> Unassigned : POST /api/roles (ROLE_CREATED)
    Unassigned --> Unassigned : PUT permissions (ROLE_UPDATED)
    Unassigned --> Assigned : first GRANT (ROLE_GRANTED)
    Assigned --> Assigned : PUT permissions, more GRANT or REVOKE
    Assigned --> Unassigned : last holder REVOKE (ROLE_REVOKED)
    Assigned --> Assigned : DELETE refused, 409 ROLE_IN_USE
    Unassigned --> [*] : DELETE (ROLE_DELETED), name free again
```

System roles (`USER`, `VENDOR`, `ADMIN`) have no lifecycle: they are seeded by V1 and every PUT/DELETE returns `409 SYSTEM_ROLE_IMMUTABLE`.

### 20.3 Account state

See [01-entities-and-er-diagram.md §3](01-entities-and-er-diagram.md#3-enums) for the `Active / Locked / Disabled` state diagram (`Locked` is derived from `locked_until`, not stored as a status).
