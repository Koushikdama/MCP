# inventory-service

inventory-service keeps the stock of every product in ShopMCP. It knows how many units are free to sell, holds stock for orders that are not paid yet, and records every stock change. It runs on port **8084**.

## What it does

- **One stock record per product.** Each product has an available quantity (free to sell), a reserved quantity (held for unpaid orders) and a low-stock threshold. The record is created by product-service when a vendor creates a product.
- **Stock views.** Vendors see the stock of their own store. Staff with `inventory:read` see the stock of every store.
- **Restock, adjust and threshold.** A vendor can add units (restock), set the available quantity to an exact number (adjust, for example after counting the shelf), and change the low-stock threshold.
- **Reservations.** A reservation is stock held for one order for a short time, so nobody else can buy it while the customer pays. order-service creates it at checkout. It is all-or-nothing: if one product does not have enough stock, nothing is reserved.
- **Commit and release.** After payment succeeds, order-service commits the reservation (the units are sold for good). If the order is cancelled or payment fails, order-service releases it (the units go back to available).
- **Stock returns.** When a paid (committed) order is cancelled, order-service sends the units back to stock.
- **Movement history.** Every change is saved as a stock movement (an audit record): initial stock, restock, adjustment, reserve, release, commit and return. Vendors and staff can read this history.
- **Low-stock alerts.** When available stock falls to the threshold or below, the vendor gets one notification (in-app and email) through notification-service. The next alert comes only after the stock went above the threshold again.
- **Expiry of forgotten reservations.** A background job releases reservations that order-service never committed or released.

## Who can call it

- All requests come through the api-gateway at `http://localhost:8080`. Do not call port 8084 from a client.
- The gateway checks the Firebase ID token (the login token from Firebase Authentication), checks the session, and applies the access rules. Then it tells inventory-service who the caller is with `X-User-*` headers (user id, email, name, roles and permissions). inventory-service trusts these headers and does not check the token again.
- All `/api/inventory` endpoints need a logged-in user. Without a user you get `401`.
- Permissions that matter here:
  - `store:manage` (an approved vendor): can read and change the stock of **their own store** only.
  - `inventory:read` (admin by default): can read the stock and history of **every store**, but cannot change it. If a caller has both permissions, reads cover every store.
- A vendor also needs an `APPROVED` vendor account in vendor-service. If not, the answer is `403 VENDOR_NOT_ACTIVE`.
- A vendor who asks for a product of another store gets `404 INVENTORY_NOT_FOUND`, not `403`.

## Endpoints

All paths below are called through the gateway, for example `http://localhost:8080/api/inventory`.

### Reading stock

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| GET | `/api/inventory` | `inventory:read` (all stores) or `store:manage` (own store) | Lists stock records, one page at a time. |
| GET | `/api/inventory/{productId}` | `inventory:read` (all stores) or `store:manage` (own store) | Returns the stock of one product: available, reserved, threshold, a `lowStock` flag and the last update time. |
| GET | `/api/inventory/{productId}/movements` | `inventory:read` (all stores) or `store:manage` (own store) | Returns the movement history of one product, newest first. |

Things to know:

- List parameters:
  - `lowStockOnly` (`true`/`false`, default `false`): only products at or below their threshold.
  - `vendorId`: filter by store. It works only for `inventory:read` callers. A vendor always sees only their own store.
  - `page` (default `0`), `size` (default `20`, max `100`).
  - `sort`: `updatedAt`, `availableQuantity` or `createdAt`, with optional `,asc` or `,desc`. Default is `updatedAt,desc`.
- Movement parameters:
  - `type`: one of `INITIAL`, `RESTOCK`, `ADJUSTMENT`, `RESERVE`, `RELEASE`, `COMMIT`, `RETURN`.
  - `from`, `to`: time range as ISO-8601 instants, for example `2026-01-31T10:00:00Z`. `from` must not be after `to`.
  - `page`, `size` as above. `sort` can only be `createdAt,desc` (any other value gives `400`).

### Changing stock

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| POST | `/api/inventory/{productId}/restock` | `store:manage` (own store) | Adds `quantity` units (1 to 100,000) to available stock, with an optional `note`. |
| PUT | `/api/inventory/{productId}/adjust` | `store:manage` (own store) | Sets the available quantity to an exact number `availableQuantity` (0 to 1,000,000). A `reason` (3 to 255 characters) is required. |
| PATCH | `/api/inventory/{productId}/threshold` | `store:manage` (own store) | Sets `lowStockThreshold` (0 to 10,000). |

Things to know:

- All three return the updated stock record.
- A restock that would make available stock larger than 1,000,000 gives `400 INVALID_STOCK_ADJUSTMENT`.
- An adjust to the same number that is already there gives `400 INVALID_STOCK_ADJUSTMENT` (nothing to change).
- Adjust changes only the available quantity. Reserved stock is not touched.
- After a change, a low-stock alert may be sent to the vendor (see "What it does").

## Internal endpoints

These endpoints are for other services only. They are not reachable through the gateway (the gateway answers `404` for every `/internal/**` path) and they are not in Swagger. The optional `X-User-Id` header is only saved in the movement history as "who did it".

| Method | Path | Called by | What it does |
|---|---|---|---|
| POST | `/internal/inventory` | product-service | Creates the stock record of a new product (`productId`, `vendorId`, `initialQuantity`, optional `lowStockThreshold`, default 5). Returns `201`, or `409 INVENTORY_ALREADY_EXISTS` if the product already has one. |
| POST | `/internal/inventory/availability` | product-service, cart-service | Takes up to 100 product ids and returns, for each known product, the available quantity and an `inStock` flag. |
| POST | `/internal/inventory/reservations` | order-service | Reserves stock for one order (`orderId`, up to 50 items of 1 to 1,000 units, optional `ttlMinutes` 1 to 60, default 15). Returns `201` for a new reservation, or `200` with the same reservation if this order already has one. Not enough stock gives `409 INSUFFICIENT_STOCK` with the list of short items, and nothing is reserved. |
| POST | `/internal/inventory/reservations/{reservationId}/commit` | order-service | Marks the reservation as sold after payment. Committing twice is safe. A released or expired reservation gives `409 RESERVATION_NOT_ACTIVE`. |
| POST | `/internal/inventory/reservations/{reservationId}/release` | order-service | Gives the reserved units back to available stock. Releasing twice is safe. A committed reservation gives `409 RESERVATION_NOT_ACTIVE` (use returns instead). |
| POST | `/internal/inventory/returns` | order-service | Puts units of a cancelled, already committed order back into stock. Only for products and quantities that were in the order's reservation. Lines that were already returned are skipped, so a retry is safe. |

## Scheduled jobs

**Reservation expiry job.** Every 60 seconds (first run 30 seconds after start-up) it looks for reservations that are still `RESERVED` and whose expiry time passed more than 5 minutes ago. It handles up to 100 of them per run. For each one it gives the units back to available stock and marks the reservation `EXPIRED`.

Why: order-service normally releases unpaid reservations itself. This job is a safety net, so stock is never blocked forever when order-service misses a release. You can turn it off with `SHOPMCP_INVENTORY_EXPIRY_ENABLED=false`.

## Data it stores

Firestore, in inventory-service's own Firebase project.

| Collection | What it holds |
|---|---|
| `inventory_items` | One document per product: store, available quantity, reserved quantity, low-stock threshold, low-stock flags and times. |
| `stock_reservations` | One document per order: reservation id, status (`RESERVED`, `COMMITTED`, `RELEASED`, `EXPIRED`), items and expiry time. |
| `stock_movements` | The movement history: one document per stock change, with type, quantity changes, reference (order, reservation, product or manual change), note and who did it. |

Stock changes run in Firestore transactions, so two orders cannot take the same units. Firestore indexes are in `src/main/resources/firestore.indexes.json`.

## Other services it talks to

- **vendor-service** (`/internal/vendors/by-user/{userId}`): finds the caller's store and checks that it is `APPROVED`. The answer is cached for 60 seconds. This call is made only for vendors (`store:manage`), not for `inventory:read` readers. If vendor-service is down, vendor requests fail with `503`/`504`; staff reads still work.
- **notification-service** (`/internal/notifications`): sends low-stock alerts. This is "fire and forget": if notification-service is down, the alert is lost and a warning is logged, but the stock change still succeeds.

## Configuration

- The config file is `src/main/resources/application.yml`. It holds literal values (no `${...}` placeholders).
- You can override any property with an environment variable, using Spring relaxed binding: upper case, dots become `_`, dashes are removed. Example: `shopmcp.firebase.emulator-host` becomes `SHOPMCP_FIREBASE_EMULATORHOST`.
- The service binds to `127.0.0.1`, so only the gateway and other services on the same machine can reach it. When you deploy in containers, set `SERVER_ADDRESS=0.0.0.0` inside a private network, and never expose port 8084 to the outside. Only the gateway port (8080) should be public.

| Setting | Env variable | What it is |
|---|---|---|
| `server.port` | `SERVER_PORT` | HTTP port, `8084`. |
| `server.address` | `SERVER_ADDRESS` | Bind address, `127.0.0.1` by default. |
| `shopmcp.firebase.project-id` | `SHOPMCP_FIREBASE_PROJECTID` | The Firebase project of inventory-service. |
| `shopmcp.firebase.credentials-path` | `SHOPMCP_FIREBASE_CREDENTIALSPATH` | Path to the Firebase service account key file. |
| `shopmcp.firebase.emulator-host` | `SHOPMCP_FIREBASE_EMULATORHOST` | Not set by default. Set it (for example `127.0.0.1:9180`) to use the Firestore emulator instead of real Firestore. |
| `shopmcp.services.vendor-service` | `SHOPMCP_SERVICES_VENDORSERVICE` | Base URL of vendor-service, `http://localhost:8082`. |
| `shopmcp.services.notification-service` | `SHOPMCP_SERVICES_NOTIFICATIONSERVICE` | Base URL of notification-service, `http://localhost:8088`. |
| `shopmcp.inventory.max-stock-per-product` | `SHOPMCP_INVENTORY_MAXSTOCKPERPRODUCT` | Highest available stock a restock may reach, `1000000`. |
| `shopmcp.inventory.default-low-stock-threshold` | `SHOPMCP_INVENTORY_DEFAULTLOWSTOCKTHRESHOLD` | Threshold used when a new record does not send one, `5`. |
| `shopmcp.inventory.reservation.default-ttl-minutes` | `SHOPMCP_INVENTORY_RESERVATION_DEFAULTTTLMINUTES` | How long a reservation lives when the caller does not say, `15`. |
| `shopmcp.inventory.expiry.enabled` | `SHOPMCP_INVENTORY_EXPIRY_ENABLED` | Turns the expiry job on or off, `true`. |
| `shopmcp.inventory.expiry.fixed-delay` | `SHOPMCP_INVENTORY_EXPIRY_FIXEDDELAY` | Pause between job runs, `60s`. |
| `shopmcp.inventory.expiry.grace-period` | `SHOPMCP_INVENTORY_EXPIRY_GRACEPERIOD` | Extra time after expiry before the job acts, `5m`. |
| `shopmcp.inventory.expiry.batch-size` | `SHOPMCP_INVENTORY_EXPIRY_BATCHSIZE` | Maximum reservations per run, `100`. |
| `shopmcp.inventory.vendor-cache.ttl` | `SHOPMCP_INVENTORY_VENDORCACHE_TTL` | How long the vendor lookup is cached, `60s`. |

Warning: `application.yml` contains real secrets (Firebase settings). Do not commit it, and do not paste its values into issues or chats.

## Run and test

From the repository root:

```bash
./mvnw -pl inventory-service -am package
cd inventory-service && java -jar target/inventory-service-0.1.0-SNAPSHOT.jar
```

Tests need the Firestore emulator running:

```bash
FIRESTORE_EMULATOR_HOST=127.0.0.1:9180 ./mvnw -pl inventory-service test
```

The API docs are in Swagger UI at the gateway: `http://localhost:8080/swagger-ui.html` (choose `inventory-service` in the list).

## More detail

- [Service overview](../docs/07-inventory-service/README.md)
- [Entities and ER diagram](../docs/07-inventory-service/01-entities-and-er-diagram.md)
- [Class diagram](../docs/07-inventory-service/02-class-diagram.md)
- [API endpoints (full reference)](../docs/07-inventory-service/03-api-endpoints.md)
- [Sequence flows](../docs/07-inventory-service/04-sequence-flows.md)
- [Roles and permissions](../docs/01-cross-cutting/07-roles-and-permissions.md)
- [Gateway trust model](../docs/01-cross-cutting/02-authentication-authorization.md#54-gateway-trust-model)
