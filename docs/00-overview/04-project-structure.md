# 04 — Project Structure

## 1. Repository layout

Each service is its **own Spring Boot project** with its own `pom.xml`, so it can be built, run and deployed independently. A root aggregator POM lets you build everything with one command. The `shopmcp-common` library holds code that would otherwise be copy‑pasted (error model, security, correlation ID, internal WebClient setup).

```
MCP_PROJECT/
├── README.md
├── pom.xml                          # aggregator (packaging=pom, <modules>)
├── docker-compose.yml               # MySQL (+ optional Zipkin)
├── docker/mysql/init/01-create-databases.sql
├── docs/                            # ← this documentation
├── shopmcp-common/                  # shared library (jar, NOT a Spring Boot app)
├── discovery-server/
├── api-gateway/
├── user-service/
├── vendor-service/
├── product-service/
├── inventory-service/
├── cart-service/
├── order-service/
├── payment-service/
├── notification-service/
├── mcp-server/
└── mcp-chat-client/
```

Base package: **`com.shopmcp.<service>`**, e.g. `com.shopmcp.user`, `com.shopmcp.order`.

## 2. Layered package structure (every business service)

```
<service>/
├── pom.xml
└── src/
    ├── main/
    │   ├── java/com/shopmcp/<service>/
    │   │   ├── <Service>Application.java
    │   │   ├── controller/          # @RestController — HTTP only: validate, call service, map status
    │   │   │   ├── XxxController.java          # public API  /api/v1/...
    │   │   │   ├── AdminXxxController.java     # admin API   /api/v1/admin/...
    │   │   │   └── InternalXxxController.java  # internal    /internal/v1/...
    │   │   ├── service/             # business logic, transactions, authorization (ownership)
    │   │   │   └── XxxService.java             # concrete class; add an interface only if there are 2+ impls
    │   │   ├── repository/          # Spring Data R2DBC repositories + custom queries (DatabaseClient)
    │   │   │   └── XxxRepository.java
    │   │   ├── entity/              # @Table classes mapped to DB rows
    │   │   │   ├── Xxx.java
    │   │   │   └── XxxStatus.java              # enums
    │   │   ├── dto/
    │   │   │   ├── request/                    # records with Bean Validation annotations
    │   │   │   └── response/                   # records returned to callers
    │   │   ├── mapper/              # Entity ↔ DTO mapping (static methods or @Component)
    │   │   ├── client/              # WebClient clients to other services / external APIs
    │   │   │   ├── ProductClient.java
    │   │   │   └── dto/                        # DTOs of the remote API (do NOT reuse remote service classes)
    │   │   ├── exception/           # Service‑specific exceptions (extend common ShopException)
    │   │   ├── security/            # SecurityConfig (rules per path), current‑user helper
    │   │   ├── scheduler/           # @Scheduled jobs (only where needed, e.g. order expiry)
    │   │   └── config/              # WebClient, Resilience4j, OpenAPI, properties records
    │   └── resources/
    │       ├── application.yml
    │       ├── application-local.yml
    │       └── db/migration/        # Flyway: V1__init.sql, V2__..., R__seed.sql
    └── test/java/com/shopmcp/<service>/
        ├── controller/              # @WebFluxTest
        ├── service/                 # unit tests with StepVerifier
        ├── repository/              # Testcontainers
        └── client/                  # WireMock
```

### Layer rules

| Layer | May call | Must NOT |
|---|---|---|
| controller | service, mapper | repository, client, contain business rules |
| service | repository, client, mapper, other services in the same app | know about `ServerHttpRequest`, return entities to controllers |
| repository | DB only | call clients or services |
| client | external HTTP | contain business rules; it only translates HTTP ↔ client DTOs and maps errors |
| entity | — | be returned from controllers (always map to a response DTO) |

**Why the repository rule matters for "switch DB later":** if every SQL statement lives in `repository/`, moving a service from MySQL to PostgreSQL or MongoDB only touches `repository/`, `entity/` annotations, `application.yml` and migrations. Controllers and services stay unchanged.

### Reactive rules (WebFlux)
- Controllers return `Mono<T>` / `Flux<T>` (or `Mono<ResponseEntity<T>>` when status or headers vary).
- Never call `.block()`, `Thread.sleep()` or blocking JDBC on a request thread. Offload unavoidable blocking work (BCrypt) to `Schedulers.boundedElastic()`.
- Multi‑statement writes use `@Transactional` (reactive `R2dbcTransactionManager`) or `TransactionalOperator`.
- Never `return null`. Use `Mono.empty()` or `Mono.error(...)`.
- Map an empty result to a not‑found error at the service layer: `.switchIfEmpty(Mono.error(new ProductNotFoundException(id)))`.

## 3. `shopmcp-common` library

```
shopmcp-common/src/main/java/com/shopmcp/common/
├── error/
│   ├── ShopException.java             # base: code + HttpStatus + message
│   ├── ErrorCode.java                 # common codes (VALIDATION_FAILED, FORBIDDEN, ...)
│   └── GlobalExceptionHandler.java    # → RFC 9457 ProblemDetail (auto‑configured)
├── security/
│   ├── CurrentUser.java               # record(userId, email, roles, permissions) built from the JWT
│   ├── CurrentUserResolver.java       # Mono<CurrentUser> from ReactiveSecurityContextHolder
│   ├── JwtRoleConverter.java          # "roles" → ROLE_*, "permissions" → permission authorities
│   ├── Permission.java                # permission catalog enum (users:read, orders:manage, …)
│   ├── ToolAccessRules.java           # MCP tool name → required role/permission (shared by mcp-server + chat client)
│   └── InternalTokenFilter.java       # validates X-Internal-Token on /internal/**
├── web/
│   ├── CorrelationIdFilter.java       # read/generate X-Correlation-Id, put in Reactor Context + MDC
│   └── PageResponse.java              # generic paginated response record
├── client/
│   └── InternalWebClientConfig.java   # @LoadBalanced builder + internal headers + timeouts
└── autoconfigure/                     # Spring Boot auto‑configuration so services just add the dependency
```

## 4. Naming conventions

| Thing | Convention | Example |
|---|---|---|
| Entity | singular noun | `Product`, `OrderItem` |
| Table | snake_case plural | `products`, `order_items` |
| Column | snake_case | `created_at`, `vendor_id` |
| Request DTO | `<Action><Thing>Request` | `CreateProductRequest`, `UpdateCartItemRequest` |
| Response DTO | `<Thing>Response` / `<Thing>SummaryResponse` | `ProductResponse`, `UserSummaryResponse` |
| Client DTO | `<Thing>Dto` inside `client/dto` | `ProductSnapshotDto` |
| Exception | `<Thing><Problem>Exception` | `ProductNotFoundException` |
| Controller | `<Thing>Controller`, `Admin<Thing>Controller`, `Internal<Thing>Controller` | `AdminUserController` |
| Reactive method | verb describing the result (no `Mono` in the name) | `findById`, `placeOrder` |
| Config properties | records with `@ConfigurationProperties("shopmcp.<area>")` | `GithubStorageProperties` |
