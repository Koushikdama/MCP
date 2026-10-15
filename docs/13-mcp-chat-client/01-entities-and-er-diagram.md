# 13.01 — Entities & ER Diagram (`chat_db`)

Two tables. `user_id` refers to user-service (no FK, other database). **No JWTs, API keys or raw payment details are ever stored.**

## 1. ER diagram

```mermaid
erDiagram
    conversations ||--o{ chat_messages : "has"

    conversations {
        CHAR(36) id PK
        CHAR(36) user_id "user-service users.id (no FK)"
        VARCHAR(60) title "first 60 chars of first message"
        INT message_count "USER + ASSISTANT rows"
        DATETIME(6) last_message_at
        DATETIME(6) created_at
        DATETIME(6) updated_at
    }

    chat_messages {
        CHAR(36) id PK
        CHAR(36) conversation_id FK
        VARCHAR(30) role "USER, ASSISTANT, TOOL"
        TEXT content
        VARCHAR(64) tool_name "TOOL only"
        VARCHAR(100) tool_call_id "TOOL only"
        JSON tool_arguments_json "TOOL only, sanitized"
        VARCHAR(30) tool_status "SUCCESS, ERROR"
        INT input_tokens "ASSISTANT only"
        INT output_tokens "ASSISTANT only"
        DATETIME(6) created_at "app-assigned, strictly increasing per turn"
        DATETIME(6) updated_at
    }
```

> External reference: `conversations.user_id` → user-service `users.id` (JWT `sub`). There is no FK constraint (different database), but the column is indexed.

### 1.1 What one turn writes

| Order | Row | Notes |
|---|---|---|
| 1 | `chat_messages` USER | Written **before** the LLM is called. Its `id` is the turn's `X-Chat-Message-Id` |
| 2…n | `chat_messages` TOOL (one per tool call) | Written at the end of the turn (or in `doFinally` on failure), in call order |
| n+1 | `chat_messages` ASSISTANT | Final reply text + token usage summed over all LLM iterations of the turn |
| — | `conversations` update | `message_count += 2`, `last_message_at = now`, `updated_at = now` (atomic SQL) |

Rows 2…n+1 and the counter update are one transaction (`TransactionalOperator`).

## 2. Table `conversations`

| Column | Type | Null | Default | Constraints | Description |
|---|---|---|---|---|---|
| `id` | `CHAR(36)` | no | — | PK | UUID v4 (app‑generated) |
| `user_id` | `CHAR(36)` | no | — | indexed | Owner (JWT `sub`) |
| `title` | `VARCHAR(60)` | no | — | | First 60 chars of the first message, whitespace collapsed, trimmed |
| `message_count` | `INT` | no | `0` | `CHECK (message_count >= 0)` | Count of USER + ASSISTANT rows (TOOL rows not counted) |
| `last_message_at` | `DATETIME(6)` | no | — | indexed with `user_id` | UTC time of the latest message, used for sorting the list |
| `created_at` | `DATETIME(6)` | no | — | | UTC |
| `updated_at` | `DATETIME(6)` | no | — | | UTC |

**Indexes**

| Name | Columns | Why |
|---|---|---|
| `PRIMARY` | `id` | |
| `idx_conversations_user_last` | `user_id, last_message_at` | "My conversations, most recent first" + ownership filter |

**Entity**

```java
@Table("conversations")
@Getter @Setter
public class Conversation extends BaseEntity {          // BaseEntity: id, createdAt, updatedAt, Persistable<String>
    private String userId;
    private String title;
    private int messageCount;
    private Instant lastMessageAt;

    public static Conversation start(String userId, String firstMessage, Instant now) {
        Conversation c = new Conversation();
        c.markNew();
        c.userId = userId;
        c.title = TitleUtil.fromFirstMessage(firstMessage);   // collapse whitespace, trim, cut at 60
        c.messageCount = 0;
        c.lastMessageAt = now;
        return c;
    }
}
```

## 3. Table `chat_messages`

| Column | Type | Null | Default | Constraints | Description |
|---|---|---|---|---|---|
| `id` | `CHAR(36)` | no | — | PK | UUID v4. For USER rows this is the `X-Chat-Message-Id` sent to mcp-server |
| `conversation_id` | `CHAR(36)` | no | — | FK → `conversations.id` **ON DELETE CASCADE** | |
| `role` | `VARCHAR(30)` | no | — | Java enum `MessageRole` | `USER`, `ASSISTANT`, `TOOL` |
| `content` | `TEXT` | yes | `NULL` | | USER: message (≤ 2,000 chars). ASSISTANT: reply (truncated to 16,000 chars). TOOL: tool result text, i.e. the compact JSON from mcp-server (≤ 8,000 chars) |
| `tool_name` | `VARCHAR(64)` | yes | `NULL` | required when `role = TOOL` (Java) | e.g. `search_products` |
| `tool_call_id` | `VARCHAR(100)` | yes | `NULL` | required when `role = TOOL` (Java) | The LLM's tool‑use id (`toolu_…`), needed to rebuild the call/result pair on replay |
| `tool_arguments_json` | `JSON` | yes | `NULL` | TOOL only | Arguments **after** `ToolArgumentSanitizer` (`cardToken` → `"***"` …) |
| `tool_status` | `VARCHAR(30)` | yes | `NULL` | required when `role = TOOL` (Java), enum `ToolStatus` | `SUCCESS` or `ERROR` (`isError: true`, a locally refused call, or a transport failure) |
| `input_tokens` | `INT` | yes | `NULL` | ASSISTANT only | Sum over all LLM calls in the turn |
| `output_tokens` | `INT` | yes | `NULL` | ASSISTANT only | Sum over all LLM calls in the turn (includes thinking tokens) |
| `created_at` | `DATETIME(6)` | no | — | | **Set by the app**, not by auditing: `turnStart + i µs` so rows within a turn sort deterministically |
| `updated_at` | `DATETIME(6)` | no | — | | Same as `created_at` (rows are immutable). Kept for the schema convention |

**Indexes**

| Name | Columns | Why |
|---|---|---|
| `PRIMARY` | `id` | |
| `idx_chat_messages_conv_created` | `conversation_id, created_at` | History window, conversation detail, tool rows since T0 |

Ordering everywhere is `ORDER BY created_at, id`.

**Entity**

```java
@Table("chat_messages")
@Getter @Setter
public class ChatMessage implements Persistable<String> {   // no @CreatedDate: created_at is assigned explicitly
    @Id private String id;
    private String conversationId;
    private MessageRole role;
    private String content;
    private String toolName;
    private String toolCallId;
    private String toolArgumentsJson;     // JSON column mapped as String (r2dbc-mysql)
    private ToolStatus toolStatus;
    private Integer inputTokens;
    private Integer outputTokens;
    private Instant createdAt;
    private Instant updatedAt;
    @Transient private boolean isNew;

    public static ChatMessage user(String conversationId, String text, Instant at) { ... }
    public static ChatMessage tool(String conversationId, String toolCallId, String toolName,
                                   String sanitizedArgsJson, String resultText, ToolStatus status, Instant at) { ... }
    public static ChatMessage assistant(String conversationId, String text, int in, int out, Instant at) { ... }

    @Override public boolean isNew() { return isNew; }
}
```

### 3.1 Repository queries

| Repository method | SQL / derivation | Returns |
|---|---|---|
| `ConversationRepository.findByIdAndUserId(id, userId)` | derived | `Mono<Conversation>` |
| `ConversationRepository.findByUserIdOrderByLastMessageAtDesc(userId, Pageable)` | derived | `Flux<Conversation>` |
| `ConversationRepository.countByUserId(userId)` | derived | `Mono<Long>` |
| `ConversationRepository.deleteByIdAndUserId(id, userId)` | derived `@Modifying` | `Mono<Long>` (0 → not found) |
| `ConversationRepository.recordTurn(id, userId, delta, at)` | `UPDATE conversations SET message_count = message_count + :delta, last_message_at = :at, updated_at = :at WHERE id = :id AND user_id = :userId` | `Mono<Integer>` |
| `ChatMessageRepository.findRecentDialogue(convId, limit)` | `SELECT * FROM chat_messages WHERE conversation_id = :c AND role IN ('USER','ASSISTANT') ORDER BY created_at DESC, id DESC LIMIT :limit` | `Flux<ChatMessage>` |
| `ChatMessageRepository.findToolRowsSince(convId, since)` | `SELECT * FROM chat_messages WHERE conversation_id = :c AND role = 'TOOL' AND created_at >= :since ORDER BY created_at, id` | `Flux<ChatMessage>` |
| `ChatMessageRepository.findPageForConversation(convId, before, limit)` | `… WHERE conversation_id = :c AND created_at < :before ORDER BY created_at DESC, id DESC LIMIT :limit` (keyset) | `Flux<ChatMessage>` |
| `ChatMessageRepository.saveAll(rows)` | inserts (`isNew = true`) | `Flux<ChatMessage>` |

## 4. Enums

| Enum | Values | Stored as |
|---|---|---|
| `MessageRole` | `USER`, `ASSISTANT`, `TOOL` | `VARCHAR(30)` |
| `ToolStatus` | `SUCCESS`, `ERROR` | `VARCHAR(30)` |

Both are validated in Java (no MySQL `ENUM`, per the database strategy).

## 5. Flyway `V1__create_tables.sql`

```sql
-- chat_db : mcp-chat-client
-- Conversations and messages for the AI shopping assistant.
-- Never store JWTs, API keys, card tokens or full UPI ids here.

CREATE TABLE conversations (
    id               CHAR(36)     NOT NULL,
    user_id          CHAR(36)     NOT NULL,
    title            VARCHAR(60)  NOT NULL,
    message_count    INT          NOT NULL DEFAULT 0,
    last_message_at  DATETIME(6)  NOT NULL,
    created_at       DATETIME(6)  NOT NULL,
    updated_at       DATETIME(6)  NOT NULL,
    CONSTRAINT pk_conversations PRIMARY KEY (id),
    CONSTRAINT chk_conversations_message_count CHECK (message_count >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_conversations_user_last ON conversations (user_id, last_message_at);

CREATE TABLE chat_messages (
    id                   CHAR(36)      NOT NULL,
    conversation_id      CHAR(36)      NOT NULL,
    role                 VARCHAR(30)   NOT NULL,
    content              TEXT          NULL,
    tool_name            VARCHAR(64)   NULL,
    tool_call_id         VARCHAR(100)  NULL,
    tool_arguments_json  JSON          NULL,
    tool_status          VARCHAR(30)   NULL,
    input_tokens         INT           NULL,
    output_tokens        INT           NULL,
    created_at           DATETIME(6)   NOT NULL,
    updated_at           DATETIME(6)   NOT NULL,
    CONSTRAINT pk_chat_messages PRIMARY KEY (id),
    CONSTRAINT fk_chat_messages_conversation
        FOREIGN KEY (conversation_id) REFERENCES conversations (id) ON DELETE CASCADE,
    CONSTRAINT chk_chat_messages_tokens
        CHECK ((input_tokens IS NULL OR input_tokens >= 0) AND (output_tokens IS NULL OR output_tokens >= 0))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE INDEX idx_chat_messages_conv_created ON chat_messages (conversation_id, created_at);
```

## 6. Sample data

Asha (USER) searches for earbuds and adds the cheapest to her cart. One turn: 1 USER, 2 TOOL, 1 ASSISTANT row.

```sql
INSERT INTO conversations (id, user_id, title, message_count, last_message_at, created_at, updated_at) VALUES
('0b9f3c1a-6e2d-4a8b-9c7f-1d2e3f4a5b6c', '3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22',
 'find earbuds under 2000 and add the cheapest to my cart', 2,
 '2026-10-14 10:05:09.000003', '2026-10-14 10:05:01.000000', '2026-10-14 10:05:09.000003');

INSERT INTO chat_messages (id, conversation_id, role, content, tool_name, tool_call_id, tool_arguments_json, tool_status,
                           input_tokens, output_tokens, created_at, updated_at) VALUES
('7a1e2b3c-4d5e-4f60-8a9b-0c1d2e3f4a5b', '0b9f3c1a-6e2d-4a8b-9c7f-1d2e3f4a5b6c', 'USER',
 'find earbuds under 2000 and add the cheapest to my cart', NULL, NULL, NULL, NULL, NULL, NULL,
 '2026-10-14 10:05:01.000000', '2026-10-14 10:05:01.000000'),
('8b2f3c4d-5e6f-4a71-9b0c-1d2e3f4a5b6c', '0b9f3c1a-6e2d-4a8b-9c7f-1d2e3f4a5b6c', 'TOOL',
 '{"total":7,"page":0,"hasMore":true,"items":[{"productId":"9b2f6c1e-3a47-4d2b-8f0e-1c5a7d9e2b31","name":"Boat Airdopes 141","price":1299.00,"currency":"INR","inStock":true}]}',
 'search_products', 'toolu_01HxQ7', '{"query":"earbuds","maxPrice":2000,"sort":"PRICE_ASC","size":5}', 'SUCCESS', NULL, NULL,
 '2026-10-14 10:05:09.000001', '2026-10-14 10:05:09.000001'),
('9c3a4d5e-6f70-4b82-8c1d-2e3f4a5b6c7d', '0b9f3c1a-6e2d-4a8b-9c7f-1d2e3f4a5b6c', 'TOOL',
 '{"added":{"productId":"9b2f6c1e-3a47-4d2b-8f0e-1c5a7d9e2b31","name":"Boat Airdopes 141","quantity":1,"unitPrice":1299.00},"cart":{"itemCount":1,"total":1299.00,"currency":"INR"}}',
 'add_to_cart', 'toolu_01Jk2M', '{"productId":"9b2f6c1e-3a47-4d2b-8f0e-1c5a7d9e2b31","quantity":1}', 'SUCCESS', NULL, NULL,
 '2026-10-14 10:05:09.000002', '2026-10-14 10:05:09.000002'),
('ad4b5e6f-7081-4c93-9d2e-3f4a5b6c7d8e', '0b9f3c1a-6e2d-4a8b-9c7f-1d2e3f4a5b6c', 'ASSISTANT',
 'The cheapest earbuds under ₹2,000 are the Boat Airdopes 141 at ₹1,299, and I''ve added one to your cart. Your cart total is now ₹1,299. Want to check out?',
 NULL, NULL, NULL, NULL, 6240, 412,
 '2026-10-14 10:05:09.000003', '2026-10-14 10:05:09.000003');
```

A sanitized `pay_order` row stores its arguments as `{"orderId":"e7c1…","method":"CARD","cardToken":"***","confirm":true}`.
