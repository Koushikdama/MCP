# ShopMCP — Reactive Multi‑Vendor E‑Commerce Backend on Firebase

ShopMCP is a multi‑vendor e‑commerce backend built as **reactive Spring Boot (WebFlux) microservices** with a layered (Controller → Service → Repository) structure:

- **Users** browse products, manage the cart, place, pay for and track orders.
- **Vendors** apply, get approved, manage their own products and stock, and ship the order items they own.
- **Admins** manage users, vendors, categories and all orders, and **create custom roles** (e.g. `SUPPORT_AGENT`) from a permission catalog.

This release is the plain e‑commerce platform. The MCP / AI chat layer described in `docs/12-*` and `docs/13-*` is **not built yet**.

## What differs from the original design docs

| Topic | Design docs | Built |
|---|---|---|
| Database | MySQL + R2DBC + Flyway, one DB per service | **Cloud Firestore, one Firebase project per service** |
| Service discovery | Eureka + `lb://` | **No Eureka**, static URLs in each `application.yml` (`shopmcp.services.*`, `shopmcp.gateway.services.*`) |
| Login | user-service signs its own RS256 JWTs and serves `/api/auth/*` | **Firebase Authentication** ID tokens; roles and permissions as custom claims. `/api/auth/*` and an **OAuth2 authorization code + PKCE** login are served by the **api-gateway** |
| AI layer | mcp-server, mcp-chat-client | Not built |
| Shared code | `shopmcp-common` library | **None.** Each service is a standalone project with its own copy of the support classes |
| Paths | `/api/v1/...`, `/internal/v1/...` | `/api/...`, `/internal/...` (no version segment) |
| Authorization | Separate admin paths, method security in each service, every service validates the JWT | **One endpoint per resource; the api-gateway alone validates tokens and its rule table decides who may call it.** Services validate nothing; they read the caller from the gateway's `X-User-*` headers and only scope data |
| Service‑to‑service auth | `X-Internal-Token` shared secret | **No token.** Services bind `127.0.0.1`; `/internal/**` is protected by the network |
| Configuration | `${VAR:default}` placeholders, `.env` | **Literal values in each `application.yml`**; override with Spring relaxed binding (e.g. `SERVER_PORT`, `SHOPMCP_FIREBASE_EMULATORHOST`) |

The full translation rules (money in minor units, `uniq_*` guard documents, transactions, search tokens, accepted behaviour changes) are in [docs/16-firebase-adaptation/README.md](docs/16-firebase-adaptation/README.md).

## Services

| Module | Port | Firebase project | Responsibility |
|---|---|---|---|
| api-gateway | 8080 | — | Single entry point, token validation, **access rules (who may call each endpoint)**, routing, rate limiting, circuit breakers, blocks `/internal/**`. **Public auth:** email/password signup, signin, refresh, signout and the OAuth2 + PKCE login server |
| user-service | 8081 | `user-service-b2df9` (also hosts Firebase Auth) | Accounts in Firebase Auth (Admin SDK) and their claims, session checks for the gateway, profiles, addresses, roles and custom roles, admin user management |
| vendor-service | 8082 | `vendor-service-40d85` | Vendor applications, approval, suspension, store profiles |
| product-service | 8083 | `product-service-534c9` | Catalog, categories, search, product images (GitHub) |
| inventory-service | 8084 | `inventory-service-e95ae` | Stock, reservations, movements, low‑stock alerts |
| cart-service | 8085 | `cart-service-fef02` | Per‑user cart with live product and stock enrichment |
| order-service | 8086 | `order-service-d4b01` | Checkout, payment orchestration, order lifecycle, vendor fulfilment |
| payment-service | 8087 | `payment-service-27862` | Mock payment provider, idempotent payments, refunds |
| notification-service | 8088 | `notification-service-dbbde` | In‑app notifications and mock email log |

## Security in one paragraph

Every request enters through the gateway on port 8080. The gateway validates the Firebase ID token, computes the caller's permissions (system roles `USER`, `VENDOR`, `ADMIN` map to permissions in `api-gateway/src/main/resources/application.yml`; custom roles such as `SUPPORT_AGENT` add delegable permissions through the `permissions` claim) and applies an ordered **rule table** from the same file: the first rule matching method and path decides, and a request that matches no rule is denied. There are no admin URLs: staff and customers call the same endpoints (`GET /api/orders`, `GET /api/users`, `POST /api/vendors/{id}/approve`, `PATCH /api/products/{id}/status`, `POST /api/orders/{id}/deliver`). A shop owner uses the same resources too: `POST /api/products`, `GET /api/inventory`, `GET /api/fulfilments` and `POST /api/fulfilments/{id}/ship` need `store:manage` and are scoped to the caller's own store. The gateway is the only component that validates tokens. It strips any client‑sent `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions` and sets them itself on authenticated requests; services build the current user from these headers, validate nothing and use the permissions only to scope data (with `orders:read` every order, otherwise your own). There is no internal token. **Keep the service ports 8081–8088 private**: anyone who reaches one can act as any user. Services bind `127.0.0.1` by default; with Docker Compose / Kubernetes run them with `SERVER_ADDRESS=0.0.0.0` on the private network and expose only the gateway. Details: [docs/01-cross-cutting/02-authentication-authorization.md](docs/01-cross-cutting/02-authentication-authorization.md) §5 (§5.4 *Gateway trust model*) and [docs/01-cross-cutting/07-roles-and-permissions.md](docs/01-cross-cutting/07-roles-and-permissions.md).

## Sign‑in

Auth lives in the **api-gateway** (port 8080). It checks passwords and refresh tokens and sends verification emails through Firebase's REST APIs (Web API key), runs "Continue with Google" itself, and calls user-service's internal `/internal/auth/**` endpoints for account creation, the active/verified/claims check, Google account resolution and revocation; the Firebase Admin SDK stays in user-service. Sign‑in has **no JSON endpoint**: it is the OAuth2 PKCE flow below.

| Endpoint | What |
|---|---|
| `POST /api/auth/signup` | Create an email/password account → `201 {userId, email, emailVerified: false, verificationEmailSent}`; Firebase emails a verification link. Password sign‑in is refused (`EMAIL_NOT_VERIFIED`) until it is opened |
| `POST /api/auth/signup/verification-email` | `{email, password}` → `202`, sends the verification link again |
| `GET /oauth2/email-action` · `POST /oauth2/email-action/resend` | Where the verification email's link goes (Firebase template action URL = `{issuer}/oauth2/email-action`). Verifies the email; a link older than `shopmcp.gateway.email-verification.link-ttl` (24 h) shows a form (email + password) that sends a new one |
| `GET /api/auth/me` · `POST /api/auth/logout` | Bearer token: `{userId, email, name, emailVerified, roles, permissions}`; `204`, revokes the user's refresh tokens and the access token (the next request with it → `401 TOKEN_REVOKED`) |
| `GET /oauth2/authorize` | OAuth2 authorization code + PKCE (`S256` only): validates `client_id` and the exact `redirect_uri`, shows the gateway's sign‑in page (or, for the Swagger client, redirects straight to Google) |
| `POST /oauth2/authorize` · `/oauth2/cancel` | Form posts from the sign‑in page → `302` to `redirect_uri?code=…&state=…` (or `error=access_denied`). A request older than 10 minutes shows "Sign‑in expired" with **Start again** (same parameters, kept for `shopmcp.gateway.oauth2.authorization-restart-ttl`, 24 h) |
| `GET /oauth2/google` · `/oauth2/google/callback` | Continue with Google (when `shopmcp.gateway.google.client-id` and `client-secret` are set); the first Google sign‑in creates the account → `302` to `redirect_uri?code=…&state=…` |
| `POST /oauth2/token` | `grant_type=authorization_code` (with `code_verifier`) or `refresh_token` → `{access_token, token_type, expires_in, refresh_token}` |
| `GET /.well-known/oauth-authorization-server` | RFC 8414 metadata |

Registered public clients: `shopmcp-web` (`http://localhost:5173/oauth2/callback`, `http://localhost:3000/oauth2/callback`), `shopmcp-mobile` (`com.shopmcp.app:/oauth2/callback`) and `shopmcp-swagger` (`http://localhost:8080/swagger-ui/oauth2-redirect.html`, Google only). Codes are one‑time and last 60 s; they are held in the gateway's memory, so several gateway instances need a shared store. Details and a curl walk‑through: [docs/03-api-gateway/03-api-endpoints.md](docs/03-api-gateway/03-api-endpoints.md).

Swagger UI for the whole system: http://localhost:8080/swagger-ui.html (`api-gateway` first, then the 8 services). **Authorize** opens Google's account chooser (the first Google sign‑in creates your account); for an email/password account paste a Firebase ID token into `bearerAuth`.

## Build and test

Requires JDK 21. Repository tests need a local Firestore emulator.

Every service is its own Maven project (parent `spring-boot-starter-parent`, its own versions and `mvnw`). The root `pom.xml` only lists the modules.

```bash
export JAVA_HOME=/path/to/jdk-21
java -jar ~/.cache/firebase/emulators/cloud-firestore-emulator-*.jar --host=127.0.0.1 --port=9180 &
FIRESTORE_EMULATOR_HOST=127.0.0.1:9180 ./mvnw install

cd cart-service && FIRESTORE_EMULATOR_HOST=127.0.0.1:9180 ./mvnw test
```

1351 tests across the nine projects: service unit tests, `@WebFluxTest` controller tests, repository tests against the emulator, WireMock client tests and ArchUnit layer rules.

## Run it

See [docs/14-deployment/01-local-setup.md](docs/14-deployment/01-local-setup.md): Firebase setup, configuration (each module's `application.yml` and relaxed‑binding overrides), index deployment, startup and an end‑to‑end smoke test.

> ⚠️ The `application.yml` files hold literal values, including secrets (Firebase Web API key, Google client secret, GitHub token, email‑link signing key), and git does not ignore them. Do not commit them with real secrets; move the secrets out before committing. Tests use `src/test/resources/config/application.yml`, which replaces them with test values.

## Documentation

| I want to… | Read |
|---|---|
| Understand the product and scope | [docs/00-overview/01-project-overview.md](docs/00-overview/01-project-overview.md) |
| Learn the rules every service follows | [docs/01-cross-cutting/](docs/01-cross-cutting/) |
| See how the SQL design maps to Firestore | [docs/16-firebase-adaptation/README.md](docs/16-firebase-adaptation/README.md) |
| See a service's endpoints and flows | `docs/<NN>-<service>/` |
| Run everything locally | [docs/14-deployment/01-local-setup.md](docs/14-deployment/01-local-setup.md) |

Full index: [docs/README.md](docs/README.md). Diagrams are written in Mermaid.
