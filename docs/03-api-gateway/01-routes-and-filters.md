# API Gateway — Routes & Filters

## 1. Route table

| Route id | Predicates (Path) | Target | Timeout | Rate limit key | Notes |
|---|---|---|---|---|---|
| `users` | `/api/users`, `/api/users/**`, `/api/roles`, `/api/roles/**`, `/api/permissions` | `lb://user-service` | 15 s | user | Profile, user management, role management (`roles:manage`) |
| `vendors` | `/api/vendors`, `/api/vendors/**` | `lb://vendor-service` | 15 s | user/IP | GET list/detail public; approve/reject/suspend/reactivate need `vendors:manage` |
| `product-images` | `/api/products/*/images`, `/api/products/*/images/**` | `lb://product-service` | 30 s | user | Request size ≤ 3 MB (image upload) |
| `products` | `/api/products`, `/api/products/**`, `/api/categories`, `/api/categories/**`, `/api/reviews/**`, `/api/wishlist/**` | `lb://product-service` | 15 s | user/IP | GET products/categories public |
| `inventory` | `/api/inventory`, `/api/inventory/**` | `lb://inventory-service` | 15 s | user | |
| `cart` | `/api/cart/**` | `lb://cart-service` | 15 s | user | |
| `orders` | `/api/orders`, `/api/orders/**`, `/api/fulfilments`, `/api/fulfilments/**`, `/api/dashboard/**`, `/api/returns/**`, `/api/coupons/**`, `/api/payouts/**`, `/api/support/**` | `lb://order-service` | 30 s | user | Checkout/pay call several services |
| `payments` | `/api/payments`, `/api/payments/**` | `lb://payment-service` | 5 s | user | |
| `notifications` | `/api/notifications/**` | `lb://notification-service` | 5 s | user | |
| `chat` | `/api/chat/**` | `lb://mcp-chat-client` | **120 s** | user (20/min) | LLM + tool calls are slow; SSE streaming |
| `<service>-api-docs` | `/docs/<service>/v3/api-docs` | the service's base URL, path rewritten to `/v3/api-docs` | 5 s | user/IP | One per service, used by the aggregated Swagger UI |
| `internal-block` | `/internal/**` | — | — | — | Handled by `InternalPathBlockingFilter` → 404 |

> Route order matters: `product-images` must come **before** `products` because both match image paths.
>
> **There is no `auth` route any more.** `/api/auth/**` used to be proxied to user-service; it is now served by controllers inside the gateway (§1.1). There is no `jwks` route either: tokens are Firebase ID tokens verified against Google's keys.
>
> Routes only say **where** a request goes. **Who** may send it is decided by the access rule table (§4), independently of the route. In this build the routes are Java (`config/RouteConfig`) and targets are plain base URLs from `shopmcp.gateway.services` (no `lb://`, no Eureka); the YAML below is the original sketch.

### 1.1 Endpoints served by the gateway itself

These paths are handled by WebFlux controllers in the gateway, not by a route. They never reach a service as a proxied request; the gateway makes its own calls to Firebase, to Google (Continue with Google) and to user-service `/internal/auth/**` instead.

| Path | Controller | Access rule | Rate limit |
|---|---|---|---|
| `POST /api/auth/signup`, `POST /api/auth/signup/verification-email` | `AuthController` | `auth-signup` (`PUBLIC`) | IP, `auth-per-minute` |
| `GET /api/auth/me` | `AuthController` | `auth-session` (`AUTHENTICATED`) | none |
| `POST /api/auth/logout` | `AuthController` | `auth-session` (`AUTHENTICATED`) | IP, `auth-per-minute` |
| `GET, POST /oauth2/authorize`, `POST /oauth2/cancel` | `OAuth2AuthorizationController` | `oauth2-login` (`PUBLIC`) | IP: `auth-per-minute` on `POST /oauth2/authorize`, `user-per-minute` otherwise |
| `GET /oauth2/google`, `GET /oauth2/google/callback` | `OAuth2AuthorizationController` (+ `GoogleSignInService`) | `oauth2-login` (`PUBLIC`) | IP: `user-per-minute` on `/oauth2/google`, `auth-per-minute` on the callback |
| `POST /oauth2/token` | `OAuth2TokenController` | `oauth2-login` (`PUBLIC`) | IP, `auth-per-minute` |
| `GET /oauth2/email-action`, `POST /oauth2/email-action/resend` | `EmailActionController` (+ `EmailVerificationService`) | `oauth2-login` (`PUBLIC`) | IP: `user-per-minute` on the link, `auth-per-minute` on the resend form |
| `GET /.well-known/oauth-authorization-server` | `OAuth2MetadataController` | `oauth2-login` (`PUBLIC`) | IP, `user-per-minute` |
| `/fallback/{service}` | `FallbackController` | internal forward only | — |
| `/swagger-ui.html`, `/v3/api-docs` | springdoc | permitted before the rule table | none |

The gateway's own OpenAPI document (`/v3/api-docs`, shown as **api-gateway** in Swagger UI) covers only the four JSON account endpoints: `springdoc.paths-to-match: /api/auth/**` (tag **Authentication**). The `/oauth2/*` endpoints are not listed (`EmailActionController` is also `@Hidden`); Swagger uses them through its **Authorize** button (security scheme `oauth2`, authorization code with PKCE, client `shopmcp-swagger`, `persist-authorization: true`). That client has `sign-in: google`, so Authorize goes straight to Google's account chooser without the ShopMCP page. There is no `/oauth2/signup` and no JSON sign‑in, refresh or sign‑out endpoint.

## 2. YAML (sketch)

```yaml
spring:
  application:
    name: api-gateway
  cloud:
    gateway:            # ⚠️ VERIFY: may be spring.cloud.gateway.server.webflux in your version
      default-filters:
        - name: CircuitBreaker
          args:
            name: defaultCb
            fallbackUri: forward:/fallback/default
        - name: RequestRateLimiter
          args:
            rate-limiter: "#{@inMemoryTokenBucketRateLimiter}"
            key-resolver: "#{@userKeyResolver}"
      httpclient:
        connect-timeout: 1000
        response-timeout: 5s
      routes:
        - id: product-images
          uri: lb://product-service
          predicates: [ "Path=/api/products/*/images,/api/products/*/images/**" ]
          metadata: { response-timeout: 30000 }
          filters:
            - name: RequestSize
              args: { maxSize: 3MB }
        - id: orders
          uri: lb://order-service
          predicates: [ "Path=/api/orders,/api/orders/**,/api/fulfilments,/api/fulfilments/**,/api/dashboard/**,/api/returns/**,/api/coupons/**,/api/payouts/**,/api/support/**" ]
          metadata: { response-timeout: 30000 }
          filters:
            - name: CircuitBreaker
              args: { name: orderCb, fallbackUri: forward:/fallback/order-service }
        - id: chat
          uri: lb://mcp-chat-client
          predicates: [ "Path=/api/chat/**" ]
          metadata: { response-timeout: 120000 }
          filters:
            - name: RequestRateLimiter
              args:
                rate-limiter: "#{@chatRateLimiter}"
                key-resolver: "#{@userKeyResolver}"
        # … remaining routes follow the table above
```

## 3. Global filters (execution order)

WebFilters run for every request. GlobalFilters run only for requests that match a route (proxied to a service).

| Order | Filter | What it does |
|---|---|---|
| `HIGHEST_PRECEDENCE` (WebFilter) | `CorrelationIdFilter` | Reads `X-Correlation-Id` or generates a UUID; sets it on the downstream request **and** the response; puts it in the Reactor Context |
| `HIGHEST_PRECEDENCE + 10` (WebFilter) | `InternalPathBlockingFilter` | Path is `/internal` or starts with `/internal/` → respond **404** ProblemDetail `RESOURCE_NOT_FOUND`. Stops the chain |
| `HIGHEST_PRECEDENCE + 15` (WebFilter) | `StripInternalHeadersFilter` | Removes client‑sent `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions` from every request, so nobody can impersonate a user (forged headers without a token → `401` on protected routes) |
| `HIGHEST_PRECEDENCE + 30` (WebFilter) | `AuthRateLimitFilter` | Token bucket **per client IP** (`auth-per-minute`, default 10) on `POST /api/auth/**`, `POST /oauth2/authorize`, `POST /oauth2/token`, `POST /oauth2/email-action/resend` and `/oauth2/google/callback`; the other `/oauth2/**` paths and the metadata document get a per‑IP `user-per-minute` bucket → `429 RATE_LIMITED` + `Retry-After`. Runs before security, so it also counts requests that end in `401` |
| `-100` (WebFilter) | Spring Security | JWT validation (signature, `exp`, `iss`, `aud`), then the revocation check (`SessionGuard`, §4.1), then `AccessRuleAuthorizationManager` applies the rule table (§4). Denied → `401`/`403` before any route or local controller runs |
| — | Local controllers | `/api/auth/**`, `/oauth2/**` and `/.well-known/oauth-authorization-server` are answered here (§1.1). The GlobalFilters below do not run for them |
| `HIGHEST_PRECEDENCE + 100` (GlobalFilter) | `RateLimitGlobalFilter` | Token bucket per user (JWT `sub`, client IP when anonymous) on every proxied route → `429` |
| `HIGHEST_PRECEDENCE + 100` (GlobalFilter) | `ForwardedUserFilter` | For a request with a valid token, sets on the proxied request: `X-User-Id` (`sub`), `X-User-Email` and `X-User-Name` (URL‑encoded UTF‑8, omitted when the claim is absent), `X-User-Roles` (sorted, comma‑joined) and `X-User-Permissions` (effective permissions, sorted, comma‑joined). Anonymous requests get none of them. `Authorization` is passed through but services ignore it |
| route | Route filters | Circuit breaker, request size, GET retry |
| `Ordered.LOWEST_PRECEDENCE` (GlobalFilter) | `AccessLogGlobalFilter` | Logs `method path status durationMs userId correlationId routeId` on completion |

## 4. Security rules at the edge

```java
.authorizeExchange(exchange -> exchange
        .pathMatchers("/actuator/health/**").permitAll()
        .pathMatchers(ApiDocsRoutes.PUBLIC_PATHS).permitAll()
        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
        .anyExchange().access(accessRules))
```

Everything else goes through `AccessRuleAuthorizationManager` and the config in `application.yml`, including the gateway's own auth endpoints:

```yaml
      rules:
        - id: auth-signup
          methods: [POST]
          paths: [/api/auth/signup, /api/auth/signup/verification-email]
          access: PUBLIC
        - id: oauth2-login
          methods: [GET, POST]
          paths: [/oauth2/authorize, /oauth2/google, /oauth2/google/callback, /oauth2/cancel, /oauth2/token, /oauth2/email-action, /oauth2/email-action/resend, /.well-known/oauth-authorization-server]
          access: PUBLIC
        - id: auth-session
          methods: [GET, POST]
          paths: [/api/auth/me, /api/auth/logout]
          access: AUTHENTICATED
```

The permission part of the same config:

```yaml
shopmcp:
  gateway:
    access:
      permission-catalog:
        - id: orders:read
          description: View all orders
          scope: DELEGABLE
      roles:
        - id: ADMIN
          name: Administrator
          description: Full platform administration
          permissions: [users:read, orders:read, orders:manage, roles:manage]
      rules:
        - id: orders-read
          methods: [GET]
          paths: [/api/orders, /api/orders/*]
          any-of: [orders:read, orders:read:own]
        - id: orders-deliver
          methods: [POST]
          paths: [/api/orders/*/deliver]
          any-of: [orders:manage]
```
(Abridged; the full catalog and rule table are in [07-roles-and-permissions.md §3](../01-cross-cutting/07-roles-and-permissions.md#3-permission-catalog-master-list) and [02-authentication-authorization.md §5.3](../01-cross-cutting/02-authentication-authorization.md#53-gateway-rule-table).)

| Class | Role |
|---|---|
| `AccessProperties` | Binds `shopmcp.gateway.access`: `permission-catalog` (id, description, scope), `roles` (id, name, description, permissions), `rules` (id, methods, paths, access, any-of). `access` defaults to `PERMISSION`, empty `methods` = any method |
| `AccessPolicy` | Validates at startup and **fails fast** (duplicate ids, unknown permissions, missing scope, rule without paths, `PERMISSION` rule without `any-of`, `PUBLIC`/`AUTHENTICATED` rule with permissions). Compiles rules into `CompiledRule` (Spring `PathPattern`s) and returns the **first** match. `effectivePermissions(jwt)` = permissions of each `roles` claim entry from the yml ∪ `permissions` claim entries that are `DELEGABLE` |
| `AccessRuleAuthorizationManager` | No matching rule → deny. `PUBLIC` → grant. Otherwise requires an authenticated `JwtAuthenticationToken`; `AUTHENTICATED` → grant; `PERMISSION` → grant if any `any-of` entry is in the effective permissions |
| `ForwardedUserFilter` | Forwards the caller to services: `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles`, `X-User-Permissions` |

Denials: with no (or an anonymous) authentication the entry point answers `401 UNAUTHORIZED`; with a valid token the access‑denied handler answers `403 FORBIDDEN`. Both are RFC 9457 ProblemDetails.

### 4.1 Token validation chain

`ShopSecurity.statelessResourceServer` configures the OAuth2 resource server (no session, no CSRF, no form login, no saved request) with the Firebase `ReactiveJwtDecoder` and `SessionCheckingJwtConverter`. For a request that carries `Authorization: Bearer …`:

| Step | Component | Fails with |
|---|---|---|
| 1 | `ReactiveJwtDecoder` (Firebase JWKS): signature, `exp`, `iss`, `aud` | `401 TOKEN_EXPIRED` (expired) or `401 UNAUTHORIZED` (anything else) |
| 2 | `SessionCheckingJwtConverter` → `SessionGuard.check(jwt)`: loads the user's session status (`tokensValidAfter`, `disabled`) from the per‑user cache, or from user-service `GET /internal/auth/users/{sub}/session-status` on a miss. Rejects when `disabled`, or when the token's `auth_time` (falling back to `iat`) is earlier than `tokensValidAfter` (same rule as Firebase's `checkRevoked`). A missing `sub`, or `404 USER_NOT_FOUND` from user-service, also rejects | `401 TOKEN_REVOKED` "The access token was revoked. Sign in again." |
| 3 | `JwtRoleConverter`: `roles` claim → authorities, `JwtAuthenticationToken` | — |
| 4 | `AccessRuleAuthorizationManager` (rule table above) | `401 UNAUTHORIZED` / `403 FORBIDDEN` |

- **Cache:** Caffeine, keyed by user id, `expireAfterWrite = shopmcp.gateway.session-check.cache-ttl` (`30s`), at most 100 000 entries. Only successful answers are cached. `AuthService.logout` calls `SessionGuard.forget(userId)` after user-service revoked the tokens, so the next request on this instance reloads the status and is rejected. Every successful sign‑in (password, Google) and refresh grant also calls `forget(userId)`, so a user who was disabled and re‑enabled, or who just signed in again, is never judged by a status cached before that sign‑in.
- **Fail‑open:** a timeout, connect error, `5xx`, `401` or any other error code from user-service (everything except `404 USER_NOT_FOUND`) accepts the signed token and logs WARN `Session status unavailable, accepting the signed token` with `userId` and `code`. Availability wins over immediate revocation; nothing is cached, so the next request tries again.
- **Public routes too:** the check runs for every request that sends a bearer token, including `PUBLIC` routes, so a revoked token sent to `GET /api/products` is a `401`, not an anonymous request.
- **Services do not repeat it.** They validate no token at all and trust the `X-User-*` headers; they are reachable through the gateway alone (README rule 3).

> **First match wins.** `GET /api/vendors/me` matches `vendor-application-read` (needs `vendors:apply:own`) before `catalog-public` (`GET /api/vendors/*`, public), and `GET /api/users/me` matches `own-profile` before `users-read`. When you add a rule, place it above any broader rule that would otherwise catch its paths.

> **Public rules still forward permissions.** If a caller sends a valid token to a `PUBLIC` route, the token is validated and the `X-User-*` headers (including `X-User-Permissions`) are forwarded, which is how `GET /api/products` shows every status to a holder of `products:read` and only active products to everyone else.

## 5. Rate limiting

| Limiter | Applies to | Key | Capacity | Refill | Response when exceeded |
|---|---|---|---|---|---|
| `AuthRateLimitFilter` (WebFilter), credential bucket | `POST /api/auth/**`, `POST /oauth2/authorize`, `POST /oauth2/token`, `POST /oauth2/email-action/resend`, `GET /oauth2/google/callback` | client IP | `rate-limits.auth-per-minute` (10) | 10 / minute | 429 `RATE_LIMITED`, `Retry-After` |
| `AuthRateLimitFilter` (WebFilter), page bucket | every other `/oauth2/**` request, `/.well-known/oauth-authorization-server` | client IP | `rate-limits.user-per-minute` (120) | 120 / minute | 429 `RATE_LIMITED`, `Retry-After` |
| `RateLimitGlobalFilter` (GlobalFilter) | every proxied route | JWT `sub` (falls back to IP when anonymous) | `rate-limits.user-per-minute` (120) | 120 / minute | 429 |
| chat limiter | `/api/chat/**` (not built) | JWT `sub` | 20 | 20 / minute | 429 |

- `GET /oauth2/authorize`, `GET /oauth2/google`, `POST /oauth2/cancel` and the metadata document check no credentials, so they use the larger per-minute budget (`user-per-minute`), still keyed by client IP. This stops a flood of pending sign-in requests. The Google callback redeems a Google code and calls Google, user-service and Firebase, so it is in the credential bucket.
- `GET /oauth2/email-action` (opening a verification link) checks no password and uses the page bucket. `POST /oauth2/email-action/resend` checks a password and sends an email, so it is in the credential bucket; when that bucket is empty the gateway answers the plain `429 RATE_LIMITED` ProblemDetail, not the form.
- `GET /api/auth/me` makes no downstream call and is not rate limited.
- The IP is the TCP peer address (`ClientKeyResolver`); `X-Forwarded-For` is not read. Behind a load balancer every client shares one bucket until the resolver is taught to trust the proxy.
- In‑memory buckets are **per gateway instance**. With 2+ gateway instances, switch to a Redis‑backed limiter.

## 6. Circuit breakers & fallback
- One Resilience4j circuit breaker per route (`userCb`, `productCb`, `orderCb`, …). It opens at 50 % failures over 20 calls and stays open for 30 s.
- Fallback `forward:/fallback/{service}` → `FallbackController` returns:
```json
{ "type": "https://shopmcp.dev/errors/downstream-unavailable", "title": "Service unavailable",
  "status": 503, "detail": "order-service is temporarily unavailable. Please retry shortly.",
  "code": "DOWNSTREAM_UNAVAILABLE", "correlationId": "…" }
```
with header `Retry-After: 30`.

## 7. CORS & headers
- Allowed origins from `shopmcp.gateway.cors-allowed-origins`. Methods `GET, POST, PUT, PATCH, DELETE, OPTIONS`. Headers `Authorization, Content-Type, Idempotency-Key, X-Correlation-Id`. Exposed `X-Correlation-Id, Location, Retry-After`.
- Response headers: `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: same-origin`, `Strict-Transport-Security` (when served over HTTPS). The policy is `same-origin`, not `no-referrer`: with `no-referrer` browsers send `Origin: null` on the sign‑in form post, and CORS rejects it. The page layout also sets `<meta name="referrer" content="same-origin">`.
- OAuth2 HTML pages (the `/oauth2/authorize` sign‑in page, the `/oauth2/google` "not available" page, error and expiry pages including "Sign‑in expired" with **Start again**, and the `/oauth2/email-action` verification pages) add `Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'` and `Cache-Control: no-store`. Redirects (including the one to Google) and `/oauth2/token` responses are `no-store` too (`/oauth2/token` also sends `Pragma: no-cache`).
