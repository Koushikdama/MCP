# 01 — Local Setup

This is how to run the built system: standalone services with no shared library, Firestore per service, Firebase Authentication, and static service URLs with no Eureka. Paths have no version segment (`/api/...`). The AI chat layer is not part of this release.

## 1. Prerequisites

| Tool | Version / note |
|---|---|
| JDK | 21 |
| Maven | wrapper `./mvnw` at the repo root |
| Firebase CLI | `npm i -g firebase-tools`, logged in with `firebase login` |
| jq, curl, uuidgen, openssl | for the smoke test (openssl for the PKCE step) |
| GitHub account | optional: public repo + fine‑grained PAT for product images |

## 2. Firebase projects

One Firebase project per service, each with **Cloud Firestore in Native mode**:

| Service | Project id | Credentials file |
|---|---|---|
| user-service | `user-service-b2df9` | `user-service/secrets/user-service.json` |
| vendor-service | `vendor-service-40d85` | `vendor-service/secrets/vendor-service.json` |
| product-service | `product-service-534c9` | `product-service/secrets/product-service.json` |
| inventory-service | `inventory-service-e95ae` | `inventory-service/secrets/inventory-service.json` |
| cart-service | `cart-service-fef02` | `cart-service/secrets/cart-service.json` |
| order-service | `order-service-d4b01` | `order-service/secrets/order-service.json` |
| payment-service | `payment-service-27862` | `payment-service/secrets/payment-service.json` |
| notification-service | `notification-service-dbbde` | `notification-service/secrets/notification-service.json` |

- Each credentials file is a service‑account key of **that** project only (Project settings → Service accounts → Generate new private key). `secrets/` is git‑ignored. A service never holds another service's key.
- The paths are relative to the module directory, which is the working directory when a service runs (section 6).
- In **user-service-b2df9** only: enable *Authentication → Sign‑in method → Email/Password*, and copy the **Web API key** (Project settings → General). The api-gateway validates tokens issued by this project (`shopmcp.security.auth-project-id`); services validate no token. The **api-gateway** uses the Web API key for sign‑in, refresh, verification emails and the Google custom‑token exchange (Firebase REST); user-service uses it only to check the current password on a password change. The gateway needs no service‑account file: the Admin SDK stays in user-service.
- Sign‑up emails a **verification link** (Firebase template *Authentication → Templates → Email address verification*). Password sign‑in is refused until the link is opened, so sign up with addresses whose mail you can read (section 7). The link works for `shopmcp.gateway.email-verification.link-ttl` (24 h) only when the template's action URL points at the gateway (section 2.2).

### 2.2 Verification link action URL (required)

The gateway enforces the verification link's expiry on its own page, `GET /oauth2/email-action`. Firebase must send the link there:

1. Firebase console of **user-service-b2df9** (the auth project) → *Authentication → Templates → Email address verification* → edit (pencil) → **Customize action URL**.
2. Set `{issuer}/oauth2/email-action` (`shopmcp.gateway.oauth2.issuer`): `http://localhost:8080/oauth2/email-action` locally (`localhost` is an authorized domain by default), `https://<gateway-domain>/oauth2/email-action` in production (that domain must be in *Authentication → Settings → Authorized domains*). Save.

Without this the email links to Firebase's hosted page, which verifies the address itself, and **the expiry is not enforced**. The action URL is shared by every Firebase email action of the project (password reset, email change); the gateway handles only `verifyEmail` and answers "Link not valid" for the others.

### 2.1 Google sign‑in (optional)

"Continue with Google" on the sign‑in page, and Swagger's **Authorize** button (which goes straight to Google), need a Google OAuth client. Without one the button is hidden and Swagger's Authorize falls back to the ShopMCP sign‑in page.

1. Google Cloud console (the Firebase project's Google Cloud project is fine) → *Google Auth Platform* / *APIs & Services* → **OAuth consent screen**: user type *External*, app name, support email, scopes `openid`, `email`, `profile`.
2. **Who may sign in.** While the app's publishing status is *Testing*, only the Google accounts listed under **Test users** can sign in (others get "Access blocked"). To allow **every** Google account, click **Publish app** (status *In production*). The three scopes are non‑sensitive, so publishing needs no Google verification review. Test users are only needed while you keep the app in *Testing*.
3. **Credentials → Create credentials → OAuth client ID**, type *Web application*. Under **Authorized redirect URIs** add exactly the gateway's `shopmcp.gateway.google.redirect-uri`: `http://localhost:8080/oauth2/google/callback` locally (`{issuer}/oauth2/google/callback` elsewhere). No JavaScript origins are needed.
4. Put the **client id** (`<your-client-id>.apps.googleusercontent.com`; not a secret) and the **client secret** into `api-gateway/src/main/resources/application.yml` as `shopmcp.gateway.google.client-id` / `client-secret`, or override them with `SHOPMCP_GATEWAY_GOOGLE_CLIENTID` / `SHOPMCP_GATEWAY_GOOGLE_CLIENTSECRET`. Do not commit a real secret (section 5).
5. Restart the gateway. The sign‑in page now shows **Continue with Google**; the first Google sign‑in creates the account (already verified, role `USER`).

## 3. Firestore indexes

Each service ships `src/main/resources/firestore.indexes.json` and a `firebase.json` that points to it. Deploy once per project, and again whenever an index file changes:

```bash
(cd user-service         && firebase deploy --only firestore:indexes --project user-service-b2df9)
(cd vendor-service       && firebase deploy --only firestore:indexes --project vendor-service-40d85)
(cd product-service      && firebase deploy --only firestore:indexes --project product-service-534c9)
(cd inventory-service    && firebase deploy --only firestore:indexes --project inventory-service-e95ae)
(cd cart-service         && firebase deploy --only firestore:indexes --project cart-service-fef02)
(cd order-service        && firebase deploy --only firestore:indexes --project order-service-d4b01)
(cd payment-service      && firebase deploy --only firestore:indexes --project payment-service-27862)
(cd notification-service && firebase deploy --only firestore:indexes --project notification-service-dbbde)
```

Indexes take a few minutes to build. Until they are ready, list queries fail with `500 INTERNAL_ERROR`, and the service log shows `FAILED_PRECONDITION`.

## 4. GitHub image storage (optional)

1. Create a **public** repo, e.g. `shopmcp-images`, with a `main` branch.
2. Create a fine‑grained token with access to **only** that repo and *Contents: Read and write*.
3. Set `shopmcp.github.token`, `owner`, `repo` and `branch` in `product-service/src/main/resources/application.yml` (or override them with `SHOPMCP_GITHUB_TOKEN`, `SHOPMCP_GITHUB_OWNER`, …). Without a token product-service starts normally, but image upload and delete fail. The token is a secret: do not commit it (section 5).

## 5. Configuration

Every module's `src/main/resources/application.yml` holds **literal values** (project ids, credentials paths, service URLs, ports, the GitHub owner and repo, the Google client id and secret, the Firebase Web API key, the email‑link signing key). There are no `${VAR:default}` placeholders and no service reads `.env`. To change a value for one run, set the property itself or its **relaxed‑binding** environment variable: take the property path, drop the dashes, replace dots with underscores, upper‑case it (`shopmcp.gateway.session-check.cache-ttl` → `SHOPMCP_GATEWAY_SESSIONCHECK_CACHETTL`). The same works as a JVM argument (`--server.port=9081`).

> ⚠️ **Secrets live in the yml files and git does not ignore them.** The gateway's yml holds the Firebase Web API key, the Google client secret and the email‑link signing key; user-service's holds the Web API key; product-service's holds the GitHub token. Do not commit them with real values: move the secrets out (environment variables or a secret store, using the override names below) before committing. Tests never use them: each module that needs it has `src/test/resources/config/application.yml`, which overrides the secrets with test values (empty API key and client secret, a test GitHub owner).

`.env.example` lists common optional overrides with placeholder values (the defaults live in each `application.yml`). Copy it to `.env` (git‑ignored), **keep only the lines you want to override** and put real values in them (a placeholder left in would replace a working value), then load it into your shell (`set -a; source .env; set +a`) or your IDE run configuration before starting a service; the services do not read the file themselves. Every variable applies to every module started from that shell, so per‑module values such as `SERVER_PORT` or `SERVER_ADDRESS` belong on that module's own command line, not in `.env`. The emulator lines (`SHOPMCP_FIREBASE_EMULATORHOST`, `FIREBASE_AUTH_EMULATOR_HOST`, the `127.0.0.1:9099` URLs) are for section 6.2 only. The file has plain `KEY=value` lines and no comments; this table explains them and the other overrides:

| Override | Property | Module | Note |
|---|---|---|---|
| `SERVER_PORT` | `server.port` | any | `8080` gateway, `8081` … `8088` services |
| `SERVER_ADDRESS` | `server.address` | services | `127.0.0.1` in the yml, so only this machine can reach 8081–8088. Set `0.0.0.0` **only** inside a private container network (section 6.1) |
| `SHOPMCP_FIREBASE_EMULATORHOST` | `shopmcp.firebase.emulator-host` | any service | Not in the yml: unset = the real Firestore project. `127.0.0.1:9180` = the local Firestore emulator (credentials file then not needed, except by notification-service while `SHOPMCP_PUSH_SENDER` is `fcm`) |
| `SHOPMCP_FIREBASE_PROJECTID` · `SHOPMCP_FIREBASE_CREDENTIALSPATH` | `shopmcp.firebase.project-id` · `credentials-path` | any service | The yml already matches section 2 (`secrets/<module>.json`) |
| `FIREBASE_AUTH_EMULATOR_HOST` | — | user-service | Read by the Firebase Admin SDK itself, e.g. `127.0.0.1:9099` (section 6.2) |
| `SHOPMCP_BOOTSTRAP_ADMIN_EMAIL` · `SHOPMCP_BOOTSTRAP_ADMIN_PASSWORD` | `shopmcp.bootstrap.admin.email` · `password` | user-service | Not in the yml. When both are set and no active admin exists, user-service creates this admin (already verified) at startup; otherwise the step is skipped |
| `SHOPMCP_FIREBASEAUTH_APIKEY` · `SHOPMCP_FIREBASEAUTH_IDENTITYTOOLKITURL` | `shopmcp.firebase-auth.api-key` · `identity-toolkit-url` | user-service | Web API key, used only for the password‑change check. Auth emulator URL: `http://127.0.0.1:9099/identitytoolkit.googleapis.com` |
| `SHOPMCP_SECURITY_AUTHPROJECTID` | `shopmcp.security.auth-project-id` | api-gateway | `user-service-b2df9`: the project whose ID tokens the gateway accepts |
| `SHOPMCP_GATEWAY_FIREBASEAUTH_APIKEY` | `shopmcp.gateway.firebase-auth.api-key` | api-gateway | Web API key from section 2: every sign‑in, refresh, verification email and Google sign‑in needs it |
| `SHOPMCP_GATEWAY_FIREBASEAUTH_IDENTITYTOOLKITURL` · `SHOPMCP_GATEWAY_FIREBASEAUTH_SECURETOKENURL` | `shopmcp.gateway.firebase-auth.identity-toolkit-url` · `secure-token-url` | api-gateway | `https://identitytoolkit.googleapis.com` · `https://securetoken.googleapis.com`. Auth emulator: `http://127.0.0.1:9099/identitytoolkit.googleapis.com` · `http://127.0.0.1:9099/securetoken.googleapis.com` |
| `SHOPMCP_GATEWAY_OAUTH2_ISSUER` | `shopmcp.gateway.oauth2.issuer` | api-gateway | `http://localhost:8080`; the public base URL of the gateway (metadata document, verification link `continueUrl` `{issuer}/oauth2/email-action`) |
| `SHOPMCP_GATEWAY_GOOGLE_CLIENTID` · `SHOPMCP_GATEWAY_GOOGLE_CLIENTSECRET` · `SHOPMCP_GATEWAY_GOOGLE_REDIRECTURI` | `shopmcp.gateway.google.*` | api-gateway | Section 2.1. Empty secret → Google sign‑in off |
| `SHOPMCP_GATEWAY_EMAILVERIFICATION_SIGNINGKEY` · `SHOPMCP_GATEWAY_EMAILVERIFICATION_LINKTTL` | `shopmcp.gateway.email-verification.signing-key` · `link-ttl` | api-gateway | The yml holds a random key (**32+ characters** or the gateway does not start; e.g. `openssl rand -base64 48`). Every shared or production environment sets its own. Changing it makes links already sent "not valid". `link-ttl` `24h` |
| `SHOPMCP_GATEWAY_SESSIONCHECK_CACHETTL` | `shopmcp.gateway.session-check.cache-ttl` | api-gateway | `30s`. How long the gateway caches each user's session status for its revocation check |
| `SHOPMCP_GATEWAY_OAUTH2_AUTHORIZATIONRESTARTTTL` | `shopmcp.gateway.oauth2.authorization-restart-ttl` | api-gateway | `24h`. How long an expired sign‑in request can still be restarted with **Start again** |
| `SHOPMCP_GATEWAY_RATELIMITS_AUTHPERMINUTE` · `SHOPMCP_GATEWAY_RATELIMITS_USERPERMINUTE` | `shopmcp.gateway.rate-limits.*` | api-gateway | `10` (per IP on credential posts and the Google callback) and `120` (per user) |
| `SHOPMCP_GATEWAY_CORSALLOWEDORIGINS` | `shopmcp.gateway.cors-allowed-origins` | api-gateway | Comma‑separated |
| `SHOPMCP_GATEWAY_SERVICES_USERSERVICE` … | `shopmcp.gateway.services.<service>` | api-gateway | Route targets, `http://localhost:8081` … `:8088` |
| `SHOPMCP_SERVICES_ORDERSERVICE` … | `shopmcp.services.<service>` | callers | Base URLs of the services a service calls |
| `SHOPMCP_GITHUB_TOKEN` · `SHOPMCP_GITHUB_OWNER` · `SHOPMCP_GITHUB_REPO` · `SHOPMCP_GITHUB_BRANCH` | `shopmcp.github.*` | product-service | Section 4 |
| `SHOPMCP_PUSH_SENDER` | `shopmcp.push.sender` | notification-service | `fcm` in the yml: real pushes through Firebase Cloud Messaging, with notification-service's own project and key file. `mock` only logs `Mock push sent`. Use `mock` with the Firestore emulator (section 6.2); tests always use `mock` |
| `SHOPMCP_PUSH_MAXDEVICESPERUSER` · `SHOPMCP_PUSH_STALEDEVICEDAYS` · `SHOPMCP_PUSH_CONCURRENCY` | `shopmcp.push.max-devices-per-user` · `stale-device-days` · `concurrency` | notification-service | `10` devices per user, devices not seen for `60` days are purged nightly, `4` users pushed in parallel |

The OAuth2 client redirect URIs are a list (`shopmcp.gateway.oauth2.clients`); change them in the gateway's yml, because an override of one list entry replaces the whole list. notification-service sends from the configured sender address (`shopmcp.email.from`); `shopmcp.email.sender: mock` is the only implementation, so no email leaves the service. Pushes, on the other hand, are real: with `shopmcp.push.sender: fcm` notification-service sends them through FCM with its own service-account key. A client app must get its FCM token from **notification-service's** Firebase project (not the user-service project it signs in with), because FCM only accepts tokens of the sending project. There is **no `INTERNAL_TOKEN`** any more (section 6).

## 6. Build and start

Each service is a standalone Maven project with its own `mvnw`; the root `pom.xml` only aggregates them.

```bash
export JAVA_HOME=/path/to/jdk-21
./mvnw -DskipTests install

for m in user-service vendor-service product-service inventory-service cart-service \
         order-service payment-service notification-service api-gateway; do
  (cd $m && nohup java -jar target/$m-0.1.0-SNAPSHOT.jar > ../$m.log 2>&1 &)
done
```

- Without Eureka the start order does not matter: every caller uses a fixed URL, with timeouts, retries and circuit breakers.
- **First admin:** the admin is not in any yml. Start user-service once with `SHOPMCP_BOOTSTRAP_ADMIN_EMAIL=<admin-email> SHOPMCP_BOOTSTRAP_ADMIN_PASSWORD=<admin-password>` in its environment; it logs `Bootstrap admin ready` once the admin account exists. Without both variables the step is skipped silently (system roles are still seeded).
- Each service is up when `http://localhost:<port>/actuator/health` returns `UP` (from the same machine; services bind `127.0.0.1`).
- **Push:** notification-service starts with `shopmcp.push.sender: fcm` and reads `secrets/notification-service.json` at startup for FCM. Sending needs the *Firebase Cloud Messaging API (V1)* enabled in notification-service's project (usually on by default in new Firebase projects). To run it without real pushes, start it with `SHOPMCP_PUSH_SENDER=mock`.
- To stop everything: `pkill -f -- "-0.1.0-SNAPSHOT.jar"`.
- ⚠️ **Only the gateway port (8080) may be reachable from outside.** The gateway is the only component that validates tokens and decides who may call an endpoint; services trust the `X-User-*` headers it sets and validate nothing. Anyone who reaches a service port (8081–8088) can send those headers and act as any user, e.g. `curl -H 'X-User-Id: <any-id>' -H 'X-User-Permissions: users:read' http://localhost:8081/api/users`. That is why every service binds `127.0.0.1` (`server.address`): from another machine only `:8080` answers. Do not set `SERVER_ADDRESS=0.0.0.0` on a host whose ports are reachable from a network. The gateway still answers `404` for `/internal/**`.

### 6.1 Deploying with service names (Docker Compose / Kubernetes)

The model for shared or production environments: every module in its own container on a **private network**, addressed by service name, and **only the gateway exposed**.

- Run each service with `SERVER_ADDRESS=0.0.0.0` (inside the container `127.0.0.1` would refuse the gateway's calls). This is safe only because the container network is private.
- Point the callers at service names: `SHOPMCP_GATEWAY_SERVICES_USERSERVICE=http://user-service:8081` … for the gateway, `SHOPMCP_SERVICES_ORDERSERVICE=http://order-service:8086` … for services that call other services.
- Publish **only** the gateway: in Compose only `api-gateway` has `ports: ["8080:8080"]`; the services have none (use `expose` if you like). In Kubernetes services get `ClusterIP` Services and only the gateway gets an Ingress / `LoadBalancer`; a `NetworkPolicy` that admits only the gateway and the other services to 8081–8088 is recommended. **Never publish 8081–8088.**
- Cloud Run: deploy the services with **internal‑only ingress** and the gateway with public ingress.
- Set `SHOPMCP_GATEWAY_OAUTH2_ISSUER` (and the Google redirect URI) to the public gateway URL, and supply the secrets as environment variables from the platform's secret store instead of the yml.

This network rule is the security boundary: there is no internal token, so a reachable service port means anyone can act as any user.

### 6.2 Running against the emulator

Set `SHOPMCP_FIREBASE_EMULATORHOST=127.0.0.1:9180` for every service to use a local Firestore emulator (the yml has no emulator host, so without it a service uses its real project). All services can share one emulator, because each one keeps its data under its own project id:

```bash
java -jar ~/.cache/firebase/emulators/cloud-firestore-emulator-*.jar --host=127.0.0.1 --port=9180
```

There is no FCM emulator. Start notification-service with `SHOPMCP_PUSH_SENDER=mock` as well, so it neither needs its key file nor sends real pushes; each push then shows up as a `Mock push sent` line in its log:

```bash
(cd notification-service && SHOPMCP_FIREBASE_EMULATORHOST=127.0.0.1:9180 SHOPMCP_PUSH_SENDER=mock \
  nohup java -jar target/notification-service-0.1.0-SNAPSHOT.jar > ../notification-service.log 2>&1 &)
```

**Firebase Auth emulator** (`firebase emulators:start --only auth`, port 9099). What each part does with it, as the code is written:

- **user-service (Admin SDK):** the Firebase Admin SDK honours `FIREBASE_AUTH_EMULATOR_HOST` on its own. With `FIREBASE_AUTH_EMULATOR_HOST=127.0.0.1:9099` in user-service's environment, user management (create, look up, claims, verified flag, revoke, disable) goes to the emulator, and custom tokens for Google sign‑in are made unsigned, as the emulator expects. ShopMCP's own `SHOPMCP_FIREBASE_EMULATORHOST` is only for Firestore (when it is set, user-service also skips its credentials file).
- **api-gateway (Firebase REST):** `SHOPMCP_GATEWAY_FIREBASEAUTH_IDENTITYTOOLKITURL` and `SHOPMCP_GATEWAY_FIREBASEAUTH_SECURETOKENURL` point it at the emulator (values in section 5). Sign‑up, the verification email, the `/oauth2/email-action` page, password sign‑in on the OAuth2 page, the code exchange and refresh can then run against the emulator (with user-service on it too): the gateway hands on the tokens Firebase returns without decoding them.
- **Using the tokens fails.** The gateway (the only component that validates tokens) is an OAuth2 resource server (`FirebaseJwtDecoders`, Nimbus) against `shopmcp.security.jwk-set-uri`, default Google's Secure Token JWKS (`https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com`). Emulator ID tokens are unsigned (no `kid`, not `RS256`), so every `/api/**` call with one gets `401`, including `GET /api/auth/me`. The only way round it is to set `SHOPMCP_SECURITY_JWKSETURI` (and, if needed, `SHOPMCP_SECURITY_ISSUERPREFIX`) in the gateway to a local JWKS and re‑sign the emulator's tokens with that key; nothing in this repo does that.

So the emulator is good for sign‑up, the verification link and the sign‑in error cases; the smoke test below (which uses the tokens) needs real Firebase Authentication.

The emulator never sends email. Its own `oobLink` opens the emulator's action page, which verifies the address without the gateway's expiry check. To test the gateway's page, read the link and open `/oauth2/email-action` with the same query (it carries `mode`, `oobCode` and the signed `continueUrl`):

```bash
EMAIL=asha@example.com
LINK=$(curl -s http://127.0.0.1:9099/emulator/v1/projects/<project-id>/oobCodes \
  | jq -r --arg e "$EMAIL" '[.oobCodes[] | select(.requestType=="VERIFY_EMAIL" and .email==$e)] | last | .oobLink')
open "http://localhost:8080/oauth2/email-action?${LINK#*\?}"
```

`<project-id>` is the auth project (`user-service-b2df9`). The page shows "Email verified"; a second open shows "Link not valid" (the code is used). To see the expiry, start the gateway with `SHOPMCP_GATEWAY_EMAILVERIFICATION_LINKTTL=1m`, sign up, wait two minutes and open the link: the "Link expired" form appears and sends a new link.

With real Firebase Authentication and section 2.2 done, the link arrives by email at the signed‑up address and opens the gateway's page directly.

## 7. Smoke test (end to end)

Bodies are built with `jq -n`, so the commands also work in the macOS default bash 3.2. There is no JSON sign‑in: `signin` below runs the OAuth2 PKCE flow headless (client `shopmcp-web`; nothing has to listen on the redirect URI, curl reads the code from the `Location` header).

Before you start:

- Use two addresses whose mail you can read (for example plus‑addresses of your own mailbox), because password sign‑in needs a verified email. Put them in `RAVI_EMAIL` and `ASHA_EMAIL`.
- Every sign‑in costs two credential requests (`POST /oauth2/authorize`, `POST /oauth2/token`) from the per‑IP bucket of 10 a minute. Start the gateway with `SHOPMCP_GATEWAY_RATELIMITS_AUTHPERMINUTE=60` for the test, or pause between steps.
- Put the bootstrap admin's credentials (the values user-service was started with, section 6) in `ADMIN_EMAIL` / `ADMIN_PASSWORD` in your shell; the bootstrap admin is created already verified.

```bash
GW=http://localhost:8080
REDIRECT_URI=http://localhost:5173/oauth2/callback
RAVI_EMAIL=<your-mailbox>+ravi@example.com
ASHA_EMAIL=<your-mailbox>+asha@example.com
json() { curl -s -H 'Content-Type: application/json' "$@"; }
signin() {
  local verifier challenge request_id code
  verifier=$(openssl rand -base64 48 | tr -d '\n=' | tr '+/' '-_')
  challenge=$(printf '%s' "$verifier" | openssl dgst -sha256 -binary | openssl base64 -A | tr -d '=' | tr '+/' '-_')
  request_id=$(curl -s "$GW/oauth2/authorize?response_type=code&client_id=shopmcp-web&redirect_uri=$(jq -rn --arg u "$REDIRECT_URI" '$u|@uri')&code_challenge=$challenge&code_challenge_method=S256" \
    | sed -n 's/.*name="request_id" value="\([^"]*\)".*/\1/p' | head -1)
  code=$(curl -s -o /dev/null -w '%{redirect_url}' -X POST $GW/oauth2/authorize \
    --data-urlencode "request_id=$request_id" --data-urlencode "email=$1" --data-urlencode "password=$2" \
    | sed -n 's/.*[?&]code=\([^&]*\).*/\1/p')
  curl -s -X POST $GW/oauth2/token --data-urlencode grant_type=authorization_code --data-urlencode client_id=shopmcp-web \
    --data-urlencode "code=$code" --data-urlencode "redirect_uri=$REDIRECT_URI" --data-urlencode "code_verifier=$verifier" \
    | jq -r .access_token
}

ADMIN=$(signin "$ADMIN_EMAIL" "$ADMIN_PASSWORD")

RAVI_ID=$(json -X POST $GW/api/auth/signup \
  -d "$(jq -nc --arg e "$RAVI_EMAIL" '{firstName:"Ravi",lastName:"Kumar",email:$e,password:"Ravi@2026",phone:"+919812345678"}')" | jq -r .userId)
json -X POST $GW/api/auth/signup \
  -d "$(jq -nc --arg e "$ASHA_EMAIL" '{firstName:"Asha",lastName:"Rao",email:$e,password:"Asha@2026",phone:"+919876543210"}')" | jq .
signin "$ASHA_EMAIL" "Asha@2026"
```

The last line prints `null`: the sign‑in page answered "Verify your email address first…" (`EMAIL_NOT_VERIFIED`), so no code was issued. **Open the verification link in both mails now** (within 24 hours; it opens the gateway's "Email verified" page when section 2.2 is done; a lost or expired link: `POST /api/auth/signup/verification-email` with the same email and password, or the form on the "Link expired" page), then continue:

```bash
RAVI=$(signin "$RAVI_EMAIL" "Ravi@2026")
VENDOR_ID=$(json -X POST $GW/api/vendors/apply -H "Authorization: Bearer $RAVI" \
  -d '{"storeName":"Acme Audio","description":"Budget audio gear","businessEmail":"sales@acme.in","businessPhone":"+919812345678","gstin":"29ABCDE1234F1Z5","pickupAddress":{"line1":"45 Residency Rd","city":"Bengaluru","state":"Karnataka","postalCode":"560025","country":"IN"}}' | jq -r .id)

json -X POST $GW/api/vendors/$VENDOR_ID/approve -H "Authorization: Bearer $ADMIN"
RAVI=$(signin "$RAVI_EMAIL" "Ravi@2026")

CAT=$(json -X POST $GW/api/categories -H "Authorization: Bearer $ADMIN" -d '{"name":"Earbuds","slug":"earbuds"}' | jq -r .id)
PROD=$(json -X POST $GW/api/products -H "Authorization: Bearer $RAVI" \
  -d "$(jq -nc --arg c "$CAT" '{categoryId:$c,sku:"ACME-EB-141",name:"Acme Buds 141",brand:"Acme",price:1299.00,mrp:2499.00,initialStock:50}')" | jq -r .id)

ASHA=$(signin "$ASHA_EMAIL" "Asha@2026")
json $GW/api/auth/me -H "Authorization: Bearer $ASHA" | jq -c '{emailVerified, roles}'
ADDR=$(json -X POST $GW/api/users/me/addresses -H "Authorization: Bearer $ASHA" \
  -d '{"fullName":"Asha Rao","phone":"+919876543210","line1":"12 MG Road","city":"Bengaluru","state":"Karnataka","postalCode":"560001","country":"IN","isDefault":true}' | jq -r .id)

json -X POST $GW/api/cart/items -H "Authorization: Bearer $ASHA" \
  -d "$(jq -nc --arg p "$PROD" '{productId:$p,quantity:2}')"
ORDER=$(json -X POST $GW/api/orders/checkout -H "Authorization: Bearer $ASHA" -H "Idempotency-Key: $(uuidgen)" \
  -d "$(jq -nc --arg a "$ADDR" '{addressId:$a}')" | jq -r .id)
json -X POST $GW/api/orders/$ORDER/pay -H "Authorization: Bearer $ASHA" -H "Idempotency-Key: $(uuidgen)" \
  -d '{"method":"CARD","cardToken":"tok_visa"}' | jq .status

json -X POST $GW/api/roles -H "Authorization: Bearer $ADMIN" \
  -d '{"name":"SUPPORT_AGENT","description":"Customer support","permissions":["users:read","orders:read","payments:read"]}'
curl -s -o /dev/null -w "%{http_code}\n" $GW/api/users -H "Authorization: Bearer $ASHA"
curl -s $GW/api/orders -H "Authorization: Bearer $RAVI" | jq .totalElements
json -X PATCH $GW/api/users/$RAVI_ID/roles -H "Authorization: Bearer $ADMIN" -d '{"role":"SUPPORT_AGENT","action":"GRANT"}'
RAVI=$(signin "$RAVI_EMAIL" "Ravi@2026")
curl -s $GW/api/orders -H "Authorization: Bearer $RAVI" | jq '[.content[].userId] | unique'
curl -s -o /dev/null -w "%{http_code}\n" -X POST $GW/api/orders/$ORDER/deliver -H "Authorization: Bearer $RAVI"
```

Expected results:

- Sign‑up answers `201` with `emailVerified: false` and `verificationEmailSent: true`; before the link is opened `signin` prints `null`. Opening the link shows "Email verified".
- `GET /api/auth/me` for Asha: `{"emailVerified":true,"roles":["USER"]}`.
- Payment status `SUCCEEDED`; the order is `CONFIRMED`.
- Asha (customer) gets `403` on `GET /api/users` (rule `users-read` needs `users:read`).
- Before the grant, Ravi's `GET /api/orders` returns `0`: without `orders:read` the endpoint shows only the caller's own orders.
- With `SUPPORT_AGENT` (which holds `orders:read`), the same `GET /api/orders` returns `200` with **all** orders, so the list contains Asha's user id. `POST /api/orders/{id}/deliver` returns `403` from the gateway (rule `orders-deliver` needs `orders:manage`).
- After a role change, sign in again (or use the refresh grant of `/oauth2/token`). A Firebase ID token keeps its claims for up to 60 minutes.

### 7.1 OAuth2 authorization code + PKCE (smoke step)

Reuses `GW`, `REDIRECT_URI` and Asha from above and shows each step of what `signin` does, plus the error cases.

```bash
VERIFIER=$(openssl rand -base64 48 | tr -d '\n=' | tr '+/' '-_')
CHALLENGE=$(printf '%s' "$VERIFIER" | openssl dgst -sha256 -binary | openssl base64 -A | tr -d '=' | tr '+/' '-_')
STATE=$(openssl rand -hex 16)
AUTHORIZE_URL="$GW/oauth2/authorize?response_type=code&client_id=shopmcp-web&redirect_uri=$(jq -rn --arg u "$REDIRECT_URI" '$u|@uri')&code_challenge=$CHALLENGE&code_challenge_method=S256&state=$STATE"

curl -s $GW/.well-known/oauth-authorization-server | jq -c .code_challenge_methods_supported
REQUEST_ID=$(curl -s "$AUTHORIZE_URL" | sed -n 's/.*name="request_id" value="\([^"]*\)".*/\1/p' | head -1)
LOCATION=$(curl -s -o /dev/null -w '%{redirect_url}' -X POST $GW/oauth2/authorize \
  --data-urlencode "request_id=$REQUEST_ID" --data-urlencode "email=$ASHA_EMAIL" --data-urlencode "password=Asha@2026")
CODE=$(printf '%s' "$LOCATION" | sed -n 's/.*[?&]code=\([^&]*\).*/\1/p')
printf '%s\n' "$LOCATION" | grep -q "state=$STATE" && echo "state ok"

TOKENS=$(curl -s -X POST $GW/oauth2/token \
  --data-urlencode grant_type=authorization_code --data-urlencode client_id=shopmcp-web \
  --data-urlencode "code=$CODE" --data-urlencode "redirect_uri=$REDIRECT_URI" \
  --data-urlencode "code_verifier=$VERIFIER")
OAUTH_TOKEN=$(echo "$TOKENS" | jq -r .access_token)
OAUTH_REFRESH=$(echo "$TOKENS" | jq -r .refresh_token)
curl -s $GW/api/auth/me -H "Authorization: Bearer $OAUTH_TOKEN" | jq -r .email
curl -s -X POST $GW/oauth2/token \
  --data-urlencode grant_type=authorization_code --data-urlencode client_id=shopmcp-web \
  --data-urlencode "code=$CODE" --data-urlencode "code_verifier=$VERIFIER" | jq -r .error
curl -s -o /dev/null -w "%{http_code} %{redirect_url}\n" \
  "$GW/oauth2/authorize?response_type=code&client_id=shopmcp-web&redirect_uri=$(jq -rn --arg u "$REDIRECT_URI" '$u|@uri')&code_challenge=$CHALLENGE&code_challenge_method=plain&state=$STATE"
curl -s -o /dev/null -w "%{http_code}\n" -X POST $GW/api/auth/logout -H "Authorization: Bearer $OAUTH_TOKEN"
curl -s $GW/api/auth/me -H "Authorization: Bearer $OAUTH_TOKEN" | jq -r .code
curl -s -X POST $GW/oauth2/token --data-urlencode grant_type=refresh_token --data-urlencode client_id=shopmcp-web \
  --data-urlencode "refresh_token=$OAUTH_REFRESH" | jq -r .error
```

Expected: `["S256"]`, `state ok`, Asha's email, `invalid_grant` (a code works once), `302` to the redirect URI with `error=invalid_request` (the `plain` method is rejected), `204` for logout, `TOKEN_REVOKED` (the same access token is rejected right after logout), then `invalid_grant` (logout revoked every refresh token). Run the token exchange within 60 seconds of the form post. A browser variant and every error case are in [api-gateway 03 §3.9](../03-api-gateway/03-api-endpoints.md#39-pkce-walkthrough-with-curl).

### 7.2 Google sign‑in (browser)

With section 2.1 done, open http://localhost:8080/swagger-ui.html, click **Authorize** → `oauth2` → **Authorize**. Swagger's client `shopmcp-swagger` goes straight to Google's account chooser (no ShopMCP page). Pick an allowed Google account; the first sign‑in creates the ShopMCP account. Back in Swagger, run `GET /api/auth/me`: `emailVerified` is `true` and `roles` is `["USER"]`. If the popup was left open for more than 10 minutes, it shows "Sign‑in expired" with **Start again**, which goes back to Google and still completes the Swagger sign‑in. For the web client, `open "$AUTHORIZE_URL"` (from 7.1, with a fresh challenge) shows the sign‑in page with **Continue with Google**.

Mock payment tokens:

| Token | Result |
|---|---|
| `tok_visa` | Succeeds |
| `tok_fail` | `402` with a `FAILED` payment |
| `tok_slow` | Succeeds after a delay |

## 8. Useful URLs

| URL | What |
|---|---|
| http://localhost:8080/swagger-ui.html | **Swagger UI for everything**: 9 documents, `api-gateway` (tag Authentication: signup, verification email, me, logout) first, then the 8 services through `/docs/<service>/v3/api-docs`. **Authorize** → `oauth2` signs in with Google; `bearerAuth` takes a pasted Firebase ID token |
| http://localhost:8080/.well-known/oauth-authorization-server | OAuth2 metadata (RFC 8414) |
| http://localhost:8081/swagger-ui.html (…8088) | Per‑service Swagger UI (direct, from the same machine only; calls without the gateway carry no `X-User-*` headers, so protected endpoints answer `401`) |
| http://localhost:8080/actuator/health | Gateway health |
| https://console.firebase.google.com | Per‑project Firestore data and Auth users |

## 9. Troubleshooting

| Symptom | Likely cause |
|---|---|
| `401` on every call | The gateway's `shopmcp.security.auth-project-id` differs from the project that issued the token, or the token expired (60 min) |
| `401 TOKEN_REVOKED` ("The access token was revoked. Sign in again.") | Expected after `POST /api/auth/logout`, after an admin disabled the account (within 30 s), or after a password change: the token was signed in before the user's sessions were revoked. Sign in again; refreshing does not help. Also returned for a token whose user no longer exists in Firebase (e.g. the Auth emulator was restarted) |
| After logout, `/api/auth/me` still returns the user | The gateway could not get the session status and accepted the signed token (fail‑open): look for the WARN `Session status unavailable, accepting the signed token` in the gateway log. Usual causes: user-service down or slow, or `shopmcp.gateway.services.user-service` wrong (e.g. `localhost` inside a container instead of the service name). With several gateway instances, one that did not serve the logout keeps accepting the token for up to `shopmcp.gateway.session-check.cache-ttl` (30 s) |
| `403` right after a role grant or vendor approval | The old token has stale claims. Sign in again |
| `403` on a new endpoint for every caller | No rule in `shopmcp.gateway.access.rules` matches it yet; a request that matches no rule is denied |
| Gateway fails at startup with `Invalid shopmcp.gateway.access configuration` | A rule or role names a permission missing from `permission-catalog`, an id is duplicated, or a `PERMISSION` rule has no `any-of` |
| `500 INTERNAL_ERROR` on a list call, service log shows `FAILED_PRECONDITION … requires an index` | Indexes not deployed or still building (section 3) |
| Service fails at startup reading credentials | It was not started from its module directory, or `shopmcp.firebase.credentials-path` is wrong |
| A service answers `401 UNAUTHORIZED` although the gateway accepted the token | The request did not come through the gateway (no `X-User-Id`), e.g. a direct call to 8081–8088 |
| The gateway gets connection refused (`503 DOWNSTREAM_UNAVAILABLE`) from services in Docker / Kubernetes | The services still bind `127.0.0.1`: run them with `SERVER_ADDRESS=0.0.0.0` on the private network, and point `shopmcp.gateway.services.*` / `shopmcp.services.*` at the service names |
| A service port (8081–8088) answers from another machine | `SERVER_ADDRESS=0.0.0.0` on a reachable host, or the port is published. Remove it: anyone reaching that port can act as any user |
| No admin account after startup (no `Bootstrap admin ready` in the user-service log) | `SHOPMCP_BOOTSTRAP_ADMIN_EMAIL` / `SHOPMCP_BOOTSTRAP_ADMIN_PASSWORD` were not set for user-service (section 6) |
| `503 DOWNSTREAM_UNAVAILABLE` from the gateway | The target service is down or its circuit breaker is open (closes after 30 s) |
| Sign‑in page says "Sign‑in is temporarily unavailable", signup returns `verificationEmailSent: false`, or the verification‑email resend gives `502 IDENTITY_PROVIDER_ERROR` | `shopmcp.gateway.firebase-auth.api-key` missing or wrong **in the gateway's configuration**, or Email/Password sign‑in is not enabled. When only the verification email fails: the domain of `shopmcp.gateway.oauth2.issuer` is not an authorized domain of the auth project (the signed `continueUrl` must be on one) |
| Sign‑in page says "Verify your email address first…" | The account's email is not verified (`EMAIL_NOT_VERIFIED`). Open the link from the sign‑up mail, or `POST /api/auth/signup/verification-email {email, password}` for a new one. Locally with the Auth emulator, read it from `/emulator/v1/projects/<project-id>/oobCodes` and open it on the gateway (section 6) |
| The verification link opens a Firebase page (`https://<project>.firebaseapp.com/__/auth/action…`) instead of the gateway's | The template's action URL is not set (section 2.2), so the expiry is not enforced |
| "Link expired" page | The link is older than `shopmcp.gateway.email-verification.link-ttl` (24 h), or Firebase itself expired the code. Enter the password on the page for a new link |
| "Link not valid" page | The link was already used, belongs to another email, its `continueUrl` was edited or cut off, `shopmcp.gateway.email-verification.signing-key` changed since it was sent, or it is a non‑verification email action (password reset) sent to the shared action URL |
| Gateway fails at startup with `shopmcp.gateway.email-verification.signing-key must have at least 32 characters` | The signing key in the yml or `SHOPMCP_GATEWAY_EMAILVERIFICATION_SIGNINGKEY` is too short |
| Verification resend gives `429 RATE_LIMITED` | Firebase throttles verification emails per account (`TOO_MANY_ATTEMPTS_TRY_LATER`), or the gateway's per‑IP bucket is empty |
| Sign‑in page says "The email or password is incorrect." for an account that exists in Firebase | The Firebase user has no user-service profile (created outside `POST /api/auth/signup`) |
| No **Continue with Google** button; Swagger Authorize shows the ShopMCP page | No `shopmcp.gateway.google.client-id` or `client-secret` in the gateway's configuration (section 2.1) |
| Google shows `Error 400: redirect_uri_mismatch` | `shopmcp.gateway.google.redirect-uri` (`http://localhost:8080/oauth2/google/callback`) is not an authorized redirect URI of the Google client, exactly |
| Google shows "Access blocked" / "has not completed the Google verification process" | The consent screen is in *Testing* and the account is not a test user: add it, or **Publish app** to allow every Google account |
| "Google rejected the sign-in. Please try again." | Wrong `shopmcp.gateway.google.client-secret`, or the Google code expired / was reused |
| `/oauth2/authorize` shows "The redirect address is not registered for this application." | `redirect_uri` is not in the client's `redirect-uris` in `shopmcp.gateway.oauth2.clients` (exact string, including port and path) |
| "Sign‑in expired" page with **Start again** | The authorization request is older than 10 minutes. Start again opens a new request with the same parameters, so the app (e.g. the Swagger popup) still completes |
| "Sign‑in expired" page without a button ("Go back to the app and start again.") | The request was already completed or cancelled, is older than `shopmcp.gateway.oauth2.authorization-restart-ttl` (24 h), the gateway restarted, or the form went to another gateway instance |
| `/oauth2/token` returns `invalid_grant` | Code older than 60 s or already used (also by a failed attempt), wrong `code_verifier`, different `client_id` or `redirect_uri`, or a different gateway instance issued the code |
| `/oauth2/token` returns `invalid_client` | `client_id` missing or not `shopmcp-web` / `shopmcp-mobile` / `shopmcp-swagger` |
| GitHub `409` on image upload | Concurrent commits on the branch. Avoid parallel uploads |
