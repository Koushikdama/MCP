# 09 — mcp-server Prompt

```text
Build mcp-server (phase P8). Add it to the root pom (and the Spring AI BOM to dependencyManagement).

Read fully: docs/12-mcp-server/* and docs/01-cross-cutting/02-authentication-authorization.md §6.
First check the current Spring AI MCP documentation for the exact server starter (WebFlux, Streamable HTTP),
the tool annotation style and how a tool reads request headers. Resolve every "⚠️ VERIFY" note in the docs and
tell me what you found before coding.

Implement exactly:
- MCP server over Streamable HTTP at /mcp, secured as an OAuth2 resource server (same JWKS).
- RequestContextExtractor putting Authorization, X-Chat-Message-Id and X-Correlation-Id into the MCP request context.
- GatewayClient calling the PUBLIC gateway API with the caller's JWT (never in tool inputs or outputs).
- Every tool in 01-tools-catalog.md with the exact name, LLM-facing description, input schema, required role,
  confirm handling and compact output format.
- ToolGuard (role/permission check via shopmcp-common ToolAccessRules → TOOL_FORBIDDEN without calling the gateway, confirm check → CONFIRMATION_REQUIRED),
  ToolErrorMapper (ProblemDetail → isError tool result with code/message/hint), IdempotencyKeyFactory (UUIDv5).

Tests: USER calling admin_list_users → TOOL_FORBIDDEN and the gateway is never called (WireMock verify 0 requests);
checkout without confirm → CONFIRMATION_REQUIRED; JWT forwarded unchanged; 401 from gateway → session-expired hint.
Then explain how to test it manually with MCP Inspector using a bearer token.
```
