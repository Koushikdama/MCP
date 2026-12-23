# 02 — System Architecture

## 1. High‑level diagram

```mermaid
flowchart LR
    subgraph Clients
        PM[Postman / Web / Mobile]
        CU[Chat user]
    end

    subgraph Chat["Chat layer"]
        CC["mcp-chat-client :8091<br/>Spring AI ChatClient + MCP client"]
        LLM[(LLM provider<br/>Anthropic Claude)]
        MS["mcp-server :8090<br/>MCP tools"]
    end

    subgraph Edge
        GW["api-gateway :8080<br/>Spring Cloud Gateway"]
        DS["discovery-server :8761<br/>Eureka"]
    end

    subgraph Services
        US[user-service :8081]
        VS[vendor-service :8082]
        PS[product-service :8083]
        IS[inventory-service :8084]
        CS[cart-service :8085]
        OS[order-service :8086]
        PY[payment-service :8087]
        NS[notification-service :8088]
    end

    subgraph Data["MySQL 8.4 (one database per service)"]
        UDB[(user_db)]
        VDB[(vendor_db)]
        PDB[(product_db)]
        IDB[(inventory_db)]
        CDB[(cart_db)]
        ODB[(order_db)]
        PYDB[(payment_db)]
        NDB[(notification_db)]
        CHDB[(chat_db)]
    end

    GH[(GitHub repo<br/>product images)]

    PM -->|HTTPS + JWT| GW
    CU -->|POST /api/chat + JWT| CC
    CC <-->|prompt / tool calls| LLM
    CC -->|MCP Streamable HTTP + JWT| MS
    MS -->|REST + same JWT| GW
    CC --- CHDB

    GW --> US & VS & PS & IS & CS & OS & PY & NS
    GW -. lookup .-> DS

    US --- UDB
    VS --- VDB
    PS --- PDB
    IS --- IDB
    CS --- CDB
    OS --- ODB
    PY --- PYDB
    NS --- NDB
    PS -->|Contents API| GH

    OS -->|internal| CS & PS & IS & PY & US & NS
    CS -->|internal| PS & IS
    PS -->|internal| VS & IS
    VS -->|internal| US & PS & NS
    IS -->|internal| VS & NS
    NS -->|internal| US & VS
```

All services register with Eureka. WebClient calls use `lb://<service-name>`, which is resolved through Eureka by Spring Cloud LoadBalancer.

## 2. Service catalog

| Service | Port | DB | Owns (source of truth) | Calls (internal) |
|---|---|---|---|---|
| discovery-server | 8761 | — | Service registry | — |
| api-gateway | 8080 | — | Routing, edge security (token validation, revocation check after logout or disable, and the access rule table that decides who may call each endpoint), rate limiting, **public auth**: `/api/auth/*` and the OAuth2 authorization‑code + PKCE server `/oauth2/*` | Every service (routing); user-service `/internal/auth/**` and Firebase Auth REST (auth) |
| user-service | 8081 | user_db | Users, roles, addresses; in this build creates Firebase accounts, sets claims, checks sessions, revokes them and reports their status (`tokensValidAfter`, disabled) for the gateway (`/internal/auth/**`). No public auth endpoints, no passwords or signing keys | notification (WELCOME, fire‑and‑forget) |
| vendor-service | 8082 | vendor_db | Vendor applications and store profiles | user (grant role), product (hide/show products on suspend), notification |
| product-service | 8083 | product_db | Categories, products, product images | vendor (resolve vendor), inventory (create record, availability) |
| inventory-service | 8084 | inventory_db | Stock levels, reservations, stock movements | vendor (resolve vendor for ownership), notification (low stock) |
| cart-service | 8085 | cart_db | Cart lines (`productId`, `quantity`) | product (live details), inventory (availability) |
| order-service | 8086 | order_db | Orders, order items, status history | cart, product, inventory, payment, user (address), notification |
| payment-service | 8087 | payment_db | Payments, refunds | — |
| notification-service | 8088 | notification_db | Notifications | user (admin list, email), vendor (vendor → user) |
| mcp-server | 8090 | — | Tool definitions | api-gateway (public API with user JWT) |
| mcp-chat-client | 8091 | chat_db | Conversations, messages | LLM provider, mcp-server |

**Rule:** a service never reads another service's database. If it needs data, it calls that service's API.

## 3. Communication styles

| From → To | Path | Auth | Why |
|---|---|---|---|
| External client → gateway | `/api/**` | `Authorization: Bearer <user JWT>` (or public) | Single public entry point |
| Gateway → service | same path | `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles`, `X-User-Permissions` set by the gateway on authenticated requests (client copies stripped); `Authorization` passed through but ignored | Only the gateway validates the token. Services trust the `X-User-*` headers and use them to scope data. Service ports must not be reachable from outside: services bind `127.0.0.1`, and with Docker Compose / Kubernetes only the gateway is exposed ([02 §5.4](../01-cross-cutting/02-authentication-authorization.md#54-gateway-trust-model)) |
| Service → service | `/internal/**` via the base URL in `shopmcp.services.*` | No token: protected by the network. `X-Correlation-Id` (+ `X-User-Id` when there is a real gateway user) | Works for user flows **and** scheduled jobs that have no user token |
| Chat client → MCP server | `/mcp` | User JWT | MCP server acts **as** the user |
| MCP server → gateway | `/api/**` | Same user JWT | Reuses all public authorization rules |

The gateway **rejects every `/internal/**` request** with `404`, so internal endpoints cannot be reached from outside. Details: [03-inter-service-communication.md](../01-cross-cutting/03-inter-service-communication.md).

## 4. Key end‑to‑end flows

### 4.1 Checkout → payment (orchestrated by order‑service)

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant GW as api-gateway
    participant OS as order-service
    participant CS as cart-service
    participant US as user-service
    participant PS as product-service
    participant IS as inventory-service
    participant PY as payment-service
    participant NS as notification-service

    U->>GW: POST /api/orders/checkout (Idempotency-Key, addressId)
    GW->>OS: forward (JWT validated)
    OS->>OS: idempotency check (userId + key)
    OS->>CS: GET /internal/carts/{userId}
    OS->>US: GET /internal/users/{userId}/addresses/{addressId}
    OS->>PS: POST /internal/products/batch
    OS->>OS: compute totals, save order PENDING_PAYMENT
    OS->>IS: POST /internal/inventory/reservations
    alt stock OK
        IS-->>OS: 201 RESERVED (expiresAt)
        OS->>CS: DELETE /internal/carts/{userId}
        OS-->>U: 201 order PENDING_PAYMENT
    else insufficient stock
        IS-->>OS: 409 INSUFFICIENT_STOCK
        OS->>OS: mark order CANCELLED (OUT_OF_STOCK)
        OS-->>U: 409 INSUFFICIENT_STOCK
    end

    U->>GW: POST /api/orders/{id}/pay (Idempotency-Key, cardToken)
    GW->>OS: forward
    OS->>PY: POST /internal/payments
    alt payment succeeded
        OS->>IS: POST /internal/inventory/reservations/{id}/commit
        OS->>OS: status CONFIRMED
        OS--)NS: POST /internal/notifications (ORDER_CONFIRMED, async)
        OS-->>U: 200 CONFIRMED
    else declined
        OS->>OS: status PAYMENT_FAILED (retry allowed until expiry)
        OS-->>U: 402 PAYMENT_DECLINED
    end
```

### 4.2 Chat request with role enforcement

```mermaid
sequenceDiagram
    autonumber
    actor U as User (role USER)
    participant CC as mcp-chat-client
    participant LLM as LLM
    participant MS as mcp-server
    participant GW as api-gateway
    participant US as user-service

    U->>CC: POST /api/chat "show all users" (JWT)
    CC->>CC: validate JWT, roles=[USER]
    CC->>CC: filter tools: drop admin_* tools (layer 1)
    CC->>LLM: messages + allowed tools only
    LLM-->>CC: no suitable tool, explains it can't list users
    CC-->>U: "Sorry, listing users is only available to administrators."

    Note over U,US: If the LLM somehow still calls admin_list_users:
    CC->>MS: tools/call admin_list_users (JWT)
    MS->>MS: role check fails (layer 2) → tool error FORBIDDEN
    MS--xGW: (never called)
    Note over GW,US: Even if layer 2 had a bug, the gateway rule users-read answers GET /api/users with 403 (layer 3)
```

## 5. Architectural decisions (ADR summary)

| # | Decision | Reason | Trade‑off |
|---|---|---|---|
| ADR‑01 | Reactive WebFlux everywhere | High concurrency with few threads; long LLM / GitHub calls don't block threads | Steeper learning curve; never block the event loop |
| ADR‑02 | Layered packages (`controller/service/repository`) | Familiar, fast to build, easy to onboard | Less isolation than hexagonal. Keep DB code inside `repository/` so a DB migration stays contained |
| ADR‑03 | Database per service on one MySQL server | Loose coupling, independent schemas | No cross‑service joins; consistency is coordinated by order‑service |
| ADR‑04 | Synchronous WebClient + orchestration instead of Kafka | Simpler to build and debug for v1 | Temporal coupling. Mitigated with timeouts, circuit breakers, compensation and expiry jobs |
| ADR‑05 | RS256 JWT + JWKS endpoint, validated **only at the gateway** | One place validates tokens (this build: Firebase ID tokens via Google's JWKS); services trust the gateway's `X-User-*` headers. Moving to OAuth/Keycloak later = change the gateway's decoder | Service ports must be private (network rule is mandatory) |
| ADR‑06 | Separate inventory‑service | Stock changes far more often than catalog data and needs concurrency control (reservations) | Extra hop when showing availability |
| ADR‑07 | MCP server calls the **public gateway API** with the user's JWT | One authorization model for REST and chat; no privileged back door | Extra network hop |
| ADR‑08 | Chat client is a separate Spring Boot app | LLM cost, latency and secrets are isolated; the MCP server can be reused by other hosts (Claude Desktop, IDEs) | One more deployable |
| ADR‑09 | GitHub as temporary image storage behind `ImageStorageClient` | Free and quick for development | Not a CDN, API rate limits, commits serialize; replace before production |
