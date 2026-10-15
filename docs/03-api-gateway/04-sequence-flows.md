# API Gateway — Sequence Flows

## 1. Authenticated request (happy path)

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant JW as user-service JWKS
    participant E as Eureka
    participant CS as cart-service

    C->>GW: GET /api/v1/cart (Bearer JWT)
    GW->>GW: InternalPathBlocking - not internal
    GW->>GW: strip X-Internal-Token and X-User-Id
    GW->>GW: add X-Correlation-Id
    opt public keys not cached
        GW->>JW: GET /.well-known/jwks.json
        JW-->>GW: JWKS (cached, refreshed on unknown kid)
    end
    GW->>GW: verify signature, exp, iss, aud
    GW->>GW: rate limit by sub - allowed
    GW->>E: resolve cart-service (cached registry)
    GW->>CS: GET /api/v1/cart (same JWT, X-Correlation-Id)
    CS->>CS: re-validate JWT, load own cart
    CS-->>GW: 200 cart JSON
    GW-->>C: 200 cart JSON + X-Correlation-Id
```
**Notes:** JWKS is fetched once and cached. A token with an unknown `kid` triggers a refresh, which is how key rotation works without restarts.

## 2. Public request (no token)

```mermaid
sequenceDiagram
    autonumber
    actor C as Guest
    participant GW as api-gateway
    participant PS as product-service
    C->>GW: GET /api/v1/products?q=earbuds
    GW->>GW: path is public - skip auth
    GW->>GW: rate limit by IP
    GW->>PS: forward
    PS-->>GW: 200 PageResponse
    GW-->>C: 200
```

## 3. Rejections at the edge

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant S as any service

    alt path starts with /internal/
        C->>GW: GET /internal/v1/carts/{userId}
        GW-->>C: 404 RESOURCE_NOT_FOUND
    else expired token
        C->>GW: GET /api/v1/orders (expired JWT)
        GW-->>C: 401 TOKEN_EXPIRED
    else USER calls admin route
        C->>GW: GET /api/v1/admin/users (roles USER)
        GW-->>C: 403 FORBIDDEN
    else too many requests
        C->>GW: POST /api/v1/auth/signin (11th in a minute)
        GW-->>C: 429 RATE_LIMITED + Retry-After
    end
    Note over GW,S: In every branch the service is never called
```

## 4. Downstream failure → circuit breaker fallback

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant CB as CircuitBreaker orderCb
    participant OS as order-service
    participant FB as FallbackController

    C->>GW: GET /api/v1/orders
    GW->>CB: execute route
    alt circuit CLOSED
        CB->>OS: forward
        OS--xCB: connection refused or timeout
        CB->>CB: record failure
        CB->>FB: forward:/fallback/order-service
    else circuit OPEN
        CB->>FB: short-circuit, no call to order-service
    end
    FB-->>C: 503 DOWNSTREAM_UNAVAILABLE + Retry-After 30
```

## 5. Chat request (long‑running, streamed)

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant GW as api-gateway
    participant CC as mcp-chat-client
    U->>GW: POST /api/v1/chat/stream (JWT)
    GW->>GW: chat rate limit 20 per min
    GW->>CC: forward, response timeout 120 s
    CC-->>GW: text/event-stream (token, tool_call, ... events)
    GW-->>U: stream passed through unbuffered
    CC-->>GW: event done
    GW-->>U: stream closed
```
**Notes:** WebFlux streams SSE end to end without buffering. Do not add response‑body‑modifying filters to the chat route.
