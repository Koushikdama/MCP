# 07 — Roles & Permissions (RBAC with Custom Roles)

Admins can **create custom roles** (e.g. `SUPPORT_AGENT`, `CATALOG_MANAGER`) from a fixed catalog of **permissions** and **assign them to existing users**. Endpoints check **permissions**, never custom role names, so a new role works immediately with no code change or redeploy.

## 1. Concepts

| Concept | Defined by | Changes at runtime? | Example |
|---|---|---|---|
| **Permission** | Code (`Permission` enum in `shopmcp-common`) | ❌ (new permission = new release) | `orders:read` |
| **System role** | Code + seeded row | ❌ cannot be edited/deleted | `USER`, `VENDOR`, `ADMIN` |
| **Custom role** | Admin, via API or chat | ✅ create / edit permissions / delete | `SUPPORT_AGENT` = {`users:read`, `orders:read`, `payments:read`} |
| **Role assignment** | Admin | ✅ grant / revoke per user | Asha → `SUPPORT_AGENT` |

```mermaid
flowchart LR
    U[User] -->|has many| R[Roles]
    R -->|system| S1[USER: implicit customer abilities]
    R -->|system| S2[VENDOR: vendor endpoints]
    R -->|system| S3["ADMIN: ALL permissions + role management"]
    R -->|custom| C1["SUPPORT_AGENT"]
    C1 --> P1[users:read]
    C1 --> P2[orders:read]
    C1 --> P3[payments:read]
    P1 & P2 & P3 --> E["@PreAuthorize hasAuthority on admin endpoints"]
```

## 2. System roles

| Role | Who gets it | Permissions | Assignable via admin API |
|---|---|---|---|
| `USER` | Everyone at signup | None from the catalog. Customer abilities (cart, own orders…) are implied by being authenticated | ❌ |
| `VENDOR` | Vendor approval flow only | None from the catalog. Vendor endpoints check `hasRole('VENDOR')` + vendor status APPROVED | ❌ (vendor-service grants it) |
| `ADMIN` | Bootstrap admin, or granted by another ADMIN | **Every** catalog permission (expanded at token issue, not stored) **plus** the non‑delegable actions in §4 | ✅ (ADMIN only) |

Reserved names that custom roles can't use: `USER`, `VENDOR`, `ADMIN`, `SYSTEM`, `ANONYMOUS`.

## 3. Permission catalog (master list)

Format `resource:action`. These strings are the Spring authorities checked with `@PreAuthorize("hasAuthority('orders:read')")`.

| Permission | Description | Endpoints it unlocks | Service |
|---|---|---|---|
| `users:read` | View users and their details | `GET /api/v1/admin/users`, `GET /api/v1/admin/users/{userId}` | user |
| `users:manage` | Enable / disable user accounts | `PATCH /api/v1/admin/users/{userId}/status` | user |
| `vendors:read` | View vendor applications and profiles | `GET /api/v1/admin/vendors`, `GET /api/v1/admin/vendors/{vendorId}` | vendor |
| `vendors:manage` | Approve, reject, suspend, reactivate vendors | `POST /api/v1/admin/vendors/{vendorId}/approve` · `/reject` · `/suspend` · `/reactivate` | vendor |
| `categories:manage` | Create, update, delete categories | `POST/PUT/DELETE /api/v1/admin/categories[/{categoryId}]` | product |
| `products:read` | View all products, any status | `GET /api/v1/admin/products` | product |
| `products:moderate` | Activate / deactivate any product | `PATCH /api/v1/admin/products/{productId}/status` | product |
| `inventory:read` | View all inventory and stock movements | `GET /api/v1/admin/inventory`, `GET /api/v1/admin/inventory/{productId}/movements` | inventory |
| `orders:read` | View all orders | `GET /api/v1/admin/orders`, `GET /api/v1/admin/orders/{orderId}` | order |
| `orders:manage` | Mark delivered, cancel any order | `POST /api/v1/admin/orders/{orderId}/deliver` · `/cancel` | order |
| `payments:read` | View all payments | `GET /api/v1/admin/payments` | payment |

> **Adding a permission later:** add it to the `Permission` enum in `shopmcp-common`, annotate the endpoint, release. ADMIN gets it automatically. Existing custom roles don't get it until an admin edits them.

## 4. Non‑delegable actions (system `ADMIN` role only)

| Action | Endpoint | Why only ADMIN |
|---|---|---|
| List the permission catalog | `GET /api/v1/admin/permissions` | Part of role management |
| Create / view / edit / delete roles | `/api/v1/admin/roles/**` | Whoever manages roles could grant themselves anything (privilege escalation) |
| Grant / revoke roles on users | `PATCH /api/v1/admin/users/{userId}/roles` | Same reason |

These check `hasRole('ADMIN')`. There is intentionally **no** `roles:manage` permission.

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
| R2 | A custom role has **1–11** distinct permissions, all from the catalog | 400 `INVALID_PERMISSION` |
| R3 | Role **name is immutable**. Description and permissions are editable (PUT replaces the set) | — |
| R4 | System roles can't be edited or deleted | 409 `SYSTEM_ROLE_IMMUTABLE` |
| R5 | A role assigned to any user can't be deleted. Revoke it from users first (`GET /admin/roles/{id}/users` lists them) | 409 `ROLE_IN_USE` |
| R6 | Max **50** custom roles | 409 `CUSTOM_ROLE_LIMIT_REACHED` |
| R7 | Only `ADMIN` and custom roles are assignable via the admin API. `USER`/`VENDOR` are not | 400 `ROLE_NOT_ASSIGNABLE` |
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

    A->>US: POST /api/v1/admin/roles {name SUPPORT_AGENT, permissions users:read orders:read payments:read}
    US->>DB: INSERT roles + role_permissions + role_audit_events
    A->>US: PATCH /api/v1/admin/users/{supportUserId}/roles {role SUPPORT_AGENT, action GRANT}
    US->>DB: INSERT user_roles + role_audit_events
    Note over S,US: Takes effect at the agent's next signin or refresh (at most 15 min)
    S->>US: POST /api/v1/auth/refresh
    US->>DB: load roles + permissions of each role
    US-->>S: JWT roles USER SUPPORT_AGENT, permissions users:read orders:read payments:read
    S->>GW: GET /api/v1/admin/orders (JWT)
    GW->>GW: /admin/** needs ROLE_ADMIN or at least one permission - ok
    GW->>OS: forward
    OS->>OS: PreAuthorize hasAuthority orders:read - ok
    OS-->>S: 200 orders page
    S->>GW: POST /api/v1/admin/orders/{id}/deliver
    GW->>OS: forward
    OS-->>S: 403 FORBIDDEN (missing orders:manage)
```

### 7.1 JWT claims
```json
{
  "sub": "8c0d…", "email": "meera@shopmcp.dev", "name": "Meera Iyer",
  "roles": ["USER", "SUPPORT_AGENT"],
  "permissions": ["orders:read", "payments:read", "users:read"],
  "iss": "shopmcp-auth", "aud": "shopmcp-api", "exp": 1792060230, "jti": "…"
}
```
- `permissions` = sorted union of the permissions of all the user's roles. For `ADMIN` = the full catalog.
- `JwtRoleConverter` (shopmcp-common) maps `roles` → `ROLE_<name>` and `permissions` → the permission string as‑is.
- **Staleness:** role or permission changes apply at the next token issue (≤15 min). To cut access **immediately**, disable the user (`users:manage`). Refresh is then refused and the access token expires within 15 minutes.

### 7.2 Enforcement points
| Layer | Check |
|---|---|
| api-gateway | `/api/v1/admin/**` requires `ROLE_ADMIN` **or at least one catalog permission**, a cheap edge filter so plain customers are rejected early. It does not check *which* permission |
| Service | `@PreAuthorize("hasAuthority('orders:read')")` per endpoint (source of truth). Role management endpoints use `hasRole('ADMIN')` |
| mcp-chat-client | Offers an `admin_*` tool only if the user holds that tool's required permission (or is ADMIN) |
| mcp-server | `ToolGuard` re‑checks the same permission → `TOOL_FORBIDDEN` |

> **Guard rail:** services permit `/api/v1/admin/**` to any authenticated caller at the path level and rely on `@PreAuthorize` per method. An ArchUnit test must assert every public `Admin*Controller` method carries `@PreAuthorize`, otherwise a forgotten annotation opens the endpoint to every staff role.

`shopmcp-common` holds the `Permission` enum and the `ToolAccessRules` map (tool name → required permission/role), so mcp-server and mcp-chat-client share **one** definition in code.
