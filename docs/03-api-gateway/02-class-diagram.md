# API Gateway — Class Diagram

```mermaid
classDiagram
    direction LR

    class GatewayApplication {
        +main(String[] args)
    }

    class SecurityConfig {
        +securityWebFilterChain(ServerHttpSecurity http) SecurityWebFilterChain
        +jwtDecoder() ReactiveJwtDecoder
        +jwtAuthenticationConverter() Converter
    }

    class CorsConfig {
        +corsWebFilter() CorsWebFilter
    }

    class RateLimitConfig {
        +authRateLimiter() InMemoryTokenBucketRateLimiter
        +inMemoryTokenBucketRateLimiter() InMemoryTokenBucketRateLimiter
        +chatRateLimiter() InMemoryTokenBucketRateLimiter
        +userKeyResolver() KeyResolver
        +ipKeyResolver() KeyResolver
    }

    class GlobalFilter {
        <<interface>>
        +filter(ServerWebExchange, GatewayFilterChain) Mono~Void~
    }

    class InternalPathBlockingGlobalFilter {
        +filter(ServerWebExchange, GatewayFilterChain) Mono~Void~
        +getOrder() int
    }
    class StripInternalHeadersGlobalFilter {
        -BLOCKED_HEADERS Set~String~
        +filter(ServerWebExchange, GatewayFilterChain) Mono~Void~
    }
    class CorrelationIdGlobalFilter {
        +HEADER String
        +filter(ServerWebExchange, GatewayFilterChain) Mono~Void~
    }
    class AccessLogGlobalFilter {
        +filter(ServerWebExchange, GatewayFilterChain) Mono~Void~
    }

    class RateLimiter {
        <<interface>>
        +isAllowed(String routeId, String key) Mono~Response~
    }
    class InMemoryTokenBucketRateLimiter {
        -ConcurrentHashMap~String, Bucket~ buckets
        -int capacity
        -Duration refillPeriod
        +isAllowed(String routeId, String key) Mono~Response~
    }
    class UserKeyResolver {
        +resolve(ServerWebExchange) Mono~String~
    }
    class IpKeyResolver {
        +resolve(ServerWebExchange) Mono~String~
    }

    class FallbackController {
        +fallback(String service, ServerWebExchange) Mono~ResponseEntity~ProblemDetail~~
    }

    class GatewayErrorWebExceptionHandler {
        +handle(ServerWebExchange, Throwable) Mono~Void~
    }

    GlobalFilter <|.. InternalPathBlockingGlobalFilter
    GlobalFilter <|.. StripInternalHeadersGlobalFilter
    GlobalFilter <|.. CorrelationIdGlobalFilter
    GlobalFilter <|.. AccessLogGlobalFilter
    RateLimiter <|.. InMemoryTokenBucketRateLimiter
    RateLimitConfig --> InMemoryTokenBucketRateLimiter : creates
    RateLimitConfig --> UserKeyResolver : creates
    RateLimitConfig --> IpKeyResolver : creates
    GatewayApplication ..> SecurityConfig
    GatewayApplication ..> CorsConfig
    GatewayApplication ..> RateLimitConfig
```

## Class responsibilities

| Class | Responsibility | Key detail |
|---|---|---|
| `SecurityConfig` | JWT validation and path rules | Uses `jwk-set-uri`; validates `iss` + `aud` with a custom `OAuth2TokenValidator` |
| `InternalPathBlockingGlobalFilter` | Hide internal API | Writes a 404 ProblemDetail and completes the response without calling a route |
| `StripInternalHeadersGlobalFilter` | Prevent header spoofing | `exchange.mutate().request(r -> r.headers(h -> h.remove(...)))` |
| `CorrelationIdGlobalFilter` | Trace IDs | Adds the header to request and response, plus `contextWrite(ctx -> ctx.put("correlationId", id))` |
| `AccessLogGlobalFilter` | One log line per request | Measures duration with `doFinally`; never logs the `Authorization` header |
| `InMemoryTokenBucketRateLimiter` | Rate limiting without Redis | Token bucket per key; sets `X-RateLimit-Remaining` |
| `UserKeyResolver` | Rate‑limit key | `ReactiveSecurityContextHolder` → JWT `sub`; anonymous → IP |
| `FallbackController` | Circuit breaker fallback | `/fallback/{service}` → 503 ProblemDetail + `Retry-After` |
| `GatewayErrorWebExceptionHandler` | Uniform edge errors | 401 (`UNAUTHORIZED`/`TOKEN_EXPIRED`), 403, 404, 429, 504 as RFC 9457 |
