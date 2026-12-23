# order-service

order-service turns a customer's cart into an order, takes the payment, and tracks the order until it is delivered or cancelled. It is the "conductor" of a purchase: it calls the cart, user, product, inventory, payment, vendor and notification services in the right order, and undoes earlier steps when a later step fails. It runs on port 8086.

## What it does

- **Checkout.** Creates an order from the caller's cart. It copies the product names, current prices and the chosen shipping address into the order, so later changes to products or addresses do not change the order. It then asks inventory-service to hold (reserve) the stock for 15 minutes and empties the cart.
- **Prices and shipping.** The total is the sum of all lines plus a shipping fee. Shipping is free when the subtotal is 499.00 or more, otherwise it is 49.00. The currency is INR.
- **Order number.** Every order gets a readable number like `ORD-20261014-7KQ2M9` (date + 6 random characters).
- **Payment.** Charges the order total through payment-service with a card token or a UPI id. On success, it tells inventory-service to make the stock hold permanent (commit) and the order becomes `CONFIRMED`. On a decline, the order becomes `PAYMENT_FAILED` and the customer can try again before the payment window closes.
- **Payment window.** An unpaid order must be paid within 15 minutes. After that a background job cancels it and gives the stock back.
- **One payment at a time.** While one pay request is running, the order is locked for up to 30 seconds. A second pay request or a cancel in that time gets `409`.
- **Idempotency for checkout and pay.** Idempotency key: a unique value the client sends so a retried request is not processed twice. If the client sends the same key and the same body again, the service returns the first answer again (with the header `Idempotency-Replayed: true`) instead of creating a second order or charging twice. Keys are kept for 24 hours.
- **Cancel.** A customer can cancel their own unpaid order (the stock hold is released), or their own confirmed order if nothing has shipped yet (the money is refunded and the stock is returned). Staff with `orders:manage` can cancel any order and must give a reason.
- **Compensation.** Compensation: undoing earlier steps when a later step fails. Examples: if stock cannot be reserved, the new order is cancelled; if the stock hold expired while the customer was paying, the payment is refunded and the order is cancelled; if a refund fails during a cancel, the order lines are restored and the order stays `CONFIRMED`.
- **Fulfilments.** A fulfilment is one order line that a shop must ship. Its id is the same as the order item id. Fulfilments exist only for paid orders. A shop owner sees and ships only the lines of their own shop. Staff with `orders:read` see the lines of every shop.
- **Shipping and delivery.** A shop owner ships a line with a carrier name and tracking number. When every non-cancelled line is shipped the order becomes `SHIPPED`, otherwise `PARTIALLY_SHIPPED`. Staff with `orders:manage` then mark the whole order `DELIVERED`.
- **History.** Every status change is saved in the order's status history with who did it (user, vendor, admin or system) and why.
- **Notifications.** It sends notifications for: order placed, order confirmed (to the customer and to each shop in the order), payment failed, order cancelled, item shipped and order delivered. A failed notification never fails the business request.

### Order statuses

| Status | Meaning | Can move to |
|---|---|---|
| `PENDING_PAYMENT` | Order created, stock held, waiting for payment | `CONFIRMED`, `PAYMENT_FAILED`, `CANCELLED` |
| `PAYMENT_FAILED` | Last payment attempt was declined; the customer can try again | `CONFIRMED`, `PAYMENT_FAILED` (another decline), `CANCELLED` |
| `CONFIRMED` | Paid; shops can ship | `PARTIALLY_SHIPPED`, `SHIPPED`, `CANCELLED` (only if nothing shipped) |
| `PARTIALLY_SHIPPED` | Some lines shipped, some still pending | `SHIPPED` |
| `SHIPPED` | Every non-cancelled line shipped | `DELIVERED` |
| `DELIVERED` | Staff marked the order delivered | (final) |
| `CANCELLED` | Cancelled by the customer, staff or the system | (final) |

Each order line also has its own status: `PENDING`, `SHIPPED`, `DELIVERED` or `CANCELLED`.

## Who can call it

- Clients call the service only through the api-gateway at `http://localhost:8080`, with a Firebase ID token in the `Authorization: Bearer ...` header.
- The gateway checks the token and the session, checks the access rules, and then sends the caller to this service in the headers `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions`. This service does no token check. It trusts these headers. A request without `X-User-Id` gets `401`.
- Permissions that matter here:
  - `orders:place:own`, `orders:read:own`, `orders:cancel:own`: a normal customer (role `USER`) checks out, pays, reads and cancels their own orders.
  - `orders:read`: staff (role `ADMIN`, or a custom role such as a support agent) can read every order and every shop's fulfilments, and see extra fields such as the buyer's user id.
  - `orders:manage`: staff can cancel any order and mark orders delivered.
  - `store:manage`: a shop owner (role `VENDOR`) can read and ship the fulfilments of their own shop. Their shop must be `APPROVED` in vendor-service, otherwise they get `403 VENDOR_NOT_ACTIVE`.
- Someone else's order or fulfilment is reported as `404`, never `403`, so the caller cannot tell that it exists.

## Endpoints

All paths are called through the gateway, for example `http://localhost:8080/api/orders`.

### Orders

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| POST | `/api/orders/checkout` | Customer (`orders:place:own`) | Creates an order from the caller's cart and holds the stock. Returns `201` and a `Location` header. |
| POST | `/api/orders/{orderId}/pay` | Customer (`orders:place:own`), own orders only | Pays for an unpaid order. Returns `200` with the confirmed order. |
| GET | `/api/orders` | Customer (`orders:read:own`) or staff (`orders:read`) | Lists orders, one page at a time. A customer sees only their own orders; staff see all orders. |
| GET | `/api/orders/{orderId}` | Customer (`orders:read:own`) or staff (`orders:read`) | Shows one order with its lines, address, payment summary and status history. |
| POST | `/api/orders/{orderId}/cancel` | Customer (`orders:cancel:own`) or staff (`orders:manage`) | Cancels an unpaid order, or refunds and cancels a confirmed order that has not shipped. |
| POST | `/api/orders/{orderId}/deliver` | Staff (`orders:manage`) | Moves a `SHIPPED` order to `DELIVERED`. |

Things to know:

- **Checkout body:** `addressId` (required, the id of one of the caller's saved addresses) and `note` (optional, up to 500 characters).
- **Pay body:** `method` is `CARD` or `UPI`. For `CARD` send `cardToken` (format `tok_...`). For `UPI` send `upiId` (for example `name@bank`). Payments are not real: payment-service uses a mock provider, so use its test tokens such as `tok_visa` (success), `tok_fail` (declined) or `tok_slow` (slow success). See [payment-service/README.md](../payment-service/README.md).
- **`Idempotency-Key` header is required** on checkout and pay. It must be a UUID. Missing: `400 IDEMPOTENCY_KEY_MISSING`. Same key with a different body: `422 IDEMPOTENCY_KEY_REUSED`. Same key while the first request is still running: `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`.
- **Which key to send on pay retries:** after `503` or `504` the result is unknown (the charge may have worked), so retry with the **same** key; the service will not charge twice. After `402 PAYMENT_DECLINED`, use a **new** key for the next attempt.
- **Common errors:** `402 PAYMENT_DECLINED` (card or UPI declined), `409 CART_EMPTY`, `409 PRODUCT_NOT_PURCHASABLE`, `409 INSUFFICIENT_STOCK` (the order is created and then cancelled), `409 ORDER_EXPIRED` (payment window closed), `409 INVALID_ORDER_STATE` (wrong status, or a payment is already running), `404 ADDRESS_NOT_FOUND`, `404 ORDER_NOT_FOUND`.
- **List filters:** `status`, `page` (from 0), `size` (1 to 100, default 20), `sort` (`createdAt` or `totalAmount`, optional `,asc` or `,desc`; default `createdAt,desc`). Staff with `orders:read` can also filter by `userId`, `vendorId`, `from` and `to` (ISO-8601 times, `from` before `to`). A customer who sends those staff filters gets `400`.
- **Cancel body:** optional `reason` (up to 255 characters). For staff with `orders:manage` the reason is required and must be at least 5 characters.
- A cancel is refused with `409` when the order has shipped (fully or partly), is delivered or already cancelled, or a payment is running.

### Fulfilments

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| GET | `/api/fulfilments` | Shop owner (`store:manage`) or staff (`orders:read`) | Lists order lines of paid orders, newest first. A shop owner sees only their own shop's lines. |
| GET | `/api/fulfilments/{fulfilmentId}` | Shop owner (`store:manage`) or staff (`orders:read`) | Shows one order line with the shipping address. |
| POST | `/api/fulfilments/{fulfilmentId}/ship` | Shop owner (`store:manage`), own shop only | Marks a pending line as shipped and updates the order status. |

Things to know:

- **List filters:** `orderId`, `status` (`PENDING`, `SHIPPED`, `DELIVERED`, `CANCELLED`), `from`, `to` (order placement time), `page`, `size` (1 to 100, default 20). Only staff with `orders:read` may use `vendorId`; a shop owner who sends it gets `400`.
- **Ship body:** `carrier` (required, up to 50 characters) and `trackingNumber` (required, 5 to 50 characters, letters, digits and `-`).
- Shipping works only when the order is `CONFIRMED` or `PARTIALLY_SHIPPED` and the line is `PENDING`. Otherwise `409 INVALID_ORDER_STATE`.
- A shop owner never sees the buyer's user id, the order total, other shops' lines or payment data.

## Internal endpoints

None. No other service calls order-service. (The gateway returns `404` for any `/internal/**` path anyway.)

## Scheduled jobs

| Job | How often | What it does and why |
|---|---|---|
| `OrderExpiryJob` | Every 60 seconds (first run 30 seconds after start) | Finds unpaid orders (`PENDING_PAYMENT` or `PAYMENT_FAILED`) whose 15-minute payment window has passed, up to 100 per run. For each one it releases the stock hold and cancels the order with reason `PAYMENT_TIMEOUT`, then notifies the customer. It skips orders where a payment is running. If money was already taken but the order was never confirmed (for example inventory was down), it tries to confirm the order, or refunds and cancels it if the stock hold is gone. Why: so stock is not blocked by orders nobody pays for, and no customer is charged for an order that never completes. |
| `IdempotencyCleanupJob` | Every hour, at minute 0 | Deletes idempotency records older than 24 hours, 1000 at a time. Why: the stored answers are only needed for retries, so old ones are removed to keep the collection small. |

Both jobs run only when `shopmcp.scheduling.enabled` is `true` (the default).

## Data it stores

Firestore, in order-service's own Firebase project.

| Collection | What it holds |
|---|---|
| `orders` | One document per order: lines, prices, shipping address copy, payment summary, status, status history, timestamps. This is the source of truth. |
| `fulfilments` | One document per line of a paid order, kept in step with `orders`. Used to list, filter and find order lines for shops and staff. |
| `uniq_order_numbers` | One document per order number, so two orders can never get the same number. |
| `idempotency_records` | The saved result of each checkout and pay request, by user and `Idempotency-Key`. Kept 24 hours. |

## Other services it talks to

All calls go directly to the other service's `/internal/...` path, with timeouts, retries on temporary errors and a circuit breaker (it stops calling a service that keeps failing, for a short time).

- **cart-service:** reads the cart at checkout, then empties it. If emptying fails, it only logs a warning; the order still succeeds.
- **user-service:** reads the chosen shipping address. Not found gives `404 ADDRESS_NOT_FOUND`.
- **product-service:** reads current product data for the cart lines. A missing or unbuyable product gives `409 PRODUCT_NOT_PURCHASABLE`.
- **inventory-service:** reserves stock at checkout, commits it after payment, releases it on cancel or expiry, and returns stock after a refund. If the reservation fails because inventory is down, the new order is cancelled and the caller gets `503` or `504`. If returning stock after a refund fails, it logs an error and the cancel still finishes (the money is already back).
- **payment-service:** charges the order (5-second timeout, no automatic retry) and refunds it. A refund failure during a cancel leaves the order `CONFIRMED` and returns `503` or `504`, so the cancel can be tried again.
- **vendor-service:** finds the caller's own shop for fulfilment requests (cached for 60 seconds). No approved shop gives `403 VENDOR_NOT_ACTIVE`.
- **notification-service:** sends notifications in the background. Failures are logged and ignored.

If a required service is down, the caller gets `503 DOWNSTREAM_UNAVAILABLE`; if it is too slow, `504 DOWNSTREAM_TIMEOUT`.

## Configuration

- All settings are in `src/main/resources/application.yml`. The values there are literal (no placeholders).
- You can override any setting with an environment variable using Spring relaxed binding: write the property path in upper case, replace `.` with `_`, and drop `-`. Example: `shopmcp.firebase.emulator-host` becomes `SHOPMCP_FIREBASE_EMULATORHOST`.
- The service binds to `127.0.0.1` by default, so only the same machine can reach it. When you deploy in containers, set `SERVER_ADDRESS=0.0.0.0` inside a private network and never expose the service port. Anyone who can reach this port can act as any user.

| Setting | Override with | Default | What it controls |
|---|---|---|---|
| `server.port` | `SERVER_PORT` | `8086` | HTTP port |
| `server.address` | `SERVER_ADDRESS` | `127.0.0.1` | Network address the service listens on |
| `shopmcp.firebase.project-id` | `SHOPMCP_FIREBASE_PROJECTID` | order-service's own project | Firebase project that holds the Firestore data |
| `shopmcp.firebase.credentials-path` | `SHOPMCP_FIREBASE_CREDENTIALSPATH` | `secrets/order-service.json` | Service-account key file (relative to the folder you start the service from) |
| `shopmcp.firebase.emulator-host` | `SHOPMCP_FIREBASE_EMULATORHOST` | not set | `host:port` of a Firestore emulator; when set, no key file is needed |
| `shopmcp.services.*` | e.g. `SHOPMCP_SERVICES_PAYMENTSERVICE` | `http://localhost:<port>` | Base URL of each service it calls |
| `shopmcp.scheduling.enabled` | `SHOPMCP_SCHEDULING_ENABLED` | `true` | Turns both scheduled jobs on or off |
| `shopmcp.order.payment-window` | `SHOPMCP_ORDER_PAYMENTWINDOW` | `15m` | Time a customer has to pay |
| `shopmcp.order.shipping.free-threshold` | `SHOPMCP_ORDER_SHIPPING_FREETHRESHOLD` | `499.00` | Subtotal from which shipping is free |
| `shopmcp.order.shipping.fee` | `SHOPMCP_ORDER_SHIPPING_FEE` | `49.00` | Shipping fee below that subtotal |
| `shopmcp.order.expiry-job.fixed-delay` | `SHOPMCP_ORDER_EXPIRYJOB_FIXEDDELAY` | `60s` | Pause between expiry job runs |
| `shopmcp.order.idempotency.ttl` | `SHOPMCP_ORDER_IDEMPOTENCY_TTL` | `24h` | How long idempotency records are kept |
| `shopmcp.clients.payment-timeout` | `SHOPMCP_CLIENTS_PAYMENTTIMEOUT` | `5s` | Time limit for calls to payment-service |

Warning: `application.yml` files in this repository contain real secrets and project settings. Do not commit them with real values.

## Run and test

Requires JDK 21.

```bash
./mvnw -pl order-service -am package
cd order-service && java -jar target/order-service-0.1.0-SNAPSHOT.jar
```

Start the jar from the `order-service` folder, because the credentials path `secrets/order-service.json` is relative to the current folder. To run against a local Firestore emulator instead of the real project, set `SHOPMCP_FIREBASE_EMULATORHOST=127.0.0.1:9180`.

Tests need a running Firestore emulator:

```bash
FIRESTORE_EMULATOR_HOST=127.0.0.1:9180 ./mvnw -pl order-service test
```

The API is documented in Swagger UI at the gateway: http://localhost:8080/swagger-ui.html.

## More detail

- [Service overview](../docs/09-order-service/README.md)
- [Entities and data model](../docs/09-order-service/01-entities-and-er-diagram.md)
- [Class diagram](../docs/09-order-service/02-class-diagram.md)
- [API endpoints (full request and response examples)](../docs/09-order-service/03-api-endpoints.md)
- [Sequence flows](../docs/09-order-service/04-sequence-flows.md)
- [Gateway trust model](../docs/01-cross-cutting/02-authentication-authorization.md#54-gateway-trust-model)
- [Roles and permissions](../docs/01-cross-cutting/07-roles-and-permissions.md)
