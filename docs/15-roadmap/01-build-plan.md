# 01 — Build Plan

Build **vertically**. After each phase something works end to end, so you're never debugging nine half‑built services at once.

```mermaid
gantt
    title ShopMCP build phases (indicative)
    dateFormat  YYYY-MM-DD
    axisFormat  %d %b
    section Foundation
    P0 Repo, discovery, gateway     :p0, 2026-10-19, 5d
    section Identity
    P1 user-service (auth, JWT, roles)          :p1, after p0, 6d
    section Marketplace
    P2 vendor-service + notification-service    :p2, after p1, 5d
    P3 product-service + GitHub images          :p3, after p2, 6d
    P4 inventory-service                        :p4, after p3, 5d
    section Buying
    P5 cart-service                             :p5, after p4, 3d
    P6 payment-service (mock)                   :p6, after p5, 2d
    P7 order-service (orchestration)            :p7, after p6, 7d
    section AI
    P8 mcp-server (tools)                       :p8, after p7, 5d
    P9 mcp-chat-client                          :p9, after p8, 5d
    section Hardening
    P10 Tests, observability, docs sync         :p10, after p9, 5d
```

## Phases

### P0 — Foundation
- Root aggregator `pom.xml`, `docker-compose.yml`, DB init script.
- No shared library. Each service carries its own copy of `ShopException`, `ErrorCode`, `GlobalExceptionHandler` (RFC 9457), `CorrelationIdFilter`, `GatewayUserFilter` (identity from the gateway's `X-User-*` headers; services validate no token), `CurrentUserResolver`, `PageResponse` and `InternalWebClientFactory`, in its own layered packages.
- `discovery-server`, `api-gateway` (routes can point at services that don't exist yet) with the access rule table in `shopmcp.gateway.access` (permission catalog, system roles, ordered rules) and `ForwardedUserFilter` (`X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles`, `X-User-Permissions`); no internal token.

**Done when:** Eureka is up, the gateway starts, `/internal/**` returns 404, a request matching no rule is denied, and errors are ProblemDetail.

### P1 — user-service
Signup, signin, refresh rotation, signout, JWKS, profile, addresses, admin user management, admin bootstrap, **roles & custom roles (RBAC) with permissions in the JWT**.
**Done when:** you can sign in via the gateway and call `/users/me`. A USER gets 403 on `GET /api/users` and an ADMIN gets the list. An admin creates `SUPPORT_AGENT` {`users:read`}, assigns it, and after refresh that user can list users but gets 403 from the gateway on `PATCH /api/users/{id}/status`.

### P2 — vendor-service + notification-service
Apply, approve (grants VENDOR via user-service), reject, suspend. In‑app notifications plus mock email.
**Done when:** after approval and re‑signin the token contains `VENDOR`, and the user sees a `VENDOR_APPROVED` notification.

### P3 — product-service
Categories, vendor product CRUD with ownership, public search, GitHub image upload/delete. (Inventory creation is stubbed or skipped until P4.)
**Done when:** a vendor uploads an image and the public product detail shows its GitHub URL. A second vendor gets 404 editing it.

### P4 — inventory-service
Inventory records (created by product-service), availability, reservations with expiry, restock/adjust, movements, low‑stock notification.
**Done when:** two concurrent reservations for the last unit result in exactly one success (write this integration test!).

### P5 — cart-service
Live‑enriched cart, add/update/remove, stock checks.

### P6 — payment-service
Mock provider with test tokens, idempotency, refunds.

### P7 — order-service
Checkout → reserve → pay → commit, cancellations with compensation, vendor shipping, admin delivery, expiry job, idempotency records.
**Done when:** the full smoke test in [local setup §7](../14-deployment/01-local-setup.md#7-smoke-test-end-to-end) passes, and killing payment-service mid‑payment and retrying with the same key never double‑charges.

### P8 — mcp-server
Tools over the gateway with the user's JWT, ToolGuard (roles + confirm), error mapping. Test with **MCP Inspector** before writing the chat client.

### P9 — mcp-chat-client
Chat API + SSE, role‑based tool filtering, conversation memory in `chat_db`, system prompt, rate limit.
**Done when:** USER "show all users" → refused, ADMIN → list. "Add the cheapest earbuds to my cart and place the order" works with a confirmation step.

### P10 — Hardening
Testcontainers integration tests per service, WireMock client tests, ArchUnit layer rules, dashboards, docs synced with code.

## Definition of Done (every service)
- [ ] Every endpoint in its `03-api-endpoints.md` is implemented with the documented status codes and error codes.
- [ ] Flyway migration matches `01-entities-and-er-diagram.md`.
- [ ] Ownership enforced in queries. A test proves user A can't read user B's resource.
- [ ] **Every new endpoint has a rule** in the gateway's `shopmcp.gateway.access.rules`, placed before any broader rule that would match it first. Without one the endpoint is denied; with a wrong one it is open to the wrong callers.
- [ ] **No method security in services** (ArchUnit rule: no class or method carries a method‑security annotation). The service uses the forwarded permissions only to scope data, and a test proves a caller without the staff permission sees only their own data.
- [ ] Service ports are not reachable from outside the gateway's network (the rule table runs only in the gateway).
- [ ] Unit tests (StepVerifier) for service logic, `@WebFluxTest` for controllers, Testcontainers for repositories.
- [ ] Swagger UI lists every endpoint with examples.
- [ ] No `.block()` in main code (ArchUnit or grep check in CI).
- [ ] Logs include correlationId. No secrets in logs.

## Future work (after v1)
| Item | Why |
|---|---|
| OAuth2/OIDC (Keycloak/Auth0) | Social login, SSO. Swap the issuer + JWKS URI |
| Kafka + transactional outbox | Replace fire‑and‑forget notifications and synchronous coupling, and enable an event‑fed product search with stock filter |
| PostgreSQL / MongoDB migration | Per‑service, repository layer only |
| S3 / Cloudinary for images | New `ImageStorageClient` implementation |
| Real payment gateway (Razorpay) | New `PaymentProvider` implementation + webhooks |
| Redis | Distributed rate limiting, caching vendor lookups |
| React frontend | Customer, vendor and admin UIs + chat widget |
| Kubernetes + CI/CD | Deploy, autoscale, health probes already in place |
| GST invoices | Business feature. Vendor payouts, reviews, returns, coupons, customer queries and wishlist are built |
