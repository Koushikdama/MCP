# Prompts — Generate ShopMCP Service by Service

These prompts turn the documentation into code with an AI coding assistant (Claude Code, etc.), **one service per session**, in build‑plan order.

## How to use
1. Open a fresh session in the `MCP_PROJECT` folder.
2. Paste [00-master-context.md](00-master-context.md) first. It sets the rules for every session.
3. Paste the prompt for the service you're building (e.g. [02-user-service.md](02-user-service.md)).
4. Review the plan the assistant proposes **before** it writes code.
5. Run the service's tests and its part of the smoke test. Then move on.

| Order | Prompt | Builds |
|---|---|---|
| 0 | [00-master-context.md](00-master-context.md) | (context only, paste first every time) |
| 1 | [01-foundation.md](01-foundation.md) | Root POM, `shopmcp-common`, discovery-server, api-gateway, docker-compose |
| 2 | [02-user-service.md](02-user-service.md) | user-service |
| 3 | [03-vendor-and-notification.md](03-vendor-and-notification.md) | vendor-service, notification-service |
| 4 | [04-product-service.md](04-product-service.md) | product-service |
| 5 | [05-inventory-service.md](05-inventory-service.md) | inventory-service |
| 6 | [06-cart-service.md](06-cart-service.md) | cart-service |
| 7 | [07-payment-service.md](07-payment-service.md) | payment-service |
| 8 | [08-order-service.md](08-order-service.md) | order-service |
| 9 | [09-mcp-server.md](09-mcp-server.md) | mcp-server |
| 10 | [10-mcp-chat-client.md](10-mcp-chat-client.md) | mcp-chat-client |
| 11 | [11-review-and-harden.md](11-review-and-harden.md) | Cross‑service review, tests, docs sync |

> **Tip:** if the code needs to differ from the docs, update the docs in the same change. The docs are the contract other services rely on.
