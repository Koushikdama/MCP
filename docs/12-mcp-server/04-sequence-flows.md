# 12.04 — Sequence Flows

Participants used below:

| Alias | Component |
|---|---|
| `H` | MCP host: mcp-chat-client (or Inspector / Claude Desktop) |
| `SEC` | Spring Security filter chain in mcp-server (JWT validation) |
| `MS` | MCP SDK transport + dispatcher in mcp-server |
| `T` | The tool class (`CatalogTools`, `OrderTools`, …) incl. `RequestContextExtractor` |
| `TG` | `ToolGuard` (+ `ToolAccessRules` from shopmcp-common) |
| `GC` | `GatewayClient` |
| `GW` | api-gateway (then the owning service) |

## 1. Handshake (`initialize` → `tools/list`)

```mermaid
sequenceDiagram
    autonumber
    participant H as MCP host
    participant SEC as Security filter
    participant MS as MCP transport
    H->>SEC: POST /mcp initialize (Authorization Bearer JWT)
    SEC->>SEC: validate JWT via cached JWKS (sig, exp, iss, aud)
    alt invalid or missing token
        SEC-->>H: 401 UNAUTHORIZED or TOKEN_EXPIRED (ProblemDetail)
    else valid
        SEC->>MS: forward request
        MS->>MS: contextExtractor copies Authorization, X-Chat-Message-Id, X-Correlation-Id
        MS->>MS: create session, negotiate protocolVersion
        MS-->>H: 200 result capabilities + serverInfo, header Mcp-Session-Id
        H->>SEC: POST /mcp notifications/initialized (Mcp-Session-Id)
        SEC->>MS: forward
        MS-->>H: 202 Accepted
        H->>SEC: POST /mcp tools/list
        SEC->>MS: forward
        MS-->>H: 200 all 37 tool definitions with inputSchema and annotations
    end
```
**Notes**
- The same tool list is returned to every user. The chat client filters it with `ToolAccessRules` against the JWT roles and permissions (layer 1).
- `initialize` needs a valid user JWT, so the chat client initializes **lazily on the first user request** (see [13 README](../13-mcp-chat-client/README.md)).
- An unknown/expired session id → `404` → the client re‑initializes.

## 2. `search_products` (read tool)

```mermaid
sequenceDiagram
    autonumber
    participant H as MCP host
    participant MS as MCP transport
    participant T as CatalogTools
    participant TG as ToolGuard
    participant GC as GatewayClient
    participant GW as api-gateway / product-service
    H->>MS: tools/call search_products query=wireless earbuds, maxPrice=2000, sort=PRICE_ASC
    MS->>T: searchProducts(ctx, args)
    T->>T: RequestContextExtractor decodes JWT, userId + roles [USER] + permissions []
    T->>TG: check(SEARCH_PRODUCTS, ctx) and validate args
    TG-->>T: ok (requires USER, size within 1..10)
    T->>GC: get /api/v1/products?q=...&maxPrice=2000&sort=price,asc&size=5
    GC->>GW: GET with same Bearer JWT + X-Correlation-Id (timeout 5 s, retry 2 on connect/503)
    GW-->>GC: 200 PageResponse of ProductResponse
    GC-->>T: PageDto of ProductDto
    T->>T: ToolResultFormatter keeps 5 items, price + currency, inStock
    T-->>MS: CallToolResult isError=false, compact JSON
    MS-->>H: 200 result
```
**Notes**: product search is public at the gateway, but the token is still forwarded (harmless, and consistent). `inStock: null` when inventory is degraded.

## 3. `add_to_cart` (additive write, no confirmation)

```mermaid
sequenceDiagram
    autonumber
    participant H as MCP host
    participant T as CartTools
    participant TG as ToolGuard
    participant GC as GatewayClient
    participant GW as api-gateway / cart-service
    H->>T: tools/call add_to_cart productId=9b2f..., quantity=1
    T->>TG: check(ADD_TO_CART), requireUuid, requireRange(quantity, 1, 10)
    TG-->>T: ok
    T->>GC: post /api/v1/cart/items body productId + quantity
    GC->>GW: POST with Bearer JWT (timeout 10 s, no retry)
    alt added
        GW-->>GC: 201 CartResponse (live prices)
        GC-->>T: CartDto
        T-->>H: isError=false, added line + cart total 2647.00 INR
    else quantity above 10 in total
        GW-->>GC: 400 MAX_QUANTITY_EXCEEDED
        T-->>H: isError=true, code MAX_QUANTITY_EXCEEDED, hint offer 10 or less
    else product inactive or vendor suspended
        GW-->>GC: 409 PRODUCT_NOT_PURCHASABLE
        T-->>H: isError=true, hint suggest alternatives
    end
```
**Notes**: not idempotent (adding again increments). Writes are never retried automatically.

## 4. `checkout` with two‑turn confirmation

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant H as mcp-chat-client + LLM
    participant T as OrderTools
    participant TG as ToolGuard
    participant IK as IdempotencyKeyFactory
    participant GC as GatewayClient
    participant GW as api-gateway / order-service
    U->>H: message M1 "place my order to my Bengaluru address"
    H->>T: tools/call checkout addressId=a1f3... (no confirm), X-Chat-Message-Id M1
    T->>TG: check(CHECKOUT) requires USER, ok
    T->>TG: requireConfirmation(confirm=null)
    TG->>GC: preview reads, GET /api/v1/cart and GET /api/v1/users/me/addresses
    GC->>GW: two GETs with Bearer JWT
    GW-->>GC: cart 2 items 2647.00 INR, address found
    TG-->>T: ToolRejectedException CONFIRMATION_REQUIRED with preview
    T-->>H: isError=true, preview items, total, shipTo
    H-->>U: "Place order for 2 items, Rs 2,647, to 12 MG Road Bengaluru? Yes or no"
    U->>H: message M2 "yes"
    H->>T: tools/call checkout addressId=a1f3..., confirm=true, X-Chat-Message-Id M2
    T->>TG: check + requireConfirmation(confirm=true) ok
    T->>IK: forTool(ctx, checkout, null)
    IK-->>T: UUIDv5 of userId:M2:checkout:
    T->>GC: post /api/v1/orders/checkout body addressId + Idempotency-Key
    GC->>GW: POST (timeout 10 s, 1 retry on connect error only)
    alt stock reserved
        GW-->>GC: 201 order PENDING_PAYMENT, payBefore 10:30Z
        T-->>H: isError=false, orderId, ORD-20261014-7KQ2M9, next ask for payment method
        H-->>U: "Order ORD-20261014-7KQ2M9 placed. Pay by card or UPI within 15 min?"
    else insufficient stock
        GW-->>GC: 409 INSUFFICIENT_STOCK with unavailableItems
        T-->>H: isError=true, details.unavailableItems, hint offer to reduce quantity
    else LLM repeats the call in the same message M2
        H->>T: tools/call checkout confirm=true again (same M2)
        T->>GC: same Idempotency-Key
        GW-->>GC: 201 original order replayed, no second order
    end
```
**Notes**
- The preview uses **read‑only** calls. Nothing changes before `confirm=true`.
- Same message + same key + different `addressId` → `422 IDEMPOTENCY_KEY_REUSED` → hint "already placed in this turn".
- With `strict-ticket: true`, step 13 would also check that a preview was issued in an *earlier* message (M1 ≠ M2).

## 5. `pay_order` declined

```mermaid
sequenceDiagram
    autonumber
    participant H as MCP host
    participant T as OrderTools
    participant TG as ToolGuard
    participant GC as GatewayClient
    participant GW as api-gateway / order-service
    participant PY as payment-service
    H->>T: tools/call pay_order orderId=e7c1..., method=CARD, cardToken=tok_fail, confirm=true
    T->>TG: check access, cross-field rule CARD needs cardToken, confirm ok
    T->>T: Idempotency-Key = UUIDv5(userId:msgId:pay_order:e7c1...)
    T->>GC: post /api/v1/orders/e7c1.../pay with Idempotency-Key
    GC->>GW: POST (timeout 10 s)
    GW->>PY: POST /internal/v1/payments (by order-service)
    PY-->>GW: 201 status FAILED (decline is not an HTTP error internally)
    GW-->>GC: 402 PAYMENT_DECLINED, order now PAYMENT_FAILED
    GC-->>T: GatewayException 402
    T->>T: ToolErrorMapper maps PAYMENT_DECLINED, hint ask for another method
    T-->>H: isError=true, code PAYMENT_DECLINED, retryable=false
    Note over H,T: The LLM asks the user for another card or UPI. The retry comes in a NEW message, so a new key and a new payment attempt
```
**Notes**: `cardToken` is never logged. A retry within the same message with a different card → `422 IDEMPOTENCY_KEY_REUSED` (by design: a new payment instrument should come from the user, i.e. a new message).

## 6. Plain USER calls `admin_list_users` → `TOOL_FORBIDDEN` (layer 2)

```mermaid
sequenceDiagram
    autonumber
    participant H as External host (no tool filtering)
    participant T as AdminTools
    participant TG as ToolGuard
    participant GC as GatewayClient
    participant GW as api-gateway
    H->>T: tools/call admin_list_users (JWT roles [USER], permissions [])
    T->>T: RequestContextExtractor, roles [USER], permissions []
    T->>TG: check(ADMIN_LIST_USERS, ctx)
    TG->>TG: ToolAccessRules requires users:read, not held, not ADMIN
    TG-->>T: ToolRejectedException TOOL_FORBIDDEN (required users:read)
    T-->>H: isError=true, code TOOL_FORBIDDEN, hint explain politely
    Note over GC,GW: GatewayClient is never called. Even if it were, GET /api/v1/admin/users would return 403 FORBIDDEN (layer 3)
```
**Notes**: metric `mcp_tool_forbidden_total{tool="admin_list_users",required="users:read"}` is incremented. Logged at WARN with `userId` (possible probing).

## 7. ADMIN calls `admin_list_users` (success)

```mermaid
sequenceDiagram
    autonumber
    participant H as mcp-chat-client
    participant T as AdminTools
    participant TG as ToolGuard
    participant GC as GatewayClient
    participant GW as api-gateway / user-service
    H->>T: tools/call admin_list_users status=ACTIVE (JWT roles [USER, ADMIN], permissions = full catalog)
    T->>TG: check(ADMIN_LIST_USERS) requires users:read, ok, requireOneOf(status)
    T->>GC: get /api/v1/admin/users?status=ACTIVE&page=0&size=10
    GC->>GW: GET with admin JWT
    GW->>GW: edge rule ROLE_ADMIN or any permission, then user-service @PreAuthorize hasAuthority users:read
    GW-->>GC: 200 PageResponse total 134
    T->>T: format 10 users, total 134, hasMore true
    T-->>H: isError=false
```

## 8. Token expired

```mermaid
sequenceDiagram
    autonumber
    participant H as MCP host
    participant SEC as Security filter
    participant T as Tool
    participant GC as GatewayClient
    participant GW as api-gateway
    alt expired before the request
        H->>SEC: POST /mcp tools/call (expired JWT)
        SEC-->>H: 401 TOKEN_EXPIRED, WWW-Authenticate Bearer
        Note over H: chat client maps this to a reply asking the user to sign in again
    else expires during a long tool call
        H->>SEC: POST /mcp tools/call (JWT valid for 1 more second)
        SEC->>T: forward
        T->>T: RequestContextExtractor decodes again, still valid
        T->>GC: GET /api/v1/orders
        GC->>GW: request arrives after exp
        GW-->>GC: 401 TOKEN_EXPIRED
        T-->>H: isError=true, code TOKEN_EXPIRED, hint session expired, sign in again, do not retry
    end
```
**Notes**: mcp-server never refreshes tokens (it has no refresh token). The 15‑minute TTL is a deliberate trade‑off. The chat UI handles refresh **before** sending a message.

## 9. Downstream unavailable (503)

```mermaid
sequenceDiagram
    autonumber
    participant H as MCP host
    participant T as OrderTools
    participant GC as GatewayClient
    participant CB as Circuit breaker gateway
    participant GW as api-gateway
    H->>T: tools/call list_my_orders
    T->>GC: get /api/v1/orders
    GC->>CB: permitted?
    alt circuit closed
        GC->>GW: GET
        GW-->>GC: 503 DOWNSTREAM_UNAVAILABLE (order-service down), Retry-After 30
        GC->>GW: retry 1 after 200 ms backoff (GET only)
        GW-->>GC: 503 again
        GC->>GW: retry 2 after 400 ms
        GW-->>GC: 503 again
        GC-->>T: GatewayException 503
    else circuit open
        CB-->>GC: CallNotPermittedException
        GC-->>T: error, no network call
    end
    T->>T: ToolErrorMapper DOWNSTREAM_UNAVAILABLE, retryable=true
    T-->>H: isError=true, hint temporarily unavailable, try again in a minute, retry at most once
```
**Notes**
- Writes are not retried, except `checkout`/`pay_order` once on **connect** errors (key makes it safe).
- A timeout on a write other than checkout/pay returns `DOWNSTREAM_TIMEOUT` with `retryable=false` and the hint "outcome unknown, check with a get/list tool first".
- The circuit opens at 50 % failures over 20 calls and stays open 30 s (same rule as every service).

## 10. Custom role: `SUPPORT_AGENT` reads users, is refused `admin_set_user_status`

In this example the admin created `SUPPORT_AGENT` with **only `users:read`**. The caller is an external host (Inspector), which doesn't filter tools, so the request reaches layer 2. In mcp-chat-client the second tool would not even be offered ([13.04 §10](../13-mcp-chat-client/04-sequence-flows.md)).

```mermaid
sequenceDiagram
    autonumber
    participant H as External host (no tool filtering)
    participant T as AdminTools
    participant TG as ToolGuard
    participant AR as ToolAccessRules (shopmcp-common)
    participant GC as GatewayClient
    participant GW as api-gateway / user-service
    H->>T: tools/call admin_list_users search=rahul (JWT roles USER, SUPPORT_AGENT, permissions users:read)
    T->>T: RequestContextExtractor, roles [USER, SUPPORT_AGENT], permissions [users:read]
    T->>TG: check(ADMIN_LIST_USERS, ctx)
    TG->>AR: requirementFor(admin_list_users)
    AR-->>TG: HasPermission users:read
    TG-->>T: ok (permission held)
    T->>GC: get /api/v1/admin/users?search=rahul&page=0&size=10
    GC->>GW: GET with the agent's JWT
    GW->>GW: edge rule ROLE_ADMIN or any permission, ok
    GW->>GW: user-service @PreAuthorize hasAuthority users:read, ok
    GW-->>GC: 200 PageResponse total 1
    T-->>H: isError=false, Rahul Verma, userId 8d7c...
    H->>T: tools/call admin_set_user_status userId=8d7c..., status=DISABLED, reason=..., confirm=true
    T->>TG: check(ADMIN_SET_USER_STATUS, ctx)
    TG->>AR: requirementFor(admin_set_user_status)
    AR-->>TG: HasPermission users:manage
    TG->>TG: users:manage not in permissions, roles lack ADMIN
    TG-->>T: ToolRejectedException TOOL_FORBIDDEN, details.required users:manage
    T-->>H: isError=true, TOOL_FORBIDDEN, hint name users:manage and suggest asking an administrator
    Note over GC,GW: Gateway NOT called, not even the preview read. confirm=true changes nothing because the access check runs first. Had it been called, user-service would answer 403 FORBIDDEN (layer 3)
```
**Notes**
- The decision comes only from the JWT claims and the shared `ToolAccessRules`. mcp-server never calls user-service to look up roles.
- If an admin adds `users:manage` to `SUPPORT_AGENT` now, the agent's **current** token still lacks it, so they keep getting `TOOL_FORBIDDEN` until their next sign‑in/refresh (≤ 15 min). The hint tells the model to say so.
- Metric `mcp_tool_forbidden_total{tool="admin_set_user_status",required="users:manage"}`, WARN log with `userId`.

## 11. ADMIN via chat: create a `SUPPORT_AGENT` role and give it to Meera

Admin message M1: *"create a SUPPORT_AGENT role that can view users and orders and give it to meera@shopmcp.dev"*. Two destructive tools → two confirmations. One combined "yes" isn't used: the `admin_assign_role` preview needs the role to exist and the user to be resolved, and with `strict-ticket: true` each tool needs its own earlier preview anyway.

```mermaid
sequenceDiagram
    autonumber
    actor A as Admin (roles USER, ADMIN)
    participant H as mcp-chat-client + LLM
    participant RT as RoleTools / AdminTools
    participant TG as ToolGuard
    participant GC as GatewayClient
    participant GW as api-gateway / user-service
    A->>H: M1 "create a SUPPORT_AGENT role that can view users and orders and give it to meera@shopmcp.dev"
    H->>RT: tools/call admin_list_permissions (X-Chat-Message-Id M1)
    RT->>TG: check requires ADMIN, ok
    RT->>GC: get /api/v1/admin/permissions
    GC->>GW: GET (admin JWT)
    GW-->>GC: 200 11 permissions
    RT-->>H: 11 permissions + chatTools from ToolAccessRules
    H->>H: LLM maps view users to users:read and view orders to orders:read
    H->>RT: tools/call admin_create_role name=SUPPORT_AGENT, permissions [users:read, orders:read], no confirm
    RT->>TG: check requires ADMIN ok, name pattern ok, not reserved, permissions in enum
    TG->>GC: preview read, GET /api/v1/admin/roles?search=SUPPORT_AGENT
    GC->>GW: GET
    GW-->>GC: 200 no exact match
    TG-->>RT: CONFIRMATION_REQUIRED with preview
    RT-->>H: isError=true, preview name, permissions, unlocksChatTools
    H-->>A: "Create role SUPPORT_AGENT with users:read and orders:read? Then I'll give it to Meera. Yes or no"
    A->>H: M2 "yes"
    H->>RT: tools/call admin_create_role ..., confirm=true (X-Chat-Message-Id M2)
    RT->>TG: check ADMIN + local checks ok, confirm ok
    RT->>GC: post /api/v1/admin/roles body name, description, permissions
    GC->>GW: POST (timeout 10 s, no retry)
    GW-->>GC: 201 roleId 6a1d...
    RT-->>H: isError=false, role created, next assign it
    H->>RT: tools/call admin_list_users search=meera@shopmcp.dev
    RT->>TG: check requires users:read, ok (ADMIN)
    RT->>GC: get /api/v1/admin/users?search=meera@shopmcp.dev&size=10
    GC->>GW: GET
    GW-->>GC: 200 1 user, Meera Iyer b7e2...
    RT-->>H: userId b7e2..., roles [USER]
    H->>RT: tools/call admin_assign_role userId=b7e2..., role=SUPPORT_AGENT, action=GRANT, no confirm
    RT->>TG: check ADMIN ok, role assignable, not self-revoke
    TG->>GC: preview read, GET /api/v1/admin/users/b7e2...
    GC->>GW: GET
    GW-->>GC: 200 Meera Iyer, ACTIVE, roles [USER]
    TG-->>RT: CONFIRMATION_REQUIRED with preview
    RT-->>H: preview current [USER], resulting [USER, SUPPORT_AGENT], effective at next sign-in
    H-->>A: "Role created. Give SUPPORT_AGENT to Meera Iyer? She gets access at her next sign-in. Yes or no"
    A->>H: M3 "yes"
    H->>RT: tools/call admin_assign_role ..., confirm=true (X-Chat-Message-Id M3)
    RT->>TG: check ADMIN ok, confirm ok
    RT->>GC: patch /api/v1/admin/users/b7e2.../roles body role SUPPORT_AGENT, action GRANT
    GC->>GW: PATCH
    GW->>GW: hasRole ADMIN, INSERT user_roles + role_audit_events
    GW-->>GC: 200 roles [USER, SUPPORT_AGENT]
    RT-->>H: isError=false, note takes effect at next sign-in or refresh
    H-->>A: "Done. Meera now has SUPPORT_AGENT and will see it after her next sign-in (within 15 minutes)."
```
**Notes**
- Every role‑management call is checked twice for `ADMIN`: by `ToolGuard` (layer 2) and by user-service `hasRole('ADMIN')` (layer 3). A `SUPPORT_AGENT` can never reach these tools, even through an external host (see the catalog's [§2.1](01-tools-catalog.md#21-toolaccessrules-shared-in-shopmcp-common)).
- If the role already existed, step 13 would return `ROLE_ALREADY_EXISTS` before asking anything, and the model would offer `admin_update_role_permissions` instead.
- If the email matched nobody, `admin_list_users` returns `total: 0` and the model asks the admin to check the address. It never guesses a `userId`.
- `admin_create_role` is not idempotent. If the LLM repeats it inside M2, the second call gets `409 ROLE_ALREADY_EXISTS` and the hint tells it to check `admin_list_roles`, so no duplicate role is created.
