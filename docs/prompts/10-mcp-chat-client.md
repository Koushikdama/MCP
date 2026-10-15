# 10 — mcp-chat-client Prompt

```text
Build mcp-chat-client (phase P9) as a separate Spring Boot project. Add it to the root pom.

Read fully: docs/13-mcp-chat-client/* and docs/01-cross-cutting/02-authentication-authorization.md §6.
Check the current Spring AI docs for the Anthropic chat starter, the MCP client starter (WebFlux, Streamable HTTP),
and how to add per-request headers to MCP client calls. Resolve the "⚠️ VERIFY" notes before coding.

Implement exactly:
- Flyway from the ER doc (conversations, chat_messages) with R2DBC repositories (no blocking JDBC chat memory).
- POST /api/v1/chat and POST /api/v1/chat/stream (SSE events as documented), conversation list/detail/delete with ownership.
- Per request: roles + permissions from the JWT → ToolAccessPolicy filters MCP tools via shopmcp-common ToolAccessRules → ChatClient
  with only the allowed tools, the documented system prompt (first name + roles, never the token), the last 20 messages,
  max 8 tool iterations, 60 s LLM timeout.
- Forward the user's JWT, X-Chat-Message-Id and X-Correlation-Id on every MCP request.
- Rate limit 20 messages/min per user, MESSAGE_TOO_LONG > 2000 chars, LLM_UNAVAILABLE / MCP_SERVER_UNAVAILABLE mapping.
- Model configurable via CHAT_MODEL (default claude-opus-5-5).

Tests: a USER request never offers admin_* tools to the model (assert the tool list passed to ChatClient); a SUPPORT_AGENT
with users:read is offered admin_list_users but not admin_set_user_status or role-management tools;
conversation of user A is 404 for user B; SSE emits done last; stored messages contain no JWT.
```
