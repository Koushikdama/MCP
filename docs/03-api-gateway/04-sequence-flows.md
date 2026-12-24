# API Gateway — Sequence Flows

## 1. Authenticated request (happy path)

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant JW as user-service JWKS
    participant US as user-service
    participant E as Eureka
    participant CS as cart-service

    C->>GW: GET /api/cart (Bearer JWT)
    GW->>GW: add X-Correlation-Id
    GW->>GW: InternalPathBlocking - not internal
    GW->>GW: strip client-sent X-User-Id, X-User-Email, X-User-Name, X-User-Roles, X-User-Permissions
    opt public keys not cached
        GW->>JW: GET /.well-known/jwks.json
        JW-->>GW: JWKS (cached, refreshed on unknown kid)
    end
    GW->>GW: verify signature, exp, iss, aud
    opt session status of sub not cached (shopmcp.gateway.session-check.cache-ttl 30 s)
        GW->>US: GET /internal/auth/users/{sub}/session-status
        US-->>GW: 200 {tokensValidAfter, disabled false}
    end
    GW->>GW: SessionGuard - auth_time not before tokensValidAfter, not disabled - ok
    GW->>GW: rule cart needs cart:manage:own - USER role has it - ok
    GW->>GW: rate limit by sub - allowed
    GW->>E: resolve cart-service (cached registry)
    GW->>CS: GET /api/cart (X-Correlation-Id, X-User-Id, X-User-Email, X-User-Name, X-User-Roles, X-User-Permissions)
    CS->>CS: GatewayUserFilter - CurrentUser from X-User-* headers (no token check), load own cart
    CS-->>GW: 200 cart JSON
    GW-->>C: 200 cart JSON + X-Correlation-Id
```
**Notes:** only the gateway validates the token; cart-service trusts the `X-User-*` headers, which is safe because it is reachable only from the gateway ([02 §5.4](../01-cross-cutting/02-authentication-authorization.md#54-gateway-trust-model)). JWKS is fetched once and cached. A token with an unknown `kid` triggers a refresh, which is how key rotation works without restarts. In this build the keys are Google's Firebase signing keys and there is no Eureka: the gateway uses the base URL from `shopmcp.gateway.services`.

## 2. Public request (no token)

```mermaid
sequenceDiagram
    autonumber
    actor C as Guest
    participant GW as api-gateway
    participant PS as product-service
    C->>GW: GET /api/products?q=earbuds
    GW->>GW: rule catalog-public (GET) - PUBLIC, no token needed
    GW->>GW: rate limit by IP
    GW->>PS: forward
    PS-->>GW: 200 PageResponse
    GW-->>C: 200
```

## 3. Rejections at the edge

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant S as any service

    alt path starts with /internal/
        C->>GW: GET /internal/carts/{userId}
        GW-->>C: 404 RESOURCE_NOT_FOUND
    else expired token
        C->>GW: GET /api/orders (expired JWT)
        GW-->>C: 401 TOKEN_EXPIRED
    else token from before the last logout, or account disabled
        C->>GW: GET /api/orders (signed, unexpired JWT)
        GW->>GW: SessionGuard - auth_time before tokensValidAfter, or disabled
        GW-->>C: 401 TOKEN_REVOKED
    else USER calls a staff endpoint
        C->>GW: GET /api/users (roles USER)
        GW->>GW: rule users-read needs users:read - not in effective permissions
        GW-->>C: 403 FORBIDDEN
    else no rule matches
        C->>GW: DELETE /api/orders/{id} (valid JWT)
        GW-->>C: 403 FORBIDDEN (401 without a token)
    else too many requests
        C->>GW: POST /oauth2/authorize (11th credential post in a minute)
        GW-->>C: 429 RATE_LIMITED + Retry-After
    end
    Note over GW,S: In every branch the service is never called
```

## 4. Downstream failure → circuit breaker fallback

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant CB as CircuitBreaker orderCb
    participant OS as order-service
    participant FB as FallbackController

    C->>GW: GET /api/orders
    GW->>CB: execute route
    alt circuit CLOSED
        CB->>OS: forward
        OS--xCB: connection refused or timeout
        CB->>CB: record failure
        CB->>FB: forward:/fallback/order-service
    else circuit OPEN
        CB->>FB: short-circuit, no call to order-service
    end
    FB-->>C: 503 DOWNSTREAM_UNAVAILABLE + Retry-After 30
```

## 5. Chat request (long‑running, streamed)

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant GW as api-gateway
    participant CC as mcp-chat-client
    U->>GW: POST /api/chat/stream (JWT)
    GW->>GW: chat rate limit 20 per min
    GW->>CC: forward, response timeout 120 s
    CC-->>GW: text/event-stream (token, tool_call, ... events)
    GW-->>U: stream passed through unbuffered
    CC-->>GW: event done
    GW-->>U: stream closed
```
**Notes:** WebFlux streams SSE end to end without buffering. Do not add response‑body‑modifying filters to the chat route.

## 6. Staff request: rule table + forwarded permissions

```mermaid
sequenceDiagram
    autonumber
    actor S as Meera (USER + SUPPORT_AGENT)
    participant GW as api-gateway
    participant OS as order-service

    S->>GW: GET /api/orders (token roles USER SUPPORT_AGENT, permissions orders:read payments:read users:read)
    GW->>GW: effective permissions = USER permissions from yml + delegable claim ids
    GW->>GW: first match orders-read, any-of orders:read orders:read:own - ok
    GW->>OS: GET /api/orders + X-User-Id, X-User-Roles USER,SUPPORT_AGENT, X-User-Permissions cart:manage:own,...,orders:read,...
    OS->>OS: GatewayUserFilter - CurrentUser with roles and permissions in the security context
    OS->>OS: caller has orders:read - search every order
    OS-->>S: 200 page of all orders
    S->>GW: POST /api/orders/{id}/deliver
    GW->>GW: first match orders-deliver, any-of orders:manage - missing
    GW-->>S: 403 FORBIDDEN
    Note over GW,OS: order-service is not called. Without orders:read the same GET returns only the caller's orders
```

## 7. Sign up and the verification email (`POST /api/auth/signup`)

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant US as user-service
    participant FA as Firebase Auth (Admin SDK)
    participant FB as Firebase REST
    participant NS as notification-service
    actor M as User's mailbox

    C->>GW: POST /api/auth/signup {firstName, lastName, email, password, phone}
    GW->>GW: IP rate limit, rule auth-signup, Bean Validation
    alt invalid body
        GW-->>C: 400 VALIDATION_FAILED (user-service not called)
    else valid
        GW->>US: POST /internal/auth/accounts (email normalised)
        US->>US: password policy
        alt weak password
            US-->>GW: 400 WEAK_PASSWORD
            GW-->>C: 400 WEAK_PASSWORD (passed through)
        else email taken
            US->>FA: createUser
            FA-->>US: email exists
            US-->>GW: 409 EMAIL_ALREADY_EXISTS
            GW-->>C: 409 EMAIL_ALREADY_EXISTS (passed through)
        else created
            US->>FA: createUser uid UUID, emailVerified false, claims roles USER, permissions empty
            US->>US: write profile document
            US--)NS: WELCOME (fire-and-forget)
            US-->>GW: 201 UserResponse
            GW->>FB: POST /v1/accounts:signInWithPassword?key=WEB_API_KEY
            FB-->>GW: idToken (used only for the next call)
            GW->>GW: EmailLinkSigner.continueUrl(email) = {issuer}/oauth2/email-action?issued=NOW&sig=HMAC
            GW->>FB: POST /v1/accounts:sendOobCode?key=WEB_API_KEY {requestType VERIFY_EMAIL, idToken, continueUrl}
            alt Firebase accepted
                FB--)M: verification link
                GW-->>C: 201 {userId, email, emailVerified false, verificationEmailSent true}
            else any Firebase error
                GW-->>C: 201 {userId, email, emailVerified false, verificationEmailSent false}
            end
        end
    end
    opt link lost or verificationEmailSent false
        C->>GW: POST /api/auth/signup/verification-email {email, password}
        GW->>FB: signInWithPassword, then sendOobCode VERIFY_EMAIL with a newly signed continueUrl
        FB--)M: new verification link
        GW-->>C: 202 Accepted
    end
    Note over M,GW: the user opens the link, it goes to the gateway (§7.1)
```
**Notes:** the gateway holds only the Web API key, so it cannot create Firebase users or set claims; that stays in user-service with the Admin SDK. Sign‑up returns **no tokens**: the user signs in on the OAuth2 page (§8) after verifying. A failure to send the email never undoes the account. The resend endpoint returns `401 INVALID_CREDENTIALS` for a wrong password and `429 RATE_LIMITED` when Firebase throttles verification emails. Every Firebase or user-service call has the `shopmcp.gateway.firebase-auth.timeout` (15 s) limit; unreachable → `503 DOWNSTREAM_UNAVAILABLE`, too slow → `504 DOWNSTREAM_TIMEOUT`.

### 7.1 Opening the verification link (`GET /oauth2/email-action`)

Requires the Firebase action URL of the *Email address verification* template to be `{issuer}/oauth2/email-action` (see [03 §2.5](03-api-endpoints.md#25-verification-link-get-oauth2email-action-post-oauth2email-actionresend)); otherwise the link opens Firebase's hosted page and nothing below happens.

```mermaid
sequenceDiagram
    autonumber
    actor M as User (mail link in a browser)
    participant GW as api-gateway
    participant FB as Firebase REST

    M->>GW: GET /oauth2/email-action?mode=verifyEmail&oobCode&continueUrl
    GW->>GW: AuthRateLimitFilter - IP page bucket, rule oauth2-login
    alt mode is not verifyEmail or no oobCode
        GW-->>M: 400 "Link not valid"
    else
        GW->>FB: POST /v1/accounts:resetPassword?key=WEB_API_KEY {oobCode} (check only)
        alt EXPIRED_OOB_CODE
            FB-->>GW: 400
            GW-->>M: 410 "Link expired" form (email, password)
        else INVALID_OOB_CODE or other 4xx (used, unknown)
            FB-->>GW: 400
            GW-->>M: 400 "Link not valid"
        else 5xx or timeout
            GW-->>M: 503 "Try again later"
        else ok
            FB-->>GW: {email, requestType}
            GW->>GW: requestType VERIFY_EMAIL, sig matches email + issued, issued not in the future
            alt signature missing or wrong, other email, other requestType
                GW-->>M: 400 "Link not valid"
            else now later than issued + shopmcp.gateway.email-verification.link-ttl
                GW-->>M: 410 "Link expired" form, email prefilled (code not applied)
            else valid
                GW->>FB: POST /v1/accounts:update?key=WEB_API_KEY {oobCode} (apply)
                FB-->>GW: 200, emailVerified true
                GW-->>M: 200 "Email verified. You can sign in now."
            end
        end
    end
    opt expired: the user asks for a new link
        M->>GW: POST /oauth2/email-action/resend email, password
        GW->>GW: AuthRateLimitFilter - IP credential bucket
        GW->>FB: signInWithPassword, then sendOobCode VERIFY_EMAIL with a newly signed continueUrl
        alt sent
            GW-->>M: 200 "We sent a new verification link to EMAIL. It works for 24 hours."
        else wrong password, disabled, locked, throttled, Firebase down
            GW-->>M: 400 / 429 / 503 form again with the message
        end
    end
```
**Notes:** the expiry counts from `issued`, the time the gateway asked Firebase to send the email, and is enforced only by the gateway: the HMAC key (`shopmcp.gateway.email-verification.signing-key`) never leaves it, so a user cannot extend a link by editing `issued`. An expired link is never applied, so it cannot be used later either. Sign‑in stays refused with `EMAIL_NOT_VERIFIED` until a valid link is opened.

## 8. OAuth2 authorization code + PKCE (email and password)

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant App as App (shopmcp-web)
    participant B as Browser
    participant GW as api-gateway
    participant ST as AuthorizationStore
    participant FB as Firebase REST
    participant US as user-service

    App->>App: code_verifier = 64 random base64url chars, code_challenge = BASE64URL(SHA256(verifier)), state
    App->>B: open /oauth2/authorize?response_type=code&client_id&redirect_uri&code_challenge&code_challenge_method=S256&state
    B->>GW: GET /oauth2/authorize
    GW->>GW: client_id registered, redirect_uri exact match
    alt unknown client or redirect_uri
        GW-->>B: 400 error page, no redirect
    else plain method, no challenge, or response_type not code
        GW-->>B: 302 redirect_uri?error=invalid_request or unsupported_response_type&state
    else valid
        GW->>ST: savePending(request_id, client, redirect_uri, challenge, state) TTL 10 min, original parameters kept shopmcp.gateway.oauth2.authorization-restart-ttl
        GW-->>B: 200 sign-in page (CSP, no-store, hidden request_id, Continue with Google if enabled)
    end
    U->>B: email + password
    B->>GW: POST /oauth2/authorize request_id, email, password
    GW->>GW: AuthRateLimitFilter - IP bucket
    GW->>ST: pending(request_id)
    GW->>FB: POST /v1/accounts:signInWithPassword?key=WEB_API_KEY
    alt INVALID_LOGIN_CREDENTIALS, EMAIL_NOT_FOUND, INVALID_PASSWORD, USER_DISABLED, TOO_MANY_ATTEMPTS
        FB-->>GW: 400
        GW-->>B: 400 sign-in page with the error, request_id still valid
    else password accepted
        FB-->>GW: localId, idToken, refreshToken, expiresIn
        GW->>US: POST /internal/auth/sessions {userId localId, signIn true}
        US->>US: profile exists, ACTIVE, Firebase emailVerified
        alt email not verified
            US-->>GW: 403 EMAIL_NOT_VERIFIED
            GW-->>B: 400 sign-in page "Verify your email address first. Open the link we emailed you when you signed up, then sign in again."
        else profile missing or DISABLED
            US-->>GW: 404 USER_NOT_FOUND or 403 ACCOUNT_DISABLED
            GW-->>B: 400 sign-in page "The email or password is incorrect." or "This account is disabled."
        else ok
            US-->>GW: 200 {user, claimsChanged}
            opt claimsChanged is true
                GW->>FB: POST /v1/token?key=WEB_API_KEY grant_type refresh_token
                FB-->>GW: id_token with the new roles and permissions claims
            end
            GW->>ST: takePending(request_id), issueCode(grant with tokens) TTL 60 s
            GW-->>B: 302 redirect_uri?code=CODE&state=STATE
        end
    end
    B->>App: callback with code and state
    App->>App: state matches
    App->>GW: POST /oauth2/token grant_type=authorization_code, code, redirect_uri, client_id, code_verifier
    GW->>ST: redeemCode(code) - removed now, works once
    GW->>GW: same client_id, same redirect_uri, SHA256(verifier) equals challenge
    alt any check fails
        GW-->>App: 400 {error invalid_grant, error_description}
    else ok
        GW-->>App: 200 {access_token, token_type Bearer, expires_in, refresh_token} no-store
    end
    App->>GW: GET /api/users/me Bearer access_token
```
**Notes:**
- The password is typed only into the gateway's page. The app gets a code, which is useless without the verifier that never left the app, so a stolen redirect (a malicious app registered for the same custom scheme, a leaked log line) does not yield tokens.
- **Unverified accounts cannot sign in.** Firebase accepts the password, but user-service refuses the session with `403 EMAIL_NOT_VERIFIED`, so no code is issued. The user opens the link from §7 (or requests a new one) and signs in again with the same `request_id` while it lives.
- Swagger UI's **Authorize** button uses client `shopmcp-swagger` (redirect `http://localhost:8080/swagger-ui/oauth2-redirect.html`, PKCE), which is registered with `sign-in: google`: it never sees this page and goes straight to Google (§9).
- `POST /oauth2/cancel` consumes the pending request and answers `302 redirect_uri?error=access_denied&state=…`.
- An expired `request_id` on the form post (or any other sign‑in step) gives the "Sign‑in expired" page with **Start again** (§8.1).
- The tokens are obtained from Firebase at sign‑in and held with the code for at most 60 s. `AuthorizationStore` is in memory: with several gateway instances the authorize, form post, Google callback and token calls must reach the same instance, or the store must be shared.

### 8.1 Expired sign‑in request: Start again

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant App as App (e.g. Swagger UI popup)
    participant B as Browser
    participant GW as api-gateway
    participant ST as AuthorizationStore

    Note over App,ST: GET /oauth2/authorize stored the pending request (10 min) and its parameters under request_id (shopmcp.gateway.oauth2.authorization-restart-ttl, 24 h)
    U->>B: returns after more than 10 minutes, submits the form (or cancel, Google callback, …)
    B->>GW: POST /oauth2/authorize request_id, email, password
    GW->>ST: pending(request_id)
    ST-->>GW: empty (expired)
    GW->>ST: restart(request_id)
    alt parameters kept (not completed, not cancelled, within shopmcp.gateway.oauth2.authorization-restart-ttl)
        ST-->>GW: response_type, client_id, redirect_uri, code_challenge, code_challenge_method, state
        GW-->>B: 400 "Sign-in expired" - "This sign-in request has expired. Start again to sign in." + Start again link
        U->>B: click Start again
        B->>GW: GET /oauth2/authorize?response_type&client_id&redirect_uri&code_challenge&code_challenge_method&state (same values)
        GW->>ST: savePending(new request_id) TTL 10 min
        alt page client
            GW-->>B: 200 sign-in page
        else google-only client (shopmcp-swagger)
            GW-->>B: 302 to Google (§9)
        end
        Note over App,GW: same code_challenge and state, so the app finishes with its own code_verifier at /oauth2/token
    else unknown, completed, cancelled or too old
        ST-->>GW: empty
        GW-->>B: 400 "Sign-in expired" - "This sign-in request has expired. Go back to the app and start again."
    end
```
**Notes:** on the Google callback the gateway has only Google's `state`; it looks up the `request_id` saved for that `state` (`requestIdForGoogleState`, same TTL) and then the parameters. Approving or cancelling a request forgets its parameters, so a finished request can never be restarted. The kept parameters are in memory: a gateway restart drops them.

## 9. Continue with Google

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant App as App
    participant B as Browser
    participant GW as api-gateway
    participant ST as AuthorizationStore
    participant G as Google (accounts + oauth2 token + JWKS)
    participant US as user-service
    participant FB as Firebase REST

    Note over App,GW: GET /oauth2/authorize validated as in §8, pending request_id stored
    alt client sign-in page (shopmcp-web, shopmcp-mobile)
        GW-->>B: sign-in page
        U->>B: click Continue with Google
        B->>GW: GET /oauth2/google?request_id=…
    else client sign-in google (shopmcp-swagger) and Google configured
        Note over GW: /oauth2/authorize redirects to Google itself, no ShopMCP page
    end
    alt google client-id or client-secret not set
        GW-->>B: 404 "Google sign-in is not available."
    else request_id unknown or expired
        GW-->>B: 400 "Sign-in expired" page (Start again when kept, §8.1)
    else ok
        GW->>ST: saveGoogleLogin(request_id, google code_verifier, nonce) under new state, TTL 10 min
        GW-->>B: 302 accounts.google.com/o/oauth2/v2/auth?response_type=code&client_id&redirect_uri&scope=openid email profile&state&nonce&code_challenge&S256&prompt=select_account
    end
    B->>G: Google account chooser and consent
    G-->>B: 302 shopmcp.gateway.google.redirect-uri?state&code (or &error)
    B->>GW: GET /oauth2/google/callback?state&code
    GW->>GW: AuthRateLimitFilter - IP credential bucket
    GW->>ST: takeGoogleLogin(state) - removed now, works once
    alt unknown or expired state
        GW->>ST: requestIdForGoogleState(state), restart(request_id)
        GW-->>B: 400 "Sign-in expired" page (Start again when kept, §8.1)
    else error or no code, page client
        GW-->>B: 200 sign-in page "Google sign-in was cancelled. Choose a way to sign in."
    else error or no code, google-only client
        GW->>ST: takePending(request_id)
        GW-->>B: 302 redirect_uri?error=access_denied&state
    else code
        GW->>G: POST oauth2.googleapis.com/token code, redirect_uri, client_id, client_secret, code_verifier
        alt Google 4xx or no id_token
            GW-->>B: 400 sign-in page (GOOGLE_SIGN_IN_FAILED)
        else Google 5xx
            GW-->>B: 503 sign-in page "Sign-in is temporarily unavailable."
        else id_token
            GW->>G: JWKS (cached)
            GW->>GW: verify signature, exp, iss accounts.google.com, aud = client id, nonce, email present
            alt verification fails
                GW-->>B: 400 sign-in page (GOOGLE_SIGN_IN_FAILED)
            else GoogleIdentity
                GW->>US: POST /internal/auth/federated-sessions {provider google.com, subject, email, emailVerified, firstName, lastName}
                US->>US: find link, or link same email, or create the account (first Google sign-in), session checks
                alt DISABLED or Google email not verified
                    US-->>GW: 403 ACCOUNT_DISABLED or EMAIL_NOT_VERIFIED
                    GW-->>B: 400 sign-in page with the message
                else ok
                    US-->>GW: 200 {customToken, user, created}
                    GW->>FB: POST /v1/accounts:signInWithCustomToken?key=WEB_API_KEY {token, returnSecureToken true}
                    FB-->>GW: idToken (stored roles and permissions claims), refreshToken, expiresIn
                    GW->>ST: takePending(request_id), issueCode(grant with tokens) TTL 60 s
                    GW-->>B: 302 redirect_uri?code=CODE&state=STATE
                end
            end
        end
    end
    B->>App: callback with code and state, then POST /oauth2/token as in §8
```
**Notes:**
- For a Google‑only client (`shopmcp-swagger`) every "sign-in page with the message" above is a plain "Cannot sign in" message page instead, because there is no form to return to. Without Google configured such a client falls back to the sign‑in page.
- Two PKCE pairs are in play: the app's (app ↔ gateway, checked at `/oauth2/token`) and the gateway's own (gateway ↔ Google, sent in the token request). The `nonce` binds Google's `id_token` to this login, the `state` to this browser round trip.
- Google tokens and the client secret never leave the gateway; user-service sees only the verified identity, and Firebase's own Google provider is not used.
- The redirect URI sent to Google is `shopmcp.gateway.google.redirect-uri` (`{issuer}/oauth2/google/callback`); it must be registered on the Google OAuth web client, or Google shows `redirect_uri_mismatch`.

## 10. Token refresh

```mermaid
sequenceDiagram
    autonumber
    actor C as OAuth2 client
    participant GW as api-gateway
    participant FB as Firebase REST
    participant US as user-service

    C->>GW: POST /oauth2/token grant_type=refresh_token, refresh_token, client_id
    GW->>GW: client_id registered, else 401 invalid_client
    GW->>FB: POST /v1/token?key=WEB_API_KEY grant_type refresh_token
    alt TOKEN_EXPIRED, INVALID_REFRESH_TOKEN, USER_NOT_FOUND
        GW-->>C: 400 invalid_grant
    else accepted
        FB-->>GW: user_id, id_token, refresh_token, expires_in
        GW->>US: POST /internal/auth/sessions {userId user_id, signIn false}
        alt profile missing or DISABLED
            GW-->>C: 400 invalid_grant
        else active
            US-->>GW: 200 {user, claimsChanged}
            opt claimsChanged is true
                GW->>FB: refresh once more for the new claims
            end
            GW-->>C: 200 {access_token, token_type, expires_in, refresh_token}
        end
    end
```
**Notes:** refresh is where role changes (vendor approval, a custom role grant) reach the token. `signIn: false` keeps `lastLoginAt` unchanged and skips the email‑verification check. A `5xx` from Firebase or user-service is `503 temporarily_unavailable`. There is no JSON refresh endpoint.

## 11. Current user and logout

```mermaid
sequenceDiagram
    autonumber
    actor C as Client (or Swagger after Authorize)
    participant GW as api-gateway
    participant US as user-service
    participant FA as Firebase Auth (Admin SDK)

    C->>GW: GET /api/auth/me Bearer ID token
    GW->>GW: validate JWT, rule auth-session AUTHENTICATED
    GW->>GW: AccessPolicy effective permissions from roles + delegable claim ids
    GW-->>C: 200 {userId, email, name, emailVerified, roles, permissions}
    C->>GW: POST /api/auth/logout Bearer ID token
    GW->>GW: IP rate limit, validate JWT, SessionGuard, rule auth-session
    GW->>US: POST /internal/auth/users/{sub}/revocations
    US->>FA: revokeRefreshTokens(uid)
    Note over FA: tokensValidAfterTimestamp = now
    US-->>GW: 204
    GW->>GW: SessionGuard.forget(sub) - drop cached status
    GW-->>C: 204 No Content
```
**Notes:** `/me` makes no downstream call except the session‑status lookup when the user's status is not cached. After logout every refresh token of the user fails at `/oauth2/token` with `invalid_grant`, and the ID token is rejected on the next request (§11.1).

### 11.1 Request with the old token after logout

```mermaid
sequenceDiagram
    autonumber
    actor C as Client
    participant GW as api-gateway
    participant US as user-service
    participant FA as Firebase Auth (Admin SDK)

    C->>GW: GET /api/auth/me (same ID token, still before exp)
    GW->>GW: verify signature, exp, iss, aud - ok
    GW->>GW: SessionGuard - no cached status for sub (cleared by logout)
    GW->>US: GET /internal/auth/users/{sub}/session-status
    alt user-service answers
        US->>FA: getUser(uid)
        FA-->>US: tokensValidAfterTimestamp (ms), disabled
        US-->>GW: 200 {tokensValidAfter: epoch seconds, disabled}
        GW->>GW: cache status for shopmcp.gateway.session-check.cache-ttl
        GW->>GW: token auth_time (else iat) is before tokensValidAfter
        GW-->>C: 401 TOKEN_REVOKED "The access token was revoked. Sign in again."
    else user deleted
        US-->>GW: 404 USER_NOT_FOUND
        GW-->>C: 401 TOKEN_REVOKED
    else user-service down, timeout or other error
        US--xGW: 5xx / timeout
        GW->>GW: WARN Session status unavailable, accepting the signed token
        GW-->>C: 200 (fail-open, nothing cached)
    end
    C->>GW: GET /oauth2/authorize ... (sign in again)
    Note over C,GW: The new ID token has auth_time after tokensValidAfter and passes
```

**Notes:**
- Same rule as Firebase's `verifyIdToken(token, checkRevoked = true)`: revoked when the account is disabled or `auth_time` is earlier than `tokensValidAfter` (both in whole seconds). `auth_time` is the original sign‑in time and survives refreshes, so an ID token refreshed before the logout is also rejected.
- Logout clears the cache only on the gateway instance that served it. With several instances, another one rejects the token once its cached status (at most `shopmcp.gateway.session-check.cache-ttl`, 30 s, old) expires. The same delay applies to disabling a user, which goes through user-service and never touches the gateway cache.
- Role and permission changes are **not** revocation: they still reach the token at the next refresh or sign‑in. Disable the user to cut access at once.
- Downstream services do not repeat the check; they are reachable only through the gateway.
