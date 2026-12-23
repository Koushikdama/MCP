# 03 — Tech Stack

> **Version rule:** generate every project from <https://start.spring.io> using the **current supported Spring Boot line** (4.1.x at the time of writing). Then pick the **Spring Cloud** and **Spring AI** versions that start.spring.io marks as compatible. Do not hand‑pick versions that start.spring.io says are incompatible.

## 1. Core

| Concern | Choice | Notes |
|---|---|---|
| Language | **Java 21 (LTS)** | Records for DTOs, `sealed` types and pattern matching where useful |
| Framework | **Spring Boot 4.1.x** | `spring-boot-starter-webflux` (Netty). No `spring-boot-starter-web` anywhere |
| Build | **Maven** (wrapper `mvnw`) | Parent aggregator POM at repo root |
| Architecture | Layered: Controller → Service → Repository | See [04-project-structure.md](04-project-structure.md) |

## 2. Per‑concern libraries

| Concern | Library | Used in |
|---|---|---|
| Reactive DB access | `spring-boot-starter-data-r2dbc` + **`io.asyncer:r2dbc-mysql`** | All services with a DB |
| Schema migration | **Flyway** (`flyway-core` + `flyway-mysql`) + `mysql-connector-j` (JDBC, used **only** by Flyway at startup) | All services with a DB |
| Validation | `spring-boot-starter-validation` (Jakarta Bean Validation) | All |
| Security | `spring-boot-starter-security` (reactive) in every service; `spring-boot-starter-oauth2-resource-server` **only in the api-gateway** (services validate no token) | All except discovery |
| JWT signing | Spring Security `NimbusJwtEncoder` (RS256) | user-service |
| Service discovery | `spring-cloud-starter-netflix-eureka-server` / `-client` | discovery / all |
| Gateway | `spring-cloud-starter-gateway` (reactive, **server-webflux** variant) | api-gateway |
| Client load balancing | `spring-cloud-starter-loadbalancer` + `@LoadBalanced WebClient.Builder` | Services that call others |
| Resilience | `resilience4j-spring-boot3` / `resilience4j-reactor` (use the artifact matching your Boot line) | Services that call others, gateway |
| Rate limiting | Gateway `RequestRateLimiter` (in‑memory or Redis later) | api-gateway |
| API docs | `springdoc-openapi-starter-webflux-ui` (**3.0.x for Boot 4**) | All REST services |
| Mapping | Hand‑written mapper classes (`mapper/`), or MapStruct | All |
| Boilerplate | **No Lombok for DTOs** (use records). Lombok optional for entities (`@Getter @Setter`) | All |
| Observability | `spring-boot-starter-actuator`, `micrometer-registry-prometheus`, Micrometer Tracing + OpenTelemetry bridge | All |
| Logging | Logback, JSON in non‑local profiles (`logstash-logback-encoder` or Boot structured logging) | All |
| MCP server | **Spring AI** `spring-ai-starter-mcp-server-webflux` (Streamable HTTP transport) | mcp-server |
| MCP client | **Spring AI** `spring-ai-starter-mcp-client-webflux` | mcp-chat-client |
| LLM | **Spring AI** `spring-ai-starter-model-anthropic`. Default model `claude-opus-5-5`; switch to `claude-sonnet-5-5` / `claude-haiku-5-5` to cut cost and latency | mcp-chat-client |
| Local caching | **Caffeine** `AsyncCache` (e.g. 60 s vendor lookups) | product, inventory, order |
| GitHub API | Plain `WebClient` against `https://api.github.com` (Contents API) | product-service |
| Password hashing | `BCryptPasswordEncoder` (strength 12), run on `Schedulers.boundedElastic()` | user-service |

## 3. Testing

| Kind | Tools |
|---|---|
| Unit | JUnit 5, Mockito, **`StepVerifier`** (reactor-test) |
| Web layer | `@WebFluxTest` + `WebTestClient` |
| Repository / integration | `@SpringBootTest` + **Testcontainers MySQL** |
| Inter‑service clients | **WireMock** (stub other services) |
| Security | `spring-security-test` (`mockJwt()`) |
| Architecture rules | ArchUnit, e.g. "controllers must not access repositories directly" |

## 4. Infrastructure (local)

| Component | Version | How |
|---|---|---|
| MySQL | **8.4 LTS** | Docker Compose, one container, one database per service |
| Adminer / MySQL Workbench | latest | Optional DB UI |
| Zipkin or Jaeger | latest | Optional, for traces |
| GitHub | — | A **public** repo (e.g. `shopmcp-images`) + fine‑grained Personal Access Token with *Contents: Read & write* on that repo only |

## 5. Things to verify when you start (they move fast)

- [ ] The Spring Cloud release train that matches your Boot 4.1.x patch version.
- [ ] The Spring AI version for Boot 4. Check the exact MCP starter names, the annotation style (`@Tool` vs `@McpTool`) and how to read request headers inside a tool (transport context).
- [ ] The Resilience4j artifact name for Boot 4.
- [ ] `io.asyncer:r2dbc-mysql` latest 1.x and its MySQL 8.4 compatibility.
