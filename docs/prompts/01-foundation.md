# 01 — Foundation Prompt

```text
Build the foundation of ShopMCP (phase P0 in docs/15-roadmap/01-build-plan.md).

Read: docs/00-overview/04-project-structure.md, docs/01-cross-cutting/* (all), docs/02-discovery-server/README.md,
docs/03-api-gateway/* (all), docs/14-deployment/01-local-setup.md.

Create:
1. Root aggregator pom.xml (packaging pom) listing modules: shopmcp-common, discovery-server, api-gateway
   (add the other services later). Centralise versions in <dependencyManagement> via the Spring Boot,
   Spring Cloud and (later) Spring AI BOMs. Pick the compatible versions shown by start.spring.io.
2. docker-compose.yml and docker/mysql/init/01-create-databases.sql exactly as in the local-setup doc. .gitignore, .env.example.
3. shopmcp-common (plain jar + Spring Boot auto-configuration):
   - error: ShopException(code, HttpStatus, message, extra properties), ErrorCode enum (common codes),
     GlobalExceptionHandler producing RFC 9457 ProblemDetail with code, traceId, correlationId, timestamp, errors[]
     (handle WebExchangeBindException, ServerWebInputException, ShopException, AccessDeniedException, generic).
   - security: CurrentUser record (userId, email, roles, permissions), CurrentUserResolver (Mono<CurrentUser> from
     ReactiveSecurityContextHolder), Permission enum (catalog from 07-roles-and-permissions.md §3, with isPermission()),
     ToolAccessRules (MCP tool → required role/permission, from docs/12-mcp-server/01-tools-catalog.md),
     JwtRoleConverter ("roles" → ROLE_*, "permissions" → authorities as-is), issuer/audience validator, InternalTokenFilter (WebFilter on /internal/**,
     constant-time compare, 401 INVALID_INTERNAL_TOKEN).
   - web: CorrelationIdFilter (Reactor Context + MDC), PageResponse<T> record with static of(content, page, size, total).
   - client: InternalWebClientConfig (@LoadBalanced WebClient.Builder with timeouts, X-Internal-Token, correlation propagation),
     DownstreamUnavailableException / DownstreamTimeoutException, RetryPolicy.isTransient.
   - autoconfigure: register everything via META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports,
     with properties record ShopmcpProperties (shopmcp.security.*, shopmcp.internal.*).
   Unit tests for GlobalExceptionHandler and InternalTokenFilter.
4. discovery-server per its README.
5. api-gateway per docs/03-api-gateway: routes table, /api/v1/admin/** = ROLE_ADMIN or any permission (AdminAccess), global filters (internal path blocking → 404, strip internal headers,
   correlation id, access log), SecurityConfig edge rules, in-memory token-bucket rate limiters + key resolvers,
   per-route timeouts and circuit breakers with FallbackController, GatewayErrorWebExceptionHandler, CORS.
   Tests: /internal/** → 404, missing token on protected route → 401 ProblemDetail, rate limit → 429.
   Verify the correct gateway property prefix for the chosen Spring Cloud version.

Done when: docker compose up -d mysql works, Eureka at :8761 shows api-gateway, and curl :8080/internal/v1/x returns a 404 ProblemDetail.
```
