# 00 — Master Context Prompt (paste first in every session)

```text
You are helping me build "ShopMCP", a multi-vendor e-commerce platform made of reactive Spring Boot
microservices plus an MCP (Model Context Protocol) chat layer. The complete design lives in ./docs and is
the single source of truth. Read before writing code:

  docs/00-overview/*                       (scope, architecture, tech stack, project structure)
  docs/01-cross-cutting/*                  (API conventions, auth, inter-service contract, DB, error codes, logging)
  docs/<NN>-<service>/*                    (the service I ask you to build: README, ER, class diagram, endpoints, sequences)

Non-negotiable rules:
1. Java 21, Spring Boot (current supported line from start.spring.io), Maven, Spring WebFlux ONLY
   (no spring-boot-starter-web, no blocking calls, never .block() in main code).
2. Layered packages: controller / service / repository / entity / dto(request,response) / mapper / client /
   exception / security / config / scheduler. NOT hexagonal. Controllers never touch repositories.
3. MySQL via R2DBC (io.asyncer:r2dbc-mysql) + Flyway (JDBC) migrations exactly matching the ER doc.
   UUID CHAR(36) ids generated in the app; entities implement Persistable<String>.
4. Inter-service calls: @LoadBalanced WebClient to lb://<service>/internal/v1/... with X-Internal-Token,
   timeouts, retries only for idempotent calls, Resilience4j circuit breakers. No Kafka.
5. Security: OAuth2 resource server validating RS256 JWTs from the JWKS URI. System roles USER/VENDOR/ADMIN plus
   admin-defined custom roles (docs/01-cross-cutting/07-roles-and-permissions.md). Admin endpoints use
   @PreAuthorize("hasAuthority('<permission>')"), never hasRole of a custom role; role management is hasRole('ADMIN').
   Ownership is enforced inside repository queries (findByIdAndUserId). Not-owned returns 404.
6. Errors: RFC 9457 ProblemDetail with the exact codes from docs/01-cross-cutting/05-error-codes.md.
7. DTOs are Java records with Bean Validation. Never expose entities. Request DTOs never contain id/userId/role/status.
8. Endpoint paths, request/response fields, status codes and internal contracts must match the docs exactly.
   If something in the docs is ambiguous or wrong, STOP and ask me, or propose a doc change. Never silently diverge.
9. Tests: JUnit 5 + StepVerifier for services, @WebFluxTest + WebTestClient for controllers,
   Testcontainers MySQL for repositories, WireMock for clients.
10. Use shopmcp-common for shared code (errors, security, correlation id, internal WebClient, PageResponse).

Work style:
- First reply with a short plan: files you will create, in order, and any doc questions.
- Then implement in small steps (entities + migration → repositories → services → controllers → clients → tests),
  compiling after each step (./mvnw -q -DskipTests compile) and running tests at the end.
- Finish with: what was built, how to run it, which docs sections it implements, and anything left TODO.
```
