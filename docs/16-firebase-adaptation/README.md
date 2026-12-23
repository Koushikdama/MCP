# 16 — Firebase Adaptation (binding for this build)

This build implements the **plain e‑commerce backend** from `docs/` with seven deliberate changes. Where this file and an older doc disagree, **this file wins**. Everything it does not mention is still governed by the original docs: endpoint paths, request and response fields, status codes, error codes, business rules and the internal API contract in [03-inter-service-communication.md](../01-cross-cutting/03-inter-service-communication.md) §5.

| Topic | Original docs | This build |
|---|---|---|
| AI layer | mcp-server, mcp-chat-client, `ToolAccessRules`, `/api/chat` | **Not built.** Ignore `docs/12-*`, `docs/13-*`, the chat route and any MCP section |
| Database | MySQL 8.4 + R2DBC + Flyway | **Cloud Firestore**, one Firebase project per service |
| Discovery | Eureka, `lb://service` | **No Eureka.** Base URLs come from configuration |
| Authentication | user-service signs RS256 JWTs, JWKS endpoint, `/api/auth/*` in user-service | **Firebase Authentication** ID tokens with custom claims. `/api/auth/*` and an OAuth2 authorization‑code + PKCE server (`/oauth2/*`) are served by the **api-gateway**, which calls Firebase's REST APIs; the Admin SDK stays in user-service |
| Shared code | `shopmcp-common` library with auto‑configuration | **No shared library.** Each service keeps its own copy of the support classes |
| API versioning | `/api/v1/...`, `/internal/v1/...` | **No version segment**: `/api/...`, `/internal/...` |
| Authorization | A separate admin path prefix, method security in each service, a coarse staff check at the gateway | **One endpoint per resource, no admin prefix.** The api-gateway alone validates tokens and its rule table (`shopmcp.gateway.access`) alone decides who may call each endpoint; services validate nothing, get the caller in the `X-User-*` headers (permissions in `X-User-Permissions`) and only scope data. See [02 §5](../01-cross-cutting/02-authentication-authorization.md#5-authorization-model) |

## 1. Repository and build

```
pom.xml                 aggregator only: lists the modules, no parent, no shared versions
api-gateway/            standalone project
<name>-service/         standalone project: own pom (parent spring-boot-starter-parent 4.2.1), own mvnw
```

- **JDK 21 is mandatory.** The machine default is JDK 26. Always run Maven with
  `JAVA_HOME=/Users/damakoushik/Library/Java/JavaVirtualMachines/jdk-21.0.12.1+1/Contents/Home`.
- Build one service from its own folder (`cd <module> && ./mvnw test`) or from the root (`./mvnw -pl <module> test`). `./mvnw install` at the root builds all of them.
- Base package `com.shopmcp.<name>`; layered packages exactly as in [04-project-structure.md](../00-overview/04-project-structure.md), except `resources/db/migration` (no Flyway).
- Each pom declares its own versions as properties (Spring Cloud 2026.0.1 BOM, firebase-admin 9.12.0, springdoc 3.2.1, wiremock 3.13.3, archunit 1.5.1, caffeine 3.2.0). Nothing is inherited from the root.

## 2. Code standards

- **No comments anywhere**: no `//`, `/* */` or Javadoc in Java, no comments in XML, YAML, JSON or properties, no `TODO`. Names and small methods carry the meaning.
- Standard Java conventions; one top‑level type per file; no wildcard or unused imports; no dead code.
- Constructor injection only, `final` fields, no field injection, no static mutable state.
- DTOs are records with Bean Validation; everything in `dto/` is a `record` (or an `enum` it uses). Validators, constraint annotations and constant holders go in `validation/`. Entities never leave the service layer. Request DTOs never carry `id`, `userId`, `role`, `status`, `vendorId`, `createdAt`.
- Controllers: HTTP only. Services: business rules and ownership, no HTTP types. Only `repository/` touches Firestore. Only `client/` touches WebClient.
- No magic numbers or strings: named constants or `@ConfigurationProperties` records.
- Specific exceptions extending `ShopException`; never swallow errors; never return `null` from a reactive method.
- Reactive only: no `.block()`, no `Thread.sleep()`, no `ApiFuture.get()`.

## 3. Support classes inside each service

There is no shared library. Every service holds its own copy of these classes (only the ones it uses), placed so the ArchUnit layer rules hold. They are plain `@Configuration` classes and components found by component scanning.

| Package | Use |
|---|---|
| `exception` | `ShopException(code, HttpStatus, title, detail[, properties])`, `ErrorCode` (common codes), `ValidationException`, `FieldViolation`, `RetryableShopException` (adds `Retry-After`), `DownstreamUnavailableException`, `DownstreamTimeoutException`. `GlobalExceptionHandler` turns every error into the RFC 9457 body from [01-api-conventions.md](../01-cross-cutting/01-api-conventions.md) §4.2 |
| `security` | `SecuritySupportConfig` (`GatewayUserFilter`, `CurrentUserResolver`, `ShopSecurity`, ProblemDetail handlers), `GatewayUserFilter` (`X-User-Id`, `X-User-Email`, `X-User-Name` URL‑decoded, `X-User-Roles`, `X-User-Permissions` → `CurrentUser` in the security context, authorities `ROLE_<role>`), `GatewayAuthentication`, `UserHeaders`, `CurrentUserResolver.currentUser()` → `Mono<CurrentUser(userId, email, name, roles, permissions)>` (`401` when there is no `X-User-Id`; `permissions` = the forwarded set), `Permission` (`value()` = `"orders:read"`), `SystemRole`. No JWT decoder, no internal token |
| `web` | `PageQuery.of(page, size)` (validates max 100), `SortQuery.parse(sort, allowed, default)`, `CorrelationId`, `CorrelationIdFilter` |
| `dto.response` | `PageResponse.of(content, pageQuery, total)` |
| `client` | `InternalClientConfig`, `InternalWebClientFactory.create(baseUrl[, responseTimeout])` (correlation id, `X-User-Id` when there is a real gateway user, timeouts; no token), `DownstreamGuard.read / readMany / idempotentWrite / write(serviceName, call[, timeout])` (timeout, retries only for reads and keyed writes, circuit breaker, maps to `DOWNSTREAM_UNAVAILABLE` / `DOWNSTREAM_TIMEOUT`), `RetryPolicy` |
| `repository.support` | `FirestoreConfig` (`Firestore` bean from `shopmcp.firebase.*`), `FirestoreReactive.mono(() -> future)`, `existing(...)`, `documents(query)`, `count(query)`, `transaction(firestore, tx -> Mono)`, `FirestoreValues` (Instant ↔ Timestamp, money, enums, lists) |
| `config` | `WebSupportConfig` (`ProblemDetailWriter`, `GlobalExceptionHandler`, `CorrelationIdFilter`), `FirebaseProperties` |
| `util` | `Ids.newId()`, `Money.toMinorUnits(BigDecimal)` / `fromMinorUnits(long)` / `CURRENCY = "INR"`, `SearchTokens.tokenize(...)` / `queryToken(q)` |

A change that must hold everywhere (a new common error code) is made in every service that has the class. A new permission or access rule goes into the gateway's `application.yml` ([07 §8](../01-cross-cutting/07-roles-and-permissions.md#8-adding-a-permission-role-or-rule)), plus the `Permission` enum of each service that scopes data by it.

### 3.1 Security configuration (every service writes its own)

```java
@Configuration(proxyBeanMethods = false)
@EnableWebFluxSecurity
public class SecurityConfig {

    @Bean
    SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http, ShopSecurity shopSecurity) {
        return shopSecurity.stateless(http)
                .authorizeExchange(exchange -> exchange.anyExchange().permitAll())
                .build();
    }
}
```
Services never validate a token and never allow or deny an endpoint: the gateway does ([02 §5.3](../01-cross-cutting/02-authentication-authorization.md#53-gateway-rule-table), [§5.4 Gateway trust model](../01-cross-cutting/02-authentication-authorization.md#54-gateway-trust-model)). `GatewayUserFilter` builds the `CurrentUser` from the `X-User-*` headers, `CurrentUserResolver.currentUser()` gives `401 UNAUTHORIZED` when a user is required and there is no `X-User-Id`, and services use the forwarded permissions only to **scope data** (e.g. `GET /api/orders`: every order with `orders:read`, otherwise the caller's own). `/internal/**` has no filter: it is protected by the network. No method security anywhere.

> **Service ports must stay private.** Anyone who reaches a service port can send any `X-User-*` headers and act as any user. Every service binds `server.address: 127.0.0.1`; with Docker Compose / Kubernetes run them with `SERVER_ADDRESS=0.0.0.0` on a private network and expose only the gateway.

**api-gateway** (`config/SecurityConfig`): health, API docs and `OPTIONS` are permitted, every other exchange goes to `AccessRuleAuthorizationManager` (package `access`), which applies `shopmcp.gateway.access.rules` first‑match‑wins and denies requests that match no rule. `ForwardedUserFilter` sends the caller downstream (`X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles`, `X-User-Permissions`); `StripInternalHeadersFilter` removes any client‑sent copy of those five headers. The rules `auth-signup`, `oauth2-login` (`PUBLIC`) and `auth-session` (`AUTHENTICATED`) guard the gateway's own auth endpoints, and `AuthRateLimitFilter` limits credential posts and the Google callback per IP.

## 4. Authentication with Firebase

- Firebase Authentication lives in the **user-service** Firebase project. The gateway's `shopmcp.security.auth-project-id` = that project id.
- **Public auth is in the api-gateway.** The JSON API is `POST /api/auth/signup` (Firebase then emails a verification link), `POST /api/auth/signup/verification-email`, `GET /api/auth/me` and `POST /api/auth/logout`; there is no JSON sign‑in, refresh or sign‑out. Sign‑in is the OAuth2 authorization code + PKCE flow: `/oauth2/authorize` (sign‑in page, email/password for **verified** accounts only, else `403 EMAIL_NOT_VERIFIED`), `/oauth2/google` + `/oauth2/google/callback` (Continue with Google; the Swagger client goes there directly), `/oauth2/cancel`, `/oauth2/token`, `/.well-known/oauth-authorization-server`, plus `/oauth2/email-action` (the verification link's target, which makes links expire after `shopmcp.gateway.email-verification.link-ttl`) and `/oauth2/email-action/resend`. All are gateway controllers, not routes ([api-gateway endpoints](../03-api-gateway/03-api-endpoints.md)).
- **Who talks to Firebase how:**

| Component | Firebase API | Credential | Used for |
|---|---|---|---|
| api-gateway `IdentityToolkitClient` | Identity Toolkit REST `POST /v1/accounts:signInWithPassword`, `/v1/accounts:sendOobCode` (`VERIFY_EMAIL` + signed `continueUrl`), `/v1/accounts:resetPassword` with only `oobCode` (check a verification code), `/v1/accounts:update` with only `oobCode` (apply it), `/v1/accounts:signInWithCustomToken`; Secure Token REST `POST /v1/token` | Web API key (`shopmcp.gateway.firebase-auth.api-key`), public | Checking passwords, sending and applying verification emails (with the gateway's own link expiry), exchanging Google sign‑in custom tokens, getting and refreshing ID / refresh tokens |
| api-gateway `GoogleOAuthClient`, `GoogleIdTokenVerifier` | Google OAuth token endpoint, Google OAuth JWKS (not Firebase) | `shopmcp.gateway.google.client-id` + `client-secret` | Continue with Google: code exchange and `id_token` check |
| user-service | **Admin SDK** (`createUser`, `deleteUser`, `setCustomUserClaims`, `revokeRefreshTokens`, `updateUser`, `createCustomToken`) | Service‑account key in `secrets/user-service.json` | Accounts, claims, email‑verified check, Google account resolution, revocation, disable; exposed to the gateway as `POST /internal/auth/accounts`, `/internal/auth/sessions`, `/internal/auth/federated-sessions`, `/internal/auth/users/{userId}/revocations` |
| user-service `IdentityToolkitClient` | Identity Toolkit REST `signInWithPassword` | Web API key | Only to verify the current password on `PUT /api/users/me/password` |
| the api-gateway only | Google's public JWKS | none | Validating ID tokens (services validate none) |

- The gateway **never holds the Admin credentials** and never reads Firestore; user-service never sees a sign‑in password, a refresh token or a Google token. Firebase's own Google provider is not used: Google sign‑in ends in a custom token for the app's UUID uid.
- Only the api-gateway validates the Firebase ID token: JWKS `https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com`, issuer `https://securetoken.google.com/<auth-project-id>`, audience `<auth-project-id>`. Services have no decoder and no `shopmcp.security.*` properties; they trust the gateway's `X-User-*` headers.
- `sub` = Firebase uid = the user's id. user-service creates every account with `uid = Ids.newId()`, so ids remain UUIDs everywhere.
- Custom claims set by user-service: `roles` (e.g. `["USER","VENDOR"]`) and `permissions` (sorted union of custom‑role permissions; empty for `ADMIN`). The permissions of the system roles `USER`, `VENDOR` and `ADMIN` come from the gateway's `shopmcp.gateway.access.roles`, and the gateway accepts only `DELEGABLE` ids from the claim. Claims appear at the top level of the ID token. `JwtRoleConverter` (gateway) and `GatewayUserFilter` (services, from `X-User-Roles`) map `roles` to `ROLE_<name>` authorities only.
- ID tokens live **60 minutes** (docs: 15). Role changes still take effect at the next refresh.
- Tests never call Firebase. Gateway tests use a stub `ReactiveJwtDecoder`. Service tests act as a user by sending the headers the gateway would (`X-User-Id`, `X-User-Roles`, `X-User-Permissions`, optionally URL‑encoded `X-User-Email` / `X-User-Name`); a request without `X-User-Id` is anonymous.

## 5. Firestore conventions

- One `Firestore` bean per service, from that service's own project. A service never holds another service's credentials or reads another service's data.
- Repositories map documents **by hand**: `toDocument(entity) → Map<String, Object>` and `fromSnapshot(DocumentSnapshot) → entity`. Do not use Firestore's POJO mapper.
- Field names are camelCase. Timestamps are Firestore `Timestamp` (via `FirestoreValues`). Enums are their `name()`. **Money is stored as `long` minor units in a field named `<name>Minor`** (`priceMinor`, `totalAmountMinor`); APIs keep `BigDecimal` with scale 2.
- Every document stores its own `id` field too, and `createdAt` / `updatedAt`.

| SQL concept in the docs | Firestore implementation |
|---|---|
| UUID primary key | Document id = `Ids.newId()` |
| `UNIQUE` column | Natural document id where possible (`carts/{userId}`, `inventory_items/{productId}`, `stock_reservations/{orderId}`), otherwise a guard document `uniq_<name>/{normalizedValue}` created in the **same transaction** (`transaction.create(...)` fails if it exists → map to the documented 409) |
| `SELECT … FOR UPDATE`, `@Version`, conditional `UPDATE … WHERE` | `FirestoreReactive.transaction(...)`: read, check, write. All reads before any write. The body may be retried by Firestore, so it must have no side effects outside the transaction (no HTTP calls, no notifications inside it) |
| Foreign key + cascade | Subcollection or explicit batch delete |
| `Pageable` + `COUNT(*)` | `query.orderBy(...).offset(pageQuery.offset()).limit(size)` + `FirestoreReactive.count(query)`, zipped into `PageResponse` |
| `LIKE '%q%'` | `searchTokens` array field (`SearchTokens.tokenize(...)`) + `whereArrayContains("searchTokens", SearchTokens.queryToken(q))`. Matches word prefixes, not inner substrings |
| `FULLTEXT` | Not available; same token approach |
| Flyway migration | `src/main/resources/firestore.indexes.json` listing every composite index your queries need, plus startup seeding where the docs seed rows |

`firestore.indexes.json` format:
```json
{
  "indexes": [
    {
      "collectionGroup": "orders",
      "queryScope": "COLLECTION",
      "fields": [
        { "fieldPath": "userId", "order": "ASCENDING" },
        { "fieldPath": "createdAt", "order": "DESCENDING" }
      ]
    }
  ],
  "fieldOverrides": []
}
```
The emulator does not require indexes, so list them from your queries: every query with an equality filter plus an `orderBy` on a different field, or a range filter, needs one.

## 6. Service‑to‑service calls

- Same `/internal/**` endpoints and DTO field names as the master contract. Status codes and idempotency rules unchanged.
- Base URLs from a properties record in your service, e.g. `@ConfigurationProperties("shopmcp.services") record ServiceUrls(String productService, String inventoryService)`, set as literal values in `application.yml` (override with relaxed binding, e.g. `SHOPMCP_SERVICES_PRODUCTSERVICE=http://product-service:8083` in Docker Compose / Kubernetes):

| Property | Value in the yml |
|---|---|
| `shopmcp.services.user-service` | `http://localhost:8081` |
| `shopmcp.services.vendor-service` | `http://localhost:8082` |
| `shopmcp.services.product-service` | `http://localhost:8083` |
| `shopmcp.services.inventory-service` | `http://localhost:8084` |
| `shopmcp.services.cart-service` | `http://localhost:8085` |
| `shopmcp.services.order-service` | `http://localhost:8086` |
| `shopmcp.services.payment-service` | `http://localhost:8087` |
| `shopmcp.services.notification-service` | `http://localhost:8088` |

- Internal calls carry no token; `/internal/**` is reachable only on the private network (services bind `127.0.0.1`). They forward `X-Correlation-Id` and, when there is a real gateway user, `X-User-Id`.

- Clients map documented 4xx responses to your own domain exceptions, wrap the call with `DownstreamGuard`, and use `idempotentWrite` only for writes that are idempotent by key (reservation by `orderId`, payment by `idempotencyKey`, returns, role grant).
- Fire‑and‑forget notifications: subscribe on a separate chain with `onErrorResume` that logs, so a notification failure never fails the request.

## 7. Configuration already in each skeleton

```yaml
server:
  port: <808x>
  address: 127.0.0.1
shopmcp:
  firebase:
    project-id: <firebase-project-id>
    credentials-path: secrets/<module>.json
```
Literal values only: no `${VAR:default}` placeholders, no `.env`. There is no `emulator-host` key (set `SHOPMCP_FIREBASE_EMULATORHOST=127.0.0.1:9180` to use the emulator), no `shopmcp.security.*` and no internal token. `spring.jackson.default-property-inclusion: non_null` is set. Add your own keys under `shopmcp.<area>`. Secrets in a yml (API keys, tokens) must not be committed with real values; a module that has them overrides them in `src/test/resources/config/application.yml` with test values.

## 8. Testing

- Each service has its **own Firestore emulator port** so parallel builds never share data:

| Service | Port |
|---|---|
| user | 9181 |
| vendor | 9182 |
| product | 9183 |
| inventory | 9184 |
| cart | 9185 |
| order | 9186 |
| payment | 9187 |
| notification | 9188 |

  Start it in the background: `java -jar ~/.cache/firebase/emulators/cloud-firestore-emulator-v1.20.4.jar --host=127.0.0.1 --port=<port>`, then run tests with `FIRESTORE_EMULATOR_HOST=127.0.0.1:<port>`. Stop your emulator when you finish.
- Repository and Spring context tests that need Firestore: `@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")`, and set `shopmcp.firebase.emulator-host` from that variable with `@DynamicPropertySource`. Use a unique project id per test class (e.g. `demo-<module>-test`) or clean collections between tests.
- Service tests: JUnit 5 + Mockito + `StepVerifier`. Controller tests: `@WebFluxTest` + `WebTestClient` with the gateway's `X-User-*` headers. Client tests: WireMock on a dynamic port.
- Spring Boot 4 test packages: `org.springframework.boot.webflux.test.autoconfigure.WebFluxTest`, `org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient`.
- `@WebFluxTest` does not pick up `@Configuration` classes: `@Import({WebSupportConfig.class, SecuritySupportConfig.class, InternalClientConfig.class, SecurityConfig.class})`.
- Required: one test proving user A cannot read user B's resource (404), and an ArchUnit test asserting controllers do not depend on `repository` or `client`, no field injection, and no class or method uses method‑security annotations. In the gateway, `AccessPolicyTest` covers rule order, effective permissions and the startup validation.

## 9. Behaviour changes from the docs (accepted)

| Area | Change |
|---|---|
| Tokens | Firebase ID token (60 min) and Firebase refresh token replace the custom JWT (15 min) and rotating refresh token. No `/.well-known/jwks.json`, no RSA keys, no `refresh_tokens` table, no BCrypt |
| Lockout | Firebase's own throttling (`TOO_MANY_ATTEMPTS_TRY_LATER`) maps to `423 ACCOUNT_LOCKED`; no custom failed‑attempt counter |
| Sign out | Revokes **all** of the user's refresh tokens (Firebase has no token families). The ID token is rejected too: the gateway checks every token's `auth_time` against the user's Firebase `tokensValidAfterTimestamp` and the disabled flag (user-service `GET /internal/auth/users/{userId}/session-status`, cached 30 s) → `401 TOKEN_REVOKED`. Fail‑open when user-service cannot answer |
| Search | Word‑prefix matching instead of substring `LIKE` |
| Swagger | Still at `/swagger-ui.html` per service; the gateway's http://localhost:8080/swagger-ui.html lists 9 docs (`api-gateway` auth + OAuth2 first, then every service through `/docs/<service>/v3/api-docs`) |
| Public auth | `/api/auth/*` served by the **api-gateway** (paths and JSON unchanged), plus OAuth2 authorization code + PKCE (`S256`, public clients) under `/oauth2/*`. OAuth2 requests and codes are held in the gateway's memory, so several gateway instances need a shared store or sticky sessions |
| Paths | No `/v1` segment: `/api/products`, `/internal/inventory/reservations` |
