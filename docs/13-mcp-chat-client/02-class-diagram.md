# 13.02 — Class Diagram

## 1. Layered class diagram

```mermaid
classDiagram
    direction TB

    class ChatController {
        +chat(ChatRequest req, Jwt jwt, ServerWebExchange ex) Mono~ChatResponse~
        +stream(ChatRequest req, Jwt jwt, ServerWebExchange ex) Flux~ServerSentEvent~
    }
    class ConversationController {
        +list(int page, int size, Jwt jwt) Mono~PageResponse~
        +get(String conversationId, boolean includeTools, Jwt jwt) Mono~ConversationDetailResponse~
        +delete(String conversationId, Jwt jwt) Mono~ResponseEntity~
    }

    class ChatService {
        +reply(ChatRequestContext ctx, ChatRequest req) Mono~ChatResponse~
        +replyStream(ChatRequestContext ctx, ChatRequest req) Flux~ChatStreamEvent~
        -runLoop(TurnState state, Sinks.Many sink) Mono~TurnResult~
        -callLlm(Prompt prompt, List~ToolCallback~ tools) Mono~ChatResponse~
        -streamLlm(Prompt prompt, List~ToolCallback~ tools) Flux~ChatResponse~
        -finish(TurnState state) Mono~TurnResult~
    }
    class ConversationService {
        +startOrLoad(String userId, String conversationId, String firstMessage) Mono~Conversation~
        +saveUserMessage(Conversation c, String text) Mono~ChatMessage~
        +completeTurn(Conversation c, List~ChatMessage~ toolRows, ChatMessage assistant) Mono~Void~
        +list(String userId, int page, int size) Mono~PageResponse~
        +get(String userId, String id, boolean includeTools) Mono~ConversationDetailResponse~
        +delete(String userId, String id) Mono~Void~
    }
    class HistoryAssembler {
        +assemble(String conversationId, int window) Mono~List~Message~~
    }
    class SystemPromptFactory {
        +build(ChatRequestContext ctx, boolean toolsUnavailable) String
        -renderPermissions(CurrentUser u) String
        -missingAccessGuide(CurrentUser u) String
    }
    class ChatRateLimiter {
        -Cache buckets
        +tryConsume(String userId) Mono~Void~
    }
    class ConversationTurnGuard {
        +acquire(String conversationId) Mono~TurnPermit~
    }
    class ToolArgumentSanitizer {
        +sanitize(String toolName, String argsJson) String
    }
    class ToolCallSummarizer {
        +summarize(String toolName, String resultText, ToolStatus status) String
    }

    class ToolAccessPolicy {
        +isAllowed(String toolName, CurrentUser user) boolean
        +requirementFor(String toolName) Optional~ToolRequirement~
        +forbiddenResult(String toolName) String
    }
    class ToolAccessRules {
        <<support>>
        +requirementFor(String toolName)$ Optional~ToolRequirement~
        +isAllowed(String toolName, Set~String~ roles, Set~String~ permissions)$ boolean
        +toolsUnlockedBy(Permission p)$ Set~String~
    }
    class ToolRequirement {
        <<interface>>
        +isSatisfiedBy(Set~String~ roles, Set~String~ permissions) boolean
        +describe() String
    }
    class CurrentUser {
        <<record>>
        +String userId
        +String firstName
        +Set~String~ roles
        +Set~String~ permissions
        +hasRole(String role) boolean
        +hasPermission(String permission) boolean
    }
    class AllowedToolsResolver {
        -McpAsyncClient mcpClient
        -AtomicReference~CachedTools~ cache
        +resolve(ChatRequestContext ctx) Mono~AllowedTools~
        -refresh(ChatRequestContext ctx) Mono~List~Tool~~
    }
    class AllowedTools {
        <<record>>
        +List~ToolCallback~ callbacks
        +Set~String~ names
        +boolean toolsUnavailable
    }
    class McpToolExecutor {
        -McpAsyncClient mcpClient
        -ToolAccessPolicy policy
        +execute(ChatRequestContext ctx, AllowedTools allowed, ToolCall call) Mono~ToolOutcome~
    }
    class McpAuthHeaderCustomizer {
        +filter(ClientRequest req, ExchangeFunction next) Mono~ClientResponse~
    }
    class PerUserMcpClientFactory {
        +clientFor(ChatRequestContext ctx) Mono~McpAsyncClient~
    }
    class ChatRequestContext {
        <<record>>
        +String bearerToken
        +CurrentUser user
        +String chatMessageId
        +String correlationId
        +toString() String
    }

    class ConversationRepository {
        <<interface>>
        +findByIdAndUserId(String id, String userId) Mono~Conversation~
        +findByUserIdOrderByLastMessageAtDesc(String userId, Pageable p) Flux~Conversation~
        +countByUserId(String userId) Mono~Long~
        +deleteByIdAndUserId(String id, String userId) Mono~Long~
        +recordTurn(String id, String userId, int delta, Instant at) Mono~Integer~
    }
    class ChatMessageRepository {
        <<interface>>
        +findRecentDialogue(String conversationId, int limit) Flux~ChatMessage~
        +findToolRowsSince(String conversationId, Instant since) Flux~ChatMessage~
        +findPageForConversation(String conversationId, Instant before, int limit) Flux~ChatMessage~
    }
    class Conversation {
        +String id
        +String userId
        +String title
        +int messageCount
        +Instant lastMessageAt
    }
    class ChatMessage {
        +String id
        +String conversationId
        +MessageRole role
        +String content
        +String toolName
        +String toolCallId
        +String toolArgumentsJson
        +ToolStatus toolStatus
        +Integer inputTokens
        +Integer outputTokens
        +Instant createdAt
    }
    class MessageRole {
        <<enumeration>>
        USER
        ASSISTANT
        TOOL
    }
    class ToolStatus {
        <<enumeration>>
        SUCCESS
        ERROR
    }

    class SecurityConfig {
        +securityWebFilterChain(ServerHttpSecurity http) SecurityWebFilterChain
    }
    class AiConfig {
        +chatClient(ChatClient.Builder b) ChatClient
        +toolNamePrefixGenerator() McpToolNamePrefixGenerator
        +mcpWebClientCustomizer(McpAuthHeaderCustomizer f) WebClientCustomizer
    }

    ChatController --> ChatService
    ChatController --> ChatRateLimiter
    ConversationController --> ConversationService
    ChatService --> ConversationService
    ChatService --> HistoryAssembler
    ChatService --> SystemPromptFactory
    ChatService --> AllowedToolsResolver
    ChatService --> McpToolExecutor
    ChatService --> ConversationTurnGuard
    ChatService --> ToolArgumentSanitizer
    ChatService --> ToolCallSummarizer
    AllowedToolsResolver --> ToolAccessPolicy
    ToolAccessPolicy --> ToolAccessRules : same class as mcp-server ToolGuard
    ToolAccessRules --> ToolRequirement
    ToolAccessPolicy ..> CurrentUser : roles + permissions
    ChatRequestContext --> CurrentUser
    SystemPromptFactory ..> ToolAccessRules : missing-access guide
    AllowedToolsResolver ..> AllowedTools : creates
    McpToolExecutor --> ToolAccessPolicy
    McpToolExecutor ..> McpAuthHeaderCustomizer : headers via Reactor Context
    McpToolExecutor ..> PerUserMcpClientFactory : fallback mode
    ConversationService --> ConversationRepository
    ConversationService --> ChatMessageRepository
    HistoryAssembler --> ChatMessageRepository
    ConversationRepository ..> Conversation
    ChatMessageRepository ..> ChatMessage
    ChatMessage --> MessageRole
    ChatMessage --> ToolStatus
    Conversation "1" --> "many" ChatMessage
    AiConfig ..> McpAuthHeaderCustomizer
```

(`ChatClient`, `McpAsyncClient`, `ToolCallback`, `Message`, `Prompt` are Spring AI / MCP SDK types. `CurrentUser`, `ToolAccessRules`, `ToolRequirement` and `Permission` come from `shopmcp-common`. Roles are plain strings because custom role names are defined at runtime.)

## 2. Class responsibilities

| Class | Responsibility |
|---|---|
| `ChatController` | Validates `ChatRequest`, builds `ChatRequestContext` from the `Jwt` (`CurrentUser` from `sub`, `name`, `roles`, `permissions` via `CurrentUserResolver`; raw token value) and the `X-Correlation-Id` (Reactor Context), calls the rate limiter, delegates. `/stream` returns `Flux<ServerSentEvent<?>>` with `produces = text/event-stream`. Errors **before** the first event → normal ProblemDetail. After that → an `error` event |
| `ConversationController` | Owner‑scoped list/get/delete. `DELETE` → `204` |
| `ChatService` | Orchestrates a turn: turn guard → load/create conversation → save USER row (its id becomes `chatMessageId`) → history → tools → system prompt → tool loop (max 8 iterations / 16 calls, LLM timeout 60 s) → persist TOOL + ASSISTANT rows → response. Blocking Spring AI calls, if any, go to `Schedulers.boundedElastic()`. Prefer `ChatClient …stream()` (reactive) and aggregate, so no Netty thread ever blocks |
| `ConversationService` | All DB access via repositories. Ownership enforced in every query (`… AND user_id = ?`). `completeTurn` runs in a `TransactionalOperator` |
| `HistoryAssembler` | Implements README §5.6: window of 20 dialogue rows, tool rows since the oldest, grouping into `AssistantMessage(toolCalls)` + `ToolResponseMessage`, truncation to 2,000 chars |
| `SystemPromptFactory` | Fills the template from README §7: first name, role names, permission names, and the "Not available to this user" guide computed from `ToolAccessRules` + `Permission` descriptions for the permissions the user lacks |
| `ChatRateLimiter` | Token bucket per `userId` (capacity 20, refill 20/min), Caffeine `expireAfterAccess 10m`. Empty bucket → `ChatRateLimitedException(retryAfterSeconds)` |
| `ConversationTurnGuard` | Caffeine‑backed set of in‑flight conversation ids (`expireAfterWrite 3m` as a safety net). Busy → `ChatRateLimitedException` with detail "a reply is still being generated". The permit is released in `doFinally` |
| `ToolAccessPolicy` | Thin, pure wrapper: `ToolAccessRules.isAllowed(toolName, user.roles(), user.permissions())`. Unknown tool → `false`. `forbiddenResult` builds the local `TOOL_FORBIDDEN` JSON with `details.required` from `requirement.describe()` (same wording as mcp-server). Unit‑tested with a matrix of users (customer, vendor, `SUPPORT_AGENT`, `CATALOG_MANAGER`, admin) against every tool in the catalog |
| `AllowedToolsResolver` | Cached `tools/list` (TTL 10 min, stale fallback ≤ 24 h), fetched reactively **with the caller's context**, then filtered by `ToolAccessPolicy` with the request's `CurrentUser` (roles **and** permissions), then wrapped as Spring AI `ToolCallback`s (definitions only). Tools listed by mcp-server but unknown to `ToolAccessRules` are dropped with a WARN (version skew) |
| `McpToolExecutor` | Executes one tool call: name ∉ allowed → local `TOOL_FORBIDDEN` result via `ToolAccessPolicy.forbiddenResult` (no network). Else `mcpClient.callTool(new CallToolRequest(name, argsMap))` with `.contextWrite(ChatRequestContext.KEY → ctx)` and `.timeout(30s)`. Maps `CallToolResult` → `ToolOutcome(text, status)`. Transport errors → `McpServerUnavailableException`. HTTP 401 → `TokenExpiredException` (common `TOKEN_EXPIRED`) |
| `McpAuthHeaderCustomizer` | `ExchangeFilterFunction` on the MCP transport's WebClient: adds `Authorization`, `X-Chat-Message-Id`, `X-Correlation-Id` from the Reactor Context. Fails closed for POSTs without context |
| `PerUserMcpClientFactory` | Fallback (`header-propagation: PER_TOKEN_CLIENT`): one `McpAsyncClient` per token hash with fixed headers, cached until the token expires |
| `ToolArgumentSanitizer` | Redacts `cardToken`, masks `upiId`, `gstin`, `businessPhone` before persistence and before SSE `tool_call` events |
| `ToolCallSummarizer` | One‑line summary for API/SSE: errors → `"<code>"`. Results with `total` → `"N results"`. `orderNumber` + `status` → `"ORD-… CONFIRMED"`. `added`/`updated`/`removed` → `"cart total ₹X"`. Else `"done"` |
| `SecurityConfig` | Resource server. `/api/chat/**` authenticated. `/actuator/health/**` permitAll. Everything else `denyAll`. CSRF off |
| `AiConfig` | `ChatClient` bean (default system prompt **not** set globally, since it's per request), `McpToolNamePrefixGenerator.noPrefix()`, the hook that attaches `McpAuthHeaderCustomizer` to the MCP transport WebClient (⚠️ VERIFY hook type) |

## 3. DTO catalog

### 3.1 Requests

| Record | Field | Type | Validation |
|---|---|---|---|
| `ChatRequest` | `conversationId` | `String` | optional, `@Pattern(UUID)` |
| | `message` | `String` | `@NotBlank`. Length > 2,000 after trim → `MessageTooLongException` (checked in the controller so the specific code `MESSAGE_TOO_LONG` is returned instead of `VALIDATION_FAILED`) |

### 3.2 Responses

| Record | Fields |
|---|---|
| `ChatResponse` | `String conversationId`, `String messageId` (ASSISTANT row id), `String reply`, `List<ToolCallSummary> toolCalls`, `UsageResponse usage` |
| `ToolCallSummary` | `String tool`, `ToolStatus status`, `String summary` |
| `UsageResponse` | `int inputTokens`, `int outputTokens` |
| `ConversationSummaryResponse` | `String id`, `String title`, `int messageCount`, `Instant lastMessageAt`, `Instant createdAt` |
| `ConversationDetailResponse` | `String id`, `String title`, `int messageCount`, `Instant createdAt`, `Instant lastMessageAt`, `List<ChatMessageResponse> messages`, `boolean hasMore` |
| `ChatMessageResponse` | `String id`, `MessageRole role`, `String content` (USER/ASSISTANT only), `String toolName`, `ToolStatus toolStatus`, `String summary` (TOOL only, with `includeTools=true`), `Instant createdAt` |
| `PageResponse<ConversationSummaryResponse>` | the service's own `dto/response/PageResponse` |

### 3.3 SSE event payloads (`ChatStreamEvent` sealed interface)

| Event name | Record | Fields |
|---|---|---|
| `conversation` | `ConversationEvent` | `conversationId`, `userMessageId`, `title` |
| `tool_call` | `ToolCallEvent` | `id` (tool‑use id), `tool`, `arguments` (**sanitized** JSON object) |
| `tool_result` | `ToolResultEvent` | `id`, `tool`, `status`, `summary` |
| `token` | `TokenEvent` | `text` (delta) |
| `done` | `DoneEvent` | `messageId`, `reply`, `toolCalls` (`List<ToolCallSummary>`), `usage` |
| `error` | `ErrorEvent` | `code`, `message`, `correlationId`, `retryAfterSeconds` (optional) |

### 3.4 Internal records

| Record | Fields |
|---|---|
| `ChatRequestContext` | `bearerToken`, `CurrentUser user` (`userId`, `firstName`, `roles`, `permissions`), `chatMessageId`, `correlationId`. `toString()` redacts the token |
| `AllowedTools` | `List<ToolCallback> callbacks`, `Set<String> names`, `boolean toolsUnavailable` |
| `ToolOutcome` | `String toolCallId`, `String toolName`, `String sanitizedArgs`, `String resultText`, `ToolStatus status`, `Duration took` |
| `TurnState` | conversation, user row, messages so far, iteration, tool outcomes, usage totals, reply text |
| `TurnResult` | assistant row, tool outcomes, usage |

## 4. Exceptions

All extend `ShopException` (common) and are rendered by `GlobalExceptionHandler` as RFC 9457 ProblemDetails. In the streaming endpoint, after the first event they become an `error` SSE event instead.

| Exception | Code | HTTP | When |
|---|---|---|---|
| (Bean Validation) | `VALIDATION_FAILED` | 400 | Blank message, bad `conversationId` format, bad paging |
| `MessageTooLongException` | `MESSAGE_TOO_LONG` | 400 | Message > 2,000 chars |
| (security) | `UNAUTHORIZED` / `TOKEN_EXPIRED` | 401 | Bad or expired JWT on our endpoint |
| `TokenExpiredException` | `TOKEN_EXPIRED` | 401 | mcp-server answered `401` mid‑turn |
| `ConversationNotFoundException` | `CONVERSATION_NOT_FOUND` | 404 | Unknown or not owned |
| `ChatRateLimitedException` | `RATE_LIMITED` | 429 (+ `Retry-After`) | Bucket empty, or a turn is already running in this conversation |
| `LlmUnavailableException` | `LLM_UNAVAILABLE` | 503 (+ `Retry-After: 10`) | Timeout (60 s), provider 5xx/overloaded after retries, provider 429 after retries |
| `McpServerUnavailableException` | `MCP_SERVER_UNAVAILABLE` | 503 (+ `Retry-After: 30`) | Tool needed but mcp-server unreachable/5xx/timeout, or POST without context (fail closed) |
| anything else | `INTERNAL_ERROR` | 500 | Logged with stack trace, not returned |

> Tool‑level errors (`TOOL_FORBIDDEN`, `CONFIRMATION_REQUIRED`, `PAYMENT_DECLINED`, …) are **not** exceptions in this service. They're tool results the model reads, and they show up as `toolCalls[].status = ERROR`.

## 5. Mapper responsibilities (`ConversationMapper`)

| Method | Mapping |
|---|---|
| `toSummary(Conversation)` | → `ConversationSummaryResponse` |
| `toDetail(Conversation, List<ChatMessage>, boolean includeTools, boolean hasMore)` | Drops TOOL rows unless `includeTools`. For TOOL rows: `toolName`, `toolStatus`, `summary` (via `ToolCallSummarizer`), **never** `tool_arguments_json` or raw content |
| `toToolCallSummary(ToolOutcome)` | → `ToolCallSummary` |
| `toChatResponse(TurnResult, Conversation)` | → `ChatResponse` |
