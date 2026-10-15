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
2. [Sign in (all branches)](#2-sign-in-all-branches)
3. [Refresh: rotation and reuse detection](#3-refresh-rotation-and-reuse-detection)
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
18. [JWKS fetch and key rotation](#18-jwks-fetch-and-key-rotation)
19. [Admin bootstrap at startup](#19-admin-bootstrap-at-startup)
20. [State diagrams](#20-state-diagrams)

---

## 1. Sign up

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant US as user-service
    participant PW as PasswordService
    participant DB as user_db
    participant NS as notification-service

    C->>GW: POST /api/v1/auth/signup {firstName, lastName, email, password, phone}
    GW->>US: forward (public route, no JWT needed)
    US->>US: Bean Validation, trim names, lowercase email
    alt invalid body
        US-->>C: 400 VALIDATION_FAILED
    end
    US->>PW: validatePolicy(password, email)
    alt policy not met
        PW-->>US: WeakPasswordException
        US-->>C: 400 WEAK_PASSWORD
    end
    US->>DB: SELECT EXISTS users WHERE email = ?
    alt email already registered
        US-->>C: 409 EMAIL_ALREADY_EXISTS
    else new email
        US->>PW: hash(password)
        PW->>PW: BCrypt strength 12 on boundedElastic
        PW-->>US: password_hash
        rect rgb(235, 245, 255)
            Note over US,DB: @Transactional
            US->>DB: INSERT users (status ACTIVE, failed_login_attempts 0)
            US->>DB: INSERT user_roles (USER, granted_by SYSTEM)
        end
        alt duplicate key on uk_users_email (concurrent signup)
            US-->>C: 409 EMAIL_ALREADY_EXISTS
        else committed
            US--)NS: POST /internal/v1/notifications WELCOME (fire-and-forget, 2s timeout)
            US-->>C: 201 Created, Location /api/v1/users/me, UserResponse (no tokens)
            alt notification-service OK
                NS-->>US: 202 {accepted 1}
            else down, timeout or circuit open
                US->>US: log WARN, swallow error
            end
        end
    end
```

**Notes**
- The user row and the `USER` role are written in **one transaction**; a user without a role can never exist.
- The welcome call starts only **after commit**, so notification-service can immediately read the user via `GET /internal/v1/users/{userId}` to resolve the email. That callback is not a synchronous cycle: signup has already responded.
- The notification call is not retried (non‑idempotent write without a key) and its failure never changes the `201`.
- `EMAIL_ALREADY_EXISTS` is safe to reveal here (signup must say so); sign‑in is where enumeration is prevented.

---

## 2. Sign in (all branches)

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant US as user-service
    participant PW as PasswordService
    participant DB as user_db
    participant RT as RefreshTokenService
    participant TS as TokenService

    C->>GW: POST /api/v1/auth/signin {email, password}
    GW->>GW: rate limit per IP
    GW->>US: forward with X-Forwarded-For, User-Agent
    US->>US: lowercase email, build ClientInfo
    US->>DB: SELECT users WHERE email = ?
    alt user not found
        US->>PW: dummyCheck(password)
        PW->>PW: BCrypt matches against fixed dummy hash
        US-->>C: 401 INVALID_CREDENTIALS
    else locked_until is after now
        US->>US: log WARN signin while locked
        US-->>C: 423 ACCOUNT_LOCKED (detail has unlock time)
    else status DISABLED
        US-->>C: 403 ACCOUNT_DISABLED
    else candidate user
        US->>PW: matches(password, password_hash)
        PW-->>US: true or false
        alt wrong password
            US->>DB: UPDATE users atomic counter (5th failure sets locked_until now+15m, counter 0)
            opt this attempt set the lock
                US->>US: log WARN Account locked (userId)
            end
            US-->>C: 401 INVALID_CREDENTIALS
        else correct password
            rect rgb(235, 245, 255)
                Note over US,DB: @Transactional
                US->>DB: UPDATE users SET failed_login_attempts 0, locked_until NULL, last_login_at now
                US->>DB: SELECT role FROM user_roles WHERE user_id = ?
                US->>US: PermissionResolver.resolve(roles), see flow 15
                US->>RT: issue(userId, new familyId, clientInfo)
                RT->>RT: 32 random bytes to base64url, SHA-256 hex
                RT->>DB: INSERT refresh_tokens (token_hash, family_id, expires_at now+7d)
                RT-->>US: raw refresh token
            end
            US->>TS: createAccessToken(user, authorities)
            TS->>TS: RS256 sign with kid, exp now+15m, jti, claims roles + permissions
            TS-->>US: access JWT
            US-->>C: 200 {accessToken, refreshToken, tokenType Bearer, expiresIn 900, user with roles + permissions}
        end
    end
```

**Notes**
- Check order is fixed by the contract: exists → locked → disabled → password. Unknown email and wrong password give the **same** body and similar latency (dummy BCrypt).
- The failed‑attempt update is **one SQL statement** (no read‑modify‑write), so parallel guesses cannot skip the lock. MySQL evaluates `SET` left to right, so `locked_until` is computed from the old counter.
- The 5th wrong attempt still answers `401`; attempts 6+ within 15 minutes answer `423` without checking the password.
- A lock expires lazily: once `locked_until` is in the past the user is treated as unlocked; a success clears the column.
- Each successful sign‑in starts a **new family**, so signing out on one device does not sign out another.

---

## 3. Refresh: rotation and reuse detection

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    actor A as Attacker
    participant US as user-service
    participant RT as RefreshTokenService
    participant DB as user_db
    participant TS as TokenService

    C->>US: POST /api/v1/auth/refresh {refreshToken R1}
    US->>RT: validateForRotation(R1)
    RT->>DB: SELECT refresh_tokens WHERE token_hash = sha256(R1)
    alt not found or expired
        RT-->>US: InvalidRefreshTokenException
        US-->>C: 401 INVALID_REFRESH_TOKEN
    else revoked with reason ROTATED (reuse)
        RT->>DB: UPDATE refresh_tokens SET revoked_at now, reason REUSE_DETECTED WHERE family_id = ? AND revoked_at IS NULL
        RT->>RT: log WARN refresh token reuse (userId, familyId)
        US-->>C: 401 INVALID_REFRESH_TOKEN
    else revoked for another reason
        US-->>C: 401 INVALID_REFRESH_TOKEN
    else active token
        US->>DB: SELECT users and user_roles for token.user_id
        US->>US: PermissionResolver.resolve(current roles)
        alt user DISABLED
            US->>RT: revokeFamily(familyId, USER_DISABLED)
            US-->>C: 403 ACCOUNT_DISABLED
        else user ACTIVE
            rect rgb(235, 245, 255)
                Note over RT,DB: @Transactional
                RT->>DB: UPDATE R1 SET revoked_at now, reason ROTATED, replaced_by R2.id WHERE id = R1.id AND revoked_at IS NULL
                alt 0 rows updated (parallel refresh won the race)
                    RT->>DB: revoke whole family (REUSE_DETECTED)
                    US-->>C: 401 INVALID_REFRESH_TOKEN
                else 1 row updated
                    RT->>DB: INSERT R2 (same family_id, expires_at now+7d)
                end
            end
            US->>TS: createAccessToken(user, current roles + permissions)
            US-->>C: 200 new accessToken + refreshToken R2
        end
    end

    Note over C,A: Later the attacker replays the stolen R1
    A->>US: POST /api/v1/auth/refresh {refreshToken R1}
    US->>DB: R1 found, revoked, reason ROTATED
    US->>DB: revoke family (R2 is now revoked too)
    US-->>A: 401 INVALID_REFRESH_TOKEN
    C->>US: POST /api/v1/auth/refresh {refreshToken R2}
    US-->>C: 401 INVALID_REFRESH_TOKEN (user must sign in again)
```

**Notes**
- Only the SHA‑256 hash is stored, so a DB leak does not expose usable refresh tokens.
- The conditional `UPDATE … WHERE revoked_at IS NULL` is the concurrency guard: exactly one request can rotate a token. Clients must serialise their own refresh calls (the MCP chat client uses a per‑user lock).
- Roles, permissions and status are re‑read here, which is how `VENDOR` / `ADMIN` / custom‑role grants, custom‑role permission edits and disables reach tokens within ≤ 15 minutes (see flow 15).
- `revoked_reason` stops false alarms: a token revoked by sign‑out or password change is rejected without a reuse WARN.

---

## 4. Sign out

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant US as user-service
    participant RT as RefreshTokenService
    participant DB as user_db

    C->>GW: POST /api/v1/auth/signout (Bearer JWT) {refreshToken}
    GW->>GW: validate JWT via JWKS
    GW->>US: forward
    US->>US: validate JWT again, userId = sub
    US->>RT: findByRawToken(refreshToken)
    RT->>DB: SELECT refresh_tokens WHERE token_hash = ?
    alt not found or token.user_id differs from userId
        US->>US: no-op (do not reveal anything)
    else owned token
        RT->>DB: UPDATE refresh_tokens SET revoked_at now, reason SIGNOUT WHERE family_id = ? AND revoked_at IS NULL
    end
    US-->>C: 204 No Content
    Note over C: Client discards the access token. It stays valid until exp (max 15 min).
```

**Notes**
- Always `204`; calling twice is harmless.
- Only the presented session family is revoked. "Sign out everywhere" is achieved by changing the password.
- A `jti` deny‑list for immediate access‑token revocation is future work (see the auth contract).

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

    C->>US: PUT /api/v1/users/me/password (Bearer JWT) {currentPassword, newPassword}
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

    C->>US: POST /api/v1/users/me/addresses (Bearer JWT) AddressRequest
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
    US-->>C: 201 Created, Location /api/v1/users/me/addresses/{id}, AddressResponse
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

    C->>US: DELETE /api/v1/users/me/addresses/{addressId} (Bearer JWT)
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

    AD->>GW: GET /api/v1/admin/users?search=rao&status=ACTIVE&sort=email,asc&page=0&size=20
    GW->>GW: JWT valid, /api/v1/admin/** needs ROLE_ADMIN or at least one permission
    alt plain customer or vendor (no permission)
        GW-->>AD: 403 FORBIDDEN
    else ADMIN or custom role holder
        GW->>US: forward
        US->>US: path rule + PreAuthorize hasAuthority users:read
        alt token lacks users:read (e.g. CATALOG_MANAGER)
            US-->>AD: 403 FORBIDDEN
        end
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
            US->>US: map to AdminUserSummaryResponse, build PageResponse
            US-->>AD: 200 PageResponse
        end
    end
```

**Notes**
- R2DBC has no `Page<T>`; the two queries run in parallel with `Mono.zip`.
- Roles are fetched in **one** extra query for the whole page (no N+1).
- Roles are fetched in one query; permissions come from the `PermissionResolver` cache, so a page costs at most one extra `role_permissions` query on a cold cache.
- The same flow serves the MCP tool `admin_list_users` (mcp-server calls the gateway with the user's JWT). Anyone holding `users:read` (admin or e.g. `SUPPORT_AGENT`) may call it. A plain customer is refused by the gateway, by user-service path rules and by `@PreAuthorize`.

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

    AD->>US: PATCH /api/v1/admin/users/{userId}/status {status DISABLED, reason}
    US->>US: PreAuthorize hasAuthority users:manage, validate body
    alt userId equals caller's own id
        US-->>AD: 409 CANNOT_MODIFY_SELF
    else other user
        US->>DB: SELECT users WHERE id = ? and its user_roles
        alt not found
            US-->>AD: 404 USER_NOT_FOUND
        else target holds ADMIN and caller lacks ROLE_ADMIN
            US-->>AD: 403 FORBIDDEN
        else already DISABLED
            US-->>AD: 200 AdminUserDetailResponse (no change)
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
            US-->>AD: 200 AdminUserDetailResponse (status DISABLED)
        end
    end

    Note over U,US: Afterwards
    U->>US: POST /api/v1/auth/refresh {old refresh token}
    US-->>U: 401 INVALID_REFRESH_TOKEN (token revoked)
    U->>US: POST /api/v1/auth/signin
    US-->>U: 403 ACCOUNT_DISABLED
    Note over U: Existing access token keeps working until exp (max 15 min)
```

**Notes**
- Re‑enabling (`status ACTIVE`) also clears `failed_login_attempts` and `locked_until`; it does not restore revoked tokens.
- `reason` is not stored in the DB in this phase; it goes to the structured audit log.
- Disabling a vendor's user account does not suspend their store; that is an admin action in vendor-service.
- **Disabling is the immediate kill switch for roles and permissions.** Revoking a role or editing a custom role only reaches tokens at the next refresh; a disable stops every refresh at once, so the remaining exposure is the current access token (≤ 15 min).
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

    AD->>GW: POST /api/v1/admin/roles {name ORDER_MANAGER, description, permissions}
    GW->>GW: JWT valid, ROLE_ADMIN or any permission
    GW->>RS: forward (AdminRoleController)
    RS->>RS: PreAuthorize hasRole ADMIN
    alt caller is not ADMIN (custom role holder)
        RS-->>AD: 403 FORBIDDEN
    end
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
        RS-->>AD: 201 Created, Location /api/v1/admin/roles/{id}, RoleResponse type CUSTOM, userCount 0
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

    AD->>RS: PUT /api/v1/admin/roles/{roleId} {description, permissions + vendors:read}
    RS->>RS: hasRole ADMIN, validate body and permission set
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
    Note over S: GET /api/v1/admin/vendors with the old token gets 403 from vendor-service (no vendors:read yet)
    S->>RS: POST /api/v1/auth/refresh (within 15 min)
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

    AD->>RS: DELETE /api/v1/admin/roles/{roleId}
    RS->>RS: hasRole ADMIN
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
                Note right of AD: list holders with GET /admin/roles/{id}/users, revoke, retry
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

    AD->>RA: PATCH /api/v1/admin/users/{userId}/roles {role SUPPORT_AGENT, action GRANT}
    RA->>RA: hasRole ADMIN, validate, trim and upper-case role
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
            RA-->>AD: 200 AdminUserDetailResponse roles + permissions orders:read payments:read users:read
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

    AD->>RA: PATCH /api/v1/admin/users/{userId}/roles {role ADMIN, action REVOKE}
    RA->>RA: hasRole ADMIN, validate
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
            RA-->>AD: 200 AdminUserDetailResponse (roles and permissions without ADMIN)
        end
    end
```

**Why `LAST_ADMIN` is needed even though admins can't revoke themselves:** the acting admin's token can be up to 15 minutes stale. Example: B revokes A's `ADMIN`; A still holds an old token with `ROLE_ADMIN` and revokes B. Without the check, nobody is admin any more.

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
    A->>RA: REVOKE ADMIN from B (stale JWT passes hasRole ADMIN)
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
    S->>GW: POST /api/v1/auth/refresh {refreshToken}
    GW->>US: forward (public route)
    US->>US: rotate refresh token, load roles USER SUPPORT_AGENT, resolve permissions
    US-->>S: 200 JWT roles USER SUPPORT_AGENT, permissions orders:read payments:read users:read

    S->>GW: GET /api/v1/admin/users?search=rao (JWT)
    GW->>GW: /api/v1/admin/** needs ROLE_ADMIN or at least one permission, ok
    GW->>US: forward
    US->>US: PreAuthorize hasAuthority users:read, ok
    US-->>S: 200 PageResponse of users

    S->>GW: GET /api/v1/admin/orders/{orderId} (JWT)
    GW->>OS: forward
    OS->>OS: PreAuthorize hasAuthority orders:read, ok
    OS-->>S: 200 order

    S->>GW: PATCH /api/v1/admin/users/{userId}/status {status DISABLED}
    GW->>US: forward (edge filter passes, she holds a permission)
    US->>US: PreAuthorize hasAuthority users:manage, missing
    US-->>S: 403 FORBIDDEN

    S->>GW: POST /api/v1/admin/roles {name SUPER_SUPPORT, ...}
    GW->>US: forward
    US->>US: PreAuthorize hasRole ADMIN, missing (non-delegable)
    US-->>S: 403 FORBIDDEN
```

**Notes**
- The gateway filter only rejects users with **no** permission at all; the fine‑grained decision is always the service's `@PreAuthorize`.
- Meera can never escalate: role management and role assignment require the system `ADMIN` role, which no custom role can contain.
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

    AD->>GW: POST /api/v1/admin/vendors/{vendorId}/approve
    GW->>VS: forward
    VS->>VS: vendor PENDING to APPROVED (own transaction)
    VS->>US: POST /internal/v1/users/{userId}/roles {role VENDOR, action GRANT}
    Note right of VS: headers X-Internal-Token, X-Correlation-Id, X-User-Id adminId
    US->>US: InternalTokenFilter, constant-time compare
    alt bad or missing token
        US-->>VS: 401 INVALID_INTERNAL_TOKEN
    else token ok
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
    end
    alt user-service timeout or 5xx
        VS->>VS: retry up to 2 (safe, idempotent by userId and role)
    end
    VS-->>AD: 200 vendor APPROVED

    Note over V,US: Vendor's next refresh picks up the role
    V->>US: POST /api/v1/auth/refresh
    US-->>V: 200 access token with roles USER, VENDOR
```

**Notes**
- The call is idempotent by natural key, so vendor-service may retry it (an exception to "never retry writes" that the resilience rules allow for natural‑key idempotent calls).
- The internal API refuses everything but `VENDOR` (`USER`, `ADMIN`, custom roles); elevation is only possible through the admin API with an admin JWT.
- The grant and its audit row share one transaction (R12). `VENDOR` carries no catalog permissions; vendor endpoints check `hasRole('VENDOR')`.
- The MCP chat client refreshes automatically when a vendor tool returns `FORBIDDEN` right after approval.

---

## 18. JWKS fetch and key rotation

### 18.1 Startup, signing and validation

```mermaid
sequenceDiagram
    autonumber
    participant US as user-service
    participant KS as SigningKeyStore
    participant GW as api-gateway
    participant OS as Other service
    actor C as Client

    US->>KS: startup, load PEM files (JWT_PRIVATE_KEY_PATH, JWT_PUBLIC_KEY_PATH)
    KS->>KS: build RSAKey kid shopmcp-2026-10, check public matches private
    alt files missing or mismatch
        KS-->>US: SigningKeyLoadException, application fails to start
    else ok
        KS->>KS: published JWKSet = active public key + optional previous public key
    end

    C->>US: signin
    US-->>C: JWT header kid shopmcp-2026-10

    C->>GW: GET /api/v1/orders (Bearer JWT)
    GW->>GW: kid not in JWKS cache (first call)
    GW->>US: GET /.well-known/jwks.json
    US-->>GW: 200 {keys [kid shopmcp-2026-10]} Cache-Control max-age=300
    GW->>GW: verify signature, iss, aud, exp
    GW->>OS: forward JWT unchanged
    OS->>OS: kid not cached
    OS->>US: GET /.well-known/jwks.json (direct URL, AUTH_JWKS_URI)
    US-->>OS: 200 JWKS
    OS->>OS: verify again (zero trust), cache keys
```

### 18.2 Key rotation (multi‑instance safe, three phases)

```mermaid
sequenceDiagram
    autonumber
    actor Ops as Operator
    participant US as user-service instances
    participant GW as api-gateway and services

    Note over Ops,GW: Phase 1, publish the new key without using it
    Ops->>Ops: openssl genpkey, new pair kid shopmcp-2027-01
    Ops->>US: rolling redeploy, JWT_KEY_ID old, JWT_PREVIOUS_* set to NEW public key
    US-->>GW: JWKS now lists shopmcp-2026-10 and shopmcp-2027-01
    Ops->>Ops: wait at least the JWKS cache max-age (5 min)

    Note over Ops,GW: Phase 2, sign with the new key
    Ops->>US: rolling redeploy, JWT_KEY_ID shopmcp-2027-01 with new private and public key, JWT_PREVIOUS_* set to OLD public key
    US-->>GW: new tokens carry kid shopmcp-2027-01
    GW->>GW: old tokens still verify with shopmcp-2026-10 from JWKS
    opt a service sees an unknown kid
        GW->>US: re-fetch JWKS immediately
    end
    Ops->>Ops: wait 15 min (access token TTL) plus 5 min cache

    Note over Ops,GW: Phase 3, retire the old key
    Ops->>US: rolling redeploy without JWT_PREVIOUS_*
    US-->>GW: JWKS lists only shopmcp-2027-01
```

**Notes**
- The `JWT_PREVIOUS_*` slot means "extra public key to publish". In phase 1 it holds the **next** key, in phase 2 the **old** key. A single‑instance local setup can skip phase 1.
- Refresh tokens are opaque DB values, so key rotation **does not** sign anyone out.
- Spring's reactive JWK source re‑fetches the JWKS when a token has an unknown `kid`, so services pick up new keys without a restart.
- user-service validates its own incoming JWTs with a decoder built from the same in‑memory key set, so it never calls its own JWKS endpoint.
- If a private key leaks: skip the waiting periods, deploy a new key immediately, and remove the leaked key from JWKS at once. Every token signed with it becomes invalid; users refresh normally (refresh tokens are unaffected).

---

## 19. Admin bootstrap at startup

```mermaid
sequenceDiagram
    autonumber
    participant APP as Spring Boot startup
    participant RUN as AdminBootstrapRunner
    participant BS as AdminBootstrapService
    participant PW as PasswordService
    participant DB as user_db

    APP->>APP: Flyway migrate V1 (JDBC), seeds system roles USER VENDOR ADMIN
    APP->>RUN: run(args) on main thread
    RUN->>BS: bootstrap().block(30s)
    alt ADMIN_EMAIL or ADMIN_PASSWORD empty
        BS-->>RUN: SKIPPED_NOT_CONFIGURED
    else configured
        BS->>DB: SELECT EXISTS active user with role ADMIN
        alt an active admin exists
            BS-->>RUN: SKIPPED_ADMIN_EXISTS
        else no active admin
            BS->>PW: validatePolicy(ADMIN_PASSWORD, ADMIN_EMAIL)
            alt weak password
                BS-->>RUN: SKIPPED_WEAK_PASSWORD (log ERROR)
            else ok
                BS->>DB: SELECT users WHERE email = lowercase ADMIN_EMAIL
                alt user exists
                    BS->>DB: INSERT IGNORE user_roles (ADMIN, granted_by SYSTEM) + role_audit_events ROLE_GRANTED {source BOOTSTRAP}
                    opt user is DISABLED
                        BS->>DB: UPDATE users SET status ACTIVE (log WARN)
                    end
                    BS-->>RUN: PROMOTED (password unchanged)
                else new
                    BS->>PW: hash(ADMIN_PASSWORD)
                    rect rgb(235, 245, 255)
                        Note over BS,DB: @Transactional
                        BS->>DB: INSERT users (Platform Admin, ACTIVE)
                        BS->>DB: INSERT user_roles USER and ADMIN (granted_by SYSTEM)
                        BS->>DB: INSERT role_audit_events ROLE_GRANTED ADMIN {source BOOTSTRAP}
                    end
                    alt duplicate email (another instance won)
                        BS-->>RUN: SKIPPED_ADMIN_EXISTS
                    else inserted
                        BS-->>RUN: CREATED
                    end
                end
            end
        end
    end
    RUN->>RUN: log INFO result (email masked, never the password)
    RUN-->>APP: done, readiness UP
```

**Notes**
- Blocking is acceptable here: an `ApplicationRunner` runs on the main thread before the app reports ready, never on a Netty event‑loop thread.
- A weak or missing bootstrap password does **not** stop the service; it logs and continues, so local dev without env vars still starts.
- Running several instances at once is safe: the unique email index lets exactly one insert win.
- Once one active admin exists, the env vars are ignored on every later start. Rotate them out of the environment after first boot.
- The `ADMIN` row in `roles` comes from V1, so the bootstrap insert always satisfies `fk_user_roles_role`. Audit `actor_id` is `SYSTEM`.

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
    [*] --> Unassigned : POST /admin/roles (ROLE_CREATED)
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
