# API Gateway — Endpoints & Edge Behaviour

The gateway does not define business endpoints. Every proxied `/api/**` endpoint is documented in its owning service folder. This file documents **what the gateway does** to each proxied request and the endpoints it **serves itself**: the account API (`/api/auth/*`: sign‑up, verification email, current user, logout), the OAuth2 authorization server with its sign‑in page and Continue with Google (`/oauth2/*`, `/.well-known/oauth-authorization-server`), the page the verification email links to (`/oauth2/email-action`) and operational endpoints. **Sign‑in has no JSON endpoint**: apps (and Swagger's Authorize button, Google only) use the OAuth2 PKCE flow of §3.

Base URL: `http://localhost:8080`. Swagger UI: http://localhost:8080/swagger-ui.html, document **api-gateway** (the first and default of 9). That document contains only `/api/auth/**` (`springdoc.paths-to-match`), under the tag **Authentication**. **Authorize** offers two schemes: `oauth2` (authorization code + PKCE with client `shopmcp-swagger`, description "Opens Google's account chooser. The first Google sign‑in creates your account."; the client is registered with `sign-in: google`, so `/oauth2/authorize` sends the browser straight to Google without the ShopMCP page, and Swagger keeps the token because `persist-authorization` is on) and `bearerAuth` (paste a Firebase ID token, e.g. one obtained for an email/password account through the web client's page).

## 1. Summary

| # | Method | Path | Access | Owner |
|---|---|---|---|---|
| 1 | POST | `/api/auth/signup` | 🌐 `auth-signup` | gateway → user-service `/internal/auth/accounts` → Firebase `accounts:signInWithPassword` + `accounts:sendOobCode` |
| 2 | POST | `/api/auth/signup/verification-email` | 🌐 `auth-signup` | gateway → Firebase `accounts:signInWithPassword` + `accounts:sendOobCode` |
| 3 | GET | `/api/auth/me` | any valid token, `auth-session` | gateway (token claims only, no downstream call) |
| 4 | POST | `/api/auth/logout` | any valid token, `auth-session` | gateway → user-service `/internal/auth/users/{userId}/revocations`; clears the gateway's session‑status cache for the user |
| 5 | GET | `/oauth2/authorize` | 🌐 `oauth2-login` | gateway (HTML sign‑in page) |
| 6 | POST | `/oauth2/authorize` | 🌐 `oauth2-login` | gateway (form → 302 with `code`) |
| 7 | GET | `/oauth2/google` | 🌐 `oauth2-login` | gateway (302 to Google) |
| 8 | GET | `/oauth2/google/callback` | 🌐 `oauth2-login` | gateway → Google token endpoint → user-service `/internal/auth/federated-sessions` → Firebase `accounts:signInWithCustomToken` (302 with `code`) |
| 9 | POST | `/oauth2/cancel` | 🌐 `oauth2-login` | gateway (form → 302 with `error=access_denied`) |
| 10 | POST | `/oauth2/token` | 🌐 `oauth2-login` | gateway (code or refresh token → tokens) |
| 11 | GET | `/.well-known/oauth-authorization-server` | 🌐 `oauth2-login` | gateway (RFC 8414 metadata) |
| 12 | GET | `/oauth2/email-action` | 🌐 `oauth2-login` | gateway → Firebase `accounts:resetPassword` (check the code) + `accounts:update` (apply it); HTML |
| 13 | POST | `/oauth2/email-action/resend` | 🌐 `oauth2-login` | gateway → Firebase `accounts:signInWithPassword` + `accounts:sendOobCode`; HTML |
| 14 | ANY | `/api/**` | per access rule (see [02 §5.3](../01-cross-cutting/02-authentication-authorization.md#53-gateway-rule-table)); no matching rule → denied | proxied to services |
| 15 | ANY | `/internal/**` | ❌ always 404 | gateway |
| 16 | GET | `/actuator/health`, `/actuator/health/{liveness,readiness}` | 🌐 | gateway |
| 17 | GET | `/swagger-ui.html`, `/v3/api-docs`, `/docs/<service>/v3/api-docs` | 🌐 | gateway (own doc) + proxied service docs |
| 18 | ANY | `/fallback/{service}` | internal forward only | gateway |

Rate limit: endpoints 1, 2, 4, 6, 8, 10 and 13 share a per‑IP bucket of `shopmcp.gateway.rate-limits.auth-per-minute` (10) requests a minute (`AuthRateLimitFilter`: every `POST /api/auth/**`, `POST /oauth2/authorize`, `POST /oauth2/token`, `POST /oauth2/email-action/resend` and the Google callback), `429 RATE_LIMITED` + `Retry-After` when empty. Endpoints 5, 7, 9, 11 and 12 use a per‑IP bucket of `shopmcp.gateway.rate-limits.user-per-minute` (120). `GET /api/auth/me` is not rate limited. The 429 is a JSON ProblemDetail, also on the HTML form endpoints.

> **Removed:** `POST /api/auth/signin`, `/api/auth/refresh`, `/api/auth/signout` and the HTML sign‑up page `GET/POST /oauth2/signup` no longer exist. Sign in on the OAuth2 page (§3.4, §3.5), refresh with `POST /oauth2/token grant_type=refresh_token` (§3.7), log out with `POST /api/auth/logout` (§2.4), sign up with `POST /api/auth/signup` (§2.1).
## 2. Account endpoints

`AuthController`, Swagger tag **Authentication**. The gateway calls Firebase's public REST APIs with the Web API key and user-service's internal auth endpoints, which carry no token and are reachable only on the private network ([user-service 03 §29–32](../04-user-service/03-api-endpoints.md#29-create-an-account)). Errors are RFC 9457 ProblemDetails. Emails are trimmed and lower‑cased before any call.

### 2.1 Sign up

| | |
|---|---|
| Method & path | `POST /api/auth/signup` |
| Access | 🌐 public (rule `auth-signup`), IP rate limit |
| Calls | user-service `POST /internal/auth/accounts`, then Firebase `POST {identity-toolkit-url}/v1/accounts:signInWithPassword?key=…` and `POST …/v1/accounts:sendOobCode?key=…` (`requestType: VERIFY_EMAIL`, signed `continueUrl`) |
| Idempotent | no (a repeat returns `409 EMAIL_ALREADY_EXISTS`) |

**Request body** (`SignupRequest`)

```json
{
  "firstName": "Asha",
  "lastName": "Rao",
  "email": "asha@example.com",
  "password": "Asha@2026",
  "phone": "+919876543210"
}
```

| Field | Type | Required | Gateway validation |
|---|---|---|---|
| `firstName` | string | yes | not blank, ≤ 50 |
| `lastName` | string | no | ≤ 50 |
| `email` | string | yes | valid email, ≤ 254 |
| `password` | string | yes | not blank, ≤ 128. The password policy (8–64 chars, a letter and a digit, not the email) is checked by user-service → `400 WEAK_PASSWORD` |
| `phone` | string | no | `^\+?[1-9]\d{9,14}$` |

**Processing**

1. Bean Validation.
2. user-service `POST /internal/auth/accounts` with the normalised email: creates the Firebase user (Admin SDK) with `emailVerified = false`, sets the claims `roles: [USER]`, `permissions: []`, writes the profile and sends the welcome notification.
3. The gateway signs in once with the new password (`accounts:signInWithPassword`) only to get an ID token, and calls `accounts:sendOobCode {requestType: "VERIFY_EMAIL", idToken, continueUrl}`, where `continueUrl` is `{issuer}/oauth2/email-action?issued=<epoch seconds>&sig=<HMAC‑SHA256>` (§2.5). **Firebase emails the verification link**; it works for `shopmcp.gateway.email-verification.link-ttl` (24 h). The tokens are discarded.
4. If step 3 fails for any reason (Firebase down, rate limited, missing Web API key), the account **still exists** and the response says `verificationEmailSent: false`; the user asks for a new link with §2.2.

**No tokens** are returned. The account cannot sign in with its password until the link is opened (`403 EMAIL_NOT_VERIFIED`, §3.4).

**Success** — `201 Created` (`SignupResponse`)

```json
{
  "userId": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22",
  "email": "asha@example.com",
  "emailVerified": false,
  "verificationEmailSent": true
}
```

| Field | Meaning |
|---|---|
| `userId` | The new user's id (the Firebase uid) |
| `email` | The normalised email |
| `emailVerified` | Always `false` on sign‑up |
| `verificationEmailSent` | `true` when Firebase accepted the `VERIFY_EMAIL` request; `false` when step 3 failed |

**Errors**

| Status | Code | From | When |
|---|---|---|---|
| 400 | `VALIDATION_FAILED` | gateway | Body constraints above (`errors[]` lists the fields) |
| 400 | `MALFORMED_REQUEST` | gateway | Body is not valid JSON |
| 400 | `WEAK_PASSWORD` | user-service (passed through) | Password policy not met |
| 409 | `EMAIL_ALREADY_EXISTS` | user-service (passed through) | Email already registered |
| 429 | `RATE_LIMITED` | gateway | IP bucket empty |
| 503 | `DOWNSTREAM_UNAVAILABLE` | gateway | user-service unreachable, `5xx` or `401` |
| 504 | `DOWNSTREAM_TIMEOUT` | gateway | user-service slower than `shopmcp.gateway.firebase-auth.timeout` |

Firebase errors in step 3 never fail the request; they only set `verificationEmailSent: false`.

```bash
curl -s -X POST http://localhost:8080/api/auth/signup \
  -H 'Content-Type: application/json' \
  -d '{"firstName":"Asha","lastName":"Rao","email":"asha@example.com","password":"Asha@2026","phone":"+919876543210"}' | jq .
```

### 2.2 Resend the verification email

| | |
|---|---|
| Method & path | `POST /api/auth/signup/verification-email` |
| Access | 🌐 public (rule `auth-signup`), IP rate limit |
| Calls | Firebase `accounts:signInWithPassword`, then `accounts:sendOobCode` (`VERIFY_EMAIL`, a newly signed `continueUrl`) |

**Request body** (`VerificationEmailRequest`)

```json
{ "email": "asha@example.com", "password": "Asha@2026" }
```

| Field | Rules |
|---|---|
| `email` | not blank, valid email, ≤ 254 |
| `password` | not blank, ≤ 128 |

The password is required because Firebase sends a verification email only for a signed‑in user (an ID token), and it stops anyone from mailing links to addresses they do not own. Firebase accepts the password of an unverified account; only the gateway's session check refuses it.

**Success** — `202 Accepted`, no body. Firebase emails a new link, valid for `shopmcp.gateway.email-verification.link-ttl` (24 h) from now. Older links keep their own send time. The HTML form on the expired‑link page (§2.5) does the same for browsers.

**Errors**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` / `MALFORMED_REQUEST` | Body constraints, invalid JSON |
| 401 | `INVALID_CREDENTIALS` | Firebase `INVALID_LOGIN_CREDENTIALS`, `EMAIL_NOT_FOUND`, `INVALID_PASSWORD`, `INVALID_EMAIL`, `MISSING_PASSWORD` |
| 403 | `ACCOUNT_DISABLED` | Firebase `USER_DISABLED` |
| 423 | `ACCOUNT_LOCKED` | Firebase `TOO_MANY_ATTEMPTS_TRY_LATER` on the password check |
| 429 | `RATE_LIMITED` | IP bucket empty, or Firebase `TOO_MANY_ATTEMPTS_TRY_LATER` on `sendOobCode` ("Too many verification emails were requested. Try again later.") |
| 502 | `IDENTITY_PROVIDER_ERROR` | Any other Firebase `4xx` (for example a missing or invalid `shopmcp.gateway.firebase-auth.api-key`) |
| 503 | `DOWNSTREAM_UNAVAILABLE` | Firebase unreachable or `5xx` |
| 504 | `DOWNSTREAM_TIMEOUT` | Firebase slower than `shopmcp.gateway.firebase-auth.timeout` |

```bash
curl -i -X POST http://localhost:8080/api/auth/signup/verification-email \
  -H 'Content-Type: application/json' \
  -d '{"email":"asha@example.com","password":"Asha@2026"}'
```

### 2.3 Current user

| | |
|---|---|
| Method & path | `GET /api/auth/me` |
| Access | any valid token (rule `auth-session`, `AUTHENTICATED`) |
| Calls | none: the answer is built from the validated token and the gateway's role config |

No parameters. In Swagger, **Authorize** first; the token is sent as `Authorization: Bearer …`.

**Success** — `200 OK` (`CurrentUserResponse`)

```json
{
  "userId": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22",
  "email": "asha@example.com",
  "name": "Asha Rao",
  "emailVerified": true,
  "roles": ["USER"],
  "permissions": [
    "cart:manage:own",
    "notifications:manage:own",
    "orders:cancel:own",
    "orders:place:own",
    "orders:read:own",
    "payments:read:own",
    "profile:manage:own",
    "vendors:apply:own"
  ]
}
```

| Field | Source |
|---|---|
| `userId` | token `sub` |
| `email`, `name` | token `email`, `name` claims (`name` is left out when the token has none) |
| `emailVerified` | token `email_verified` (`false` when missing) |
| `roles` | token `roles` claim, sorted |
| `permissions` | **effective** permissions, sorted: the permissions of the system roles from `shopmcp.gateway.access.roles` plus the delegable ids in the token's `permissions` claim (`AccessPolicy`) |

**Errors:** `401 UNAUTHORIZED` (no or bad token), `401 TOKEN_EXPIRED`, `401 TOKEN_REVOKED` (token from before a logout, disabled or unknown account; §4).

```bash
curl -s http://localhost:8080/api/auth/me -H "Authorization: Bearer $TOKEN" | jq .
```

### 2.4 Log out

| | |
|---|---|
| Method & path | `POST /api/auth/logout` |
| Access | any valid token (rule `auth-session`, `AUTHENTICATED`), IP rate limit |
| Calls | user-service `POST /internal/auth/users/{sub}/revocations` |

No body. The user id is the token's `sub`. user-service revokes **every** Firebase refresh token of the user, on every device: Firebase sets the user's `tokensValidAfterTimestamp` to now. The gateway then drops the user's entry from the `SessionGuard` cache (`SessionGuard.forget`).

**Success** — `204 No Content`. From then on:

- **Access tokens are rejected.** The next request with the same ID token (or any ID token of the user signed in before the logout, on any device) reloads the session status from user-service and gets `401 TOKEN_REVOKED` "The access token was revoked. Sign in again." On the gateway instance that served the logout this is immediate; another instance whose cache still holds the old status rejects it within `shopmcp.gateway.session-check.cache-ttl` (30 s).
- **Refresh tokens are rejected.** The next `POST /oauth2/token grant_type=refresh_token` with an old refresh token fails with `invalid_grant`.
- The client must sign in again (`/oauth2/authorize`). A new sign‑in has a newer `auth_time`, so its tokens pass.

If user-service is unavailable when the logout is sent, the logout fails with `503`/`504` and nothing is revoked. If it is unavailable later, when a request with the old token is checked, the gateway accepts the signed token (fail‑open, see [01-routes-and-filters.md §4.1](01-routes-and-filters.md#41-token-validation-chain)).

**Errors:** `401 UNAUTHORIZED` (no or bad token), `401 TOKEN_EXPIRED`, `401 TOKEN_REVOKED` (already logged out), `429`, `503`, `504`.

```bash
curl -i -X POST http://localhost:8080/api/auth/logout -H "Authorization: Bearer $TOKEN"
curl -s http://localhost:8080/api/auth/me -H "Authorization: Bearer $TOKEN" | jq .code
```

The second call answers `"TOKEN_REVOKED"`.

### 2.5 Verification link: `GET /oauth2/email-action`, `POST /oauth2/email-action/resend`

`EmailActionController` (`@Hidden`, not in Swagger), rule `oauth2-login` (public). The page the verification email opens, so that links **expire** after `shopmcp.gateway.email-verification.link-ttl` (default `24h`). Answers are HTML with the same CSP and `no-store` headers as the sign‑in page.

> ⚠️ **Required in every real environment:** Firebase console of the auth project → *Authentication → Templates → Email address verification → edit → Customize action URL* = `{issuer}/oauth2/email-action`, e.g. `https://<gateway-domain>/oauth2/email-action` (`http://localhost:8080/oauth2/email-action` locally; `localhost` is an authorized domain by default). Without it the email links to Firebase's hosted page, which verifies the address itself and ignores the expiry. The action URL applies to every Firebase email action; the gateway handles only `verifyEmail`.

**The signed `continueUrl`.** When sign‑up (§2.1) or a resend (§2.2 or the form below) asks Firebase for a `VERIFY_EMAIL` email, the gateway passes

```
continueUrl = {issuer}/oauth2/email-action?issued=<epoch seconds>&sig=<sig>
sig         = base64url(HMAC-SHA256(shopmcp.gateway.email-verification.signing-key, lower-cased trimmed email + "\n" + issued)), no padding
```

Firebase puts it, URL‑encoded, into the emailed link: `{action URL}?mode=verifyEmail&oobCode=<code>&apiKey=…&continueUrl=<continueUrl>&lang=…`. The gateway counts the link's age from `issued`, independently of Firebase's own lifetime for the code.

**`GET /oauth2/email-action?mode=verifyEmail&oobCode=…&continueUrl=…`**

1. `mode` must be `verifyEmail` and `oobCode` present, otherwise "Link not valid".
2. Firebase `POST {identity-toolkit-url}/v1/accounts:resetPassword?key=…` `{oobCode}` (no new password, so it only **checks** the code) → `{email, requestType}`. `requestType` must be `VERIFY_EMAIL`.
3. `EmailLinkSigner.check(email, continueUrl)`: the `sig` must match this email and `issued` (constant‑time compare), `issued` may be at most 1 minute in the future, and the link is expired when now > `issued` + `shopmcp.gateway.email-verification.link-ttl`.
4. Valid → Firebase `POST …/v1/accounts:update?key=…` `{oobCode}` **applies** the code (the email becomes verified, the code is used up).

| Outcome | Response |
|---|---|
| Valid link | `200` "Email verified" / "Your email address is verified. You can sign in now." |
| Older than `shopmcp.gateway.email-verification.link-ttl`, or Firebase answers `EXPIRED_OOB_CODE` | `410 Gone` "Link expired" page: "This verification link has expired. Enter your password and we will email you a new link." with a form (email prefilled when known, password) posting to `/oauth2/email-action/resend`. The code is **not** applied |
| Missing or edited `issued`/`sig`, no `continueUrl`, link signed for another email, a used or unknown code (Firebase `INVALID_OOB_CODE` or any other `4xx`), `requestType` not `VERIFY_EMAIL`, or `mode` other than `verifyEmail` (e.g. `resetPassword`, `recoverEmail`) | `400` "Link not valid" / "This verification link is not valid or was already used. If you already verified your email address, you can sign in." |
| Firebase down, `5xx` or timeout | `503` "Try again later" / "Email verification is temporarily unavailable. Please try again shortly." |

**`POST /oauth2/email-action/resend`** (form `email`, `password`; per‑IP `auth-per-minute` bucket)

Signs in with the password (`accounts:signInWithPassword`) and sends a new signed link (`accounts:sendOobCode`), exactly as §2.2.

| Outcome | Response |
|---|---|
| Sent | `200` "Check your email" / "We sent a new verification link to <email>. It works for 24 hours." (the duration follows `shopmcp.gateway.email-verification.link-ttl`) |
| Email or password blank | `400` form again, "Enter your email and password." |
| Wrong password / unknown email (`INVALID_CREDENTIALS`) | `400` form again, "The email or password is incorrect." |
| `ACCOUNT_DISABLED` / `ACCOUNT_LOCKED` | `400` form again, "This account is disabled." / "Too many failed attempts. Try again later." |
| Firebase throttles verification emails (`RATE_LIMITED`) | `429` form again, "Too many verification emails were requested. Try again later." |
| Firebase down, `5xx`, timeout, `IDENTITY_PROVIDER_ERROR` | `503` form again, "Email verification is temporarily unavailable. Please try again shortly." |
| Gateway IP bucket empty | `429 RATE_LIMITED` ProblemDetail (JSON), from `AuthRateLimitFilter` |

`VERIFICATION_LINK_INVALID` and `VERIFICATION_LINK_EXPIRED` (§5) are internal: they map Firebase's answers to the pages above and are never returned as JSON.

```bash
open "http://localhost:8080/oauth2/email-action?mode=verifyEmail&oobCode=<oobCode>&continueUrl=<url-encoded continueUrl>"
```

## 3. OAuth2 authorization code + PKCE

The gateway is an OAuth2 authorization server for ShopMCP's own apps: **RFC 6749 authorization code grant with RFC 7636 PKCE**. Only `code_challenge_method=S256` is accepted (`plain` is rejected), and every client is **public** (no client secret; `token_endpoint_auth_methods_supported: ["none"]`). The user signs in at the gateway or at Google, never in the app: on the gateway's sign‑in page with email and password (verified accounts only, §3.4) or **Continue with Google** (§3.5); clients registered with `sign-in: google` go to Google directly. This is the **only** way to sign in; there is no JSON sign‑in endpoint. There is no `scope` parameter and no OpenID Connect `id_token`: the `access_token` is a Firebase ID token with the `roles` and `permissions` custom claims.

### 3.1 Registered clients

| `client_id` | Name on the page | Redirect URIs (exact match) | Property | `sign-in` |
|---|---|---|---|---|
| `shopmcp-web` | ShopMCP Web | `http://localhost:5173/oauth2/callback`, `http://localhost:3000/oauth2/callback` | `shopmcp.gateway.oauth2.clients[0].redirect-uris` | `page` (default) |
| `shopmcp-mobile` | ShopMCP Mobile | `com.shopmcp.app:/oauth2/callback` | `shopmcp.gateway.oauth2.clients[1].redirect-uris` | `page` (default) |
| `shopmcp-swagger` | ShopMCP API docs | `http://localhost:8080/swagger-ui/oauth2-redirect.html` | `shopmcp.gateway.oauth2.clients[2].redirect-uris` | `google` |

`sign-in` (`SignInMethod`): `page` shows the ShopMCP sign‑in page (email/password + Continue with Google); `google` skips it and redirects straight to Google's account chooser. A `google` client falls back to the page when Google is not configured.

`redirect_uri` is compared as an exact string. It may be left out only when the client has exactly one registered URI.

### 3.2 Lifetimes and storage

| Item | Lifetime | Use |
|---|---|---|
| Pending authorization request (`request_id`) | 10 min (`authorization-request-ttl`) | Carried in a hidden form field and in the Google link. Survives failed sign‑in attempts; consumed by a successful sign‑in (password or Google) or a cancel |
| Google login (`GoogleLogin`: `request_id`, Google `code_verifier`, `nonce`) | 10 min (`authorization-request-ttl`) | Stored under the random `state` sent to Google. **One time**: removed when the callback arrives, whatever the outcome |
| Authorization code | 60 s (`authorization-code-ttl`) | **One time.** Removed on the first redemption attempt, even if that attempt fails |
| Access token (`access_token`) | Firebase ID token, 3600 s from sign‑in, or until logout or disable (§2.4) | Bearer token for the API |
| Refresh token | Firebase refresh token, until revoked (`POST /api/auth/logout`, password change, disable) | `grant_type=refresh_token` here (the only refresh endpoint) |
| Restart parameters (`AuthorizationParameters`: `response_type`, `client_id`, `redirect_uri`, `code_challenge`, `code_challenge_method`, `state`) | `shopmcp.gateway.oauth2.authorization-restart-ttl` (24 h, `authorization-restart-ttl`) from the start of the request | Kept under the `request_id` so a "Sign‑in expired" page can offer **Start again** (§3.10). Forgotten when the request is approved or cancelled |
| Google `state` → `request_id` | `shopmcp.gateway.oauth2.authorization-restart-ttl` (24 h) | Lets an expired Google callback find the request to restart |

Request ids, Google `state` / `nonce` / `code_verifier` and codes are 32 random bytes, base64url. All live in an **in‑memory Caffeine cache** of one gateway instance (max 10,000 entries each), and a restart drops them.

> ⚠️ **Production with several gateway instances needs a shared store.** A code issued by instance A cannot be redeemed at instance B, and a sign‑in form posted to B (or a Google callback arriving at B) does not find A's pending request or Google login. Use sticky sessions for `/oauth2/*` or replace `AuthorizationStore` with Redis (or similar) before scaling out.

### 3.3 Start: `GET /oauth2/authorize`

| Parameter | Required | Rules |
|---|---|---|
| `response_type` | yes | `code` |
| `client_id` | yes | a registered client |
| `redirect_uri` | when the client has more than one | exact match with a registered URI |
| `code_challenge` | yes | `BASE64URL(SHA256(code_verifier))`, no padding, 43 chars |
| `code_challenge_method` | yes | `S256` |
| `state` | recommended | opaque, ≤ 512 chars, returned unchanged |

Checks, in order:

| # | Problem | Response |
|---|---|---|
| 1 | Unknown or missing `client_id` | `400` HTML error page "This application is not registered." **No redirect** |
| 2 | `redirect_uri` not registered (or missing while several are registered) | `400` HTML error page. **No redirect**, so an attacker cannot use the gateway as an open redirector |
| 3 | `state` longer than 512 chars | `400` HTML error page |
| 4 | `response_type` is not `code` | `302` to `redirect_uri?error=unsupported_response_type&error_description=…&state=…` |
| 5 | `code_challenge_method` is not `S256` (e.g. `plain`) or `code_challenge` is missing or malformed | `302` to `redirect_uri?error=invalid_request&error_description=…&state=…` |
| 6 | Valid | The request is stored for 10 min. `page` client: `200` HTML sign‑in page "Sign in to continue to ShopMCP Web" with a hidden `request_id`. `google` client with Google configured: `302` straight to Google (as `GET /oauth2/google`, §3.5), no ShopMCP page |

The sign‑in page has, from top to bottom: an error line (after a failed attempt), the **Continue with Google** link to `/oauth2/google?request_id=…` and "or sign in with your email" (only when `shopmcp.gateway.google.client-id` and `client-secret` are set), the email/password form, a **Cancel** button, and the note "New to ShopMCP? Continue with Google, or create an account with your email and verify it first." There is no sign‑up page: email accounts are created with `POST /api/auth/signup` (§2.1).

`GET /oauth2/authorize?request_id=…` (without `client_id`) shows the sign‑in page again for a pending request (a `google` client is redirected to Google again). An unknown or expired `request_id` gives the `400` "Sign‑in expired" page (with **Start again** when the request is still known, §3.10).

Every HTML response carries `Content-Type: text/html;charset=UTF-8`, `Cache-Control: no-store` and `Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'` (no scripts, no framing). Every value written into a page (client name, email, error text, `request_id`) is HTML‑escaped. The random `request_id` also acts as the form's anti‑CSRF token. Pages send `<meta name="referrer" content="same-origin">` and the gateway sends `Referrer-Policy: same-origin`: with `no-referrer` browsers post the form with `Origin: null`, which CORS rejects.

### 3.4 Sign in: `POST /oauth2/authorize`

Form fields (`application/x-www-form-urlencoded`): `request_id`, `email`, `password`. This is what the sign‑in page posts.

**Processing**

1. Firebase `POST {identity-toolkit-url}/v1/accounts:signInWithPassword?key=…` (`returnSecureToken: true`). Firebase checks the password and applies its own throttling. A rejection ends here; user-service is not called.
2. user-service `POST /internal/auth/sessions {userId: localId, signIn: true}`: profile exists, status `ACTIVE`, **the Firebase user's email is verified** (otherwise `403 EMAIL_NOT_VERIFIED`), pushes stale claims, records `lastLoginAt`. Returns `{user, claimsChanged}`.
3. If `claimsChanged` is `true`, the ID token from step 1 still has the old `roles` / `permissions`, so the gateway refreshes it once through the Secure Token API (`POST {secure-token-url}/v1/token?key=…`).
4. The tokens are stored with a new one‑time code and the browser is redirected.

| Outcome | Response |
|---|---|
| Success | `302 Found`, `Location: <redirect_uri>?code=<code>&state=<state>`, `Cache-Control: no-store`. The pending request is consumed |
| Blank email or password | `400` sign‑in page "Enter your email and password." |
| Wrong credentials (`INVALID_CREDENTIALS`: Firebase `INVALID_LOGIN_CREDENTIALS`, `EMAIL_NOT_FOUND`, `INVALID_PASSWORD`, `INVALID_EMAIL`, `MISSING_PASSWORD`, or a Firebase account without a profile) | `400` sign‑in page "The email or password is incorrect." |
| **Email not verified** (`EMAIL_NOT_VERIFIED` from user-service) | `400` sign‑in page "Verify your email address first. Open the link we emailed you when you signed up, then sign in again." |
| Disabled (`ACCOUNT_DISABLED`) / locked (`ACCOUNT_LOCKED`, Firebase `TOO_MANY_ATTEMPTS_TRY_LATER`) | `400` sign‑in page "This account is disabled." / "Too many failed attempts. Try again later." |
| Firebase or user-service down (`5xx`), timeouts, or any other Firebase `4xx` (`502 IDENTITY_PROVIDER_ERROR`, e.g. a bad Web API key) | `503` sign‑in page "Sign‑in is temporarily unavailable. Please try again shortly." |
| Unknown or expired `request_id` | `400` "Sign‑in expired" page, with **Start again** for an expired request (§3.10) |
| IP bucket empty | `429 RATE_LIMITED` ProblemDetail (JSON) |

After a `400` or `503` sign‑in page the email stays filled in and the **same `request_id` stays usable**.

### 3.5 Continue with Google: `GET /oauth2/google`, `GET /oauth2/google/callback`

Shown and served only when `shopmcp.gateway.google.client-id` and `client-secret` are set (`application.yml`, overridable with `SHOPMCP_GATEWAY_GOOGLE_CLIENTID` / `SHOPMCP_GATEWAY_GOOGLE_CLIENTSECRET`) (`GoogleProperties.enabled()`). For `page` clients it starts from the sign‑in page's link; for `google` clients (`shopmcp-swagger`) `GET /oauth2/authorize` performs the same redirect itself. The gateway is a confidential OAuth client of Google (authorization code + PKCE + `nonce`); Firebase's own Google provider is not used, so the Firebase uid stays the app's UUID. Google tokens never leave the gateway.

**`GET /oauth2/google?request_id=…`** (the sign‑in page's link)

| Case | Response |
|---|---|
| Google not configured | `404` HTML "Cannot sign in" / "Google sign-in is not available." |
| Unknown or expired `request_id` | `400` "Sign‑in expired" page, with **Start again** for an expired request (§3.10) |
| Valid | New random `state`, `nonce` and Google `code_verifier`, saved as a `GoogleLogin` in `AuthorizationStore` under `state` (10 min). `302` (`Cache-Control: no-store`) to Google |

```
https://accounts.google.com/o/oauth2/v2/auth?response_type=code
  &client_id=<google.client-id>
  &redirect_uri=http://localhost:8080/oauth2/google/callback
  &scope=openid%20email%20profile
  &state=<state>&nonce=<nonce>
  &code_challenge=<BASE64URL(SHA256(google code_verifier))>&code_challenge_method=S256
  &prompt=select_account
```

**`GET /oauth2/google/callback?state=…&code=…`** (or `?state=…&error=…`), where Google sends the browser back

1. Take (and remove) the `GoogleLogin` for `state`. Unknown, already used or expired `state` → `400` "Sign‑in expired" page; when the `state` still maps to a request id with kept parameters, the page offers **Start again** (§3.10).
2. `error` present (e.g. `access_denied`) or `code` missing → `page` client: `200` sign‑in page "Google sign-in was cancelled. Choose a way to sign in." (the pending request stays usable). `google` client: the pending request is consumed and the browser gets `302` to `<redirect_uri>?error=access_denied&error_description=The+user+cancelled+the+sign-in.&state=…`.
3. `GoogleOAuthClient` posts to Google's token endpoint `https://oauth2.googleapis.com/token` (form): `grant_type=authorization_code`, `code`, `redirect_uri`, `client_id`, `client_secret`, `code_verifier`. Only `id_token` is read from the answer.
4. `GoogleIdTokenVerifier` validates the `id_token`: signature against Google's JWKS (`https://www.googleapis.com/oauth2/v3/certs`), `iss` ∈ {`https://accounts.google.com`, `accounts.google.com`}, `aud` contains `shopmcp.gateway.google.client-id`, `exp` / `nbf`, and `nonce` equals the stored nonce. It needs an `email` claim; it reads `sub`, `email`, `email_verified`, `given_name`, `family_name` into a `GoogleIdentity`.
5. user-service `POST /internal/auth/federated-sessions` ([user-service 03 §32](../04-user-service/03-api-endpoints.md#32-establish-a-federated-session)):

   ```json
   { "provider": "google.com", "subject": "109876543210987654321", "email": "asha@example.com",
     "emailVerified": true, "firstName": "Asha", "lastName": "Rao" }
   ```

   It finds the user linked to this Google account, or links the user with the same email, or **creates the account** on the first Google sign‑in, then runs the session checks (active, claims, `lastLoginAt`) and returns `{ "customToken": "…", "user": { … }, "created": true|false }`.
6. Firebase `POST {identity-toolkit-url}/v1/accounts:signInWithCustomToken?key=…` `{token: customToken, returnSecureToken: true}` → Firebase ID token and refresh token. The ID token carries the user's stored `roles` / `permissions` claims.
7. Exactly as password sign‑in: the pending request is consumed, a one‑time code is issued and the browser gets `302` to `<redirect_uri>?code=<code>&state=<state>`. The app redeems it at `/oauth2/token` (§3.7) and cannot tell which sign‑in method was used.

For a `page` client every failure below re‑renders the sign‑in page with the message; for a `google` client it is a plain "Cannot sign in" message page with the same text (no form; start again from the app).

| Failure | Response |
|---|---|
| Google token endpoint `4xx`, no `id_token`, invalid `id_token` (signature, `iss`, `aud`, expiry, `nonce`) or no email | `GOOGLE_SIGN_IN_FAILED` → `400` sign‑in page with its detail, e.g. "Google rejected the sign-in. Please try again." or "Google returned an invalid identity token." |
| user-service `403 ACCOUNT_DISABLED` | `400` sign‑in page "This account is disabled." |
| user-service `403 EMAIL_NOT_VERIFIED` (Google says the address is not verified) | `400` sign‑in page with the `EMAIL_NOT_VERIFIED` text |
| Google `5xx`, Firebase or user-service down, timeouts, a Firebase `4xx` on `signInWithCustomToken` (`IDENTITY_PROVIDER_ERROR`) | `503` sign‑in page "Sign‑in is temporarily unavailable. Please try again shortly." |
| Pending request expired meanwhile | `400` "Sign‑in expired" page, with **Start again** (§3.10) |

The callback counts against the per‑IP `auth-per-minute` bucket.

**Google Cloud setup:** create an OAuth client of type *Web application*, add the gateway's `shopmcp.gateway.google.redirect-uri` (`{issuer}/oauth2/google/callback`, locally `http://localhost:8080/oauth2/google/callback`) as an **authorized redirect URI**, and put the client id and secret into `shopmcp.gateway.google.client-id` / `client-secret` in the gateway's `application.yml` (or override them with `SHOPMCP_GATEWAY_GOOGLE_CLIENTID` / `SHOPMCP_GATEWAY_GOOGLE_CLIENTSECRET`). Never commit a real secret: the yml is not git‑ignored. While the OAuth consent screen is in *Testing*, only the listed test users can sign in; publish it (*In production*) to let any Google account sign in. The scopes `openid email profile` are non‑sensitive, so publishing needs no Google verification review. See [local setup](../14-deployment/01-local-setup.md).

### 3.6 Cancel: `POST /oauth2/cancel`

Form field `request_id` (the "Cancel" button). Consumes the pending request and answers `302` to `redirect_uri?error=access_denied&error_description=The+user+cancelled+the+sign-in.&state=…`. Unknown or expired `request_id` → `400` "Sign‑in expired" page (with **Start again** for an expired request). A cancelled request cannot be restarted: posting the cancel again gives the page without the link.

### 3.7 Token endpoint: `POST /oauth2/token`

`Content-Type: application/x-www-form-urlencoded`. No client authentication: send `client_id` in the body.

**`grant_type=authorization_code`**

| Field | Required | Rules |
|---|---|---|
| `grant_type` | yes | `authorization_code` |
| `code` | yes | from the redirect, within 60 s, once |
| `client_id` | yes | the client the code was issued to |
| `code_verifier` | yes | 43–128 chars of `[A-Za-z0-9._~-]`; `BASE64URL(SHA256(code_verifier))` must equal the stored `code_challenge` |
| `redirect_uri` | yes | must equal the redirect URI the authorization request used (RFC 6749 §4.1.3); missing → `invalid_request` |

**`grant_type=refresh_token`**

| Field | Required | Rules |
|---|---|---|
| `grant_type` | yes | `refresh_token` |
| `refresh_token` | yes | a Firebase refresh token from this endpoint |
| `client_id` | yes | a registered client |

The refresh grant calls Firebase `POST {secure-token-url}/v1/token?key=…` (`grant_type=refresh_token`), then user-service `POST /internal/auth/sessions {signIn: false}` (profile exists and is `ACTIVE`; no email‑verification check, `lastLoginAt` not touched) and refreshes once more when `claimsChanged`. This is where role and permission changes reach the token. Firebase `TOKEN_EXPIRED`, `INVALID_REFRESH_TOKEN`, `USER_NOT_FOUND` (a token revoked by logout, password change or disable gives `TOKEN_EXPIRED`), a disabled user or a missing profile → `invalid_grant`.

**Success** — `200 OK`, `Cache-Control: no-store`, `Pragma: no-cache`

```json
{
  "access_token": "eyJhbGciOiJSUzI1NiIsImtpZCI6...",
  "token_type": "Bearer",
  "expires_in": 3600,
  "refresh_token": "AMf-vBx..."
}
```

Field names are snake_case as RFC 6749 requires. `access_token` is a Firebase ID token. For a code exchange, the tokens were obtained at sign‑in, so `expires_in` counts from then.

**Errors** — RFC 6749 §5.2 JSON, `Cache-Control: no-store`

```json
{ "error": "invalid_grant", "error_description": "The code_verifier does not match the code_challenge." }
```

| Status | `error` | When |
|---|---|---|
| 401 | `invalid_client` | `client_id` missing or not registered |
| 400 | `invalid_request` | `code` or `code_verifier` missing (code grant); `refresh_token` missing (refresh grant) |
| 400 | `invalid_grant` | Code unknown, expired or already used; code issued to another client; `redirect_uri` differs; verifier does not match the challenge; refresh token rejected by Firebase or its user is disabled or has no profile |
| 400 | `unsupported_grant_type` | Any other `grant_type` (e.g. `password`, `client_credentials`) |
| 503 | `temporarily_unavailable` | Firebase or user-service failed (`5xx`) during a refresh grant |
| 429 | — | `RATE_LIMITED` ProblemDetail (the rate limiter runs before the endpoint) |

### 3.8 Metadata: `GET /.well-known/oauth-authorization-server`

RFC 8414 discovery document, built from `shopmcp.gateway.oauth2.issuer`. `curl -s http://localhost:8080/.well-known/oauth-authorization-server`:

```json
{
  "issuer": "http://localhost:8080",
  "authorization_endpoint": "http://localhost:8080/oauth2/authorize",
  "token_endpoint": "http://localhost:8080/oauth2/token",
  "response_types_supported": ["code"],
  "grant_types_supported": ["authorization_code", "refresh_token"],
  "code_challenge_methods_supported": ["S256"],
  "token_endpoint_auth_methods_supported": ["none"]
}
```

### 3.9 PKCE walkthrough with curl

Prerequisites: the gateway and user-service are running and a **verified** account exists (e.g. Asha from §2.1 after opening the verification link), or use the bootstrap admin. Use real Firebase Authentication: the Auth emulator's ID tokens are unsigned and step 4 would get `401` (see [local setup](../14-deployment/01-local-setup.md#running-against-the-emulator)). Nothing has to listen on the redirect URI: the code is read from the redirect.

**1. Make a verifier, its challenge and a state.**

```bash
GW=http://localhost:8080
CLIENT_ID=shopmcp-web
REDIRECT_URI=http://localhost:5173/oauth2/callback
VERIFIER=$(openssl rand -base64 48 | tr -d '\n=' | tr '+/' '-_')
CHALLENGE=$(printf '%s' "$VERIFIER" | openssl dgst -sha256 -binary | openssl base64 -A | tr -d '=' | tr '+/' '-_')
STATE=$(openssl rand -hex 16)
AUTHORIZE_URL="$GW/oauth2/authorize?response_type=code&client_id=$CLIENT_ID&redirect_uri=$(jq -rn --arg u "$REDIRECT_URI" '$u|@uri')&code_challenge=$CHALLENGE&code_challenge_method=S256&state=$STATE"
```

The verifier is 64 characters of base64url; the challenge is 43.

**2a. In a browser:** `open "$AUTHORIZE_URL"` (macOS; `xdg-open` on Linux), sign in with email/password or Continue with Google, and copy `code` from the address bar of the page the browser lands on (`http://localhost:5173/oauth2/callback?code=…&state=…`; it is fine if that page does not load). Check that `state` equals `$STATE`, then `CODE=<the code>`.

**2b. Or headless (email/password only):** read the `request_id` from the page and post the form yourself.

```bash
REQUEST_ID=$(curl -s "$AUTHORIZE_URL" | sed -n 's/.*name="request_id" value="\([^"]*\)".*/\1/p' | head -1)
LOCATION=$(curl -s -o /dev/null -w '%{redirect_url}' -X POST "$GW/oauth2/authorize" \
  --data-urlencode "request_id=$REQUEST_ID" \
  --data-urlencode "email=asha@example.com" \
  --data-urlencode "password=Asha@2026")
echo "$LOCATION"
CODE=$(printf '%s' "$LOCATION" | sed -n 's/.*[?&]code=\([^&]*\).*/\1/p')
RETURNED_STATE=$(printf '%s' "$LOCATION" | sed -n 's/.*[?&]state=\([^&]*\).*/\1/p')
[ "$RETURNED_STATE" = "$STATE" ] && echo "state ok"
```

**3. Exchange the code within 60 seconds.**

```bash
TOKENS=$(curl -s -X POST "$GW/oauth2/token" \
  --data-urlencode "grant_type=authorization_code" \
  --data-urlencode "client_id=$CLIENT_ID" \
  --data-urlencode "code=$CODE" \
  --data-urlencode "redirect_uri=$REDIRECT_URI" \
  --data-urlencode "code_verifier=$VERIFIER")
echo "$TOKENS" | jq .
TOKEN=$(echo "$TOKENS" | jq -r .access_token)
REFRESH=$(echo "$TOKENS" | jq -r .refresh_token)
```

**4. Use the token, then check the one‑time rule and refresh.**

```bash
curl -s "$GW/api/users/me" -H "Authorization: Bearer $TOKEN" | jq .email

curl -s -X POST "$GW/oauth2/token" \
  --data-urlencode "grant_type=authorization_code" \
  --data-urlencode "client_id=$CLIENT_ID" \
  --data-urlencode "code=$CODE" \
  --data-urlencode "code_verifier=$VERIFIER" | jq .error

curl -s -X POST "$GW/oauth2/token" \
  --data-urlencode "grant_type=refresh_token" \
  --data-urlencode "client_id=$CLIENT_ID" \
  --data-urlencode "refresh_token=$REFRESH" | jq 'del(.access_token, .refresh_token)'
```

Expected: the profile email, then `"invalid_grant"` (the code was already used), then `token_type` `Bearer` and `expires_in` `3600`. A wrong verifier in step 3 gives `invalid_grant` "The code_verifier does not match the code_challenge." and burns the code.

**What a real client does:** a SPA or mobile app keeps `VERIFIER` and `STATE` in memory (or session storage) between steps 1 and 3, opens `AUTHORIZE_URL` in the browser (system browser on mobile, with the `com.shopmcp.app:` scheme registered), checks `state` on the callback, and posts the exchange from its own code. CORS for the token call is governed by `shopmcp.gateway.cors-allowed-origins`.

### 3.10 Expired sign‑in: Start again

A pending request lives 10 minutes. Its original query parameters are kept longer, for `shopmcp.gateway.oauth2.authorization-restart-ttl` (default `24h`), under the same `request_id`, and every Google `state` is mapped to its `request_id` for the same time (`AuthorizationStore.restarts`, `googleStateRequests`).

When a sign‑in page post (`POST /oauth2/authorize`), `GET /oauth2/authorize?request_id=…`, `GET /oauth2/google`, a Google callback, a cancel or a failed Google completion finds the request expired, the gateway answers `400` "Sign‑in expired":

| Request | Page |
|---|---|
| Expired, parameters still kept | "This sign-in request has expired. Start again to sign in." and a **Start again** button linking to `/oauth2/authorize?response_type=…&client_id=…&redirect_uri=…&code_challenge=…&code_challenge_method=…&state=…` (the original values, URL‑encoded; absent ones left out) |
| Unknown `request_id` or `state`, a request that was **completed** (code issued) or **cancelled**, older than `shopmcp.gateway.oauth2.authorization-restart-ttl`, or the gateway restarted | "This sign-in request has expired. Go back to the app and start again." (no link) |

**Start again** creates a new request with the **same `code_challenge` and `state`**, so the waiting app (for example the Swagger UI popup) still completes the flow with the `code_verifier` it already holds. For a `google` client (`shopmcp-swagger`) Start again goes straight back to Google's account chooser. The new request is validated again like any `GET /oauth2/authorize` (§3.3).

## 4. Proxied request: what the gateway adds and removes

| Step | Action |
|---|---|
| 1 | Ensure `X-Correlation-Id` (generate if missing) |
| 2 | `/internal/**` → 404, stop |
| 3 | Remove client‑sent `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles`, `X-User-Permissions` |
| 4 | CORS preflight handling |
| 5 | JWT validation whenever a token is sent (signature, `exp`, `iss`, `aud`). Invalid → 401 `UNAUTHORIZED` / `TOKEN_EXPIRED`. Then the revocation check (`SessionGuard`): session status from the per‑user cache or user-service `GET /internal/auth/users/{sub}/session-status`; disabled account, unknown user, or `auth_time` (else `iat`) before `tokensValidAfter` → 401 `TOKEN_REVOKED`. user-service unavailable → token accepted, WARN logged ([01 §4.1](01-routes-and-filters.md#41-token-validation-chain)) |
| 6 | Access rule table: first rule matching method + path decides. `PUBLIC` → allowed; `AUTHENTICATED` → needs a token; otherwise the effective permissions (system‑role permissions from the yml + delegable `permissions` claim ids) must include one `any-of` entry. No token → 401, token without the permission → 403, no matching rule → 401/403 |
| 7 | Rate limit → 429 |
| 8 | Authenticated request: add `X-User-Id` (`sub`), `X-User-Email` and `X-User-Name` (URL‑encoded UTF‑8, omitted when the claim is absent), `X-User-Roles` and `X-User-Permissions` (sorted, comma‑joined). Anonymous request: none of them. No internal token |
| 9 | Route to the service base URL with the **original `Authorization` header** (services ignore it and read the `X-User-*` headers) |
| 10 | Per‑route timeout. Exceeded → 504 `DOWNSTREAM_TIMEOUT` |
| 11 | Circuit breaker open or service down → 503 `DOWNSTREAM_UNAVAILABLE` (fallback) |
| 12 | Add `X-Correlation-Id` and security headers to the response, write the access log |

## 5. Gateway‑generated error responses

| Status | Code | When | Example `detail` |
|---|---|---|---|
| 401 | `UNAUTHORIZED` | Missing/invalid/malformed token on a non‑public rule, or no token and no matching rule | "Authentication is required to access this resource." |
| 401 | `TOKEN_EXPIRED` | Valid signature, `exp` passed | "Access token expired. Refresh and retry." |
| 401 | `TOKEN_REVOKED` | Valid signature and not expired, but the session was ended: the token's `auth_time` (else `iat`) is before the user's `tokensValidAfter` (logout, or any other revocation of the user's Firebase refresh tokens), the account is disabled in Firebase, or the user does not exist (`404 USER_NOT_FOUND` from user-service, or no `sub`). Also on `PUBLIC` routes when such a token is sent | "The access token was revoked. Sign in again." |
| 403 | `FORBIDDEN` | Valid token, but the matching rule's `any-of` is not in the caller's effective permissions (e.g. `GET /api/users` without `users:read`, `POST /api/products` without `store:manage`), or no rule matches | "You do not have permission to perform this action." |
| 404 | `RESOURCE_NOT_FOUND` | `/internal/**` or no matching route | "No resource at /internal/carts/…" |
| 413 | `IMAGE_TOO_LARGE` | Image upload body > 3 MB (`RequestSize`) | "Request body exceeds 3 MB." |
| 429 | `RATE_LIMITED` | Bucket empty | "Too many requests. Retry after 12 seconds." |
| 401 | `INVALID_CREDENTIALS` | Resend verification email (and the sign‑in page): Firebase rejected the email/password, or the Firebase account has no user-service profile | "The email or password is incorrect." |
| 401 | `INVALID_REFRESH_TOKEN` | Internal to the refresh grant: Firebase rejected the refresh token, or its user has no profile. `/oauth2/token` reports it as `invalid_grant` | "The refresh token is invalid or expired." |
| 401 | `GOOGLE_SIGN_IN_FAILED` | Google callback: Google's token endpoint answered `4xx` or no `id_token`, the `id_token` failed verification, or it had no email. Shown on the sign‑in page | "Google returned an invalid identity token." |
| 403 | `ACCOUNT_DISABLED` | Firebase `USER_DISABLED`, or user-service reports the profile `DISABLED` (passed through) | "This account is disabled." |
| 403 | `EMAIL_NOT_VERIFIED` | Password sign‑in of an account whose email is not verified (user-service, passed through). Shown on the sign‑in page as "Verify your email address first. …" | "Verify your email address before signing in. Check your inbox for the verification link." |
| 423 | `ACCOUNT_LOCKED` | Firebase `TOO_MANY_ATTEMPTS_TRY_LATER` | "Too many failed sign-in attempts. Try again later." |
| 400 | `VERIFICATION_LINK_INVALID` | Internal to `/oauth2/email-action`: Firebase rejected the action code (used, unknown, malformed). Shown as the `400` "Link not valid" page, never as JSON (§2.5) | "The verification link is invalid or was already used." |
| 400 | `VERIFICATION_LINK_EXPIRED` | Internal to `/oauth2/email-action`: Firebase `EXPIRED_OOB_CODE`. Shown as the `410` expired‑link form, never as JSON (§2.5) | "The verification link has expired." |
| 502 | `IDENTITY_PROVIDER_ERROR` | Any other Firebase 4xx, e.g. a missing or wrong `shopmcp.gateway.firebase-auth.api-key` | "The identity provider rejected the sign-in request." |
| 503 | `DOWNSTREAM_UNAVAILABLE` | Fallback; Firebase REST, Google's token endpoint or user-service unreachable or `5xx`; user-service `401` on `/internal/auth/**` | "cart-service is temporarily unavailable." |
| 504 | `DOWNSTREAM_TIMEOUT` | Route timeout; Firebase REST or `/internal/auth/**` slower than `shopmcp.gateway.firebase-auth.timeout`, Google slower than `shopmcp.gateway.google.timeout` | "order-service did not respond in time." |

The `/api/auth/*` endpoints also pass user-service ProblemDetails through unchanged (`code`, `status`, `title`, `detail`, `errors[]`): `409 EMAIL_ALREADY_EXISTS`, `400 WEAK_PASSWORD`, `400 VALIDATION_FAILED` on sign‑up. The HTML endpoints under `/oauth2/*` show these errors as a message on the sign‑in page (§3.4, §3.5) or the verification pages (§2.5); `/oauth2/token` uses RFC 6749 errors instead (§3.7).

Example (expired token):
```http
HTTP/1.1 401 Unauthorized
Content-Type: application/problem+json
WWW-Authenticate: Bearer error="invalid_token", error_description="Jwt expired"
X-Correlation-Id: 6c1f0b0e-0a3e-4c71-9b0f-1f6f3f6b2a10

{ "type": "https://shopmcp.dev/errors/token-expired", "title": "Token expired", "status": 401,
  "detail": "Access token expired. Refresh and retry.", "instance": "/api/cart",
  "code": "TOKEN_EXPIRED", "correlationId": "6c1f0b0e-0a3e-4c71-9b0f-1f6f3f6b2a10",
  "timestamp": "2026-10-14T10:15:30.123Z" }
```

## 6. Examples

```bash
# Public: product search (no token)
curl -s "http://localhost:8080/api/products?q=earbuds&maxPrice=2000"

# Protected: my cart (rule cart, cart:manage:own from the USER role)
curl -s http://localhost:8080/api/cart -H "Authorization: Bearer $TOKEN"

# Staff: same endpoint as customers; with orders:read it returns every order
curl -s http://localhost:8080/api/orders -H "Authorization: Bearer $ADMIN_TOKEN"

# A forged permissions header is stripped before the rule table runs: still 403
curl -i http://localhost:8080/api/users -H "Authorization: Bearer $TOKEN" -H "X-User-Permissions: users:read"

# Forged identity headers without a token are stripped too: 401
curl -i http://localhost:8080/api/cart -H "X-User-Id: 3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22" -H "X-User-Roles: ADMIN"

# Internal endpoints are invisible from outside → 404
curl -i http://localhost:8080/internal/carts/3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22

# Health
curl -s http://localhost:8080/actuator/health
```
