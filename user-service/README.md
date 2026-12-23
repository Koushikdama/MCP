# user-service

The user-service keeps ShopMCP's user accounts. It stores each user's profile, shipping addresses and roles, and it manages the matching accounts in Firebase Authentication. It runs on port **8081**. Clients reach it only through the api-gateway.

## What it does

- **Accounts.** Creates the Firebase account and the profile when someone signs up (called by the gateway). New accounts get the `USER` role and must verify their email before they can sign in with a password.
- **Google sign-in.** When someone signs in with Google, it finds the linked user, or links the user with the same email, or creates a new account on the first Google sign-in.
- **Sessions.** After Firebase accepts a password or refresh token, it checks that the account is active (and, on sign-in, that the email is verified). It updates the roles and permissions stored in the token if they changed, and records the last login time.
- **Logout and revocation.** It can end every session of a user. The gateway uses the "session status" (when the user's tokens became valid, and whether the account is disabled) to reject old tokens.
- **My profile.** A user can read and update their first name, last name and phone number.
- **Change password.** A user can change their password after confirming the current one. This signs them out on every device.
- **Addresses.** A user can keep up to 5 shipping addresses. One of them is the default.
- **User management.** Staff can search users, view a user, and enable or disable an account. Disabling an account also ends all its sessions.
- **Roles.** There are three system roles: `USER`, `VENDOR` and `ADMIN`. An admin can create custom roles (for example a support role) from a fixed list of staff permissions, and grant or revoke them.
- **Safety rules for admins.** You cannot disable yourself or remove your own `ADMIN` role. The last active admin cannot be disabled or lose `ADMIN`. Only an `ADMIN` can change the status of another admin.
- **Audit trail.** Every role grant, revoke and custom-role change is written to an audit log.
- **Startup setup.** At startup it creates the system roles if they are missing. If a bootstrap admin email and password are configured and there is no active admin, it creates or promotes that account to `ADMIN`.
- **Welcome message.** It asks notification-service to send a welcome notification to new users. If that fails, sign-up still succeeds.

## Who can call it

- Clients call it through the gateway at http://localhost:8080, with `Authorization: Bearer <access token>`.
- The gateway checks the token and the access rules, then tells this service who is calling with the `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions` headers. This service trusts those headers and does no token check of its own.
- Permissions that matter here:
  - `profile:manage:own`: your own profile, password and addresses. Every customer (`USER` role) has it.
  - `users:read`: search and view users. `ADMIN` has it; a custom role can also have it.
  - `users:manage`: enable or disable users. `ADMIN` has it; a custom role can also have it.
  - `roles:manage`: everything about roles and permissions. Only the `ADMIN` role has it; it cannot be given through a custom role.

## Endpoints

All paths below are as the client calls them through the gateway. Errors are JSON "problem details" (RFC 9457) with a `code` field, for example `USER_NOT_FOUND`.

### My profile

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| GET | `/api/users/me` | `profile:manage:own` | Returns my profile with my roles and permissions. |
| PUT | `/api/users/me` | `profile:manage:own` | Replaces my first name, last name and phone. |
| PUT | `/api/users/me/password` | `profile:manage:own` | Changes my password (`currentPassword`, `newPassword`). Returns `204`. |

Things to know:

- `firstName` is required (up to 50 characters). `lastName` is optional (up to 50). `phone` is optional, 10 to 15 digits with an optional `+`. The email cannot be changed here.
- A wrong current password gives `400 CURRENT_PASSWORD_INCORRECT`.
- The new password must be 8 to 64 characters, have at least one letter and one digit, not be the email, and differ from the current password. Otherwise: `400 WEAK_PASSWORD`.
- After a password change, every session is ended. Old tokens get `401 TOKEN_REVOKED` at the gateway, and the user must sign in again.

### My addresses

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| GET | `/api/users/me/addresses` | `profile:manage:own` | Lists my addresses. The default comes first, then the newest. |
| POST | `/api/users/me/addresses` | `profile:manage:own` | Adds an address. Returns `201`. |
| PUT | `/api/users/me/addresses/{addressId}` | `profile:manage:own` | Replaces one of my addresses. |
| DELETE | `/api/users/me/addresses/{addressId}` | `profile:manage:own` | Deletes one of my addresses. Returns `204`. |
| PATCH | `/api/users/me/addresses/{addressId}/default` | `profile:manage:own` | Makes one of my addresses the default. |

Things to know:

- Fields: `label` (`HOME`, `WORK` or `OTHER`, default `HOME`), `fullName`, `phone`, `line1`, `line2` (optional), `city`, `state`, `postalCode`, `country` (two capital letters, default `IN`) and `isDefault`.
- For India (`IN`) the postal code must be a 6-digit PIN code.
- At most 5 addresses per user. One more gives `409 ADDRESS_LIMIT_REACHED`.
- Your first address becomes the default automatically. Sending `isDefault: true` makes an address the default and clears the old one.
- When you delete the default address, the newest remaining address becomes the default.
- An address that does not exist, or belongs to someone else, gives `404 ADDRESS_NOT_FOUND`.

### User management (staff)

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| GET | `/api/users` | `users:read` | Lists or searches users. |
| GET | `/api/users/{userId}` | `users:read` | Returns one user's details, roles and permissions. |
| PATCH | `/api/users/{userId}/status` | `users:manage` | Enables or disables a user (`status`: `ACTIVE` or `DISABLED`, optional `reason`). |
| PATCH | `/api/users/{userId}/roles` | `roles:manage` | Grants or revokes `ADMIN` or a custom role (`role`, `action`: `GRANT` or `REVOKE`). |

Things to know:

- `GET /api/users` query parameters: `search` (text, up to 100 characters), `role`, `status`, `page` (starts at 0), `size` (1 to 100, default 20) and `sort` (`createdAt`, `email` or `firstName`, with `,asc` or `,desc`; default newest first).
- Disabling a user disables the Firebase account and ends all its sessions.
- You cannot disable yourself or revoke your own `ADMIN` role: `409 CANNOT_MODIFY_SELF`.
- The last active admin cannot be disabled or lose `ADMIN`: `409 LAST_ADMIN`.
- Only a caller with the `ADMIN` role can change the status of a user who holds `ADMIN`: `403 FORBIDDEN`.
- `USER` and `VENDOR` cannot be granted or revoked here: `400 ROLE_NOT_ASSIGNABLE`. (`VENDOR` is managed by vendor-service.) An unknown role gives `404 ROLE_NOT_FOUND`.
- Granting a role the user already has, or revoking one they do not have, changes nothing and is not an error.
- Role changes reach the user's access token at their next token refresh or sign-in.

### Roles and permissions (admin)

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| GET | `/api/permissions` | `roles:manage` | Lists the permissions a custom role may hold. |
| GET | `/api/roles` | `roles:manage` | Lists or searches system and custom roles. |
| GET | `/api/roles/{roleId}` | `roles:manage` | Returns one role with its permissions and how many users hold it. |
| POST | `/api/roles` | `roles:manage` | Creates a custom role (`name`, `description`, `permissions`). Returns `201`. |
| PUT | `/api/roles/{roleId}` | `roles:manage` | Replaces a custom role's description and permissions. |
| DELETE | `/api/roles/{roleId}` | `roles:manage` | Deletes a custom role that nobody holds. Returns `204`. |
| GET | `/api/roles/{roleId}/users` | `roles:manage` | Lists the users who hold a role. |

Things to know:

- The permission list: `users:read`, `users:manage`, `vendors:read`, `vendors:manage`, `categories:manage`, `products:read`, `products:moderate`, `inventory:read`, `orders:read`, `orders:manage` and `payments:read`.
- `GET /api/roles` query parameters: `type` (`SYSTEM` or `CUSTOM`), `search`, `page`, `size` and `sort` (`name` or `createdAt`; default by name). `GET /api/roles/{roleId}/users` takes `page`, `size`, `sort` and `status`.
- A role name is 3 to 40 characters: capital letters, digits and `_`, starting with a letter (for example `SUPPORT_AGENT`). `USER`, `VENDOR`, `ADMIN`, `SYSTEM` and `ANONYMOUS` are reserved: `400 RESERVED_ROLE_NAME`. A name in use gives `409 ROLE_ALREADY_EXISTS`.
- A role needs at least one permission from the list, with no duplicates. Otherwise: `400 INVALID_PERMISSION`.
- At most 50 custom roles: `409 CUSTOM_ROLE_LIMIT_REACHED`.
- System roles cannot be changed or deleted: `409 SYSTEM_ROLE_IMMUTABLE`. A role that someone still holds cannot be deleted: `409 ROLE_IN_USE`.
- When you change a custom role, the stored permissions of every holder are updated too. Users see the change after their next token refresh.

## Internal endpoints

These endpoints are for other services only. They are not reachable through the gateway (it answers `404`). There is no token on them; they rely on the service being reachable only inside the private network.

| Method | Path | Called by | What it does |
|---|---|---|---|
| POST | `/internal/auth/accounts` | api-gateway (sign-up) | Creates the Firebase account (email not verified yet) and the profile with the `USER` role. |
| POST | `/internal/auth/sessions` | api-gateway (password sign-in and refresh) | Checks the account is active (and the email verified on sign-in), updates stale roles in the token, records the login. |
| POST | `/internal/auth/federated-sessions` | api-gateway (Google sign-in) | Finds, links or creates the user behind a verified Google identity and returns a Firebase custom token. |
| GET | `/internal/auth/users/{userId}/session-status` | api-gateway (every signed-in request) | Returns when the user's tokens became valid and whether the account is disabled. |
| POST | `/internal/auth/users/{userId}/revocations` | api-gateway (logout) | Ends every session of the user. |
| GET | `/internal/users/{userId}` | notification-service | Returns a short user summary. |
| GET | `/internal/users/admins` | notification-service | Lists the active admins. |
| GET | `/internal/users/{userId}/addresses/{addressId}` | order-service (checkout) | Returns a copy of one address. |
| POST | `/internal/users/{userId}/roles` | vendor-service | Grants or revokes the `VENDOR` role. Safe to repeat. |

Things to know:

- Google sign-in needs a verified Google email. If an unverified password account with the same email exists, Google sign-in takes it over: the old password is replaced and its sessions are ended.

## Scheduled jobs

None. (The only background work is the one-time setup at startup, described in [What it does](#what-it-does).)

## Data it stores

Firestore, in this service's own Firebase project.

| Collection | What it holds |
|---|---|
| `users` | One profile per user: name, email, phone, status, roles, last login, and search keywords. |
| `users/{userId}/addresses` | The user's shipping addresses (a sub-collection under each user). |
| `roles` | System and custom roles with their permissions. |
| `role_audit_events` | Audit log of role grants, revokes and custom-role changes. |
| `federated_identities` | Links between a Google account and a ShopMCP user. |

Passwords are never stored here. Firebase Authentication keeps them.

## Other services it talks to

- **Firebase Authentication**: creates, updates, disables and deletes accounts, sets role claims, revokes sessions, and checks the current password on a password change.
- **notification-service**: sends the welcome notification.
- It is called by api-gateway, notification-service, order-service and vendor-service (see [Internal endpoints](#internal-endpoints)).

## Configuration

- Settings are in `src/main/resources/application.yml`. The values are written there directly (no placeholders).
- You can override any setting with an environment variable. Spring's "relaxed binding" turns the property name into the variable name: upper case, dots become `_`, dashes are removed. For example `shopmcp.rules.max-addresses-per-user` becomes `SHOPMCP_RULES_MAXADDRESSESPERUSER`.
- The service listens on `127.0.0.1` only. When you deploy, set `SERVER_ADDRESS=0.0.0.0` inside a private network. Never expose the service port to the internet.

| Setting | Environment variable | What it is |
|---|---|---|
| `server.port` | `SERVER_PORT` | Port, `8081`. |
| `server.address` | `SERVER_ADDRESS` | Network address to listen on, `127.0.0.1`. |
| `shopmcp.firebase.project-id` | `SHOPMCP_FIREBASE_PROJECTID` | This service's Firebase project. It is also the project that issues the users' tokens. |
| `shopmcp.firebase.credentials-path` | `SHOPMCP_FIREBASE_CREDENTIALSPATH` | Path to the Firebase service-account key file. Not needed with the emulator. |
| `shopmcp.firebase.emulator-host` | `SHOPMCP_FIREBASE_EMULATORHOST` | Not in the yml. Set it (for example `127.0.0.1:9180`) to use the Firestore emulator. |
| `shopmcp.firebase-auth.api-key` | `SHOPMCP_FIREBASEAUTH_APIKEY` | The Firebase Web API key, used to check the current password. |
| `shopmcp.firebase-auth.identity-toolkit-url` | `SHOPMCP_FIREBASEAUTH_IDENTITYTOOLKITURL` | Firebase Auth REST address. |
| `shopmcp.services.notification-service` | `SHOPMCP_SERVICES_NOTIFICATIONSERVICE` | Address of notification-service. |
| `shopmcp.rules.max-addresses-per-user` | `SHOPMCP_RULES_MAXADDRESSESPERUSER` | Maximum addresses per user (5). |
| `shopmcp.rules.custom-role-limit` | `SHOPMCP_RULES_CUSTOMROLELIMIT` | Maximum number of custom roles (50). |
| `shopmcp.bootstrap.admin.email` and `.password` | `SHOPMCP_BOOTSTRAP_ADMIN_EMAIL`, `SHOPMCP_BOOTSTRAP_ADMIN_PASSWORD` | Not in the yml. The first admin account, created at startup when no active admin exists. |

To use the Firebase Auth emulator, also set `FIREBASE_AUTH_EMULATOR_HOST` (for example `127.0.0.1:9099`). The Firebase Admin SDK reads it directly.

**Warning:** `application.yml` contains real secrets (the Firebase Web API key) and points to the service-account key file. Do not commit real secrets or the key file.

## Run and test

From the repository root:

```bash
./mvnw -pl user-service -am package
cd user-service && java -jar target/user-service-0.1.0-SNAPSHOT.jar
```

Swagger UI: open http://localhost:8080/swagger-ui.html on the gateway and choose **user-service**.

Tests that talk to Firestore and Firebase Auth need the local emulators. Without these variables, those tests are skipped:

```bash
FIRESTORE_EMULATOR_HOST=127.0.0.1:9180 FIREBASE_AUTH_EMULATOR_HOST=127.0.0.1:9099 ./mvnw -pl user-service test
```

## More detail

- [User service overview](../docs/04-user-service/README.md)
- [Entities and ER diagram](../docs/04-user-service/01-entities-and-er-diagram.md)
- [Class diagram](../docs/04-user-service/02-class-diagram.md)
- [API endpoints](../docs/04-user-service/03-api-endpoints.md)
- [Sequence flows](../docs/04-user-service/04-sequence-flows.md)
- [Gateway trust model](../docs/01-cross-cutting/02-authentication-authorization.md#54-gateway-trust-model)
