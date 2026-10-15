# ShopMCP — Reactive Multi‑Vendor E‑Commerce Microservices with an MCP Chat Interface

ShopMCP is a multi‑vendor e‑commerce platform built as **reactive Spring Boot (WebFlux) microservices** using a classic **layered (Controller → Service → Repository)** structure, plus a **Model Context Protocol (MCP)** layer that lets people use the shop **by chatting** with an AI assistant:

- **Users** browse products, manage the cart, place and track orders.
- **Vendors** manage their own products, stock and the order items they must ship.
- **Admins** manage users, vendors, categories and all orders, and **create custom roles** (e.g. `SUPPORT_AGENT`) from a permission catalog to assign to staff.

> Chat is not a back door. The assistant can only do what the logged‑in user is allowed to do. A normal user asking *"show all users"* is refused; an admin gets the list.

## Start here

| I want to… | Read |
|---|---|
| Understand the product and scope | [docs/00-overview/01-project-overview.md](docs/00-overview/01-project-overview.md) |
| See the architecture | [docs/00-overview/02-system-architecture.md](docs/00-overview/02-system-architecture.md) |
| Know the stack & versions | [docs/00-overview/03-tech-stack.md](docs/00-overview/03-tech-stack.md) |
| Know the folder / package layout | [docs/00-overview/04-project-structure.md](docs/00-overview/04-project-structure.md) |
| Learn the rules every service follows | [docs/01-cross-cutting/](docs/01-cross-cutting/) |
| Build a specific service | `docs/<NN>-<service>/` — each has README, ER diagram, class diagram, endpoints, sequence flows |
| Run everything locally | [docs/14-deployment/01-local-setup.md](docs/14-deployment/01-local-setup.md) |
| Follow the build order | [docs/15-roadmap/01-build-plan.md](docs/15-roadmap/01-build-plan.md) |
| Get AI prompts to generate each service | [docs/prompts/](docs/prompts/) |

Full index: [docs/README.md](docs/README.md)

## Services at a glance

| Service | Port | Database | Responsibility |
|---|---|---|---|
| discovery-server | 8761 | — | Eureka service registry |
| api-gateway | 8080 | — | Single entry point, JWT validation, routing, rate limiting, blocks `/internal/**` |
| user-service | 8081 | `user_db` | Signup/signin, JWT issuing, profiles, addresses, roles & custom roles (RBAC), admin user management |
| vendor-service | 8082 | `vendor_db` | Vendor applications, approval, store profiles |
| product-service | 8083 | `product_db` | Catalog, categories, product images (GitHub) |
| inventory-service | 8084 | `inventory_db` | Stock levels, reservations, stock movements, low‑stock alerts |
| cart-service | 8085 | `cart_db` | Per‑user shopping cart |
| order-service | 8086 | `order_db` | Checkout, order lifecycle, vendor fulfilment, orchestration |
| payment-service | 8087 | `payment_db` | Mock payment processing & refunds |
| notification-service | 8088 | `notification_db` | In‑app notifications + (mock) email |
| mcp-server | 8090 | — | Exposes shop capabilities as MCP **tools** |
| mcp-chat-client | 8091 | `chat_db` | Separate Spring Boot app: chat API + LLM + MCP client |

All diagrams are written in **Mermaid**. They render on GitHub and in VS Code (install the *Markdown Preview Mermaid Support* extension).
