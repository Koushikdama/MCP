# api-gateway

The api-gateway is the front door of ShopMCP. Every request from a browser, mobile app or tool comes here first. The gateway signs users in, checks who is calling and what they may do, and then forwards the request to the right service. It runs on port **8080**, and it is the only port you expose to the outside world.

## What it does

- **One entry point.** Clients call only `http://localhost:8080`. The gateway forwards `/api/**` requests to the eight backend services (see [Routes it forwards](#routes-it-forwards)).
- **Checks the access token.** The access token is a Firebase ID token (a signed JSON Web Token from Firebase Authentication). The gateway checks its signature, expiry, issuer and audience. Services never check tokens themselves.
- **Checks that the session is still valid.** A token can have a valid signature but belong to a session that has ended. The "session guard" asks user-service when the user's tokens became valid and whether the account is disabled. Tokens from before a logout, a password change or a disable are rejected with `401 TOKEN_REVOKED`. The answer is cached for 30 seconds per user. If user-service cannot answer, the gateway accepts the signed token and logs a warning.
- **Applies access rules.** A list of rules in `application.yml` says, for each method and path, who may call it: anyone (`PUBLIC`), any signed-in user (`AUTHENTICATED`), or only callers with one of the listed permissions. The first matching rule wins. If no rule matches, the request is denied.
- **Tells services who is calling.** It removes any `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions` headers the client sent, then sets them itself from the checked token. Email and name are URL-encoded. Roles and permissions are comma-separated. Services trust these headers.
- **Hides internal endpoints.** Paths under `/internal/**` are only for service-to-service calls. The gateway always answers `404` for them.
- **Sign-up with email.** Creates a customer account and sends a verification email. The account can sign in only after the email address is verified.
- **Email verification page.** The link in the verification email opens a gateway page. The link works for 24 hours. When it has expired, the page offers a form to get a new link.
- **Sign-in with OAuth2 and PKCE.** Apps sign users in with the OAuth2 authorization code flow plus PKCE (Proof Key for Code Exchange: the app sends a hash of a secret at the start and the secret itself at the end, so a stolen code is useless). The user signs in on the gateway's own page with email and password, or with **Continue with Google**. There is no JSON sign-in endpoint.
- **Token refresh and logout.** The token endpoint also refreshes tokens. Logout ends every session of the user on every device.
- **Rate limits.** Sign-in and sign-up endpoints allow 10 requests a minute per IP address. Login pages allow 120 a minute per IP. Forwarded requests allow 120 a minute per user (or per IP when there is no token). Too many requests get `429 RATE_LIMITED` with a `Retry-After` header.
- **Protects against slow or broken services.** Each route has a timeout. `GET` requests are retried twice on `502`, `503` or `504`. A circuit breaker (a switch that stops calling a failing service for a while) answers `503 DOWNSTREAM_UNAVAILABLE` when a service is down.
- **CORS.** Browsers may call the gateway from the origins listed in `shopmcp.gateway.cors-allowed-origins`.
- **Correlation id.** Every request gets an `X-Correlation-Id` header (a well-formed one sent by the client is kept, otherwise a new one is made). It is passed to services and returned in the response, so you can follow one request through all logs.
- **API documentation.** Swagger UI at http://localhost:8080/swagger-ui.html shows the gateway's own API and the API of every service.

## Who can call it

- Anyone can reach the gateway at http://localhost:8080.
- A signed-in caller sends `Authorization: Bearer <access token>`. The token comes from `POST /oauth2/token` at the end of the sign-in flow.
- The caller's **roles** are in the token. The gateway turns roles into **permissions** using the role list in `application.yml`:
  - `USER` (every customer): own profile, cart, orders, payments, notifications, and applying as a vendor.
  - `VENDOR` (approved seller): `store:manage`, to run their own store.
  - `ADMIN`: all staff permissions, including `roles:manage`.
- Custom roles (made by an admin in user-service) can carry only "delegable" staff permissions, such as `users:read` or `vendors:manage`. `roles:manage` and `store:manage` come only from the system roles.
- `GET /api/auth/me` shows the caller's roles and final permissions.

## Endpoints

These are the endpoints the gateway serves itself. Error answers are JSON "problem details" (RFC 9457) with a `code` field, except the HTML pages and the token endpoint, which follow their own formats.

### Account

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| POST | `/api/auth/signup` | Anyone | Creates a customer account (first name, last name, email, password, phone) and emails a verification link. Returns `201` with the user id and `verificationEmailSent`. No tokens are returned. |
| POST | `/api/auth/signup/verification-email` | Anyone | Sends the verification email again. Needs the email and password. Returns `202`. |
| GET | `/api/auth/me` | Signed in | Returns the caller's id, email, name, whether the email is verified, roles and final permissions. Reads only the token; calls no service. |
| POST | `/api/auth/logout` | Signed in | Ends every session of the caller on every device. Returns `204`. |

Things to know:

- Emails are trimmed and changed to lower case.
- The password rules are checked by user-service: 8 to 64 characters, at least one letter and one digit, and not the same as the email. A weak password gives `400 WEAK_PASSWORD`. An email that already exists gives `409 EMAIL_ALREADY_EXISTS`.
- If the verification email cannot be sent, the account still exists and `verificationEmailSent` is `false`. Use the resend endpoint.
- After logout, old access tokens get `401 TOKEN_REVOKED` and old refresh tokens are refused. The user must sign in again.

### Sign-in (OAuth2 + PKCE)

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| GET | `/oauth2/authorize` | Anyone | Starts sign-in. Checks `client_id`, `redirect_uri`, `code_challenge` and `code_challenge_method=S256`, then shows the sign-in page. For a Google-only client it goes straight to Google. |
| POST | `/oauth2/authorize` | Anyone | Receives the sign-in form (`request_id`, `email`, `password`). On success, redirects to the app with a one-time `code`. |
| GET | `/oauth2/google` | Anyone | "Continue with Google": redirects the browser to Google's account chooser. |
| GET | `/oauth2/google/callback` | Anyone | Google sends the browser back here. The gateway checks Google's answer, finds or creates the user, and redirects to the app with a one-time `code`. |
| POST | `/oauth2/cancel` | Anyone | The page's Cancel button. Redirects to the app with `error=access_denied`. |
| POST | `/oauth2/token` | Anyone | Exchanges the `code` for tokens (`grant_type=authorization_code` with `code`, `redirect_uri`, `client_id`, `code_verifier`), or refreshes them (`grant_type=refresh_token` with `refresh_token`, `client_id`). |
| GET | `/.well-known/oauth-authorization-server` | Anyone | Discovery document (RFC 8414) that tells apps where the sign-in and token endpoints are. |

Things to know:

- Registered apps (clients): `shopmcp-web`, `shopmcp-mobile` and `shopmcp-swagger`. Each has a fixed list of redirect URIs. `shopmcp-swagger` signs in with Google only.
- Clients are public: there is no client secret. Only `S256` PKCE is accepted.
- Only accounts with a verified email can sign in with a password. Otherwise the page asks the user to verify the email first.
- A pending sign-in lives 10 minutes. The `code` works once and only for 60 seconds. An expired sign-in page offers **Start again** for 24 hours.
- The token endpoint answers `200` with `access_token`, `token_type`, `expires_in` and `refresh_token`. Errors follow RFC 6749: `invalid_client` (401), `invalid_request`, `invalid_grant`, `unsupported_grant_type` (400) and `temporarily_unavailable` (503).
- Role changes reach the access token at the next refresh.
- Google sign-in appears only when the Google client id and client secret are set.

### Email verification page

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| GET | `/oauth2/email-action` | Anyone | The page the verification email links to. Checks the link and marks the email as verified. |
| POST | `/oauth2/email-action/resend` | Anyone | Form on the "link expired" page (`email`, `password`). Sends a new verification link. |

Things to know:

- These endpoints answer with HTML pages, not JSON.
- `200`: the email is verified. `410 Gone`: the link is older than 24 hours; the page shows the resend form. `400`: the link is not valid or was already used. `503`: Firebase is not reachable.
- The gateway signs the link it asks Firebase to send, so it can check the link's age itself.
- For this to work, the Firebase email template's action URL must point to `<gateway address>/oauth2/email-action`.

### Operations and documentation

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| GET | `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness` | Anyone | Health checks. |
| GET | `/swagger-ui.html` | Anyone | Swagger UI with the gateway's and every service's API documents. |
| GET | `/v3/api-docs` | Anyone | The gateway's own OpenAPI document (only `/api/auth/**`). |
| GET | `/docs/<service>/v3/api-docs` | Anyone | Forwards to the OpenAPI document of one service, for example `/docs/user-service/v3/api-docs`. |
| ANY | `/fallback/{service}` | Not for clients | The circuit breaker forwards here when a service is down. It answers `503 DOWNSTREAM_UNAVAILABLE`. |

### Routes it forwards

The gateway forwards these paths to the service, unchanged. The access rules in `application.yml` decide who may call each one. Each service's README lists its endpoints.

| Path prefix | Service | Timeout |
|---|---|---|
| `/api/users`, `/api/users/**`, `/api/roles`, `/api/roles/**`, `/api/permissions` | user-service (8081) | 5 s |
| `/api/vendors`, `/api/vendors/**` | vendor-service (8082) | 5 s |
| `/api/products/*/images`, `/api/products/*/images/**` | product-service (8083) | 30 s, body at most 3 MB |
| `/api/products`, `/api/products/**`, `/api/categories`, `/api/categories/**` | product-service (8083) | 5 s |
| `/api/inventory`, `/api/inventory/**` | inventory-service (8084) | 5 s |
| `/api/cart/**` (includes `/api/cart`) | cart-service (8085) | 5 s |
| `/api/orders`, `/api/orders/**`, `/api/fulfilments`, `/api/fulfilments/**` | order-service (8086) | 15 s |
| `/api/payments`, `/api/payments/**` | payment-service (8087) | 5 s |
| `/api/notifications/**` | notification-service (8088) | 5 s |

Things to know:

- No token on a protected path gives `401 UNAUTHORIZED`. An expired token gives `401 TOKEN_EXPIRED`. A token from an ended session gives `401 TOKEN_REVOKED`. A valid token without the needed permission gives `403 FORBIDDEN`.
- A service that is too slow gives `504 DOWNSTREAM_TIMEOUT`. A service that is down gives `503 DOWNSTREAM_UNAVAILABLE`.
- An image upload larger than 3 MB is refused before it reaches product-service.
- The original `Authorization` header is also forwarded, but services ignore it and read the `X-User-*` headers.

## Internal endpoints

None. The gateway has no `/internal/**` endpoints of its own, and it answers `404` for every `/internal/**` path.

## Scheduled jobs

None.

## Data it stores

The gateway has no database. It keeps short-lived data in memory only:

| Data | What it holds |
|---|---|
| Pending sign-ins | Open sign-in requests (10 minutes), one-time codes (60 seconds), Google sign-in state, and "Start again" details (24 hours). |
| Session status cache | Each user's session status from user-service (30 seconds). |
| Rate-limit buckets | Request counts per IP address and per user. |

All of this is lost when the gateway restarts. If you run more than one gateway instance, sign-in needs sticky sessions for `/oauth2/*` or a shared store.

## Other services it talks to

- **user-service**: creates accounts, starts sessions after sign-in or refresh, handles Google sign-in, checks session status and revokes sessions at logout (all through user-service's `/internal/auth/**` endpoints).
- **Firebase Authentication** (REST API): checks passwords, sends verification emails, applies verification codes, and issues and refreshes tokens.
- **Google** (OAuth): the "Continue with Google" sign-in.
- **All eight services**: forwards client requests to them.

## Configuration

- Settings are in `src/main/resources/application.yml`. The values are written there directly (no placeholders).
- You can override any setting with an environment variable. Spring's "relaxed binding" turns the property name into the variable name: upper case, dots become `_`, dashes are removed. For example `shopmcp.gateway.oauth2.issuer` becomes `SHOPMCP_GATEWAY_OAUTH2_ISSUER`.
- Lists (the access rules, roles, permission catalog and OAuth2 clients) are easier to change in the yml file.

| Setting | Environment variable | What it is |
|---|---|---|
| `server.port` | `SERVER_PORT` | Port, `8080`. |
| `shopmcp.security.auth-project-id` | `SHOPMCP_SECURITY_AUTHPROJECTID` | The Firebase project that issues the tokens. |
| `shopmcp.gateway.cors-allowed-origins` | `SHOPMCP_GATEWAY_CORSALLOWEDORIGINS` | Browser origins allowed to call the gateway. |
| `shopmcp.gateway.rate-limits.auth-per-minute` | `SHOPMCP_GATEWAY_RATELIMITS_AUTHPERMINUTE` | Sign-in and sign-up requests per IP per minute (10). |
| `shopmcp.gateway.rate-limits.user-per-minute` | `SHOPMCP_GATEWAY_RATELIMITS_USERPERMINUTE` | Requests per user (or IP) per minute (120). |
| `shopmcp.gateway.firebase-auth.api-key` | `SHOPMCP_GATEWAY_FIREBASEAUTH_APIKEY` | The Firebase Web API key. |
| `shopmcp.gateway.firebase-auth.identity-toolkit-url` | `SHOPMCP_GATEWAY_FIREBASEAUTH_IDENTITYTOOLKITURL` | Firebase Auth REST address (change it to use the Auth emulator). |
| `shopmcp.gateway.firebase-auth.secure-token-url` | `SHOPMCP_GATEWAY_FIREBASEAUTH_SECURETOKENURL` | Firebase token refresh address. |
| `shopmcp.gateway.oauth2.issuer` | `SHOPMCP_GATEWAY_OAUTH2_ISSUER` | The gateway's public address, used in links and the discovery document. |
| `shopmcp.gateway.session-check.cache-ttl` | `SHOPMCP_GATEWAY_SESSIONCHECK_CACHETTL` | How long a session status is cached (30 s). |
| `shopmcp.gateway.email-verification.link-ttl` | `SHOPMCP_GATEWAY_EMAILVERIFICATION_LINKTTL` | How long a verification link works (24 h). |
| `shopmcp.gateway.email-verification.signing-key` | `SHOPMCP_GATEWAY_EMAILVERIFICATION_SIGNINGKEY` | Secret key that signs verification links (at least 32 characters). |
| `shopmcp.gateway.google.client-id` | `SHOPMCP_GATEWAY_GOOGLE_CLIENTID` | The Google OAuth client id. |
| `shopmcp.gateway.google.client-secret` | `SHOPMCP_GATEWAY_GOOGLE_CLIENTSECRET` | The Google OAuth client secret. |
| `shopmcp.gateway.services.user-service` (and the other services) | `SHOPMCP_GATEWAY_SERVICES_USERSERVICE` (and so on) | Address of each service. |

**Warning:** `application.yml` contains real secrets (the Firebase Web API key, the link signing key and the Google client secret). Do not commit it with real values.

## Run and test

From the repository root:

```bash
./mvnw -pl api-gateway -am package
cd api-gateway && java -jar target/api-gateway-0.1.0-SNAPSHOT.jar
```

Then open http://localhost:8080/swagger-ui.html. Start user-service too, because sign-up, sign-in and the session check need it.

Tests use mock servers in place of Firebase, Google and user-service, so no emulator is needed:

```bash
./mvnw -pl api-gateway test
```

## More detail

- [Gateway overview](../docs/03-api-gateway/README.md)
- [Routes and filters](../docs/03-api-gateway/01-routes-and-filters.md)
- [Class diagram](../docs/03-api-gateway/02-class-diagram.md)
- [API endpoints](../docs/03-api-gateway/03-api-endpoints.md)
- [Sequence flows](../docs/03-api-gateway/04-sequence-flows.md)
- [Gateway trust model](../docs/01-cross-cutting/02-authentication-authorization.md#54-gateway-trust-model)
- [Local setup](../docs/14-deployment/01-local-setup.md)
