# 07 — Roles & Permissions (RBAC with Custom Roles)

Admins can **create custom roles** (e.g. `SUPPORT_AGENT`, `CATALOG_MANAGER`) from a fixed catalog of **permissions** and **assign them to existing users**. The api-gateway's rule table checks **permissions**, never custom role names, so a new role works immediately with no code change or redeploy.

## 1. Concepts

| Concept | Defined by | Changes at runtime? | Example |
|---|---|---|---|
| **Permission** | Gateway config `shopmcp.gateway.access.permission-catalog` (id, description, **scope**). Services keep a `Permission` enum with the delegable ids they use for data scoping | ❌ (new permission = gateway config change + release) | `orders:read` |
| **Scope** | Each catalog entry: `DELEGABLE`, `SYSTEM` or `OWN` (§3) | ❌ | `orders:read` is `DELEGABLE`, `roles:manage` is `SYSTEM`, `cart:manage:own` is `OWN` |
| **System role** | Gateway config `shopmcp.gateway.access.roles` (role → permissions) + seeded row in user-service | ❌ cannot be edited/deleted | `USER`, `VENDOR`, `ADMIN` |
| **Custom role** | Admin, via API or chat | ✅ create / edit permissions / delete | `SUPPORT_AGENT` = {`users:read`, `orders:read`, `payments:read`} |
| **Role assignment** | Admin | ✅ grant / revoke per user | Asha → `SUPPORT_AGENT` |
| **Access rule** | Gateway config `shopmcp.gateway.access.rules` (method + path → `PUBLIC`, `AUTHENTICATED` or any‑of permissions) | ❌ (config change + gateway restart) | `orders-deliver`: `POST /api/orders/*/deliver` needs `orders:manage` |

```mermaid
flowchart LR
    U[User] -->|has many| R[Roles]
    R -->|system, from gateway yml| S1["USER: OWN permissions (profile, cart, own orders...)"]
    R -->|system, from gateway yml| S2["VENDOR: store:manage"]
    R -->|system, from gateway yml| S3["ADMIN: every DELEGABLE permission + roles:manage"]
    R -->|custom, permissions claim| C1["SUPPORT_AGENT"]
    C1 --> P1[users:read]
    C1 --> P2[orders:read]
    C1 --> P3[payments:read]
    S1 & S2 & S3 & P1 & P2 & P3 --> E["Gateway rule table: any-of per rule"]
    E --> F["X-User-* headers to services: data scoping only"]
```

## 2. System roles

Their permissions are defined in the gateway's `application.yml`, not in code and not in the token.

| Role | Who gets it | Permissions (gateway yml) | Assignable via the roles API |
|---|---|---|---|
| `USER` | Everyone at signup | The `OWN` permissions: `profile:manage:own`, `vendors:apply:own`, `cart:manage:own`, `orders:place:own`, `orders:read:own`, `orders:cancel:own`, `payments:read:own`, `notifications:manage:own`, `reviews:write:own`, `wishlist:manage:own`, `orders:return:own`, `support:write:own` | ❌ |
| `VENDOR` | Vendor approval flow only | `store:manage` (writes to the caller's own products, stock and fulfilments, and `PUT /api/vendors/me`). The service also requires the vendor's status to be `APPROVED` | ❌ (vendor-service grants it) |
| `ADMIN` | Bootstrap admin, or granted by another holder of `roles:manage` | **Every** `DELEGABLE` permission **plus** `roles:manage` (§4). Its `permissions` claim is empty: the gateway takes ADMIN's permissions from its own config | ✅ (`roles:manage` only) |

Reserved names that custom roles can't use: `USER`, `VENDOR`, `ADMIN`, `SYSTEM`, `ANONYMOUS`.

## 3. Permission catalog (master list)

Format `resource:action`, with `:own` for permissions over the caller's own data. The catalog lives in `shopmcp.gateway.access.permission-catalog`; the gateway refuses to start if a role or rule names a permission that is not in it.

| Scope | Meaning | Who can hold it |
|---|---|---|
| `DELEGABLE` | Staff capability over everyone's data | `ADMIN` (from the yml) and **custom roles** (through the `permissions` claim) |
| `SYSTEM` | Too powerful to delegate | Only the system role that lists it in the yml (`ADMIN`, `VENDOR`) |
| `OWN` | The caller's own data | Only system roles in the yml (`USER`) |

| Permission | Scope | Description | Endpoints it unlocks (gateway rule) | Service |
|---|---|---|---|---|
| `users:read` | DELEGABLE | View users and their details | `GET /api/users`, `GET /api/users/{userId}` (`users-read`) | user |
| `users:manage` | DELEGABLE | Enable or disable user accounts | `PATCH /api/users/{userId}/status` (`users-status`) | user |
| `vendors:read` | DELEGABLE | View vendor applications and profiles in any status | Not a gate: `GET /api/vendors` and `GET /api/vendors/{vendorId}` are public; with this permission they return every status and private fields | vendor |
| `vendors:manage` | DELEGABLE | Approve, reject, suspend and reactivate vendors | `POST /api/vendors/{vendorId}/approve` · `/reject` · `/suspend` · `/reactivate` (`vendors-manage`) | vendor |
| `categories:manage` | DELEGABLE | Create, update and delete categories | `POST /api/categories`, `PUT/DELETE /api/categories/{categoryId}` (`categories-manage`) | product |
| `products:read` | DELEGABLE | View all products in any status | Not a gate: `GET /api/products[/{productId}]` is public; with this permission it returns any status and the managed fields | product |
| `products:moderate` | DELEGABLE | Activate or deactivate any product | `PATCH /api/products/{productId}/status` on any product (`product-status`) | product |
| `inventory:read` | DELEGABLE | View all inventory and stock movements | `GET /api/inventory[/{productId}[/movements]]` (`inventory-read`): every store instead of the caller's own | inventory |
| `orders:read` | DELEGABLE | View all orders | `GET /api/orders[/{orderId}]` (`orders-read`) and `GET /api/fulfilments[/{fulfilmentId}]` (`fulfilments-read`): every order instead of the caller's own | order |
| `orders:manage` | DELEGABLE | Mark orders delivered and cancel any order | `POST /api/orders/{orderId}/deliver` (`orders-deliver`), `POST /api/orders/{orderId}/cancel` on any order (`orders-cancel`) | order |
| `payments:read` | DELEGABLE | View all payments | `GET /api/payments`, `GET /api/payments/{paymentId}` (`payments-read`): the whole ledger instead of the caller's own | payment |
| `reviews:moderate` | DELEGABLE | Hide or show any product review | `PATCH /api/reviews/{reviewId}/status` (`reviews-moderate`), `GET /api/reviews` for every store (`reviews-read`) | product |
| `coupons:manage` | DELEGABLE | Create and manage coupons | `/api/coupons[/{code}]` (`coupons-manage`) | order |
| `support:manage` | DELEGABLE | Read, answer and close customer queries | `/api/support/queries/**` for every customer (`support-queries`, `support-close`) | order |
| `payouts:read` | DELEGABLE | View vendor balances and payouts | `GET /api/payouts/balances`, `/api/payouts[/{payoutId}]`, `/api/payouts/earnings` (`payouts-balances`, `payouts-read`) | order |
| `payouts:manage` | DELEGABLE | Record vendor payouts | `POST /api/payouts` (`payouts-record`) | order |
| `roles:manage` | SYSTEM | Manage roles and assign them to users | `/api/roles/**`, `GET /api/permissions` (`roles`), `PATCH /api/users/{userId}/roles` (`users-roles`) | user |
| `store:manage` | SYSTEM | Run the caller's own shop, its products, stock and fulfilments | `product-create`, `product-update`, `product-status` (own), `product-images`, `inventory-read` (own), `inventory-write`, `fulfilments-read` (own), `fulfilments-ship`, `vendor-store-update` | vendor, product, inventory, order |
| `profile:manage:own` | OWN | Read and update the caller's own profile and addresses | `/api/users/me/**` (`own-profile`) | user |
| `vendors:apply:own` | OWN | Apply as a vendor and view the caller's own application | `POST /api/vendors/apply`, `GET /api/vendors/me` | vendor |
| `cart:manage:own` | OWN | Use the caller's own cart | `/api/cart/**` (`cart`) | cart |
| `orders:place:own` | OWN | Check out and pay for the caller's own orders | `POST /api/orders/checkout`, `POST /api/orders/{orderId}/pay` (`orders-place`) | order |
| `orders:read:own` | OWN | View the caller's own orders | `GET /api/orders[/{orderId}]` (`orders-read`) | order |
| `orders:cancel:own` | OWN | Cancel the caller's own orders | `POST /api/orders/{orderId}/cancel` (`orders-cancel`) | order |
| `payments:read:own` | OWN | View payments for the caller's own orders | `GET /api/payments[/{paymentId}]` (`payments-read`) | payment |
| `notifications:manage:own` | OWN | Read and mark the caller's own notifications | `/api/notifications/**` (`notifications`) | notification |
| `reviews:write:own` | OWN | Review products the caller received | `POST /api/products/{productId}/reviews`, `/reviews/me` (`reviews-write`, `reviews-own`) | product |
| `wishlist:manage:own` | OWN | Use the caller's own wishlist | `/api/wishlist/**` (`wishlist`) | product |
| `orders:return:own` | OWN | Return items of the caller's own orders | `POST /api/returns`, `POST /api/returns/{returnId}/cancel`, `GET /api/returns/**` (`returns-request`, `returns-read`) | order |
| `support:write:own` | OWN | Send queries and feedback and read the answers | `/api/support/queries/**` (`support-queries`) | order |

The full ordered rule table is in [02-authentication-authorization.md §5.3](02-authentication-authorization.md#53-gateway-rule-table).

## 4. Non‑delegable permissions (`SYSTEM` and `OWN`)

| Permission | Endpoint | Why it can't go into a custom role |
|---|---|---|
| `roles:manage` | `/api/roles/**`, `GET /api/permissions`, `PATCH /api/users/{userId}/roles` | Whoever manages roles could grant themselves anything (privilege escalation) |
| `store:manage` | `POST /api/products`, `PUT /api/products/{productId}`, `/api/products/{productId}/images/**`, `POST`/`PUT`/`PATCH /api/inventory/{productId}/…`, `POST /api/fulfilments/{fulfilmentId}/ship`, `PUT /api/vendors/me` | A store belongs to an approved vendor; vendor-service grants `VENDOR` on approval |
| `*:own` | Profile, cart, own orders, own payments, own notifications | Every `USER` already holds them; they mean "my data", not a staff capability |

The gateway enforces this: when it computes the effective permissions it keeps only the `DELEGABLE` ids from the token's `permissions` claim. Even if a custom role somehow carried `roles:manage` in its claim, the gateway would drop it. user-service also rejects such a role at creation (its `Permission` enum holds only the delegable ids, R2).

## 5. Suggested custom roles (examples for docs/tests, not seeded)

| Role | Permissions | Typical person |
|---|---|---|
| `SUPPORT_AGENT` | `users:read`, `orders:read`, `payments:read` | Customer support: "where is my order?" |
| `ORDER_MANAGER` | `orders:read`, `orders:manage`, `payments:read` | Operations / logistics |
| `CATALOG_MANAGER` | `categories:manage`, `products:read`, `products:moderate`, `inventory:read` | Merchandising |
| `VENDOR_MANAGER` | `vendors:read`, `vendors:manage` | Seller onboarding team |

## 6. Rules

| # | Rule | Error |
|---|---|---|
| R1 | Custom role name: `^[A-Z][A-Z0-9_]{2,39}$`, unique, not reserved | 400 `VALIDATION_FAILED` / 400 `RESERVED_ROLE_NAME` / 409 `ROLE_ALREADY_EXISTS` |
| R2 | A custom role has **1–16** distinct permissions, all `DELEGABLE` catalog ids (`SYSTEM` and `OWN` ids are rejected) | 400 `INVALID_PERMISSION` |
| R3 | Role **name is immutable**. Description and permissions are editable (PUT replaces the set) | — |
| R4 | System roles can't be edited or deleted | 409 `SYSTEM_ROLE_IMMUTABLE` |
| R5 | A role assigned to any user can't be deleted. Revoke it from users first (`GET /api/roles/{id}/users` lists them) | 409 `ROLE_IN_USE` |
| R6 | Max **50** custom roles | 409 `CUSTOM_ROLE_LIMIT_REACHED` |
| R7 | Only `ADMIN` and custom roles are assignable via `PATCH /api/users/{userId}/roles`. `USER`/`VENDOR` are not | 400 `ROLE_NOT_ASSIGNABLE` |
| R8 | An admin can't revoke their own `ADMIN` | 409 `CANNOT_MODIFY_SELF` |
| R9 | The **last active ADMIN** can't lose `ADMIN` | 409 `LAST_ADMIN` |
| R10 | Granting an already held role / revoking a missing one is a 200 no‑op (idempotent) | — |
| R11 | Assigning a role to a `DISABLED` user is allowed (takes effect if re‑enabled) | — |
| R12 | Every role create/update/delete/grant/revoke writes a `role_audit_events` row | — |
| R13 | Only a system `ADMIN` may change the **status** of a user who holds `ADMIN`, so staff with `users:manage` can't lock admins out. Disabling the last active admin is refused | 403 `FORBIDDEN` / 409 `LAST_ADMIN` |

## 7. How permissions reach a request

```mermaid
sequenceDiagram
    autonumber
    actor A as Admin
    participant US as user-service
    participant DB as user_db
    actor S as Support agent
    participant GW as api-gateway
    participant OS as order-service

    A->>GW: POST /api/roles {name SUPPORT_AGENT, permissions users:read orders:read payments:read}
    GW->>GW: rule roles needs roles:manage - ADMIN has it in the gateway yml - ok
    GW->>US: forward + X-User-Id, X-User-Roles, X-User-Permissions
    US->>DB: INSERT roles + role_permissions + role_audit_events
    A->>GW: PATCH /api/users/{supportUserId}/roles {role SUPPORT_AGENT, action GRANT}
    GW->>US: forward (rule users-roles, roles:manage)
    US->>DB: INSERT user_roles + role_audit_events, set custom claims
    Note over S,US: Takes effect at the agent's next sign-in or refresh
    S->>GW: POST /oauth2/token grant_type=refresh_token
    GW->>US: POST /internal/auth/sessions (after the Firebase refresh)
    GW-->>S: ID token roles USER SUPPORT_AGENT, permissions orders:read payments:read users:read
    S->>GW: GET /api/orders (token)
    GW->>GW: effective = USER permissions from yml + delegable claim ids
    GW->>GW: rule orders-read any-of orders:read, orders:read:own - ok
    GW->>OS: forward + X-User-Id, X-User-Roles, X-User-Permissions (incl. orders:read)
    OS->>OS: GatewayUserFilter - CurrentUser has orders:read - search every order
    OS-->>S: 200 page of all orders
    S->>GW: POST /api/orders/{id}/deliver
    GW->>GW: rule orders-deliver needs orders:manage - missing
    GW-->>S: 403 FORBIDDEN (order-service is not called)
```

### 7.1 JWT claims
```json
{
  "sub": "8c0d…", "email": "meera@shopmcp.dev", "name": "Meera Iyer",
  "roles": ["USER", "SUPPORT_AGENT"],
  "permissions": ["orders:read", "payments:read", "users:read"],
  "iss": "https://securetoken.google.com/user-service-b2df9", "aud": "user-service-b2df9", "exp": 1792060230
}
```
- `permissions` = sorted union of the permissions of the user's **custom** roles, written as a Firebase custom claim by user-service. For a user holding `ADMIN` it is empty, because the gateway takes ADMIN's permissions from its own config.
- At the gateway, `AccessPolicy.effectivePermissions(jwt)` = permissions of every role in `roles` (from `shopmcp.gateway.access.roles`) ∪ the `permissions` claim filtered to `DELEGABLE` ids. Meera's effective set is the eight `USER` `:own` permissions plus `orders:read`, `payments:read`, `users:read`.
- `JwtRoleConverter` (in the gateway) and `GatewayUserFilter` (in each service, from `X-User-Roles`) map `roles` → `ROLE_<name>` only. Permissions are never turned into Spring authorities.
- **Staleness:** role or permission changes apply at the next token issue (Firebase ID tokens live up to 60 min). To cut access **immediately**, disable the user (`users:manage`). Refresh is then refused, and the gateway rejects the current token with `401 TOKEN_REVOKED` within `shopmcp.gateway.session-check.cache-ttl` (30 s), see [02 §3.7](02-authentication-authorization.md#37-token-revocation-this-build).

### 7.2 Enforcement points
| Layer | Check |
|---|---|
| api-gateway | **Source of truth for "may call this endpoint".** `AccessRuleAuthorizationManager` applies the ordered rule table (first match wins, no match → `401`/`403`). It forwards the caller as `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and the effective permissions as `X-User-Permissions` (sorted, comma‑joined), after stripping any client‑sent copy of those five headers |
| Service | Validates no token: `GatewayUserFilter` builds `CurrentUser` from the `X-User-*` headers and the service uses the permissions **only to scope data**: with `orders:read` the order list is everyone's, otherwise the caller's own. Ownership is filtered in the query. No method security; `SecurityConfig` is permit‑all |
| mcp-chat-client | Offers an `admin_*` tool only if the user holds that tool's required permission (or is ADMIN) |
| mcp-server | `ToolGuard` re‑checks the same permission → `TOOL_FORBIDDEN` |

> **Guard rail:** because only the gateway allows or denies endpoints, **service ports (8081–8088) must not be reachable from outside**. A direct call bypasses the rule table and the token check: the caller can send any `X-User-*` headers and act as any user with any permission. Services therefore bind `127.0.0.1` locally, and in Docker Compose / Kubernetes only the gateway is exposed ([02 §5.4](02-authentication-authorization.md#54-gateway-trust-model)). Every service has an ArchUnit test that fails the build if any class or method uses method‑security annotations, so the two models are never mixed.

There is no shared library: each service owns its copy of the `Permission` enum (the `DELEGABLE` ids it scopes data by). When mcp-server and mcp-chat-client are built, each will also hold its own copy of `Permission` and of the `ToolAccessRules` map (tool name → required permission/role), kept identical.

## 8. Adding a permission, role or rule

Everything that decides access is in **one file**: `api-gateway/src/main/resources/application.yml`, under `shopmcp.gateway.access`.

| Change | Steps |
|---|---|
| New endpoint | Add a rule to `rules` **at the right position** (before any broader rule that would match first): `id`, `methods` (omit for any method), `paths`, and either `access: PUBLIC` / `AUTHENTICATED` or `any-of` permissions. Until a rule exists, the endpoint is denied |
| New permission | Add it to `permission-catalog` with `id`, `description` and `scope`. Add it to the system roles that should hold it (`ADMIN` for staff permissions) and to the rules it unlocks. If it is `DELEGABLE` and custom roles may use it, also add it to user-service's `Permission` enum (the list custom roles are validated against) and to the `Permission` enum of each service that scopes data by it |
| Change what a system role can do | Edit its `permissions` list under `roles` |
| Release | Restart the gateway. A typo fails startup (unknown permission, duplicate id, `PERMISSION` rule without `any-of`). Existing custom roles don't get a new permission until an admin edits them |

Add a case to `AccessPolicyTest` (gateway) for any new rule whose position matters.
