# payment-service

payment-service charges orders and refunds them, and keeps a record of every payment attempt. No real money moves: a mock (fake) payment provider decides the result from special test tokens. It runs on port 8087.

## What it does

- **Charge an order.** order-service asks it to charge an order by card token or UPI id. Every attempt is saved, whether it succeeded (`SUCCEEDED`) or was declined (`FAILED`).
- **A decline is a normal answer, not an error.** A declined charge still returns `201` with `status: FAILED`, a `failureCode` (`CARD_DECLINED`, `INSUFFICIENT_FUNDS` or `UPI_DECLINED`) and a short reason.
- **Idempotency.** Idempotency key: a unique value the caller sends so a retried request is not processed twice. Each charge and each refund carries a key. If the same key comes again with the same data, the service returns the original payment (status `200`) and does not charge or refund again. If the same key comes with different data, it returns `422 IDEMPOTENCY_KEY_REUSED`. Keys never expire.
- **The charge finishes even if the caller gives up.** If order-service stops waiting (for example after its 5-second timeout), the charge still runs to the end and is saved. When order-service retries with the same key, it gets that saved result.
- **Full refunds.** A refund is allowed only for a `SUCCEEDED` payment and only for the full remaining amount. The payment then becomes `REFUNDED`. Every refund is saved as its own record and is never changed or deleted. Anything else gives `409 REFUND_NOT_ALLOWED`.
- **Payment statuses.** `SUCCEEDED` can move to `REFUNDED`. `FAILED` and `REFUNDED` are final.
- **Safe storage of payment details.** Card tokens are never stored or logged. Only the card brand and last 4 digits are kept. A UPI id is stored masked, for example `as****@okicici`.
- **INR only.** The currency must be `INR`. Amounts must be positive, with at most 2 decimal places.
- **Read payment history.** Customers can see their own payment attempts for an order. Staff with `payments:read` can search all payments.
- **Mock provider.** It waits about 300 ms per call (6 seconds for `tok_slow`) and decides the result from the token or UPI id:

| Input | Result |
|---|---|
| `cardToken: tok_visa` | `SUCCEEDED`, brand `VISA`, last 4 `4242` |
| `cardToken: tok_mastercard` | `SUCCEEDED`, brand `MASTERCARD`, last 4 `4444` |
| `cardToken: tok_fail` | `FAILED`, `CARD_DECLINED` |
| `cardToken: tok_insufficient` | `FAILED`, `INSUFFICIENT_FUNDS` |
| `cardToken: tok_slow` | `SUCCEEDED` after 6 seconds (longer than order-service's 5-second timeout, good for testing retries) |
| any other `tok_...` | `SUCCEEDED`, brand `UNKNOWN`, last 4 `0000` |
| `upiId: fail@upi` | `FAILED`, `UPI_DECLINED` |
| any other valid UPI id | `SUCCEEDED` |
| a card token not in the form `tok_...`, or a badly formed UPI id | `400 INVALID_PAYMENT_DETAILS` (the provider is not called) |

- **Sample data.** When started with the Spring profile `local`, it adds three sample payments (one succeeded, one failed, one refunded) if they are not there yet.

## Who can call it

- Clients call the public endpoints only through the api-gateway at `http://localhost:8080`, with a Firebase ID token in the `Authorization: Bearer ...` header.
- The gateway checks the token and the session, checks the access rules, and then sends the caller to this service in the headers `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions`. This service does no token check. It trusts these headers. A request without `X-User-Id` gets `401`.
- Permissions that matter here:
  - `payments:read:own`: a normal customer (role `USER`) reads payments of their own orders.
  - `payments:read`: staff (role `ADMIN`, or a custom role such as a support agent) read any payment and can search the whole payment list. They also see the payer's user id.
- Someone else's payment is reported as `404 PAYMENT_NOT_FOUND`, never `403`.
- Charges and refunds are not public. Only order-service calls them, on the internal paths.

## Endpoints

All paths are called through the gateway, for example `http://localhost:8080/api/payments`.

### Payments

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| GET | `/api/payments` | Customer (`payments:read:own`) or staff (`payments:read`) | Lists payments, one page at a time. A customer must give `orderId` and sees only their own attempts for that order, newest first. Staff can search all payments. |
| GET | `/api/payments/{paymentId}` | Customer (`payments:read:own`) or staff (`payments:read`) | Shows one payment with its refunds. A customer can only see their own payments. |

Things to know:

- **Customer view:** `orderId` is required, otherwise `400 VALIDATION_FAILED`. An order that belongs to someone else returns an empty page. Only `page` and `size` are used; other filters and `sort` are ignored.
- **Staff view filters:** `status` (`SUCCEEDED`, `FAILED`, `REFUNDED`), `orderId`, `userId`, `from`, `to` (ISO-8601 times, `from` must be before `to`).
- **Paging and sorting:** `page` (from 0), `size` (1 to 100, default 20), `sort` (`createdAt` or `amount`, optional `,asc` or `,desc`; default `createdAt,desc`).
- Responses never contain card tokens, full UPI ids or idempotency keys.

## Internal endpoints

These paths are for service-to-service calls only. They are not reachable through the gateway (the gateway returns `404` for `/internal/**`), and there is no internal token: the network protects them.

| Method | Path | Called by | What it does |
|---|---|---|---|
| POST | `/internal/payments` | order-service (pay for an order) | Charges an order through the mock provider and saves the attempt. `201` for a new payment (succeeded or failed), `200` when the same key is replayed. |
| POST | `/internal/payments/{paymentId}/refunds` | order-service (cancel a paid order, or undo a payment whose stock hold expired) | Refunds the full amount of a succeeded payment. Returns the payment with status `REFUNDED`. |

Things to know:

- **Charge body:** `orderId`, `userId`, `amount`, `currency` (`INR`), `method` (`CARD` or `UPI`), `cardToken` or `upiId`, and `idempotencyKey` (up to 100 characters). order-service builds the key as `pay:<orderId>:<client key>`.
- **Refund body:** `amount` (must equal the amount still refundable), `reason` (required, up to 255 characters) and `idempotencyKey`. order-service uses `refund:<orderId>`.
- **Errors:** `400 VALIDATION_FAILED` or `400 INVALID_PAYMENT_DETAILS` for bad input, `404 PAYMENT_NOT_FOUND`, `409 REFUND_NOT_ALLOWED` (payment not succeeded, already refunded, or wrong amount), `422 IDEMPOTENCY_KEY_REUSED`.

## Scheduled jobs

None.

## Data it stores

Firestore, in payment-service's own Firebase project.

| Collection | What it holds |
|---|---|
| `payments` | One document per payment attempt: order, user, amount, method, status, failure code, provider reference, card brand and last 4 or masked UPI id, refunded amount. |
| `refunds` | One document per refund: payment, amount, reason, provider reference, time. Never changed after it is written. |
| `uniq_payment_idempotency_keys` | One document per charge key, so one key can never create two payments. |
| `uniq_refund_idempotency_keys` | One document per refund key, so one key can never create two refunds. |

## Other services it talks to

None. payment-service does not call any other service. Its only "provider" is the mock payment provider inside the service. order-service is the only caller of its internal endpoints.

## Configuration

- All settings are in `src/main/resources/application.yml`. The values there are literal (no placeholders).
- You can override any setting with an environment variable using Spring relaxed binding: write the property path in upper case, replace `.` with `_`, and drop `-`. Example: `shopmcp.firebase.emulator-host` becomes `SHOPMCP_FIREBASE_EMULATORHOST`.
- The service binds to `127.0.0.1` by default, so only the same machine can reach it. When you deploy in containers, set `SERVER_ADDRESS=0.0.0.0` inside a private network and never expose the service port. Anyone who can reach this port can read payments or create charges.

| Setting | Override with | Default | What it controls |
|---|---|---|---|
| `server.port` | `SERVER_PORT` | `8087` | HTTP port |
| `server.address` | `SERVER_ADDRESS` | `127.0.0.1` | Network address the service listens on |
| `shopmcp.firebase.project-id` | `SHOPMCP_FIREBASE_PROJECTID` | payment-service's own project | Firebase project that holds the Firestore data |
| `shopmcp.firebase.credentials-path` | `SHOPMCP_FIREBASE_CREDENTIALSPATH` | `secrets/payment-service.json` | Service-account key file (relative to the folder you start the service from) |
| `shopmcp.firebase.emulator-host` | `SHOPMCP_FIREBASE_EMULATORHOST` | not set | `host:port` of a Firestore emulator; when set, no key file is needed |
| `shopmcp.payment.provider` | `SHOPMCP_PAYMENT_PROVIDER` | `mock` | Payment provider. `mock` is the only one in the code |
| `shopmcp.payment.mock.latency` | `SHOPMCP_PAYMENT_MOCK_LATENCY` | `300ms` | Delay of each mock charge and refund |
| `shopmcp.payment.mock.slow-latency` | `SHOPMCP_PAYMENT_MOCK_SLOWLATENCY` | `6s` | Delay of a `tok_slow` charge |
| `spring.profiles.active` | `SPRING_PROFILES_ACTIVE` | not set | Set to `local` to add the sample payments |

Warning: `application.yml` files in this repository contain real secrets and project settings. Do not commit them with real values.

## Run and test

Requires JDK 21.

```bash
./mvnw -pl payment-service -am package
cd payment-service && java -jar target/payment-service-0.1.0-SNAPSHOT.jar
```

Start the jar from the `payment-service` folder, because the credentials path `secrets/payment-service.json` is relative to the current folder. To run against a local Firestore emulator instead of the real project, set `SHOPMCP_FIREBASE_EMULATORHOST=127.0.0.1:9180`. On startup the service logs a warning that the mock provider is active.

Tests need a running Firestore emulator:

```bash
FIRESTORE_EMULATOR_HOST=127.0.0.1:9180 ./mvnw -pl payment-service test
```

The API is documented in Swagger UI at the gateway: http://localhost:8080/swagger-ui.html. Internal paths are hidden there.

## More detail

- [Service overview](../docs/10-payment-service/README.md)
- [Entities and data model](../docs/10-payment-service/01-entities-and-er-diagram.md)
- [Class diagram](../docs/10-payment-service/02-class-diagram.md)
- [API endpoints (full request and response examples)](../docs/10-payment-service/03-api-endpoints.md)
- [Sequence flows](../docs/10-payment-service/04-sequence-flows.md)
- [Gateway trust model](../docs/01-cross-cutting/02-authentication-authorization.md#54-gateway-trust-model)
- [Roles and permissions](../docs/01-cross-cutting/07-roles-and-permissions.md)
