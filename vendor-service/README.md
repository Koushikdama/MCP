# vendor-service

The vendor-service manages sellers ("vendors") and their stores. A user applies to sell, an admin reviews the application, and approved vendors appear in the public store directory. It runs on port **8082**. Clients reach it only through the api-gateway.

## What it does

- **Apply to sell.** A signed-in user sends a store application: store name, description, business email and phone, GSTIN (the Indian 15-character tax number) and a pickup address. The application starts with status `PENDING`. Admins get an in-app notification.
- **Review.** An admin approves or rejects a `PENDING` application. Approval first asks user-service to give the user the `VENDOR` role. A rejection needs a reason, which the applicant can see.
- **Apply again.** After a rejection, the user can send a new application. It goes back to `PENDING`.
- **Suspend and reactivate.** An admin can suspend an approved vendor (with a reason) and reactivate them later. Suspending first hides the vendor's products in product-service; reactivating first shows them again.
- **Status rules.** Allowed changes: `PENDING` to `APPROVED` or `REJECTED`, `APPROVED` to `SUSPENDED`, `SUSPENDED` to `APPROVED`, and `REJECTED` to `PENDING` (by applying again). Any other change is refused.
- **Status history.** Every status change is saved with who made it, when, and the reason.
- **My store.** A vendor can read their own application or store in any status. An approved vendor can update the store profile. The GSTIN cannot be changed.
- **Unique names.** Each user can have only one vendor. Store names and their URL names ("slugs", made from the store name) must be unique.
- **Store directory.** Anyone can list and open approved stores. Private details (contact, GSTIN, pickup street address) are hidden from the public. Staff with `vendors:read` see every vendor in any status with all details.
- **Notifications.** The vendor owner is told (in-app and by email) when the store is approved, rejected, suspended or reactivated. If a notification fails, the action still succeeds.
- **Lookups for other services.** Other services ask "which vendor belongs to this user?" and "what are the names and statuses of these vendors?".

## Who can call it

- Clients call it through the gateway at http://localhost:8080. Signed-in callers send `Authorization: Bearer <access token>`.
- The gateway checks the token and the access rules, then tells this service who is calling with the `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions` headers. This service trusts those headers and does no token check of its own.
- Permissions that matter here:
  - No token needed to browse approved stores.
  - `vendors:apply:own`: apply and see your own application. Every customer (`USER` role) has it.
  - `store:manage`: update your own store. The `VENDOR` role has it.
  - `vendors:read`: see every vendor in any status, with private details and history. `ADMIN` has it; a custom role can also have it.
  - `vendors:manage`: approve, reject, suspend and reactivate. `ADMIN` has it; a custom role can also have it.

## Endpoints

All paths below are as the client calls them through the gateway. Errors are JSON "problem details" (RFC 9457) with a `code` field, for example `VENDOR_NOT_FOUND`. Every `{vendorId}` must be a UUID, otherwise the answer is `400`.

### Store directory

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| GET | `/api/vendors` | Anyone (more with `vendors:read`) | Lists stores. Public callers see approved stores only, sorted by store name. |
| GET | `/api/vendors/{vendorId}` | Anyone (more with `vendors:read`) | Returns one store. Public callers see approved stores only. |

Things to know:

- Query parameters: `page` (starts at 0), `size` (1 to 100, default 20) and `search` (up to 100 characters).
- With `vendors:read` you also get: every status, the `status` filter (`PENDING`, `APPROVED`, `REJECTED` or `SUSPENDED`), `sort` (`createdAt` or `storeName`, with `,asc` or `,desc`; default newest first), and the private fields. Public callers' `status` and `sort` values are ignored.
- The public view shows the store name, slug, description, city, state and the date the store was approved.
- A store that does not exist, or (for public callers) is not approved, gives `404 VENDOR_NOT_FOUND`.
- With `vendors:read`, `GET /api/vendors/{vendorId}` also returns the full status history.

### My application and store

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| POST | `/api/vendors/apply` | `vendors:apply:own` | Sends a new application, or applies again after a rejection. Returns `201`. |
| GET | `/api/vendors/me` | `vendors:apply:own` | Returns my application or store, in any status, with any rejection or suspension reason. |
| PUT | `/api/vendors/me` | `store:manage` | Updates my store profile. Only for approved vendors. |

Things to know:

- Application fields: `storeName` (3 to 100 characters: letters, digits, spaces and `& ' . , -`), `description` (up to 1000), `businessEmail`, `businessPhone` (`+91` and a 10-digit mobile number), `gstin` (a valid 15-character GSTIN) and `pickupAddress` (`line1`, optional `line2`, `city`, `state`, and `postalCode` as a 6-digit PIN code).
- The update uses the same fields without `gstin`.
- You already have an application that is not rejected: `409 VENDOR_APPLICATION_EXISTS`.
- Another store already uses that name: `409 STORE_NAME_TAKEN`. Names are compared without letter case and accents, so `Acme Audio` and `acme audio` count as the same name.
- `GET /api/vendors/me` without any application gives `404 VENDOR_NOT_FOUND`.
- Updating a store that is not approved (for example suspended) gives `403 VENDOR_NOT_ACTIVE`.
- Two changes at the same moment can give `409 INVALID_VENDOR_STATE`. Reload and try again.
- After approval, the user gets the `VENDOR` role. It reaches their access token at the next token refresh or sign-in.

### Moderation (admin)

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| POST | `/api/vendors/{vendorId}/approve` | `vendors:manage` | Approves a `PENDING` application. Gives the owner the `VENDOR` role first. |
| POST | `/api/vendors/{vendorId}/reject` | `vendors:manage` | Rejects a `PENDING` application. Body: `reason`. |
| POST | `/api/vendors/{vendorId}/suspend` | `vendors:manage` | Suspends an `APPROVED` vendor. Hides their products first. Body: `reason`. |
| POST | `/api/vendors/{vendorId}/reactivate` | `vendors:manage` | Reactivates a `SUSPENDED` vendor. Shows their products first. |

Things to know:

- A `reason` is 5 to 500 characters.
- Each action returns the vendor with all details and the full status history.
- The vendor is not in the needed status, or someone else changed it at the same moment: `409 INVALID_VENDOR_STATE`. Unknown vendor: `404 VENDOR_NOT_FOUND`.
- Approve, suspend and reactivate call another service before saving. If that call fails, nothing changes and you get `503 DOWNSTREAM_UNAVAILABLE` or `504 DOWNSTREAM_TIMEOUT`. You can simply retry. If the vendor's user no longer exists in user-service, approval gives `404 USER_NOT_FOUND`.

## Internal endpoints

These endpoints are for other services only. They are not reachable through the gateway (it answers `404`). There is no token on them; they rely on the service being reachable only inside the private network.

| Method | Path | Called by | What it does |
|---|---|---|---|
| GET | `/internal/vendors/by-user/{userId}` | product-service, inventory-service, order-service | Returns the vendor (id, user id, store name, status) of a user, in any status. `404` if the user has no vendor. |
| POST | `/internal/vendors/batch` | product-service, notification-service | Returns the vendors for a list of ids (`vendorIds`, 1 to 100). Unknown ids are left out. |

## Scheduled jobs

None.

## Data it stores

Firestore, in this service's own Firebase project.

| Collection | What it holds |
|---|---|
| `vendors` | One document per vendor: store profile, GSTIN, status, reasons, approval details, and search keywords. |
| `vendor_status_history` | Every status change: from, to, reason, who and when. |
| `uniq_vendor_users` | Guard documents that make sure each user has only one vendor. |
| `uniq_store_names` | Guard documents that make sure store names are unique. |
| `uniq_vendor_slugs` | Guard documents that make sure store slugs are unique. |

## Other services it talks to

- **user-service**: grants the `VENDOR` role when a vendor is approved.
- **product-service**: hides or shows a vendor's products on suspend and reactivate.
- **notification-service**: sends notifications to admins and vendor owners.
- It is called by product-service, inventory-service, order-service and notification-service (see [Internal endpoints](#internal-endpoints)).

Calls to user-service and product-service are retried up to 2 times on short failures. The timeout for these calls is 2 seconds.

## Configuration

- Settings are in `src/main/resources/application.yml`. The values are written there directly (no placeholders).
- You can override any setting with an environment variable. Spring's "relaxed binding" turns the property name into the variable name: upper case, dots become `_`, dashes are removed. For example `shopmcp.services.user-service` becomes `SHOPMCP_SERVICES_USERSERVICE`.
- The service listens on `127.0.0.1` only. When you deploy, set `SERVER_ADDRESS=0.0.0.0` inside a private network. Never expose the service port to the internet.

| Setting | Environment variable | What it is |
|---|---|---|
| `server.port` | `SERVER_PORT` | Port, `8082`. |
| `server.address` | `SERVER_ADDRESS` | Network address to listen on, `127.0.0.1`. |
| `shopmcp.firebase.project-id` | `SHOPMCP_FIREBASE_PROJECTID` | This service's Firebase project. |
| `shopmcp.firebase.credentials-path` | `SHOPMCP_FIREBASE_CREDENTIALSPATH` | Path to the Firebase service-account key file. Not needed with the emulator. |
| `shopmcp.firebase.emulator-host` | `SHOPMCP_FIREBASE_EMULATORHOST` | Not in the yml. Set it (for example `127.0.0.1:9180`) to use the Firestore emulator. |
| `shopmcp.services.user-service` | `SHOPMCP_SERVICES_USERSERVICE` | Address of user-service. |
| `shopmcp.services.product-service` | `SHOPMCP_SERVICES_PRODUCTSERVICE` | Address of product-service. |
| `shopmcp.services.notification-service` | `SHOPMCP_SERVICES_NOTIFICATIONSERVICE` | Address of notification-service. |
| `shopmcp.downstream.timeout` | `SHOPMCP_DOWNSTREAM_TIMEOUT` | Timeout for calls to other services (2 s). |

**Warning:** `application.yml` holds real project settings and points to the service-account key file, which is a secret. Do not commit real secrets or the key file.

## Run and test

From the repository root:

```bash
./mvnw -pl vendor-service -am package
cd vendor-service && java -jar target/vendor-service-0.1.0-SNAPSHOT.jar
```

Start it with the Spring profile `local` (`--spring.profiles.active=local`) to add three sample vendors (one approved, one pending, one rejected) at startup, if they do not exist yet.

Swagger UI: open http://localhost:8080/swagger-ui.html on the gateway and choose **vendor-service**.

Tests that talk to Firestore need the local Firestore emulator. Without this variable, those tests are skipped:

```bash
FIRESTORE_EMULATOR_HOST=127.0.0.1:9180 ./mvnw -pl vendor-service test
```

## More detail

- [Vendor service overview](../docs/05-vendor-service/README.md)
- [Entities and ER diagram](../docs/05-vendor-service/01-entities-and-er-diagram.md)
- [Class diagram](../docs/05-vendor-service/02-class-diagram.md)
- [API endpoints](../docs/05-vendor-service/03-api-endpoints.md)
- [Sequence flows](../docs/05-vendor-service/04-sequence-flows.md)
- [Gateway trust model](../docs/01-cross-cutting/02-authentication-authorization.md#54-gateway-trust-model)
