# cart-service

cart-service keeps the shopping cart of each user in ShopMCP. A cart stores only product ids and quantities. Each time you read the cart, it fills in the current name, price, image and stock from other services, so the customer never sees an old price. It runs on port **8085**.

## What it does

- **One cart per user.** The cart is created the first time the user adds a product. There is one line per product.
- **Add products.** Adding a product that is already in the cart increases its quantity.
- **Change and remove lines.** The user can set an exact quantity for a line, remove a line, or clear the whole cart.
- **Limits.** Each line can have 1 to 10 units. A cart can hold at most 50 different products.
- **Checks before adding.** Before a product is added (or a quantity goes up), cart-service checks that the product exists, that it can be bought, and that there is enough stock right now.
- **Live cart view.** When the cart is read, each line gets the current name, SKU, image, unit price, line total and stock. The cart shows a subtotal and the total number of units.
- **Line issues.** A line that has a problem gets an issue label: `OUT_OF_STOCK`, `QUANTITY_EXCEEDS_STOCK` (the user wants more than is left), `NOT_PURCHASABLE` (product inactive or store suspended) or `PRODUCT_REMOVED` (product no longer exists). Lines with issues are not counted in the subtotal, and `hasIssues` is `true`.
- **No stock is held.** The cart never reserves stock. Stock is reserved only at checkout, by order-service. The stock shown in the cart is only a hint.
- **Checkout support.** order-service reads the raw cart at checkout and clears it after the order is placed.

## Who can call it

- All requests come through the api-gateway at `http://localhost:8080`. Do not call port 8085 from a client.
- The gateway checks the Firebase ID token (the login token from Firebase Authentication), checks the session, and applies the access rules. Then it tells cart-service who the caller is with `X-User-*` headers (user id, email, name, roles and permissions). cart-service trusts these headers and does not check the token again.
- Every `/api/cart` endpoint needs the `cart:manage:own` permission. Every signed-up user (role `USER`) has it.
- The cart always belongs to the caller. There is no way to read or change another user's cart through the gateway. Without a user id you get `401`.

## Endpoints

All paths below are called through the gateway, for example `http://localhost:8080/api/cart`.

### My cart

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| GET | `/api/cart` | `cart:manage:own` (own cart) | Returns the cart with live product data and stock. Returns an empty cart if the user has none yet. |
| POST | `/api/cart/items` | `cart:manage:own` (own cart) | Adds `quantity` (1 to 10) units of `productId`. Creates the cart if needed. Returns the updated cart. |
| PATCH | `/api/cart/items/{productId}` | `cart:manage:own` (own cart) | Sets the line to an exact `quantity` (1 to 10). Returns the updated cart. |
| DELETE | `/api/cart/items/{productId}` | `cart:manage:own` (own cart) | Removes one product from the cart. Returns `204`. |
| DELETE | `/api/cart` | `cart:manage:own` (own cart) | Deletes the whole cart. Returns `204`, also when there was no cart. |

Things to know:

- Add and update return `200` with the full cart, the same shape as `GET /api/cart`.
- Errors when adding or updating:
  - `400 VALIDATION_FAILED`: `productId` is not a UUID, or `quantity` is outside 1 to 10.
  - `400 MAX_QUANTITY_EXCEEDED`: the quantity already in the cart plus the new quantity is more than 10.
  - `404 PRODUCT_NOT_FOUND`: the product does not exist.
  - `404 CART_ITEM_NOT_FOUND`: you update or remove a product that is not in the cart.
  - `409 PRODUCT_NOT_PURCHASABLE`: the product is inactive or its store is suspended.
  - `409 CART_LIMIT_REACHED`: the cart already has 50 different products.
  - `409 INSUFFICIENT_STOCK`: there is not enough stock for the requested total.
- Lowering a quantity does not call other services. Only adding and raising a quantity run the product and stock checks.
- If product-service is down or too slow, reading the cart, adding and raising a quantity fail with `503 DOWNSTREAM_UNAVAILABLE` or `504 DOWNSTREAM_TIMEOUT`. The cart cannot be priced without it.

## Internal endpoints

These endpoints are for other services only. They are not reachable through the gateway (the gateway answers `404` for every `/internal/**` path) and they are not in Swagger.

| Method | Path | Called by | What it does |
|---|---|---|---|
| GET | `/internal/carts/{userId}` | order-service | Returns the raw cart of a user: the user id and the lines (product id, quantity and when it was added), without prices or stock. Returns empty lines when the user has no cart. |
| DELETE | `/internal/carts/{userId}` | order-service | Deletes a user's cart after checkout. Returns `204`. Safe to call more than once. |

## Scheduled jobs

None.

## Data it stores

Firestore, in cart-service's own Firebase project.

| Collection | What it holds |
|---|---|
| `carts` | One document per user (the document id is the user id). It holds the cart lines (product id, quantity, times) and the cart's created and updated times. Prices are not stored. |

## Other services it talks to

- **product-service** (`/internal/products/batch`): gets the current name, SKU, price, image and the `purchasable` flag of the products. This service is **required**. If it is down or too slow, you get `503` or `504`.
- **inventory-service** (`/internal/inventory/availability`): gets the current stock. This service is **optional**:
  - When reading the cart, the cart is still shown (a degraded view): `availableQuantity` and `inStock` are `null` and no stock issues are shown.
  - When adding or raising a quantity, the stock check is skipped and a warning is logged. Stock is checked again at checkout.
- Each call has a timeout of 2 seconds.

## Configuration

- The config file is `src/main/resources/application.yml`. It holds literal values (no `${...}` placeholders).
- You can override any property with an environment variable, using Spring relaxed binding: upper case, dots become `_`, dashes are removed. Example: `shopmcp.firebase.emulator-host` becomes `SHOPMCP_FIREBASE_EMULATORHOST`.
- The service binds to `127.0.0.1`, so only the gateway and other services on the same machine can reach it. When you deploy in containers, set `SERVER_ADDRESS=0.0.0.0` inside a private network, and never expose port 8085 to the outside. Only the gateway port (8080) should be public.

| Setting | Env variable | What it is |
|---|---|---|
| `server.port` | `SERVER_PORT` | HTTP port, `8085`. |
| `server.address` | `SERVER_ADDRESS` | Bind address, `127.0.0.1` by default. |
| `shopmcp.firebase.project-id` | `SHOPMCP_FIREBASE_PROJECTID` | The Firebase project of cart-service. |
| `shopmcp.firebase.credentials-path` | `SHOPMCP_FIREBASE_CREDENTIALSPATH` | Path to the Firebase service account key file. |
| `shopmcp.firebase.emulator-host` | `SHOPMCP_FIREBASE_EMULATORHOST` | Not set by default. Set it (for example `127.0.0.1:9180`) to use the Firestore emulator instead of real Firestore. |
| `shopmcp.services.product-service` | `SHOPMCP_SERVICES_PRODUCTSERVICE` | Base URL of product-service, `http://localhost:8083`. |
| `shopmcp.services.inventory-service` | `SHOPMCP_SERVICES_INVENTORYSERVICE` | Base URL of inventory-service, `http://localhost:8084`. |
| `shopmcp.cart.max-lines` | `SHOPMCP_CART_MAXLINES` | Maximum different products in one cart, `50`. |
| `shopmcp.cart.max-quantity-per-line` | `SHOPMCP_CART_MAXQUANTITYPERLINE` | Maximum units per line, `10`. Request validation also stops at 10, so a higher value has no effect. |
| `shopmcp.cart.downstream-timeout` | `SHOPMCP_CART_DOWNSTREAMTIMEOUT` | Timeout for calls to product-service and inventory-service, `2s`. |

Warning: `application.yml` contains real secrets (Firebase settings). Do not commit it, and do not paste its values into issues or chats.

## Run and test

From the repository root:

```bash
./mvnw -pl cart-service -am package
cd cart-service && java -jar target/cart-service-0.1.0-SNAPSHOT.jar
```

Tests need the Firestore emulator running:

```bash
FIRESTORE_EMULATOR_HOST=127.0.0.1:9180 ./mvnw -pl cart-service test
```

The API docs are in Swagger UI at the gateway: `http://localhost:8080/swagger-ui.html` (choose `cart-service` in the list).

## More detail

- [Service overview](../docs/08-cart-service/README.md)
- [Entities and ER diagram](../docs/08-cart-service/01-entities-and-er-diagram.md)
- [Class diagram](../docs/08-cart-service/02-class-diagram.md)
- [API endpoints (full reference)](../docs/08-cart-service/03-api-endpoints.md)
- [Sequence flows](../docs/08-cart-service/04-sequence-flows.md)
- [Roles and permissions](../docs/01-cross-cutting/07-roles-and-permissions.md)
- [Gateway trust model](../docs/01-cross-cutting/02-authentication-authorization.md#54-gateway-trust-model)
