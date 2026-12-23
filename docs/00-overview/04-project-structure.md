# 04 — Project Structure

## 1. Repository layout

Each service is its **own Spring Boot project**: its own `pom.xml` with `spring-boot-starter-parent` as parent, its own dependency versions, its own Maven wrapper and its own Firebase project. It builds, runs and deploys on its own (`cd cart-service && ./mvnw package`). There is **no shared library**: code every service needs (error model, security, correlation id, internal WebClient, Firestore helpers) is copied into each service's own packages, and each copy may evolve with its service. The root `pom.xml` is only an aggregator (no parent, no shared versions), so `./mvnw install` at the root builds everything in one command.

```
MCP/
├── README.md
├── pom.xml                          # aggregator only (packaging=pom, <modules>)
├── mvnw, .mvn/                      # wrapper for the aggregator build
├── docs/                            # ← this documentation
├── api-gateway/
├── user-service/
├── vendor-service/
├── product-service/
├── inventory-service/
├── cart-service/
├── order-service/
├── payment-service/
└── notification-service/
    ├── pom.xml                      # standalone: parent spring-boot-starter-parent
    ├── mvnw, .mvn/                  # its own wrapper
    ├── firebase.json                # points the Firebase CLI at its index file
    ├── secrets/                     # its own service-account key (git-ignored)
    └── src/
```

mcp-server and mcp-chat-client are planned and not part of this build.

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
    │   │   │   ├── XxxController.java          # public API  /api/... (customers, shop owners and staff, one endpoint per resource)
    │   │   │   └── InternalXxxController.java  # internal    /internal/...
    │   │   ├── service/             # business logic, transactions, authorization (ownership)
    │   │   │   └── XxxService.java             # concrete class; add an interface only if there are 2+ impls
    │   │   ├── repository/          # Firestore access only (Admin SDK, wrapped reactively)
    │   │   │   ├── XxxRepository.java
    │   │   │   └── support/                    # FirestoreConfig, FirestoreFactory, FirestoreReactive, FirestoreValues
    │   │   ├── entity/              # plain classes mapped to Firestore documents by the repository
    │   │   │   ├── Xxx.java
    │   │   │   └── XxxStatus.java              # enums
    │   │   ├── dto/
    │   │   │   ├── request/                    # records with Bean Validation annotations
    │   │   │   └── response/                   # records returned to callers
    │   │   ├── mapper/              # Entity ↔ DTO mapping (static methods or @Component)
    │   │   ├── client/              # WebClient clients to other services / external APIs
    │   │   │   ├── ProductClient.java
    │   │   │   └── dto/                        # DTOs of the remote API (do NOT reuse remote service classes)
    │   │   ├── exception/           # ShopException, ErrorCode, GlobalExceptionHandler + service‑specific exceptions
    │   │   ├── security/            # SecurityConfig (permit-all), GatewayUserFilter (X-User-* headers → CurrentUser)
    │   │   ├── validation/              # custom constraint annotations, validators, shared patterns and limits
    │   │   ├── web/                     # correlation id filter, PageQuery, SortQuery
    │   │   ├── util/                    # Ids, Money, SearchTokens
    │   │   ├── scheduler/           # @Scheduled jobs (only where needed, e.g. order expiry)
    │   │   └── config/              # WebSupportConfig, OpenAPI, properties records
    │   └── resources/
    │       ├── application.yml      # literal values, no ${VAR:default} placeholders; may hold secrets (not git-ignored)
    │       └── firestore.indexes.json # composite indexes, deployed with the Firebase CLI
    └── test/
        ├── resources/config/application.yml   # where needed: overrides secrets with test values
        └── java/com/shopmcp/<service>/
            ├── controller/          # @WebFluxTest
            ├── service/             # unit tests with StepVerifier
            ├── repository/          # against the Firestore emulator
            └── client/              # WireMock
```

Each `application.yml` holds the real configuration as literal values (project ids, URLs, and for some modules secrets such as the Firebase Web API key, the Google client secret, the GitHub token or the email‑link signing key). Git does **not** ignore these files: do not commit them with real secrets; move the secrets out (environment variables, a secret store) before committing. Tests never use them: `src/test/resources/config/application.yml` overrides the secrets with test values. Overrides use Spring's relaxed binding of the property path ([14-deployment](../14-deployment/01-local-setup.md)).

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

## 3. Support code inside each service

Each service holds its own copy of the classes below, only the ones it uses, in the package that matches the layer rules:

| Package | Classes |
|---|---|
| `exception/` | `ShopException`, `ErrorCode`, `ValidationException`, `FieldViolation`, `RetryableShopException`, `DownstreamUnavailableException`, `DownstreamTimeoutException`, `ProblemDetailFactory`, `ProblemDetailWriter`, `ProblemProperties`, `GlobalExceptionHandler` (RFC 9457 ProblemDetail) |
| `security/` | `SecurityConfig` (permit‑all; no method security), `SecuritySupportConfig`, `ShopSecurity` (`stateless`: no token decoder), `GatewayUserFilter` (`X-User-*` headers → `CurrentUser`), `GatewayAuthentication` (`ROLE_<role>` authorities), `UserHeaders`, `CurrentUser`, `CurrentUserResolver` (`currentUser()` → `401` when a user is required but missing), `Permission`, `SystemRole`, the two ProblemDetail handlers |
| `client/` | `InternalClientConfig`, `InternalWebClientFactory`, `DownstreamGuard`, `RetryPolicy` |
| `web/` | `CorrelationId`, `CorrelationIdFilter`, `CorrelationContextPropagation`, `PageQuery`, `SortQuery` |
| `dto/response/` | `PageResponse<T>` |
| `repository/support/` | `FirestoreConfig`, `FirestoreFactory`, `FirebaseCredentials`, `FirestoreReactive`, `FirestoreValues` |
| `config/` | `WebSupportConfig`, `FirebaseProperties` |
| `util/` | `Ids`, `Money`, `SearchTokens` |

**api-gateway** has no business layers. Its packages: `config/` (`SecurityConfig`, `RouteConfig`, `GatewayProperties`, `ApiDocsRoutes`, `CircuitBreakerConfiguration`, `WebSupportConfig`), **`access/`** (`AccessProperties`, `AccessPolicy`, `AccessRuleAuthorizationManager`, `CompiledRule`, `AccessLevel`, `PermissionScope`: the rule table bound from `shopmcp.gateway.access`), `filter/` (`InternalPathBlockingFilter`, `StripInternalHeadersFilter`, `ForwardedUserFilter`, `AccessLogGlobalFilter`), `ratelimit/`, `security/` (`FirebaseJwtDecoders`, `JwtRoleConverter`, `ShopClaims`, `ShopSecurity`, `InternalHeaders`, ProblemDetail handlers), `web/`, `exception/`, `controller/` (`FallbackController`).

The copies are plain `@Configuration` classes found by component scanning (no auto‑configuration). A `@WebFluxTest` imports the ones it needs, e.g. `@Import({WebSupportConfig.class, SecuritySupportConfig.class, InternalClientConfig.class, SecurityConfig.class})`.

A change that must apply everywhere, such as a new error code, is made in every service that has the class. A new permission or access rule is made in the gateway's `application.yml` (see [07 §8](../01-cross-cutting/07-roles-and-permissions.md#8-adding-a-permission-role-or-rule)), plus the `Permission` enum of the services that scope data by it. Every service has the same tests for its copies (`GlobalExceptionHandlerTest`, `GatewayUserFilterTest`, `DownstreamGuardTest`, …).

DTOs are records: everything in `dto/` is a `record` (or an `enum` used by one). Validators, constraint annotations and constant holders live in `validation/`.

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
| Controller | `<Thing>Controller`, `Vendor<Thing>Controller`, `Internal<Thing>Controller`; staff actions on the same base path may be split into `<Thing>ManagementController` / `<Thing>ModerationController` | `UserManagementController` (`/api/users`) |
| Reactive method | verb describing the result (no `Mono` in the name) | `findById`, `placeOrder` |
| Config properties | records with `@ConfigurationProperties("shopmcp.<area>")` | `GithubStorageProperties` |
