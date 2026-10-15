# API Gateway — Endpoints & Edge Behaviour

The gateway does not define business endpoints. Every `/api/v1/**` endpoint is documented in its owning service folder. This file documents **what the gateway does** to each request and the few endpoints it owns.

## 1. Summary

| # | Method | Path | Access | Owner |
|---|---|---|---|---|
| 1 | ANY | `/api/v1/**` | per route (see 01‑routes) | proxied to services |
| 2 | ANY | `/internal/**` | ❌ always 404 | gateway |
| 3 | GET | `/actuator/health`, `/actuator/health/{liveness,readiness}` | 🌐 | gateway |
| 4 | GET | `/actuator/gateway/routes` | local profile only | gateway |
| 5 | ANY | `/fallback/{service}` | internal forward only | gateway |

## 2. Proxied request: what the gateway adds and removes

| Step | Action |
|---|---|
| 1 | `/internal/**` → 404, stop |
| 2 | Remove `X-Internal-Token`, `X-User-Id` |
| 3 | Ensure `X-Correlation-Id` (generate if missing) |
| 4 | CORS preflight handling |
| 5 | JWT validation for non‑public routes. Invalid → 401. `/admin/**` without `ROLE_ADMIN` or any permission → 403; `/vendor/**` without `VENDOR` → 403. The exact permission is checked by the service |
| 6 | Rate limit → 429 |
| 7 | Route to `lb://<service>` with the **original `Authorization` header** |
| 8 | Per‑route timeout. Exceeded → 504 `DOWNSTREAM_TIMEOUT` |
| 9 | Circuit breaker open or service down → 503 `DOWNSTREAM_UNAVAILABLE` (fallback) |
| 10 | Add `X-Correlation-Id` and security headers to the response, write the access log |

## 3. Gateway‑generated error responses

| Status | Code | When | Example `detail` |
|---|---|---|---|
| 401 | `UNAUTHORIZED` | Missing/invalid/malformed token on a protected route | "Authentication is required to access this resource." |
| 401 | `TOKEN_EXPIRED` | Valid signature, `exp` passed | "Access token expired. Refresh and retry." |
| 403 | `FORBIDDEN` | `/api/v1/admin/**` with neither ADMIN nor any permission, `/api/v1/vendor/**` without VENDOR | "You do not have permission to perform this action." |
| 404 | `RESOURCE_NOT_FOUND` | `/internal/**` or no matching route | "No resource at /internal/v1/carts/…" |
| 413 | `IMAGE_TOO_LARGE` | Image upload body > 3 MB (`RequestSize`) | "Request body exceeds 3 MB." |
| 429 | `RATE_LIMITED` | Bucket empty | "Too many requests. Retry after 12 seconds." |
| 503 | `DOWNSTREAM_UNAVAILABLE` | Fallback | "cart-service is temporarily unavailable." |
| 504 | `DOWNSTREAM_TIMEOUT` | Route timeout | "order-service did not respond in time." |

Example (expired token):
```http
HTTP/1.1 401 Unauthorized
Content-Type: application/problem+json
WWW-Authenticate: Bearer error="invalid_token", error_description="Jwt expired"
X-Correlation-Id: 6c1f0b0e-0a3e-4c71-9b0f-1f6f3f6b2a10

{ "type": "https://shopmcp.dev/errors/token-expired", "title": "Token expired", "status": 401,
  "detail": "Access token expired. Refresh and retry.", "instance": "/api/v1/cart",
  "code": "TOKEN_EXPIRED", "correlationId": "6c1f0b0e-0a3e-4c71-9b0f-1f6f3f6b2a10",
  "timestamp": "2026-10-14T10:15:30.123Z" }
```

## 4. Examples

```bash
# Public: product search (no token)
curl -s "http://localhost:8080/api/v1/products?q=earbuds&maxPrice=2000"

# Protected: my cart
curl -s http://localhost:8080/api/v1/cart -H "Authorization: Bearer $TOKEN"

# Internal endpoints are invisible from outside → 404
curl -i http://localhost:8080/internal/v1/carts/3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22

# Health
curl -s http://localhost:8080/actuator/health
```
