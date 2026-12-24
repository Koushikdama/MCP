# 05 — Error Code Registry

Stable codes, the contract between services, clients and MCP tools. `type` URI = `https://shopmcp.dev/errors/<code in lower-kebab-case>`.
**Adding a code:** add it here first, then use it in code. **Never rename or reuse** a code.

## Common (each service's `exception/ErrorCode`)
| Code | HTTP | When |
|---|---|---|
| `VALIDATION_FAILED` | 400 | Bean Validation failure (`errors[]` populated) |
| `MALFORMED_REQUEST` | 400 | Unreadable JSON, wrong type, missing body |
| `UNAUTHORIZED` | 401 | Missing or invalid token at the gateway; in a service, no `X-User-Id` from the gateway on an endpoint that needs a user |
| `TOKEN_EXPIRED` | 401 | JWT `exp` passed. **Gateway only**: services validate no token |
| `FORBIDDEN` | 403 | Role not allowed |
| `RESOURCE_NOT_FOUND` | 404 | Unknown route |
| `METHOD_NOT_ALLOWED` | 405 | Wrong HTTP method |
| `IDEMPOTENCY_KEY_MISSING` | 400 | Required `Idempotency-Key` header absent |
| `IDEMPOTENCY_KEY_REUSED` | 422 | Same key, different request body |
| `IDEMPOTENCY_REQUEST_IN_PROGRESS` | 409 | Same key arrives while the first request is still running (`Retry-After: 1`) |
| `RATE_LIMITED` | 429 | Gateway or chat rate limit |
| `INTERNAL_ERROR` | 500 | Unexpected exception (details logged, not returned) |
| `DOWNSTREAM_UNAVAILABLE` | 503 | Called service is down or its circuit is open |
| `DOWNSTREAM_TIMEOUT` | 504 | Called service timed out |

## api-gateway (auth endpoints `/api/auth/*`)
| Code | HTTP | When |
|---|---|---|
| `TOKEN_REVOKED` | 401 | **Any request with a bearer token**, public routes included. The signature and `exp` are valid, but the gateway's revocation check (`SessionGuard`) found the account disabled in Firebase, the token's `auth_time` (else `iat`) earlier than the user's `tokensValidAfter` (logout or another refresh‑token revocation), or no such user (user-service `404 USER_NOT_FOUND`, or no `sub`). Detail "The access token was revoked. Sign in again." The client must sign in again; refreshing does not help. Only the gateway returns it; services do not repeat the check. If user-service cannot be asked, the token is accepted instead |
| `INVALID_CREDENTIALS` | 401 | Signin: Firebase rejected the email or password (`INVALID_LOGIN_CREDENTIALS`, `EMAIL_NOT_FOUND`, `INVALID_PASSWORD`, `INVALID_EMAIL`, `MISSING_PASSWORD`), or user-service answered `404 USER_NOT_FOUND` for the Firebase account. Same response for every case |
| `INVALID_REFRESH_TOKEN` | 401 | Refresh: Firebase rejected the refresh token (`TOKEN_EXPIRED`, `INVALID_REFRESH_TOKEN`, `USER_NOT_FOUND`, `INVALID_GRANT_TYPE`, `MISSING_REFRESH_TOKEN`; revoked tokens show as `TOKEN_EXPIRED`), or user-service answered `404 USER_NOT_FOUND` |
| `ACCOUNT_DISABLED` | 403 | Firebase `USER_DISABLED`. user-service's own `403 ACCOUNT_DISABLED` from `/internal/auth/sessions` is passed through with the same code |
| `ACCOUNT_LOCKED` | 423 | Firebase `TOO_MANY_ATTEMPTS_TRY_LATER` (Firebase's throttling; no custom counter) |
| `IDENTITY_PROVIDER_ERROR` | 502 | Any other Firebase `4xx` on sign‑in or refresh, e.g. a missing or invalid `shopmcp.gateway.firebase-auth.api-key` |
| `VERIFICATION_LINK_INVALID` | 400 | Internal to `GET /oauth2/email-action`: Firebase rejected the action code (used, unknown, malformed). Shown as the "Link not valid" page, never returned as JSON |
| `VERIFICATION_LINK_EXPIRED` | 400 | Internal to `GET /oauth2/email-action`: Firebase `EXPIRED_OOB_CODE`. Shown as the `410` expired‑link page, never returned as JSON |

- user-service ProblemDetails from `/internal/auth/accounts` and `/internal/auth/sessions` (`EMAIL_ALREADY_EXISTS`, `WEAK_PASSWORD`, `VALIDATION_FAILED`, `ACCOUNT_DISABLED`) reach the client unchanged. A `401` or `5xx` from user-service becomes `503 DOWNSTREAM_UNAVAILABLE`; Firebase or user-service unreachable → `503 DOWNSTREAM_UNAVAILABLE`, too slow → `504 DOWNSTREAM_TIMEOUT`.
- **OAuth2 endpoints** (`/oauth2/token`) do not use these codes. They answer with RFC 6749 errors `{ "error", "error_description" }`: `invalid_request`, `invalid_client` (401), `invalid_grant`, `unsupported_grant_type`, `temporarily_unavailable` (503). `/oauth2/authorize` redirects with `error=invalid_request`, `unsupported_response_type` or `access_denied`, or shows an HTML error page when the client or redirect URI is unknown. See [api-gateway endpoints §3](../03-api-gateway/03-api-endpoints.md#3-oauth2-authorization-code--pkce).

## user-service
| Code | HTTP | When |
|---|---|---|
| `EMAIL_ALREADY_EXISTS` | 409 | Signup with a registered email (`POST /internal/auth/accounts`, passed through by the gateway) |
| `INVALID_CREDENTIALS` | 401 | Original design: wrong email or password on signin. In this build signin is the gateway's (above); user-service uses it only internally while checking the current password, which surfaces as `CURRENT_PASSWORD_INCORRECT` |
| `ACCOUNT_DISABLED` | 403 | Session check (`POST /internal/auth/sessions`) for a disabled user, on signin, refresh and the OAuth2 flow |
| `EMAIL_NOT_VERIFIED` | 403 | Password sign-in session (`POST /internal/auth/sessions` with `signIn: true`) while the Firebase email is not verified yet (refresh is not checked), or `POST /internal/auth/federated-sessions` with `emailVerified: false`. Title "Email not verified", detail "Verify your email address before signing in. Check your inbox for the verification link." |
| `ACCOUNT_LOCKED` | 423 | Original design: 5 failed signins, locked for 15 minutes. In this build returned by the gateway on signin (Firebase throttling), and by user-service on change password when Firebase throttles the current‑password check |
| `INVALID_REFRESH_TOKEN` | 401 | Original design: unknown, expired, revoked or reused refresh token. In this build returned by the gateway |
| `WEAK_PASSWORD` | 400 | Password policy not met |
| `CURRENT_PASSWORD_INCORRECT` | 400 | Change password with the wrong current password |
| `USER_NOT_FOUND` | 404 | Unknown user id. From `GET /internal/auth/users/{userId}/session-status` the gateway turns it into `401 TOKEN_REVOKED` |
| `ADDRESS_NOT_FOUND` | 404 | Unknown address or not owned by the user |
| `ADDRESS_LIMIT_REACHED` | 409 | More than 5 addresses |
| `CANNOT_MODIFY_SELF` | 409 | Admin disables themselves or revokes their own ADMIN |
| `ROLE_NOT_ASSIGNABLE` | 400 | Admin tries to grant/revoke `USER` or `VENDOR` via the admin API |
| `ROLE_NOT_FOUND` | 404 | Unknown role id / role name |
| `ROLE_ALREADY_EXISTS` | 409 | Custom role name already used |
| `RESERVED_ROLE_NAME` | 400 | Custom role named `USER`, `VENDOR`, `ADMIN`, `SYSTEM`, `ANONYMOUS` |
| `INVALID_PERMISSION` | 400 | Permission not in the catalog, duplicates, or empty set |
| `SYSTEM_ROLE_IMMUTABLE` | 409 | Editing or deleting `USER` / `VENDOR` / `ADMIN` |
| `ROLE_IN_USE` | 409 | Deleting a role still assigned to users |
| `CUSTOM_ROLE_LIMIT_REACHED` | 409 | More than 50 custom roles |
| `LAST_ADMIN` | 409 | Revoking `ADMIN` from, or disabling, the last active admin |

## vendor-service
| Code | HTTP | When |
|---|---|---|
| `VENDOR_NOT_FOUND` | 404 | Unknown vendor / user has no vendor profile |
| `VENDOR_APPLICATION_EXISTS` | 409 | User already applied (PENDING / APPROVED / SUSPENDED) |
| `STORE_NAME_TAKEN` | 409 | Store name already used |
| `INVALID_VENDOR_STATE` | 409 | e.g. approving an already approved vendor, suspending a pending one |
| `CANNOT_APPROVE_OWN_STORE` | 409 | An admin approves or reactivates the store they own |
| `VENDOR_NOT_ACTIVE` | 403 | Vendor action by a non‑APPROVED vendor |

## product-service
| Code | HTTP | When |
|---|---|---|
| `PRODUCT_NOT_FOUND` | 404 | Unknown product, inactive (on public API), or not owned (on vendor API) |
| `CATEGORY_NOT_FOUND` | 404 | Unknown category |
| `CATEGORY_ALREADY_EXISTS` | 409 | Duplicate category slug |
| `CATEGORY_NOT_EMPTY` | 409 | Deleting a category that has products or children |
| `CATEGORY_DEPTH_EXCEEDED` | 400 | Creating a third level |
| `PRODUCT_DEACTIVATED_BY_ADMIN` | 409 | A store owner activates a product an admin deactivated |
| `SKU_ALREADY_EXISTS` | 409 | SKU unique per vendor |
| `INVALID_IMAGE` | 400 | Not JPEG/PNG/WEBP (checked by magic bytes) |
| `IMAGE_TOO_LARGE` | 413 | > 2 MB |
| `IMAGE_LIMIT_REACHED` | 409 | > 8 images per product |
| `IMAGE_NOT_FOUND` | 404 | Unknown image id for this product |
| `IMAGE_STORAGE_FAILED` | 502 | GitHub API error |
| `REVIEW_NOT_ALLOWED` | 403 | The caller has not received the product |
| `REVIEW_NOT_FOUND` | 404 | Unknown review |
| `REVIEW_ALREADY_EXISTS` | 409 | One review per customer and product |
| `REVIEW_HIDDEN` | 409 | The writer deletes a review an admin hid |
| `WISHLIST_FULL` | 409 | More than 200 products |

## inventory-service
| Code | HTTP | When |
|---|---|---|
| `INVENTORY_NOT_FOUND` | 404 | No inventory record for product (or not owned by vendor) |
| `INVENTORY_ALREADY_EXISTS` | 409 | Creating a second record for a product |
| `INSUFFICIENT_STOCK` | 409 | Reservation/adjust cannot be satisfied (`unavailableItems` included) |
| `INVALID_STOCK_ADJUSTMENT` | 400 | Adjust to the current value (no‑op), or a restock that would push available above 1,000,000 |
| `RESERVATION_NOT_FOUND` | 404 | Unknown reservation |
| `RESERVATION_NOT_ACTIVE` | 409 | Commit on RELEASED/EXPIRED reservation |

## cart-service
| Code | HTTP | When |
|---|---|---|
| `CART_ITEM_NOT_FOUND` | 404 | Product not in cart |
| `CART_EMPTY` | 409 | (used by order-service at checkout) |
| `CART_LIMIT_REACHED` | 409 | > 50 distinct products |
| `MAX_QUANTITY_EXCEEDED` | 400 | Quantity > 10 per product |
| `OWN_PRODUCT` | 409 | Vendor adds a product of their own store to the cart |
| `PRODUCT_NOT_PURCHASABLE` | 409 | Product inactive or vendor suspended |

## order-service
| Code | HTTP | When |
|---|---|---|
| `ORDER_NOT_FOUND` | 404 | Unknown or not owned |
| `FULFILMENT_NOT_FOUND` | 404 | Unknown fulfilment, or one that belongs to another shop |
| `INVALID_ORDER_STATE` | 409 | Action not allowed in the current status (e.g. pay a CONFIRMED order, cancel a SHIPPED one) |
| `ORDER_EXPIRED` | 409 | Paying after the 15‑minute window |
| `PAYMENT_DECLINED` | 402 | Payment-service returned `FAILED` (order → PAYMENT_FAILED) |
| `COUPON_NOT_FOUND` | 404 | Unknown coupon (admin endpoints) |
| `COUPON_ALREADY_EXISTS` | 409 | Code already taken |
| `COUPON_NOT_APPLICABLE` | 409 | Coupon refused; `reason` is `UNKNOWN`, `INACTIVE`, `NOT_STARTED`, `EXPIRED`, `USED_UP`, `ALREADY_USED`, `MINIMUM_NOT_REACHED` or `CHANGED` |
| `RETURN_NOT_FOUND` | 404 | Unknown return, or one the caller may not see |
| `RETURN_NOT_ALLOWED` | 409 | Not delivered, period over, too many units, another return is open, or the seller was already paid |
| `INVALID_RETURN_STATE` | 409 | The return was already decided or withdrawn |
| `CANNOT_DECIDE_OWN_RETURN` | 409 | An admin decides a return they requested |
| `SUPPORT_QUERY_NOT_FOUND` | 404 | Unknown query, or someone else's |
| `SUPPORT_QUERY_CLOSED` | 409 | Reply to a closed query |
| `SUPPORT_QUERY_FULL` | 409 | 100 messages reached |
| `NOTHING_TO_PAY` | 409 | The store has no earnings ready for payout |
| `CANNOT_PAY_OWN_STORE` | 409 | An admin records a payout for their own store |
| `PAYOUT_NOT_FOUND` | 404 | Unknown payout, or another store's |

## payment-service
| Code | HTTP | When |
|---|---|---|
| `PAYMENT_NOT_FOUND` | 404 | Unknown or not owned |
| `REFUND_NOT_ALLOWED` | 409 | Refund on a non‑SUCCEEDED payment or amount above what is still refundable |
| `INVALID_PAYMENT_DETAILS` | 400 | CARD without `cardToken`, UPI without valid `upiId` |

## notification-service
| Code | HTTP | When |
|---|---|---|
| `NOTIFICATION_NOT_FOUND` | 404 | Unknown or not owned |

## mcp-server (returned as tool errors) / mcp-chat-client
| Code | HTTP | When |
|---|---|---|
| `TOOL_FORBIDDEN` | — (tool error) | Role check in mcp-server failed |
| `CONFIRMATION_REQUIRED` | — (tool error) | Destructive tool called without `confirm: true` |
| `CONVERSATION_NOT_FOUND` | 404 | Unknown or not owned |
| `MESSAGE_TOO_LONG` | 400 | Chat message > 2,000 characters |
| `LLM_UNAVAILABLE` | 503 | LLM provider error/timeout |
| `MCP_SERVER_UNAVAILABLE` | 503 | Cannot reach mcp-server |
