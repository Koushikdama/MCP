# API Gateway — Routes & Filters

## 1. Route table

| Route id | Predicates (Path) | Target | Timeout | Rate limit key | Notes |
|---|---|---|---|---|---|
| `auth` | `/api/v1/auth/**` | `lb://user-service` | 5 s | IP (10/min) | Public except signout |
| `jwks` | `/.well-known/jwks.json` | `lb://user-service` | 3 s | IP | Public, cacheable |
| `users` | `/api/v1/users/**`, `/api/v1/admin/users/**`, `/api/v1/admin/roles/**`, `/api/v1/admin/permissions` | `lb://user-service` | 5 s | user | Role management (ADMIN only) |
| `vendors` | `/api/v1/vendors/**`, `/api/v1/admin/vendors/**` | `lb://vendor-service` | 5 s | user/IP | GET list/detail public |
| `product-images` | `/api/v1/vendor/products/*/images/**` | `lb://product-service` | 30 s | user | Request size ≤ 3 MB (image upload) |
| `products` | `/api/v1/products/**`, `/api/v1/categories/**`, `/api/v1/vendor/products/**`, `/api/v1/admin/products/**`, `/api/v1/admin/categories/**` | `lb://product-service` | 5 s | user/IP | GET products/categories public |
| `inventory` | `/api/v1/vendor/inventory/**`, `/api/v1/admin/inventory/**` | `lb://inventory-service` | 5 s | user | |
| `cart` | `/api/v1/cart/**` | `lb://cart-service` | 5 s | user | |
| `orders` | `/api/v1/orders/**`, `/api/v1/vendor/orders/**`, `/api/v1/admin/orders/**` | `lb://order-service` | 15 s | user | Checkout/pay call several services |
| `payments` | `/api/v1/payments/**`, `/api/v1/admin/payments/**` | `lb://payment-service` | 5 s | user | |
| `notifications` | `/api/v1/notifications/**` | `lb://notification-service` | 5 s | user | |
| `chat` | `/api/v1/chat/**` | `lb://mcp-chat-client` | **120 s** | user (20/min) | LLM + tool calls are slow; SSE streaming |
| `internal-block` | `/internal/**` | — | — | — | Handled by `InternalPathBlockingGlobalFilter` → 404 |

> Route order matters: `product-images` must come **before** `products` because both match image paths.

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
        - id: auth
          uri: lb://user-service
          predicates: [ "Path=/api/v1/auth/**" ]
          filters:
            - name: RequestRateLimiter
              args:
                rate-limiter: "#{@authRateLimiter}"
                key-resolver: "#{@ipKeyResolver}"
        - id: product-images
          uri: lb://product-service
          predicates: [ "Path=/api/v1/vendor/products/*/images/**" ]
          metadata: { response-timeout: 30000 }
          filters:
            - name: RequestSize
              args: { maxSize: 3MB }
        - id: orders
          uri: lb://order-service
          predicates: [ "Path=/api/v1/orders/**,/api/v1/vendor/orders/**,/api/v1/admin/orders/**" ]
          metadata: { response-timeout: 15000 }
          filters:
            - name: CircuitBreaker
              args: { name: orderCb, fallbackUri: forward:/fallback/order-service }
        - id: chat
          uri: lb://mcp-chat-client
          predicates: [ "Path=/api/v1/chat/**" ]
          metadata: { response-timeout: 120000 }
          filters:
            - name: RequestRateLimiter
              args:
                rate-limiter: "#{@chatRateLimiter}"
                key-resolver: "#{@userKeyResolver}"
        # … remaining routes follow the table above
```

## 3. Global filters (execution order)

| Order | Filter | What it does |
|---|---|---|
| `-200` | `InternalPathBlockingGlobalFilter` | Path starts with `/internal/` → respond **404** ProblemDetail `RESOURCE_NOT_FOUND`. Stops the chain |
| `-150` | `StripInternalHeadersGlobalFilter` | Removes `X-Internal-Token`, `X-User-Id` from the incoming request |
| `-100` | `CorrelationIdGlobalFilter` | Reads `X-Correlation-Id` or generates a UUID; sets it on the downstream request **and** the response; puts it in the Reactor Context |
| (security) | Spring Security WebFilter | JWT validation, public/authenticated path rules (runs as a WebFilter before gateway filters) |
| `+0` | Route filters | Rate limiter, circuit breaker, request size, retry |
| `Ordered.LOWEST_PRECEDENCE` | `AccessLogGlobalFilter` | Logs `method path status durationMs userId correlationId routeId` on completion |

## 4. Security rules at the edge

```java
.authorizeExchange(ex -> ex
    .pathMatchers("/actuator/health/**").permitAll()
    .pathMatchers("/.well-known/jwks.json").permitAll()
    .pathMatchers(HttpMethod.POST, "/api/v1/auth/signup", "/api/v1/auth/signin", "/api/v1/auth/refresh").permitAll()
    .pathMatchers(HttpMethod.GET, "/api/v1/products/**", "/api/v1/categories/**", "/api/v1/vendors", "/api/v1/vendors/*").permitAll()
    .pathMatchers("/api/v1/admin/**").access(AdminAccess::adminOrAnyPermission)   // ROLE_ADMIN or ≥1 catalog permission
    .pathMatchers("/api/v1/vendor/**").hasRole("VENDOR")
    .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()          // CORS preflight
    .anyExchange().authenticated())
```
```java
// AdminAccess: coarse edge check. Services do the fine-grained @PreAuthorize("hasAuthority('…')")
static Mono<AuthorizationDecision> adminOrAnyPermission(Mono<Authentication> auth, AuthorizationContext ctx) {
    return auth.map(a -> new AuthorizationDecision(a.getAuthorities().stream()
        .map(GrantedAuthority::getAuthority)
        .anyMatch(g -> g.equals("ROLE_ADMIN") || Permission.isPermission(g))));
}
```
> Custom roles mean the gateway can't know *which* admin endpoint a role may call. It only keeps plain customers out, and the owning service checks the exact permission. See [07-roles-and-permissions.md](../01-cross-cutting/07-roles-and-permissions.md).

> `/api/v1/vendors/*` is public **only for GET**, but `GET /api/v1/vendors/me` also matches it. Vendor-service still requires authentication for `/me`, which shows why services must enforce their own rules.

## 5. Rate limiting

| Limiter | Key | Capacity | Refill | Response when exceeded |
|---|---|---|---|---|
| `authRateLimiter` | client IP | 10 | 10 / minute | 429 `RATE_LIMITED`, `Retry-After` |
| `inMemoryTokenBucketRateLimiter` | JWT `sub` (falls back to IP when anonymous) | 120 | 120 / minute | 429 |
| `chatRateLimiter` | JWT `sub` | 20 | 20 / minute | 429 |

In‑memory buckets are **per gateway instance**. With 2+ gateway instances, switch to `RedisRateLimiter`, which only needs config changes.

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
- Allowed origins from `CORS_ALLOWED_ORIGINS`. Methods `GET, POST, PUT, PATCH, DELETE, OPTIONS`. Headers `Authorization, Content-Type, Idempotency-Key, X-Correlation-Id`. Exposed `X-Correlation-Id, Location, Retry-After`.
- Response headers: `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Strict-Transport-Security` (when served over HTTPS).
