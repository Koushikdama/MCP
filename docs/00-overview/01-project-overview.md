# 01 — Project Overview

## 1. Vision

Build a **multi‑vendor online marketplace** where:

1. Customers shop through a normal REST API **or by chatting** with an AI assistant.
2. Independent vendors sell their own products and fulfil their own order items.
3. Admins run the platform.

The chat assistant uses the **Model Context Protocol (MCP)**. Shop capabilities ("search products", "add to cart", "list users") are exposed as MCP **tools**. An LLM chooses which tool to call, and the tool calls the real microservices **as the logged‑in user**, so every role and ownership rule still applies.

## 2. Actors & roles

| Actor | Role in JWT | How they get it | What they can do |
|---|---|---|---|
| Guest | — (no token) | — | Browse categories and products, sign up, sign in |
| Customer | `USER` | Signup (always `USER`) | Manage profile and addresses, cart, checkout, pay, view and cancel **own** orders, notifications, chat |
| Vendor | `USER` + `VENDOR` | Apply via vendor‑service → admin approves | Everything a customer can, plus manage **own** products, images and stock, view and ship **own** order items |
| Admin | `USER` + `ADMIN` | Seeded at startup or promoted by another admin | Every staff permission + **create custom roles and assign roles to users** (`roles:manage`) |
| Staff (custom role) | `USER` + e.g. `SUPPORT_AGENT` | Admin creates the role and assigns it | Only the admin actions whose **permissions** the role holds (e.g. view orders but not cancel them) |
| System | — (private network, no token) | Service‑to‑service | Internal calls between services (`/internal/**`), reachable only from the gateway and other services |

Roles are **additive**. A vendor is still a user who can buy things. There are no separate admin URLs: staff and customers call the same endpoints (`GET /api/orders`), and the **api-gateway's rule table** checks **permissions** (`orders:read`, `vendors:manage`, …) per endpoint. Services then scope the data (with `orders:read` every order, otherwise your own). `ADMIN` holds all staff permissions, and custom roles hold a subset. See [07-roles-and-permissions.md](../01-cross-cutting/07-roles-and-permissions.md).

## 3. Feature list

### 3.1 Identity (user‑service)
- Sign up with email + password, sign in, refresh token, sign out. In this build these are served by the **api-gateway** (`/api/auth/*`), which also offers an OAuth2 authorization‑code + PKCE login (`/oauth2/*`) for ShopMCP's web and mobile apps; Firebase Authentication checks the password and issues the tokens.
- Account lockout after 5 failed sign‑ins (15 minutes).
- View and update profile, change password, manage up to 5 shipping addresses.
- Admin: list and search users, view a user, enable/disable a user.
- **Custom roles (RBAC):** an admin creates roles (e.g. `SUPPORT_AGENT`, `CATALOG_MANAGER`) from a fixed permission catalog, edits their permissions, deletes unused roles, and grants/revokes `ADMIN` or custom roles on existing users. Every change is audited and takes effect at the user's next token refresh.

### 3.2 Vendors (vendor‑service)
- A user applies to become a vendor (store name, description, GSTIN, contact).
- Admin approves or rejects. On approval the user gets the `VENDOR` role.
- The vendor updates their store profile. Admin can suspend or reactivate a vendor.
- Public store page (store name, description, rating placeholder).

### 3.3 Catalog (product‑service)
- Categories (two levels: parent → child). Only admins manage them.
- Products belong to one vendor and one category. Vendors create, update and deactivate **their own** products; admins can manage any product.
- Product images are uploaded to a **GitHub repository** (temporary storage) through the GitHub Contents API.
- Public search: keyword, category, price range, vendor; paginated and sortable. Each result shows `inStock` (fetched from inventory‑service for the page). Filtering *by* stock needs an event‑fed copy of stock data, which is planned for when Kafka arrives.

### 3.4 Inventory (inventory‑service)
- One inventory record per product: `available`, `reserved`, low‑stock threshold.
- **Reservations**: stock is held at checkout, committed on payment success, released on failure, cancellation or timeout.
- Every change is written to a **stock movement** audit log.
- Low‑stock notification to the vendor.

### 3.5 Cart (cart‑service)
- One cart per user. Add, update quantity, remove, clear.
- The cart stores only `productId + quantity`. Prices, names and images are fetched **live** from product‑service when the cart is read, so prices are never stale.

### 3.6 Orders (order‑service)
- Checkout from the cart with an `Idempotency-Key` header, so double‑clicks create one order.
- Order‑service **orchestrates** inventory reservation, payment and cart clearing, with compensation steps if something fails.
- Order lifecycle: `PENDING_PAYMENT → CONFIRMED → PARTIALLY_SHIPPED → SHIPPED → DELIVERED` (plus `CANCELLED` and `PAYMENT_FAILED`).
- Vendors see and ship **only their own items**. When all items are shipped, the order becomes `SHIPPED`.
- Unpaid orders expire after 15 minutes and their stock is released.

### 3.7 Payments (payment‑service, mock)
- Charge and refund with simulated results (card token `tok_fail` → declined, `tok_slow` → delay).
- Idempotent by key; full payment history per order.

### 3.8 Notifications (notification‑service)
- In‑app notifications (list, unread count, mark read).
- Email channel is a **mock** that only logs for now; SMTP is planned for later.
- Triggered by order, vendor and inventory events through internal REST calls.

### 3.9 Chat (mcp‑server + mcp‑chat‑client)
- The user signs in, then chats: *"find wireless earbuds under ₹2000"*, *"add the second one to my cart"*, *"place my order to my home address"*.
- An admin can ask *"show all users"*, *"approve vendor Acme Store"*, *"which orders are pending?"*, *"create a SUPPORT_AGENT role that can view users and orders and give it to Meera"*.
- Staff with a custom role get only the matching admin tools. A `SUPPORT_AGENT` can ask "show all users" but not "disable this user".
- A normal user asking for admin data gets a polite refusal. The refusal is enforced in **code at three layers**, never just by the prompt.
- Destructive actions (checkout, pay, cancel, approve) need explicit confirmation in the conversation.
- Conversation history is stored per user.

## 4. Scope decisions (current phase)

| Topic | Decision now | Later |
|---|---|---|
| Web stack | Spring WebFlux (reactive), layered MVC‑style packages | — |
| Database | **MySQL 8.4** via **R2DBC**, one database per service | Migrate a service to PostgreSQL/MongoDB by replacing its repository layer |
| Service‑to‑service | **Synchronous WebClient** (no Kafka) | Kafka for events (outbox pattern) |
| Auth | Email/password signup and signin, JWT (RS256) issued by user‑service. **Built:** signup, signin and OAuth2 + PKCE served by the api-gateway; Firebase Auth issues the ID tokens; user-service creates accounts and sets claims | External OAuth2/OIDC IdP (Keycloak or Auth0), social login. JWKS‑based validation makes this a config swap |
| Images | GitHub repo via Contents API | S3 / Cloudinary (only the `ImageStorageClient` implementation changes) |
| Payments | Mock | Razorpay / Stripe |
| Email | Logged only | SMTP / SES |
| Frontend | None. REST + chat client API (Postman / curl) | React app |

## 5. Non‑goals (for now)
Vendor payouts and settlements, product reviews, coupons, multi‑currency (everything is **INR**), multiple warehouses, tax calculation (prices are tax‑inclusive), search engine (MySQL `LIKE` / full‑text is enough).

## 6. Glossary
| Term | Meaning |
|---|---|
| MCP | Model Context Protocol, an open protocol that lets an AI application discover and call **tools** exposed by a server |
| MCP server | Our Spring Boot app that exposes shop tools over MCP (Streamable HTTP) |
| MCP client / host | Our chat Spring Boot app. It connects to the MCP server and lets the LLM call tools |
| Reservation | Stock temporarily held for an unpaid order |
| Orchestration | One service (order‑service) drives a multi‑step process and runs compensations on failure |
| BOLA | Broken Object Level Authorization: accessing someone else's resource by changing an ID. Prevented by ownership checks on every endpoint |
| Internal endpoint | `/internal/**`, called only by other services and never routed by the gateway |
