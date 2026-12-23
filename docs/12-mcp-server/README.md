# 12 — MCP Server (`mcp-server`)

## 1. Purpose

`mcp-server` exposes ShopMCP features (search, cart, checkout, vendor stock, admin) as **MCP tools** over **Streamable HTTP** at `/mcp`. Each tool calls the **public gateway API using the caller's own JWT**, so every role and ownership rule in the platform still applies (ADR‑07). It has **no database and no business rules of its own**. It translates between "LLM‑friendly tool calls" and the REST API.

## 2. MCP in 2 minutes (primer for Java developers)

| Concept | What it means here |
|---|---|
| **Host / client** | The app that runs the LLM and connects to MCP servers. Ours is `mcp-chat-client` (Spring AI MCP client). Claude Desktop, Claude Code and MCP Inspector are other hosts |
| **Server** | This app. It advertises **tools** (functions the LLM may call), and optionally **resources** (read‑only documents) and **prompts** (templates) |
| **Wire format** | **JSON‑RPC 2.0** messages: `{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{…}}` |
| **Lifecycle** | `initialize` (client → server: protocol version + capabilities) → `notifications/initialized` → `tools/list` → many `tools/call` |
| **Transport** | **Streamable HTTP**: one endpoint (`/mcp`). The client `POST`s each JSON‑RPC message. The server answers with `application/json` or an SSE stream (`text/event-stream`). The server may issue an `Mcp-Session-Id` header on `initialize` that the client echoes on every later request. (`stdio` is the other transport, for local processes. We don't use it) |
| **Tool definition** | `name`, `description` (the LLM reads this to decide when to call it), `inputSchema` (JSON Schema), `annotations` (`readOnlyHint`, `destructiveHint`, `idempotentHint`, `openWorldHint`) |
| **Tool result** | `CallToolResult { content: [ {type:"text", text:"…"} ], isError: bool }`. **Business errors are results with `isError: true`, not JSON‑RPC errors**, so the LLM can read them and react (ask the user, try something else) |
| **Annotations are hints** | `destructiveHint` lets hosts show a warning. It is **not** security. We enforce access (roles + permissions) and confirmation in code (`ToolGuard`) |

```mermaid
flowchart LR
    H["MCP host<br/>(mcp-chat-client / Claude Desktop / Inspector)"] -- "JSON-RPC over Streamable HTTP<br/>Authorization: Bearer user-JWT" --> S["mcp-server :8090<br/>/mcp"]
    S -- "REST + same JWT" --> G["api-gateway :8080"]
    G --> SV["user / product / cart / order / ... services"]
```

## 3. Responsibilities

- Expose 37 tools (18 user, 5 vendor, 14 admin: 9 permission‑based + 5 role‑management). See [01-tools-catalog.md](01-tools-catalog.md).
- Authenticate every HTTP request to `/mcp` as an **OAuth2 resource server** (same JWKS and issuer as the api-gateway, the only other component that validates tokens; the services behind the gateway validate none). No or invalid JWT → `401` **before** any MCP processing.
- Carry the request's `Authorization`, `X-Chat-Message-Id` and `X-Correlation-Id` headers into the MCP **transport context**, and from there into `GatewayClient`.
- **ToolGuard**: (1) per‑tool access check: `ToolAccessRules.requirementFor(tool)` (shared, `shopmcp-common`) against the **roles and permissions in the JWT** → tool error `TOOL_FORBIDDEN`, (2) destructive tools need `confirm: true` → tool error `CONFIRMATION_REQUIRED` (with a preview), (3) input validation → `VALIDATION_FAILED`.
- Generate deterministic `Idempotency-Key`s for `checkout` / `pay_order` (UUIDv5) so LLM retries in one chat turn cannot double‑order or double‑charge.
- Map gateway `ProblemDetail` errors to compact tool errors `{code, message, hint}`.
- Shape outputs as **compact, LLM‑friendly JSON** (≤ 10 list items, ids for follow‑up calls, money + currency).

**Not responsible for**
- Choosing which tools the LLM sees (that is layer 1, in `mcp-chat-client`, using the same `ToolAccessRules`).
- Defining permissions or roles (user-service owns roles, `shopmcp-common` owns the `Permission` enum and `ToolAccessRules`).
- Business rules, ownership, stock, prices, state machines (services own them; layer 3).
- Storing anything (no DB, no conversation memory, no tokens).
- Issuing or refreshing tokens (user-service).

### 3.1 No database

`mcp-server` is stateless. It owns no tables, so this folder replaces `01-entities-and-er-diagram.md` with **[01-tools-catalog.md](01-tools-catalog.md)**. Its only in‑memory state is the JWKS cache, an optional preview cache for confirmation tickets (§7, rule 9), and Resilience4j state.

## 4. At a glance

| Item | Value |
|---|---|
| Port | **8090** |
| Database | — (none) |
| Base package | `com.shopmcp.mcpserver` |
| Eureka name | `mcp-server` |
| Gateway prefixes | **None.** The gateway does not route `/mcp`. Hosts connect directly (`http://localhost:8090/mcp`) |
| MCP endpoint | `POST` / `GET` / `DELETE /mcp` (Streamable HTTP) |
| MCP server name / version | `shopmcp` / `1.0.0` |
| Spring AI | **2.0.x** (2.0.1 was the stable line when these docs were written; pick the version start.spring.io marks compatible with Boot 4.1.x) |
| Server type | `ASYNC` (tools return `Mono<CallToolResult>`) |

## 5. Dependencies

### 5.1 What it calls

| Target | How | Used for |
|---|---|---|
| api-gateway | `GatewayClient` (WebClient) → `${GATEWAY_URL}` (`http://localhost:8080`, or `lb://api-gateway` via Eureka) | Every tool. **Public `/api/**` endpoints only**, with the caller's JWT. The full list per tool is in the catalog |
| user-service JWKS | `GET /.well-known/jwks.json` (via `AUTH_JWKS_URI`) | JWT validation (resource server + `RequestContextExtractor`) |
| discovery-server | Eureka client | Registration; resolving `lb://api-gateway` when configured |

> **Never use a service's internal WebClient factory** (`InternalWebClientFactory`). It forwards `X-User-Id` and is meant for calls on the private network. mcp-server is an **external client** of the platform: it calls only the public gateway with the user's JWT, and the gateway strips any `X-User-*` header it would send. There is no internal token in this build. `GatewayClient` builds its own WebClient.

### 5.2 Who calls it

| Caller | How |
|---|---|
| mcp-chat-client | Spring AI MCP client (Streamable HTTP), user JWT + `X-Chat-Message-Id` + `X-Correlation-Id` on every request |
| Other MCP hosts (testing) | MCP Inspector, Claude Code, Claude Desktop (via `mcp-remote`) with a bearer token. See §9 |

## 6. Configuration

### 6.1 Maven dependencies

| Artifact | Why |
|---|---|
| `org.springframework.ai:spring-ai-starter-mcp-server-webflux` | MCP server, WebFlux Streamable HTTP transport, `@McpTool` annotation scanning |
| `spring-boot-starter-webflux` | Netty, WebClient |
| `spring-boot-starter-security` + `spring-boot-starter-oauth2-resource-server` | JWT validation on `/mcp` |
| `spring-cloud-starter-netflix-eureka-client` + `spring-cloud-starter-loadbalancer` | Registration, `lb://api-gateway` |
| `resilience4j-reactor` (+ the Boot‑4 starter) | Circuit breaker / retry around gateway calls |
| `com.fasterxml.uuid:java-uuid-generator` | **UUIDv5** (`Generators.nameBasedGenerator`). The JDK only has v3 (`UUID.nameUUIDFromBytes`, MD5) |
| `shopmcp-common` | `JwtRoleConverter`, `Permission` enum, **`ToolAccessRules`** (tool → required role/permission, shared with mcp-chat-client), `CorrelationIdFilter`, `ErrorCode`, `PageResponse` client type. **Not** the internal WebClient builder |
| `spring-boot-starter-actuator`, `micrometer-registry-prometheus`, tracing bridge | Observability |

Use the Spring AI BOM (`org.springframework.ai:spring-ai-bom`) for versions.

### 6.2 `application.yml`

```yaml
server:
  port: ${SERVER_PORT:8090}

spring:
  application:
    name: mcp-server
  main:
    web-application-type: reactive
  jackson:
    default-property-inclusion: non_null
  security:
    oauth2:
      resourceserver:
        jwt:
          jwk-set-uri: ${AUTH_JWKS_URI:http://localhost:8081/.well-known/jwks.json}
  ai:
    mcp:
      server:
        name: shopmcp
        version: 1.0.0
        type: ASYNC                       # Mono-returning tools
        protocol: STREAMABLE              # Streamable HTTP (verified for Spring AI 2.0.1)
        instructions: >-                  # ⚠️ VERIFY property exists in your Spring AI version
          ShopMCP marketplace tools. Prices are in INR. Destructive tools need confirm=true
          only after the user has explicitly agreed. Each admin_* tool needs its permission
          (or ADMIN); role-management tools need ADMIN; vendor_* tools need VENDOR. Role and
          permission changes apply at the affected user's next sign-in or token refresh.
        capabilities:
          tool: true
          resource: true                  # optional resources (§8 of 01-tools-catalog)
          prompt: true                    # optional prompts
          completion: false
        streamable-http:
          mcp-endpoint: /mcp              # default is /mcp (verified)
          keep-alive-interval: 30s        # pings on the server->client SSE stream (verified property)
        # annotation-scanner:
        #   enabled: true                 # ⚠️ VERIFY default/property name; @McpTool beans are scanned automatically

eureka:
  client:
    service-url:
      defaultZone: ${EUREKA_URL:http://localhost:8761/eureka}

shopmcp:
  security:
    issuer: shopmcp-auth
    audience: shopmcp-api
  mcp:
    gateway:
      base-url: ${GATEWAY_URL:http://localhost:8080}   # or lb://api-gateway
      connect-timeout: 1s
      read-timeout: 5s                    # GET tools
      write-timeout: 10s                  # POST/PATCH/DELETE tools (pay goes through payment-service: 5 s + overhead)
    output:
      max-list-items: 10
      max-text-chars: 6000                # hard cap on a tool result's text
    idempotency:
      namespace: 6f1c2a7e-9a54-5b0e-8d3e-5d1f2c0b7a11   # fixed UUID namespace for UUIDv5. Never change after go-live
      fallback-bucket-minutes: 5          # used only when X-Chat-Message-Id is absent
    confirmation:
      strict-ticket: false                # optional hardening (§7 rule 9)
    allowed-origins: ${MCP_ALLOWED_ORIGINS:http://localhost:6274,http://localhost:8091}

resilience4j:
  circuitbreaker:
    instances:
      gateway: { sliding-window-size: 20, failure-rate-threshold: 50, wait-duration-in-open-state: 30s }

management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health.probes.enabled: true

logging:
  level:
    io.modelcontextprotocol: INFO
    org.springframework.ai.mcp: INFO
```

### 6.3 Environment variables

| Name | Default | Description |
|---|---|---|
| `SERVER_PORT` | `8090` | HTTP port |
| `AUTH_JWKS_URI` | `http://localhost:8081/.well-known/jwks.json` | JWKS of user-service (must be a real URL, not `lb://`) |
| `GATEWAY_URL` | `http://localhost:8080` | Base URL for tool calls. `lb://api-gateway` switches to the `@LoadBalanced` builder |
| `EUREKA_URL` | `http://localhost:8761/eureka` | Discovery |
| `MCP_ALLOWED_ORIGINS` | `http://localhost:6274,http://localhost:8091` | Allowed browser `Origin` values (DNS‑rebinding protection). Requests **without** `Origin` (server‑to‑server) are allowed. 6274 = MCP Inspector UI |

## 7. Business rules (invariants)

1. **Every `/mcp` HTTP request must carry a valid JWT.** Validation (signature, `exp`, `iss`, `aud`) happens in the Spring Security filter chain **before** the MCP transport sees the request. Failure → `401` ProblemDetail (`UNAUTHORIZED` / `TOKEN_EXPIRED`) + `WWW-Authenticate: Bearer`.
2. **The JWT is never part of a tool's input or output**, never logged, and never put in a tool description. It travels only in HTTP headers: host → mcp-server → gateway.
3. **Tools never accept `userId`.** "My …" always means the JWT `sub`. Admin tools take the *target* `userId` as data.
4. **Access check before anything else.** `ToolGuard` looks up `ToolAccessRules.requirementFor(tool)` and checks it against the JWT: `USER` → role `USER`; `VENDOR` → role `VENDOR`; `ADMIN` → role `ADMIN` (role management, non‑delegable); a permission → `permissions` claim contains it, or role `ADMIN`. Failure → tool error `TOOL_FORBIDDEN` with `details.required` naming the missing permission or role, and the gateway is **not called**, not even for preview reads (layer 2). Unknown tool name → denied. Because the check reads the JWT, a role change reaches the tools at the user's next sign‑in/refresh (≤ 15 min).
5. **Destructive tools** (`clear_cart`, `checkout`, `pay_order`, `cancel_order`, `apply_as_vendor`, `vendor_restock_product`, `vendor_ship_order_item`, `admin_set_user_status`, `admin_approve_vendor`, `admin_reject_vendor`, `admin_mark_order_delivered`, `admin_create_role`, `admin_update_role_permissions`, `admin_assign_role`) require `confirm: true`. Otherwise → `CONFIRMATION_REQUIRED` with a `preview` that tells the model exactly what to summarise to the user. The gateway is called only for **read‑only** preview data.
6. **Idempotency keys for `checkout` / `pay_order` are deterministic** per (user, chat message, tool, order). See [01-tools-catalog.md §3](01-tools-catalog.md#3-idempotency-keys-checkout--pay_order).
7. **Outputs are summaries**: ≤ 10 list items, with `total`/`hasMore`; money as `{amount, currency}` pairs; ISO‑8601 UTC timestamps; no internal ids the model doesn't need (no `vendorId` for customers, no `reservationId`, no payment provider refs).
8. **Errors are tool results** (`isError: true`), never JSON‑RPC errors, except protocol problems (unknown tool, malformed JSON‑RPC), which the SDK reports as JSON‑RPC errors.
9. *(Optional hardening, `strict-ticket: true`)*: `confirm: true` is accepted only if the same user got a `CONFIRMATION_REQUIRED` for the same tool + arguments **in an earlier chat message** (different `X-Chat-Message-Id`) in the last 10 minutes. This proves in code that a human turn happened between preview and execution. Off by default: it needs sticky routing or a shared cache when mcp-server is scaled out, and it doesn't work for hosts that send no `X-Chat-Message-Id`.
10. **Retries**: GET calls retry up to 2 times (connect error, timeout, 503). `checkout` / `pay_order` retry once on connect errors only (safe because of the idempotency key). Other writes never retry.

## 8. Scheduled jobs

None.

## 9. Testing with other MCP hosts

Get a token first (a Firebase ID token, 60‑minute lifetime). There is no JSON sign‑in endpoint: use the OAuth2 PKCE flow, e.g. the `signin` shell function of [local setup §7](../14-deployment/01-local-setup.md#7-smoke-test-end-to-end) for a verified email/password account, or Swagger UI's **Authorize** (Google) and copy the token:

```bash
TOKEN=$(signin "$ASHA_EMAIL" "Asha@2026")
```

| Host | How to connect |
|---|---|
| **MCP Inspector** (recommended first) | `npx @modelcontextprotocol/inspector` → Transport **Streamable HTTP**, URL `http://localhost:8090/mcp`, add header `Authorization: Bearer <TOKEN>` (Authentication / custom headers panel). Click *List Tools*, then run tools with JSON args |
| **Claude Code** | `claude mcp add --transport http shopmcp http://localhost:8090/mcp --header "Authorization: Bearer $TOKEN"` |
| **Claude Desktop** | Via the `mcp-remote` bridge in `claude_desktop_config.json`:<br/>`{"mcpServers":{"shopmcp":{"command":"npx","args":["mcp-remote","http://localhost:8090/mcp","--header","Authorization:Bearer ${SHOPMCP_TOKEN}"],"env":{"SHOPMCP_TOKEN":"<TOKEN>"}}}}` |
| **curl** | See [03-api-endpoints.md](03-api-endpoints.md) for raw JSON‑RPC |

Notes:
- Other hosts **don't filter tools**, so they show all 37 tools. Calling an `admin_*` tool without its permission (e.g. `admin_set_user_status` as a `SUPPORT_AGENT` holding only `users:read`), or a role‑management tool as anyone but `ADMIN`, returns `TOOL_FORBIDDEN` (layer 2). That is a good way to test layer 2.
- To test a custom role, have an admin create it and grant it, then **sign in again** as that user to get a token whose `permissions` claim includes it.
- Other hosts don't send `X-Chat-Message-Id`, so idempotency keys use the time‑bucket fallback (catalog §3).
- Tokens expire after 15 minutes. Expect `401` from the transport, then re‑add the server with a fresh token. Full MCP OAuth (protected‑resource metadata + authorization server discovery) is future work, aligned with the Keycloak/Auth0 migration.

## 10. Package structure

```
mcp-server/src/main/java/com/shopmcp/mcpserver/
├── McpServerApplication.java
├── config/
│   ├── ToolRegistrationConfig.java      # transport provider + contextExtractor, router, optional resources/prompts
│   ├── GatewayClientConfig.java         # WebClient for the gateway (plain or @LoadBalanced by URL scheme)
│   └── McpServerProperties.java         # @ConfigurationProperties("shopmcp.mcp")
├── security/
│   ├── McpSecurityConfig.java           # SecurityWebFilterChain: /mcp authenticated, Origin check, 401 ProblemDetail
│   ├── OriginValidationFilter.java      # WebFilter: reject disallowed Origin with 403
│   ├── RequestContextExtractor.java     # McpTransportContext -> Mono<ToolCallContext> (decodes JWT roles + permissions)
│   └── ToolCallContext.java             # record: bearerToken (masked), userId, firstName, roles, permissions, chatMessageId, correlationId
├── client/
│   ├── GatewayClient.java               # get/post/patch/delete with JWT, correlation id, idempotency key
│   ├── GatewayException.java            # status + parsed ProblemDetail
│   └── dto/                             # remote API shapes (ProductDto, CartDto, OrderDto, PageDto<T>, ProblemDto, ...)
├── tool/
│   ├── CatalogTools.java                # search_products, get_product_details, list_categories
│   ├── AccountTools.java                # get_my_profile, list_my_addresses, get_my_vendor_status, apply_as_vendor
│   ├── CartTools.java                   # view_cart, add_to_cart, update_cart_item, remove_from_cart, clear_cart
│   ├── OrderTools.java                  # checkout, pay_order, list_my_orders, get_order_details, cancel_order
│   ├── NotificationTools.java           # list_my_notifications
│   ├── VendorTools.java                 # vendor_*
│   ├── AdminTools.java                  # admin_* users / vendors / orders / low stock (permission-based)
│   ├── RoleTools.java                   # admin_list_roles, admin_list_permissions, admin_create_role,
│   │                                    # admin_update_role_permissions, admin_assign_role (ADMIN only)
│   ├── dto/                             # tool output records (ProductSummary, CartView, OrderView, ToolError, Preview, ...)
│   └── support/
│       ├── ToolGuard.java               # access check (ToolAccessRules), confirm check, input validation
│       ├── ToolPolicy.java              # enum: tool name -> destructive flag (access comes from ToolAccessRules)
│       ├── ToolErrorMapper.java         # Throwable / ProblemDetail -> ToolError
│       ├── ToolResultFormatter.java     # ToolError / summary -> CallToolResult (compact JSON)
│       └── IdempotencyKeyFactory.java   # UUIDv5 keys
└── resource/                            # OPTIONAL
    ├── PolicyResources.java             # shopmcp://policies/shipping, /returns
    └── ShopPrompts.java                 # prompt templates (optional)
```

## 11. Observability

| Signal | Detail |
|---|---|
| Logs | One INFO line per tool call: `tool`, `outcome` (`SUCCESS` / error code), `durationMs`, `userId`, `chatMessageId`, `correlationId`. **Never** the token, card tokens or UPI ids |
| Metrics | `mcp_tool_calls_total{tool,outcome}`, `mcp_tool_duration_seconds{tool}`, `mcp_tool_forbidden_total{tool,required}` (`required` = permission or role name, bounded by the catalog), WebClient metrics for `gateway`, circuit breaker state |
| Tracing | Correlation id from `X-Correlation-Id` (generated if missing) → MDC + forwarded to the gateway |
| Health | `/actuator/health/liveness`, `/actuator/health/readiness` (no DB; readiness = app up. Gateway health is deliberately **not** part of readiness, so a gateway blip doesn't remove the MCP endpoint) |

## 12. Links

| File | Content |
|---|---|
| [01-tools-catalog.md](01-tools-catalog.md) | All 37 tools: description, input schema, required access (`ToolAccessRules`), hints, gateway endpoints, outputs, errors. Error mapping, idempotency, optional resources/prompts |
| [02-class-diagram.md](02-class-diagram.md) | Classes, reactive signatures, DTO catalog, error mapping table |
| [03-api-endpoints.md](03-api-endpoints.md) | `/mcp` transport, auth, JSON‑RPC examples, actuator |
| [04-sequence-flows.md](04-sequence-flows.md) | Handshake, tool calls, confirmation, errors, permission checks, role management by chat |
