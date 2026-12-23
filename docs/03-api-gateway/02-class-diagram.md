# API Gateway — Class Diagram

The gateway has two halves: the **edge** (filters, access rules, routes, rate limits) that every proxied request passes, and the **login server** (the account API, OAuth2 + PKCE with password or Continue with Google, and the verification‑link page) whose controllers answer `/api/auth/**`, `/oauth2/**` and `/.well-known/oauth-authorization-server` inside the gateway.

## 1. Edge: filters, access rules, rate limits

```mermaid
classDiagram
    direction LR

    class GatewayApplication {
        +main(String[] args)
    }

    class SecurityConfig {
        +gatewaySecurity(ServerHttpSecurity, ShopSecurity, CorsConfigurationSource, AccessRuleAuthorizationManager) SecurityWebFilterChain
        +corsConfigurationSource(GatewayProperties) CorsConfigurationSource
    }
    class RouteConfig {
        +shopRoutes(RouteLocatorBuilder, GatewayProperties) RouteLocator
    }
    class GatewayProperties {
        <<record>>
        ServiceUrls services
        List~String~ corsAllowedOrigins
        RateLimits rateLimits
    }

    class WebFilter {
        <<interface>>
        +filter(ServerWebExchange, WebFilterChain) Mono~Void~
    }
    class GlobalFilter {
        <<interface>>
        +filter(ServerWebExchange, GatewayFilterChain) Mono~Void~
    }

    class CorrelationIdFilter {
        +ORDER = HIGHEST_PRECEDENCE
        +filter(ServerWebExchange, WebFilterChain) Mono~Void~
    }
    class InternalPathBlockingFilter {
        +ORDER = HIGHEST_PRECEDENCE + 10
        +filter(ServerWebExchange, WebFilterChain) Mono~Void~
    }
    class StripInternalHeadersFilter {
        +ORDER = HIGHEST_PRECEDENCE + 15
        +filter(ServerWebExchange, WebFilterChain) Mono~Void~
    }
    class AuthRateLimitFilter {
        +ORDER = HIGHEST_PRECEDENCE + 30
        -InMemoryTokenBucketRateLimiter authLimiter
        -InMemoryTokenBucketRateLimiter pageLimiter
        +filter(ServerWebExchange, WebFilterChain) Mono~Void~
    }
    class RateLimitGlobalFilter {
        +ORDER = HIGHEST_PRECEDENCE + 100
        -InMemoryTokenBucketRateLimiter userLimiter
        +filter(ServerWebExchange, GatewayFilterChain) Mono~Void~
    }
    class ForwardedUserFilter {
        +ORDER = HIGHEST_PRECEDENCE + 100
        +filter(ServerWebExchange, GatewayFilterChain) Mono~Void~
    }
    class InternalHeaders {
        +USER_ID = X-User-Id
        +USER_EMAIL = X-User-Email
        +USER_NAME = X-User-Name
        +USER_ROLES = X-User-Roles
        +USER_PERMISSIONS = X-User-Permissions
        +FORWARDED_USER List~String~
    }
    class AccessLogGlobalFilter {
        +getOrder() LOWEST_PRECEDENCE
        +filter(ServerWebExchange, GatewayFilterChain) Mono~Void~
    }

    class InMemoryTokenBucketRateLimiter {
        -Cache~String, TokenBucket~ buckets
        +tryAcquire(String key) RateLimitDecision
    }
    class TokenBucket {
        +tryConsume(long nowNanos) boolean
        +secondsUntilNextToken(long nowNanos) long
    }
    class ClientKeyResolver {
        +ipKey(ServerWebExchange) Mono~String~
        +userKey(ServerWebExchange) Mono~String~
    }
    class RateLimitRejection {
        +reject(ServerWebExchange, RateLimitDecision) Mono~Void~
    }

    class AccessProperties {
        <<record>>
        List~PermissionDefinition~ permissionCatalog
        List~RoleDefinition~ roles
        List~AccessRule~ rules
    }
    class AccessPolicy {
        +match(HttpMethod, PathContainer) Optional~CompiledRule~
        +effectivePermissions(Jwt) Set~String~
    }
    class CompiledRule {
        <<record>>
        String id
        Set~HttpMethod~ methods
        List~PathPattern~ paths
        AccessLevel access
        +matches(HttpMethod, PathContainer) boolean
        +allows(Set~String~ permissions) boolean
    }
    class AccessRuleAuthorizationManager {
        +authorize(Mono~Authentication~, AuthorizationContext) Mono~AuthorizationResult~
    }
    class AccessLevel {
        <<enumeration>>
        PUBLIC
        AUTHENTICATED
        PERMISSION
    }
    class PermissionScope {
        <<enumeration>>
        DELEGABLE
        SYSTEM
        OWN
    }

    class ShopSecurity {
        +statelessResourceServer(ServerHttpSecurity) ServerHttpSecurity
    }
    class SessionCheckingJwtConverter {
        +convert(Jwt) Mono~AbstractAuthenticationToken~
    }
    class SessionGuard {
        +REVOKED_MESSAGE = The access token was revoked.
        -Cache~String, SessionStatusResponse~ statuses
        +check(Jwt) Mono~Jwt~
        +forget(String userId)
    }
    class SessionCheckProperties {
        <<record>>
        Duration cacheTtl
    }
    class SessionStatusResponse {
        <<record>>
        long tokensValidAfter
        boolean disabled
    }
    class JwtRoleConverter {
        +convert(Jwt) Mono~AbstractAuthenticationToken~
    }
    class ProblemDetailAuthenticationEntryPoint {
        +commence(ServerWebExchange, AuthenticationException) Mono~Void~
    }

    class FallbackController {
        +fallback(String service) Mono~Void~
    }
    class GlobalExceptionHandler {
        +handle(ServerWebExchange, Throwable) Mono~Void~
    }
    class ProblemDetailWriter {
        +write(ServerWebExchange, ProblemDetail) Mono~Void~
    }

    WebFilter <|.. CorrelationIdFilter
    WebFilter <|.. InternalPathBlockingFilter
    WebFilter <|.. StripInternalHeadersFilter
    WebFilter <|.. AuthRateLimitFilter
    GlobalFilter <|.. RateLimitGlobalFilter
    GlobalFilter <|.. ForwardedUserFilter
    GlobalFilter <|.. AccessLogGlobalFilter
    AuthRateLimitFilter --> InMemoryTokenBucketRateLimiter
    RateLimitGlobalFilter --> InMemoryTokenBucketRateLimiter
    InMemoryTokenBucketRateLimiter --> TokenBucket
    AuthRateLimitFilter --> ClientKeyResolver : ipKey
    RateLimitGlobalFilter --> ClientKeyResolver : userKey
    AuthRateLimitFilter --> RateLimitRejection
    RateLimitGlobalFilter --> RateLimitRejection
    SecurityConfig --> AccessRuleAuthorizationManager
    SecurityConfig --> ShopSecurity
    ShopSecurity --> SessionCheckingJwtConverter : jwtAuthenticationConverter
    ShopSecurity --> ProblemDetailAuthenticationEntryPoint
    SessionCheckingJwtConverter --> SessionGuard : check
    SessionCheckingJwtConverter --> JwtRoleConverter
    SessionGuard --> SessionCheckProperties : cacheTtl
    SessionGuard --> UserAuthClient : sessionStatus
    SessionGuard ..> SessionStatusResponse : caches
    ProblemDetailAuthenticationEntryPoint --> ProblemDetailWriter
    AccessRuleAuthorizationManager --> AccessPolicy
    AccessPolicy --> AccessProperties
    AccessPolicy --> CompiledRule : compiles
    CompiledRule --> AccessLevel
    AccessProperties --> PermissionScope
    ForwardedUserFilter --> AccessPolicy : effectivePermissions
    ForwardedUserFilter --> InternalHeaders : sets
    StripInternalHeadersFilter --> InternalHeaders : removes FORWARDED_USER
    InternalPathBlockingFilter --> ProblemDetailWriter
    GlobalExceptionHandler --> ProblemDetailWriter
    RouteConfig --> GatewayProperties
    GatewayApplication ..> SecurityConfig
    GatewayApplication ..> RouteConfig
```

## 2. Login server: account API, OAuth2 + PKCE, Continue with Google, verification links

```mermaid
classDiagram
    direction LR

    class AuthController {
        +signup(SignupRequest) Mono~SignupResponse~
        +resendVerificationEmail(VerificationEmailRequest) Mono~Void~
        +me(Mono~JwtAuthenticationToken~) Mono~CurrentUserResponse~
        +logout(Mono~JwtAuthenticationToken~) Mono~Void~
    }
    class OAuth2AuthorizationController {
        +authorize(responseType, clientId, redirectUri, codeChallenge, codeChallengeMethod, state, requestId) Mono~ResponseEntity~String~~
        +signIn(ServerWebExchange) Mono~ResponseEntity~String~~
        +google(String requestId) Mono~ResponseEntity~String~~
        +googleCallback(String state, String code, String error) Mono~ResponseEntity~String~~
        +cancel(ServerWebExchange) Mono~ResponseEntity~String~~
        -expired(String requestId) ResponseEntity~String~
        -expiredPage(Optional~String~ restartUri) ResponseEntity~String~
    }
    class EmailActionController {
        <<hidden from Swagger>>
        +handle(String mode, String oobCode, String continueUrl) Mono~ResponseEntity~String~~
        +resend(ServerWebExchange) Mono~ResponseEntity~String~~
    }
    class EmailVerificationService {
        +VERIFY_EMAIL_MODE = verifyEmail
        +verify(String mode, String oobCode, String continueUrl) Mono~VerificationOutcome~
    }
    class EmailLinkSigner {
        +ACTION_PATH = /oauth2/email-action
        -SecretKeySpec key
        -Duration linkTtl
        +linkTtl() Duration
        +continueUrl(String email) String
        +check(String email, String continueUrl) LinkStatus
    }
    class LinkStatus {
        <<enumeration>>
        VALID
        EXPIRED
        INVALID
    }
    class VerificationOutcome {
        <<sealed interface>>
    }
    class Verified {
        <<record>>
        String email
    }
    class Expired {
        <<record>>
        String email
    }
    class Invalid {
        <<record>>
    }
    class EmailVerificationProperties {
        <<record>>
        Duration linkTtl
        String signingKey
    }
    class OAuth2TokenController {
        +token(ServerWebExchange) Mono~ResponseEntity~OAuth2TokenResponse~~
        +oauth2Error(OAuth2Exception) ResponseEntity~OAuth2ErrorResponse~
    }
    class OAuth2MetadataController {
        +METADATA_PATH = /.well-known/oauth-authorization-server
        +metadata() Mono~AuthorizationServerMetadata~
    }

    class AuthService {
        +signup(SignupRequest) Mono~SignupResponse~
        +resendVerificationEmail(VerificationEmailRequest) Mono~Void~
        +signin(SigninRequest) Mono~TokenResponse~
        +signInWithGoogle(GoogleIdentity) Mono~TokenResponse~
        +refresh(String refreshToken) Mono~TokenResponse~
        +currentUser(Jwt) CurrentUserResponse
        +logout(String userId) Mono~Void~
    }
    class AuthorizationService {
        +start(AuthorizationParameters) AuthorizationOutcome
        +pending(String requestId) Mono~AuthorizationRequest~
        +signIn(String requestId, SigninRequest) Mono~String~
        +signInWithGoogle(String requestId, GoogleIdentity) Mono~String~
        +cancel(String requestId) Mono~String~
        +exchangeCode(clientId, code, redirectUri, codeVerifier) Mono~OAuth2TokenResponse~
        +refresh(String clientId, String refreshToken) Mono~OAuth2TokenResponse~
        +restartUri(String requestId) Optional~String~
        +restartUriForGoogleState(String state) Optional~String~
    }
    class AuthorizationStore {
        -Cache pendingRequests
        -Cache codes
        -Cache googleLogins
        -Cache restarts
        -Cache googleStateRequests
        +newId() String
        +savePending(AuthorizationRequest, AuthorizationParameters)
        +restart(String requestId) Optional~AuthorizationParameters~
        +requestIdForGoogleState(String state) Optional~String~
        +forgetRestart(String requestId)
        +pending(String) Optional~AuthorizationRequest~
        +takePending(String) Optional~AuthorizationRequest~
        +issueCode(AuthorizationGrant) String
        +redeemCode(String) Optional~AuthorizationGrant~
        +saveGoogleLogin(GoogleLogin) String
        +takeGoogleLogin(String state) Optional~GoogleLogin~
    }
    class GoogleSignInService {
        +enabled() boolean
        +start(AuthorizationRequest) String
        +takeLogin(String state) Optional~GoogleLogin~
        +complete(GoogleLogin, String code) Mono~String~
    }
    class GoogleLogin {
        <<record>>
        String requestId
        String codeVerifier
        String nonce
    }
    class GoogleOAuthClient {
        +exchangeCode(String code, String codeVerifier) Mono~String~
    }
    class GoogleIdTokenVerifier {
        -NimbusReactiveJwtDecoder decoder
        +verify(String idToken, String expectedNonce) Mono~GoogleIdentity~
    }
    class GoogleIdentity {
        <<record>>
        String subject
        String email
        boolean emailVerified
        String firstName
        String lastName
    }
    class GoogleProperties {
        <<record>>
        String clientId
        String clientSecret
        String redirectUri
        String authorizationUri
        String tokenUri
        String jwkSetUri
        List~String~ issuers
        Duration timeout
        +enabled() boolean
    }
    class RegisteredClients {
        +find(String clientId) Optional~RegisteredClient~
    }
    class Pkce {
        <<utility>>
        +S256
        +isValidChallenge(String) boolean
        +isValidVerifier(String) boolean
        +challengeOf(String verifier) String
        +matches(String verifier, String challenge) boolean
    }
    class OAuth2Properties {
        <<record>>
        String issuer
        Duration authorizationRequestTtl
        Duration authorizationCodeTtl
        Duration authorizationRestartTtl
        List~RegisteredClient~ clients
    }
    class RegisteredClient {
        <<record>>
        String clientId
        String name
        List~String~ redirectUris
        SignInMethod signIn
    }
    class SignInMethod {
        <<enumeration>>
        PAGE
        GOOGLE
    }
    class AuthorizationRequest {
        <<record>>
        String id
        String clientId
        String clientName
        String redirectUri
        String codeChallenge
        String state
        SignInMethod signIn
        +googleOnly() boolean
    }
    class AuthorizationOutcome {
        <<sealed interface>>
    }
    class Accepted {
        <<record>>
        AuthorizationRequest request
    }
    class Redirect {
        <<record>>
        String location
    }
    class Rejected {
        <<record>>
        String message
    }
    class AuthorizationParameters {
        <<record>>
        String responseType
        String clientId
        String redirectUri
        String codeChallenge
        String codeChallengeMethod
        String state
    }
    class AuthorizationGrant {
        <<record>>
        String clientId
        String redirectUri
        String codeChallenge
        TokenResponse tokens
    }
    class LoginPages {
        -boolean googleEnabled
        +signin(AuthorizationRequest, String email, String error) String
        +message(String heading, String text) String
        +message(String heading, String text, PageLink link) String
        +notice(String heading, String text) String
        +verificationExpired(String email, String text, String error) String
    }
    class PageLink {
        <<record>>
        String text
        String href
    }

    class IdentityToolkitClient {
        +signInWithPassword(String email, String password) Mono~FirebaseSession~
        +refresh(String refreshToken) Mono~FirebaseSession~
        +sendEmailVerification(String idToken, String continueUrl) Mono~Void~
        +checkActionCode(String oobCode) Mono~ActionCodeResponse~
        +applyActionCode(String oobCode) Mono~Void~
        +signInWithCustomToken(String customToken, String uid) Mono~FirebaseSession~
    }
    class ActionCodeResponse {
        <<record>>
        String email
        String requestType
    }
    class UserAuthClient {
        +createAccount(SignupRequest) Mono~AccountResponse~
        +establishSession(String userId, boolean signIn) Mono~SessionResponse~
        +federatedSession(FederatedSessionRequest) Mono~FederatedSessionResponse~
        +sessionStatus(String userId) Mono~SessionStatusResponse~
        +revokeSessions(String userId) Mono~Void~
    }
    class SignupResponse {
        <<record>>
        String userId
        String email
        boolean emailVerified
        boolean verificationEmailSent
    }
    class CurrentUserResponse {
        <<record>>
        String userId
        String email
        String name
        boolean emailVerified
        List~String~ roles
        List~String~ permissions
    }
    class FirebaseAuthProperties {
        <<record>>
        String apiKey
        String identityToolkitUrl
        String secureTokenUrl
        Duration timeout
    }
    class TokenResponse {
        <<record>>
        String accessToken
        String refreshToken
        String tokenType
        long expiresIn
        AuthUserResponse user
    }
    class OAuth2TokenResponse {
        <<record>>
        access_token
        token_type
        expires_in
        refresh_token
    }

    AuthController --> AuthService
    AuthController ..> SignupResponse : returns
    AuthController ..> CurrentUserResponse : returns
    OAuth2AuthorizationController --> AuthorizationService
    OAuth2AuthorizationController --> GoogleSignInService
    OAuth2AuthorizationController --> LoginPages
    OAuth2AuthorizationController ..> PageLink : Start again
    LoginPages ..> PageLink
    EmailActionController --> EmailVerificationService
    EmailActionController --> AuthService : resendVerificationEmail
    EmailActionController --> EmailLinkSigner : linkTtl
    EmailActionController --> LoginPages
    EmailVerificationService --> IdentityToolkitClient : checkActionCode, applyActionCode
    EmailVerificationService --> EmailLinkSigner : check
    EmailVerificationService ..> VerificationOutcome : returns
    VerificationOutcome <|.. Verified
    VerificationOutcome <|.. Expired
    VerificationOutcome <|.. Invalid
    EmailLinkSigner ..> LinkStatus : returns
    EmailLinkSigner --> EmailVerificationProperties
    EmailLinkSigner --> OAuth2Properties : issuer
    AuthService --> EmailLinkSigner : continueUrl
    IdentityToolkitClient ..> ActionCodeResponse : returns
    AuthorizationStore --> AuthorizationParameters : restarts
    GoogleSignInService --> AuthorizationStore : state → GoogleLogin
    GoogleSignInService --> GoogleOAuthClient
    GoogleSignInService --> GoogleIdTokenVerifier
    GoogleSignInService --> AuthorizationService : signInWithGoogle
    GoogleSignInService --> GoogleProperties
    AuthorizationStore --> GoogleLogin
    GoogleOAuthClient --> GoogleProperties
    GoogleIdTokenVerifier --> GoogleProperties
    GoogleIdTokenVerifier ..> GoogleIdentity : returns
    LoginPages --> GoogleProperties : enabled
    OAuth2TokenController --> AuthorizationService
    OAuth2MetadataController --> OAuth2Properties
    AuthorizationService --> AuthService
    AuthorizationService --> AuthorizationStore
    AuthorizationService --> RegisteredClients
    AuthorizationService ..> Pkce
    AuthorizationService ..> AuthorizationOutcome : returns
    AuthorizationOutcome <|.. Accepted
    AuthorizationOutcome <|.. Redirect
    AuthorizationOutcome <|.. Rejected
    AuthorizationStore --> AuthorizationGrant : one-time codes
    AuthorizationStore --> OAuth2Properties : TTLs
    RegisteredClients --> OAuth2Properties
    OAuth2Properties --> RegisteredClient
    RegisteredClient --> SignInMethod
    AuthorizationRequest --> SignInMethod
    AuthorizationStore --> AuthorizationRequest : pending
    AuthService --> IdentityToolkitClient
    AuthService --> UserAuthClient
    AuthService --> SessionGuard : forget on logout
    AuthService --> AccessPolicy : effectivePermissions
    AuthService ..> TokenResponse : returns
    AuthorizationService ..> OAuth2TokenResponse : returns
    IdentityToolkitClient --> FirebaseAuthProperties
    UserAuthClient --> FirebaseAuthProperties : timeout
```

## Class responsibilities

### Edge

| Class | Responsibility | Key detail |
|---|---|---|
| `SecurityConfig` | Security filter chain and CORS | Permits health, Swagger paths and `OPTIONS`; every other exchange goes to `AccessRuleAuthorizationManager`. Token decoding comes from `ShopSecurity.statelessResourceServer` (Firebase JWKS, `iss`, `aud`) |
| `ShopSecurity` | Stateless resource server | No session, CSRF, basic or form login; Firebase `ReactiveJwtDecoder` + `SessionCheckingJwtConverter`; `ProblemDetailAuthenticationEntryPoint` and the access‑denied handler for both the chain and the resource server. Built in `SecuritySupportConfig` |
| `SessionCheckingJwtConverter` | Revocation before authorities | `SessionGuard.check(jwt)` then `JwtRoleConverter`; a rejected check never reaches the rule table |
| `SessionGuard` | Reject revoked tokens | Status per user from a Caffeine cache (`expireAfterWrite = shopmcp.gateway.session-check.cache-ttl`, max 100,000) or `UserAuthClient.sessionStatus`. Revoked when `disabled` or `auth_time` (else `iat`) `< tokensValidAfter`; no `sub` or `USER_NOT_FOUND` → revoked; any other `ShopException` → accept the token, WARN, nothing cached (fail‑open). Rejects with `BadJwtException("The access token was revoked.")`. `forget(userId)` drops the entry (logout) |
| `SessionCheckProperties` | `shopmcp.gateway.session-check` | `cache-ttl` (`30s` in the yml); negative or missing → startup fails |
| `ProblemDetailAuthenticationEntryPoint` | `401` body | Message contains `revoked` → `TOKEN_REVOKED` "The access token was revoked. Sign in again."; contains `expired` → `TOKEN_EXPIRED`; else `UNAUTHORIZED`. Always `WWW-Authenticate: Bearer` |
| `RouteConfig` | Route table | Java routes with response/connect timeouts, a circuit breaker and GET retries per service, plus the `/docs/<service>/v3/api-docs` routes |
| `CorrelationIdFilter` | Trace IDs | Reads or generates `X-Correlation-Id`, sets it on the request and response, and in the Reactor context |
| `InternalPathBlockingFilter` | Hide internal API | `/internal` or `/internal/**` → 404 ProblemDetail without calling a route |
| `StripInternalHeadersFilter` | Prevent header spoofing | Removes client‑sent `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions` (`InternalHeaders.FORWARDED_USER`) from every request |
| `AuthRateLimitFilter` | Brute‑force protection | WebFilter, so it also covers the local auth controllers: per‑IP `auth-per-minute` bucket on `POST /api/auth/**`, `POST /oauth2/authorize`, `POST /oauth2/token`, `POST /oauth2/email-action/resend` and `/oauth2/google/callback`; per‑IP `user-per-minute` bucket on the other `/oauth2/**` paths and the metadata document |
| `RateLimitGlobalFilter` | Per‑user limit | GlobalFilter, so only proxied routes: bucket per JWT `sub`, IP when anonymous |
| `ForwardedUserFilter` | Identity for services | On proxied requests with a valid token adds `X-User-Id` (`sub`), `X-User-Email` / `X-User-Name` (URL‑encoded UTF‑8, omitted when absent), `X-User-Roles` and `X-User-Permissions` (effective permissions; both sorted, comma‑joined). Anonymous requests get none. There is no internal token |
| `AccessLogGlobalFilter` | One log line per proxied request | `method path status durationMs userId correlationId routeId`; never logs the `Authorization` header |
| `AccessPolicy` | Rule table and effective permissions | Validates `shopmcp.gateway.access` at startup (fails fast), first‑match lookup, system‑role permissions ∪ delegable claim ids |
| `AccessRuleAuthorizationManager` | The allow/deny decision | No rule → deny; `PUBLIC` → grant; `AUTHENTICATED` → any valid token; `PERMISSION` → any `any-of` entry present |
| `InMemoryTokenBucketRateLimiter` / `TokenBucket` | Rate limiting without Redis | One bucket per key in a Caffeine cache (idle buckets expire after 10 min, at most 100,000 keys), refilled per minute |
| `RateLimitRejection` | 429 response | `RATE_LIMITED` ProblemDetail + `Retry-After` |
| `FallbackController` | Circuit breaker fallback | `/fallback/{service}` → 503 ProblemDetail + `Retry-After` |
| `GlobalExceptionHandler` | Uniform errors | Every `ShopException`, validation error and unexpected error as RFC 9457 |

### Login server

| Class | Responsibility | Key detail |
|---|---|---|
| `AuthController` | `/api/auth/*` JSON API, Swagger tag `Authentication` | Signup `201 SignupResponse`; verification email `202`; `me` `200 CurrentUserResponse`; logout `204`. `me` and logout need a bearer token (Swagger security `oauth2` or `bearerAuth`) |
| `AuthService` | Account and sign‑in logic | Lower‑cases and trims emails. Signup creates the account, then signs in with the password and asks Firebase to send the verification email with a signed `continueUrl` from `EmailLinkSigner` (failure → `verificationEmailSent: false`, the account stays); the resend does the same. Password sign‑in and refresh go to Firebase first, then `establishSession`; when `claimsChanged` it refreshes once more so the new claims appear; maps user-service `USER_NOT_FOUND` to `INVALID_CREDENTIALS` / `INVALID_REFRESH_TOKEN`. Google sign‑in: `federatedSession` → `signInWithCustomToken`. `currentUser` reads only the JWT and `AccessPolicy`. `logout` revokes the refresh tokens in user-service, then `SessionGuard.forget(userId)` so the same access token is rejected on the next request |
| `IdentityToolkitClient` | Firebase REST | `POST /v1/accounts:signInWithPassword?key=`, `/v1/accounts:sendOobCode?key=` (`VERIFY_EMAIL` + `continueUrl`), `/v1/accounts:resetPassword?key=` with only `oobCode` (`checkActionCode`: returns `email`, `requestType`, changes nothing), `/v1/accounts:update?key=` with only `oobCode` (`applyActionCode`: marks the email verified), `/v1/accounts:signInWithCustomToken?key=` and `POST /v1/token?key=` (`grant_type=refresh_token`); maps Firebase error codes to gateway codes (`TOO_MANY_ATTEMPTS_TRY_LATER` on `sendOobCode` → `RATE_LIMITED`; `EXPIRED_OOB_CODE` → `VERIFICATION_LINK_EXPIRED`, any other `4xx` on the two code calls → `VERIFICATION_LINK_INVALID`) |
| `UserAuthClient` | user-service internal auth | `accounts`, `sessions`, `federated-sessions`, `users/{id}/session-status` (GET), `users/{id}/revocations`. Sends no token (user-service is reachable only on the private network); passes a downstream ProblemDetail (`code`, `title`, `detail`, `errors`) through; a `401` or `5xx` from user-service becomes `503 DOWNSTREAM_UNAVAILABLE` |
| `OAuth2AuthorizationController` | Authorization endpoint, Google endpoints and the sign‑in page | Validates via `AuthorizationService.start`; a `googleOnly()` request (client `sign-in: google`, Google configured) is redirected straight to Google, its Google cancel becomes `302 redirect_uri?error=access_denied` and its failures a plain "Cannot sign in" page; renders HTML with CSP + `no-store`; failed sign‑ins (password or Google) re‑render the page with a friendly message (e.g. for `EMAIL_NOT_VERIFIED`) and keep the request usable. When a request is gone, `expired(requestId)` (or, on the Google callback, `restartUriForGoogleState(state)`) renders "Sign‑in expired" `400`: with a **Start again** `PageLink` when restart parameters are still kept, otherwise "Go back to the app and start again." |
| `EmailActionController` | Verification link page (`@Hidden`, not in Swagger) | `GET /oauth2/email-action`: `Verified` → `200` "Email verified", `Expired` → `410` expired form, `Invalid` → `400` "Link not valid", a `ShopException` from Firebase (`5xx`, timeout) → `503` "Try again later". `POST /oauth2/email-action/resend` (form `email`, `password`): `200` "Check your email" ("…It works for 24 hours."), or the form again with a message: `400` (missing fields, wrong password, disabled or locked account), `429` (Firebase throttling, `RATE_LIMITED`), `503` when Firebase is down |
| `EmailVerificationService` | Verification decision | Only `mode=verifyEmail` with an `oobCode`, else `Invalid`. `checkActionCode` → `requestType` must be `VERIFY_EMAIL`; `EmailLinkSigner.check(email, continueUrl)`: `VALID` → `applyActionCode` → `Verified`; `EXPIRED` → `Expired(email)`; `INVALID` → `Invalid`. Firebase `VERIFICATION_LINK_EXPIRED` → `Expired("")`, `VERIFICATION_LINK_INVALID` → `Invalid`; other errors propagate |
| `EmailLinkSigner` | Signed, expiring `continueUrl` | `continueUrl(email)` = `{issuer}/oauth2/email-action?issued=<epoch seconds>&sig=<base64url HMAC‑SHA256(lower‑cased trimmed email + "\n" + issued)>`. `check`: missing/blank URL, missing or non‑numeric `issued`, missing or wrong `sig` (constant‑time compare), or `issued` more than 1 minute in the future → `INVALID`; older than `link-ttl` → `EXPIRED`; else `VALID` |
| `EmailVerificationProperties` | `shopmcp.gateway.email-verification` | `link-ttl` (`24h` in the yml, must be positive), `signing-key` (a random value in the yml, ≥ 32 characters); `toString` never prints the key |
| `GoogleSignInService` | Continue with Google | `start` saves a `GoogleLogin` (Google `code_verifier`, `nonce`) under a new `state` and builds the Google URL (`scope=openid email profile`, `S256`, `prompt=select_account`); `complete` exchanges the code, verifies the `id_token` and hands the `GoogleIdentity` to `AuthorizationService.signInWithGoogle` |
| `GoogleOAuthClient` | Google token endpoint | Form post with `client_id`, `client_secret`, `code_verifier`, `redirect_uri`; returns only `id_token`. `4xx` or no `id_token` → `GOOGLE_SIGN_IN_FAILED`, `5xx` → `DOWNSTREAM_UNAVAILABLE`, timeout `shopmcp.gateway.google.timeout` |
| `GoogleIdTokenVerifier` | `id_token` validation | Nimbus decoder on Google's JWKS; validates timestamps, `iss` ∈ `issuers`, `aud` contains the client id, then `nonce`; requires `email`. Any failure → `GOOGLE_SIGN_IN_FAILED` |
| `GoogleIdentity` / `GoogleLogin` | Records | `GoogleIdentity`: `sub`, `email`, `email_verified`, `given_name`, `family_name`. `GoogleLogin`: `requestId`, `codeVerifier`, `nonce` (`toString` hides them) |
| `GoogleProperties` | `shopmcp.gateway.google` | `enabled()` only when client id and secret are both set; `toString` never prints the secret |
| `OAuth2TokenController` | Token endpoint | Form‑encoded; `authorization_code` or `refresh_token`; `OAuth2Exception` → `{error, error_description}` with `no-store` |
| `OAuth2MetadataController` | Discovery | RFC 8414 document built once from `OAuth2Properties.issuer` |
| `AuthorizationService` | OAuth2 rules | Exact redirect URI match, `response_type=code`, `S256` challenge required, `state` ≤ 512 chars; issues the code after a successful password or Google sign‑in; checks client, redirect URI and verifier on redemption. `restartUri(requestId)` builds `/oauth2/authorize?response_type&client_id&redirect_uri&code_challenge&code_challenge_method&state` from the kept parameters; approving or cancelling a request forgets them |
| `AuthorizationStore` | Short‑lived state | Caffeine caches (max 10,000 entries each): pending requests (10 min), Google logins by `state` (10 min, removed on the callback), codes (60 s); `restarts` (request id → original `AuthorizationParameters`) and `googleStateRequests` (Google `state` → request id), both for `authorization-restart-ttl` (24 h). Ids and codes are 32 random bytes, base64url. `redeemCode` removes the code before any check, so a code works once even when the exchange fails |
| `RegisteredClients` | Client registry | From `shopmcp.gateway.oauth2.clients` (`client-id`, `name`, `redirect-uris`, `sign-in` = `page` default or `google`); refuses to start on a blank or duplicate id or a client without redirect URIs |
| `Pkce` | PKCE maths | Verifier `[A-Za-z0-9._~-]{43,128}`, challenge = base64url(SHA‑256(verifier)) without padding (43 chars), constant‑time compare |
| `LoginPages` | HTML | Fills `templates/oauth2/*.html` (`layout`, `signin`, `google-button`, `message`, `verification-expired`); adds the Continue with Google link only when Google is enabled; `message(…, PageLink)` adds a button link, `notice` is the non‑error tone, `verificationExpired` is the new‑link form; every value is HTML‑escaped. No sign‑up page |
