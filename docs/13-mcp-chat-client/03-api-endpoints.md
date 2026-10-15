# 13.03 — API Endpoints

| # | Method | Path | Access | Description |
|---|---|---|---|---|
| 1 | POST | `/api/v1/chat` | 👤 | Send a message, get the full reply (JSON) |
| 2 | POST | `/api/v1/chat/stream` | 👤 | Send a message, get the reply as Server‑Sent Events |
| 3 | GET | `/api/v1/chat/conversations` | 👤 (own) | List my conversations (paged) |
| 4 | GET | `/api/v1/chat/conversations/{conversationId}` | 👤 (own) | One conversation with its messages |
| 5 | DELETE | `/api/v1/chat/conversations/{conversationId}` | 👤 (own) | Delete a conversation and its messages |

Base URLs: via gateway `http://localhost:8080` (route timeout 120 s, gateway chat limit 20/min/user) or directly `http://localhost:8091`.

Common response header: `X-Correlation-Id` (always).

---

### 1. Send a message

| | |
|---|---|
| Method & path | `POST /api/v1/chat` |
| Via gateway | `http://localhost:8080/api/v1/chat` |
| Access | 👤 any signed‑in user. Conversation must be own. Tools offered depend on the JWT's roles **and** permissions (`ToolAccessRules`) |
| Idempotent | No. Each call is a new user message. Tool side effects are protected by mcp-server: checkout/pay keys are derived from the message id, and destructive tools need confirmation |

**Request headers**

| Header | Required | Notes |
|---|---|---|
| `Authorization: Bearer <jwt>` | ✅ | Forwarded to mcp-server for tool calls. Never stored |
| `Content-Type: application/json` | ✅ | |
| `X-Correlation-Id` | optional | Generated if absent. Forwarded to mcp-server |

**Path / query parameters**: none.

**Request body**

```json
{ "conversationId": "0b9f3c1a-6e2d-4a8b-9c7f-1d2e3f4a5b6c",
  "message": "find earbuds under 2000 and add the cheapest to my cart" }
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `conversationId` | string (UUID) | no | Omit to start a new conversation. Must belong to the caller |
| `message` | string | ✅ | Not blank. ≤ 2,000 chars after trim (`MESSAGE_TOO_LONG`) |

**Processing flow**
1. Validate the JWT (resource server). Build `ChatRequestContext` (`CurrentUser`: `sub`, first name from `name`, `roles`, `permissions`; raw token, correlation id).
2. Validate the body. Blank → `VALIDATION_FAILED`, > 2,000 → `MESSAGE_TOO_LONG`.
3. `ChatRateLimiter.tryConsume(userId)` → `429 RATE_LIMITED` if empty.
4. `conversationId` given → `findByIdAndUserId` → `404 CONVERSATION_NOT_FOUND` if missing. Not given → create (title = first 60 chars).
5. `ConversationTurnGuard.acquire(conversationId)` → `429 RATE_LIMITED` if a reply is already running.
6. Save the USER row. Its id becomes `chatMessageId` (sent to mcp-server as `X-Chat-Message-Id`).
7. `HistoryAssembler`: last 20 USER/ASSISTANT messages + their tool rows.
8. `AllowedToolsResolver`: cached tool list (refreshed with this user's context if stale) → filter with `ToolAccessRules` by roles + permissions (e.g. customer 18 tools, `SUPPORT_AGENT` 21, admin 32 of 37).
9. `SystemPromptFactory`: rules + first name + role names + permission names + "not available to this user" guide (+ "tools unavailable" addendum if there's no tool list).
10. Tool loop (README §5.5): LLM call (timeout 60 s) → for each tool call: allowed? → `callTool` on mcp-server with the user's headers → feed results back. Max 8 iterations / 16 calls.
11. Persist TOOL rows (sanitized args) + the ASSISTANT row (text, summed token usage) + conversation counters in one transaction.
12. Return `ChatResponse`. Release the turn guard (`doFinally`).

**Success response**: `200 OK` (an action, not a resource creation, so no `Location`).

```json
{
  "conversationId": "0b9f3c1a-6e2d-4a8b-9c7f-1d2e3f4a5b6c",
  "messageId": "ad4b5e6f-7081-4c93-9d2e-3f4a5b6c7d8e",
  "reply": "The cheapest earbuds under ₹2,000 are the Boat Airdopes 141 at ₹1,299, and I've added one to your cart. Your cart total is now ₹1,299. Want to check out?",
  "toolCalls": [
    { "tool": "search_products", "status": "SUCCESS", "summary": "7 results" },
    { "tool": "add_to_cart",     "status": "SUCCESS", "summary": "cart total ₹1,299" }
  ],
  "usage": { "inputTokens": 6240, "outputTokens": 412 }
}
```

Example of a confirmation turn (no side effect yet):
```json
{
  "conversationId": "0b9f3c1a-6e2d-4a8b-9c7f-1d2e3f4a5b6c",
  "messageId": "c1d2e3f4-a5b6-4c7d-8e9f-0a1b2c3d4e5f",
  "reply": "Here's your order:\n• Boat Airdopes 141 × 1 — ₹1,299\n• Prestige Kettle 1.5L × 1 — ₹1,348\nTotal ₹2,647, delivered to 12 MG Road, Bengaluru 560001. Shall I place it? (yes/no)",
  "toolCalls": [
    { "tool": "list_my_addresses", "status": "SUCCESS", "summary": "2 results" },
    { "tool": "checkout",          "status": "ERROR",   "summary": "CONFIRMATION_REQUIRED" }
  ],
  "usage": { "inputTokens": 7012, "outputTokens": 388 }
}
```

Example: a support agent (`roles: USER, SUPPORT_AGENT`, `permissions: orders:read, payments:read, users:read`) asks *"disable user rahul.v@example.com"*. `admin_set_user_status` (needs `users:manage`) was never offered, so no tool runs and the reply names the missing permission:
```json
{
  "conversationId": "3e4f5a6b-7c8d-4e9f-8a0b-1c2d3e4f5a6b",
  "messageId": "4f5a6b7c-8d9e-4f0a-9b1c-2d3e4f5a6b7c",
  "reply": "I can't disable accounts for you: that needs the users:manage permission, and your SUPPORT_AGENT role only lets you view users, orders and payments. Please ask an administrator to disable it, or to add users:manage to your role. I can show you Rahul's account details meanwhile.",
  "toolCalls": [],
  "usage": { "inputTokens": 5310, "outputTokens": 96 }
}
```

Example: an admin grants a role (second turn, after confirming the preview). The reply tells the admin when it takes effect:
```json
{
  "conversationId": "5a6b7c8d-9e0f-4a1b-8c2d-3e4f5a6b7c8d",
  "messageId": "6b7c8d9e-0f1a-4b2c-9d3e-4f5a6b7c8d9e",
  "reply": "Done. Meera Iyer now has the SUPPORT_AGENT role (view users and orders). She'll get the new access the next time she signs in or her session refreshes, within 15 minutes.",
  "toolCalls": [
    { "tool": "admin_assign_role", "status": "SUCCESS", "summary": "done" }
  ],
  "usage": { "inputTokens": 8120, "outputTokens": 74 }
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Blank message, malformed `conversationId` |
| 400 | `MESSAGE_TOO_LONG` | Message > 2,000 characters |
| 400 | `MALFORMED_REQUEST` | Unreadable JSON |
| 401 | `UNAUTHORIZED` | Missing/invalid token |
| 401 | `TOKEN_EXPIRED` | Token expired (on arrival, or mcp-server rejected it mid‑turn) |
| 404 | `CONVERSATION_NOT_FOUND` | Unknown or someone else's conversation |
| 429 | `RATE_LIMITED` | > 20 messages/min, or a reply is still being generated in this conversation (`Retry-After` set) |
| 503 | `LLM_UNAVAILABLE` | LLM timeout (60 s) or provider error after retries |
| 503 | `MCP_SERVER_UNAVAILABLE` | The model called a tool and mcp-server was unreachable / 5xx / timed out |
| 504 | `DOWNSTREAM_TIMEOUT` | (gateway only) whole request exceeded 120 s |
| 500 | `INTERNAL_ERROR` | Unexpected |

```json
{"type":"https://shopmcp.dev/errors/message-too-long","title":"Message too long","status":400,
 "detail":"Messages can be at most 2000 characters (got 2417).","instance":"/api/v1/chat",
 "code":"MESSAGE_TOO_LONG","correlationId":"c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11","timestamp":"2026-10-14T10:05:00.120Z"}
```

**curl example**

```bash
curl -s -X POST http://localhost:8080/api/v1/chat \
  -H "Authorization: Bearer $ASHA" -H 'Content-Type: application/json' \
  -d '{"message":"find earbuds under 2000 and add the cheapest to my cart"}' | jq
```

---

### 2. Send a message (streaming)

| | |
|---|---|
| Method & path | `POST /api/v1/chat/stream` |
| Via gateway | `http://localhost:8080/api/v1/chat/stream` (SSE passes through unbuffered, 120 s timeout) |
| Access | 👤 (same as #1) |
| Idempotent | No (same as #1) |

**Request headers**: as #1, plus `Accept: text/event-stream`.
**Path / query parameters**: none.
**Request body**: identical to #1 (`conversationId?`, `message`), same validation table.

**Processing flow**
1. Steps 1–5 of #1. Any failure here → normal ProblemDetail with the proper HTTP status (no stream opened).
2. Respond `200` with `Content-Type: text/event-stream` and emit `conversation`.
3. Run the tool loop with the **streaming** LLM call: emit `token` events as text deltas arrive. When an iteration ends with tool calls, emit `tool_call` (sanitized arguments) per call, execute it, emit `tool_result`.
4. Persist (as #1 step 11), then emit `done` and complete.
5. Failure after the stream started → emit `error` (`code`, `message`, `correlationId`), persist what already ran (README §5.7), complete.
6. A comment heartbeat (`: ping`) every 15 s keeps proxies from closing idle connections during long tool calls.
7. Client disconnect → cancel the chain. Executed tool rows are still persisted (`doFinally`).

**Events**

| `event:` | `data:` JSON | When |
|---|---|---|
| `conversation` | `{conversationId, userMessageId, title}` | First event, always |
| `tool_call` | `{id, tool, arguments}` | Before each tool execution (arguments sanitized) |
| `tool_result` | `{id, tool, status, summary}` | After each tool execution |
| `token` | `{text}` | Each text delta from the model |
| `done` | `{messageId, reply, toolCalls, usage}` | Last event on success |
| `error` | `{code, message, correlationId, retryAfterSeconds?}` | Last event on failure after the stream started |

**Success response** (raw SSE)

```http
HTTP/1.1 200 OK
Content-Type: text/event-stream
Cache-Control: no-cache
X-Correlation-Id: c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11

event: conversation
data: {"conversationId":"0b9f3c1a-6e2d-4a8b-9c7f-1d2e3f4a5b6c","userMessageId":"7a1e2b3c-4d5e-4f60-8a9b-0c1d2e3f4a5b","title":"find earbuds under 2000 and add the cheapest to my cart"}

event: tool_call
data: {"id":"toolu_01HxQ7","tool":"search_products","arguments":{"query":"earbuds","maxPrice":2000,"sort":"PRICE_ASC","size":5}}

event: tool_result
data: {"id":"toolu_01HxQ7","tool":"search_products","status":"SUCCESS","summary":"7 results"}

event: tool_call
data: {"id":"toolu_01Jk2M","tool":"add_to_cart","arguments":{"productId":"9b2f6c1e-3a47-4d2b-8f0e-1c5a7d9e2b31","quantity":1}}

: ping

event: tool_result
data: {"id":"toolu_01Jk2M","tool":"add_to_cart","status":"SUCCESS","summary":"cart total ₹1,299"}

event: token
data: {"text":"The cheapest earbuds under ₹2,000 are the "}

event: token
data: {"text":"Boat Airdopes 141 at ₹1,299, and I've added one to your cart."}

event: token
data: {"text":" Your cart total is now ₹1,299. Want to check out?"}

event: done
data: {"messageId":"ad4b5e6f-7081-4c93-9d2e-3f4a5b6c7d8e","reply":"The cheapest earbuds under ₹2,000 are the Boat Airdopes 141 at ₹1,299, and I've added one to your cart. Your cart total is now ₹1,299. Want to check out?","toolCalls":[{"tool":"search_products","status":"SUCCESS","summary":"7 results"},{"tool":"add_to_cart","status":"SUCCESS","summary":"cart total ₹1,299"}],"usage":{"inputTokens":6240,"outputTokens":412}}

```

Failure after start:
```text
event: conversation
data: {"conversationId":"0b9f…","userMessageId":"7a1e…","title":"…"}

event: tool_call
data: {"id":"toolu_01HxQ7","tool":"search_products","arguments":{"query":"earbuds","maxPrice":2000}}

event: error
data: {"code":"MCP_SERVER_UNAVAILABLE","message":"The shop assistant can't reach the store right now. Please try again shortly.","correlationId":"c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11","retryAfterSeconds":30}

```

**Error responses**

| Status / event | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` / `MESSAGE_TOO_LONG` / `MALFORMED_REQUEST` | Before the stream opens |
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | Before the stream opens |
| 404 | `CONVERSATION_NOT_FOUND` | Before the stream opens |
| 429 | `RATE_LIMITED` | Before the stream opens |
| `error` event | `LLM_UNAVAILABLE` | LLM timeout/error after the stream opened |
| `error` event | `MCP_SERVER_UNAVAILABLE` | Tool needed, mcp-server unavailable |
| `error` event | `TOKEN_EXPIRED` | mcp-server rejected the token mid‑turn |
| `error` event | `INTERNAL_ERROR` | Unexpected |

**curl example**

```bash
curl -N -X POST http://localhost:8080/api/v1/chat/stream \
  -H "Authorization: Bearer $ASHA" -H 'Content-Type: application/json' -H 'Accept: text/event-stream' \
  -d '{"message":"find earbuds under 2000 and add the cheapest to my cart"}'
```

---

### 3. List my conversations

| | |
|---|---|
| Method & path | `GET /api/v1/chat/conversations` |
| Via gateway | `http://localhost:8080/api/v1/chat/conversations` |
| Access | 👤 own only (filtered by JWT `sub`) |
| Idempotent | yes |

**Request headers**: `Authorization`.

**Query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `page` | int | no | 0 | ≥ 0 |
| `size` | int | no | 20 | 1–100 |
| `sort` | string | no | `lastMessageAt,desc` | Only `lastMessageAt,desc` or `createdAt,desc` |

**Request body**: none.

**Processing flow**
1. JWT → `userId`. 2. Validate paging. 3. `Mono.zip(findByUserIdOrderByLastMessageAtDesc(userId, pageable).collectList(), countByUserId(userId))` → `PageResponse`.

**Success response**: `200 OK`
```json
{
  "content": [
    { "id": "0b9f3c1a-6e2d-4a8b-9c7f-1d2e3f4a5b6c", "title": "find earbuds under 2000 and add the cheapest to my cart",
      "messageCount": 6, "lastMessageAt": "2026-10-14T10:09:41.000003Z", "createdAt": "2026-10-14T10:05:01Z" },
    { "id": "5d6e7f80-9a1b-4c2d-8e3f-4a5b6c7d8e9f", "title": "where is my kettle order?",
      "messageCount": 2, "lastMessageAt": "2026-10-12T16:22:10Z", "createdAt": "2026-10-12T16:22:02Z" }
  ],
  "page": 0, "size": 20, "totalElements": 2, "totalPages": 1, "first": true, "last": true
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Bad `page`/`size`/`sort` |
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | Bad token |

**curl example**
```bash
curl -s "http://localhost:8080/api/v1/chat/conversations?page=0&size=20" -H "Authorization: Bearer $ASHA" | jq
```

---

### 4. Get one conversation

| | |
|---|---|
| Method & path | `GET /api/v1/chat/conversations/{conversationId}` |
| Via gateway | `http://localhost:8080/api/v1/chat/conversations/{conversationId}` |
| Access | 👤 own. Others' → 404 |
| Idempotent | yes |

**Request headers**: `Authorization`.

**Path / query parameters**

| Name | In | Type | Required | Default | Validation |
|---|---|---|---|---|---|
| `conversationId` | path | UUID | ✅ | | UUID format |
| `includeTools` | query | boolean | no | `false` | When `true`, TOOL rows are included as `{toolName, toolStatus, summary}`. **Raw tool arguments and raw results are never returned** |
| `limit` | query | int | no | 50 | 1–200. Newest messages first internally, returned in chronological order |
| `before` | query | ISO instant | no | — | Keyset paging: messages created before this time |

**Request body**: none.

**Processing flow**
1. JWT → `userId`. 2. `findByIdAndUserId` → `404 CONVERSATION_NOT_FOUND`. 3. `findPageForConversation(id, before ?: now, limit + 1)` → `hasMore` if `limit + 1` rows came back. 4. Map (drop TOOL rows unless `includeTools`), return chronological.

**Success response**: `200 OK`
```json
{
  "id": "0b9f3c1a-6e2d-4a8b-9c7f-1d2e3f4a5b6c",
  "title": "find earbuds under 2000 and add the cheapest to my cart",
  "messageCount": 2,
  "createdAt": "2026-10-14T10:05:01Z",
  "lastMessageAt": "2026-10-14T10:05:09.000003Z",
  "hasMore": false,
  "messages": [
    { "id": "7a1e2b3c-4d5e-4f60-8a9b-0c1d2e3f4a5b", "role": "USER",
      "content": "find earbuds under 2000 and add the cheapest to my cart", "createdAt": "2026-10-14T10:05:01Z" },
    { "id": "8b2f3c4d-5e6f-4a71-9b0c-1d2e3f4a5b6c", "role": "TOOL", "toolName": "search_products",
      "toolStatus": "SUCCESS", "summary": "7 results", "createdAt": "2026-10-14T10:05:09.000001Z" },
    { "id": "9c3a4d5e-6f70-4b82-8c1d-2e3f4a5b6c7d", "role": "TOOL", "toolName": "add_to_cart",
      "toolStatus": "SUCCESS", "summary": "cart total ₹1,299", "createdAt": "2026-10-14T10:05:09.000002Z" },
    { "id": "ad4b5e6f-7081-4c93-9d2e-3f4a5b6c7d8e", "role": "ASSISTANT",
      "content": "The cheapest earbuds under ₹2,000 are the Boat Airdopes 141 at ₹1,299, and I've added one to your cart. Your cart total is now ₹1,299. Want to check out?",
      "createdAt": "2026-10-14T10:05:09.000003Z" }
  ]
}
```
(Shown with `includeTools=true`. Without it, the two TOOL entries are omitted.)

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Malformed id, bad `limit`/`before` |
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | Bad token |
| 404 | `CONVERSATION_NOT_FOUND` | Unknown or not owned |

**curl example**
```bash
curl -s "http://localhost:8080/api/v1/chat/conversations/0b9f3c1a-6e2d-4a8b-9c7f-1d2e3f4a5b6c?includeTools=true" \
  -H "Authorization: Bearer $ASHA" | jq
```

---

### 5. Delete a conversation

| | |
|---|---|
| Method & path | `DELETE /api/v1/chat/conversations/{conversationId}` |
| Via gateway | `http://localhost:8080/api/v1/chat/conversations/{conversationId}` |
| Access | 👤 own. Others' → 404 |
| Idempotent | Effectively yes (a second call → 404) |

**Request headers**: `Authorization`.

**Path parameters**

| Name | Type | Required | Validation |
|---|---|---|---|
| `conversationId` | UUID | ✅ | UUID format |

**Request body**: none.

**Processing flow**
1. JWT → `userId`. 2. If a turn is in flight for this conversation → `429 RATE_LIMITED` (don't delete under a running turn). 3. `deleteByIdAndUserId(id, userId)`. 0 rows → `404 CONVERSATION_NOT_FOUND`. 4. Messages are removed by `ON DELETE CASCADE`. 5. `204`.

**Success response**: `204 No Content`.

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Malformed id |
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | Bad token |
| 404 | `CONVERSATION_NOT_FOUND` | Unknown or not owned |
| 429 | `RATE_LIMITED` | A reply is being generated in this conversation |

**curl example**
```bash
curl -s -o /dev/null -w '%{http_code}\n' -X DELETE \
  http://localhost:8080/api/v1/chat/conversations/0b9f3c1a-6e2d-4a8b-9c7f-1d2e3f4a5b6c -H "Authorization: Bearer $ASHA"
```

---

## Internal endpoints

None. mcp-chat-client exposes no `/internal/**` endpoints.

## Outgoing MCP calls (for reference)

Every MCP HTTP request from this service to `${MCP_SERVER_URL}/mcp` carries:

| Header | Value |
|---|---|
| `Authorization` | `Bearer <the caller's JWT>` |
| `X-Chat-Message-Id` | id of the USER row for the current turn |
| `X-Correlation-Id` | the request's correlation id |
| `Mcp-Session-Id`, `MCP-Protocol-Version` | managed by the MCP client |

See [12-mcp-server/03-api-endpoints.md](../12-mcp-server/03-api-endpoints.md) for the JSON‑RPC exchange.
