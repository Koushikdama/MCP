# API Gateway

## 1. Purpose
The **single public entry point** (`http://localhost:8080`). It routes `/api/v1/**` to the right service, validates JWTs at the edge, applies rate limits, timeouts and circuit breakers, adds correlation IDs, and blocks internal endpoints. It has **no business logic and no database**.

## 2. Responsibilities
- Route requests by path prefix (see [01-routes-and-filters.md](01-routes-and-filters.md)).
- Validate JWT (signature via JWKS, `exp`, `iss`, `aud`) and reject bad tokens with `401` before they reach services.
- Allow public routes (signup, signin, refresh, JWKS, product/category/vendor browsing).
- **Block `/internal/**` (404)** and **strip `X-Internal-Token` / `X-User-Id`** from incoming requests.
- Generate and propagate `X-Correlation-Id`.
- Rate limiting: auth endpoints per IP, everything else per user.
- Per‑route timeouts, circuit breakers and fallback responses (RFC 9457).
- CORS and security headers.
- Access log (method, path, status, duration, userId, correlationId).

**Not responsible for:** ownership/business authorization (services do that), aggregating responses, storing anything.

## 3. At a glance
| Item | Value |
|---|---|
| Port | 8080 |
| Package | `com.shopmcp.gateway` |
| Eureka name | `api-gateway` |
| Key dependencies | `spring-cloud-starter-gateway` (server‑webflux), `spring-boot-starter-oauth2-resource-server`, `spring-cloud-starter-netflix-eureka-client`, `spring-cloud-starter-circuitbreaker-reactor-resilience4j`, actuator |
| Database | none |

## 4. Configuration

| Env var | Default | Description |
|---|---|---|
| `EUREKA_URL` | `http://localhost:8761/eureka` | Registry |
| `AUTH_JWKS_URI` | `http://localhost:8081/.well-known/jwks.json` | Public keys for JWT validation |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:3000,http://localhost:5173` | Frontend origins |
| `RATE_LIMIT_AUTH_PER_MIN` | `10` | Per IP on `/api/v1/auth/**` |
| `RATE_LIMIT_USER_PER_MIN` | `120` | Per user on everything else |
| `RATE_LIMIT_CHAT_PER_MIN` | `20` | Per user on `/api/v1/chat/**` |

> ⚠️ **VERIFY:** newer Spring Cloud Gateway versions moved route properties from `spring.cloud.gateway.routes` to `spring.cloud.gateway.server.webflux.routes`. Use the prefix your version documents.

## 5. Package structure
```
com.shopmcp.gateway
├── GatewayApplication.java
├── config/
│   ├── SecurityConfig.java            # SecurityWebFilterChain: public vs authenticated paths, JWT
│   ├── CorsConfig.java
│   └── RateLimitConfig.java           # key resolvers + rate limiter beans
├── filter/
│   ├── CorrelationIdGlobalFilter.java
│   ├── InternalPathBlockingGlobalFilter.java
│   ├── StripInternalHeadersGlobalFilter.java
│   └── AccessLogGlobalFilter.java
├── ratelimit/
│   ├── InMemoryTokenBucketRateLimiter.java   # implements RateLimiter (swap for RedisRateLimiter later)
│   ├── UserKeyResolver.java                  # JWT sub
│   └── IpKeyResolver.java
├── controller/
│   └── FallbackController.java       # /fallback/{service} → 503 ProblemDetail
└── exception/
    └── GatewayErrorWebExceptionHandler.java  # 401/403/404/429/5xx as RFC 9457
```

## 6. Rules
1. Gateway path rules are a **first filter**, not the only one. Services re‑validate the JWT and enforce roles and ownership.
2. Never add headers that services trust for authorization (no `X-User-Roles`). Services read the JWT themselves.
3. Retry only `GET` requests (max 2, on 502/503/504/connect errors).
4. Every route has a circuit breaker with a fallback.

## 7. Files
| File | Content |
|---|---|
| [01-routes-and-filters.md](01-routes-and-filters.md) | Route table, YAML, filters, rate limits, timeouts (replaces the ER file, since there's no DB) |
| [02-class-diagram.md](02-class-diagram.md) | Classes and their relationships |
| [03-api-endpoints.md](03-api-endpoints.md) | Edge behaviour per route group + gateway‑owned endpoints |
| [04-sequence-flows.md](04-sequence-flows.md) | Request lifecycle, failures |
