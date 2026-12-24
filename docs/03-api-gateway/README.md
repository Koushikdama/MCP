# API Gateway

## 1. Purpose
The **single public entry point** (`http://localhost:8080`). It routes `/api/**` to the right service, validates JWTs at the edge, **decides who may call each endpoint** (the access rule table), applies rate limits, timeouts and circuit breakers, adds correlation IDs, and blocks internal endpoints.

It is also the **login server**. It serves the account endpoints `/api/auth/*` itself (sign‑up, resend the verification email, current user, logout) and is an **OAuth2 authorization server** (RFC 6749 authorization code + RFC 7636 PKCE, `S256` only, public clients only) under `/oauth2/*`. **Sign‑in happens only through its OAuth2 authorize endpoint**: the web and mobile clients get the ShopMCP sign‑in page (email and password for verified accounts, or **Continue with Google**); Google‑only clients such as Swagger UI go straight to Google's account chooser. It checks passwords and refresh tokens and sends verification emails through Firebase's public REST APIs (Identity Toolkit and Secure Token, with the Web API key), runs the Google OAuth code flow itself, and calls user-service's internal auth endpoints for everything that needs Firebase Admin credentials or Firestore. It also serves the page that Firebase's verification email links to (`/oauth2/email-action`), so verification links expire after `email-verification.link-ttl`. It has **no database**: OAuth2 requests, Google logins and codes are kept in memory for minutes, and the original parameters of each sign‑in request for `oauth2.authorization-restart-ttl` so an expired sign‑in page can offer **Start again**.

## 2. Responsibilities
- Route requests by path prefix (see [01-routes-and-filters.md](01-routes-and-filters.md)).
- Validate the Firebase ID token (signature via JWKS, `exp`, `iss`, `aud`) and reject bad tokens with `401` before they reach services. **It is the only component that validates tokens**; services trust the `X-User-*` headers it sets ([02 §5.4](../01-cross-cutting/02-authentication-authorization.md#54-gateway-trust-model)).
- **Reject revoked tokens** (`SessionGuard`, package `session`): after the signature and expiry check, every authenticated request compares the token's `auth_time` (or `iat`) with the user's `tokensValidAfter` from user-service `GET /internal/auth/users/{userId}/session-status`, cached per user for `session-check.cache-ttl`. A token from before the last logout, a disabled account or an unknown user → `401 TOKEN_REVOKED`. If user-service cannot answer, the signed token is accepted (fail‑open, logged at WARN). Logout clears the user's cache entry, so the same token is rejected on the very next request.
- **Authorize every request** with the ordered rule table in `shopmcp.gateway.access` (`AccessRuleAuthorizationManager`): first matching rule wins, `PUBLIC` / `AUTHENTICATED` / any‑of permissions, no matching rule → `401` (no token) or `403`. Public rules cover sign‑up, the verification email, the OAuth2 login endpoints (including Google) and product/category/vendor browsing. See [02-authentication-authorization.md §5](../01-cross-cutting/02-authentication-authorization.md#5-authorization-model).
- **Account API** (`AuthController`, `AuthService`, Swagger tag `Authentication`): `POST /api/auth/signup`, `POST /api/auth/signup/verification-email`, `GET /api/auth/me`, `POST /api/auth/logout`. Sign‑up creates the account in user-service and has Firebase email a verification link (`accounts:sendOobCode` `VERIFY_EMAIL`); every verification email carries a signed `continueUrl` (`EmailLinkSigner`); logout revokes the Firebase refresh tokens and, through `SessionGuard`, the current access token. There is no JSON sign‑in, refresh or sign‑out endpoint. See [03-api-endpoints.md §2](03-api-endpoints.md#2-account-endpoints).
- **OAuth2 authorization code + PKCE** (`OAuth2AuthorizationController`, `OAuth2TokenController`, `OAuth2MetadataController`, package `oauth2`): `/oauth2/authorize` with the server‑rendered sign‑in page (`LoginPages`), `/oauth2/token`, `/oauth2/cancel`, and RFC 8414 metadata at `/.well-known/oauth-authorization-server`. Password sign‑in is refused with `403 EMAIL_NOT_VERIFIED` until the email is verified. A sign‑in page that finds its request expired offers **Start again** (a link to `/oauth2/authorize` with the original parameters) for up to `oauth2.authorization-restart-ttl`. See [03-api-endpoints.md §3](03-api-endpoints.md#3-oauth2-authorization-code--pkce).
- **Verification links that expire** (`EmailActionController`, package `verification`): `GET /oauth2/email-action` checks the Firebase action code, the link's signature and its age, then applies the code; an expired link shows a form, `POST /oauth2/email-action/resend`, that emails a new link. Needs the Firebase action URL set to `{issuer}/oauth2/email-action`. See [03-api-endpoints.md §2.5](03-api-endpoints.md#25-verification-link-get-oauth2email-action-post-oauth2email-actionresend).
- **Continue with Google** (`GoogleSignInService`, `GoogleOAuthClient`, `GoogleIdTokenVerifier`): `/oauth2/google` and `/oauth2/google/callback`, enabled only when `shopmcp.gateway.google.client-id` and `client-secret` are set. A client registered with `sign-in: google` (`SignInMethod.GOOGLE`, used by `shopmcp-swagger`) skips the ShopMCP page: `/oauth2/authorize` redirects it straight to Google. The gateway runs Google's authorization code flow (PKCE, nonce), verifies the `id_token`, asks user-service for a Firebase custom token (`/internal/auth/federated-sessions`, the first Google sign‑in creates the account) and exchanges it at Firebase (`accounts:signInWithCustomToken`). See [03-api-endpoints.md §3.5](03-api-endpoints.md#35-continue-with-google-get-oauth2google-get-oauth2googlecallback).
- Compute the caller's **effective permissions** (`AccessPolicy`: system‑role permissions from the yml + delegable ids from the `permissions` claim) and forward the caller on every authenticated proxied request as `X-User-Id`, `X-User-Email`, `X-User-Name` (URL‑encoded), `X-User-Roles` and `X-User-Permissions` (`ForwardedUserFilter`).
- **Block `/internal/**` (404)** and **strip `X-User-Id` / `X-User-Email` / `X-User-Name` / `X-User-Roles` / `X-User-Permissions`** from every incoming request (`StripInternalHeadersFilter`), so a client cannot impersonate anyone.
- Generate and propagate `X-Correlation-Id`.
- Rate limiting: credential submissions per IP (`AuthRateLimitFilter`), proxied requests per user (`RateLimitGlobalFilter`).
- Per‑route timeouts, circuit breakers and fallback responses (RFC 9457).
- CORS and security headers.
- Access log (method, path, status, duration, userId, correlationId).
- Swagger UI at `/swagger-ui.html` for its own API and every service's API.

**Not responsible for:** ownership and data scoping (services do that with the forwarded identity and permissions), aggregating responses, creating Firebase users or setting custom claims (user-service, Admin SDK), checking passwords or issuing tokens (Firebase Auth).

## 3. At a glance
| Item | Value |
|---|---|
| Port | 8080 |
| Package | `com.shopmcp.gateway` |
| Eureka name | `api-gateway` |
| Key dependencies | `spring-cloud-starter-gateway` (server‑webflux), `spring-boot-starter-oauth2-resource-server`, `spring-cloud-starter-circuitbreaker-reactor-resilience4j`, `springdoc-openapi` (WebFlux UI), Caffeine, Bean Validation, actuator |
| Database | none (OAuth2 requests and codes in an in‑memory Caffeine cache) |
| Swagger UI | http://localhost:8080/swagger-ui.html (9 docs: `api-gateway` first, then the 8 services). The gateway doc covers only `/api/auth/**` (tag `Authentication`); **Authorize** runs the OAuth2 PKCE flow with client `shopmcp-swagger`, which goes straight to Google's account chooser |

## 4. Configuration

All values are literals in `api-gateway/src/main/resources/application.yml` (no `${VAR:default}` placeholders, `.env` is not read). To override one, set the property or its relaxed‑binding environment variable (dots and dashes dropped, upper case: `shopmcp.gateway.session-check.cache-ttl` → `SHOPMCP_GATEWAY_SESSIONCHECK_CACHETTL`). See [14-deployment §Configuration](../14-deployment/01-local-setup.md).

> ⚠️ The yml holds **real secrets** (Firebase Web API key, Google client secret, email‑link signing key) and git does not ignore it. Do not commit it with real values: move them out (environment variables or a secret store) before committing. Tests use `src/test/resources/config/application.yml`, which overrides them with test values.

| Property (`application.yml`) | Override example | Value in the yml | Description |
|---|---|---|---|
| `server.port` | `SERVER_PORT` | `8080` | Listen port. The gateway binds every interface: it is the only port meant to be reachable from outside |
| `shopmcp.security.auth-project-id` | `SHOPMCP_SECURITY_AUTHPROJECTID` | `user-service-b2df9` | Firebase project whose ID tokens are accepted (issuer `https://securetoken.google.com/<auth-project-id>`, audience `<auth-project-id>`) |
| `shopmcp.gateway.cors-allowed-origins` | `SHOPMCP_GATEWAY_CORSALLOWEDORIGINS` | `http://localhost:3000,http://localhost:5173` | Frontend origins |
| `shopmcp.gateway.rate-limits.auth-per-minute` | `SHOPMCP_GATEWAY_RATELIMITS_AUTHPERMINUTE` | `10` | Per IP on `POST /api/auth/**`, `POST /oauth2/authorize`, `POST /oauth2/token`, `POST /oauth2/email-action/resend` and `GET /oauth2/google/callback` |
| `shopmcp.gateway.rate-limits.user-per-minute` | `SHOPMCP_GATEWAY_RATELIMITS_USERPERMINUTE` | `120` | Per user (IP when anonymous) on proxied routes |
| `shopmcp.gateway.firebase-auth.api-key` | `SHOPMCP_GATEWAY_FIREBASEAUTH_APIKEY` | the auth project's Web API key (`<your-web-api-key>`) | Sent as `?key=` to Firebase REST. **Required** for sign‑in, refresh, verification emails and Google sign‑in |
| `shopmcp.gateway.firebase-auth.identity-toolkit-url` | `SHOPMCP_GATEWAY_FIREBASEAUTH_IDENTITYTOOLKITURL` | `https://identitytoolkit.googleapis.com` | Base URL for `accounts:signInWithPassword`, `accounts:sendOobCode`, `accounts:signInWithCustomToken`, `accounts:resetPassword` (check a verification code) and `accounts:update` (apply it) |
| `shopmcp.gateway.firebase-auth.secure-token-url` | `SHOPMCP_GATEWAY_FIREBASEAUTH_SECURETOKENURL` | `https://securetoken.googleapis.com` | Base URL for the refresh `token` call |
| `shopmcp.gateway.firebase-auth.timeout` | `SHOPMCP_GATEWAY_FIREBASEAUTH_TIMEOUT` | `15s` | Response timeout for Firebase REST and the `/internal/auth/**` calls. Creating an account takes several Firebase and Firestore calls and can need more than 5 s |
| `shopmcp.gateway.session-check.cache-ttl` | `SHOPMCP_GATEWAY_SESSIONCHECK_CACHETTL` | `30s` | How long the gateway caches a user's session status (`tokensValidAfter`, `disabled`). Bounds how long a disable or a logout made through another gateway instance takes to reject tokens; a logout through this instance is immediate. `0s` checks on every request; negative → the gateway does not start |
| `shopmcp.gateway.oauth2.issuer` | `SHOPMCP_GATEWAY_OAUTH2_ISSUER` | `http://localhost:8080` | `issuer` and base of the endpoint URLs in the metadata document; also the base of the verification link's `continueUrl` (`{issuer}/oauth2/email-action`) |
| `shopmcp.gateway.oauth2.authorization-restart-ttl` | `SHOPMCP_GATEWAY_OAUTH2_AUTHORIZATIONRESTARTTTL` | `24h` | How long the original parameters of a sign‑in request are kept after the 10‑minute request expires, so the "Sign‑in expired" page can offer **Start again** |
| `shopmcp.gateway.email-verification.link-ttl` | `SHOPMCP_GATEWAY_EMAILVERIFICATION_LINKTTL` | `24h` | How long a verification link works, counted from the time the gateway asked Firebase to send it |
| `shopmcp.gateway.email-verification.signing-key` | `SHOPMCP_GATEWAY_EMAILVERIFICATION_SIGNINGKEY` | a random value | HMAC‑SHA256 key that signs the verification link's `continueUrl`. At least 32 characters, or the gateway does not start. **Production must set its own** (secret store); changing it invalidates links already sent |
| `shopmcp.gateway.oauth2.clients[n].redirect-uris` | edit the yml (an override of a list replaces the whole `clients` list) | `http://localhost:5173/oauth2/callback,http://localhost:3000/oauth2/callback` · `com.shopmcp.app:/oauth2/callback` · `http://localhost:8080/swagger-ui/oauth2-redirect.html` | Registered redirect URIs per client (exact match) |
| `shopmcp.gateway.google.client-id` | `SHOPMCP_GATEWAY_GOOGLE_CLIENTID` | the project's client id (`<your-client-id>.apps.googleusercontent.com`) | OAuth web client id from Google Cloud. It is not a secret. With `client-secret` it turns on "Continue with Google" |
| `shopmcp.gateway.google.client-secret` | `SHOPMCP_GATEWAY_GOOGLE_CLIENTSECRET` | the client's secret | Secret of that client. Empty → Google sign‑in is off. Keep it out of git (see the warning above) |
| `shopmcp.gateway.google.redirect-uri` | `SHOPMCP_GATEWAY_GOOGLE_REDIRECTURI` | `http://localhost:8080/oauth2/google/callback` | Must be registered as an authorized redirect URI on the Google client; change it together with `oauth2.issuer` |
| `shopmcp.gateway.google.authorization-uri`, `token-uri`, `jwk-set-uri` | `SHOPMCP_GATEWAY_GOOGLE_TOKENURI` … | `https://accounts.google.com/o/oauth2/v2/auth`, `https://oauth2.googleapis.com/token`, `https://www.googleapis.com/oauth2/v3/certs` | Google endpoints |
| `shopmcp.gateway.google.issuers` | `SHOPMCP_GATEWAY_GOOGLE_ISSUERS` | `https://accounts.google.com,accounts.google.com` | Accepted `iss` values of Google's `id_token` |
| `shopmcp.gateway.google.timeout` | `SHOPMCP_GATEWAY_GOOGLE_TIMEOUT` | `5s` | Response timeout for the Google token call |
| `shopmcp.gateway.services.<service>` | `SHOPMCP_GATEWAY_SERVICES_USERSERVICE` … | `http://localhost:8081` … `:8088` | Route targets; `user-service` is also the base of the internal auth calls. With Docker Compose / Kubernetes use service names (`http://user-service:8081`) |

There is no internal token: the gateway sends no `X-Internal-Token` to services, neither on proxied requests nor on its `/internal/auth/**` calls (see [02 §5.4](../01-cross-cutting/02-authentication-authorization.md#54-gateway-trust-model)).

OAuth2 settings in `application.yml` (`shopmcp.gateway.oauth2`, secrets left out):

```yaml
shopmcp:
  gateway:
    oauth2:
      issuer: http://localhost:8080
      authorization-request-ttl: 10m
      authorization-code-ttl: 60s
      authorization-restart-ttl: 24h
      clients:
        - client-id: shopmcp-web
          name: ShopMCP Web
          redirect-uris: http://localhost:5173/oauth2/callback,http://localhost:3000/oauth2/callback
        - client-id: shopmcp-mobile
          name: ShopMCP Mobile
          redirect-uris: com.shopmcp.app:/oauth2/callback
        - client-id: shopmcp-swagger
          name: ShopMCP API docs
          redirect-uris: http://localhost:8080/swagger-ui/oauth2-redirect.html
          sign-in: google
    session-check:
      cache-ttl: 30s
    email-verification:
      link-ttl: 24h
      signing-key: <random-32-plus-characters>
    google:
      client-id: <your-client-id>.apps.googleusercontent.com
      client-secret: <your-google-client-secret>
      redirect-uri: http://localhost:8080/oauth2/google/callback
      authorization-uri: https://accounts.google.com/o/oauth2/v2/auth
      token-uri: https://oauth2.googleapis.com/token
      jwk-set-uri: https://www.googleapis.com/oauth2/v3/certs
      issuers: https://accounts.google.com,accounts.google.com
      timeout: 5s
```

`RegisteredClients` refuses to start on a missing or duplicate `client-id` or a client without redirect URIs. Clients are public (no secret); `name` is shown on the sign‑in page. `sign-in` is `page` (default: the ShopMCP sign‑in page) or `google` (skip the page and redirect to Google; falls back to the page when Google is not configured). Google sign‑in is off (no button, `/oauth2/google` → `404` page) unless both `client-id` and `client-secret` are set; the secret comes only from `shopmcp.gateway.google.client-secret`. `authorization-restart-ttl` falls back to `authorization-request-ttl` when unset. `EmailVerificationProperties` refuses to start on a non‑positive `link-ttl` or a `signing-key` shorter than 32 characters, and never prints the key.

**Firebase action URL (required in every real environment).** In the Firebase console of the auth project: *Authentication → Templates → Email address verification → edit (pencil) → Customize action URL*, set `{issuer}/oauth2/email-action`, e.g. `https://<gateway-domain>/oauth2/email-action` (`http://localhost:8080/oauth2/email-action` locally; `localhost` is an authorized domain by default). Without it the email links to Firebase's own hosted page, which verifies the address itself, and the expiry is not enforced. The action URL is shared by all Firebase email actions (password reset, email change); the gateway handles only `verifyEmail` and answers "Link not valid" for the others.

Swagger UI (`springdoc`): `paths-to-match: /api/auth/**`, `persist-authorization: true`, `oauth.client-id: shopmcp-swagger`, `use-pkce-with-authorization-code-grant: true`. The OpenAPI document declares two security schemes: `oauth2` (authorization code, `authorizationUrl /oauth2/authorize`, `tokenUrl` and `refreshUrl /oauth2/token`) and `bearerAuth` (paste a Firebase ID token). **Authorize** → `oauth2` ("Opens Google's account chooser. The first Google sign‑in creates your account.") goes through `/oauth2/authorize` straight to Google, because `shopmcp-swagger` is a `sign-in: google` client, and Swagger stores the returned access token. Email/password accounts sign in through the web/mobile clients' page, or paste a Firebase ID token into `bearerAuth`.

> ⚠️ **VERIFY:** newer Spring Cloud Gateway versions moved route properties from `spring.cloud.gateway.routes` to `spring.cloud.gateway.server.webflux.routes`. Use the prefix your version documents.

## 5. Package structure
```
com.shopmcp.gateway
├── GatewayApplication.java
├── config/
│   ├── SecurityConfig.java            # SecurityWebFilterChain: health, docs, OPTIONS, then the access rules; CORS
│   ├── RouteConfig.java               # route table, timeouts, circuit breakers, GET retries, /docs/<service>/v3/api-docs routes
│   ├── GatewayProperties.java         # shopmcp.gateway: services, cors, rate-limits
│   ├── EmailVerificationProperties.java   # shopmcp.gateway.email-verification: link-ttl, signing-key (32+ chars)
│   ├── FirebaseAuthProperties.java    # shopmcp.gateway.firebase-auth: api-key, URLs, timeout
│   ├── SessionCheckProperties.java    # shopmcp.gateway.session-check: cache-ttl (not negative)
│   ├── GoogleProperties.java          # shopmcp.gateway.google: client id/secret, redirect uri, Google endpoints; enabled()
│   ├── OpenApiConfig.java             # gateway OpenAPI info + oauth2 (authorization code) and bearerAuth schemes
│   ├── ApiDocsRoutes.java             # public Swagger paths, per-service docs paths
│   ├── CircuitBreakerConfiguration.java
│   ├── ClockConfig.java
│   └── WebSupportConfig.java          # ProblemDetailWriter, GlobalExceptionHandler, CorrelationIdFilter
├── access/
│   ├── AccessProperties.java          # shopmcp.gateway.access: permission-catalog, roles, rules
│   ├── AccessPolicy.java              # validates the config at startup, first-match lookup, effective permissions
│   ├── AccessRuleAuthorizationManager.java   # ReactiveAuthorizationManager used by anyExchange()
│   ├── CompiledRule.java              # methods + PathPatterns + access + any-of
│   ├── AccessLevel.java               # PUBLIC, AUTHENTICATED, PERMISSION
│   └── PermissionScope.java           # DELEGABLE, SYSTEM, OWN
├── controller/
│   ├── AuthController.java            # /api/auth/signup, signup/verification-email, me, logout
│   ├── EmailActionController.java     # /oauth2/email-action, /oauth2/email-action/resend (HTML, hidden from Swagger)
│   ├── OAuth2AuthorizationController.java    # /oauth2/authorize, /oauth2/google, /oauth2/google/callback, /oauth2/cancel (HTML); "Sign-in expired" page with Start again
│   ├── OAuth2TokenController.java     # /oauth2/token (RFC 6749 JSON errors)
│   ├── OAuth2MetadataController.java  # /.well-known/oauth-authorization-server
│   └── FallbackController.java        # /fallback/{service} → 503 ProblemDetail
├── service/
│   └── AuthService.java               # signup (+ verification email with a signed continueUrl), resend, signin, Google sign-in, refresh, me, logout; claimsChanged → one extra refresh
├── verification/
│   ├── EmailLinkSigner.java           # continueUrl {issuer}/oauth2/email-action?issued=&sig= (HMAC-SHA256 over email + issued); check → LinkStatus
│   ├── EmailVerificationService.java  # verifyEmail only: check code at Firebase, check signature and age, apply code
│   ├── LinkStatus.java                # VALID, EXPIRED, INVALID
│   └── VerificationOutcome.java       # sealed: Verified(email), Expired(email), Invalid
├── oauth2/
│   ├── AuthorizationService.java      # validates requests, approves (password or Google), redeems codes, refresh grant; restartUri, restartUriForGoogleState
│   ├── AuthorizationStore.java        # Caffeine: pending requests (10 min), Google logins by state (10 min), one-time codes (60 s); restarts (original parameters) and Google state → request id (authorization-restart-ttl)
│   ├── GoogleSignInService.java       # builds the Google redirect (state, nonce, PKCE), completes the callback
│   ├── GoogleLogin.java               # requestId + Google code_verifier + nonce, kept under the state
│   ├── RegisteredClients.java         # clients from shopmcp.gateway.oauth2.clients
│   ├── SignInMethod.java              # PAGE (ShopMCP sign-in page) or GOOGLE (straight to Google), per client
│   ├── Pkce.java                      # S256 challenge/verifier checks, constant-time compare
│   ├── OAuth2Properties.java
│   ├── AuthorizationParameters.java, AuthorizationRequest.java, AuthorizationGrant.java, AuthorizationOutcome.java
│   ├── OAuth2TokenResponse.java, OAuth2ErrorResponse.java, OAuth2Error.java, OAuth2Exception.java
│   └── AuthorizationServerMetadata.java
├── google/
│   ├── GoogleIdTokenVerifier.java     # id_token: Google JWKS signature, iss, aud = client id, exp, nonce
│   └── GoogleIdentity.java            # subject, email, emailVerified, firstName, lastName
├── client/
│   ├── IdentityToolkitClient.java     # Firebase REST: signInWithPassword, sendOobCode (+ continueUrl), resetPassword (check code), update (apply code), signInWithCustomToken, securetoken refresh
│   ├── GoogleOAuthClient.java         # Google token endpoint: code + client secret + code_verifier → id_token
│   ├── UserAuthClient.java            # user-service /internal/auth/accounts, /sessions, /federated-sessions, /users/{id}/session-status, /users/{id}/revocations
│   ├── DownstreamErrors.java          # timeout → DOWNSTREAM_TIMEOUT, connect error → DOWNSTREAM_UNAVAILABLE
│   └── dto/                           # Firebase and user-service wire records
├── dto/
│   ├── request/                       # SignupRequest, VerificationEmailRequest, SigninRequest (sign-in form)
│   └── response/                      # SignupResponse, CurrentUserResponse, AccountResponse, TokenResponse, AuthUserResponse
├── filter/
│   ├── InternalPathBlockingFilter.java
│   ├── StripInternalHeadersFilter.java       # removes client-sent X-User-* headers
│   ├── ForwardedUserFilter.java       # X-User-Id, -Email, -Name, -Roles, -Permissions on authenticated requests
│   └── AccessLogGlobalFilter.java
├── ratelimit/
│   ├── AuthRateLimitFilter.java       # WebFilter: per IP on credential submissions
│   ├── RateLimitGlobalFilter.java     # GlobalFilter: per user (IP when anonymous) on proxied routes
│   ├── InMemoryTokenBucketRateLimiter.java, TokenBucket.java, RateLimitDecision.java
│   ├── ClientKeyResolver.java         # ip:<addr> / user:<sub>
│   └── RateLimitRejection.java        # 429 RATE_LIMITED + Retry-After
├── security/                          # Firebase JWT decoder, ShopSecurity (resource server chain), JwtRoleConverter, ShopClaims, InternalHeaders, ProblemDetail handlers (401 UNAUTHORIZED / TOKEN_EXPIRED / TOKEN_REVOKED)
├── session/
│   ├── SessionGuard.java              # revocation check: auth_time (or iat) < tokensValidAfter, or disabled → reject; Caffeine cache per user (session-check.cache-ttl); forget(userId) on logout; fail-open
│   └── SessionCheckingJwtConverter.java   # JWT → SessionGuard.check → JwtRoleConverter
├── web/
│   ├── CorrelationIdFilter.java, CorrelationId.java, CorrelationContextPropagation.java
│   ├── LoginPages.java                # renders templates/oauth2/*.html with HTML-escaped values
│   └── PageLink.java                  # text + href of a button link on a message page (Start again)
└── exception/                         # ErrorCode, ShopException, GlobalExceptionHandler, ProblemDetailFactory/Writer
```

Templates: `src/main/resources/templates/oauth2/layout.html`, `signin.html`, `google-button.html` (inserted into the sign‑in page only when Google is enabled), `message.html` (heading, message and an optional button link such as **Start again**), `verification-expired.html` (the expired‑link form: email + password → `POST /oauth2/email-action/resend`). Plain `{{placeholder}}` substitution, no template engine. There is no sign‑up page.

## 6. Rules
1. The gateway is the **only** place that authenticates and allows or denies an endpoint. Services validate no token and never deny an endpoint: they scope data by the forwarded identity and permissions and enforce ownership.
2. Services take the caller only from `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions`, which the gateway strips from every client request and sets itself. There is no internal token.
3. **Service ports (8081–8088) must not be reachable from outside.** Anyone who reaches one can send any `X-User-*` headers and act as any user with any permission. Services bind `127.0.0.1` by default; in Docker Compose / Kubernetes expose only the gateway ([02 §5.4](../01-cross-cutting/02-authentication-authorization.md#54-gateway-trust-model)).
4. Retry only `GET` requests (max 2, on 502/503/504/connect errors).
5. Every route has a circuit breaker with a fallback.
6. **The gateway never holds Firebase Admin credentials** and never reads user documents. It uses only the Web API key (public REST APIs); account creation, claims, disabled and verification checks, Google account resolution (custom tokens), session status and revocation go through user-service `/internal/auth/**`. It holds the Google client secret (in its `application.yml`; keep real values out of git).
7. **Redirects go only to registered URIs.** An unknown `client_id` or `redirect_uri` gets an error page, never a redirect.
8. **OAuth2 state lives in memory.** Pending requests, Google logins, codes and restart parameters are in one instance's Caffeine cache (a gateway restart drops them, so **Start again** is not offered after a restart). With 2+ gateway instances, either use sticky sessions for `/oauth2/*` or replace `AuthorizationStore` with a shared store (Redis), otherwise a code issued by one instance cannot be redeemed at another.
9. **Revocation is checked only at the gateway.** `SessionGuard` runs after signature and expiry validation on every request that carries a bearer token, with the same rule as Firebase's `checkRevoked`: reject when the account is disabled or the token's `auth_time` (falling back to `iat`) is earlier than `tokensValidAfter`. Services do not look at the token at all, which is safe only because they are reachable through the gateway alone (rule 3). The check **fails open**: if user-service times out or answers with anything other than the status or `404 USER_NOT_FOUND`, the signed token is accepted and a WARN is logged, so a user-service outage does not sign everyone out. The status cache is per instance: a logout clears the entry only on the instance that served it; other instances pick up the new `tokensValidAfter` within `session-check.cache-ttl`.

## 7. Files
| File | Content |
|---|---|
| [01-routes-and-filters.md](01-routes-and-filters.md) | Route table, YAML, filters, rate limits, timeouts (replaces the ER file, since there's no DB) |
| [02-class-diagram.md](02-class-diagram.md) | Classes and their relationships |
| [03-api-endpoints.md](03-api-endpoints.md) | Edge behaviour per route group + gateway‑owned endpoints: `/api/auth/*`, `/oauth2/*` (with Google), a PKCE walk‑through |
| [04-sequence-flows.md](04-sequence-flows.md) | Request lifecycle, failures, sign‑up + verification email, opening the verification link (expiry, new link), PKCE sign‑in (password, unverified rejection, Google), Start again after expiry, token refresh, logout and the next request with the old token |
