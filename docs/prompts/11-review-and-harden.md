# 11 — Review & Harden Prompt

```text
All ShopMCP services are built. Do a cross-service review (phase P10). Work one service at a time, sequentially.

For each service:
1. Contract check: compare every controller endpoint, DTO field, status code and error code with
   docs/<NN>-<service>/03-api-endpoints.md and docs/01-cross-cutting/*. List every mismatch with file:line.
2. Inter-service check: every client DTO matches docs/01-cross-cutting/03-inter-service-communication.md §5.
3. Security check: every non-public endpoint requires a token, admin/vendor rules apply, ownership is filtered in
   queries, internal endpoints require X-Internal-Token, no secrets in logs.
4. Reactive check: no .block(), no blocking I/O on event-loop threads, BCrypt offloaded, no ThreadLocal context.
5. Tests: add the missing tests from the service's prompt file. Add ArchUnit rules
   (controllers don't access repositories; no spring-web MVC classes; every public method of an Admin*Controller
   is annotated with @PreAuthorize).
6. Docs sync: if code is right and docs are wrong, update the docs. Otherwise fix the code.

Then run the full smoke test from docs/14-deployment/01-local-setup.md §7 and report results.
Report as a table: service | mismatches found | fixed | remaining.
```
