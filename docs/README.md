# ShopMCP Documentation Index

Read top‑to‑bottom the first time. After that, jump to the service you are building.

## 00 — Overview
| File | What it covers |
|---|---|
| [01-project-overview.md](00-overview/01-project-overview.md) | Vision, actors, features, scope, non‑goals |
| [02-system-architecture.md](00-overview/02-system-architecture.md) | Architecture diagram, service catalog, communication, key end‑to‑end flows |
| [03-tech-stack.md](00-overview/03-tech-stack.md) | Languages, frameworks, libraries, versions |
| [04-project-structure.md](00-overview/04-project-structure.md) | Repository layout, layered package structure, naming |

## 01 — Cross‑cutting (rules every service follows)
| File | What it covers |
|---|---|
| [01-api-conventions.md](01-cross-cutting/01-api-conventions.md) | URLs, versioning, headers, pagination, error format, IDs, money, dates |
| [02-authentication-authorization.md](01-cross-cutting/02-authentication-authorization.md) | Signup/signin, JWT, roles, permission matrix, chat authorization |
| [03-inter-service-communication.md](01-cross-cutting/03-inter-service-communication.md) | WebClient, internal API contract, timeouts, retries, circuit breakers |
| [04-database-strategy.md](01-cross-cutting/04-database-strategy.md) | Database‑per‑service, R2DBC + MySQL, Flyway, future migration |
| [05-error-codes.md](01-cross-cutting/05-error-codes.md) | Error code registry for all services |
| [06-logging-observability.md](01-cross-cutting/06-logging-observability.md) | Correlation IDs, structured logs, health, metrics, tracing |
| [07-roles-and-permissions.md](01-cross-cutting/07-roles-and-permissions.md) | RBAC: system roles, **admin‑defined custom roles**, permission catalog, rules, JWT claims |
| [08-auth-flow-walkthrough.md](01-cross-cutting/08-auth-flow-walkthrough.md) | **One chat message end to end**: the 8 authentication/authorization checkpoints, code for each, who is stopped where |

## Services
Each service folder contains the same five files:

| File | Content |
|---|---|
| `README.md` | Purpose, responsibilities, dependencies, configuration, package layout |
| `01-entities-and-er-diagram.md` | Tables, columns, constraints, indexes, Mermaid ER diagram, Flyway DDL |
| `02-class-diagram.md` | Controller / Service / Repository / Entity / DTO / Client class diagram |
| `03-api-endpoints.md` | Every endpoint: auth, request, validation, processing flow, response, errors, curl |
| `04-sequence-flows.md` | Mermaid sequence diagrams for every important flow |

| # | Service | Folder |
|---|---|---|
> Exceptions: **discovery-server** is a single README (no DB/endpoints). **api-gateway** has `01-routes-and-filters.md` and **mcp-server** has `01-tools-catalog.md` in place of the ER file (neither has a database).

| 02 | Discovery server (Eureka) | [02-discovery-server/](02-discovery-server/) |
| 03 | API gateway | [03-api-gateway/](03-api-gateway/) |
| 04 | User service | [04-user-service/](04-user-service/) |
| 05 | Vendor service | [05-vendor-service/](05-vendor-service/) |
| 06 | Product service | [06-product-service/](06-product-service/) |
| 07 | Inventory service | [07-inventory-service/](07-inventory-service/) |
| 08 | Cart service | [08-cart-service/](08-cart-service/) |
| 09 | Order service | [09-order-service/](09-order-service/) |
| 10 | Payment service (mock) | [10-payment-service/](10-payment-service/) |
| 11 | Notification service | [11-notification-service/](11-notification-service/) |
| 12 | MCP server | [12-mcp-server/](12-mcp-server/) |
| 13 | MCP chat client | [13-mcp-chat-client/](13-mcp-chat-client/) |

## 14 — Deployment · 15 — Roadmap · Prompts
| File | What it covers |
|---|---|
| [14-deployment/01-local-setup.md](14-deployment/01-local-setup.md) | Docker Compose (MySQL), env vars, startup order, smoke test |
| [15-roadmap/01-build-plan.md](15-roadmap/01-build-plan.md) | Phase‑by‑phase build order, definition of done, future work |
| [prompts/](prompts/) | Copy‑paste prompts to generate each service from these docs |
| [_templates/service-doc-template.md](_templates/service-doc-template.md) | Template used for every service folder |
