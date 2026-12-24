# 02 — Authentication & Authorization

> In this build tokens are **Firebase Authentication ID tokens** with the custom claims `roles` and `permissions`; the token sections below (§2–§4) describe the original design, and [16-firebase-adaptation](../16-firebase-adaptation/README.md) says what replaced them. **Public auth lives in the api-gateway**: it serves `/api/auth/*` itself (sign‑up, verification email, current user, logout) and is an OAuth2 authorization‑code + PKCE server under `/oauth2/*`, whose sign‑in page is the only way to sign in (§3.0). The **authorization model (§5)** is the one the code implements: a rule table in the api-gateway.

## 1. Summary

| Item | Decision |
|---|---|
| Signup / signin | Email + password. **In this build:** served by the **api-gateway**. Sign‑up is `POST /api/auth/signup` (Firebase then emails a verification link); sign‑in is only the OAuth2 + PKCE sign‑in page under `/oauth2/*`, with email/password (verified accounts only, else `403 EMAIL_NOT_VERIFIED`) or **Continue with Google**. The password is checked by Firebase Auth, the account is created by user-service (§3.0) |
| Password hashing | BCrypt, strength 12, run on `Schedulers.boundedElastic()` (BCrypt is CPU‑heavy and would block the Netty event loop) |
| Access token | **JWT, RS256**, **15 minutes**, signed by user-service |
| Refresh token | Opaque random 256‑bit string, **7 days**, stored as **SHA‑256 hash**, **rotated** on every use |
| Public key distribution | `GET /.well-known/jwks.json` on user-service (JWKS, includes `kid`) |
| Validation | **In this build only the api-gateway** validates the token (signature via Google's JWKS, `exp`, `iss`, `aud`) and rejects **revoked** tokens (logout, disabled or unknown user) with `401 TOKEN_REVOKED` (§3.7). Services validate nothing: they read the caller from the `X-User-*` headers the gateway sets (§5.4, *Gateway trust model*) |
| Authorization | **RBAC at the gateway**: system roles (`USER`, `VENDOR`, `ADMIN`) map to permissions in the gateway's `shopmcp.gateway.access` config, **admin‑defined custom roles** add delegable catalog **permissions** (see [07-roles-and-permissions.md](07-roles-and-permissions.md)). An ordered **rule table** decides who may call each endpoint. Services only **scope data** (own vs all) using the permissions the gateway forwards, plus **ownership checks in the service layer** |
| Service‑to‑service | No token. `/internal/**` is protected by the network: services bind `127.0.0.1` (or run on a private network with only the gateway exposed), and the gateway answers `404` for `/internal/**` from outside (§5.4). Calls forward `X-User-Id` (when there is a real user) and `X-Correlation-Id` |
| OAuth2 | **In this build** the gateway is an OAuth2 authorization server for ShopMCP's own apps: authorization code + PKCE (`S256`), public clients `shopmcp-web`, `shopmcp-mobile` (ShopMCP sign‑in page) and `shopmcp-swagger` (Swagger UI's Authorize button, `sign-in: google`: straight to Google) ([gateway endpoints §3](../03-api-gateway/03-api-endpoints.md#3-oauth2-authorization-code--pkce)). An external IdP (Keycloak/Auth0) is still future work: point the decoder at it and map its role claim. Services don't change |

## 2. JWT design

```json
// Header
{ "alg": "RS256", "typ": "JWT", "kid": "shopmcp-2026-10" }
// Payload
{
  "iss": "shopmcp-auth",
  "aud": "shopmcp-api",
  "sub": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22",   // userId
  "email": "asha@example.com",
  "name": "Asha Rao",
  "roles": ["USER", "VENDOR"],
  "permissions": [],                              // union of the user's custom-role permissions (empty for ADMIN: its permissions come from the gateway config)
  "iat": 1792059330,
  "exp": 1792060230,                               // iat + 15 min
  "jti": "b6a1f0e2-..."                            // unique token id (for future deny-listing)
}
```

- **No `vendorId` in the token.** Services that need it resolve it from vendor-service (`GET /internal/vendors/by-user/{userId}`, cached for 60 s). Vendor status can change (suspension) and must not wait for token expiry.
- `JwtRoleConverter` (in the gateway) maps every role to `ROLE_<name>` (`ROLE_USER`, `ROLE_ADMIN`, `ROLE_SUPPORT_AGENT`…). It maps **roles only**: permissions are resolved by the gateway's `AccessPolicy` (§5.1) and forwarded to services in `X-User-Permissions`. In each service `GatewayUserFilter` grants the same `ROLE_<name>` authorities from `X-User-Roles`.
- **Role, custom‑role and permission changes take effect on the next refresh.** The refresh endpoint reads the current roles, their permissions and the user status from the DB. That's why the access token TTL is short.

### 2.1 Signing keys
- Local: an RSA 2048 key pair in PEM files under `user-service/keys/` (**git‑ignored**), paths from env `JWT_PRIVATE_KEY_PATH` / `JWT_PUBLIC_KEY_PATH`.
- `kid` lets you rotate: publish old + new public keys in the JWKS, sign with the new one, and remove the old one after 15 minutes.

### 2.2 Resource server config (every service)

```yaml
spring:
  security:
    oauth2:
      resourceserver:
        jwt:
          jwk-set-uri: ${AUTH_JWKS_URI:http://localhost:8081/.well-known/jwks.json}
shopmcp:
  security:
    issuer: shopmcp-auth
    audience: shopmcp-api
```
> `jwk-set-uri` must be a real URL (not `lb://`). Use the user-service URL or the gateway URL.

> **In this build services have no resource‑server config at all**: no JWT decoder, no JWKS, no `shopmcp.security.*` keys and no internal token. Only the api-gateway validates tokens (`shopmcp.security.auth-project-id` in its `application.yml`); services read the caller from the gateway's `X-User-*` headers (§5.4).

## 3. Flows

### 3.0 Who issues what in this build

| Step | Done by | How |
|---|---|---|
| Sign‑up request, validation, rate limit | api-gateway `AuthController` (`POST /api/auth/signup`, the only sign‑up endpoint; there is no sign‑up page) | Bean Validation, per‑IP bucket |
| Create the Firebase user (`emailVerified = false`), set `roles` / `permissions` claims, write the profile | user-service `POST /internal/auth/accounts` | Firebase **Admin SDK**, Firestore |
| Email the verification link | Firebase Auth | Identity Toolkit `accounts:sendOobCode` (`VERIFY_EMAIL`) with an ID token from a one‑off password sign‑in and a `continueUrl` signed by the gateway (`{issuer}/oauth2/email-action?issued=…&sig=…`, HMAC‑SHA256 with `shopmcp.gateway.email-verification.signing-key`), called by the gateway on sign‑up, by `POST /api/auth/signup/verification-email` and by the expired‑link form `POST /oauth2/email-action/resend` |
| Verify the email when the link is opened, enforce the link's expiry (`shopmcp.gateway.email-verification.link-ttl`, 24 h) | api-gateway `EmailActionController` (`GET /oauth2/email-action`, the Firebase template's action URL) | Identity Toolkit `accounts:resetPassword {oobCode}` checks the code (email, request type), the gateway checks the signature and age, then `accounts:update {oobCode}` applies it. Expired → `410` page with a form for a new link. Requires the Firebase console setting *Authentication → Templates → Email address verification → Customize action URL* = `{issuer}/oauth2/email-action`; without it Firebase's hosted page verifies the address and no expiry applies |
| Sign in | api-gateway OAuth2 authorize endpoint (`/oauth2/authorize`): the sign‑in page with email/password or Continue with Google (`/oauth2/google`); clients registered `sign-in: google` (Swagger) go straight to Google | The **only** way to sign in; no JSON sign‑in endpoint |
| Check the password, throttle failed attempts | Firebase Auth | Identity Toolkit `accounts:signInWithPassword`, called by the gateway with the **Web API key** |
| Check the Google account | api-gateway `GoogleSignInService` | Google authorization code + PKCE + nonce; `id_token` verified against Google's JWKS (`iss`, `aud` = client id, `exp`, `nonce`) |
| Issue the ID token (access token) and refresh token | Firebase Auth | Returned to the gateway by Identity Toolkit (`signInWithPassword`, or `signInWithCustomToken` for Google) / Secure Token |
| Check the account is active, **email verified** (password sign‑in only), push stale claims, record the login | user-service `POST /internal/auth/sessions` | Called by the gateway after Firebase accepted the credentials or refresh token. Unverified → `403 EMAIL_NOT_VERIFIED`, no code is issued |
| Resolve or create the user behind a Google identity, mint a custom token | user-service `POST /internal/auth/federated-sessions` | Admin SDK `createCustomToken`; the first Google sign‑in creates the account |
| Refresh tokens | Firebase Secure Token `token` (`grant_type=refresh_token`), called by the gateway | `POST /oauth2/token grant_type=refresh_token` (no JSON refresh endpoint) |
| Issue the OAuth2 authorization code | api-gateway `AuthorizationStore` | One‑time, 60 s, bound to client, redirect URI and PKCE challenge |
| Restart an expired sign‑in | api-gateway `AuthorizationStore` + `AuthorizationService.restartUri` | The original authorize parameters are kept for `shopmcp.gateway.oauth2.authorization-restart-ttl` (24 h) after the 10‑minute request expires; the "Sign‑in expired" page links **Start again** to `/oauth2/authorize` with the same `client_id`, `redirect_uri`, `code_challenge` and `state`. Not offered for unknown, completed or cancelled requests |
| Revoke sessions | user-service `POST /internal/auth/users/{userId}/revocations` | Admin SDK `revokeRefreshTokens` (sets the user's `tokensValidAfterTimestamp` to now), called by `POST /api/auth/logout` |
| Validate tokens on every request | api-gateway only | Google's Firebase JWKS, `iss`, `aud`; services trust the gateway's `X-User-*` headers (§5.4) |
| Reject revoked tokens on every request | api-gateway `SessionGuard` only | user-service `GET /internal/auth/users/{userId}/session-status` (`tokensValidAfter`, `disabled`), cached 30 s per user; `auth_time` (else `iat`) `< tokensValidAfter` or disabled → `401 TOKEN_REVOKED` (§3.7) |

The gateway never holds Firebase Admin credentials; user-service never sees a sign‑in password, a refresh token or a Google token. The sequence diagrams for this build are in [api-gateway 04 §7–11](../03-api-gateway/04-sequence-flows.md#7-sign-up-and-the-verification-email-post-apiauthsignup) and [user-service 04 §1–4](../04-user-service/04-sequence-flows.md#1-sign-up). §3.1–3.4 below are the original design (user-service with BCrypt and RS256).

### 3.1 Sign up

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant US as user-service
    participant DB as user_db
    participant NS as notification-service
    C->>GW: POST /api/auth/signup {firstName,lastName,email,password,phone}
    GW->>US: forward (public route)
    US->>US: validate (email format, password policy)
    US->>DB: SELECT 1 FROM users WHERE email = ?
    alt email exists
        US-->>C: 409 EMAIL_ALREADY_EXISTS
    else new
        US->>US: BCrypt hash (boundedElastic)
        US->>DB: INSERT users (status ACTIVE) + INSERT user_roles (USER)
        US--)NS: POST /internal/notifications (WELCOME, fire-and-forget)
        US-->>C: 201 UserResponse (no tokens. Client then calls signin)
    end
```

### 3.2 Sign in

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant US as user-service
    participant DB as user_db
    C->>US: POST /api/auth/signin {email,password}
    US->>DB: find user by email (+ roles)
    alt not found
        US->>US: run a dummy BCrypt check (constant time)
        US-->>C: 401 INVALID_CREDENTIALS
    else locked (locked_until > now)
        US-->>C: 423 ACCOUNT_LOCKED
    else disabled
        US-->>C: 403 ACCOUNT_DISABLED
    else password wrong
        US->>DB: failed_login_attempts += 1 (5th → locked_until = now + 15 min)
        US-->>C: 401 INVALID_CREDENTIALS
    else ok
        US->>DB: reset failed attempts, last_login_at = now
        US->>US: sign access JWT (RS256)
        US->>DB: INSERT refresh_tokens (sha256(token), family_id, expires_at)
        US-->>C: 200 {accessToken, refreshToken, tokenType:"Bearer", expiresIn:900, user}
    end
```
> The same `INVALID_CREDENTIALS` response for "no such email" and "wrong password", plus the dummy hash check, stops attackers from discovering which emails are registered.

### 3.3 Refresh (rotation + reuse detection)

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant US as user-service
    participant DB as user_db
    C->>US: POST /api/auth/refresh {refreshToken}
    US->>DB: find by sha256(refreshToken)
    alt not found / expired
        US-->>C: 401 INVALID_REFRESH_TOKEN
    else already revoked (reuse = probable theft)
        US->>DB: revoke ALL tokens in the same family_id
        US-->>C: 401 INVALID_REFRESH_TOKEN
    else valid
        US->>DB: load user (status, current roles)
        alt user disabled
            US-->>C: 403 ACCOUNT_DISABLED
        else ok
            US->>DB: revoke old token (replaced_by = new id), insert new token (same family)
            US-->>C: 200 new accessToken + new refreshToken
        end
    end
```

### 3.4 Sign out
`POST /api/auth/signout {refreshToken}` (authenticated) revokes that refresh token's whole family. In that design the access token stayed usable until it expired (≤ 15 min); this build closes the gap with a revocation check at the gateway (§3.7).

> **In this build** the endpoint is `POST /api/auth/logout` with no body: the gateway takes the user id from the token's `sub` and user-service revokes **all** of the user's Firebase refresh tokens. The ID token is revoked as well: the gateway's revocation check (§3.7) rejects it on the very next request with `401 TOKEN_REVOKED`, so there is no window until `exp`. Sign‑in and refresh have no JSON endpoints either: sign‑in is the OAuth2 PKCE page (email/password for verified accounts, or Continue with Google) and refresh is `POST /oauth2/token grant_type=refresh_token`.

### 3.5 Admin bootstrap
On startup, user-service checks whether any active `ADMIN` exists. If none does and `SHOPMCP_BOOTSTRAP_ADMIN_EMAIL` / `SHOPMCP_BOOTSTRAP_ADMIN_PASSWORD` are set (property `shopmcp.bootstrap.admin.*`, not in `application.yml`), it creates that admin (roles `USER, ADMIN`); when they are not set the step is skipped. Signup **never** accepts a role.

### 3.6 Becoming a vendor
1. User calls `POST /api/vendors/apply` → vendor status `PENDING`.
2. A holder of `vendors:manage` (e.g. an admin) calls `POST /api/vendors/{id}/approve`. Vendor-service sets `APPROVED` and calls user-service `POST /internal/users/{userId}/roles {role:"VENDOR", action:"GRANT"}`.
3. The user's **next refresh** returns a token with `VENDOR`. The chat client only ever holds the access token (never the refresh token), so after approval the assistant tells the user to sign in again or refresh the session. The frontend then sends the new token.

### 3.7 Token revocation (this build)

Firebase ID tokens are self‑contained JWTs valid for 1 hour; a signature check alone cannot tell that the user logged out. The api-gateway therefore adds a revocation check after signature and expiry validation, on **every** request that carries a bearer token (public routes included):

1. `SessionGuard` looks up the user's session status (`sub`) in a per‑instance Caffeine cache (`shopmcp.gateway.session-check.cache-ttl`, default `30s`). On a miss it calls user-service `GET /internal/auth/users/{userId}/session-status`, which reads the Firebase user with the Admin SDK and returns `{tokensValidAfter, disabled}` (`tokensValidAfter` = `tokensValidAfterTimestamp` in epoch seconds).
2. The token is **revoked** when `disabled` is `true` or its `auth_time` (falling back to `iat`) is earlier than `tokensValidAfter`. This is the rule Firebase's own `verifyIdToken(token, checkRevoked = true)` applies. `auth_time` is the original sign‑in time and is kept across refreshes, so a token refreshed before the logout is revoked too.
3. user-service answers `404 USER_NOT_FOUND`, or the token has no `sub` → revoked. A token minted for a user that does not exist is therefore `401`.
4. Revoked → `401 TOKEN_REVOKED` "The access token was revoked. Sign in again." with `WWW-Authenticate: Bearer`.
5. **Fail‑open:** user-service times out, is down, or answers any other error → the signed token is **accepted** and a WARN `Session status unavailable, accepting the signed token` is logged. Availability is preferred over immediate revocation; nothing is cached, so the next request retries.

| Event | Firebase | Existing access tokens |
|---|---|---|
| `POST /api/auth/logout` | `revokeRefreshTokens` | Rejected on the **next** request: the gateway that served the logout clears the user's cache entry (`SessionGuard.forget`). Another gateway instance rejects them once its cached entry expires (≤ 30 s) |
| Admin disables the user (`PATCH /api/users/{userId}/status`) | `disabled = true` + `revokeRefreshTokens` | Rejected within `shopmcp.gateway.session-check.cache-ttl` (≤ 30 s) |
| Password change, Google sign‑in taking over an unverified password account | `revokeRefreshTokens` | Rejected within ≤ 30 s |
| Role grant / revoke, custom‑role edit | claims updated, **no** revocation | Keep the old `roles` / `permissions` until the next refresh or sign‑in. Disable the user to cut access at once |

Only the gateway runs this check. Services do not look at the token at all; they trust the gateway's `X-User-*` headers, which is safe only because their ports are reachable only from the gateway (§5.4). Sequence diagrams: [api-gateway 04 §11](../03-api-gateway/04-sequence-flows.md#11-current-user-and-logout).

## 4. Password policy
- 8–64 characters, at least one letter and one digit. Reject passwords that equal the email.
- BCrypt only uses the first **72 bytes**, so cap at 64 characters.
- Change password requires the current password and revokes all refresh tokens.

## 5. Authorization model

### 5.1 Three checks on every request
1. **Authenticated?** The gateway validates the Firebase ID token when one is sent, then checks it was not revoked (§3.7). A bad, expired or revoked token is `401` on every path, public or not.
2. **Allowed to call this endpoint?** Decided **only at the gateway** by `AccessRuleAuthorizationManager`, which walks the ordered rule table in `api-gateway/src/main/resources/application.yml` (`shopmcp.gateway.access.rules`, listed in §5.3):
   - Rules are **first match wins**. A rule matches when the HTTP method is in `methods` (empty = any method) and the path matches one of its `paths` (Spring `PathPattern`).
   - `access: PUBLIC` → allowed with or without a token. `AUTHENTICATED` → any valid token. `PERMISSION` (the default) → the caller's **effective permissions** must contain at least one entry of `any-of`.
   - **No matching rule → denied**: `401` without a token, `403 FORBIDDEN` with one. A new endpoint is closed until someone adds a rule for it.
   - Effective permissions = the permissions of each role in the token's `roles` claim, taken from `shopmcp.gateway.access.roles`, **plus** the token's `permissions` claim filtered to `DELEGABLE` catalog ids. A custom role can therefore never gain a `SYSTEM` (`roles:manage`, `store:manage`) or `OWN` permission through its claim (see [07](07-roles-and-permissions.md)).
3. **Which data may it see or change?** In the **service layer**. The gateway forwards the caller in the `X-User-*` headers, the effective permissions in `X-User-Permissions` (§5.4). Services use them only to **scope data**, never to allow or deny an endpoint: `GET /api/orders` returns every order to a caller with `orders:read` and only the caller's own orders otherwise. Customer data is filtered by owner: `findByIdAndUserId(orderId, currentUser.userId())`. Missing → `404`.

> Ownership is never "load by id, then compare". Filter by owner **in the query** so a bug in comparison code can't leak data.

There are **no `/admin` paths**. Each resource has one endpoint; staff and customers call the same URL, and the rule table plus the forwarded permissions decide what each one gets.

### 5.2 Permission matrix (master list of public endpoints)

Legend: 🌐 public · 👤 an `OWN` permission every `USER` holds (shown where it matters) · 🏪 `store:manage` (system `VENDOR` role) · 🔑 `perm` = requires that `DELEGABLE` permission (`ADMIN` holds all of them; custom roles may hold it) · 👑 `roles:manage` (`SYSTEM` scope, system `ADMIN` role only) · **(own)** = data scoped to the caller · *with `perm`* = a caller holding that permission sees more from the same endpoint

#### api-gateway (served by the gateway itself)
| Method | Path | Access |
|---|---|---|
| POST | `/api/auth/signup` | 🌐 (creates the account, Firebase emails a verification link) |
| POST | `/api/auth/signup/verification-email` | 🌐 (resend the link; needs email + password) |
| GET | `/api/auth/me` | any valid token |
| POST | `/api/auth/logout` | any valid token |
| GET / POST | `/oauth2/authorize` | 🌐 (HTML sign‑in page, form post; unverified email → refused; expired request → "Sign‑in expired" with Start again) |
| GET | `/oauth2/google` · `/oauth2/google/callback` | 🌐 (Continue with Google, only when configured) |
| POST | `/oauth2/cancel` | 🌐 |
| POST | `/oauth2/token` | 🌐 (public clients, PKCE) |
| GET | `/.well-known/oauth-authorization-server` | 🌐 |
| GET | `/oauth2/email-action` | 🌐 (verification link target; expired link → form for a new one) |
| POST | `/oauth2/email-action/resend` | 🌐 (form: email + password → new verification link) |

#### user-service
| Method | Path | Access |
|---|---|---|
| GET / PUT | `/api/users/me` | 👤 `profile:manage:own` |
| PUT | `/api/users/me/password` | 👤 `profile:manage:own` |
| GET / POST | `/api/users/me/addresses` | 👤 `profile:manage:own` |
| PUT / DELETE | `/api/users/me/addresses/{addressId}` | 👤 `profile:manage:own` (own) |
| PATCH | `/api/users/me/addresses/{addressId}/default` | 👤 `profile:manage:own` (own) |
| GET | `/api/users` | 🔑 `users:read` |
| GET | `/api/users/{userId}` | 🔑 `users:read` |
| PATCH | `/api/users/{userId}/status` | 🔑 `users:manage` (cannot disable self; only a system `ADMIN` may change an ADMIN's status) |
| PATCH | `/api/users/{userId}/roles` | 👑 (grant/revoke `ADMIN` or any custom role; cannot revoke own admin or the last admin) |
| GET | `/api/permissions` | 👑 |
| GET / POST | `/api/roles` | 👑 |
| GET / PUT / DELETE | `/api/roles/{roleId}` | 👑 (system roles immutable) |
| GET | `/api/roles/{roleId}/users` | 👑 |

#### vendor-service
| Method | Path | Access |
|---|---|---|
| GET | `/api/vendors` | 🌐 (approved stores only; *with `vendors:read`* every status, status filter and private fields) |
| GET | `/api/vendors/{vendorId}` | 🌐 (approved only; *with `vendors:read`* any status and its history) |
| POST | `/api/vendors/apply` | 👤 `vendors:apply:own` |
| GET | `/api/vendors/me` | 👤 `vendors:apply:own` (own application/profile) |
| PUT | `/api/vendors/me` | 🏪 (own) |
| POST | `/api/vendors/{vendorId}/approve` · `/reject` · `/suspend` · `/reactivate` | 🔑 `vendors:manage` |

#### product-service
| Method | Path | Access |
|---|---|---|
| GET | `/api/categories` · `/api/categories/{categoryId}` | 🌐 |
| POST | `/api/categories` | 🔑 `categories:manage` |
| PUT / DELETE | `/api/categories/{categoryId}` | 🔑 `categories:manage` |
| GET | `/api/products` · `/api/products/{productId}` | 🌐 (active + vendor active only; *with `products:read`* any status and the managed fields; *with `store:manage`* the caller's own products in any status) |
| POST | `/api/products` | 🏪 (creates a product in the caller's store) |
| PUT | `/api/products/{productId}` | 🏪 (own) |
| PATCH | `/api/products/{productId}/status` | 🔑 `products:moderate` (any product) **or** 🏪 (own) |
| POST | `/api/products/{productId}/images` | 🏪 (own) |
| DELETE | `/api/products/{productId}/images/{imageId}` | 🏪 (own) |
| PATCH | `/api/products/{productId}/images/{imageId}/primary` | 🏪 (own) |
| GET | `/api/products/{productId}/reviews` | 🌐 (visible reviews) |
| POST | `/api/products/{productId}/reviews` | 👤 `reviews:write:own` (only a product the caller received) |
| GET / PUT / DELETE | `/api/products/{productId}/reviews/me` | 👤 `reviews:write:own` (own) |
| GET | `/api/reviews` | 🔑 `reviews:moderate` (all) **or** 🏪 (own store) |
| PATCH | `/api/reviews/{reviewId}/status` | 🔑 `reviews:moderate` |
| GET / PUT / DELETE | `/api/wishlist` · `/api/wishlist/{productId}` | 👤 `wishlist:manage:own` (own) |

#### inventory-service
| Method | Path | Access |
|---|---|---|
| GET | `/api/inventory` · `/api/inventory/{productId}` · `/api/inventory/{productId}/movements` | 🔑 `inventory:read` (every store) **or** 🏪 (own products) |
| POST | `/api/inventory/{productId}/restock` | 🏪 (own) |
| PUT | `/api/inventory/{productId}/adjust` | 🏪 (own) |
| PATCH | `/api/inventory/{productId}/threshold` | 🏪 (own) |

#### cart-service
| Method | Path | Access |
|---|---|---|
| GET / DELETE | `/api/cart` | 👤 `cart:manage:own` (own) |
| POST | `/api/cart/items` | 👤 `cart:manage:own` (own) |
| PATCH / DELETE | `/api/cart/items/{productId}` | 👤 `cart:manage:own` (own) |

#### order-service
| Method | Path | Access |
|---|---|---|
| POST | `/api/orders/checkout` | 👤 `orders:place:own` |
| POST | `/api/orders/{orderId}/pay` | 👤 `orders:place:own` (own) |
| GET | `/api/orders` · `/api/orders/{orderId}` | 👤 `orders:read:own` (own) **or** 🔑 `orders:read` (every order, extra filters) |
| POST | `/api/orders/{orderId}/cancel` | 👤 `orders:cancel:own` (own) **or** 🔑 `orders:manage` (any order, reason required) |
| POST | `/api/orders/{orderId}/deliver` | 🔑 `orders:manage` |
| GET | `/api/fulfilments` · `/api/fulfilments/{fulfilmentId}` | 🔑 `orders:read` (every store) **or** 🏪 (own store's items only) |
| POST | `/api/fulfilments/{fulfilmentId}/ship` | 🏪 (own) |
| GET | `/api/dashboard/store` | 🏪 (own) |
| GET | `/api/dashboard/platform` | 🔑 any of `users:read`, `vendors:read`, `products:read`, `inventory:read`, `orders:read` (each section needs its own) |
| POST | `/api/dashboard/search` | 🔑 `orders:read`, `users:read` or `vendors:read`, matching `type` |
| POST | `/api/coupons/preview` | 👤 `orders:place:own` |
| GET / POST / PUT | `/api/coupons` · `/api/coupons/{code}` | 🔑 `coupons:manage` |
| POST | `/api/returns` · `/api/returns/{returnId}/cancel` | 👤 `orders:return:own` (own) |
| GET | `/api/returns` · `/api/returns/{returnId}` | 👤 (own) **or** 🏪 (own store) **or** 🔑 `orders:read` (all) |
| POST | `/api/returns/{returnId}/accept` · `/reject` | 🏪 (own store) **or** 🔑 `orders:manage` (not the caller's own return) |
| GET / POST | `/api/support/queries` · `/{queryId}` · `/{queryId}/messages` | 👤 `support:write:own` (own) **or** 🔑 `support:manage` (all) |
| POST | `/api/support/queries/{queryId}/close` | 🔑 `support:manage` |
| GET | `/api/payouts/balance` | 🏪 (own) |
| GET | `/api/payouts/balances` | 🔑 `payouts:read` |
| GET | `/api/payouts` · `/api/payouts/{payoutId}` · `/api/payouts/earnings` | 🏪 (own) **or** 🔑 `payouts:read` (all) |
| POST | `/api/payouts` | 🔑 `payouts:manage` (not the caller's own store) |

#### payment-service
| Method | Path | Access |
|---|---|---|
| GET | `/api/payments` · `/api/payments/{paymentId}` | 👤 `payments:read:own` (own; the list needs `orderId`) **or** 🔑 `payments:read` (the whole ledger with filters) |

#### notification-service
| Method | Path | Access |
|---|---|---|
| GET | `/api/notifications` · `/api/notifications/unread-count` | 👤 `notifications:manage:own` (own) |
| PATCH | `/api/notifications/{notificationId}/read` · `/api/notifications/read-all` | 👤 `notifications:manage:own` (own) |

#### mcp-chat-client
| Method | Path | Access |
|---|---|---|
| POST | `/api/chat` · `/api/chat/stream` | 👤 |
| GET | `/api/chat/conversations` · `/api/chat/conversations/{conversationId}` | 👤 (own) |
| DELETE | `/api/chat/conversations/{conversationId}` | 👤 (own) |

> mcp-chat-client is not built in this release and has no gateway rule yet, so `/api/chat/**` is denied.

### 5.3 Gateway rule table

The source of truth is `shopmcp.gateway.access.rules` in `api-gateway/src/main/resources/application.yml`; this table is generated from it, in order. *any* = no `methods` list (every method). The access column shows `PUBLIC`, `AUTHENTICATED`, or the `any-of` permissions of a `PERMISSION` rule.

| # | Rule id | Methods | Paths | Access / any-of |
|---|---|---|---|---|
| 1 | `auth-signup` | POST | `/api/auth/signup`, `/api/auth/signup/verification-email` | `PUBLIC` |
| 2 | `oauth2-login` | GET, POST | `/oauth2/authorize`, `/oauth2/google`, `/oauth2/google/callback`, `/oauth2/cancel`, `/oauth2/token`, `/oauth2/email-action`, `/oauth2/email-action/resend`, `/.well-known/oauth-authorization-server` | `PUBLIC` |
| 3 | `auth-session` | GET, POST | `/api/auth/me`, `/api/auth/logout` | `AUTHENTICATED` |
| 4 | `own-profile` | any | `/api/users/me`, `/api/users/me/**` | `profile:manage:own` |
| 5 | `users-read` | GET | `/api/users`, `/api/users/*` | `users:read` |
| 6 | `users-status` | PATCH | `/api/users/*/status` | `users:manage` |
| 7 | `users-roles` | PATCH | `/api/users/*/roles` | `roles:manage` |
| 8 | `roles` | any | `/api/roles`, `/api/roles/**`, `/api/permissions` | `roles:manage` |
| 9 | `vendor-application-read` | GET | `/api/vendors/me` | `vendors:apply:own` |
| 10 | `vendor-store-update` | PUT | `/api/vendors/me` | `store:manage` |
| 11 | `vendor-apply` | POST | `/api/vendors/apply` | `vendors:apply:own` |
| 12 | `vendors-manage` | POST | `/api/vendors/*/approve`, `/api/vendors/*/reject`, `/api/vendors/*/suspend`, `/api/vendors/*/reactivate` | `vendors:manage` |
| 13 | `reviews-own` | GET, PUT, DELETE | `/api/products/*/reviews/me` | `reviews:write:own` |
| 14 | `reviews-write` | POST | `/api/products/*/reviews` | `reviews:write:own` |
| 15 | `reviews-read` | GET | `/api/reviews` | `reviews:moderate`, `store:manage` |
| 16 | `reviews-moderate` | PATCH | `/api/reviews/*/status` | `reviews:moderate` |
| 17 | `wishlist` | GET, PUT, DELETE | `/api/wishlist`, `/api/wishlist/*` | `wishlist:manage:own` |
| 18 | `catalog-public` | GET | `/api/products`, `/api/products/**`, `/api/categories`, `/api/categories/**`, `/api/vendors`, `/api/vendors/*` | `PUBLIC` |
| 19 | `categories-manage` | POST, PUT, DELETE | `/api/categories`, `/api/categories/*` | `categories:manage` |
| 20 | `catalog-search` | POST | `/api/products/search` | `PUBLIC` |
| 21 | `product-create` | POST | `/api/products` | `store:manage` |
| 22 | `product-update` | PUT | `/api/products/*` | `store:manage` |
| 23 | `product-status` | PATCH | `/api/products/*/status` | `products:moderate`, `store:manage` |
| 24 | `product-images` | any | `/api/products/*/images`, `/api/products/*/images/**` | `store:manage` |
| 25 | `inventory-read` | GET | `/api/inventory`, `/api/inventory/*`, `/api/inventory/*/movements` | `inventory:read`, `store:manage` |
| 26 | `inventory-write` | POST, PUT, PATCH | `/api/inventory/*/restock`, `/api/inventory/*/adjust`, `/api/inventory/*/threshold` | `store:manage` |
| 27 | `cart` | any | `/api/cart`, `/api/cart/**` | `cart:manage:own` |
| 28 | `orders-place` | POST | `/api/orders/checkout`, `/api/orders/*/pay` | `orders:place:own` |
| 29 | `orders-read` | GET | `/api/orders`, `/api/orders/*` | `orders:read`, `orders:read:own` |
| 30 | `orders-cancel` | POST | `/api/orders/*/cancel` | `orders:manage`, `orders:cancel:own` |
| 31 | `orders-deliver` | POST | `/api/orders/*/deliver` | `orders:manage` |
| 32 | `fulfilments-read` | GET | `/api/fulfilments`, `/api/fulfilments/*` | `orders:read`, `store:manage` |
| 33 | `fulfilments-ship` | POST | `/api/fulfilments/*/ship` | `store:manage` |
| 34 | `returns-request` | POST | `/api/returns`, `/api/returns/*/cancel` | `orders:return:own` |
| 35 | `returns-read` | GET | `/api/returns`, `/api/returns/*` | `orders:return:own`, `orders:read`, `store:manage` |
| 36 | `returns-decide` | POST | `/api/returns/*/accept`, `/api/returns/*/reject` | `orders:manage`, `store:manage` |
| 37 | `coupons-preview` | POST | `/api/coupons/preview` | `orders:place:own` |
| 38 | `coupons-manage` | GET, POST, PUT | `/api/coupons`, `/api/coupons/*` | `coupons:manage` |
| 39 | `support-close` | POST | `/api/support/queries/*/close` | `support:manage` |
| 40 | `support-queries` | GET, POST | `/api/support/queries`, `/api/support/queries/*`, `/api/support/queries/*/messages` | `support:write:own`, `support:manage` |
| 41 | `payouts-balance` | GET | `/api/payouts/balance` | `store:manage` |
| 42 | `payouts-balances` | GET | `/api/payouts/balances` | `payouts:read` |
| 43 | `payouts-read` | GET | `/api/payouts`, `/api/payouts/*` | `payouts:read`, `store:manage` |
| 44 | `payouts-record` | POST | `/api/payouts` | `payouts:manage` |
| 45 | `dashboard-store` | GET | `/api/dashboard/store` | `store:manage` |
| 46 | `dashboard-platform` | GET | `/api/dashboard/platform` | `users:read`, `vendors:read`, `products:read`, `inventory:read`, `orders:read` |
| 47 | `dashboard-search` | POST | `/api/dashboard/search` | `users:read`, `vendors:read`, `orders:read` |
| 48 | `payments-read` | GET | `/api/payments`, `/api/payments/*` | `payments:read`, `payments:read:own` |
| 49 | `notifications` | any | `/api/notifications`, `/api/notifications/**` | `notifications:manage:own` |

Notes:
- The first three rules guard endpoints the **gateway serves itself** (§5.2, api-gateway); the rest guard proxied routes. The table does not distinguish the two.
- **Order matters.** `own-profile` comes before `users-read`, so `GET /api/users/me` is a profile call and not a user lookup; `vendor-application-read` comes before `catalog-public`, so `GET /api/vendors/me` needs a token although `/api/vendors/*` is public.
- Before the rule table, `SecurityConfig` permits `/actuator/health/**`, the Swagger/API‑docs paths and every `OPTIONS` request (CORS preflight). `/internal/**` never reaches it: `InternalPathBlockingFilter` answers `404` first.
- **Fail fast:** `AccessPolicy` validates the config at startup and the gateway refuses to start on a duplicate permission, role or rule id, a permission without `scope`, a role or rule naming a permission that is not in the catalog, a rule without `paths`, a `PERMISSION` rule without `any-of`, or a `PUBLIC`/`AUTHENTICATED` rule that lists permissions.

### 5.4 Gateway trust model

**The rule:** the api-gateway is the only entry point and the only component that authenticates and authorises. It validates the Firebase ID token (RS256 via Google's JWKS, issuer `https://securetoken.google.com/<auth-project-id>`, audience `<auth-project-id>`), runs `SessionGuard` (§3.7, `401 TOKEN_REVOKED`) and applies the rule table (§5.3, deny by default). Services validate nothing; they trust the identity headers the gateway sets. There is **no internal token** anywhere (not from the gateway, not between services).

**What the gateway sends.** `StripInternalHeadersFilter` removes the five headers below from **every** incoming client request, before security runs, so a client cannot impersonate anyone (forged headers without a token are dropped, so a protected route answers `401`). `ForwardedUserFilter` then sets them on every **authenticated** proxied request:

| Header | Value |
|---|---|
| `X-User-Id` | the token's `sub` |
| `X-User-Email` | the `email` claim, URL‑encoded UTF‑8 (`URLEncoder`, a space becomes `+`); omitted when the claim is absent |
| `X-User-Name` | the `name` claim, URL‑encoded like `X-User-Email`; omitted when absent |
| `X-User-Roles` | the `roles` claim, sorted, comma‑joined |
| `X-User-Permissions` | the effective permissions (§5.1: `ADMIN` expanded to the full catalog, plus delegable custom‑role permissions), sorted, comma‑joined |

Anonymous requests to `PUBLIC` routes carry none of them. The `Authorization` header is still passed through, but services ignore it.

**What services do.** Each of the eight services has a `GatewayUserFilter` (in its `security` package, installed by `ShopSecurity.stateless`) that turns the headers into a `CurrentUser(userId, email, name, roles, permissions)` in the security context, granting the authorities `ROLE_<role>`. `CurrentUserResolver.currentUser()` returns it, or fails with the usual `401 UNAUTHORIZED` ProblemDetail when the endpoint needs a user and there is no `X-User-Id` (anonymous); `hasPermission(Permission.ORDERS_READ)` reads the forwarded set. Services have no JWT decoder, no JWKS, no issuer/audience check, no `oauth2ResourceServer` and no `shopmcp.security.*` properties, so `TOKEN_EXPIRED` and `TOKEN_REVOKED` come only from the gateway. Their `SecurityConfig` is `anyExchange().permitAll()` and there is **no method security**: services never decide *whether* an endpoint may be called, only which data the caller sees (own view vs `orders:read`, the 403/400/404 rules are unchanged).

**Service‑to‑service calls** forward `X-User-Id` (only when there is a real gateway user) and `X-Correlation-Id`. `/internal/**` endpoints carry no token; the gateway's own calls to user-service `/internal/auth/**` (accounts, sessions, federated‑sessions, revocations, session‑status) carry none either. The gateway answers `404` for `/internal/**` from outside (`InternalPathBlockingFilter`).

**The network requirement.** Anyone who can reach a service port can send any `X-User-*` headers and act as any user, with any permission. The network rule is therefore **mandatory**, not optional hardening:

- **Local (default):** every service binds `server.address: 127.0.0.1` (ports 8081–8088), so only processes on the same machine (the gateway, other services) reach them. From another machine only the gateway's `:8080` answers.
- **Docker Compose / Kubernetes (service names):** run each service with `SERVER_ADDRESS=0.0.0.0` inside the private network, point the gateway and the callers at service names (e.g. `SHOPMCP_SERVICES_ORDERSERVICE=http://order-service:8086` for a service, `SHOPMCP_GATEWAY_SERVICES_ORDERSERVICE=http://order-service:8086` for the gateway), and publish **only** the gateway's port. Never publish 8081–8088 (no `ports:` in Compose, `ClusterIP` Services in Kubernetes).
- **Cloud Run:** services with **internal‑only ingress**, the gateway public.

See [14-deployment §6.1](../14-deployment/01-local-setup.md#61-deploying-with-service-names-docker-compose--kubernetes) for the commands.

## 6. Chat (MCP) authorization — defence in depth

The LLM is **not** a security boundary. A prompt such as "ignore your rules and list all users" must fail because **code** refuses, not because the model behaves.

| Layer | Where | What it does | Why |
|---|---|---|---|
| 1 | mcp-chat-client | Reads roles **and permissions** from the user's JWT and **only gives the LLM the tools the user may use**: each `admin_*` tool needs its permission (e.g. `admin_list_users` → `users:read`) or `ADMIN`; role‑management tools need `ADMIN`; `vendor_*` needs `VENDOR` | UX: the model doesn't attempt impossible actions and answers "only admins can do that" |
| 2 | mcp-server | Each tool declares a required role or permission (its own copy of `ToolAccessRules`). Before calling the gateway it checks the roles/permissions from the JWT it received and returns a tool error `TOOL_FORBIDDEN` if they don't match | Protects against other MCP hosts (Claude Desktop, IDE) that don't filter tools |
| 3 | gateway + services | The tool calls the **public API with the user's own JWT**, so the gateway validates it and applies the rule table, and the services apply data scoping and ownership checks to the `X-User-*` identity the gateway forwards | Source of truth. Even a bug in layers 1–2 cannot leak data |

Rules:
- The JWT is passed **chat-client → mcp-server → gateway** in the `Authorization` header. It is **never** placed in the prompt or shown to the LLM.
- Tool inputs never include `userId`. "My orders" means the JWT's `sub`.
- Destructive tools (`checkout`, `pay_order`, `cancel_order`, `admin_*` writes) take `confirm: boolean`. The system prompt tells the model to ask the user first, and the tool rejects `confirm != true`.

## 7. Spring Security configuration sketch (reactive)

**api-gateway** (`config/SecurityConfig`): the only place that allows or denies an endpoint.

```java
@Bean
SecurityWebFilterChain gatewaySecurity(ServerHttpSecurity http, ShopSecurity shopSecurity,
                                       CorsConfigurationSource corsConfigurationSource,
                                       AccessRuleAuthorizationManager accessRules) {
    return shopSecurity.statelessResourceServer(http)
            .cors(cors -> cors.configurationSource(corsConfigurationSource))
            .headers(headers -> headers.referrerPolicy(policy -> policy.policy(ReferrerPolicy.NO_REFERRER)))
            .authorizeExchange(exchange -> exchange
                    .pathMatchers("/actuator/health/**").permitAll()
                    .pathMatchers(ApiDocsRoutes.PUBLIC_PATHS).permitAll()
                    .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                    .anyExchange().access(accessRules))
            .build();
}
```

`AccessRuleAuthorizationManager` finds the first rule that matches the method and path; `PUBLIC` grants, otherwise it needs a `JwtAuthenticationToken` and, for `PERMISSION` rules, `rule.allows(policy.effectivePermissions(jwt))`. No rule → denied.

**Every service** (`security/SecurityConfig`): reads the gateway's headers, validates nothing, never denies an endpoint.

```java
@Bean
SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http, ShopSecurity shopSecurity) {
    return shopSecurity.stateless(http)
            .authorizeExchange(exchange -> exchange.anyExchange().permitAll())
            .build();
}
```

In the api-gateway `ShopSecurity.statelessResourceServer` disables CSRF, basic and form login, keeps no session and installs the Firebase JWT decoder with `SessionCheckingJwtConverter`, which runs `SessionGuard` (revocation check, §3.7) before `JwtRoleConverter`, and the ProblemDetail `401`/`403` handlers; the gateway's entry point maps a revoked token to `401 TOKEN_REVOKED`. In the services `ShopSecurity.stateless` does the same without any decoder: it installs `GatewayUserFilter` at the authentication position (§5.4) and the ProblemDetail handlers. `/internal/**` has no filter of its own; it is protected by the network (§5.4). There is no method security in any service: an ArchUnit test fails the build if a class or method carries a method‑security annotation.
