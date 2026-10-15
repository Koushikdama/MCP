# 05 — Error Code Registry

Stable codes, the contract between services, clients and MCP tools. `type` URI = `https://shopmcp.dev/errors/<code in lower-kebab-case>`.
**Adding a code:** add it here first, then use it in code. **Never rename or reuse** a code.

## Common (`shopmcp-common` → `ErrorCode`)
| Code | HTTP | When |
|---|---|---|
| `VALIDATION_FAILED` | 400 | Bean Validation failure (`errors[]` populated) |
| `MALFORMED_REQUEST` | 400 | Unreadable JSON, wrong type, missing body |
| `UNAUTHORIZED` | 401 | Missing or invalid token |
| `TOKEN_EXPIRED` | 401 | JWT `exp` passed |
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
| `INVALID_INTERNAL_TOKEN` | 401 | `/internal/**` without a valid `X-Internal-Token` |

## user-service
| Code | HTTP | When |
|---|---|---|
| `EMAIL_ALREADY_EXISTS` | 409 | Signup with a registered email |
| `INVALID_CREDENTIALS` | 401 | Wrong email or password (same response for both) |
| `ACCOUNT_DISABLED` | 403 | Signin/refresh by a disabled user |
| `ACCOUNT_LOCKED` | 423 | 5 failed signins. Locked for 15 minutes |
| `INVALID_REFRESH_TOKEN` | 401 | Unknown, expired, revoked or reused refresh token |
| `WEAK_PASSWORD` | 400 | Password policy not met |
| `CURRENT_PASSWORD_INCORRECT` | 400 | Change password with the wrong current password |
| `USER_NOT_FOUND` | 404 | Unknown user id |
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
| `VENDOR_NOT_ACTIVE` | 403 | Vendor action by a non‑APPROVED vendor |

## product-service
| Code | HTTP | When |
|---|---|---|
| `PRODUCT_NOT_FOUND` | 404 | Unknown product, inactive (on public API), or not owned (on vendor API) |
| `CATEGORY_NOT_FOUND` | 404 | Unknown category |
| `CATEGORY_ALREADY_EXISTS` | 409 | Duplicate category slug |
| `CATEGORY_NOT_EMPTY` | 409 | Deleting a category that has products or children |
| `CATEGORY_DEPTH_EXCEEDED` | 400 | Creating a third level |
| `SKU_ALREADY_EXISTS` | 409 | SKU unique per vendor |
| `INVALID_IMAGE` | 400 | Not JPEG/PNG/WEBP (checked by magic bytes) |
| `IMAGE_TOO_LARGE` | 413 | > 2 MB |
| `IMAGE_LIMIT_REACHED` | 409 | > 8 images per product |
| `IMAGE_NOT_FOUND` | 404 | Unknown image id for this product |
| `IMAGE_STORAGE_FAILED` | 502 | GitHub API error |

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
| `PRODUCT_NOT_PURCHASABLE` | 409 | Product inactive or vendor suspended |

## order-service
| Code | HTTP | When |
|---|---|---|
| `ORDER_NOT_FOUND` | 404 | Unknown or not owned |
| `ORDER_ITEM_NOT_FOUND` | 404 | Unknown item or not this vendor's |
| `INVALID_ORDER_STATE` | 409 | Action not allowed in the current status (e.g. pay a CONFIRMED order, cancel a SHIPPED one) |
| `ORDER_EXPIRED` | 409 | Paying after the 15‑minute window |
| `PAYMENT_DECLINED` | 402 | Payment-service returned `FAILED` (order → PAYMENT_FAILED) |

## payment-service
| Code | HTTP | When |
|---|---|---|
| `PAYMENT_NOT_FOUND` | 404 | Unknown or not owned |
| `REFUND_NOT_ALLOWED` | 409 | Refund on a non‑SUCCEEDED payment or amount > paid |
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
