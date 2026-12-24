# 03 — API Endpoints (user-service)

Base URL through the gateway: `http://localhost:8080`. Direct (local debugging only): `http://localhost:8081`.
Legend: 🌐 public · 👤 any signed‑in user · 🔑 `perm` = requires that catalog permission (`ADMIN` holds all; custom roles may hold it) · 👑 `roles:manage`, a system permission the gateway grants only to `ADMIN` (non‑delegable, [07 §4](../01-cross-cutting/07-roles-and-permissions.md)) · 🔒 internal (no token; not routed by the gateway, reachable only from the same machine because user-service binds `127.0.0.1`, or from the private network in a container / Kubernetes deployment).

Every role and permission check happens at the gateway, in the rule table `shopmcp.gateway.access` of `api-gateway/src/main/resources/application.yml`. The rule id that guards each endpoint is shown in brackets. user-service itself validates no token, has no `@PreAuthorize` and no path rules (`SecurityConfig` permits every exchange); it reads the caller from the `X-User-*` headers the gateway sets (`GatewayUserFilter`) and only enforces business rules such as last‑admin protection.

## Summary

| # | Method | Path | Access | Description |
|---|---|---|---|---|
| 1–4 | — | `/api/auth/*`, `/oauth2/*` | — | **Moved to the api-gateway.** Signup, signin, refresh, signout, OAuth2 + PKCE and "Continue with Google" are public gateway endpoints that call endpoints 29–33 below |
| 5 | — | — | — | **Removed.** Firebase signs the ID tokens and only the api-gateway validates them; user-service publishes no keys |
| 6 | GET | `/api/users/me` | 👤 `profile:manage:own` [`own-profile`] | Get my profile |
| 7 | PUT | `/api/users/me` | 👤 `profile:manage:own` [`own-profile`] | Update my profile |
| 8 | PUT | `/api/users/me/password` | 👤 `profile:manage:own` [`own-profile`] | Change my password |
| 9 | GET | `/api/users/me/addresses` | 👤 `profile:manage:own` [`own-profile`] | List my addresses |
| 10 | POST | `/api/users/me/addresses` | 👤 `profile:manage:own` [`own-profile`] | Add an address (max 5) |
| 11 | PUT | `/api/users/me/addresses/{addressId}` | 👤 `profile:manage:own` [`own-profile`] (own) | Update an address |
| 12 | DELETE | `/api/users/me/addresses/{addressId}` | 👤 `profile:manage:own` [`own-profile`] (own) | Delete an address |
| 13 | PATCH | `/api/users/me/addresses/{addressId}/default` | 👤 `profile:manage:own` [`own-profile`] (own) | Make an address the default |
| 14 | GET | `/api/users` | 🔑 `users:read` [`users-read`] | List / search users |
| 15 | GET | `/api/users/{userId}` | 🔑 `users:read` [`users-read`] | Get one user |
| 16 | PATCH | `/api/users/{userId}/status` | 🔑 `users:manage` [`users-status`] (not self; target holding `ADMIN` needs the `ADMIN` role; not the last admin) | Enable / disable a user |
| 17 | PATCH | `/api/users/{userId}/roles` | 👑 [`users-roles`] (not own `ADMIN` revoke, not the last admin) | Grant / revoke `ADMIN` or a custom role |
| 18 | GET | `/api/permissions` | 👑 [`roles`] | Permission catalog |
| 19 | GET | `/api/roles` | 👑 [`roles`] | List / search roles (system + custom) |
| 20 | GET | `/api/roles/{roleId}` | 👑 [`roles`] | Get one role |
| 21 | POST | `/api/roles` | 👑 [`roles`] | Create a custom role (max 50) |
| 22 | PUT | `/api/roles/{roleId}` | 👑 [`roles`] (custom roles only) | Update a custom role's description and permission set |
| 23 | DELETE | `/api/roles/{roleId}` | 👑 [`roles`] (custom, unassigned only) | Delete a custom role |
| 24 | GET | `/api/roles/{roleId}/users` | 👑 [`roles`] | List users holding a role |
| 25 | GET | `/internal/users/{userId}` | 🔒 | User summary (notification-service) |
| 26 | GET | `/internal/users/{userId}/addresses/{addressId}` | 🔒 | Address snapshot (order-service) |
| 27 | POST | `/internal/users/{userId}/roles` | 🔒 | Grant / revoke `VENDOR` (vendor-service) |
| 28 | GET | `/internal/users/admins` | 🔒 | Active admins (notification-service) |
| 29 | POST | `/internal/auth/accounts` | 🔒 | Create the Firebase user + profile (api-gateway signup) |
| 30 | POST | `/internal/auth/sessions` | 🔒 | Check the account after Firebase accepted credentials (email must be verified on sign-in), sync stale claims, record login (api-gateway signin / refresh / OAuth2) |
| 31 | POST | `/internal/auth/users/{userId}/revocations` | 🔒 | Revoke every Firebase refresh token of the user (api-gateway logout) |
| 32 | POST | `/internal/auth/federated-sessions` | 🔒 | Resolve or provision the user behind a verified Google identity and return a Firebase custom token (api-gateway "Continue with Google") |
| 33 | GET | `/internal/auth/users/{userId}/session-status` | 🔒 | When the user's tokens became valid (`tokensValidAfter`) and whether the account is disabled (api-gateway revocation check on every authenticated request) |
| 34 | POST | `/internal/users/search` | 🔒 | Search users by text, role, status and sign-up date (order-service dashboard) |
| 35 | GET | `/internal/users/summary` | 🔒 | User counts, `createdInPeriod` for `from` and `to` (order-service dashboard) |

## Conventions used on every endpoint

**Common request headers**

| Header | Required | Notes |
|---|---|---|
| `Authorization: Bearer <accessToken>` | on 👤, 🔑 and 👑 endpoints | Firebase ID token, sent **to the gateway**. Only the gateway validates it (signature, expiry, logout / disable session check, rule table) |
| `Content-Type: application/json` | when a body is sent | |
| `X-Correlation-Id` | no | Generated by the gateway if absent; echoed on every response |

**Headers user-service receives from the gateway** (on authenticated requests; any client-sent `X-User-*` header is stripped by the gateway first)

| Header | Value | Used for |
|---|---|---|
| `X-User-Id` | Token `sub` | `CurrentUser.userId()`. Missing → anonymous; an endpoint that needs a user returns `401 UNAUTHORIZED` |
| `X-User-Email` | URL-encoded UTF-8; omitted if absent | `CurrentUser.email()` |
| `X-User-Name` | URL-encoded UTF-8; omitted if absent | `CurrentUser.name()` |
| `X-User-Roles` | Comma-joined roles | Authorities `ROLE_<role>`, `CurrentUser.roles()` (e.g. the "only `ADMIN` may change an admin's status" rule) |
| `X-User-Permissions` | Comma-joined effective permissions (`ADMIN` already expanded) | `CurrentUser.permissions()`. Read only together with `X-User-Id`; without it the header is ignored |

**Common error responses** (apply to every endpoint where relevant, and are not repeated in full below)

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Bean Validation failed (`errors[]` lists each field) |
| 400 | `MALFORMED_REQUEST` | Unreadable JSON, wrong type, unknown enum value, missing body |
| 401 | `UNAUTHORIZED` | Missing / invalid token (rejected by the gateway, which also answers `TOKEN_EXPIRED` / `TOKEN_REVOKED`), or no `X-User-Id` reaching user-service on an endpoint that needs a user |
| 403 | `FORBIDDEN` | Permission missing, returned by the gateway: a plain `USER` calling `/api/users` (gateway rule `users-read`), a `SUPPORT_AGENT` without `users:manage` calling endpoint 16 (gateway rule `users-status`), or anyone without `roles:manage` calling a 👑 endpoint (gateway rules `users-roles`, `roles`). user-service itself returns `403` only for the business rule "a non‑admin may not change an admin's status" |
| 429 | `RATE_LIMITED` | Gateway rate limit |
| 500 | `INTERNAL_ERROR` | Unexpected error |

**Error body** (RFC 9457, produced by `GlobalExceptionHandler`):

```json
{
  "type": "https://shopmcp.dev/errors/current-password-incorrect",
  "title": "Current password incorrect",
  "status": 400,
  "detail": "The current password is incorrect.",
  "instance": "/api/users/me/password",
  "code": "CURRENT_PASSWORD_INCORRECT",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "correlationId": "c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11",
  "timestamp": "2026-10-14T10:15:30.123Z"
}
```

Validation failure example:

```json
{
  "type": "https://shopmcp.dev/errors/validation-failed",
  "title": "Validation failed",
  "status": 400,
  "detail": "Request has 2 invalid field(s).",
  "instance": "/api/users/me/addresses",
  "code": "VALIDATION_FAILED",
  "traceId": "0af7651916cd43dd8448eb211c80319c",
  "correlationId": "5b6c7d8e-1f2a-4b3c-9d4e-5f6a7b8c9d0e",
  "timestamp": "2026-10-14T10:20:01.456Z",
  "errors": [
    { "field": "postalCode", "message": "must be a 6-digit PIN code for country IN", "rejectedValue": "56001" },
    { "field": "phone", "message": "must match \"^\\+?[1-9]\\d{9,14}$\"", "rejectedValue": "98765" }
  ]
}
```

---

# Auth

> **Public auth lives in the api-gateway.** `POST /api/auth/signup`, `/api/auth/signin`, `/api/auth/refresh`, `/api/auth/signout` and the OAuth2 authorization‑code + PKCE endpoints under `/oauth2/*` are served by the gateway itself, not routed to user-service. See [api-gateway endpoints](../03-api-gateway/03-api-endpoints.md). user-service has **no** `/api/auth/**` mapping (a call that reaches it directly returns `404`).
>
> The split: the gateway calls Firebase's public REST APIs with the Web API key (Identity Toolkit `accounts:signInWithPassword`, Secure Token `token` refresh) and issues nothing itself. Everything that needs Firebase Admin credentials or Firestore stays here and is exposed to the gateway through three internal endpoints: [29. Create an account](#29-create-an-account), [30. Establish a session](#30-establish-a-session) and [31. Revoke sessions](#31-revoke-sessions), plus [32. Establish a federated session](#32-establish-a-federated-session) for Google and [33. Session status](#33-session-status), which the gateway reads to reject access tokens after a logout or disable. The gateway never holds Admin credentials and never reads user documents.

Endpoint numbers 1–4 are kept free so the numbering of the rest of this file does not change.

---

### 5. Removed: JWKS

user-service no longer has `GET /.well-known/jwks.json`. Firebase Auth issues and signs the ID tokens, and the api-gateway is the only component that validates them. No service fetches keys or decodes tokens.

---

# My profile

### 6. Get my profile

| | |
|---|---|
| Method & path | `GET /api/users/me` |
| Via gateway | `http://localhost:8080/api/users/me` |
| Access | 👤 `profile:manage:own` (gateway rule `own-profile`; the user is `X-User-Id`, the token `sub`) |
| Idempotent | yes |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <accessToken>` |

**Path / query parameters** — none.

**Request body** — none.

**Processing flow**

1. `CurrentUserResolver.currentUser()` → `userId`.
2. `userRepository.findById(userId)` → empty → `404 USER_NOT_FOUND`.
3. `UserAuthorityLoader.load(userId)`: roles and effective permissions **from the DB** (they may be newer than the token's `roles` / `permissions` claims; a client can use this to notice that it should refresh).
4. Map to `UserResponse` and return `200`.

**Success response** — `200 OK`

```json
{
  "id": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22",
  "email": "asha@example.com",
  "firstName": "Asha",
  "lastName": "Rao",
  "phone": "+919876543210",
  "status": "ACTIVE",
  "roles": ["USER"],
  "permissions": [],
  "lastLoginAt": "2026-10-14T10:15:30.123Z",
  "createdAt": "2026-10-05T11:20:45.000Z",
  "updatedAt": "2026-10-14T10:15:30.123Z"
}
```

A support agent sees `"roles": ["USER", "SUPPORT_AGENT"], "permissions": ["orders:read", "payments:read", "users:read"]`.

**Error responses**

| Status | Code | When |
|---|---|---|
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 404 | `USER_NOT_FOUND` | Token `sub` no longer exists (should not happen; users are soft‑deleted) |

**curl example**

```bash
curl -s http://localhost:8080/api/users/me -H "Authorization: Bearer $TOKEN"
```

---

### 7. Update my profile

| | |
|---|---|
| Method & path | `PUT /api/users/me` |
| Via gateway | `http://localhost:8080/api/users/me` |
| Access | 👤 `profile:manage:own` (gateway rule `own-profile`) |
| Idempotent | yes (same body → same state) |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <accessToken>` |
| `Content-Type` | yes | `application/json` |

**Path / query parameters** — none.

**Request body** (full replace of the editable fields; `email` cannot be changed)

```json
{ "firstName": "Asha", "lastName": "Rao-Menon", "phone": "+919812345678" }
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `firstName` | string | yes | not blank, ≤ 50 |
| `lastName` | string | no | ≤ 50; `null`/absent clears it |
| `phone` | string | no | `^\+?[1-9]\d{9,14}$`; `null`/absent clears it |

**Processing flow**

1. Validate; `userId` from `X-User-Id`.
2. Load the user → `404 USER_NOT_FOUND` if missing.
3. Set `firstName`, `lastName`, `phone`; save (`@Version` check). On `OptimisticLockingFailureException` retry the read‑modify‑write up to 2 times.
4. Load roles + effective permissions; return `200 UserResponse`. The JWT `name` claim updates on the next refresh.

**Success response** — `200 OK`

```json
{
  "id": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22",
  "email": "asha@example.com",
  "firstName": "Asha",
  "lastName": "Rao-Menon",
  "phone": "+919812345678",
  "status": "ACTIVE",
  "roles": ["USER"],
  "permissions": [],
  "lastLoginAt": "2026-10-14T10:15:30.123Z",
  "createdAt": "2026-10-05T11:20:45.000Z",
  "updatedAt": "2026-10-14T10:40:12.789Z"
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Blank `firstName`, bad phone, field too long |
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 404 | `USER_NOT_FOUND` | Token `sub` no longer exists |

**curl example**

```bash
curl -s -X PUT http://localhost:8080/api/users/me \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"firstName":"Asha","lastName":"Rao-Menon","phone":"+919812345678"}'
```

---

### 8. Change my password

| | |
|---|---|
| Method & path | `PUT /api/users/me/password` |
| Via gateway | `http://localhost:8080/api/users/me/password` |
| Access | 👤 `profile:manage:own` (gateway rule `own-profile`) |
| Idempotent | no (the second call fails: the current password has changed) |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <accessToken>` |
| `Content-Type` | yes | `application/json` |

**Path / query parameters** — none.

**Request body**

```json
{ "currentPassword": "Sunrise@2026", "newPassword": "Monsoon#2027" }
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `currentPassword` | string | yes | not blank, ≤ 128 |
| `newPassword` | string | yes | Password policy (8–64, letter + digit, ≠ email) and ≠ current password → else `WEAK_PASSWORD` |

**Processing flow**

1. Validate; `userId` from `X-User-Id`; load user (`404 USER_NOT_FOUND`).
2. `PasswordService.matches(currentPassword, hash)` → `false` → `400 CURRENT_PASSWORD_INCORRECT` (does **not** count toward lockout; the gateway rate limit applies).
3. `validatePolicy(newPassword, email)`; `newPassword.equals(currentPassword)` → `400 WEAK_PASSWORD`.
4. Hash the new password (`boundedElastic`).
5. **Transaction:** update `password_hash`; `revokeAllForUser(userId, PASSWORD_CHANGED)` (every device is signed out).
6. INFO log `Password changed` (`userId`). Return `204`.
7. The client should sign in again. Firebase refresh tokens are revoked too, so the current access token is rejected by the gateway (`401 TOKEN_REVOKED`, within `SESSION_CHECK_CACHE_TTL`, 30 s) and refreshing fails.

**Success response** — `204 No Content`

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Blank fields |
| 400 | `CURRENT_PASSWORD_INCORRECT` | `currentPassword` is wrong |
| 400 | `WEAK_PASSWORD` | New password fails policy or equals the current one |
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |

**curl example**

```bash
curl -i -X PUT http://localhost:8080/api/users/me/password \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"currentPassword":"Sunrise@2026","newPassword":"Monsoon#2027"}'
```

---

# My addresses

`AddressResponse` example used below:

```json
{
  "id": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
  "label": "HOME",
  "fullName": "Asha Rao",
  "phone": "+919876543210",
  "line1": "12 MG Road",
  "line2": "Apt 4B, Prestige Towers",
  "city": "Bengaluru",
  "state": "Karnataka",
  "postalCode": "560001",
  "country": "IN",
  "isDefault": true,
  "createdAt": "2026-10-05T11:25:00.000Z",
  "updatedAt": "2026-10-05T11:25:00.000Z"
}
```

`AddressRequest` validation (endpoints 10 and 11):

| Field | Type | Required | Rules |
|---|---|---|---|
| `label` | enum | no | `HOME` \| `WORK` \| `OTHER`; default `HOME` |
| `fullName` | string | yes | not blank, ≤ 100 |
| `phone` | string | yes | `^\+?[1-9]\d{9,14}$` |
| `line1` | string | yes | not blank, ≤ 200 |
| `line2` | string | no | ≤ 200 |
| `city` | string | yes | not blank, ≤ 100 |
| `state` | string | yes | not blank, ≤ 100 |
| `postalCode` | string | yes | ≤ 10; for `IN`: `^[1-9][0-9]{5}$` |
| `country` | string | no | `^[A-Z]{2}$`; default `IN` |
| `isDefault` | boolean | no | `true` → becomes the default. `false`/absent → no change |

### 9. List my addresses

| | |
|---|---|
| Method & path | `GET /api/users/me/addresses` |
| Via gateway | `http://localhost:8080/api/users/me/addresses` |
| Access | 👤 `profile:manage:own` (gateway rule `own-profile`; only the caller's addresses) |
| Idempotent | yes |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <accessToken>` |

**Path / query parameters** — none (max 5 rows, so no pagination).

**Request body** — none.

**Processing flow**

1. `userId` from `X-User-Id`.
2. `addressRepository.findAllForUser(userId)` → `ORDER BY is_default DESC, created_at DESC`.
3. Map each to `AddressResponse`; return a JSON array (empty `[]` if none).

**Success response** — `200 OK`

```json
[
  {
    "id": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d", "label": "HOME", "fullName": "Asha Rao",
    "phone": "+919876543210", "line1": "12 MG Road", "line2": "Apt 4B, Prestige Towers",
    "city": "Bengaluru", "state": "Karnataka", "postalCode": "560001", "country": "IN",
    "isDefault": true, "createdAt": "2026-10-05T11:25:00.000Z", "updatedAt": "2026-10-05T11:25:00.000Z"
  },
  {
    "id": "1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed", "label": "WORK", "fullName": "Asha Rao",
    "phone": "+919876543210", "line1": "Embassy Tech Village, Outer Ring Road", "line2": "Block C, 5th Floor",
    "city": "Bengaluru", "state": "Karnataka", "postalCode": "560103", "country": "IN",
    "isDefault": false, "createdAt": "2026-10-08T14:00:00.000Z", "updatedAt": "2026-10-08T14:00:00.000Z"
  }
]
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |

**curl example**

```bash
curl -s http://localhost:8080/api/users/me/addresses -H "Authorization: Bearer $TOKEN"
```

---

### 10. Add an address

| | |
|---|---|
| Method & path | `POST /api/users/me/addresses` |
| Via gateway | `http://localhost:8080/api/users/me/addresses` |
| Access | 👤 `profile:manage:own` (gateway rule `own-profile`; created for the caller) |
| Idempotent | no (each call creates a new address, up to 5) |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <accessToken>` |
| `Content-Type` | yes | `application/json` |

**Path / query parameters** — none.

**Request body**

```json
{
  "label": "OTHER",
  "fullName": "Lakshmi Rao",
  "phone": "+919845098450",
  "line1": "45 Anna Salai",
  "line2": "Near Gemini Flyover",
  "city": "Chennai",
  "state": "Tamil Nadu",
  "postalCode": "600002",
  "country": "IN",
  "isDefault": false
}
```

Validation: see the `AddressRequest` table above.

**Processing flow**

1. Validate (field rules + class‑level `@ValidPostalCode`). `userId` from `X-User-Id`.
2. **Transaction:**
   1. `userRepository.lockById(userId)` (`SELECT id FROM users WHERE id = ? FOR UPDATE`) to serialise this user's address writes.
   2. `count = addressRepository.countByUserId(userId)`; `count >= 5` → `409 ADDRESS_LIMIT_REACHED`.
   3. Build the entity with `AddressMapper.apply` (trim, `country` default `IN`, `label` default `HOME`).
   4. Default rule: `count == 0` → `is_default = true` (first address). Else if `isDefault == true` → `clearDefault(userId)` first, then `is_default = true`. Else `false`.
   5. Insert.
3. Return `201` with `Location: /api/users/me/addresses/{id}`.

**Success response** — `201 Created`

```
Location: /api/users/me/addresses/5f8a2c3e-7b1d-4e9a-a6c4-2d3e4f5a6b7c
```

```json
{
  "id": "5f8a2c3e-7b1d-4e9a-a6c4-2d3e4f5a6b7c",
  "label": "OTHER",
  "fullName": "Lakshmi Rao",
  "phone": "+919845098450",
  "line1": "45 Anna Salai",
  "line2": "Near Gemini Flyover",
  "city": "Chennai",
  "state": "Tamil Nadu",
  "postalCode": "600002",
  "country": "IN",
  "isDefault": false,
  "createdAt": "2026-10-14T10:45:00.000Z",
  "updatedAt": "2026-10-14T10:45:00.000Z"
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Missing required field, bad phone, PIN code not 6 digits for `IN` |
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 409 | `ADDRESS_LIMIT_REACHED` | User already has 5 addresses |

**curl example**

```bash
curl -i -X POST http://localhost:8080/api/users/me/addresses \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"label":"OTHER","fullName":"Lakshmi Rao","phone":"+919845098450","line1":"45 Anna Salai","line2":"Near Gemini Flyover","city":"Chennai","state":"Tamil Nadu","postalCode":"600002","country":"IN"}'
```

---

### 11. Update an address

| | |
|---|---|
| Method & path | `PUT /api/users/me/addresses/{addressId}` |
| Via gateway | `http://localhost:8080/api/users/me/addresses/{addressId}` |
| Access | 👤 `profile:manage:own` (gateway rule `own-profile`, own) — another user's address → `404` |
| Idempotent | yes |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <accessToken>` |
| `Content-Type` | yes | `application/json` |

**Path / query parameters**

| Name | Type | Required | Validation |
|---|---|---|---|
| `addressId` | UUID string | yes | Unknown / malformed / not owned → `404 ADDRESS_NOT_FOUND` |

**Request body** (full replace; same shape as create)

```json
{
  "label": "WORK",
  "fullName": "Asha Rao",
  "phone": "+919876543210",
  "line1": "Embassy Tech Village, Outer Ring Road",
  "line2": "Block D, 2nd Floor",
  "city": "Bengaluru",
  "state": "Karnataka",
  "postalCode": "560103",
  "country": "IN",
  "isDefault": true
}
```

Validation: see the `AddressRequest` table above.

**Processing flow**

1. Validate; `userId` from `X-User-Id`.
2. **Transaction:** `lockById(userId)` → `findByIdAndUserId(addressId, userId)` → empty → `404 ADDRESS_NOT_FOUND`.
3. `AddressMapper.apply(entity, request)`.
4. If `isDefault == true` and the address is not default yet → `clearDefault(userId)`, then mark this one default. `isDefault == false` on the current default is **ignored** (pick another default with endpoint 13).
5. Save; return `200 AddressResponse`.

**Success response** — `200 OK`

```json
{
  "id": "1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed",
  "label": "WORK",
  "fullName": "Asha Rao",
  "phone": "+919876543210",
  "line1": "Embassy Tech Village, Outer Ring Road",
  "line2": "Block D, 2nd Floor",
  "city": "Bengaluru",
  "state": "Karnataka",
  "postalCode": "560103",
  "country": "IN",
  "isDefault": true,
  "createdAt": "2026-10-08T14:00:00.000Z",
  "updatedAt": "2026-10-14T10:50:00.000Z"
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Field rules |
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 404 | `ADDRESS_NOT_FOUND` | Unknown id or another user's address |

**curl example**

```bash
curl -s -X PUT http://localhost:8080/api/users/me/addresses/1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"label":"WORK","fullName":"Asha Rao","phone":"+919876543210","line1":"Embassy Tech Village, Outer Ring Road","line2":"Block D, 2nd Floor","city":"Bengaluru","state":"Karnataka","postalCode":"560103","country":"IN","isDefault":true}'
```

---

### 12. Delete an address

| | |
|---|---|
| Method & path | `DELETE /api/users/me/addresses/{addressId}` |
| Via gateway | `http://localhost:8080/api/users/me/addresses/{addressId}` |
| Access | 👤 `profile:manage:own` (gateway rule `own-profile`, own) |
| Idempotent | effectively yes (second call → `404`, no further change) |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <accessToken>` |

**Path / query parameters**

| Name | Type | Required | Validation |
|---|---|---|---|
| `addressId` | UUID string | yes | Unknown / not owned → `404 ADDRESS_NOT_FOUND` |

**Request body** — none.

**Processing flow**

1. `userId` from `X-User-Id`.
2. **Transaction:** `lockById(userId)` → `findByIdAndUserId` → empty → `404 ADDRESS_NOT_FOUND`.
3. Hard delete (`deleteByIdAndUserId`).
4. If the deleted address was the default → `findMostRecentByUserId(userId)` (`ORDER BY created_at DESC LIMIT 1`) → if present, `setDefault`.
5. Return `204`. Past orders are unaffected (they hold a snapshot).

**Success response** — `204 No Content`

**Error responses**

| Status | Code | When |
|---|---|---|
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 404 | `ADDRESS_NOT_FOUND` | Unknown id or another user's address |

**curl example**

```bash
curl -i -X DELETE http://localhost:8080/api/users/me/addresses/9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d \
  -H "Authorization: Bearer $TOKEN"
```

---

### 13. Make an address the default

| | |
|---|---|
| Method & path | `PATCH /api/users/me/addresses/{addressId}/default` |
| Via gateway | `http://localhost:8080/api/users/me/addresses/{addressId}/default` |
| Access | 👤 `profile:manage:own` (gateway rule `own-profile`, own) |
| Idempotent | yes (already default → no change, `200`) |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <accessToken>` |

**Path / query parameters**

| Name | Type | Required | Validation |
|---|---|---|---|
| `addressId` | UUID string | yes | Unknown / not owned → `404 ADDRESS_NOT_FOUND` |

**Request body** — none.

**Processing flow**

1. `userId` from `X-User-Id`.
2. **Transaction:** `lockById(userId)` → `findByIdAndUserId` → `404` if missing.
3. Already default → return it unchanged.
4. Else `clearDefault(userId)` **then** `setDefault(addressId, userId)` (this order keeps `uk_addresses_default_owner` happy).
5. Return `200 AddressResponse`.

**Success response** — `200 OK`

```json
{
  "id": "1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed",
  "label": "WORK",
  "fullName": "Asha Rao",
  "phone": "+919876543210",
  "line1": "Embassy Tech Village, Outer Ring Road",
  "line2": "Block C, 5th Floor",
  "city": "Bengaluru",
  "state": "Karnataka",
  "postalCode": "560103",
  "country": "IN",
  "isDefault": true,
  "createdAt": "2026-10-08T14:00:00.000Z",
  "updatedAt": "2026-10-14T10:55:00.000Z"
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 404 | `ADDRESS_NOT_FOUND` | Unknown id or another user's address |

**curl example**

```bash
curl -s -X PATCH http://localhost:8080/api/users/me/addresses/1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed/default \
  -H "Authorization: Bearer $TOKEN"
```

---

# User management

Access is checked once, at the gateway ([02 §5](../01-cross-cutting/02-authentication-authorization.md), [07 §7.2](../01-cross-cutting/07-roles-and-permissions.md)). `UserManagementController` (`/api/users`) has no `@PreAuthorize`; the gateway forwards `X-User-Id`, `X-User-Roles` and `X-User-Permissions` (the caller's effective permissions) with every authenticated call, and user-service reads them through `GatewayUserFilter` without validating any token.

| Endpoints | Gateway rule | Required permission |
|---|---|---|
| 14, 15 (`GET /api/users`, `GET /api/users/*`) | `users-read` | `users:read` |
| 16 (`PATCH /api/users/*/status`) | `users-status` | `users:manage` |
| 17 (`PATCH /api/users/*/roles`) | `users-roles` | `roles:manage` (system, `ADMIN` only) |

`GET /api/users/me` is matched first by gateway rule `own-profile`, and inside user-service the literal mapping `/api/users/me` (`UserController`) always wins over `/api/users/{userId}`.

The gateway grants `ADMIN` every permission from its yml, so `ADMIN` passes every rule. A custom role (e.g. `SUPPORT_AGENT` = `users:read`, `orders:read`, `payments:read`) passes only the checks for the permissions it holds. Every write logs an INFO audit line (`actorId`, `targetUserId`, action, old → new value, `reason`). Role grants and revokes also write a `role_audit_events` row (R12).

### 14. List / search users

| | |
|---|---|
| Method & path | `GET /api/users` |
| Via gateway | `http://localhost:8080/api/users` |
| Access | 🔑 `users:read` (gateway rule `users-read`) |
| Idempotent | yes |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <accessToken>` with `users:read` (admin or custom role) |

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `page` | int | no | `0` | ≥ 0 |
| `size` | int | no | `20` | 1–100 |
| `sort` | string | no | `createdAt,desc` | `field[,asc\|desc]`, field ∈ `createdAt`, `email`, `firstName` |
| `search` | string | no | — | ≤ 100; case‑insensitive *contains* on email, first name, last name or full name |
| `role` | string | no | — | `^[A-Z][A-Z0-9_]{2,39}$`. Any system role (`USER` \| `VENDOR` \| `ADMIN`) **or custom role name** (`SUPPORT_AGENT`): users who **have** that role. A well‑formed but unknown name returns an empty page |
| `status` | enum | no | — | `ACTIVE` \| `DISABLED` |

**Request body** — none.

**Processing flow**

1. Gateway rule `users-read` (`users:read`); missing → `403 FORBIDDEN` from the gateway.
2. Bind query params to `UserSearchRequest` (`@Valid`). Bad sort field / enum / role pattern → `400 VALIDATION_FAILED`.
3. Build `UserSearchCriteria` (whitelisted sort column; `LIKE` pattern with `%`, `_`, `\` escaped).
4. In parallel (`Mono.zip`): `search(criteria, pageable).collectList()` and `count(criteria)`. SQL shape:

   ```sql
   SELECT u.* FROM users u
   WHERE (:status IS NULL OR u.status = :status)
     AND (:role IS NULL OR EXISTS (SELECT 1 FROM user_roles r WHERE r.user_id = u.id AND r.role = :role))
     AND (:pattern IS NULL OR u.email LIKE :pattern OR u.first_name LIKE :pattern
          OR u.last_name LIKE :pattern OR CONCAT_WS(' ', u.first_name, u.last_name) LIKE :pattern)
   ORDER BY u.created_at DESC, u.id ASC          -- id = stable tie-breaker
   LIMIT :size OFFSET :offset
   ```
5. `UserAuthorityLoader.loadAll(ids)`: roles for the whole page in **one** query (`findByUserIds`), permissions from the `PermissionResolver` cache (no per‑row query).
6. Map to `ManagedUserSummaryResponse`; wrap in `PageResponse`.

**Success response** — `200 OK`

```json
{
  "content": [
    {
      "id": "8c0d4b2e-6f1a-4c3d-9e8b-7a6f5d4c3b21",
      "email": "meera@shopmcp.dev",
      "firstName": "Meera",
      "lastName": "Iyer",
      "phone": "+919811223344",
      "status": "ACTIVE",
      "roles": ["USER", "SUPPORT_AGENT"],
      "permissions": ["orders:read", "payments:read", "users:read"],
      "lastLoginAt": "2026-10-14T09:40:00.000Z",
      "createdAt": "2026-10-09T10:00:00.000Z"
    },
    {
      "id": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
      "email": "ravi.kumar@acmeaudio.in",
      "firstName": "Ravi",
      "lastName": "Kumar",
      "phone": "+919900112233",
      "status": "ACTIVE",
      "roles": ["USER", "VENDOR"],
      "permissions": [],
      "lastLoginAt": "2026-10-13T16:45:00.000Z",
      "createdAt": "2026-10-06T09:00:00.000Z"
    },
    {
      "id": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22",
      "email": "asha@example.com",
      "firstName": "Asha",
      "lastName": "Rao",
      "phone": "+919876543210",
      "status": "ACTIVE",
      "roles": ["USER"],
      "permissions": [],
      "lastLoginAt": "2026-10-14T10:15:30.123Z",
      "createdAt": "2026-10-05T11:20:45.000Z"
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 3,
  "totalPages": 1,
  "first": true,
  "last": true
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | `size > 100`, `page < 0`, sort field not allowed, unknown `status`, `role` not matching the name pattern |
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 403 | `FORBIDDEN` | Caller has neither `ADMIN` nor `users:read` |

**curl example**

```bash
curl -s -G http://localhost:8080/api/users \
  -H "Authorization: Bearer $SUPPORT_TOKEN" \
  --data-urlencode 'search=rao' --data-urlencode 'status=ACTIVE' --data-urlencode 'role=USER' \
  --data-urlencode 'sort=email,asc' --data-urlencode 'page=0' --data-urlencode 'size=20'
```

---

### 15. Get one user

| | |
|---|---|
| Method & path | `GET /api/users/{userId}` |
| Via gateway | `http://localhost:8080/api/users/{userId}` |
| Access | 🔑 `users:read` (gateway rule `users-read`) |
| Idempotent | yes |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <accessToken>` with `users:read` |

**Path / query parameters**

| Name | Type | Required | Validation |
|---|---|---|---|
| `userId` | UUID string | yes | Unknown / malformed → `404 USER_NOT_FOUND` |

**Request body** — none.

**Processing flow**

1. Gateway rule `users-read` (`users:read`).
2. `Mono.zip(userRepository.findById(userId) → 404 if empty, userAuthorityLoader.load(userId), addressRepository.countByUserId(userId))`.
3. Map to `ManagedUserDetailResponse`; return `200`.

**Success response** — `200 OK`

```json
{
  "id": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22",
  "email": "asha@example.com",
  "firstName": "Asha",
  "lastName": "Rao",
  "phone": "+919876543210",
  "status": "ACTIVE",
  "roles": ["USER"],
  "permissions": [],
  "failedLoginAttempts": 2,
  "lockedUntil": "2026-10-14T09:12:00.000Z",
  "lastLoginAt": "2026-10-14T10:15:30.123Z",
  "addressCount": 2,
  "createdAt": "2026-10-05T11:20:45.000Z",
  "updatedAt": "2026-10-14T10:15:30.123Z"
}
```

> `lockedUntil` in the past means the lock has already expired. It is omitted when `NULL`.

**Error responses**

| Status | Code | When |
|---|---|---|
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 403 | `FORBIDDEN` | Caller has neither `ADMIN` nor `users:read` |
| 404 | `USER_NOT_FOUND` | Unknown user id |

**curl example**

```bash
curl -s http://localhost:8080/api/users/3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22 \
  -H "Authorization: Bearer $SUPPORT_TOKEN"
```

---

### 16. Enable / disable a user

| | |
|---|---|
| Method & path | `PATCH /api/users/{userId}/status` |
| Via gateway | `http://localhost:8080/api/users/{userId}/status` |
| Access | 🔑 `users:manage` (gateway rule `users-status`) — cannot disable self; changing the status of a user who holds `ADMIN` needs the `ADMIN` role (checked in user-service with `CurrentUser.isAdmin()`); the last active admin cannot be disabled |
| Idempotent | yes (same status → no change, `200`) |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <accessToken>` with `users:manage` |
| `Content-Type` | yes | `application/json` |

**Path / query parameters**

| Name | Type | Required | Validation |
|---|---|---|---|
| `userId` | UUID string | yes | Unknown → `404 USER_NOT_FOUND` |

**Request body**

```json
{ "status": "DISABLED", "reason": "Multiple chargeback complaints from vendors" }
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `status` | enum | yes | `ACTIVE` \| `DISABLED` |
| `reason` | string | no | ≤ 255; written to the audit log |

**Processing flow**

1. Gateway rule `users-status` (`users:manage`). Validate; `actor = currentUser()`.
2. `userId == actor.userId` and `status == DISABLED` → `409 CANNOT_MODIFY_SELF`.
3. Load the target and its roles → `404 USER_NOT_FOUND`.
4. Target holds `ADMIN` and the actor does **not** hold the `ADMIN` role (`CurrentUser.isAdmin()`) → `403 FORBIDDEN`. A custom role with `users:manage` can manage customers, vendors and other custom‑role holders, never admins (otherwise it could lock every admin out).
5. Same status as now → return current detail (no write).
6. `DISABLED` → **transaction:**
   1. If the target holds `ADMIN` and is `ACTIVE`: `countActiveAdminsForUpdate()` (locked count, see endpoint 17). Result ≤ 1 → `409 LAST_ADMIN`.
   2. Set status, save (`@Version`), `refreshTokenService.revokeAllForUser(userId, USER_DISABLED)`. The user cannot refresh or sign in any more. In this build the Firebase user is also disabled and its refresh tokens revoked, so the gateway rejects every existing access token with `401 TOKEN_REVOKED` within `SESSION_CHECK_CACHE_TTL` (30 s, the gateway's cache of [endpoint 33](#33-session-status)). **This is the immediate kill switch** for any role or permission: role edits only reach tokens at the next refresh, a disable cuts access at once.
7. `ACTIVE` → set status, reset `failed_login_attempts = 0`, `locked_until = NULL`, save.
8. INFO audit log; return `200 ManagedUserDetailResponse`.

**Success response** — `200 OK`

```json
{
  "id": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22",
  "email": "asha@example.com",
  "firstName": "Asha",
  "lastName": "Rao",
  "phone": "+919876543210",
  "status": "DISABLED",
  "roles": ["USER"],
  "permissions": [],
  "failedLoginAttempts": 0,
  "lastLoginAt": "2026-10-14T10:15:30.123Z",
  "addressCount": 2,
  "createdAt": "2026-10-05T11:20:45.000Z",
  "updatedAt": "2026-10-14T11:02:44.010Z"
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Missing `status`, `reason` too long |
| 400 | `MALFORMED_REQUEST` | Unknown status value |
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 403 | `FORBIDDEN` | Caller has neither `ADMIN` nor `users:manage`, or the target holds `ADMIN` and the caller is not `ADMIN` |
| 404 | `USER_NOT_FOUND` | Unknown user id |
| 409 | `CANNOT_MODIFY_SELF` | Caller tries to disable their own account |
| 409 | `LAST_ADMIN` | Target is the last active `ADMIN` |

**curl example**

```bash
curl -s -X PATCH http://localhost:8080/api/users/3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22/status \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H 'Content-Type: application/json' \
  -d '{"status":"DISABLED","reason":"Multiple chargeback complaints from vendors"}'
```

---

### 17. Grant / revoke a role (ADMIN or custom)

| | |
|---|---|
| Method & path | `PATCH /api/users/{userId}/roles` |
| Via gateway | `http://localhost:8080/api/users/{userId}/roles` |
| Access | 👑 `roles:manage` (gateway rule `users-roles`, `ADMIN` only, non‑delegable) — `ADMIN` or any custom role; cannot revoke own `ADMIN`; the last active admin keeps `ADMIN` |
| Idempotent | yes (granting a held role / revoking a missing one → no change, `200`, R10) |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <admin accessToken>` |
| `Content-Type` | yes | `application/json` |

**Path / query parameters**

| Name | Type | Required | Validation |
|---|---|---|---|
| `userId` | UUID string | yes | Unknown → `404 USER_NOT_FOUND` |

**Request body**

```json
{ "role": "SUPPORT_AGENT", "action": "GRANT" }
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `role` | string | yes | Not blank, ≤ 40. Trimmed and upper‑cased. `ADMIN` or the name of an existing custom role. `USER` / `VENDOR` → `400 ROLE_NOT_ASSIGNABLE` (R7); any other unknown name → `404 ROLE_NOT_FOUND` |
| `action` | enum | yes | `GRANT` \| `REVOKE` |

**Processing flow**

1. Gateway rule `users-roles` (`roles:manage`). Validate; `admin = currentUser()`; normalise `role`.
2. `role` is `USER` or `VENDOR` → `400 ROLE_NOT_ASSIGNABLE` (`VENDOR` is managed by vendor‑service approval; `USER` is permanent).
3. `role == ADMIN`, `action == REVOKE` and `userId == admin.userId` → `409 CANNOT_MODIFY_SELF` (R8).
4. Load target → `404 USER_NOT_FOUND`. A `DISABLED` target is allowed (R11): the role applies if the user is re‑enabled.
5. **Transaction** (`RoleAssignmentService.changeUserRole`):
   1. `roleRepository.findByNameForShare(role)` (`SELECT … FROM roles WHERE name = ? FOR SHARE`) → empty → `404 ROLE_NOT_FOUND`. The shared lock stops the role from being deleted until this transaction ends.
   2. `GRANT` → `INSERT IGNORE INTO user_roles (user_id, role, granted_at, granted_by = admin.userId)`. 0 rows → already held → no‑op.
   3. `REVOKE` of `ADMIN` from a user who holds it and is `ACTIVE` → **locked count**:
      ```sql
      SELECT COUNT(*) FROM user_roles r JOIN users u ON u.id = r.user_id
      WHERE r.role = 'ADMIN' AND u.status = 'ACTIVE'
      FOR UPDATE
      ```
      Result ≤ 1 → `409 LAST_ADMIN` (R9). The locking read blocks a concurrent revoke or disable of another admin until this transaction ends, so two admins with stale tokens cannot demote each other to zero.
   4. `REVOKE` → `DELETE FROM user_roles WHERE user_id = ? AND role = ?`. 0 rows → not held → no‑op.
   5. Something changed → insert `role_audit_events` (`ROLE_GRANTED` / `ROLE_REVOKED`, `actor_id = admin.userId`, `role_name`, `target_user_id`, `details = {"source":"ADMIN_API"}`) (R12). No‑ops write nothing.
6. INFO log `Role changed` (`adminId`, `userId`, `role`, `action`, `changed: true|false`).
7. Return `200 ManagedUserDetailResponse` with the target's current roles **and effective permissions**.
8. Takes effect in the target's tokens at their **next sign‑in or refresh** (≤ 15 min). No refresh token is revoked. To cut access immediately, disable the user (endpoint 16).

**Success response** — `200 OK` (Meera after `{ "role": "SUPPORT_AGENT", "action": "GRANT" }`)

```json
{
  "id": "8c0d4b2e-6f1a-4c3d-9e8b-7a6f5d4c3b21",
  "email": "meera@shopmcp.dev",
  "firstName": "Meera",
  "lastName": "Iyer",
  "phone": "+919811223344",
  "status": "ACTIVE",
  "roles": ["USER", "SUPPORT_AGENT"],
  "permissions": ["orders:read", "payments:read", "users:read"],
  "failedLoginAttempts": 0,
  "lastLoginAt": "2026-10-14T09:40:00.000Z",
  "addressCount": 0,
  "createdAt": "2026-10-09T10:00:00.000Z",
  "updatedAt": "2026-10-14T09:40:00.000Z"
}
```

> `updatedAt` is the user row's timestamp. Role changes live in `user_roles` and do not touch the `users` row.

Granting `ADMIN` to the same user returns `"roles": ["USER", "ADMIN", "SUPPORT_AGENT"]` and all 16 catalog values in `permissions`.

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Missing `role` or `action`, `role` longer than 40 |
| 400 | `MALFORMED_REQUEST` | Unknown `action` value |
| 400 | `ROLE_NOT_ASSIGNABLE` | `role` is `USER` or `VENDOR` |
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 403 | `FORBIDDEN` | Caller is not `ADMIN` (a custom role can never grant roles, whatever its permissions) |
| 404 | `USER_NOT_FOUND` | Unknown user id |
| 404 | `ROLE_NOT_FOUND` | No role with that name (or it was deleted concurrently) |
| 409 | `CANNOT_MODIFY_SELF` | Admin revokes their own `ADMIN` |
| 409 | `LAST_ADMIN` | Revoking `ADMIN` from the last active admin |

**curl example**

```bash
curl -s -X PATCH http://localhost:8080/api/users/8c0d4b2e-6f1a-4c3d-9e8b-7a6f5d4c3b21/roles \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H 'Content-Type: application/json' \
  -d '{"role":"SUPPORT_AGENT","action":"GRANT"}'
```

---

# Roles & permissions

All endpoints in this section are 👑 **system `ADMIN` only** ([07 §4](../01-cross-cutting/07-roles-and-permissions.md)), enforced by gateway rule `roles` (`/api/roles`, `/api/roles/**`, `/api/permissions` → `roles:manage`). `RoleController` and `PermissionController` carry no `@PreAuthorize`. `roles:manage` is a system permission that the gateway grants only to `ADMIN`; it is not in the `Permission` catalog, so no custom role can hold it (whoever manages roles could grant themselves anything). A custom‑role holder gets `403 FORBIDDEN` from the gateway.

Every write runs in one transaction that also inserts its `role_audit_events` row (R12), then invalidates the `PermissionResolver` cache entry for that role **after commit**.

`RoleResponse` example used below:

```json
{
  "id": "5d8f2a61-3c4b-4e9a-b7d2-1f6e8a9c0b35",
  "name": "SUPPORT_AGENT",
  "type": "CUSTOM",
  "description": "Customer support: look up users, orders and payments",
  "permissions": ["orders:read", "payments:read", "users:read"],
  "implicitPermissions": false,
  "userCount": 1,
  "createdBy": "a1d4c7e2-9b3f-4f6a-8c21-5e7d9f0b3c44",
  "createdAt": "2026-10-10T09:00:00.000Z",
  "updatedAt": "2026-10-10T09:00:00.000Z"
}
```

| Field | Meaning |
|---|---|
| `type` | `SYSTEM` for `USER`, `VENDOR`, `ADMIN` (immutable, DB `is_system = TRUE`); `CUSTOM` for admin‑defined roles |
| `permissions` | Custom role: its stored set. `ADMIN`: the **full catalog** with `implicitPermissions: true` (computed from the `Permission` enum, no `role_permissions` rows). `USER` / `VENDOR`: `[]` |
| `implicitPermissions` | `true` only for `ADMIN`. Tells UIs and the chat assistant that the list is not editable and grows automatically with new releases |
| `userCount` | Number of users holding the role (`ACTIVE` and `DISABLED`) |
| `createdBy` | Admin who created the custom role. Omitted for system roles |

`PermissionResponse` example: `{ "permission": "orders:read", "resource": "orders", "action": "read", "description": "View all orders" }`.

### 18. List the permission catalog

| | |
|---|---|
| Method & path | `GET /api/permissions` |
| Via gateway | `http://localhost:8080/api/permissions` |
| Access | 👑 `roles:manage` (gateway rule `roles`) |
| Idempotent | yes (read‑only, static per release) |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <admin accessToken>` |

**Path / query parameters** — none.

**Request body** — none.

**Processing flow**

1. Gateway rule `roles` (`roles:manage`).
2. `RoleService.catalog()` = `Flux.fromArray(Permission.values()).map(roleMapper::toPermissionResponse)`. Enum order (grouped by resource). **No DB access.**
3. Return `200` with a JSON array (not paged: the catalog has 11 entries).

**Success response** — `200 OK`

```json
[
  { "permission": "users:read",        "resource": "users",      "action": "read",     "description": "View users and their details" },
  { "permission": "users:manage",      "resource": "users",      "action": "manage",   "description": "Enable / disable user accounts" },
  { "permission": "vendors:read",      "resource": "vendors",    "action": "read",     "description": "View vendor applications and profiles" },
  { "permission": "vendors:manage",    "resource": "vendors",    "action": "manage",   "description": "Approve, reject, suspend, reactivate vendors" },
  { "permission": "categories:manage", "resource": "categories", "action": "manage",   "description": "Create, update, delete categories" },
  { "permission": "products:read",     "resource": "products",   "action": "read",     "description": "View all products, any status" },
  { "permission": "products:moderate", "resource": "products",   "action": "moderate", "description": "Activate / deactivate any product" },
  { "permission": "inventory:read",    "resource": "inventory",  "action": "read",     "description": "View all inventory and stock movements" },
  { "permission": "orders:read",       "resource": "orders",     "action": "read",     "description": "View all orders" },
  { "permission": "orders:manage",     "resource": "orders",     "action": "manage",   "description": "Mark delivered, cancel any order" },
  { "permission": "payments:read",     "resource": "payments",   "action": "read",     "description": "View all payments" },
  { "permission": "reviews:moderate",  "resource": "reviews",    "action": "moderate",  "description": "Hide / show any product review" },
  { "permission": "coupons:manage",    "resource": "coupons",    "action": "manage",    "description": "Create and manage coupons" },
  { "permission": "support:manage",    "resource": "support",    "action": "manage",    "description": "Read, answer and close customer queries" },
  { "permission": "payouts:read",      "resource": "payouts",    "action": "read",      "description": "View vendor balances and payouts" },
  { "permission": "payouts:manage",    "resource": "payouts",    "action": "manage",    "description": "Record vendor payouts" }
]
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 403 | `FORBIDDEN` | Caller is not `ADMIN` (custom roles included) |

**curl example**

```bash
curl -s http://localhost:8080/api/permissions -H "Authorization: Bearer $ADMIN_TOKEN" | jq
```

---

### 19. List / search roles

| | |
|---|---|
| Method & path | `GET /api/roles` |
| Via gateway | `http://localhost:8080/api/roles` |
| Access | 👑 `roles:manage` (gateway rule `roles`) |
| Idempotent | yes |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <admin accessToken>` |

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `type` | enum | no | — (both) | `SYSTEM` \| `CUSTOM` |
| `search` | string | no | — | ≤ 100; case‑insensitive *contains* on `name` or `description` |
| `page` | int | no | `0` | ≥ 0 |
| `size` | int | no | `20` | 1–100 |
| `sort` | string | no | `name,asc` | `field[,asc\|desc]`, field ∈ `name`, `createdAt` |

**Request body** — none.

**Processing flow**

1. Gateway rule `roles` (`roles:manage`). Bind to `RoleSearchRequest` (`@Valid`) → `400 VALIDATION_FAILED` on bad values.
2. Build `RoleSearchCriteria` (`type` → `is_system`, whitelisted sort column, escaped `LIKE` pattern).
3. `Mono.zip(roleRepository.search(criteria, pageable).collectList(), roleRepository.count(criteria))`. Tie‑breaker `id ASC`.
4. For the page, in parallel: `rolePermissionRepository.findByRoleIds(customRoleIds)` (one query) and `userRoleRepository.countByRoles(names)` (`SELECT role, COUNT(*) FROM user_roles WHERE role IN (…) GROUP BY role`).
5. Map with `RoleMapper.toResponse`. `ADMIN` gets the full catalog and `implicitPermissions: true`.

**Success response** — `200 OK`

```json
{
  "content": [
    {
      "id": "00000000-0000-4000-8000-000000000003",
      "name": "ADMIN",
      "type": "SYSTEM",
      "description": "Platform administrator. All permissions plus role management",
      "permissions": ["categories:manage", "inventory:read", "orders:manage", "orders:read", "payments:read",
                      "products:moderate", "products:read", "users:manage", "users:read", "vendors:manage", "vendors:read"],
      "implicitPermissions": true,
      "userCount": 1,
      "createdAt": "2026-10-01T05:00:00.000Z",
      "updatedAt": "2026-10-01T05:00:00.000Z"
    },
    {
      "id": "5d8f2a61-3c4b-4e9a-b7d2-1f6e8a9c0b35",
      "name": "SUPPORT_AGENT",
      "type": "CUSTOM",
      "description": "Customer support: look up users, orders and payments",
      "permissions": ["orders:read", "payments:read", "users:read"],
      "implicitPermissions": false,
      "userCount": 1,
      "createdBy": "a1d4c7e2-9b3f-4f6a-8c21-5e7d9f0b3c44",
      "createdAt": "2026-10-10T09:00:00.000Z",
      "updatedAt": "2026-10-10T09:00:00.000Z"
    },
    {
      "id": "00000000-0000-4000-8000-000000000001",
      "name": "USER",
      "type": "SYSTEM",
      "description": "Every signed-up customer. No catalog permissions",
      "permissions": [],
      "implicitPermissions": false,
      "userCount": 4,
      "createdAt": "2026-10-01T05:00:00.000Z",
      "updatedAt": "2026-10-01T05:00:00.000Z"
    },
    {
      "id": "00000000-0000-4000-8000-000000000002",
      "name": "VENDOR",
      "type": "SYSTEM",
      "description": "Approved seller. Granted by vendor-service on approval",
      "permissions": [],
      "implicitPermissions": false,
      "userCount": 1,
      "createdAt": "2026-10-01T05:00:00.000Z",
      "updatedAt": "2026-10-01T05:00:00.000Z"
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 4,
  "totalPages": 1,
  "first": true,
  "last": true
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Unknown `type`, sort field not allowed, `size > 100`, `search` too long |
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 403 | `FORBIDDEN` | Caller is not `ADMIN` |

**curl example**

```bash
curl -s -G http://localhost:8080/api/roles \
  -H "Authorization: Bearer $ADMIN_TOKEN" \
  --data-urlencode 'type=CUSTOM' --data-urlencode 'search=support' --data-urlencode 'sort=createdAt,desc'
```

---

### 20. Get one role

| | |
|---|---|
| Method & path | `GET /api/roles/{roleId}` |
| Via gateway | `http://localhost:8080/api/roles/{roleId}` |
| Access | 👑 `roles:manage` (gateway rule `roles`) |
| Idempotent | yes |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <admin accessToken>` |

**Path / query parameters**

| Name | Type | Required | Validation |
|---|---|---|---|
| `roleId` | UUID string | yes | Unknown / malformed → `404 ROLE_NOT_FOUND` |

**Request body** — none.

**Processing flow**

1. Gateway rule `roles` (`roles:manage`).
2. `roleRepository.findById(roleId)` → empty → `404 ROLE_NOT_FOUND`.
3. `Mono.zip(rolePermissionRepository.findByRoleId(roleId).collect(toSet), userRoleRepository.countByRole(name))` (`ADMIN`: catalog instead of the query).
4. Map to `RoleResponse`; return `200`.

**Success response** — `200 OK` — the `RoleResponse` example above.

**Error responses**

| Status | Code | When |
|---|---|---|
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 403 | `FORBIDDEN` | Caller is not `ADMIN` |
| 404 | `ROLE_NOT_FOUND` | Unknown role id |

**curl example**

```bash
curl -s http://localhost:8080/api/roles/5d8f2a61-3c4b-4e9a-b7d2-1f6e8a9c0b35 \
  -H "Authorization: Bearer $ADMIN_TOKEN"
```

---

### 21. Create a custom role

| | |
|---|---|
| Method & path | `POST /api/roles` |
| Via gateway | `http://localhost:8080/api/roles` |
| Access | 👑 `roles:manage` (gateway rule `roles`) |
| Idempotent | no (a repeat returns `409 ROLE_ALREADY_EXISTS`) |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <admin accessToken>` |
| `Content-Type` | yes | `application/json` |

**Path / query parameters** — none.

**Request body**

```json
{
  "name": "ORDER_MANAGER",
  "description": "Operations: track, deliver and cancel orders",
  "permissions": ["orders:read", "orders:manage", "payments:read"]
}
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `name` | string | yes | `^[A-Z][A-Z0-9_]{2,39}$` (R1), trimmed, **not** auto‑upper‑cased. Not `USER`, `VENDOR`, `ADMIN`, `SYSTEM`, `ANONYMOUS` → else `400 RESERVED_ROLE_NAME`. Unique → else `409 ROLE_ALREADY_EXISTS`. Immutable after creation (R3) |
| `description` | string | no | ≤ 255; trimmed; blank → `null` |
| `permissions` | string[] | yes | 1–16 **distinct** values from the catalog (endpoint 18) (R2) → else `400 INVALID_PERMISSION` |

**Processing flow**

1. Gateway rule `roles` (`roles:manage`). Bean Validation (`name` pattern, `description` size, `permissions` not null) → `400 VALIDATION_FAILED`.
2. `name` ∈ reserved names → `400 RESERVED_ROLE_NAME`.
3. Validate `permissions`: empty, a duplicate, or a value where `Permission.fromValue` is empty → `400 INVALID_PERMISSION` (`errors[]` lists each bad entry).
4. **Transaction:**
   1. `countCustomForUpdate()` (`SELECT COUNT(*) FROM roles WHERE is_system = FALSE FOR UPDATE`, serialises concurrent creates). ≥ `CUSTOM_ROLE_LIMIT` (50) → `409 CUSTOM_ROLE_LIMIT_REACHED` (R6).
   2. `existsByName(name)` → `409 ROLE_ALREADY_EXISTS`.
   3. `INSERT roles` (`is_system = FALSE`, `created_by = admin.userId`, `version = 0`). A `DuplicateKeyException` on `uk_roles_name` (race) → `409 ROLE_ALREADY_EXISTS`.
   4. `INSERT role_permissions` (one multi‑row statement).
   5. `INSERT role_audit_events` (`ROLE_CREATED`, `details = {description, permissions}`).
5. After commit: `PermissionResolver.invalidate(name)` (defensive; nothing can be cached yet). INFO log `Role created` (`adminId`, `role`, `permissions`).
6. Return `201` with `Location: /api/roles/{id}` and `RoleResponse` (`userCount: 0`). The role is usable immediately: assign it with endpoint 17.

**Success response** — `201 Created`

```
Location: /api/roles/2e7c9a14-8b3d-4f5e-a6c1-9d0b2f4e6a87
```

```json
{
  "id": "2e7c9a14-8b3d-4f5e-a6c1-9d0b2f4e6a87",
  "name": "ORDER_MANAGER",
  "type": "CUSTOM",
  "description": "Operations: track, deliver and cancel orders",
  "permissions": ["orders:manage", "orders:read", "payments:read"],
  "implicitPermissions": false,
  "userCount": 0,
  "createdBy": "a1d4c7e2-9b3f-4f6a-8c21-5e7d9f0b3c44",
  "createdAt": "2026-10-14T11:30:00.000Z",
  "updatedAt": "2026-10-14T11:30:00.000Z"
}
```

`INVALID_PERMISSION` example:

```json
{
  "type": "https://shopmcp.dev/errors/invalid-permission",
  "title": "Invalid permission",
  "status": 400,
  "detail": "2 permission value(s) are invalid.",
  "instance": "/api/roles",
  "code": "INVALID_PERMISSION",
  "traceId": "7d3c2b1a0f9e8d7c6b5a493827161504",
  "correlationId": "1a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d",
  "timestamp": "2026-10-14T11:29:12.004Z",
  "errors": [
    { "field": "permissions[1]", "message": "not in the permission catalog", "rejectedValue": "orders:delete" },
    { "field": "permissions[2]", "message": "duplicate permission", "rejectedValue": "orders:read" }
  ]
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Missing `name` / `permissions`, `name` not matching the pattern (e.g. lower case), `description` > 255 |
| 400 | `RESERVED_ROLE_NAME` | `name` is `USER`, `VENDOR`, `ADMIN`, `SYSTEM` or `ANONYMOUS` |
| 400 | `INVALID_PERMISSION` | Empty list, duplicates, or a value not in the catalog |
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 403 | `FORBIDDEN` | Caller is not `ADMIN` |
| 409 | `ROLE_ALREADY_EXISTS` | Name already used |
| 409 | `CUSTOM_ROLE_LIMIT_REACHED` | 50 custom roles already exist |

**curl example**

```bash
curl -i -X POST http://localhost:8080/api/roles \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"ORDER_MANAGER","description":"Operations: track, deliver and cancel orders","permissions":["orders:read","orders:manage","payments:read"]}'
```

---

### 22. Update a custom role

| | |
|---|---|
| Method & path | `PUT /api/roles/{roleId}` |
| Via gateway | `http://localhost:8080/api/roles/{roleId}` |
| Access | 👑 `roles:manage` (gateway rule `roles`) — custom roles only (system roles → `409 SYSTEM_ROLE_IMMUTABLE`) |
| Idempotent | yes (same body → same state; an identical body writes nothing) |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <admin accessToken>` |
| `Content-Type` | yes | `application/json` |

**Path / query parameters**

| Name | Type | Required | Validation |
|---|---|---|---|
| `roleId` | UUID string | yes | Unknown / malformed → `404 ROLE_NOT_FOUND` |

**Request body** (full replace of the editable fields; `name` cannot be changed and is ignored if sent)

```json
{
  "description": "Customer support: users, orders, payments and vendor look-ups",
  "permissions": ["users:read", "orders:read", "payments:read", "vendors:read"]
}
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `description` | string | no | ≤ 255; `null` / absent clears it |
| `permissions` | string[] | yes | 1–16 distinct catalog values → else `400 INVALID_PERMISSION`. **Replaces** the whole set |

**Processing flow**

1. Gateway rule `roles` (`roles:manage`). Bean Validation → `400 VALIDATION_FAILED`; permission set check → `400 INVALID_PERMISSION`.
2. **Transaction:**
   1. `findByIdForUpdate(roleId)` → empty → `404 ROLE_NOT_FOUND`.
   2. `type == SYSTEM` (`is_system`) → `409 SYSTEM_ROLE_IMMUTABLE` (R4).
   3. Load the current permission set. Same description and same set → no write, go to step 4.
   4. `DELETE FROM role_permissions WHERE role_id = ?`, then multi‑row `INSERT` of the new set.
   5. `UPDATE roles SET description, updated_at, version = version + 1` (`@Version`).
   6. `INSERT role_audit_events` (`ROLE_UPDATED`, `details = {before: {description, permissions}, after: {…}}`).
3. After commit: `PermissionResolver.invalidate(name)`. INFO log `Role updated` (`adminId`, `role`, added and removed permissions).
4. Return `200 RoleResponse`.
5. **Effect on holders:** every user holding the role gets the new permission set at their **next sign‑in or refresh** (≤ 15 min; on a multi‑instance deployment add up to `ROLE_PERMISSION_CACHE_TTL` for the other instances' caches). Existing access tokens keep the old permissions until they expire. To remove a permission from someone **now**, disable the user (endpoint 16).

**Success response** — `200 OK`

```json
{
  "id": "5d8f2a61-3c4b-4e9a-b7d2-1f6e8a9c0b35",
  "name": "SUPPORT_AGENT",
  "type": "CUSTOM",
  "description": "Customer support: users, orders, payments and vendor look-ups",
  "permissions": ["orders:read", "payments:read", "users:read", "vendors:read"],
  "implicitPermissions": false,
  "userCount": 1,
  "createdBy": "a1d4c7e2-9b3f-4f6a-8c21-5e7d9f0b3c44",
  "createdAt": "2026-10-10T09:00:00.000Z",
  "updatedAt": "2026-10-14T11:45:10.220Z"
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | `permissions` missing, `description` > 255 |
| 400 | `INVALID_PERMISSION` | Empty list, duplicates, or a value not in the catalog |
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 403 | `FORBIDDEN` | Caller is not `ADMIN` |
| 404 | `ROLE_NOT_FOUND` | Unknown role id |
| 409 | `SYSTEM_ROLE_IMMUTABLE` | Role is `USER`, `VENDOR` or `ADMIN` |

**curl example**

```bash
curl -s -X PUT http://localhost:8080/api/roles/5d8f2a61-3c4b-4e9a-b7d2-1f6e8a9c0b35 \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H 'Content-Type: application/json' \
  -d '{"description":"Customer support: users, orders, payments and vendor look-ups","permissions":["users:read","orders:read","payments:read","vendors:read"]}'
```

---

### 23. Delete a custom role

| | |
|---|---|
| Method & path | `DELETE /api/roles/{roleId}` |
| Via gateway | `http://localhost:8080/api/roles/{roleId}` |
| Access | 👑 `roles:manage` (gateway rule `roles`) — custom roles that nobody holds |
| Idempotent | no (a repeat returns `404 ROLE_NOT_FOUND`) |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <admin accessToken>` |

**Path / query parameters**

| Name | Type | Required | Validation |
|---|---|---|---|
| `roleId` | UUID string | yes | Unknown / malformed → `404 ROLE_NOT_FOUND` |

**Request body** — none.

**Processing flow**

1. Gateway rule `roles` (`roles:manage`).
2. **Transaction:**
   1. `findByIdForUpdate(roleId)` → empty → `404 ROLE_NOT_FOUND`. The row lock makes a concurrent grant of this role wait (its FK check needs a shared lock on the same row).
   2. `type == SYSTEM` (`is_system`) → `409 SYSTEM_ROLE_IMMUTABLE` (R4).
   3. `userRoleRepository.countByRole(name)` > 0 → `409 ROLE_IN_USE` (R5). The detail says how many users hold it; endpoint 24 lists them.
   4. Load the permission set (for the audit row), then `DELETE FROM roles WHERE id = ?`. `role_permissions` rows go with `ON DELETE CASCADE`. If MySQL still reports FK error 1451 (`fk_user_roles_role`), map it to `409 ROLE_IN_USE`.
   5. `INSERT role_audit_events` (`ROLE_DELETED`, `details = {description, permissions}`). The audit row has no FK, so it outlives the role.
3. After commit: `PermissionResolver.invalidate(name)`. INFO log `Role deleted`.
4. Return `204`. The name becomes free and can be reused by a new role (with a new id).

**Success response** — `204 No Content` (no body)

**Error responses**

| Status | Code | When |
|---|---|---|
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 403 | `FORBIDDEN` | Caller is not `ADMIN` |
| 404 | `ROLE_NOT_FOUND` | Unknown role id (or already deleted) |
| 409 | `SYSTEM_ROLE_IMMUTABLE` | Role is `USER`, `VENDOR` or `ADMIN` |
| 409 | `ROLE_IN_USE` | At least one user (active or disabled) still holds the role. Revoke it first (endpoint 17) |

**curl example**

```bash
curl -i -X DELETE http://localhost:8080/api/roles/2e7c9a14-8b3d-4f5e-a6c1-9d0b2f4e6a87 \
  -H "Authorization: Bearer $ADMIN_TOKEN"
```

---

### 24. List users holding a role

| | |
|---|---|
| Method & path | `GET /api/roles/{roleId}/users` |
| Via gateway | `http://localhost:8080/api/roles/{roleId}/users` |
| Access | 👑 `roles:manage` (gateway rule `roles`) |
| Idempotent | yes |

**Request headers**

| Header | Required | Value |
|---|---|---|
| `Authorization` | yes | `Bearer <admin accessToken>` |

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `roleId` | UUID string | yes | — | Unknown / malformed → `404 ROLE_NOT_FOUND` |
| `status` | enum | no | — | `ACTIVE` \| `DISABLED` |
| `page` | int | no | `0` | ≥ 0 |
| `size` | int | no | `20` | 1–100 |
| `sort` | string | no | `createdAt,desc` | field ∈ `createdAt`, `email`, `firstName` |

**Request body** — none.

**Processing flow**

1. Gateway rule `roles` (`roles:manage`). Bind `RoleHolderSearchRequest` (`@Valid`).
2. `roleRepository.findById(roleId)` → empty → `404 ROLE_NOT_FOUND`.
3. Same query path as endpoint 14 with `UserSearchCriteria(role = role.name, status)`: page + count in parallel, then `UserAuthorityLoader.loadAll(ids)`.
4. Return `200 PageResponse<ManagedUserSummaryResponse>`. Works for system roles too (`USER` lists everyone).

**Success response** — `200 OK`

```json
{
  "content": [
    {
      "id": "8c0d4b2e-6f1a-4c3d-9e8b-7a6f5d4c3b21",
      "email": "meera@shopmcp.dev",
      "firstName": "Meera",
      "lastName": "Iyer",
      "phone": "+919811223344",
      "status": "ACTIVE",
      "roles": ["USER", "SUPPORT_AGENT"],
      "permissions": ["orders:read", "payments:read", "users:read"],
      "lastLoginAt": "2026-10-14T09:40:00.000Z",
      "createdAt": "2026-10-09T10:00:00.000Z"
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1,
  "first": true,
  "last": true
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Bad paging / sort / status |
| 401 | `UNAUTHORIZED` | No or expired token (rejected by the gateway; `TOKEN_EXPIRED` comes from the gateway only) or no `X-User-Id` |
| 403 | `FORBIDDEN` | Caller is not `ADMIN` |
| 404 | `ROLE_NOT_FOUND` | Unknown role id |

**curl example**

```bash
curl -s -G http://localhost:8080/api/roles/5d8f2a61-3c4b-4e9a-b7d2-1f6e8a9c0b35/users \
  -H "Authorization: Bearer $ADMIN_TOKEN" --data-urlencode 'status=ACTIVE'
```

---

# Internal — not routed by gateway

The gateway returns `404` for `/internal/**`, so these endpoints are called **directly** on user-service (locally `http://localhost:8081`). There is **no token check**: they are protected by the network. user-service binds `server.address: 127.0.0.1`, so only the same machine (the gateway and the other services) can reach them; in a container / Kubernetes deployment it runs with `SERVER_ADDRESS=0.0.0.0` inside the private network and only the gateway is exposed. Internal endpoints are excluded from OpenAPI (`springdoc.paths-to-exclude: /internal/**`).

**Internal request headers** (all internal endpoints)

| Header | Required | Value |
|---|---|---|
| `X-Correlation-Id` | yes (propagated) | Caller's correlation id |
| `X-User-Id` | no | User on whose behalf the call is made (audit only). The calling service forwards it only when its own request came from a gateway user |
| `Content-Type` | on POST | `application/json` |

> Path matching note: `/internal/users/admins` and `/internal/users/{userId}` coexist safely. Spring's `PathPattern` ranks the literal segment `admins` above the `{userId}` variable.

### 25. Get user summary

| | |
|---|---|
| Method & path | `GET /internal/users/{userId}` |
| Via gateway | — (Internal — not routed by gateway) |
| Access | 🔒 internal · caller: notification-service |
| Idempotent | yes (safe to retry) |

**Request headers** — see internal headers table.

**Path / query parameters**

| Name | Type | Required | Validation |
|---|---|---|---|
| `userId` | UUID string | yes | Unknown → `404 USER_NOT_FOUND` |

**Request body** — none.

**Processing flow**

1. No token check (network-protected, see above).
2. `Mono.zip(findById(userId) → 404, userAuthorityLoader.load(userId))`.
3. Map to `UserSummaryResponse` (JSON = contract `UserSummaryDto`, unchanged: `roles` only, no `permissions`; `roles` may contain custom role names). Disabled users are returned too (with `status: DISABLED`), so callers can decide.

**Success response** — `200 OK`

```json
{
  "id": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22",
  "email": "asha@example.com",
  "firstName": "Asha",
  "lastName": "Rao",
  "phone": "+919876543210",
  "status": "ACTIVE",
  "roles": ["USER"]
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 404 | `USER_NOT_FOUND` | Unknown user id |

**curl example**

```bash
curl -s http://localhost:8081/internal/users/3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22 \
  -H 'X-Correlation-Id: c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11'
```

---

### 26. Get address snapshot

| | |
|---|---|
| Method & path | `GET /internal/users/{userId}/addresses/{addressId}` |
| Via gateway | — (Internal — not routed by gateway) |
| Access | 🔒 internal · caller: order-service (checkout) |
| Idempotent | yes (safe to retry) |

**Request headers** — see internal headers table.

**Path / query parameters**

| Name | Type | Required | Validation |
|---|---|---|---|
| `userId` | UUID string | yes | Owner of the address |
| `addressId` | UUID string | yes | Must belong to `userId` |

**Request body** — none.

**Processing flow**

1. No token check (network-protected, see above).
2. `addressRepository.findByIdAndUserId(addressId, userId)` — ownership **in the query**.
3. Empty (unknown address, unknown user, or another user's address) → `404 ADDRESS_NOT_FOUND`.
4. Map to `InternalAddressResponse` (JSON = contract `AddressDto`).

**Success response** — `200 OK`

```json
{
  "id": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
  "fullName": "Asha Rao",
  "phone": "+919876543210",
  "line1": "12 MG Road",
  "line2": "Apt 4B, Prestige Towers",
  "city": "Bengaluru",
  "state": "Karnataka",
  "postalCode": "560001",
  "country": "IN"
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 404 | `ADDRESS_NOT_FOUND` | Unknown address or not owned by `userId` |

**curl example**

```bash
curl -s http://localhost:8081/internal/users/3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22/addresses/9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d \
  -H 'X-Correlation-Id: 8d7e6f5a-4b3c-4d2e-9f1a-0b9c8d7e6f5a'
```

---

### 27. Grant / revoke VENDOR

| | |
|---|---|
| Method & path | `POST /internal/users/{userId}/roles` |
| Via gateway | — (Internal — not routed by gateway) |
| Access | 🔒 internal · caller: vendor-service (on approval) |
| Idempotent | **yes**, by natural key `(userId, role)`: granting twice or revoking a missing role is a no‑op. The caller may retry on timeout |

**Request headers** — see internal headers table. `X-User-Id` = the approving admin (stored as `granted_by`).

**Path / query parameters**

| Name | Type | Required | Validation |
|---|---|---|---|
| `userId` | UUID string | yes | Unknown → `404 USER_NOT_FOUND` |

**Request body**

```json
{ "role": "VENDOR", "action": "GRANT" }
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `role` | string | yes | Must be `VENDOR`; anything else (`USER`, `ADMIN`, a custom role, an unknown name) → `400 ROLE_NOT_ASSIGNABLE` |
| `action` | enum | yes | `GRANT` \| `REVOKE` |

**Processing flow**

1. No token check (network-protected); validate body.
2. `role != VENDOR` → `400 ROLE_NOT_ASSIGNABLE`. Internal callers can never grant `ADMIN` or custom roles: elevation only happens through endpoint 17, called through the gateway by an `ADMIN`.
3. Load user → `404 USER_NOT_FOUND`.
4. **Transaction** (`RoleAssignmentService.changeVendorRole`): `GRANT` → `insertIgnore(user_roles: VENDOR, granted_by = X-User-Id or 'SYSTEM')`. `REVOKE` → `delete(userId, VENDOR)`. If a row changed, insert `role_audit_events` (`ROLE_GRANTED` / `ROLE_REVOKED`, `actor_id = X-User-Id or 'SYSTEM'`, `details = {"source":"INTERNAL_API"}`).
5. INFO log `Role changed` (`userId`, `role`, `action`, `actorId`, `changed: true|false`).
6. Return `200 UserSummaryResponse` with the current roles. The user's next refresh returns a token with `VENDOR` (and still no catalog permissions: the gateway grants `VENDOR` the `store:manage` permission from its yml).

**Success response** — `200 OK`

```json
{
  "id": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
  "email": "ravi.kumar@acmeaudio.in",
  "firstName": "Ravi",
  "lastName": "Kumar",
  "phone": "+919900112233",
  "status": "ACTIVE",
  "roles": ["USER", "VENDOR"]
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` / `MALFORMED_REQUEST` | Missing or unknown `role` / `action` |
| 400 | `ROLE_NOT_ASSIGNABLE` | `role` is anything but `VENDOR` (`USER`, `ADMIN`, a custom role) |
| 404 | `USER_NOT_FOUND` | Unknown user id |

**curl example**

```bash
curl -s -X POST http://localhost:8081/internal/users/7c9e6679-7425-40de-944b-e07fc1f90ae7/roles \
  -H 'X-Correlation-Id: 2f1e0d9c-8b7a-4c6d-9e5f-4a3b2c1d0e9f' \
  -H 'X-User-Id: a1d4c7e2-9b3f-4f6a-8c21-5e7d9f0b3c44' \
  -H 'Content-Type: application/json' \
  -d '{"role":"VENDOR","action":"GRANT"}'
```

---

### 28. List active admins

| | |
|---|---|
| Method & path | `GET /internal/users/admins` |
| Via gateway | — (Internal — not routed by gateway) |
| Access | 🔒 internal · caller: notification-service (`recipientType: ADMINS`) |
| Idempotent | yes (safe to retry) |

**Request headers** — see internal headers table.

**Path / query parameters** — none.

**Request body** — none.

**Processing flow**

1. No token check (network-protected, see above).
2. `userRepository.findActiveAdmins()`:
   `SELECT u.* FROM users u JOIN user_roles r ON r.user_id = u.id AND r.role = 'ADMIN' WHERE u.status = 'ACTIVE' ORDER BY u.created_at`.
3. Load roles for those ids; map to `UserSummaryResponse[]`. Empty array if none.
4. Only holders of the **system `ADMIN` role** are returned. Custom‑role holders (e.g. `SUPPORT_AGENT`) are not admins and do not receive `ADMINS` notifications.

**Success response** — `200 OK`

```json
[
  {
    "id": "a1d4c7e2-9b3f-4f6a-8c21-5e7d9f0b3c44",
    "email": "admin@shopmcp.dev",
    "firstName": "Priya",
    "lastName": "Nair",
    "phone": "+919845012345",
    "status": "ACTIVE",
    "roles": ["USER", "ADMIN"]
  }
]
```

**Error responses** — none specific (common errors only).

**curl example**

```bash
curl -s http://localhost:8081/internal/users/admins \
  -H 'X-Correlation-Id: 6a5b4c3d-2e1f-4a0b-9c8d-7e6f5a4b3c2d'
```

---

### 29. Create an account

| | |
|---|---|
| Method & path | `POST /internal/auth/accounts` |
| Via gateway | — (internal; called by the gateway's public `POST /api/auth/signup`) |
| Access | 🔒 internal · caller: api-gateway |
| Idempotent | no (a repeat returns `409 EMAIL_ALREADY_EXISTS`) |

**Request headers** — see internal headers table.

**Path / query parameters** — none.

**Request body** (`SignupRequest`)

```json
{
  "firstName": "Asha",
  "lastName": "Rao",
  "email": "Asha@Example.com",
  "password": "Sunrise@2026",
  "phone": "+919876543210"
}
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `firstName` | string | yes | not blank, ≤ 50 chars |
| `lastName` | string | no | ≤ 50 chars |
| `email` | string | yes | valid email, ≤ 254 chars; stored trimmed and lowercase |
| `password` | string | yes | not blank; policy: 8–64 chars, ≥ 1 letter and ≥ 1 digit, not equal to the email → else `WEAK_PASSWORD` |
| `phone` | string | no | `^\+?[1-9]\d{9,14}$` |

Any `role`, `status` or `id` field in the body is **ignored** (they do not exist in `SignupRequest`).

**Processing flow** (`AuthService.signup`)

1. No token check (network-protected); Bean Validation on the body → `400 VALIDATION_FAILED`.
2. Normalise the email; `PasswordPolicy.check(password, email)` → `400 WEAK_PASSWORD`. Firebase is not called.
3. Build the `User` with a new UUID id, status `ACTIVE`, roles `["USER"]`.
4. Firebase Admin `createUser` with `uid = userId`, email, password, display name and `emailVerified = false`. Email already registered → `409 EMAIL_ALREADY_EXISTS` (nothing to compensate). The account cannot sign in with its password until the email is verified (the gateway sends the Firebase verification link, see endpoint 30).
5. Set the custom claims `roles: ["USER"]`, `permissions: []`, then create the Firestore user document.
6. If step 5 fails, delete the Firebase user (compensation; a failed cleanup is logged at ERROR) and return the original error.
7. Fire the `WELCOME` notification (fire‑and‑forget; never affects the response).
8. INFO log `User signed up` with `userId`. Return `201` with `UserResponse`. **No tokens**: the gateway signs the user in next if it wants to.

**Success response** — `201 Created`

```json
{
  "id": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22",
  "email": "asha@example.com",
  "firstName": "Asha",
  "lastName": "Rao",
  "phone": "+919876543210",
  "status": "ACTIVE",
  "roles": ["USER"],
  "permissions": [],
  "createdAt": "2026-10-05T11:20:45Z",
  "updatedAt": "2026-10-05T11:20:45Z"
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Missing `firstName` / `email` / `password`, bad email format, bad phone |
| 400 | `WEAK_PASSWORD` | Password policy not met |
| 400 | `MALFORMED_REQUEST` | Body is not valid JSON |
| 409 | `EMAIL_ALREADY_EXISTS` | Email already registered in Firebase Auth |
| 503 | `DOWNSTREAM_UNAVAILABLE` | Firebase or Firestore unreachable (after compensation) |

```json
{
  "type": "https://shopmcp.dev/errors/email-already-exists",
  "title": "Email already exists",
  "status": 409,
  "detail": "An account with this email already exists.",
  "instance": "/internal/auth/accounts",
  "code": "EMAIL_ALREADY_EXISTS",
  "correlationId": "c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11",
  "timestamp": "2026-10-05T11:20:45.123Z"
}
```

**curl example**

```bash
curl -i -X POST http://localhost:8081/internal/auth/accounts \
  -H 'X-Correlation-Id: c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11' \
  -H 'Content-Type: application/json' \
  -d '{"firstName":"Asha","lastName":"Rao","email":"asha@example.com","password":"Sunrise@2026","phone":"+919876543210"}'
```

---

### 30. Establish a session

| | |
|---|---|
| Method & path | `POST /internal/auth/sessions` |
| Via gateway | — (internal; called by the gateway after Firebase accepted a password sign‑in or a refresh token, including the `/oauth2/*` flow) |
| Access | 🔒 internal · caller: api-gateway |
| Idempotent | yes when `signIn` is `false`; with `signIn: true` each call overwrites `lastLoginAt` |

**Request headers** — see internal headers table.

**Path / query parameters** — none.

**Request body** (`SessionRequest`)

```json
{ "userId": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22", "signIn": true }
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `userId` | string | yes | not blank. The Firebase `localId` / `user_id` returned by Firebase (equal to the user-service user id) |
| `signIn` | boolean | yes | `true` for a password or OAuth2 sign‑in (records the last login), `false` for a token refresh. Missing or `null` → `400 MALFORMED_REQUEST` |

**Processing flow** (`AuthService.establishSession`)

1. No token check (network-protected); Bean Validation on the body.
2. Load the user document → missing → `404 USER_NOT_FOUND`.
3. Status is not `ACTIVE` → `403 ACCOUNT_DISABLED` (checked first, so a disabled and unverified account still gets `ACCOUNT_DISABLED`).
4. Only when `signIn` is `true`: load the Firebase user (`FirebaseIdentityClient.status`) and, if its email is not verified → `403 EMAIL_NOT_VERIFIED`. Nothing is recorded. A refresh (`signIn: false`) skips this check.
5. Load the role → permission map (`PermissionResolver`).
6. If the user's `claimsStale` flag is set, push the current `roles` / `permissions` custom claims with `ClaimsSynchronizer` (clears the flag on success). `claimsChanged = true` only when the push succeeded. A failed push keeps the flag set and returns `claimsChanged = false`.
7. If `signIn` is `true`, record `lastLoginAt = now`.
8. Return `200 SessionResponse`. `user` carries the stored roles and the **effective** permissions (sorted union of custom‑role permissions; every catalog value for `ADMIN`).

When `claimsChanged` is `true`, the ID token the gateway already holds still has the old claims: the gateway refreshes it once through the Secure Token API so the new claims appear, then returns the tokens to the client.

**Success response** — `200 OK`

```json
{
  "user": {
    "id": "8c0d4b2e-6f1a-4c3d-9e8b-7a6f5d4c3b21",
    "email": "meera@shopmcp.dev",
    "firstName": "Meera",
    "lastName": "Iyer",
    "roles": ["USER", "SUPPORT_AGENT"],
    "permissions": ["orders:read", "payments:read", "users:read"]
  },
  "claimsChanged": true
}
```

Meera was granted `SUPPORT_AGENT` and the claims push at grant time failed, so her claims were stale; this call pushed them and the gateway must refresh her ID token.

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Blank `userId` |
| 400 | `MALFORMED_REQUEST` | Body is not valid JSON, or `signIn` missing / not a boolean |
| 403 | `ACCOUNT_DISABLED` | User document status is `DISABLED` |
| 403 | `EMAIL_NOT_VERIFIED` | `signIn: true` and the Firebase user's email is not verified yet |
| 404 | `USER_NOT_FOUND` | No user document for `userId` (the gateway should treat it as invalid credentials) |

```json
{
  "type": "https://shopmcp.dev/errors/email-not-verified",
  "title": "Email not verified",
  "status": 403,
  "detail": "Verify your email address before signing in. Check your inbox for the verification link.",
  "instance": "/internal/auth/sessions",
  "code": "EMAIL_NOT_VERIFIED",
  "correlationId": "5b6c7d8e-1f2a-4b3c-9d4e-5f6a7b8c9d0e",
  "timestamp": "2026-10-14T10:15:30.123Z"
}
```

```json
{
  "type": "https://shopmcp.dev/errors/account-disabled",
  "title": "Account disabled",
  "status": 403,
  "detail": "This account has been disabled.",
  "instance": "/internal/auth/sessions",
  "code": "ACCOUNT_DISABLED",
  "correlationId": "5b6c7d8e-1f2a-4b3c-9d4e-5f6a7b8c9d0e",
  "timestamp": "2026-10-14T10:15:30.123Z"
}
```

**curl example**

```bash
curl -s -X POST http://localhost:8081/internal/auth/sessions \
  -H 'X-Correlation-Id: 5b6c7d8e-1f2a-4b3c-9d4e-5f6a7b8c9d0e' \
  -H 'Content-Type: application/json' \
  -d '{"userId":"8c0d4b2e-6f1a-4c3d-9e8b-7a6f5d4c3b21","signIn":false}'
```

---

### 31. Revoke sessions

| | |
|---|---|
| Method & path | `POST /internal/auth/users/{userId}/revocations` |
| Via gateway | — (internal; called by the gateway's public `POST /api/auth/logout`) |
| Access | 🔒 internal · caller: api-gateway |
| Idempotent | **yes** (always `204`, also for an unknown user) |

**Request headers** — see internal headers table. No body, no `Content-Type` needed.

**Path / query parameters**

| Name | Type | Required | Validation |
|---|---|---|---|
| `userId` | string | yes | The signed‑in user's id (`sub` of the caller's token, resolved by the gateway) |

**Request body** — none.

**Processing flow** (`AuthService.revokeSessions`)

1. No token check (network-protected, see above).
2. Firebase Admin `revokeRefreshTokens(userId)`: every refresh token of the user, on every device, stops working, and Firebase sets the user's `tokensValidAfterTimestamp` to now.
3. Firebase reports the user as not found → still success.
4. Return `204`. ID tokens already issued are still correctly signed, but the gateway rejects them from now on with `401 TOKEN_REVOKED`: it reads the new `tokensValidAfter` from endpoint 33 and compares it with the token's `auth_time`.

**Success response** — `204 No Content` (no body)

**Error responses**

| Status | Code | When |
|---|---|---|
| 503 | `DOWNSTREAM_UNAVAILABLE` | Firebase Auth unreachable |

**curl example**

```bash
curl -i -X POST http://localhost:8081/internal/auth/users/3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22/revocations \
  -H 'X-Correlation-Id: 9e8d7c6b-5a4f-4e3d-8c2b-1a0f9e8d7c6b'
```

---

### 32. Establish a federated session

| | |
|---|---|
| Method & path | `POST /internal/auth/federated-sessions` |
| Via gateway | — (internal; called by the gateway's "Continue with Google" flow after it ran the Google OAuth code flow and validated Google's `id_token`) |
| Access | 🔒 internal · caller: api-gateway |
| Idempotent | yes for the account (the same Google `sub` always resolves to the same user); each call records `lastLoginAt` and mints a new custom token |

The gateway exchanges the returned custom token with Firebase (`accounts:signInWithCustomToken`) for an ID / refresh token pair. user-service does **not** use Firebase's own Google provider: the Firebase uid stays the app-generated UUID. The custom token carries no developer claims; `roles` / `permissions` in the resulting ID token come from the custom claims already stored on the Firebase user.

**Request headers** — see internal headers table.

**Path / query parameters** — none.

**Request body** (`FederatedSessionRequest`)

```json
{
  "provider": "google.com",
  "subject": "109876543210987654321",
  "email": "Asha@Example.com",
  "emailVerified": true,
  "firstName": "Asha",
  "lastName": "Rao"
}
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `provider` | string | yes | must be exactly `google.com` → else `400 VALIDATION_FAILED` |
| `subject` | string | yes | Google `sub`, not blank, ≤ 255 chars |
| `email` | string | yes | valid email, ≤ 254 chars; trimmed and lowercased |
| `emailVerified` | boolean | yes | Google's `email_verified`. `false` → `403 EMAIL_NOT_VERIFIED`. Missing → `400 MALFORMED_REQUEST` |
| `firstName` | string | no | ≤ 100 chars (Google `given_name`). Blank → the email local part |
| `lastName` | string | no | ≤ 100 chars (Google `family_name`) |

**Processing flow** (`AuthService.establishFederatedSession`)

1. No token check (network-protected); Bean Validation on the body → `400 VALIDATION_FAILED`.
2. `provider` is not `google.com` → `400 VALIDATION_FAILED`; `emailVerified` is `false` → `403 EMAIL_NOT_VERIFIED`. Nothing is read or written.
3. Look up `federated_identities/{provider}:{subject}` (`FederatedIdentityRepository`). Found → load that user (`404 USER_NOT_FOUND` if the profile is gone), `created = false`.
4. No link → look up the Firebase user by the normalised email.
   - Found → load its profile (`404 USER_NOT_FOUND` if missing). If its Firebase email is **not verified** (an unverified password sign-up holding the address), set `emailVerified = true`, replace the password with a random 32-byte secret (`SecureRandom`, Base64) and revoke its refresh tokens; WARN log with `userId` only. Then create the link. `created = false`.
   - Not found → create the user exactly like endpoint 29 (UUID id, `USER` role, claims, profile, compensation, welcome notification) but the Firebase user has **no password** and `emailVerified = true`, and `phone` is empty. Then create the link. `created = true`.
   - A link written concurrently for the same `provider` + `subject` wins; the existing link is used.
5. Status is not `ACTIVE` → `403 ACCOUNT_DISABLED`.
6. Push stale claims (as endpoint 30), record `lastLoginAt = now`.
7. Mint a Firebase custom token for the uid (`FirebaseAuth.createCustomTokenAsync`).
8. INFO log `Federated session established` with `userId`, `provider`, `created`. The custom token is never logged (`FederatedSessionResponse.toString` omits it). Return `200`.

**Success response** — `200 OK` (`FederatedSessionResponse`)

```json
{
  "customToken": "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9...",
  "user": {
    "id": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22",
    "email": "asha@example.com",
    "firstName": "Asha",
    "lastName": "Rao",
    "roles": ["USER"],
    "permissions": []
  },
  "created": true
}
```

`user` has the same shape as `SessionResponse.user` (`AuthUserResponse`). `lastName` is omitted when empty.

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | `provider` not `google.com`, blank `subject`, bad `email`, names too long |
| 400 | `MALFORMED_REQUEST` | Body is not valid JSON, or `emailVerified` missing / not a boolean |
| 403 | `EMAIL_NOT_VERIFIED` | `emailVerified` is `false` |
| 403 | `ACCOUNT_DISABLED` | The resolved user is `DISABLED` |
| 404 | `USER_NOT_FOUND` | A link or Firebase user exists but its profile document is missing |
| 503 | `DOWNSTREAM_UNAVAILABLE` | Firebase or Firestore unreachable |

**curl example**

```bash
curl -s -X POST http://localhost:8081/internal/auth/federated-sessions \
  -H 'X-Correlation-Id: 2c3d4e5f-6a7b-4c8d-9e0f-1a2b3c4d5e6f' \
  -H 'Content-Type: application/json' \
  -d '{"provider":"google.com","subject":"109876543210987654321","email":"asha@example.com","emailVerified":true,"firstName":"Asha","lastName":"Rao"}'
```

---

### 33. Session status

| | |
|---|---|
| Method & path | `GET /internal/auth/users/{userId}/session-status` |
| Via gateway | — (internal; called by the gateway's `SessionGuard` for every authenticated request whose user's status is not cached, at most once per `SESSION_CHECK_CACHE_TTL` (30 s) per user and gateway instance, and right after a logout) |
| Access | 🔒 internal · caller: api-gateway |
| Idempotent | yes (read only) |

**Request headers** — see internal headers table. No body.

**Path / query parameters**

| Name | Type | Required | Validation |
|---|---|---|---|
| `userId` | string | yes | The `sub` of the token being checked (Firebase uid) |

**Request body** — none.

**Processing flow** (`AuthService.sessionStatus` → `FirebaseIdentityClient.sessionValidity`)

1. No token check (network-protected, see above).
2. Firebase Admin `getUser(userId)`.
3. `tokensValidAfter` = the user's `tokensValidAfterTimestamp` (milliseconds) / 1000, as epoch seconds. Firebase sets it when the account is created and on every `revokeRefreshTokens` (logout, disable, a Google sign‑in taking over an unverified password account). `disabled` = the Firebase user's disabled flag (set by the admin status endpoint 16).
4. Return `200`. Nothing is written and nothing is logged; the Firestore profile is not read.

The gateway treats a token as revoked when `disabled` is `true` or the token's `auth_time` (falling back to `iat`) is earlier than `tokensValidAfter`, the same rule as Firebase's `verifyIdToken(token, checkRevoked = true)`.

**Success response** — `200 OK` (`SessionStatusResponse`)

```json
{
  "tokensValidAfter": 1798000000,
  "disabled": false
}
```

| Field | Type | Notes |
|---|---|---|
| `tokensValidAfter` | number | Epoch seconds. Tokens whose `auth_time` is earlier are revoked |
| `disabled` | boolean | `true` → every token of the user is revoked |

**Error responses**

| Status | Code | When |
|---|---|---|
| 404 | `USER_NOT_FOUND` | Firebase has no user with this id. The gateway rejects the token with `401 TOKEN_REVOKED` |
| 503 | `DOWNSTREAM_UNAVAILABLE` | Firebase Auth unreachable. The gateway accepts the signed token (fail‑open) |

**curl example**

```bash
curl -s http://localhost:8081/internal/auth/users/3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22/session-status \
  -H 'X-Correlation-Id: 7a8b9c0d-1e2f-4a3b-8c4d-5e6f7a8b9c0d' | jq .
```
