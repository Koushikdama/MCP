# 12.03 — API Endpoints

mcp-server has **one functional endpoint, `/mcp`**, spoken in JSON‑RPC 2.0 over the MCP **Streamable HTTP** transport, plus actuator. It is **not routed by the gateway**. Hosts call `http://localhost:8090/mcp` directly.

| # | Method | Path | Access | Description |
|---|---|---|---|---|
| 1 | POST | `/mcp` | 👤 valid JWT (any role) | Send one JSON‑RPC message: `initialize`, `notifications/initialized`, `tools/list`, `tools/call`, `resources/*`, `prompts/*`, `ping` |
| 2 | GET | `/mcp` | 👤 | Optional server → client SSE stream (notifications such as `tools/list_changed`) |
| 3 | DELETE | `/mcp` | 👤 | End an MCP session |
| 4 | GET | `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness`, `/actuator/info`, `/actuator/prometheus` | 🌐 (prometheus: internal network only outside local) | Health and metrics |

**Access checks are per tool, not per HTTP endpoint.** Any valid user JWT may open a session and list all tools. At `tools/call` time `ToolGuard` compares the tool's requirement from `ToolAccessRules` (shared in `shopmcp-common`: `USER`, `VENDOR`, `ADMIN` or a catalog permission such as `users:read`) with the `roles` and `permissions` claims of **that request's** JWT (layer 2). See [01-tools-catalog.md §2](01-tools-catalog.md#2-tool-index).

## Protocol version and transport facts

| Item | Value |
|---|---|
| JSON‑RPC | 2.0 |
| MCP protocol version | Negotiated in `initialize`. Examples use `2025-11-25`. ⚠️ VERIFY the latest version your Spring AI / MCP Java SDK supports. The server answers with the version it supports, and the client must accept or disconnect |
| Session mode | Stateful Streamable HTTP (`spring.ai.mcp.server.protocol: STREAMABLE`): the server returns `Mcp-Session-Id` on `initialize`, and the client echoes it. Sessions live **in memory**, so scaling out needs sticky routing on `Mcp-Session-Id` (or switch to the stateless variant, see Notes) |
| Session ≠ identity | A session id carries **no authority**. Every HTTP request is authenticated by its own JWT, and every tool uses **that request's** token. Two users may even share one session object in the chat client (see [13 README §6](../13-mcp-chat-client/README.md)) without leaking data |
| Response format | Either `application/json` (single response) or `text/event-stream` (SSE with one or more `message` events). Clients must accept both |
| Keep‑alive | `keep-alive-interval: 30s` pings on the GET SSE stream |

---

### 1. Send a JSON‑RPC message

| | |
|---|---|
| Method & path | `POST /mcp` |
| Via gateway | — (not routed). Direct: `http://localhost:8090/mcp` |
| Access | 👤 any valid JWT. Required role/permission per tool via `ToolGuard` + `ToolAccessRules` |
| Idempotent | Protocol: no. Tools: see catalog (`checkout`/`pay_order` idempotent via derived `Idempotency-Key`) |

**Request headers**

| Header | Required | Example | Purpose |
|---|---|---|---|
| `Authorization` | ✅ | `Bearer eyJhbGciOiJSUzI1NiIs…` | User access token. Validated before MCP handling, then forwarded to the gateway by tools |
| `Content-Type` | ✅ | `application/json` | |
| `Accept` | ✅ | `application/json, text/event-stream` | Required by the Streamable HTTP spec |
| `Mcp-Session-Id` | after `initialize` | `4f9d1c2e-…` | Returned by the server on `initialize` |
| `MCP-Protocol-Version` | after `initialize` | `2025-11-25` | Negotiated version (spec requirement for HTTP transport) |
| `X-Chat-Message-Id` | optional (chat client always sends) | `7a1e…` (UUID of the user's chat message) | Idempotency key derivation, logging |
| `X-Correlation-Id` | optional | `c0a8012e-…` | Generated if absent. Forwarded to the gateway |
| `Origin` | optional | `http://localhost:6274` | If present, must be in `MCP_ALLOWED_ORIGINS` |

**Path / query parameters**: none.

**Request body**: one JSON‑RPC request or notification (batching is not used).

| Field | Type | Required | Rules |
|---|---|---|---|
| `jsonrpc` | string | ✅ | `"2.0"` |
| `id` | string \| number | for requests | Absent for notifications |
| `method` | string | ✅ | `initialize`, `notifications/initialized`, `ping`, `tools/list`, `tools/call`, `resources/list`, `resources/read`, `prompts/list`, `prompts/get` |
| `params` | object | per method | `tools/call`: `{ "name": "<tool>", "arguments": { … } }`. Arguments validated by `ToolGuard` against the catalog schema |

**Processing flow**
1. `OriginValidationFilter`: reject a disallowed `Origin` → `403`.
2. Spring Security resource server: validate JWT (signature via JWKS, `exp`, `iss = shopmcp-auth`, `aud = shopmcp-api`). Failure → `401` ProblemDetail. **The MCP SDK never sees the request.**
3. `CorrelationIdFilter` puts `correlationId` in Reactor Context/MDC.
4. MCP transport: the `contextExtractor` copies `Authorization`, `X-Chat-Message-Id`, `X-Correlation-Id` into `McpTransportContext`. The SDK parses JSON‑RPC and checks the session.
5. Dispatch by `method`:
   - `initialize` → create session, return capabilities + `Mcp-Session-Id`.
   - `tools/list` → all 37 tool definitions (same for every user).
   - `tools/call` → tool method: `RequestContextExtractor` (decode JWT → userId, roles, permissions) → `ToolGuard` (`ToolAccessRules` requirement not met → `TOOL_FORBIDDEN`. Input → `VALIDATION_FAILED`. Destructive without confirm → preview + `CONFIRMATION_REQUIRED`) → `GatewayClient` (same JWT, `X-Correlation-Id`, `Idempotency-Key` for checkout/pay) → `ToolResultFormatter` / `ToolErrorMapper`.
6. Respond with JSON or SSE. Tool failures are **results with `isError: true`**.

**Success response**: `200 OK` (requests) or `202 Accepted` (notifications), with `Mcp-Session-Id` on `initialize`.

**Error responses (HTTP level)**

| Status | Code | When |
|---|---|---|
| 400 | — (JSON‑RPC error body) | Malformed JSON‑RPC, missing `Mcp-Session-Id` on a non‑initialize request (per SDK) |
| 401 | `UNAUTHORIZED` | Missing/invalid/wrong‑audience JWT |
| 401 | `TOKEN_EXPIRED` | JWT expired |
| 403 | `FORBIDDEN` | `Origin` not allowed |
| 404 | — | Unknown/expired `Mcp-Session-Id` → the client must re‑`initialize` (spec behaviour) |
| 406 / 415 | — | Wrong `Accept` / `Content-Type` (SDK) |

```http
HTTP/1.1 401 Unauthorized
WWW-Authenticate: Bearer error="invalid_token", error_description="Jwt expired"
Content-Type: application/problem+json

{"type":"https://shopmcp.dev/errors/token-expired","title":"Token expired","status":401,
 "detail":"Access token expired. Sign in again.","instance":"/mcp","code":"TOKEN_EXPIRED",
 "correlationId":"c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11","timestamp":"2026-10-14T10:31:02.120Z"}
```

**JSON‑RPC errors (HTTP 200)**

| JSON‑RPC code | When |
|---|---|
| `-32601` | Unknown method |
| `-32602` | Unknown tool name / arguments not an object |
| `-32603` | Internal SDK error (should never happen. Tool code catches everything) |

#### 1.1 `initialize`

```http
POST /mcp HTTP/1.1
Host: localhost:8090
Authorization: Bearer eyJhbGciOiJSUzI1NiIsImtpZCI6InNob3BtY3AtMjAyNi0xMCJ9…
Content-Type: application/json
Accept: application/json, text/event-stream
X-Correlation-Id: c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11

{"jsonrpc":"2.0","id":1,"method":"initialize","params":{
  "protocolVersion":"2025-11-25",
  "capabilities":{},
  "clientInfo":{"name":"shopmcp-chat-client","version":"1.0.0"}}}
```
```http
HTTP/1.1 200 OK
Content-Type: application/json
Mcp-Session-Id: 4f9d1c2e-8b7a-4c3d-9e1f-0a2b3c4d5e6f

{"jsonrpc":"2.0","id":1,"result":{
  "protocolVersion":"2025-11-25",
  "capabilities":{"tools":{"listChanged":true},"resources":{"subscribe":false,"listChanged":false},"prompts":{"listChanged":false},"logging":{}},
  "serverInfo":{"name":"shopmcp","version":"1.0.0"},
  "instructions":"ShopMCP marketplace tools. Prices are in INR. Destructive tools need confirm=true only after the user has explicitly agreed. Each admin_* tool needs its permission (or ADMIN); role-management tools need ADMIN; vendor_* tools need VENDOR. Role and permission changes apply at the affected user's next sign-in or token refresh."}}
```

#### 1.2 `notifications/initialized`

```http
POST /mcp HTTP/1.1
Authorization: Bearer eyJ…
Content-Type: application/json
Accept: application/json, text/event-stream
Mcp-Session-Id: 4f9d1c2e-8b7a-4c3d-9e1f-0a2b3c4d5e6f
MCP-Protocol-Version: 2025-11-25

{"jsonrpc":"2.0","method":"notifications/initialized"}
```
```http
HTTP/1.1 202 Accepted
```

#### 1.3 `tools/list`

```json
{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}
```
```json
{"jsonrpc":"2.0","id":2,"result":{"tools":[
  {"name":"search_products","title":"Search products",
   "description":"Search the ShopMCP catalog. Use for any question about what products exist, their prices or availability. Prices are in INR. Returns at most 10 products with productId, which you need for get_product_details or add_to_cart. Never state a price or stock level that did not come from a tool result.",
   "inputSchema":{"type":"object","properties":{
      "query":{"type":"string","maxLength":100},"categoryId":{"type":"string","format":"uuid"},
      "minPrice":{"type":"number","minimum":0},"maxPrice":{"type":"number","minimum":0},
      "sort":{"type":"string","enum":["RELEVANCE","PRICE_ASC","PRICE_DESC","NEWEST"]},
      "page":{"type":"integer","minimum":0},"size":{"type":"integer","minimum":1,"maximum":10}},
     "additionalProperties":false},
   "annotations":{"title":"Search products","readOnlyHint":true,"destructiveHint":false,"idempotentHint":true,"openWorldHint":false}},
  {"name":"checkout","title":"Place order",
   "description":"Place an order for everything in the cart, shipped to one of the user's saved addresses. … only then call with confirm=true.",
   "inputSchema":{"type":"object","properties":{
      "addressId":{"type":"string","format":"uuid"},"note":{"type":"string","maxLength":200},
      "confirm":{"type":"boolean","default":false}},"required":["addressId"],"additionalProperties":false},
   "annotations":{"title":"Place order","readOnlyHint":false,"destructiveHint":true,"idempotentHint":true,"openWorldHint":false}}
  /* … 35 more … */ ]}}
```
All 37 tools are listed to every authenticated caller (no `nextCursor`, the list is small). Hiding tools the user can't use is the **chat client's** job (layer 1, same `ToolAccessRules`). External hosts see everything and are stopped by layer 2.

> Tool definitions don't carry the requirement as a field (MCP has no standard slot for it). The LLM‑facing `description` starts with "Needs the users:read permission." or "Administrators only.", and `ToolAccessRules` is the machine‑readable source.

#### 1.4 `tools/call` success

```json
{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{
  "name":"search_products",
  "arguments":{"query":"wireless earbuds","maxPrice":2000,"sort":"PRICE_ASC","size":3}}}
```
Gateway call made by the tool: `GET http://localhost:8080/api/v1/products?q=wireless%20earbuds&maxPrice=2000&sort=price,asc&page=0&size=3` with the same `Authorization` and `X-Correlation-Id`.
```json
{"jsonrpc":"2.0","id":3,"result":{"isError":false,"content":[{"type":"text",
  "text":"{\"total\":7,\"page\":0,\"hasMore\":true,\"items\":[{\"productId\":\"9b2f6c1e-3a47-4d2b-8f0e-1c5a7d9e2b31\",\"name\":\"Boat Airdopes 141\",\"price\":1299.00,\"currency\":\"INR\",\"inStock\":true,\"store\":\"Acme Audio\",\"category\":\"Earbuds\"},{\"productId\":\"4e8a1d22-7b6c-4f19-a3d5-6c2e9f0b8a47\",\"name\":\"Noise Buds VS104\",\"price\":1499.00,\"currency\":\"INR\",\"inStock\":true,\"store\":\"SoundKart\",\"category\":\"Earbuds\"},{\"productId\":\"c3d7e9f1-2a4b-4c6d-8e0f-1a3b5c7d9e2f\",\"name\":\"realme Buds T110\",\"price\":1799.00,\"currency\":\"INR\",\"inStock\":false,\"store\":\"Gadget Bazaar\",\"category\":\"Earbuds\"}]}"}]}}
```

The same response delivered as SSE (the server may choose either):
```http
HTTP/1.1 200 OK
Content-Type: text/event-stream

id: 1
event: message
data: {"jsonrpc":"2.0","id":3,"result":{"isError":false,"content":[{"type":"text","text":"{\"total\":7, …}"}]}}

```

#### 1.5 `tools/call` returning a tool error (`isError: true`)

Plain USER calling a permission‑based admin tool (layer 2. The gateway is never called):
```json
{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"admin_list_users","arguments":{}}}
```
```json
{"jsonrpc":"2.0","id":4,"result":{"isError":true,"content":[{"type":"text",
  "text":"{\"code\":\"TOOL_FORBIDDEN\",\"message\":\"admin_list_users requires the users:read permission.\",\"hint\":\"This action needs the users:read permission, which this user does not have. Explain politely, name the permission, and suggest asking an administrator to add it to one of their roles. If an admin just granted it, the user must sign in again. Do not try other tools to work around it.\",\"retryable\":false,\"details\":{\"required\":{\"type\":\"PERMISSION\",\"value\":\"users:read\"}},\"correlationId\":\"c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11\"}"}]}}
```

Custom‑role user (JWT `roles: ["USER","SUPPORT_AGENT"]`, `permissions: ["orders:read","payments:read","users:read"]`) calling a role‑management tool:
```json
{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"admin_assign_role","arguments":{"userId":"b7e2c9d4-1a3f-4b5c-8d6e-7f8a9b0c1d2e","role":"SUPPORT_AGENT","action":"GRANT","confirm":true}}}
```
```json
{"jsonrpc":"2.0","id":7,"result":{"isError":true,"content":[{"type":"text",
  "text":"{\"code\":\"TOOL_FORBIDDEN\",\"message\":\"admin_assign_role requires the ADMIN role.\",\"hint\":\"This action needs the ADMIN role. Role management can't be delegated to custom roles. Explain politely. Do not try other tools to work around it.\",\"retryable\":false,\"details\":{\"required\":{\"type\":\"ROLE\",\"value\":\"ADMIN\"}},\"correlationId\":\"c0a8…9e11\"}"}]}}
```
`confirm: true` makes no difference: the access check runs before the confirmation step.

Destructive tool without `confirm`:
```json
{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"checkout","arguments":{"addressId":"a1f3c5e7-9b2d-4f6a-8c0e-2d4f6a8c0e1b"}}}
```
```json
{"jsonrpc":"2.0","id":5,"result":{"isError":true,"content":[{"type":"text",
  "text":"{\"code\":\"CONFIRMATION_REQUIRED\",\"message\":\"Placing an order needs the user's confirmation.\",\"hint\":\"Summarise details.preview to the user and ask yes/no. Call again with confirm=true only after the user explicitly agrees.\",\"retryable\":true,\"details\":{\"preview\":{\"action\":\"checkout\",\"items\":[\"Boat Airdopes 141 x1 = 1299.00\",\"Prestige Kettle 1.5L x1 = 1348.00\"],\"itemCount\":2,\"total\":2647.00,\"currency\":\"INR\",\"shipTo\":\"12 MG Road, Bengaluru 560001\",\"paymentWindowMinutes\":15}},\"correlationId\":\"c0a8…9e11\"}"}]}}
```

Gateway error mapped (payment declined, gateway returned `402 PAYMENT_DECLINED`):
```json
{"jsonrpc":"2.0","id":6,"result":{"isError":true,"content":[{"type":"text",
  "text":"{\"code\":\"PAYMENT_DECLINED\",\"message\":\"Card was declined (insufficient funds).\",\"hint\":\"Order is now PAYMENT_FAILED. Ask for another card/UPI and call pay_order again (a new user message). It expires 15 min after checkout.\",\"retryable\":false,\"correlationId\":\"c0a8…9e11\"}"}]}}
```

**curl example** (full handshake + call)

```bash
MCP=http://localhost:8090/mcp
H=(-H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -H 'Accept: application/json, text/event-stream')

# initialize, capture session id from response headers
SID=$(curl -s -D - -o /dev/null "${H[@]}" $MCP \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"curl","version":"0"}}}' \
  | awk 'tolower($1)=="mcp-session-id:"{print $2}' | tr -d '\r')

S=(-H "Mcp-Session-Id: $SID" -H 'MCP-Protocol-Version: 2025-11-25')
curl -s "${H[@]}" "${S[@]}" $MCP -d '{"jsonrpc":"2.0","method":"notifications/initialized"}'
curl -s "${H[@]}" "${S[@]}" $MCP -d '{"jsonrpc":"2.0","id":2,"method":"tools/list"}' | jq '.result.tools[].name'
curl -s "${H[@]}" "${S[@]}" -H "X-Chat-Message-Id: $(uuidgen)" $MCP \
  -d '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"view_cart","arguments":{}}}'
```
(If the server answers with SSE, strip the `data: ` prefix before piping to `jq`.)

---

### 2. Server → client SSE stream

| | |
|---|---|
| Method & path | `GET /mcp` |
| Via gateway | — |
| Access | 👤 valid JWT + `Mcp-Session-Id` |
| Idempotent | yes |

**Request headers**: `Authorization`, `Accept: text/event-stream`, `Mcp-Session-Id`, `MCP-Protocol-Version`.
**Parameters / body**: none.
**Processing flow**: 1. security as §1 → 2. SDK opens an SSE stream for the session → 3. server sends notifications (e.g. `notifications/tools/list_changed`) and keep‑alive pings every 30 s.
**Success response**: `200 OK`, `Content-Type: text/event-stream` (long‑lived).

| Status | Code | When |
|---|---|---|
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | Bad token. **Long‑lived streams outlive 15‑minute tokens**: the stream itself isn't re‑authenticated, but every POST is |
| 404 | — | Unknown session |
| 405 | — | If the SDK/config doesn't offer the GET stream (clients must tolerate this) |

The chat client doesn't need this stream (no server‑initiated features are used). It's harmless if opened.

```bash
curl -N -H "Authorization: Bearer $TOKEN" -H 'Accept: text/event-stream' -H "Mcp-Session-Id: $SID" $MCP
```

---

### 3. End session

| | |
|---|---|
| Method & path | `DELETE /mcp` |
| Via gateway | — |
| Access | 👤 valid JWT + `Mcp-Session-Id` |
| Idempotent | yes |

**Request headers**: `Authorization`, `Mcp-Session-Id`. **Body**: none.
**Processing flow**: security → SDK closes and forgets the session.
**Success**: `200 OK` / `204 No Content` (SDK‑dependent). If `spring.ai.mcp.server.streamable-http.disallow-delete: true` → `405`.

| Status | Code | When |
|---|---|---|
| 401 | `UNAUTHORIZED` | Bad token |
| 404 | — | Unknown session |

```bash
curl -s -X DELETE -H "Authorization: Bearer $TOKEN" -H "Mcp-Session-Id: $SID" $MCP -o /dev/null -w '%{http_code}\n'
```

---

### 4. Actuator

| | |
|---|---|
| Method & path | `GET /actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness`, `/actuator/info`, `/actuator/prometheus` |
| Via gateway | — |
| Access | 🌐 (prometheus restricted to the internal network outside `local`) |
| Idempotent | yes |

**Headers / params / body**: none.
**Processing flow**: Spring Boot actuator. Readiness has no DB contributor. The gateway is intentionally **not** a readiness dependency (tools degrade per call with `DOWNSTREAM_UNAVAILABLE`).
**Success**: `200 {"status":"UP"}`. **Errors**: `503 {"status":"DOWN"}` during shutdown.

```bash
curl -s http://localhost:8090/actuator/health/readiness
curl -s http://localhost:8090/actuator/prometheus | grep mcp_tool_calls_total
```

---

## Internal endpoints

None. mcp-server exposes no `/internal/**` endpoints and never calls any.

## Notes

- **Stateless alternative.** Spring AI also offers a *stateless* Streamable HTTP server (no `Mcp-Session-Id`, every request independent). It fits our per‑request‑JWT model and scales horizontally without sticky sessions, at the cost of server‑initiated features we don't use. It's a configuration change (`spring.ai.mcp.server.protocol: STATELESS`, ⚠️ VERIFY) plus `McpTransportContext`‑only tool parameters (already the case). Consider it before running more than one instance.
- **Why not route `/mcp` through the gateway?** The only MCP clients are the chat client (internal) and developer tools. Routing would add a hop and SSE buffering risk for no security gain, because mcp-server validates JWTs itself. Revisit if external MCP hosts become a product feature (then also add MCP OAuth discovery).
