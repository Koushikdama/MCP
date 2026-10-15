# 12.01 — Tools Catalog

> This file replaces `01-entities-and-er-diagram.md`, because mcp-server has no database. The **tool contract** here is what an ER diagram is for a data service: names, schemas, required access and outputs are binding for `mcp-chat-client` (tool filtering, system prompt) and for tests.

## 1. Conventions

### 1.1 Naming and required access

| Rule | Detail |
|---|---|
| Name format | `snake_case`, ≤ 64 chars, verb first: `search_products`, `cancel_order` |
| Required access per tool (`requires`) | Every tool declares exactly one requirement: **`USER`** (any signed‑in user) · **`VENDOR`** (system role) · **`ADMIN`** (system role, non‑delegable) · **a catalog permission** such as `users:read` ([07-roles-and-permissions.md §3](../01-cross-cutting/07-roles-and-permissions.md#3-permission-catalog-master-list)). A permission requirement is met when the JWT `permissions` claim contains it (or the JWT has role `ADMIN`, which holds the whole catalog). See the tool index (§2) for the value per tool |
| One definition: `ToolAccessRules` | The map *tool name → requirement* lives in **`shopmcp-common`** (`ToolAccessRules`, next to the `Permission` enum), not in mcp-server. `mcp-chat-client` uses it to decide which tools to offer (layer 1). `ToolGuard` uses the same map to re‑check every call (layer 2). Both apps therefore enforce exactly the same rule from one class. A tool name with no entry is **denied** in both places (fail closed) |
| Prefix = naming convention only | `admin_*` tools need `ADMIN` or a permission, `vendor_*` tools need `VENDOR`, unprefixed tools need `USER`. A unit test asserts this convention against `ToolAccessRules`, but **code never decides access from the prefix** |
| Names must survive the client | The chat client must disable Spring AI's tool‑name prefixing (`McpToolNamePrefixGenerator.noPrefix()`), otherwise names arrive as e.g. `shopmcp_admin_list_users`, match no `ToolAccessRules` entry and are hidden. See [13 README](../13-mcp-chat-client/README.md) |
| Permission changes are not instant | Requirements are checked against the **JWT**. After an admin changes someone's roles or a role's permissions, that user gets the new access at their **next sign‑in or token refresh (≤ 15 min)**. Tool descriptions and results of role tools say so |
| "My" = JWT `sub` | No tool takes the caller's own `userId` |

### 1.2 Annotations (hints for hosts)

| Kind | `readOnlyHint` | `destructiveHint` | `idempotentHint` | `openWorldHint` |
|---|---|---|---|---|
| Read tool | `true` | `false` | `true` | `false` |
| Additive write (add to cart, update quantity) | `false` | `false` | `true`/`false` (see tool) | `false` |
| Destructive write (needs `confirm`) | `false` | `true` | see tool | `false` |

`openWorldHint=false` everywhere: tools only touch the closed ShopMCP domain.

### 1.3 Common input fields

| Field | Schema | Used by | Rule |
|---|---|---|---|
| `confirm` | `{"type":"boolean","default":false}` | all destructive tools | `ToolGuard` executes only when `true`. Otherwise returns `CONFIRMATION_REQUIRED` + `preview` |
| `page` | `{"type":"integer","minimum":0,"default":0}` | list tools | 0‑based, forwarded to the gateway |
| ids | `{"type":"string","format":"uuid"}` | everywhere | Validated as UUID before any gateway call. Bad id → `VALIDATION_FAILED` (saves a round trip and stops the model from inventing ids such as `"order-1"`) |

> ⚠️ **VERIFY against your Spring AI version**: the JSON Schema generated from `@McpToolParam` + Java types may not emit `minimum`/`maximum`/`maxLength`/`pattern`/`default`. The schemas below are the **contract**. `ToolGuard` enforces every limit in code regardless, so a missing schema keyword only affects how well the model is guided, never safety. If you need the exact schema on the wire, register those tools through the low‑level `McpServerFeatures.AsyncToolSpecification` with a hand‑written schema string.

### 1.4 Output format

Success: one `text` content item holding compact JSON (no pretty‑print), `isError: false`.

```json
{"content":[{"type":"text","text":"{\"total\":23,\"items\":[…]}"}],"isError":false}
```

| Rule | Detail |
|---|---|
| Lists | At most **10** items (`shopmcp.mcp.output.max-list-items`). Always include `total`, `page`, `hasMore`. Default page size for the gateway call = the tool's `size` (≤ 10) |
| Ids | Include the ids the model needs for the **next** call (`productId`, `orderId`, `itemId`, `addressId`, `vendorId` for admin tools). Omit everything else (reservation ids, payment provider refs, internal vendor ids on customer tools) |
| Money | `"price": 1299.00, "currency": "INR"` (number + currency, as in the API conventions). The chat system prompt formats it as ₹1,299 |
| Time | ISO‑8601 UTC (`2026-10-14T10:15:30Z`) |
| Text fields | Descriptions truncated to 300 chars. Whole result capped at 6,000 chars (`max-text-chars`). If capped, `"truncated": true` |
| Nulls | Omitted |
| `structuredContent` | Optional. If your Spring AI version supports `@McpTool(generateOutputSchema = true)`, you may also return `structuredContent`. The text JSON stays the primary contract because every host reads it |

Error: `isError: true`, one `text` item holding a `ToolError`:

```json
{"code":"PAYMENT_DECLINED","message":"Card was declined (insufficient funds).","hint":"Order ORD-20261014-7KQ2M9 is now PAYMENT_FAILED. Ask the user for another card or a UPI id, then call pay_order again in a new turn. The order expires at 10:30 UTC.","retryable":false,"correlationId":"c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11"}
```

| Field | Always | Meaning |
|---|---|---|
| `code` | ✅ | Registry code ([05-error-codes.md](../01-cross-cutting/05-error-codes.md)), passed through from the gateway or generated here (`TOOL_FORBIDDEN`, `CONFIRMATION_REQUIRED`, `VALIDATION_FAILED`, and local pre‑checks of role tools such as `RESERVED_ROLE_NAME`) |
| `message` | ✅ | One sentence, safe to show the user (from ProblemDetail `detail`, already sanitized by the service) |
| `hint` | ✅ | **Instruction to the model**: what to do next |
| `retryable` | ✅ | Whether calling the same tool again with the same input can succeed |
| `details` | — | Extra data, e.g. `errors[]` (validation), `unavailableItems`, `preview` (confirmation), `required` (`TOOL_FORBIDDEN`: `{"type":"PERMISSION","value":"users:manage"}` or `{"type":"ROLE","value":"ADMIN"}`) |
| `correlationId` | ✅ | So the user can quote it to support |

## 2. Tool index

**37 tools**: 18 `USER`, 5 `VENDOR`, 14 admin (9 permission‑based 🔑 + 5 role‑management 👑). Legend as in [02 §5.2](../01-cross-cutting/02-authentication-authorization.md#52-permission-matrix-master-list-of-public-endpoints): 🔑 `perm` = needs that permission (ADMIN holds all, custom roles may hold it) · 👑 = system `ADMIN` role only (non‑delegable). The **Requires** column is exactly what `ToolAccessRules` (shopmcp-common) contains.

| # | Tool | Requires | Kind | Gateway endpoint(s) |
|---|---|---|---|---|
| 1 | `search_products` | USER | read | `GET /api/v1/products` |
| 2 | `get_product_details` | USER | read | `GET /api/v1/products/{productId}` |
| 3 | `list_categories` | USER | read | `GET /api/v1/categories` |
| 4 | `get_my_profile` | USER | read | `GET /api/v1/users/me` |
| 5 | `list_my_addresses` | USER | read | `GET /api/v1/users/me/addresses` |
| 6 | `view_cart` | USER | read | `GET /api/v1/cart` |
| 7 | `add_to_cart` | USER | write | `POST /api/v1/cart/items` |
| 8 | `update_cart_item` | USER | write | `PATCH /api/v1/cart/items/{productId}` |
| 9 | `remove_from_cart` | USER | write | `DELETE /api/v1/cart/items/{productId}` |
| 10 | `clear_cart` | USER | **destructive** | `DELETE /api/v1/cart` (preview: `GET /api/v1/cart`) |
| 11 | `checkout` | USER | **destructive** | `POST /api/v1/orders/checkout` (preview: `GET /api/v1/cart`, `GET /api/v1/users/me/addresses`) |
| 12 | `pay_order` | USER | **destructive** | `POST /api/v1/orders/{orderId}/pay` (preview: `GET /api/v1/orders/{orderId}`) |
| 13 | `list_my_orders` | USER | read | `GET /api/v1/orders` |
| 14 | `get_order_details` | USER | read | `GET /api/v1/orders/{orderId}`, `GET /api/v1/payments?orderId=` |
| 15 | `cancel_order` | USER | **destructive** | `POST /api/v1/orders/{orderId}/cancel` (preview: `GET /api/v1/orders/{orderId}`) |
| 16 | `list_my_notifications` | USER | read | `GET /api/v1/notifications`, `GET /api/v1/notifications/unread-count` |
| 17 | `get_my_vendor_status` | USER | read | `GET /api/v1/vendors/me` |
| 18 | `apply_as_vendor` | USER | **destructive** | `POST /api/v1/vendors/apply` |
| 19 | `vendor_list_my_products` | VENDOR | read | `GET /api/v1/vendor/products` |
| 20 | `vendor_get_inventory` | VENDOR | read | `GET /api/v1/vendor/inventory` |
| 21 | `vendor_restock_product` | VENDOR | **destructive** | `POST /api/v1/vendor/inventory/{productId}/restock` (preview: `GET /api/v1/vendor/inventory/{productId}`) |
| 22 | `vendor_list_my_orders` | VENDOR | read | `GET /api/v1/vendor/orders` |
| 23 | `vendor_ship_order_item` | VENDOR | **destructive** | `POST /api/v1/vendor/orders/{orderId}/items/{itemId}/ship` (preview: `GET /api/v1/vendor/orders/{orderId}`) |
| 24 | `admin_list_users` | 🔑 `users:read` | read | `GET /api/v1/admin/users` |
| 25 | `admin_get_user` | 🔑 `users:read` | read | `GET /api/v1/admin/users/{userId}` |
| 26 | `admin_set_user_status` | 🔑 `users:manage` | **destructive** | `PATCH /api/v1/admin/users/{userId}/status` (preview: `GET /api/v1/admin/users/{userId}`) |
| 27 | `admin_list_vendor_applications` | 🔑 `vendors:read` | read | `GET /api/v1/admin/vendors?status=` |
| 28 | `admin_approve_vendor` | 🔑 `vendors:manage` | **destructive** | `POST /api/v1/admin/vendors/{vendorId}/approve` (preview: `GET /api/v1/admin/vendors/{vendorId}`) |
| 29 | `admin_reject_vendor` | 🔑 `vendors:manage` | **destructive** | `POST /api/v1/admin/vendors/{vendorId}/reject` (preview: same) |
| 30 | `admin_list_orders` | 🔑 `orders:read` | read | `GET /api/v1/admin/orders` |
| 31 | `admin_mark_order_delivered` | 🔑 `orders:manage` | **destructive** | `POST /api/v1/admin/orders/{orderId}/deliver` (preview: `GET /api/v1/admin/orders/{orderId}`) |
| 32 | `admin_low_stock_report` | 🔑 `inventory:read` | read | `GET /api/v1/admin/inventory?lowStockOnly=true` |
| 33 | `admin_list_roles` | 👑 ADMIN | read | `GET /api/v1/admin/roles?type=&search=` |
| 34 | `admin_list_permissions` | 👑 ADMIN | read | `GET /api/v1/admin/permissions` |
| 35 | `admin_create_role` | 👑 ADMIN | **destructive** | `POST /api/v1/admin/roles` (preview: `GET /api/v1/admin/roles?search=`) |
| 36 | `admin_update_role_permissions` | 👑 ADMIN | **destructive** | `PUT /api/v1/admin/roles/{roleId}` (preview: `GET /api/v1/admin/roles/{roleId}`, `GET /api/v1/admin/roles/{roleId}/users?size=1`) |
| 37 | `admin_assign_role` | 👑 ADMIN | **destructive** | `PATCH /api/v1/admin/users/{userId}/roles` (preview: `GET /api/v1/admin/users/{userId}`) |

> Query parameter names on gateway calls (`q`, `categoryId`, `minPrice`, `lowStockOnly`, `fulfilmentStatus`, …) follow the owning service's `03-api-endpoints.md`. If a service doc names a parameter differently, **the service doc wins**; change only the `GatewayClient` call, never the tool schema.

### 2.1 `ToolAccessRules` (shared, in `shopmcp-common`)

```java
// shopmcp-common: com.shopmcp.common.security
public sealed interface ToolRequirement {
    record AnyUser() implements ToolRequirement {}                        // "USER"
    record SystemRole(String role) implements ToolRequirement {}          // "VENDOR" or "ADMIN"
    record HasPermission(Permission permission) implements ToolRequirement {}

    default boolean isSatisfiedBy(Set<String> roles, Set<String> permissions) {
        return switch (this) {
            case AnyUser a       -> roles.contains("USER");
            case SystemRole r    -> roles.contains(r.role());
            case HasPermission p -> roles.contains("ADMIN") || permissions.contains(p.permission().value());
        };
    }
}

public final class ToolAccessRules {
    private static final Map<String, ToolRequirement> RULES = Map.ofEntries(
        entry("search_products",               new AnyUser()),
        // … all 18 USER tools …
        entry("vendor_get_inventory",          new SystemRole("VENDOR")),
        entry("admin_list_users",              new HasPermission(Permission.USERS_READ)),
        entry("admin_set_user_status",         new HasPermission(Permission.USERS_MANAGE)),
        entry("admin_low_stock_report",        new HasPermission(Permission.INVENTORY_READ)),
        entry("admin_assign_role",             new SystemRole("ADMIN")),
        /* … exactly the Requires column of §2 … */);

    public static Optional<ToolRequirement> requirementFor(String toolName) { return Optional.ofNullable(RULES.get(toolName)); }
    public static boolean isAllowed(String toolName, Set<String> roles, Set<String> permissions) {
        return requirementFor(toolName).map(r -> r.isSatisfiedBy(roles, permissions)).orElse(false);   // unknown tool → deny
    }
    public static Set<String> toolsUnlockedBy(Permission p) { … }        // used by admin_list_permissions and the chat system prompt
}
```

| Rule | Why |
|---|---|
| `ADMIN` satisfies every permission requirement, even if the `permissions` claim were missing | ADMIN = whole catalog by definition ([07 §2](../01-cross-cutting/07-roles-and-permissions.md#2-system-roles)). Belt and braces |
| `ADMIN` does **not** satisfy `VENDOR` | Vendor tools act on "my store". An admin without a store has nothing to act on |
| Role‑management tools require `SystemRole("ADMIN")`, never a permission | Non‑delegable ([07 §4](../01-cross-cutting/07-roles-and-permissions.md)). There is no `roles:manage` permission to map them to |
| Unknown tool → `false` | A tool added to mcp-server before `shopmcp-common` is updated is hidden and refused everywhere instead of being open to everyone |
| Tests (in shopmcp-common) | Every `Permission` that unlocks an endpoint used by a tool appears in the map. Prefix convention (`admin_*` ⇒ `ADMIN` or permission, `vendor_*` ⇒ `VENDOR`, else `AnyUser`). In mcp-server: every `@McpTool` name has an entry |

### 2.2 Why there is no `admin_delete_role` tool

Deleting a role is the one role operation that is **irreversible** (the permission set is gone. Only the audit row remains), it requires revoking the role from every holder first (`409 ROLE_IN_USE`), and it is rare. In a chat, a misheard or hallucinated role name would turn a one‑word "yes" into a lost role definition. Keeping deletion in the REST API / admin UI (`DELETE /api/v1/admin/roles/{roleId}`, after reviewing `GET /api/v1/admin/roles/{roleId}/users`) removes that risk at no real cost. Everything reversible is available in chat: create, edit permissions, grant and revoke. If an admin asks the assistant to delete a role, it explains that deletion is done in the admin console and can offer to revoke the role from users or reduce its permissions instead.

## 3. Idempotency keys (`checkout`, `pay_order`)

**Problem.** An LLM may call the same tool twice in one turn: it retries after a timeout, or it "forgets" the first call succeeded. For `checkout` that means two orders, and for `pay_order` two charges.

**Solution.** The key is derived, not random:

```
Idempotency-Key = UUIDv5( namespace = shopmcp.mcp.idempotency.namespace,
                          name      = userId + ":" + X-Chat-Message-Id + ":" + toolName + ":" + (orderId ?: "") )
```

| Situation | Same key? | Result |
|---|---|---|
| LLM retries `checkout` in the **same** user message | ✅ | order-service returns the **original** order (no second order) |
| LLM retries `pay_order` after a timeout, same message | ✅ | payment is not repeated. Original result returned |
| User says "place the order again" in a **new** message | ❌ (new message id) | A new order is a deliberate new action |
| LLM calls `checkout` twice in one message with **different** `addressId` | ✅ same key, different body | `422 IDEMPOTENCY_KEY_REUSED` → hint: "already placed in this turn, check `list_my_orders`" |
| Payment declined, user gives a new card **in the next message** | ❌ | New key → new payment attempt (allowed while `PAYMENT_FAILED`) |
| Two different users, same message id (impossible, but anyway) | ❌ | `userId` is part of the name |

**Why UUIDv5:** it is deterministic (same input → same UUID), is a valid UUID (the API requires one), and leaks nothing (SHA‑1 hash, namespace secret‑ish). Implementation: `Generators.nameBasedGenerator(namespaceUuid).generate(name)` (JUG). The JDK's `UUID.nameUUIDFromBytes` is **v3** (MD5). Don't use it.

**Fallback when `X-Chat-Message-Id` is absent** (Claude Desktop, Inspector):
`name = userId + ":nomsg:" + toolName + ":" + orderId + ":" + sha256(canonicalArgsJson) + ":" + floor(epochMinutes / 5)`.
An identical call within the same 5‑minute bucket is deduplicated. A call across a bucket boundary is not (accepted trade‑off; `confirm: true` is still required). A WARN is logged so you can see hosts without message ids.

## 4. Error mapping (gateway → tool error)

`ToolErrorMapper` maps by **code first**, then by status. Unknown codes fall back to the status row.

| Gateway status / code | Tool `code` | `retryable` | `hint` given to the model |
|---|---|---|---|
| 400 `VALIDATION_FAILED` / `MALFORMED_REQUEST` | same | false | "Fix the fields listed in details.errors and call again. Ask the user if a value is missing." |
| 400 `MAX_QUANTITY_EXCEEDED` | same | false | "Maximum is 10 per product. Offer 10 or less." |
| 400 `INVALID_PAYMENT_DETAILS` | same | false | "CARD needs cardToken, UPI needs a valid upiId (name@bank). Ask the user." |
| 401 `TOKEN_EXPIRED` | same | false | "The user's session expired. Tell them to sign in again. Do not retry." |
| 401 `UNAUTHORIZED` | same | false | "The user is not signed in or the session is invalid. Tell them to sign in again." |
| 402 `PAYMENT_DECLINED` | same | false | "Order is now PAYMENT_FAILED. Ask for another card/UPI and call pay_order again (a new user message). It expires 15 min after checkout." |
| 400 `RESERVED_ROLE_NAME` | same | false | "USER, VENDOR, ADMIN, SYSTEM and ANONYMOUS are reserved. Ask the admin for another name (UPPER_SNAKE_CASE, 3–40 chars, e.g. SUPPORT_AGENT)." |
| 400 `INVALID_PERMISSION` | same | false | "Use only permission names returned by admin_list_permissions, 1–11 distinct values. Map the admin's words (e.g. 'view orders') to catalog names and ask if unsure." |
| 400 `ROLE_NOT_ASSIGNABLE` | same | false | "USER is permanent and VENDOR comes only from vendor approval. Only ADMIN or a custom role can be granted or revoked." |
| 403 `FORBIDDEN` | same | false | "The account lacks the role or permission for this action. If an admin just changed this user's roles, or the user was just approved as a vendor, they must sign in again (or wait for their session to refresh) to get the new access." |
| 403 `VENDOR_NOT_ACTIVE` | same | false | "The store is not APPROVED (pending or suspended). Vendor actions are blocked." |
| 403 `ACCOUNT_DISABLED` | same | false | "This account is disabled. Ask the user to contact support." |
| 404 `*_NOT_FOUND` (`PRODUCT_`, `ORDER_`, `ORDER_ITEM_`, `CART_ITEM_`, `ADDRESS_`, `USER_`, `VENDOR_`, `INVENTORY_`, `CATEGORY_`, `ROLE_`) | same | false | "No such {thing} for this user. Get valid ids with {search_products / list_my_orders / view_cart / list_my_addresses / admin_list_users / admin_list_roles …}. Never guess ids." |
| 409 `INSUFFICIENT_STOCK` | same (+ `details.unavailableItems`) | false | "Tell the user which items are short and the available quantity. Offer to reduce the quantity with update_cart_item." |
| 409 `CART_EMPTY` | same | false | "The cart is empty. Add items before checkout." |
| 409 `CART_LIMIT_REACHED` / `PRODUCT_NOT_PURCHASABLE` | same | false | "…limit 50 products" / "This product can't be bought right now. Suggest alternatives." |
| 409 `INVALID_ORDER_STATE` | same | false | "Call get_order_details to see the current status before deciding." |
| 409 `ORDER_EXPIRED` | same | false | "The 15‑minute payment window passed and stock was released. The user must checkout again." |
| 409 `VENDOR_APPLICATION_EXISTS` / `STORE_NAME_TAKEN` / `INVALID_VENDOR_STATE` / `ADDRESS_LIMIT_REACHED` | same | false | Code‑specific one‑liners (e.g. "Ask for a different store name.") |
| 409 `CANNOT_MODIFY_SELF` | same | false | "Admins can't disable their own account or revoke their own ADMIN role. Another administrator must do it." |
| 409 `ROLE_ALREADY_EXISTS` | same | false | "A role with this name already exists. Call admin_list_roles to show it, then offer to change its permissions with admin_update_role_permissions or pick another name." |
| 409 `SYSTEM_ROLE_IMMUTABLE` | same | false | "USER, VENDOR and ADMIN are system roles and can't be edited. Offer to create a custom role with the wanted permissions instead." |
| 409 `CUSTOM_ROLE_LIMIT_REACHED` | same | false | "The limit of 50 custom roles is reached. Suggest reusing or editing an existing role (admin_list_roles). Deleting unused roles is done in the admin console, not in chat." |
| 409 `LAST_ADMIN` | same | false | "This user is the last active administrator, so ADMIN can't be removed. Grant ADMIN to another user first, then revoke." |
| 409 `ROLE_IN_USE` | same | false | Not produced by any tool (there is no delete tool, §2.2). Generic 409 hint if it ever appears |
| 422 `IDEMPOTENCY_KEY_REUSED` | same | false | "This action already ran in this turn with different details. Call list_my_orders to check. To try again the user must send a new message." |
| 429 `RATE_LIMITED` | same | true | "Too many requests. Wait {Retry-After} seconds." |
| 500 `INTERNAL_ERROR` | same | false | "Unexpected error. Apologise and give the correlationId." |
| 503 `DOWNSTREAM_UNAVAILABLE`, connection refused, circuit open | `DOWNSTREAM_UNAVAILABLE` | true | "The shop service is temporarily unavailable. Tell the user to try again in a minute. Do not retry more than once." |
| 504 `DOWNSTREAM_TIMEOUT`, WebClient timeout | `DOWNSTREAM_TIMEOUT` | read: true · checkout/pay: true · other writes: false | read: "Retry once." · checkout/pay: "Safe to call again once with the same arguments in this turn (idempotent)." · other writes: "Outcome unknown. Check with the matching get/list tool before retrying." |
| *(local)* requirement not met (`ToolAccessRules`) | `TOOL_FORBIDDEN` (+ `details.required`) | false | Permission: "This action needs the {users:manage} permission, which this user does not have. Explain politely, name the permission, and suggest asking an administrator to add it to one of their roles. If an admin just granted it, the user must sign in again. Do not try other tools to work around it." · Role: "This action needs the {VENDOR / ADMIN} role. {ADMIN: role management can't be delegated to custom roles.} Explain politely. Do not try other tools to work around it." |
| *(local)* role‑tool pre‑checks (`admin_create_role`, `admin_assign_role`) | `RESERVED_ROLE_NAME` / `INVALID_PERMISSION` / `ROLE_NOT_ASSIGNABLE` / `CANNOT_MODIFY_SELF` | false | Same hints as the gateway rows above. Raised **before** any gateway call so the model never asks the admin to confirm something the service would reject |
| *(local)* `confirm` missing/false | `CONFIRMATION_REQUIRED` (+ `details.preview`) | true | "Summarise details.preview to the user and ask yes/no. Call again with confirm=true only after the user explicitly agrees in a new message." |
| *(local)* bad tool input | `VALIDATION_FAILED` (+ `details.errors`) | false | as the 400 row |

## 5. USER tools

### 5.1 `search_products`

| Requires | Hints | Gateway |
|---|---|---|
| USER | readOnly, idempotent | `GET /api/v1/products?q=&categoryId=&minPrice=&maxPrice=&sort=&page=&size=` |

**Description (for the LLM):** "Search the ShopMCP catalog. Use for any question about what products exist, their prices or availability. Prices are in INR. Returns at most 10 products with productId, which you need for get_product_details or add_to_cart. Never state a price or stock level that did not come from a tool result."

```json
{
  "type": "object",
  "properties": {
    "query":      { "type": "string", "minLength": 1, "maxLength": 100, "description": "Keywords, e.g. 'wireless earbuds'" },
    "categoryId": { "type": "string", "format": "uuid", "description": "From list_categories" },
    "minPrice":   { "type": "number", "minimum": 0, "description": "INR, inclusive" },
    "maxPrice":   { "type": "number", "minimum": 0, "description": "INR, inclusive" },
    "sort":       { "type": "string", "enum": ["RELEVANCE", "PRICE_ASC", "PRICE_DESC", "NEWEST"], "default": "RELEVANCE" },
    "page":       { "type": "integer", "minimum": 0, "default": 0 },
    "size":       { "type": "integer", "minimum": 1, "maximum": 10, "default": 5 }
  },
  "additionalProperties": false
}
```
Rules: `minPrice ≤ maxPrice`. Sort mapping: `PRICE_ASC` → `sort=price,asc`, `PRICE_DESC` → `price,desc`, `NEWEST` → `createdAt,desc`, `RELEVANCE` → no `sort` param.

```json
{"total":7,"page":0,"hasMore":true,"items":[
 {"productId":"9b2f6c1e-3a47-4d2b-8f0e-1c5a7d9e2b31","name":"Boat Airdopes 141","price":1299.00,"currency":"INR","inStock":true,"store":"Acme Audio","category":"Earbuds"},
 {"productId":"4e8a1d22-7b6c-4f19-a3d5-6c2e9f0b8a47","name":"Noise Buds VS104","price":1499.00,"currency":"INR","inStock":true,"store":"SoundKart","category":"Earbuds"},
 {"productId":"c3d7e9f1-2a4b-4c6d-8e0f-1a3b5c7d9e2f","name":"realme Buds T110","price":1799.00,"currency":"INR","inStock":false,"store":"Gadget Bazaar","category":"Earbuds"}]}
```
`inStock` may be `null` when inventory is degraded (shown as "availability unknown").
Errors: `VALIDATION_FAILED`, `CATEGORY_NOT_FOUND`, `DOWNSTREAM_*`, `TOKEN_EXPIRED`.

### 5.2 `get_product_details`

| Requires | Hints | Gateway |
|---|---|---|
| USER | readOnly, idempotent | `GET /api/v1/products/{productId}` |

**Description:** "Get full details of one product: description, price, stock status, store and image. Use when the user asks about a specific product from search results."

```json
{ "type": "object", "properties": { "productId": { "type": "string", "format": "uuid" } }, "required": ["productId"], "additionalProperties": false }
```
```json
{"productId":"9b2f6c1e-3a47-4d2b-8f0e-1c5a7d9e2b31","name":"Boat Airdopes 141","description":"TWS earbuds, 42 h playback, ENx noise cancellation, IPX4…","price":1299.00,"currency":"INR","inStock":true,"availableQuantity":48,"store":"Acme Audio","category":"Earbuds","imageUrl":"https://raw.githubusercontent.com/shopmcp/shopmcp-images/main/p/9b2f…/main.jpg"}
```
Errors: `PRODUCT_NOT_FOUND`, `VALIDATION_FAILED`, `DOWNSTREAM_*`.

### 5.3 `list_categories`

| Requires | Hints | Gateway |
|---|---|---|
| USER | readOnly, idempotent | `GET /api/v1/categories` |

**Description:** "List product categories (two levels). Use to map words like 'audio' or 'kitchen' to a categoryId for search_products."

```json
{ "type": "object", "properties": {}, "additionalProperties": false }
```
```json
{"total":3,"items":[{"categoryId":"0c1d…","name":"Electronics","children":[{"categoryId":"5a6b…","name":"Earbuds"},{"categoryId":"7c8d…","name":"Smartwatches"}]},{"categoryId":"1e2f…","name":"Home & Kitchen","children":[]}]}
```
Children are listed in full (category trees are small). Top‑level list capped at 10 with `hasMore`.

### 5.4 `get_my_profile`

| Requires | Hints | Gateway |
|---|---|---|
| USER | readOnly, idempotent | `GET /api/v1/users/me` |

**Description:** "Get the signed‑in user's own profile (name, email, roles). Use when the user asks about their account."

```json
{ "type": "object", "properties": {}, "additionalProperties": false }
```
```json
{"firstName":"Asha","lastName":"Rao","email":"asha@example.com","phone":"+91******3210","roles":["USER"],"status":"ACTIVE"}
```
The phone number is **masked** by the formatter (logging rules apply to LLM context too).

### 5.5 `list_my_addresses`

| Requires | Hints | Gateway |
|---|---|---|
| USER | readOnly, idempotent | `GET /api/v1/users/me/addresses` |

**Description:** "List the user's saved shipping addresses (max 5). Call before checkout to get the addressId. If there are several, ask the user which one."

```json
{ "type": "object", "properties": {}, "additionalProperties": false }
```
```json
{"total":2,"items":[{"addressId":"a1f3c5e7-9b2d-4f6a-8c0e-2d4f6a8c0e1b","label":"12 MG Road, Bengaluru 560001","isDefault":true},{"addressId":"b2e4d6f8-0a1c-4e3b-9d5f-7a9c1e3b5d70","label":"Plot 8, HITEC City, Hyderabad 500081","isDefault":false}]}
```
`label` = line1 + city + postal code only (no phone, no full name).

### 5.6 `view_cart`

| Requires | Hints | Gateway |
|---|---|---|
| USER | readOnly, idempotent | `GET /api/v1/cart` |

**Description:** "Show the user's cart with live prices, quantities, line totals and the cart total."

```json
{ "type": "object", "properties": {}, "additionalProperties": false }
```
```json
{"itemCount":2,"items":[
 {"productId":"9b2f6c1e-3a47-4d2b-8f0e-1c5a7d9e2b31","name":"Boat Airdopes 141","quantity":1,"unitPrice":1299.00,"lineTotal":1299.00,"inStock":true},
 {"productId":"d4e5f6a7-b8c9-4d0e-9f1a-2b3c4d5e6f70","name":"Prestige Kettle 1.5L","quantity":1,"unitPrice":1348.00,"lineTotal":1348.00,"inStock":true}],
 "total":2647.00,"currency":"INR","hasMore":false}
```
If the cart has > 10 lines, the first 10 are shown, `hasMore: true`, and `total` is still the full cart total.

### 5.7 `add_to_cart`

| Requires | Hints | Gateway |
|---|---|---|
| USER | write, **not** idempotent (adding again increments) | `POST /api/v1/cart/items` body `{productId, quantity}` |

**Description:** "Add a product to the user's cart. If it is already in the cart the quantity is increased. Max 10 per product. Use the productId from search results. No confirmation needed."

```json
{ "type": "object", "properties": {
    "productId": { "type": "string", "format": "uuid" },
    "quantity":  { "type": "integer", "minimum": 1, "maximum": 10, "default": 1 } },
  "required": ["productId"], "additionalProperties": false }
```
```json
{"added":{"productId":"9b2f6c1e-3a47-4d2b-8f0e-1c5a7d9e2b31","name":"Boat Airdopes 141","quantity":1,"unitPrice":1299.00},"cart":{"itemCount":2,"total":2647.00,"currency":"INR"}}
```
Errors: `PRODUCT_NOT_FOUND`, `PRODUCT_NOT_PURCHASABLE`, `MAX_QUANTITY_EXCEEDED`, `CART_LIMIT_REACHED`, `INSUFFICIENT_STOCK` (if cart-service checks availability), `VALIDATION_FAILED`.

### 5.8 `update_cart_item`

| Requires | Hints | Gateway |
|---|---|---|
| USER | write, idempotent (absolute quantity) | `PATCH /api/v1/cart/items/{productId}` body `{quantity}` |

**Description:** "Set the quantity of a product already in the cart (absolute value 1–10). To remove it use remove_from_cart."

```json
{ "type": "object", "properties": {
    "productId": { "type": "string", "format": "uuid" },
    "quantity":  { "type": "integer", "minimum": 1, "maximum": 10 } },
  "required": ["productId", "quantity"], "additionalProperties": false }
```
Output: same shape as `add_to_cart` with `"updated"` instead of `"added"`. Errors: `CART_ITEM_NOT_FOUND`, `MAX_QUANTITY_EXCEEDED`.

### 5.9 `remove_from_cart`

| Requires | Hints | Gateway |
|---|---|---|
| USER | write, idempotent, not destructive (single line, easy to re‑add) | `DELETE /api/v1/cart/items/{productId}` |

**Description:** "Remove one product from the cart."

```json
{ "type": "object", "properties": { "productId": { "type": "string", "format": "uuid" } }, "required": ["productId"], "additionalProperties": false }
```
```json
{"removed":"9b2f6c1e-3a47-4d2b-8f0e-1c5a7d9e2b31","cart":{"itemCount":1,"total":1348.00,"currency":"INR"}}
```
The cart summary comes from a follow‑up `GET /api/v1/cart` (the DELETE returns 204). Errors: `CART_ITEM_NOT_FOUND`.

### 5.10 `clear_cart` (destructive)

| Requires | Hints | Gateway |
|---|---|---|
| USER | destructive, idempotent | preview `GET /api/v1/cart` → execute `DELETE /api/v1/cart` |

**Description:** "Remove ALL items from the user's cart. Destructive: first describe what will be removed and ask the user to confirm. Call with confirm=true only after the user says yes."

```json
{ "type": "object", "properties": { "confirm": { "type": "boolean", "default": false } }, "additionalProperties": false }
```
Without confirm:
```json
{"code":"CONFIRMATION_REQUIRED","message":"Clearing the cart needs the user's confirmation.","hint":"Summarise details.preview to the user and ask yes/no. Call again with confirm=true only after the user explicitly agrees.","retryable":true,"details":{"preview":{"action":"clear_cart","itemCount":2,"total":2647.00,"currency":"INR","items":["Boat Airdopes 141 x1","Prestige Kettle 1.5L x1"]}}}
```
With confirm: `{"cleared":true,"removedItems":2}`.

### 5.11 `checkout` (destructive)

| Requires | Hints | Gateway |
|---|---|---|
| USER | destructive, idempotent (derived `Idempotency-Key`) | preview `GET /api/v1/cart` + `GET /api/v1/users/me/addresses` → execute `POST /api/v1/orders/checkout` body `{addressId, note}` + `Idempotency-Key` |

**Description:** "Place an order for everything in the cart, shipped to one of the user's saved addresses. Stock is reserved for 15 minutes and the order is PENDING_PAYMENT until pay_order succeeds. Destructive: first call without confirm (or summarise yourself), tell the user the items, total and address, ask yes/no, and only then call with confirm=true."

```json
{ "type": "object", "properties": {
    "addressId": { "type": "string", "format": "uuid", "description": "From list_my_addresses" },
    "note":      { "type": "string", "maxLength": 200, "description": "Optional delivery note" },
    "confirm":   { "type": "boolean", "default": false } },
  "required": ["addressId"], "additionalProperties": false }
```
Preview (`CONFIRMATION_REQUIRED.details.preview`):
```json
{"action":"checkout","items":["Boat Airdopes 141 x1 = 1299.00","Prestige Kettle 1.5L x1 = 1348.00"],"itemCount":2,"total":2647.00,"currency":"INR","shipTo":"12 MG Road, Bengaluru 560001","paymentWindowMinutes":15}
```
The preview checks that `addressId` is one of the user's addresses (else `ADDRESS_NOT_FOUND`) and that the cart isn't empty (else `CART_EMPTY`), so the model never asks the user to confirm something impossible.

Success (gateway `201`):
```json
{"orderId":"e7c1b2a3-4d5e-4f60-9a8b-7c6d5e4f3a21","orderNumber":"ORD-20261014-7KQ2M9","status":"PENDING_PAYMENT","total":2647.00,"currency":"INR","itemCount":2,"payBefore":"2026-10-14T10:30:30Z","next":"Ask how the user wants to pay (CARD or UPI), then call pay_order."}
```
Errors: `CART_EMPTY`, `ADDRESS_NOT_FOUND`, `INSUFFICIENT_STOCK` (+ `unavailableItems`; order‑service marks the order `CANCELLED/OUT_OF_STOCK`), `PRODUCT_NOT_PURCHASABLE`, `IDEMPOTENCY_KEY_REUSED`, `DOWNSTREAM_*`.

### 5.12 `pay_order` (destructive)

| Requires | Hints | Gateway |
|---|---|---|
| USER | destructive, idempotent (derived key incl. `orderId`) | preview `GET /api/v1/orders/{orderId}` → execute `POST /api/v1/orders/{orderId}/pay` body `{method, cardToken?, upiId?}` + `Idempotency-Key` |

**Description:** "Pay for a PENDING_PAYMENT or PAYMENT_FAILED order with CARD (needs cardToken) or UPI (needs upiId like name@bank). Destructive: tell the user the order number and amount, ask yes/no, then call with confirm=true. If the payment is declined, ask for another method in a new message."

```json
{ "type": "object", "properties": {
    "orderId":   { "type": "string", "format": "uuid" },
    "method":    { "type": "string", "enum": ["CARD", "UPI"] },
    "cardToken": { "type": "string", "maxLength": 64, "description": "Required when method=CARD (test tokens: tok_visa, tok_fail)" },
    "upiId":     { "type": "string", "pattern": "^[a-zA-Z0-9._-]{2,64}@[a-zA-Z]{2,32}$", "description": "Required when method=UPI" },
    "confirm":   { "type": "boolean", "default": false } },
  "required": ["orderId", "method"], "additionalProperties": false }
```
Cross‑field rule (ToolGuard): `CARD` ⇒ `cardToken` present, `UPI` ⇒ `upiId` present → else `VALIDATION_FAILED`.
Preview: `{"action":"pay_order","orderNumber":"ORD-20261014-7KQ2M9","amount":2647.00,"currency":"INR","method":"CARD","status":"PENDING_PAYMENT","payBefore":"2026-10-14T10:30:30Z"}`. If the order is not payable (`CONFIRMED`, `CANCELLED`, …) the preview step returns `INVALID_ORDER_STATE` immediately.

Success:
```json
{"orderId":"e7c1b2a3-4d5e-4f60-9a8b-7c6d5e4f3a21","orderNumber":"ORD-20261014-7KQ2M9","status":"CONFIRMED","paid":2647.00,"currency":"INR","method":"CARD"}
```
Errors: `PAYMENT_DECLINED` (402), `ORDER_EXPIRED`, `INVALID_ORDER_STATE`, `ORDER_NOT_FOUND`, `INVALID_PAYMENT_DETAILS`, `IDEMPOTENCY_KEY_REUSED`, `DOWNSTREAM_TIMEOUT` (retryable once, same key).
Security: `cardToken` and `upiId` are never logged by mcp-server. mcp-chat-client redacts them before storing tool arguments.

### 5.13 `list_my_orders`

| Requires | Hints | Gateway |
|---|---|---|
| USER | readOnly, idempotent | `GET /api/v1/orders?status=&page=&size=10&sort=createdAt,desc` |

**Description:** "List the user's own orders, newest first, optionally filtered by status."

```json
{ "type": "object", "properties": {
    "status": { "type": "string", "enum": ["PENDING_PAYMENT","PAYMENT_FAILED","CONFIRMED","PARTIALLY_SHIPPED","SHIPPED","DELIVERED","CANCELLED"] },
    "page":   { "type": "integer", "minimum": 0, "default": 0 } },
  "additionalProperties": false }
```
```json
{"total":4,"page":0,"hasMore":false,"items":[{"orderId":"e7c1b2a3-4d5e-4f60-9a8b-7c6d5e4f3a21","orderNumber":"ORD-20261014-7KQ2M9","status":"CONFIRMED","total":2647.00,"currency":"INR","itemCount":2,"placedAt":"2026-10-14T10:15:30Z"}]}
```

### 5.14 `get_order_details`

| Requires | Hints | Gateway |
|---|---|---|
| USER | readOnly, idempotent | `GET /api/v1/orders/{orderId}` + `GET /api/v1/payments?orderId=` (parallel `Mono.zip`. A payments failure degrades to `payments` omitted) |

**Description:** "Get one of the user's orders: items with fulfilment status and tracking, totals, shipping city, payment attempts."

```json
{ "type": "object", "properties": { "orderId": { "type": "string", "format": "uuid" } }, "required": ["orderId"], "additionalProperties": false }
```
```json
{"orderId":"e7c1…3a21","orderNumber":"ORD-20261014-7KQ2M9","status":"PARTIALLY_SHIPPED","total":2647.00,"currency":"INR","placedAt":"2026-10-14T10:15:30Z","shipToCity":"Bengaluru",
 "items":[{"itemId":"f1a2…","name":"Boat Airdopes 141","quantity":1,"unitPrice":1299.00,"fulfilmentStatus":"SHIPPED","carrier":"Delhivery","trackingNumber":"DLV123456789IN"},
          {"itemId":"f3b4…","name":"Prestige Kettle 1.5L","quantity":1,"unitPrice":1348.00,"fulfilmentStatus":"PENDING"}],
 "payments":[{"status":"FAILED","method":"CARD","at":"2026-10-14T10:16:02Z"},{"status":"SUCCEEDED","method":"UPI","at":"2026-10-14T10:18:40Z"}],
 "cancellable":false}
```
`cancellable` = status ∈ {`PENDING_PAYMENT`, `PAYMENT_FAILED`, `CONFIRMED`} (state machine §6.1 of the API conventions). It's a hint for the model. order-service still decides.

### 5.15 `cancel_order` (destructive)

| Requires | Hints | Gateway |
|---|---|---|
| USER | destructive, idempotent (second cancel → `INVALID_ORDER_STATE`) | preview `GET /api/v1/orders/{orderId}` → execute `POST /api/v1/orders/{orderId}/cancel` body `{reason}` |

**Description:** "Cancel one of the user's orders if it hasn't shipped. Paid orders are refunded. Destructive: state the order number, amount and refund, ask yes/no, then call with confirm=true."

```json
{ "type": "object", "properties": {
    "orderId": { "type": "string", "format": "uuid" },
    "reason":  { "type": "string", "maxLength": 200 },
    "confirm": { "type": "boolean", "default": false } },
  "required": ["orderId"], "additionalProperties": false }
```
Preview: `{"action":"cancel_order","orderNumber":"ORD-20261014-7KQ2M9","status":"CONFIRMED","total":2647.00,"currency":"INR","refund":"Full refund of 2647.00 INR to the original payment method"}` (refund text only when status = `CONFIRMED`).
Success: `{"orderId":"e7c1…","orderNumber":"ORD-20261014-7KQ2M9","status":"CANCELLED","refunded":2647.00,"currency":"INR"}`.
Errors: `INVALID_ORDER_STATE` (shipped/delivered/cancelled), `ORDER_NOT_FOUND`.

### 5.16 `list_my_notifications`

| Requires | Hints | Gateway |
|---|---|---|
| USER | readOnly, idempotent | `GET /api/v1/notifications?unreadOnly=&page=0&size=10` + `GET /api/v1/notifications/unread-count` |

**Description:** "List the user's in‑app notifications (newest first) and the unread count. Read‑only: it does not mark anything as read."

```json
{ "type": "object", "properties": { "unreadOnly": { "type": "boolean", "default": false } }, "additionalProperties": false }
```
```json
{"unreadCount":2,"total":12,"hasMore":true,"items":[{"type":"ORDER_SHIPPED","title":"Your order ORD-20261014-7KQ2M9 has shipped","read":false,"at":"2026-10-15T06:02:11Z"}]}
```

### 5.17 `get_my_vendor_status`

| Requires | Hints | Gateway |
|---|---|---|
| USER | readOnly, idempotent | `GET /api/v1/vendors/me` |

**Description:** "Check whether the user has a vendor application or store and its status (PENDING, APPROVED, REJECTED, SUSPENDED)."

```json
{ "type": "object", "properties": {}, "additionalProperties": false }
```
```json
{"hasApplication":true,"storeName":"Asha Handlooms","status":"PENDING","appliedAt":"2026-10-12T08:00:00Z"}
```
`404 VENDOR_NOT_FOUND` is **converted to a success** `{"hasApplication":false}`. It is the expected answer, not an error. If `status` is `APPROVED` but the JWT lacks `VENDOR`, the tool adds `"note":"Sign in again to activate vendor tools."`.

### 5.18 `apply_as_vendor` (destructive)

| Requires | Hints | Gateway |
|---|---|---|
| USER | destructive (creates an application; one per user), not idempotent | `POST /api/v1/vendors/apply` |

**Description:** "Submit an application to become a vendor. Collect every required field from the user first, read the details back, ask yes/no, then call with confirm=true. An admin must approve it."

```json
{ "type": "object", "properties": {
    "storeName":     { "type": "string", "minLength": 3, "maxLength": 80 },
    "description":   { "type": "string", "maxLength": 1000 },
    "gstin":         { "type": "string", "pattern": "^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$" },
    "businessEmail": { "type": "string", "format": "email", "maxLength": 254 },
    "businessPhone": { "type": "string", "pattern": "^\\+91[6-9][0-9]{9}$" },
    "pickupAddress": { "type": "object", "properties": {
        "line1": { "type": "string", "maxLength": 120 }, "line2": { "type": "string", "maxLength": 120 },
        "city": { "type": "string", "maxLength": 60 }, "state": { "type": "string", "maxLength": 60 },
        "postalCode": { "type": "string", "pattern": "^[1-9][0-9]{5}$" } },
      "required": ["line1", "city", "state", "postalCode"] },
    "confirm":       { "type": "boolean", "default": false } },
  "required": ["storeName", "gstin", "businessEmail", "businessPhone", "pickupAddress"], "additionalProperties": false }
```
Field names mirror vendor-service's `ApplyVendorRequest`. If vendor-service's doc differs, it wins (see §2 note). `gstin` is trimmed and upper‑cased before validation.
Preview: echoes the fields (GSTIN masked `29ABCDE****F1Z5`). Success: `{"vendorId":"…","storeName":"Asha Handlooms","status":"PENDING","next":"An admin will review the application. You'll get a notification."}`.
Errors: `VENDOR_APPLICATION_EXISTS`, `STORE_NAME_TAKEN`, `VALIDATION_FAILED`.

## 6. VENDOR tools

All require `VENDOR`. The gateway additionally rejects non‑`APPROVED` vendors with `403 VENDOR_NOT_ACTIVE`.

### 6.1 `vendor_list_my_products`

| Requires | Hints | Gateway |
|---|---|---|
| VENDOR | readOnly, idempotent | `GET /api/v1/vendor/products?status=&q=&page=&size=10` |

**Description:** "List the vendor's own products (any status) with price and SKU."

```json
{ "type": "object", "properties": {
    "status": { "type": "string", "enum": ["ACTIVE", "INACTIVE"] },
    "query":  { "type": "string", "maxLength": 100 },
    "page":   { "type": "integer", "minimum": 0, "default": 0 } },
  "additionalProperties": false }
```
```json
{"total":18,"page":0,"hasMore":true,"items":[{"productId":"9b2f…2b31","sku":"ACME-EB-141","name":"Boat Airdopes 141","price":1299.00,"currency":"INR","status":"ACTIVE"}]}
```

### 6.2 `vendor_get_inventory`

| Requires | Hints | Gateway |
|---|---|---|
| VENDOR | readOnly, idempotent | `GET /api/v1/vendor/inventory?lowStockOnly=&page=&size=10` |

**Description:** "Show stock levels of the vendor's products. Set lowStockOnly=true for products at or below their low‑stock threshold. Use for 'what is low on stock?'."

```json
{ "type": "object", "properties": {
    "lowStockOnly": { "type": "boolean", "default": false },
    "page":         { "type": "integer", "minimum": 0, "default": 0 } },
  "additionalProperties": false }
```
```json
{"total":3,"page":0,"hasMore":false,"items":[
 {"productId":"9b2f…2b31","name":"Boat Airdopes 141","available":3,"reserved":2,"lowStockThreshold":5,"lowStock":true},
 {"productId":"2c4e…","name":"Boat Rockerz 255","available":0,"reserved":0,"lowStockThreshold":5,"lowStock":true}]}
```
Names come from the inventory response if it includes them. Otherwise one `GET /api/v1/vendor/products` page is joined in memory (⚠️ align with 07-inventory-service response shape).

### 6.3 `vendor_restock_product` (destructive)

| Requires | Hints | Gateway |
|---|---|---|
| VENDOR | destructive (stock change, audit log), **not** idempotent | preview `GET /api/v1/vendor/inventory/{productId}` → `POST /api/v1/vendor/inventory/{productId}/restock` body `{quantity, note}` |

**Description:** "Add stock to one of the vendor's products. State the product, current stock and new stock, ask yes/no, then call with confirm=true."

```json
{ "type": "object", "properties": {
    "productId": { "type": "string", "format": "uuid" },
    "quantity":  { "type": "integer", "minimum": 1, "maximum": 10000 },
    "note":      { "type": "string", "maxLength": 200 },
    "confirm":   { "type": "boolean", "default": false } },
  "required": ["productId", "quantity"], "additionalProperties": false }
```
Preview: `{"action":"vendor_restock_product","product":"Boat Airdopes 141","currentAvailable":3,"adding":50,"newAvailable":53}`.
Success: `{"productId":"9b2f…","available":53,"reserved":2,"lowStock":false}`. Errors: `INVENTORY_NOT_FOUND`, `VENDOR_NOT_ACTIVE`, `VALIDATION_FAILED`.

### 6.4 `vendor_list_my_orders`

| Requires | Hints | Gateway |
|---|---|---|
| VENDOR | readOnly, idempotent | `GET /api/v1/vendor/orders?fulfilmentStatus=&page=&size=10` |

**Description:** "List orders that contain the vendor's items (only the vendor's own items are shown). Filter by fulfilmentStatus=PENDING to see what needs shipping."

```json
{ "type": "object", "properties": {
    "fulfilmentStatus": { "type": "string", "enum": ["PENDING", "SHIPPED", "DELIVERED", "CANCELLED"] },
    "page":             { "type": "integer", "minimum": 0, "default": 0 } },
  "additionalProperties": false }
```
```json
{"total":5,"page":0,"hasMore":false,"items":[{"orderId":"e7c1…3a21","orderNumber":"ORD-20261014-7KQ2M9","orderStatus":"CONFIRMED","placedAt":"2026-10-14T10:15:30Z","shipToCity":"Bengaluru",
 "items":[{"itemId":"f1a2…","name":"Boat Airdopes 141","quantity":1,"fulfilmentStatus":"PENDING"}]}]}
```

### 6.5 `vendor_ship_order_item` (destructive)

| Requires | Hints | Gateway |
|---|---|---|
| VENDOR | destructive (customer notified, irreversible), idempotent per item (second call → `INVALID_ORDER_STATE`) | preview `GET /api/v1/vendor/orders/{orderId}` → `POST /api/v1/vendor/orders/{orderId}/items/{itemId}/ship` body `{carrier, trackingNumber}` |

**Description:** "Mark one of the vendor's order items as shipped with carrier and tracking number. The customer is notified. Read back the item, carrier and tracking number, ask yes/no, then call with confirm=true."

```json
{ "type": "object", "properties": {
    "orderId":        { "type": "string", "format": "uuid" },
    "itemId":         { "type": "string", "format": "uuid" },
    "carrier":        { "type": "string", "minLength": 2, "maxLength": 50, "description": "e.g. Delhivery, Blue Dart, India Post" },
    "trackingNumber": { "type": "string", "minLength": 4, "maxLength": 50 },
    "confirm":        { "type": "boolean", "default": false } },
  "required": ["orderId", "itemId", "carrier", "trackingNumber"], "additionalProperties": false }
```
Success: `{"orderNumber":"ORD-20261014-7KQ2M9","itemId":"f1a2…","fulfilmentStatus":"SHIPPED","orderStatus":"PARTIALLY_SHIPPED"}`. Errors: `ORDER_ITEM_NOT_FOUND`, `INVALID_ORDER_STATE` (order not `CONFIRMED`/`PARTIALLY_SHIPPED`, or item already shipped), `VENDOR_NOT_ACTIVE`.

## 7. ADMIN tools

Two groups:
- **7.1–7.9, permission‑based (🔑).** Each needs the catalog permission in its **Requires** cell. The system `ADMIN` role passes all of them. A custom role (e.g. `SUPPORT_AGENT` = `users:read`, `orders:read`, `payments:read`) passes only the tools whose permission it holds. The gateway endpoint behind each tool checks the same permission with `@PreAuthorize("hasAuthority(…)")` (layer 3).
- **7.10–7.14, role management (👑).** Need the system `ADMIN` role. Non‑delegable: no custom role can ever reach them, because whoever manages roles could grant themselves anything.

Admin outputs may contain other users' ids and emails, because that is the point of these tools. The chat system prompt allows showing them only when they came from an `admin_*` tool result, and those tools are only offered (and only executed) when the caller holds the matching permission.

### 7.1 `admin_list_users`

| Requires | Hints | Gateway |
|---|---|---|
| 🔑 `users:read` | readOnly, idempotent | `GET /api/v1/admin/users?search=&role=&status=&page=&size=10` |

**Description:** "Needs the users:read permission. List or search platform users by name/email, role and status. To find one person (e.g. before admin_assign_role), search by their email to get the userId."

```json
{ "type": "object", "properties": {
    "search": { "type": "string", "maxLength": 100 },
    "role":   { "type": "string", "pattern": "^[A-Z][A-Z0-9_]{2,39}$", "description": "System (USER, VENDOR, ADMIN) or custom role name, e.g. SUPPORT_AGENT" },
    "status": { "type": "string", "enum": ["ACTIVE", "DISABLED"] },
    "page":   { "type": "integer", "minimum": 0, "default": 0 } },
  "additionalProperties": false }
```
```json
{"total":134,"page":0,"hasMore":true,"items":[
 {"userId":"3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22","name":"Asha Rao","email":"asha@example.com","roles":["USER","VENDOR"],"status":"ACTIVE"},
 {"userId":"8d7c6b5a-4f3e-4d2c-9b1a-0e9f8d7c6b5a","name":"Rahul Verma","email":"rahul.v@example.com","roles":["USER"],"status":"ACTIVE"}]}
```

### 7.2 `admin_get_user`

| Requires | Hints | Gateway |
|---|---|---|
| 🔑 `users:read` | readOnly, idempotent | `GET /api/v1/admin/users/{userId}` |

**Description:** "Needs the users:read permission. Get one user's details (roles, status, created, last login)."

```json
{ "type": "object", "properties": { "userId": { "type": "string", "format": "uuid" } }, "required": ["userId"], "additionalProperties": false }
```
```json
{"userId":"8d7c…6b5a","name":"Rahul Verma","email":"rahul.v@example.com","phone":"+91******4521","roles":["USER","SUPPORT_AGENT"],"status":"ACTIVE","createdAt":"2026-09-01T12:00:00Z","lastLoginAt":"2026-10-14T07:45:00Z"}
```
`roles` are the roles **stored now** (they may be newer than the user's current token).

### 7.3 `admin_set_user_status` (destructive)

| Requires | Hints | Gateway |
|---|---|---|
| 🔑 `users:manage` | destructive, idempotent | preview `GET /api/v1/admin/users/{userId}` → `PATCH /api/v1/admin/users/{userId}/status` body `{status, reason}` |

**Description:** "Needs the users:manage permission. Enable (ACTIVE) or disable (DISABLED) a user account. A reason is required. Name the user and the change, ask yes/no, then call with confirm=true."

```json
{ "type": "object", "properties": {
    "userId":  { "type": "string", "format": "uuid" },
    "status":  { "type": "string", "enum": ["ACTIVE", "DISABLED"] },
    "reason":  { "type": "string", "minLength": 5, "maxLength": 200 },
    "confirm": { "type": "boolean", "default": false } },
  "required": ["userId", "status", "reason"], "additionalProperties": false }
```
Preview: `{"action":"admin_set_user_status","user":"Rahul Verma <rahul.v@example.com>","from":"ACTIVE","to":"DISABLED","reason":"Repeated payment fraud"}`. Success: `{"userId":"8d7c…","status":"DISABLED"}`. Errors: `CANNOT_MODIFY_SELF`, `USER_NOT_FOUND`.

### 7.4 `admin_list_vendor_applications`

| Requires | Hints | Gateway |
|---|---|---|
| 🔑 `vendors:read` | readOnly, idempotent | `GET /api/v1/admin/vendors?status=PENDING&page=&size=10` |

**Description:** "Needs the vendors:read permission. List vendor applications/stores by status (default PENDING, i.e. waiting for review)."

```json
{ "type": "object", "properties": {
    "status": { "type": "string", "enum": ["PENDING", "APPROVED", "REJECTED", "SUSPENDED"], "default": "PENDING" },
    "page":   { "type": "integer", "minimum": 0, "default": 0 } },
  "additionalProperties": false }
```
```json
{"total":2,"page":0,"hasMore":false,"items":[{"vendorId":"5e6f…","storeName":"Asha Handlooms","ownerEmail":"asha@example.com","status":"PENDING","appliedAt":"2026-10-12T08:00:00Z","gstin":"29ABCDE****F1Z5"}]}
```

### 7.5 `admin_approve_vendor` (destructive)

| Requires | Hints | Gateway |
|---|---|---|
| 🔑 `vendors:manage` | destructive (grants VENDOR role), not idempotent (second → `INVALID_VENDOR_STATE`) | preview `GET /api/v1/admin/vendors/{vendorId}` → `POST /api/v1/admin/vendors/{vendorId}/approve` |

**Description:** "Needs the vendors:manage permission. Approve a PENDING vendor application. The user gets the VENDOR role at their next sign‑in/refresh. Name the store, ask yes/no, then call with confirm=true."

```json
{ "type": "object", "properties": {
    "vendorId": { "type": "string", "format": "uuid" },
    "confirm":  { "type": "boolean", "default": false } },
  "required": ["vendorId"], "additionalProperties": false }
```
Success: `{"vendorId":"5e6f…","storeName":"Asha Handlooms","status":"APPROVED"}`. Errors: `VENDOR_NOT_FOUND`, `INVALID_VENDOR_STATE`.

### 7.6 `admin_reject_vendor` (destructive)

| Requires | Hints | Gateway |
|---|---|---|
| 🔑 `vendors:manage` | destructive | preview as 7.5 → `POST /api/v1/admin/vendors/{vendorId}/reject` body `{reason}` |

**Description:** "Needs the vendors:manage permission. Reject a PENDING vendor application with a reason the applicant will see. Ask yes/no first, then call with confirm=true."

```json
{ "type": "object", "properties": {
    "vendorId": { "type": "string", "format": "uuid" },
    "reason":   { "type": "string", "minLength": 5, "maxLength": 500 },
    "confirm":  { "type": "boolean", "default": false } },
  "required": ["vendorId", "reason"], "additionalProperties": false }
```
Success: `{"vendorId":"5e6f…","storeName":"Asha Handlooms","status":"REJECTED"}`.

### 7.7 `admin_list_orders`

| Requires | Hints | Gateway |
|---|---|---|
| 🔑 `orders:read` | readOnly, idempotent | `GET /api/v1/admin/orders?status=&from=&to=&page=&size=10&sort=createdAt,desc` |

**Description:** "Needs the orders:read permission. List all orders, optionally by status and date range (dates are YYYY-MM-DD in IST, converted to UTC)."

```json
{ "type": "object", "properties": {
    "status": { "type": "string", "enum": ["PENDING_PAYMENT","PAYMENT_FAILED","CONFIRMED","PARTIALLY_SHIPPED","SHIPPED","DELIVERED","CANCELLED"] },
    "from":   { "type": "string", "format": "date" },
    "to":     { "type": "string", "format": "date" },
    "page":   { "type": "integer", "minimum": 0, "default": 0 } },
  "additionalProperties": false }
```
Rules: `from ≤ to`, range ≤ 366 days. `from` → `fromT00:00+05:30` as UTC instant, `to` → end of day IST.
```json
{"total":41,"page":0,"hasMore":true,"items":[{"orderId":"e7c1…","orderNumber":"ORD-20261014-7KQ2M9","customerEmail":"asha@example.com","status":"SHIPPED","total":2647.00,"currency":"INR","placedAt":"2026-10-14T10:15:30Z"}]}
```

### 7.8 `admin_mark_order_delivered` (destructive)

| Requires | Hints | Gateway |
|---|---|---|
| 🔑 `orders:manage` | destructive, idempotent (second → `INVALID_ORDER_STATE`) | preview `GET /api/v1/admin/orders/{orderId}` → `POST /api/v1/admin/orders/{orderId}/deliver` |

**Description:** "Needs the orders:manage permission. Mark a SHIPPED order as DELIVERED. Name the order, ask yes/no, then call with confirm=true."

```json
{ "type": "object", "properties": {
    "orderId": { "type": "string", "format": "uuid" },
    "confirm": { "type": "boolean", "default": false } },
  "required": ["orderId"], "additionalProperties": false }
```
Success: `{"orderNumber":"ORD-20261014-7KQ2M9","status":"DELIVERED"}`. Errors: `INVALID_ORDER_STATE` (not `SHIPPED`), `ORDER_NOT_FOUND`.

### 7.9 `admin_low_stock_report`

| Requires | Hints | Gateway |
|---|---|---|
| 🔑 `inventory:read` | readOnly, idempotent | `GET /api/v1/admin/inventory?lowStockOnly=true&size=10&sort=availableQuantity,asc` |

**Description:** "Needs the inventory:read permission. Platform‑wide list of products at or below their low‑stock threshold, lowest stock first."

```json
{ "type": "object", "properties": {}, "additionalProperties": false }
```
```json
{"total":9,"hasMore":false,"items":[{"productId":"2c4e…","name":"Boat Rockerz 255","store":"Acme Audio","available":0,"lowStockThreshold":5}]}
```

### 7.10 `admin_list_roles`

| Requires | Hints | Gateway |
|---|---|---|
| 👑 `ADMIN` | readOnly, idempotent | `GET /api/v1/admin/roles?type=&search=&page=&size=10` |

**Description (for the LLM):** "Administrators only. List roles: the system roles (USER, VENDOR, ADMIN) and the custom roles admins created, with their permissions. Use it to find a roleId before admin_update_role_permissions, to check whether a role name already exists, or to answer 'which roles do we have?'."

```json
{ "type": "object", "properties": {
    "type":   { "type": "string", "enum": ["SYSTEM", "CUSTOM"], "description": "Omit for both" },
    "search": { "type": "string", "maxLength": 40, "description": "Part of a role name, e.g. SUPPORT" },
    "page":   { "type": "integer", "minimum": 0, "default": 0 } },
  "additionalProperties": false }
```
`search` is trimmed and upper‑cased before the call (role names are UPPER_SNAKE_CASE).
```json
{"total":4,"page":0,"hasMore":false,"items":[
 {"roleId":"00000000-0000-0000-0000-000000000003","name":"ADMIN","type":"SYSTEM","description":"Full administrator","allPermissions":true,"assignable":true},
 {"roleId":"00000000-0000-0000-0000-000000000002","name":"VENDOR","type":"SYSTEM","description":"Approved seller","permissions":[],"assignable":false},
 {"roleId":"00000000-0000-0000-0000-000000000001","name":"USER","type":"SYSTEM","description":"Every signed-in customer","permissions":[],"assignable":false},
 {"roleId":"6a1d2c3b-4e5f-4a6b-8c7d-9e0f1a2b3c4d","name":"SUPPORT_AGENT","type":"CUSTOM","description":"Customer support: view users and orders","permissions":["orders:read","users:read"],"assignable":true}]}
```
`allPermissions: true` replaces the 11‑item list for `ADMIN`. `assignable` = can be granted with `admin_assign_role` (R7: `ADMIN` and custom roles only).
Errors: `VALIDATION_FAILED`, `TOOL_FORBIDDEN` (not ADMIN), `DOWNSTREAM_*`.

### 7.11 `admin_list_permissions`

| Requires | Hints | Gateway |
|---|---|---|
| 👑 `ADMIN` | readOnly, idempotent | `GET /api/v1/admin/permissions` |

**Description:** "Administrators only. List every permission that can be put into a custom role, with what it allows and which chat tools it unlocks. Call this before admin_create_role or admin_update_role_permissions and map the admin's words (for example 'view orders') to these exact names."

```json
{ "type": "object", "properties": {}, "additionalProperties": false }
```
```json
{"total":11,"items":[
 {"permission":"users:read","description":"View users and their details","chatTools":["admin_list_users","admin_get_user"]},
 {"permission":"users:manage","description":"Enable / disable user accounts","chatTools":["admin_set_user_status"]},
 {"permission":"vendors:read","description":"View vendor applications and profiles","chatTools":["admin_list_vendor_applications"]},
 {"permission":"vendors:manage","description":"Approve, reject, suspend, reactivate vendors","chatTools":["admin_approve_vendor","admin_reject_vendor"]},
 {"permission":"categories:manage","description":"Create, update, delete categories","chatTools":[]},
 {"permission":"products:read","description":"View all products, any status","chatTools":[]},
 {"permission":"products:moderate","description":"Activate / deactivate any product","chatTools":[]},
 {"permission":"inventory:read","description":"View all inventory and stock movements","chatTools":["admin_low_stock_report"]},
 {"permission":"orders:read","description":"View all orders","chatTools":["admin_list_orders"]},
 {"permission":"orders:manage","description":"Mark delivered, cancel any order","chatTools":["admin_mark_order_delivered"]},
 {"permission":"payments:read","description":"View all payments","chatTools":[]}]}
```
- **Exception to the 10‑item rule:** the catalog is small and fixed (11 entries), and the model needs all of them to map words to names, so it is returned in full (no `page`/`hasMore`).
- `permission` + `description` come from the gateway. `chatTools` is added **locally** from `ToolAccessRules.toolsUnlockedBy(…)` (no extra call), so the model can tell the admin what a holder will be able to do in chat. An empty list means the permission works in the REST API / admin UI only.

Errors: `TOOL_FORBIDDEN` (not ADMIN), `DOWNSTREAM_*`.

### 7.12 `admin_create_role` (destructive)

| Requires | Hints | Gateway |
|---|---|---|
| 👑 `ADMIN` | destructive (creates an access‑granting object, audited), **not** idempotent (second call → `ROLE_ALREADY_EXISTS`) | local checks + preview `GET /api/v1/admin/roles?search={name}` → execute `POST /api/v1/admin/roles` body `{name, description, permissions}` |

**Description:** "Administrators only. Create a custom role from catalog permissions (get the names from admin_list_permissions). The role name is permanent: UPPER_SNAKE_CASE, 3–40 characters, not USER, VENDOR, ADMIN, SYSTEM or ANONYMOUS. Creating a role gives nobody access yet; use admin_assign_role afterwards. Destructive: read back the name, description and permissions (and what they allow), ask yes/no, then call with confirm=true. People who receive the role get its permissions at their next sign-in or session refresh."

```json
{ "type": "object", "properties": {
    "name":        { "type": "string", "pattern": "^[A-Z][A-Z0-9_]{2,39}$", "description": "e.g. SUPPORT_AGENT. Cannot be changed later" },
    "description": { "type": "string", "minLength": 3, "maxLength": 200 },
    "permissions": { "type": "array", "minItems": 1, "maxItems": 11, "uniqueItems": true,
                     "items": { "type": "string", "enum": ["users:read","users:manage","vendors:read","vendors:manage","categories:manage","products:read","products:moderate","inventory:read","orders:read","orders:manage","payments:read"] } },
    "confirm":     { "type": "boolean", "default": false } },
  "required": ["name", "description", "permissions"], "additionalProperties": false }
```
**Local pre‑checks (before any gateway call, every call):** `name` is trimmed and upper‑cased, then must match the pattern (`VALIDATION_FAILED`) and not be reserved (`RESERVED_ROLE_NAME`). Every permission must exist in the `Permission` enum of shopmcp-common, without duplicates (`INVALID_PERMISSION`). The `enum` in the schema is generated from the same enum.
**Preview** (only when `confirm != true`): one read `GET /api/v1/admin/roles?search={name}`. An exact name match → `ROLE_ALREADY_EXISTS` immediately (with the existing role's id in the hint), so the admin is never asked to confirm a create that would fail.
```json
{"action":"admin_create_role","name":"SUPPORT_AGENT","description":"Customer support: view users and orders","permissions":["orders:read","users:read"],"unlocksChatTools":["admin_get_user","admin_list_orders","admin_list_users"],"note":"Nobody has this role yet. Assign it with admin_assign_role."}
```
Success (gateway `201`):
```json
{"roleId":"6a1d2c3b-4e5f-4a6b-8c7d-9e0f1a2b3c4d","name":"SUPPORT_AGENT","type":"CUSTOM","permissions":["orders:read","users:read"],"next":"Assign it with admin_assign_role. Holders get these permissions at their next sign-in or session refresh."}
```
Errors: `VALIDATION_FAILED`, `RESERVED_ROLE_NAME`, `INVALID_PERMISSION`, `ROLE_ALREADY_EXISTS`, `CUSTOM_ROLE_LIMIT_REACHED`, `TOOL_FORBIDDEN`, `DOWNSTREAM_TIMEOUT` (retryable=false. Hint: "check with admin_list_roles before retrying").

### 7.13 `admin_update_role_permissions` (destructive)

| Requires | Hints | Gateway |
|---|---|---|
| 👑 `ADMIN` | destructive (changes access of every holder, audited), idempotent (absolute set) | preview `GET /api/v1/admin/roles/{roleId}` + `GET /api/v1/admin/roles/{roleId}/users?size=1` (for the holder count) → execute `PUT /api/v1/admin/roles/{roleId}` body `{description, permissions}` |

**Description:** "Administrators only. Replace the permission set of a custom role (and optionally its description). The list you send becomes the complete new set, so include the permissions that should stay. System roles (USER, VENDOR, ADMIN) can't be edited, and the name can't change. Destructive: tell the admin which permissions are added and removed and how many users hold the role, ask yes/no, then call with confirm=true. Holders get the change at their next sign-in or session refresh (within 15 minutes)."

```json
{ "type": "object", "properties": {
    "roleId":      { "type": "string", "format": "uuid", "description": "From admin_list_roles" },
    "permissions": { "type": "array", "minItems": 1, "maxItems": 11, "uniqueItems": true,
                     "items": { "type": "string", "enum": ["users:read","users:manage","vendors:read","vendors:manage","categories:manage","products:read","products:moderate","inventory:read","orders:read","orders:manage","payments:read"] } },
    "description": { "type": "string", "minLength": 3, "maxLength": 200, "description": "Omit to keep the current description" },
    "confirm":     { "type": "boolean", "default": false } },
  "required": ["roleId", "permissions"], "additionalProperties": false }
```
- Local pre‑checks: `roleId` UUID, permissions in the enum, no duplicates (`INVALID_PERMISSION`).
- `PUT` replaces both fields. If `description` is omitted, the tool sends the **current** description (read with `GET /api/v1/admin/roles/{roleId}` right before the `PUT`, also when `confirm=true`).
- The preview step returns `SYSTEM_ROLE_IMMUTABLE` immediately for a system role and `ROLE_NOT_FOUND` for an unknown id.

Preview:
```json
{"action":"admin_update_role_permissions","role":"SUPPORT_AGENT","from":["orders:read","users:read"],"to":["orders:read","payments:read","users:read"],"added":["payments:read"],"removed":[],"holders":3,"effective":"At each holder's next sign-in or session refresh (within 15 minutes)"}
```
Success: `{"roleId":"6a1d…3c4d","name":"SUPPORT_AGENT","permissions":["orders:read","payments:read","users:read"],"note":"3 users get the new permissions at their next sign-in or session refresh."}`
Errors: `ROLE_NOT_FOUND`, `SYSTEM_ROLE_IMMUTABLE`, `INVALID_PERMISSION`, `VALIDATION_FAILED`, `TOOL_FORBIDDEN`.

### 7.14 `admin_assign_role` (destructive)

| Requires | Hints | Gateway |
|---|---|---|
| 👑 `ADMIN` | destructive (grants or removes access, audited), idempotent (R10: granting a held role / revoking a missing one is a no‑op) | local checks + preview `GET /api/v1/admin/users/{userId}` → execute `PATCH /api/v1/admin/users/{userId}/roles` body `{role, action}` |

**Description:** "Administrators only. Grant (GRANT) or remove (REVOKE) the ADMIN role or a custom role for one user. Find the userId with admin_list_users (search by email) and check the role name with admin_list_roles. USER and VENDOR can't be changed here. Destructive: name the user, the role and what it allows, ask yes/no, then call with confirm=true. Granting ADMIN gives full control including role management, so say that explicitly. The change applies at that user's next sign-in or session refresh (within 15 minutes); tell the admin this. To cut someone's access immediately, disable the account instead (admin_set_user_status)."

```json
{ "type": "object", "properties": {
    "userId":  { "type": "string", "format": "uuid", "description": "From admin_list_users" },
    "role":    { "type": "string", "pattern": "^[A-Z][A-Z0-9_]{2,39}$", "description": "ADMIN or a custom role name, e.g. SUPPORT_AGENT" },
    "action":  { "type": "string", "enum": ["GRANT", "REVOKE"] },
    "confirm": { "type": "boolean", "default": false } },
  "required": ["userId", "role", "action"], "additionalProperties": false }
```
**Local pre‑checks (every call):** `role` upper‑cased. `USER` / `VENDOR` → `ROLE_NOT_ASSIGNABLE`. `userId` = caller's `sub` and `role = ADMIN`, `action = REVOKE` → `CANNOT_MODIFY_SELF`. The rest (`ROLE_NOT_FOUND`, `LAST_ADMIN`) is decided by user-service.
Preview:
```json
{"action":"admin_assign_role","user":"Meera Iyer <meera@shopmcp.dev>","userStatus":"ACTIVE","currentRoles":["USER"],"change":"GRANT SUPPORT_AGENT","resultingRoles":["USER","SUPPORT_AGENT"],"effective":"At the user's next sign-in or session refresh (within 15 minutes)"}
```
Extra preview fields: `"warning":"ADMIN grants full control, including role management."` when granting `ADMIN`. `"noChange":true` when the user already has (GRANT) / doesn't have (REVOKE) the role, so the model can say so instead of asking for confirmation. `"userStatus":"DISABLED"` is shown as is (R11: allowed, takes effect if re‑enabled).
Success (gateway `200`):
```json
{"userId":"b7e2c9d4-1a3f-4b5c-8d6e-7f8a9b0c1d2e","user":"Meera Iyer <meera@shopmcp.dev>","roles":["USER","SUPPORT_AGENT"],"note":"The user gets the new access at their next sign-in or session refresh (within 15 minutes). To remove access immediately, disable the account."}
```
Errors: `USER_NOT_FOUND`, `ROLE_NOT_FOUND`, `ROLE_NOT_ASSIGNABLE`, `CANNOT_MODIFY_SELF`, `LAST_ADMIN`, `VALIDATION_FAILED`, `TOOL_FORBIDDEN`.

## 8. Optional: resources and prompts

Not needed by `mcp-chat-client` v1, but cheap to add, and they make the server nicer in Claude Desktop.

| Kind | URI / name | Content | Source |
|---|---|---|---|
| Resource | `shopmcp://policies/shipping` | Markdown: delivery times, carriers, free shipping above ₹499 (illustrative) | Static file `classpath:mcp/policies/shipping.md` |
| Resource | `shopmcp://policies/returns` | Return/cancel rules matching the order state machine | Static file |
| Prompt | `shop_assistant` | Same rules as the chat system prompt, minus user specifics | `ShopPrompts` |
| Prompt | `vendor_daily_check` | "Show my low‑stock products and pending shipments" | `ShopPrompts` |

```java
@Component
public class PolicyResources {
    @McpResource(uri = "shopmcp://policies/shipping", name = "Shipping policy", mimeType = "text/markdown")
    public Mono<ReadResourceResult> shipping() { ... }   // ⚠️ VERIFY @McpResource attributes for your version
}
```
Resources need a valid JWT too (same `/mcp` endpoint), but no role or permission check (they are public policy texts).

## 9. Implementation sketch (one tool)

```java
@Component
public class OrderTools {

    private final ToolGuard guard;
    private final GatewayClient gateway;
    private final RequestContextExtractor contexts;
    private final IdempotencyKeyFactory keys;
    private final ToolResultFormatter fmt;
    private final ToolErrorMapper errors;

    @McpTool(name = "checkout",
             description = "Place an order for everything in the cart, shipped to one of the user's saved addresses. "
                         + "Stock is reserved for 15 minutes ... only then call with confirm=true.",
             annotations = @McpTool.McpAnnotations(readOnlyHint = false, destructiveHint = true,
                                                   idempotentHint = true, openWorldHint = false))
    public Mono<CallToolResult> checkout(
            McpAsyncRequestContext mcp,                                   // injected, not in the schema
            @McpToolParam(description = "From list_my_addresses", required = true) String addressId,
            @McpToolParam(description = "Optional delivery note", required = false) String note,
            @McpToolParam(description = "true only after the user agreed", required = false) Boolean confirm) {

        return contexts.extract(mcp.transportContext())                   // Mono<ToolCallContext>
            .flatMap(ctx -> guard.check(ToolPolicy.CHECKOUT, ctx)         // ToolAccessRules requirement vs JWT roles/permissions -> TOOL_FORBIDDEN
                .then(guard.requireUuid("addressId", addressId))          // -> VALIDATION_FAILED
                .then(guard.requireConfirmation(ToolPolicy.CHECKOUT, confirm,
                        () -> previewCheckout(ctx, addressId)))           // -> CONFIRMATION_REQUIRED + preview
                .then(Mono.defer(() -> gateway.post("/api/v1/orders/checkout",
                        new CheckoutBody(addressId, note), OrderDto.class, ctx,
                        keys.forTool(ctx, "checkout", null))))
                .map(fmt::checkoutResult))
            .onErrorResume(e -> Mono.just(fmt.error(errors.map(e))));    // never throws to the SDK
    }
}
```

The access check always runs **first**, before input validation, previews or any gateway call, so a caller without access learns nothing about the target (not even whether an id exists). `ToolGuard` signals failures as `ToolRejectedException(ToolError)`, so they flow through the same `onErrorResume` as gateway errors. ⚠️ VERIFY `@McpTool.McpAnnotations` attribute names and that `Boolean` (nullable) parameters are emitted as optional in your Spring AI version.
