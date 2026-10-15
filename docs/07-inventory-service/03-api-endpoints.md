# Inventory Service — API Endpoints

Base URL (direct): `http://localhost:8084` · Via gateway: `http://localhost:8080` · Errors: RFC 9457 Problem Details ([API conventions §4.2](../01-cross-cutting/01-api-conventions.md)).

Legend: 🏪 VENDOR · 🔑 `perm` = requires that permission (ADMIN or any role holding it) · 🔒 internal (`X-Internal-Token`) · **(own)** = filtered by the caller's `vendorId` in SQL.

> **Admin access is permission-based.** Admin endpoints check `@PreAuthorize("hasAuthority('inventory:read')")`, never a role name. System `ADMIN` holds every permission; custom roles (e.g. `CATALOG_MANAGER`) may hold `inventory:read`. See [07-roles-and-permissions.md](../01-cross-cutting/07-roles-and-permissions.md) (catalog §3, enforcement §7.2).

## Summary

| # | Method | Path | Access | Description |
|---|---|---|---|---|
| 1 | GET | `/api/v1/vendor/inventory` | 🏪 (own) | List my inventory (paged, `lowStockOnly`) |
| 2 | GET | `/api/v1/vendor/inventory/{productId}` | 🏪 (own) | Get stock of one of my products |
| 3 | POST | `/api/v1/vendor/inventory/{productId}/restock` | 🏪 (own) | Add units |
| 4 | PUT | `/api/v1/vendor/inventory/{productId}/adjust` | 🏪 (own) | Set available to an absolute value (with reason) |
| 5 | PATCH | `/api/v1/vendor/inventory/{productId}/threshold` | 🏪 (own) | Change low‑stock threshold |
| 6 | GET | `/api/v1/vendor/inventory/{productId}/movements` | 🏪 (own) | Stock movement history of my product |
| 7 | GET | `/api/v1/admin/inventory` | 🔑 `inventory:read` | List all inventory (`lowStockOnly`, `vendorId`) |
| 8 | GET | `/api/v1/admin/inventory/{productId}/movements` | 🔑 `inventory:read` | Stock movement history of any product |
| 9 | POST | `/internal/v1/inventory` | 🔒 product | Create inventory record for a new product |
| 10 | POST | `/internal/v1/inventory/availability` | 🔒 cart, product | Batch availability |
| 11 | POST | `/internal/v1/inventory/reservations` | 🔒 order | Reserve stock for an order (all‑or‑nothing) |
| 12 | POST | `/internal/v1/inventory/reservations/{reservationId}/commit` | 🔒 order | Commit after payment success |
| 13 | POST | `/internal/v1/inventory/reservations/{reservationId}/release` | 🔒 order | Release (cancel, timeout, compensation) |
| 14 | POST | `/internal/v1/inventory/returns` | 🔒 order | Return stock of a cancelled confirmed order |

### Common rules for vendor endpoints (1–6)

1. Spring Security: `/api/v1/vendor/**` requires `ROLE_VENDOR` (path rule + `@PreAuthorize("hasRole('VENDOR')")`) → otherwise `403 FORBIDDEN`.
2. `VendorContextService.requireApprovedVendorId(jwt.sub)`: cached (60 s) call to vendor-service `GET /internal/v1/vendors/by-user/{userId}`.
   - `status != APPROVED` or vendor-service `404` → `403 VENDOR_NOT_ACTIVE`.
   - vendor-service down / circuit open → `503 DOWNSTREAM_UNAVAILABLE`; timeout after retries → `504 DOWNSTREAM_TIMEOUT`.
3. Every query filters `WHERE product_id = :productId AND vendor_id = :vendorId`. Another vendor's product → `404 INVENTORY_NOT_FOUND` (existence is not leaked).

### Product names

Inventory stores only `productId`. Inventory-service does **not** call product-service (it would add a `inventory → product` edge to the dependency graph and couple stock pages to catalog availability). Clients and mcp-server tools join on `productId` with the product lists they already have (`GET /api/v1/vendor/products`, `GET /api/v1/admin/products`), which also show `inStock`.

### Common request headers

| Header | Vendor / admin | Internal | Notes |
|---|---|---|---|
| `Authorization: Bearer <jwt>` | required | — | User JWT (RS256) |
| `X-Internal-Token` | stripped by gateway | required | Shared secret, checked in constant time |
| `X-Correlation-Id` | optional | recommended | Echoed on the response |
| `X-User-Id` | stripped by gateway | optional | Audit only → `stock_movements.performed_by` |
| `Content-Type: application/json` | on bodies | on bodies | |

---

## Vendor endpoints

### 1. List my inventory

| | |
|---|---|
| Method & path | `GET /api/v1/vendor/inventory` |
| Via gateway | `http://localhost:8080/api/v1/vendor/inventory` |
| Access | 🏪 VENDOR, own records only (`vendor_id` = caller's vendor) |
| Idempotent | yes (read) |

**Request headers**: `Authorization` (required), `X-Correlation-Id` (optional).

**Path / query parameters**
| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `lowStockOnly` | boolean | no | `false` | `true` → only `available <= threshold` |
| `page` | int | no | `0` | `>= 0` |
| `size` | int | no | `20` | `1..100` |
| `sort` | string | no | `updatedAt,desc` | allowed fields: `updatedAt`, `availableQuantity`, `createdAt`; direction `asc`/`desc` |

**Request body**: none.

**Processing flow**
1. Validate query params (unknown sort field → `400 VALIDATION_FAILED`).
2. Resolve `vendorId` (common rule 2).
3. `InventoryQueryRepository.findInventory(vendorId, lowStockOnly, pageable)` and `countInventory(...)` run in parallel (`Mono.zip`).
4. Map rows with `InventoryMapper.toResponse` → `PageResponse<InventoryResponse>`.

**Success response** — `200 OK`
```json
{
  "content": [
    { "productId": "6b2d4f8a-3c5e-4a7b-9d1f-2e4a6b8c0d31", "vendorId": "9b2d4f6a-3c1e-4a8b-b5d7-2e6f8a0c1d34",
      "availableQuantity": 3, "reservedQuantity": 0, "lowStockThreshold": 5, "lowStock": true,
      "updatedAt": "2026-10-13T17:42:10Z" },
    { "productId": "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20", "vendorId": "9b2d4f6a-3c1e-4a8b-b5d7-2e6f8a0c1d34",
      "availableQuantity": 48, "reservedQuantity": 2, "lowStockThreshold": 5, "lowStock": false,
      "updatedAt": "2026-10-14T10:15:30.123Z" }
  ],
  "page": 0, "size": 20, "totalElements": 2, "totalPages": 1, "first": true, "last": true
}
```

**Error responses**
| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Bad `page`/`size`/`sort` |
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | Missing, invalid or expired JWT |
| 403 | `FORBIDDEN` | Caller lacks `VENDOR` role |
| 403 | `VENDOR_NOT_ACTIVE` | Vendor not `APPROVED` (pending, rejected, suspended) |
| 503 | `DOWNSTREAM_UNAVAILABLE` | vendor-service unavailable |
| 504 | `DOWNSTREAM_TIMEOUT` | vendor-service timed out |

**curl example**
```bash
curl -s "http://localhost:8080/api/v1/vendor/inventory?lowStockOnly=true&page=0&size=20" \
  -H "Authorization: Bearer $VENDOR_TOKEN"
```

### 2. Get one inventory record

| | |
|---|---|
| Method & path | `GET /api/v1/vendor/inventory/{productId}` |
| Via gateway | `http://localhost:8080/api/v1/vendor/inventory/{productId}` |
| Access | 🏪 VENDOR (own) |
| Idempotent | yes (read) |

**Request headers**: `Authorization` (required).

**Path / query parameters**
| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `productId` | UUID string | yes | — | valid UUID, else `400 VALIDATION_FAILED` |

**Request body**: none.

**Processing flow**
1. Validate `productId` format.
2. Resolve `vendorId`.
3. `findByProductIdAndVendorId(productId, vendorId)` → empty → `404 INVENTORY_NOT_FOUND`.
4. Map to `InventoryResponse`.

**Success response** — `200 OK`
```json
{ "productId": "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20", "vendorId": "9b2d4f6a-3c1e-4a8b-b5d7-2e6f8a0c1d34",
  "availableQuantity": 48, "reservedQuantity": 2, "lowStockThreshold": 5, "lowStock": false,
  "updatedAt": "2026-10-14T10:15:30.123Z" }
```

**Error responses**
| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | `productId` not a UUID |
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | JWT problem |
| 403 | `FORBIDDEN` / `VENDOR_NOT_ACTIVE` | Not a vendor / vendor not approved |
| 404 | `INVENTORY_NOT_FOUND` | No record, or product of another vendor |
| 503 / 504 | `DOWNSTREAM_UNAVAILABLE` / `DOWNSTREAM_TIMEOUT` | vendor-service problem |

**curl example**
```bash
curl -s http://localhost:8080/api/v1/vendor/inventory/5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20 \
  -H "Authorization: Bearer $VENDOR_TOKEN"
```

### 3. Restock

| | |
|---|---|
| Method & path | `POST /api/v1/vendor/inventory/{productId}/restock` |
| Via gateway | `http://localhost:8080/api/v1/vendor/inventory/{productId}/restock` |
| Access | 🏪 VENDOR (own) |
| Idempotent | **no** — each call adds units. Clients must not blindly retry |

**Request headers**: `Authorization` (required), `Content-Type: application/json`.

**Path / query parameters**
| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `productId` | UUID string | yes | — | valid UUID |

**Request body**
```json
{ "quantity": 25, "note": "Diwali stock received from Delhi distributor" }
```
| Field | Type | Required | Rules |
|---|---|---|---|
| `quantity` | int | yes | `1..100000` |
| `note` | string | no | max 255 chars |

**Processing flow**
1. Bean Validation → `400 VALIDATION_FAILED`.
2. Resolve `vendorId`.
3. **Transaction**:
   1. `findByProductIdAndVendorId` → empty → `404 INVENTORY_NOT_FOUND`.
   2. `available + quantity > 1,000,000` → `400 INVALID_STOCK_ADJUSTMENT`.
   3. `increaseAvailable(productId, vendorId, quantity, maxStock)` (atomic `available = available + q`; the `WHERE` repeats the max check).
   4. `readQuantities` (same tx) → insert `RESTOCK` movement: `quantity_delta = +q`, `reference_type = MANUAL`, `reference_id = NULL`, `note`, `performed_by = userId`.
4. After commit: `LowStockService.evaluate(productId)` — resets `low_stock_notified` if now above threshold (or notifies if still low and not yet notified).
5. Return the fresh record.

**Success response** — `200 OK` (action endpoint, returns the updated resource)
```json
{ "productId": "6b2d4f8a-3c5e-4a7b-9d1f-2e4a6b8c0d31", "vendorId": "9b2d4f6a-3c1e-4a8b-b5d7-2e6f8a0c1d34",
  "availableQuantity": 28, "reservedQuantity": 0, "lowStockThreshold": 5, "lowStock": false,
  "updatedAt": "2026-10-14T11:02:44.510Z" }
```

**Error responses**
| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | `quantity` missing/out of range, `note` too long |
| 400 | `MALFORMED_REQUEST` | Unreadable JSON |
| 400 | `INVALID_STOCK_ADJUSTMENT` | Result would exceed 1,000,000 units |
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | JWT problem |
| 403 | `FORBIDDEN` / `VENDOR_NOT_ACTIVE` | Not a vendor / vendor not approved |
| 404 | `INVENTORY_NOT_FOUND` | No record or not own |
| 503 / 504 | `DOWNSTREAM_UNAVAILABLE` / `DOWNSTREAM_TIMEOUT` | vendor-service problem |

**curl example**
```bash
curl -s -X POST http://localhost:8080/api/v1/vendor/inventory/6b2d4f8a-3c5e-4a7b-9d1f-2e4a6b8c0d31/restock \
  -H "Authorization: Bearer $VENDOR_TOKEN" -H "Content-Type: application/json" \
  -d '{"quantity":25,"note":"Diwali stock received from Delhi distributor"}'
```

### 4. Adjust (set absolute available quantity)

| | |
|---|---|
| Method & path | `PUT /api/v1/vendor/inventory/{productId}/adjust` |
| Via gateway | `http://localhost:8080/api/v1/vendor/inventory/{productId}/adjust` |
| Access | 🏪 VENDOR (own) |
| Idempotent | yes in effect (same target value twice → second call is `400 INVALID_STOCK_ADJUSTMENT`, stock unchanged) |

Use after a physical stock count, damage or loss. Only **available** is set; reserved units belong to pending orders and are untouched.

**Request headers**: `Authorization` (required), `Content-Type: application/json`.

**Path / query parameters**
| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `productId` | UUID string | yes | — | valid UUID |

**Request body**
```json
{ "availableQuantity": 3, "reason": "Two units damaged in Pune warehouse" }
```
| Field | Type | Required | Rules |
|---|---|---|---|
| `availableQuantity` | int | yes | `0..1000000` |
| `reason` | string | yes | `3..255` chars, not blank |

**Processing flow**
1. Bean Validation → `400 VALIDATION_FAILED`.
2. Resolve `vendorId`.
3. **Transaction**:
   1. `lockForUpdate(productId, vendorId)` (`SELECT … FOR UPDATE`) → empty → `404 INVENTORY_NOT_FOUND`. The row lock stops a concurrent reserve from changing `available` between reading `old` and writing `new`.
   2. `new == old` → `400 INVALID_STOCK_ADJUSTMENT` ("nothing to adjust").
   3. `setAvailable(productId, vendorId, new)`.
   4. Insert `ADJUSTMENT` movement: `quantity_delta = new − old`, `available_after = new`, `reserved_after` = current reserved, `reference_type = MANUAL`, `note = reason`, `performed_by = userId`.
4. After commit: `LowStockService.evaluate(productId)` (may send `LOW_STOCK`).
5. Return the fresh record.

**Success response** — `200 OK`
```json
{ "productId": "6b2d4f8a-3c5e-4a7b-9d1f-2e4a6b8c0d31", "vendorId": "9b2d4f6a-3c1e-4a8b-b5d7-2e6f8a0c1d34",
  "availableQuantity": 3, "reservedQuantity": 0, "lowStockThreshold": 5, "lowStock": true,
  "updatedAt": "2026-10-13T17:42:10Z" }
```

**Error responses**
| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Negative/missing quantity, missing or short `reason` |
| 400 | `INVALID_STOCK_ADJUSTMENT` | `availableQuantity` equals the current value (above 1,000,000 is caught earlier as `VALIDATION_FAILED`) |
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | JWT problem |
| 403 | `FORBIDDEN` / `VENDOR_NOT_ACTIVE` | Not a vendor / vendor not approved |
| 404 | `INVENTORY_NOT_FOUND` | No record or not own |
| 503 / 504 | `DOWNSTREAM_UNAVAILABLE` / `DOWNSTREAM_TIMEOUT` | vendor-service problem |

**curl example**
```bash
curl -s -X PUT http://localhost:8080/api/v1/vendor/inventory/6b2d4f8a-3c5e-4a7b-9d1f-2e4a6b8c0d31/adjust \
  -H "Authorization: Bearer $VENDOR_TOKEN" -H "Content-Type: application/json" \
  -d '{"availableQuantity":3,"reason":"Two units damaged in Pune warehouse"}'
```

### 5. Update low‑stock threshold

| | |
|---|---|
| Method & path | `PATCH /api/v1/vendor/inventory/{productId}/threshold` |
| Via gateway | `http://localhost:8080/api/v1/vendor/inventory/{productId}/threshold` |
| Access | 🏪 VENDOR (own) |
| Idempotent | yes (sets a value) |

**Request headers**: `Authorization` (required), `Content-Type: application/json`.

**Path / query parameters**
| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `productId` | UUID string | yes | — | valid UUID |

**Request body**
```json
{ "lowStockThreshold": 10 }
```
| Field | Type | Required | Rules |
|---|---|---|---|
| `lowStockThreshold` | int | yes | `0..10000` (0 = alert only when sold out) |

**Processing flow**
1. Bean Validation.
2. Resolve `vendorId`.
3. `setThreshold(productId, vendorId, threshold)` → 0 rows → `404 INVENTORY_NOT_FOUND`. No stock movement (quantities unchanged).
4. After the update: `LowStockService.evaluate(productId)` — a higher threshold can make the product low immediately (one `LOW_STOCK`); a lower one can reset the flag.
5. Return the fresh record.

**Success response** — `200 OK`
```json
{ "productId": "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20", "vendorId": "9b2d4f6a-3c1e-4a8b-b5d7-2e6f8a0c1d34",
  "availableQuantity": 48, "reservedQuantity": 2, "lowStockThreshold": 10, "lowStock": false,
  "updatedAt": "2026-10-14T11:10:02.004Z" }
```

**Error responses**
| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Missing / out of range |
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | JWT problem |
| 403 | `FORBIDDEN` / `VENDOR_NOT_ACTIVE` | Not a vendor / vendor not approved |
| 404 | `INVENTORY_NOT_FOUND` | No record or not own |
| 503 / 504 | `DOWNSTREAM_UNAVAILABLE` / `DOWNSTREAM_TIMEOUT` | vendor-service problem |

**curl example**
```bash
curl -s -X PATCH http://localhost:8080/api/v1/vendor/inventory/5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20/threshold \
  -H "Authorization: Bearer $VENDOR_TOKEN" -H "Content-Type: application/json" \
  -d '{"lowStockThreshold":10}'
```

### 6. My product's stock movements

| | |
|---|---|
| Method & path | `GET /api/v1/vendor/inventory/{productId}/movements` |
| Via gateway | `http://localhost:8080/api/v1/vendor/inventory/{productId}/movements` |
| Access | 🏪 VENDOR (own) |
| Idempotent | yes (read) |

**Request headers**: `Authorization` (required).

**Path / query parameters**
| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `productId` | UUID string | yes | — | valid UUID |
| `type` | `StockMovementType` | no | all | one of `INITIAL, RESTOCK, ADJUSTMENT, RESERVE, RELEASE, COMMIT, RETURN` |
| `from` | ISO‑8601 instant | no | — | inclusive, e.g. `2026-10-01T00:00:00Z` |
| `to` | ISO‑8601 instant | no | — | exclusive; `from <= to` else `400` |
| `page` | int | no | `0` | `>= 0` |
| `size` | int | no | `20` | `1..100` |

Sort is fixed: `createdAt,desc` (any other `sort` value → `400 VALIDATION_FAILED`).

**Request body**: none.

**Processing flow**
1. Validate params.
2. Resolve `vendorId`.
3. Ownership: `findByProductIdAndVendorId` → empty → `404 INVENTORY_NOT_FOUND`.
4. `findMovements(productId, vendorId, filter, page)` + `countMovements` in parallel (movements also filtered by `vendor_id`).
5. Map → `PageResponse<StockMovementResponse>`.

**Success response** — `200 OK`
```json
{
  "content": [
    { "id": "6e5f7a8b-9c0d-4e1f-8a2b-4c5d6e7f8091", "productId": "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20",
      "type": "RESERVE", "quantityDelta": -2, "reservedDelta": 2, "availableAfter": 48, "reservedAfter": 2,
      "referenceType": "RESERVATION", "referenceId": "2b7e9c1d-4f3a-4b8e-a6d2-9e1f3c5a7b80",
      "performedBy": "3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22", "createdAt": "2026-10-14T10:15:30.123Z" },
    { "id": "5d4e6f7a-8b9c-4d0e-9f1a-3b4c5d6e7f80", "productId": "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20",
      "type": "INITIAL", "quantityDelta": 50, "reservedDelta": 0, "availableAfter": 50, "reservedAfter": 0,
      "referenceType": "PRODUCT", "referenceId": "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20",
      "performedBy": "7c9e6679-7425-40de-944b-e07fc1f90ae7", "createdAt": "2026-10-01T06:30:00Z" }
  ],
  "page": 0, "size": 20, "totalElements": 2, "totalPages": 1, "first": true, "last": true
}
```

**Error responses**
| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Bad `type`, bad dates, `from > to`, bad paging/sort |
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | JWT problem |
| 403 | `FORBIDDEN` / `VENDOR_NOT_ACTIVE` | Not a vendor / vendor not approved |
| 404 | `INVENTORY_NOT_FOUND` | No record or not own |
| 503 / 504 | `DOWNSTREAM_UNAVAILABLE` / `DOWNSTREAM_TIMEOUT` | vendor-service problem |

**curl example**
```bash
curl -s "http://localhost:8080/api/v1/vendor/inventory/5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20/movements?type=RESERVE&from=2026-10-01T00:00:00Z&to=2026-10-15T00:00:00Z" \
  -H "Authorization: Bearer $VENDOR_TOKEN"
```

---

## Admin endpoints

Both admin endpoints require the `inventory:read` permission: `@PreAuthorize("hasAuthority('inventory:read')")` on the method; the `/api/v1/admin/**` path rule only requires authentication (the gateway already rejects tokens with neither `ROLE_ADMIN` nor any permission). Missing permission → `403 FORBIDDEN`.

### 7. List all inventory

| | |
|---|---|
| Method & path | `GET /api/v1/admin/inventory` |
| Via gateway | `http://localhost:8080/api/v1/admin/inventory` |
| Access | 🔑 `inventory:read` (ADMIN or any role holding it); `@PreAuthorize("hasAuthority('inventory:read')")` |
| Idempotent | yes (read) |

**Request headers**: `Authorization` (required).

**Path / query parameters**
| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `lowStockOnly` | boolean | no | `false` | |
| `vendorId` | UUID string | no | — | valid UUID |
| `page` | int | no | `0` | `>= 0` |
| `size` | int | no | `20` | `1..100` |
| `sort` | string | no | `updatedAt,desc` | `updatedAt`, `availableQuantity`, `createdAt` |

**Request body**: none.

**Processing flow**
1. Validate params.
2. `findInventory(vendorId?, lowStockOnly, page)` + `countInventory(...)` in parallel.
3. Map → `PageResponse<InventoryResponse>`. No vendor-service call (admin-endpoint callers are not vendor‑scoped).

**Success response** — `200 OK`
```json
{
  "content": [
    { "productId": "6b2d4f8a-3c5e-4a7b-9d1f-2e4a6b8c0d31", "vendorId": "9b2d4f6a-3c1e-4a8b-b5d7-2e6f8a0c1d34",
      "availableQuantity": 3, "reservedQuantity": 0, "lowStockThreshold": 5, "lowStock": true,
      "updatedAt": "2026-10-13T17:42:10Z" }
  ],
  "page": 0, "size": 20, "totalElements": 1, "totalPages": 1, "first": true, "last": true
}
```

**Error responses**
| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Bad `vendorId`, paging or sort |
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | JWT problem |
| 403 | `FORBIDDEN` | Caller lacks `inventory:read` |

**curl example**
```bash
curl -s "http://localhost:8080/api/v1/admin/inventory?lowStockOnly=true&vendorId=9b2d4f6a-3c1e-4a8b-b5d7-2e6f8a0c1d34" \
  -H "Authorization: Bearer $ADMIN_TOKEN"
```

### 8. Any product's stock movements

| | |
|---|---|
| Method & path | `GET /api/v1/admin/inventory/{productId}/movements` |
| Via gateway | `http://localhost:8080/api/v1/admin/inventory/{productId}/movements` |
| Access | 🔑 `inventory:read` (ADMIN or any role holding it) |
| Idempotent | yes (read) |

**Request headers**: `Authorization` (required).

**Path / query parameters**: same as endpoint 6 (`productId`, `type`, `from`, `to`, `page`, `size`; sort fixed `createdAt,desc`).

**Request body**: none.

**Processing flow**
1. Validate params.
2. `findByProductId(productId)` → empty → `404 INVENTORY_NOT_FOUND`.
3. `findMovements(productId, null, filter, page)` + `countMovements` → `PageResponse<StockMovementResponse>`.

**Success response** — `200 OK`: same shape as endpoint 6.

**Error responses**
| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Bad params |
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | JWT problem |
| 403 | `FORBIDDEN` | Caller lacks `inventory:read` |
| 404 | `INVENTORY_NOT_FOUND` | No inventory record for the product |

**curl example**
```bash
curl -s "http://localhost:8080/api/v1/admin/inventory/5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20/movements?page=0&size=50" \
  -H "Authorization: Bearer $ADMIN_TOKEN"
```

---

## Internal endpoints — not routed by gateway

All require `X-Internal-Token` (`InternalTokenFilter` → `401 INVALID_INTERNAL_TOKEN`). The gateway returns `404` for `/internal/**`. Examples call the service directly on port `8084`. Retries by callers are allowed only where marked idempotent ([inter‑service §3](../01-cross-cutting/03-inter-service-communication.md)).

### 9. Create inventory record

| | |
|---|---|
| Method & path | `POST /internal/v1/inventory` |
| Via gateway | — (Internal — not routed by gateway) |
| Access | 🔒 internal — product-service |
| Idempotent | by `productId`: a repeat returns `409 INVENTORY_ALREADY_EXISTS`, which product-service treats as success |

**Request headers**: `X-Internal-Token` (required), `X-Correlation-Id`, `X-User-Id` (vendor user, for audit), `Content-Type`.

**Path / query parameters**: none.

**Request body**
```json
{ "productId": "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20", "vendorId": "9b2d4f6a-3c1e-4a8b-b5d7-2e6f8a0c1d34",
  "initialQuantity": 50, "lowStockThreshold": 5 }
```
| Field | Type | Required | Rules |
|---|---|---|---|
| `productId` | UUID string | yes | valid UUID |
| `vendorId` | UUID string | yes | valid UUID (trusted: product-service already resolved it) |
| `initialQuantity` | int | yes | `0..100000` |
| `lowStockThreshold` | int | no | `0..10000`, default `5` |

**Processing flow**
1. Validate.
2. **Transaction**: `existsByProductId` → `409 INVENTORY_ALREADY_EXISTS`; insert `InventoryItem` (`reserved = 0`, `low_stock_notified = false`); insert `INITIAL` movement (`quantity_delta = initialQuantity`, `reference_type = PRODUCT`, `reference_id = productId`, `performed_by = X-User-Id`). A concurrent duplicate hits `uk_inventory_items_product` → `DuplicateKeyException` → `409`.
3. No low‑stock evaluation at creation (a new product starting at 0 does not alert).
4. Return `201` with `InventoryDto`. No `Location` header: there is no internal GET for a single record.

**Success response** — `201 Created`
```json
{ "productId": "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20", "vendorId": "9b2d4f6a-3c1e-4a8b-b5d7-2e6f8a0c1d34",
  "availableQuantity": 50, "reservedQuantity": 0, "lowStockThreshold": 5 }
```

**Error responses**
| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` / `MALFORMED_REQUEST` | Invalid body |
| 401 | `INVALID_INTERNAL_TOKEN` | Missing/wrong internal token |
| 409 | `INVENTORY_ALREADY_EXISTS` | Record exists for `productId` |

**curl example**
```bash
curl -s -X POST http://localhost:8084/internal/v1/inventory \
  -H "X-Internal-Token: $INTERNAL_TOKEN" -H "X-User-Id: 7c9e6679-7425-40de-944b-e07fc1f90ae7" \
  -H "Content-Type: application/json" \
  -d '{"productId":"5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20","vendorId":"9b2d4f6a-3c1e-4a8b-b5d7-2e6f8a0c1d34","initialQuantity":50,"lowStockThreshold":5}'
```

### 10. Batch availability

| | |
|---|---|
| Method & path | `POST /internal/v1/inventory/availability` |
| Via gateway | — (Internal — not routed by gateway) |
| Access | 🔒 internal — cart-service, product-service |
| Idempotent | yes (read; callers may retry) |

**Request headers**: `X-Internal-Token` (required), `X-Correlation-Id`, `Content-Type`.

**Request body**
```json
{ "productIds": ["5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20", "6b2d4f8a-3c5e-4a7b-9d1f-2e4a6b8c0d31", "0d9c8b7a-6f5e-4d3c-2b1a-098765432100"] }
```
| Field | Type | Required | Rules |
|---|---|---|---|
| `productIds` | UUID string[] | yes | `1..100` entries, each a valid UUID; duplicates collapsed |

**Processing flow**
1. Validate; de‑duplicate ids.
2. `findByProductIdIn(ids)` — a single `SELECT … WHERE product_id IN (…)`.
3. Map each row → `AvailabilityDto` (`inStock = available > 0`). **Unknown ids are omitted** (same convention as other batch endpoints). Callers treat a missing id as "not sellable" (`availableQuantity 0`), because a reservation for it would fail.

**Success response** — `200 OK`
```json
[
  { "productId": "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20", "availableQuantity": 48, "inStock": true },
  { "productId": "6b2d4f8a-3c5e-4a7b-9d1f-2e4a6b8c0d31", "availableQuantity": 3, "inStock": true }
]
```

**Error responses**
| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Empty list, > 100 ids, invalid UUID |
| 401 | `INVALID_INTERNAL_TOKEN` | Bad internal token |

**curl example**
```bash
curl -s -X POST http://localhost:8084/internal/v1/inventory/availability \
  -H "X-Internal-Token: $INTERNAL_TOKEN" -H "Content-Type: application/json" \
  -d '{"productIds":["5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20","6b2d4f8a-3c5e-4a7b-9d1f-2e4a6b8c0d31"]}'
```

### 11. Reserve stock for an order

| | |
|---|---|
| Method & path | `POST /internal/v1/inventory/reservations` |
| Via gateway | — (Internal — not routed by gateway) |
| Access | 🔒 internal — order-service (checkout) |
| Idempotent | **yes, by `orderId`**: an existing reservation for the order is returned with `200` (whatever its status) and no stock changes. order-service may retry on timeout |

**Request headers**: `X-Internal-Token` (required), `X-Correlation-Id`, `X-User-Id` (customer, audit), `Content-Type`.

**Request body**
```json
{
  "orderId": "e4f6a8b0-2c3d-4e5f-9a1b-7c8d9e0f1a23",
  "items": [
    { "productId": "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20", "quantity": 2 },
    { "productId": "8d4f6b0c-5e7a-4c9d-b1f3-4a6c8e0f2b53", "quantity": 1 }
  ],
  "ttlMinutes": 15
}
```
| Field | Type | Required | Rules |
|---|---|---|---|
| `orderId` | UUID string | yes | valid UUID; unique reservation key |
| `items` | array | yes | `1..50` lines, **distinct** `productId`s |
| `items[].productId` | UUID string | yes | valid UUID |
| `items[].quantity` | int | yes | `1..1000` |
| `ttlMinutes` | int | no | `1..60`, default `15` |

**Processing flow** — everything below runs in **one transaction**
1. Validate (duplicate productIds → `400 VALIDATION_FAILED`).
2. `findByOrderId(orderId)` → found → load its items → return `200` (idempotent replay; a `WARN` is logged if the items differ from the stored ones).
3. **Pre‑check (no locks):** `findByProductIdIn(ids)`. For every item with no record or `available < quantity`, add `{productId, requested, available}` to `unavailableItems` (missing record → `available: 0`). Non‑empty → throw `InsufficientStockException(unavailableItems)` → `409`. This gives the caller the **complete** list of short items, not just the first one.
4. **Sort items by `productId`** (consistent lock order — see Notes).
5. For each item in that order: `StockUpdateRepository.reserve(productId, q)` = conditional atomic `UPDATE … SET available = available − q, reserved = reserved + q WHERE product_id = ? AND available >= q` via `DatabaseClient`.
   - **0 rows** → stock was taken by someone between step 3 and now → re‑read that row and throw `InsufficientStockException([{productId, requested, available}])`. The exception **rolls back the whole transaction**, so units already reserved in this call are put back automatically (all‑or‑nothing).
   - 1 row → `readQuantities(productId)` for the movement snapshot.
6. Insert `stock_reservations` (`status RESERVED`, `expires_at = now + ttlMinutes`), its `reservation_items`, and one `RESERVE` movement per item (`quantity_delta −q`, `reserved_delta +q`, `reference_type RESERVATION`, `reference_id = reservationId`).
7. Commit → `201 Created` with `ReservationDto`. Metric `stock_reservation_failures_total` is incremented on every `409`.
8. **Concurrent duplicate** (two calls for the same `orderId` at once): the second insert violates `uk_stock_reservations_order` → its transaction rolls back (its stock updates are undone) → the service re‑reads the winner and returns it with `200`.

**Success response** — `201 Created` (new) or `200 OK` (replay). No `Location` header: the internal contract has no GET for a reservation; `reservationId` in the body is what callers use.
```json
{
  "reservationId": "2b7e9c1d-4f3a-4b8e-a6d2-9e1f3c5a7b80",
  "orderId": "e4f6a8b0-2c3d-4e5f-9a1b-7c8d9e0f1a23",
  "status": "RESERVED",
  "expiresAt": "2026-10-14T10:30:30.123Z",
  "items": [
    { "productId": "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20", "quantity": 2 },
    { "productId": "8d4f6b0c-5e7a-4c9d-b1f3-4a6c8e0f2b53", "quantity": 1 }
  ]
}
```
> A replay can return `status: RELEASED`/`EXPIRED`/`COMMITTED`. order-service must check `status` rather than assume `RESERVED`.

**Error responses**
| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` / `MALFORMED_REQUEST` | Invalid body, duplicate productIds, `ttlMinutes` out of range |
| 401 | `INVALID_INTERNAL_TOKEN` | Bad internal token |
| 409 | `INSUFFICIENT_STOCK` | At least one item cannot be held. Nothing is reserved |
| 503 | `DOWNSTREAM_UNAVAILABLE` | DB deadlock/lock timeout persisted after 2 internal retries (rare) |

`409` example:
```json
{
  "type": "https://shopmcp.dev/errors/insufficient-stock",
  "title": "Insufficient stock",
  "status": 409,
  "detail": "1 item(s) cannot be reserved.",
  "instance": "/internal/v1/inventory/reservations",
  "code": "INSUFFICIENT_STOCK",
  "correlationId": "c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11",
  "timestamp": "2026-10-14T10:15:30.123Z",
  "unavailableItems": [
    { "productId": "6b2d4f8a-3c5e-4a7b-9d1f-2e4a6b8c0d31", "requested": 5, "available": 3 }
  ]
}
```

**curl example**
```bash
curl -s -X POST http://localhost:8084/internal/v1/inventory/reservations \
  -H "X-Internal-Token: $INTERNAL_TOKEN" -H "X-User-Id: 3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22" \
  -H "Content-Type: application/json" \
  -d '{"orderId":"e4f6a8b0-2c3d-4e5f-9a1b-7c8d9e0f1a23","items":[{"productId":"5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20","quantity":2},{"productId":"8d4f6b0c-5e7a-4c9d-b1f3-4a6c8e0f2b53","quantity":1}],"ttlMinutes":15}'
```

### 12. Commit reservation

| | |
|---|---|
| Method & path | `POST /internal/v1/inventory/reservations/{reservationId}/commit` |
| Via gateway | — (Internal — not routed by gateway) |
| Access | 🔒 internal — order-service (payment succeeded) |
| Idempotent | yes: already `COMMITTED` → `200` with the same body, no changes |

**Request headers**: `X-Internal-Token` (required), `X-Correlation-Id`, `X-User-Id`.

**Path / query parameters**
| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `reservationId` | UUID string | yes | — | valid UUID |

**Request body**: none.

**Processing flow**
1. **Transaction**:
   1. `findById(reservationId)` → empty → `404 RESERVATION_NOT_FOUND`.
   2. `COMMITTED` → return as is (idempotent). `RELEASED` / `EXPIRED` → `409 RESERVATION_NOT_ACTIVE`.
   3. `transitionReservation(id, COMMITTED, now)` = `UPDATE … WHERE id = ? AND status = 'RESERVED'`. 0 rows → a concurrent release/expiry/commit won → re‑read and go back to step 2.
   4. Items sorted by `productId`: `commit(productId, q)` = `reserved = reserved − q WHERE reserved >= q` (0 rows = invariant broken → `500`, logged `ERROR`).
   5. Insert one `COMMIT` movement per item (`quantity_delta 0`, `reserved_delta −q`).
2. After commit: `LowStockService.evaluate(productId)` for each item (fire‑and‑forget notification).
3. Return `ReservationDto`.

A `RESERVED` reservation **past** `expires_at` but not yet expired by the job (grace period) is still committed: order-service owns the payment deadline.

**Success response** — `200 OK`
```json
{ "reservationId": "2b7e9c1d-4f3a-4b8e-a6d2-9e1f3c5a7b80", "orderId": "e4f6a8b0-2c3d-4e5f-9a1b-7c8d9e0f1a23",
  "status": "COMMITTED", "expiresAt": "2026-10-14T10:30:30.123Z",
  "items": [ { "productId": "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20", "quantity": 2 },
             { "productId": "8d4f6b0c-5e7a-4c9d-b1f3-4a6c8e0f2b53", "quantity": 1 } ] }
```

**Error responses**
| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | `reservationId` not a UUID |
| 401 | `INVALID_INTERNAL_TOKEN` | Bad internal token |
| 404 | `RESERVATION_NOT_FOUND` | Unknown reservation |
| 409 | `RESERVATION_NOT_ACTIVE` | Reservation is `RELEASED` or `EXPIRED` (order-service must refund the payment) |

**curl example**
```bash
curl -s -X POST http://localhost:8084/internal/v1/inventory/reservations/2b7e9c1d-4f3a-4b8e-a6d2-9e1f3c5a7b80/commit \
  -H "X-Internal-Token: $INTERNAL_TOKEN"
```

### 13. Release reservation

| | |
|---|---|
| Method & path | `POST /internal/v1/inventory/reservations/{reservationId}/release` |
| Via gateway | — (Internal — not routed by gateway) |
| Access | 🔒 internal — order-service (cancel before payment, 15‑min order expiry, checkout compensation) |
| Idempotent | yes: `RELEASED` or `EXPIRED` → `200` with the current state, no changes |

**Request headers**: `X-Internal-Token` (required), `X-Correlation-Id`, `X-User-Id`.

**Path / query parameters**
| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `reservationId` | UUID string | yes | — | valid UUID |

**Request body**: none.

**Processing flow**
1. **Transaction**:
   1. `findById` → empty → `404 RESERVATION_NOT_FOUND`.
   2. `RELEASED` / `EXPIRED` → return as is (idempotent; stock already back).
   3. `COMMITTED` → `409 RESERVATION_NOT_ACTIVE`, **no stock change**. The goods were paid for; putting them back must go through **returns** (endpoint 14), which is audited against the order. Silently answering `200` here would hide an order-service bug or a payment/expiry race.
   4. `transitionReservation(id, RELEASED, now)` (`WHERE status = 'RESERVED'`; 0 rows → re‑read, back to 2).
   5. Items sorted by `productId`: `release(productId, q)` = `available + q, reserved − q`.
   6. Insert `RELEASE` movements (`quantity_delta +q`, `reserved_delta −q`); `resetLowStockFlag(productId)` for each item (same tx).
2. Return `ReservationDto`.

**Success response** — `200 OK`
```json
{ "reservationId": "2b7e9c1d-4f3a-4b8e-a6d2-9e1f3c5a7b80", "orderId": "e4f6a8b0-2c3d-4e5f-9a1b-7c8d9e0f1a23",
  "status": "RELEASED", "expiresAt": "2026-10-14T10:30:30.123Z",
  "items": [ { "productId": "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20", "quantity": 2 },
             { "productId": "8d4f6b0c-5e7a-4c9d-b1f3-4a6c8e0f2b53", "quantity": 1 } ] }
```

**Error responses**
| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | `reservationId` not a UUID |
| 401 | `INVALID_INTERNAL_TOKEN` | Bad internal token |
| 404 | `RESERVATION_NOT_FOUND` | Unknown reservation |
| 409 | `RESERVATION_NOT_ACTIVE` | Reservation is already `COMMITTED` (use returns instead) |

**curl example**
```bash
curl -s -X POST http://localhost:8084/internal/v1/inventory/reservations/2b7e9c1d-4f3a-4b8e-a6d2-9e1f3c5a7b80/release \
  -H "X-Internal-Token: $INTERNAL_TOKEN"
```

### 14. Return stock (cancel after confirmation)

| | |
|---|---|
| Method & path | `POST /internal/v1/inventory/returns` |
| Via gateway | — (Internal — not routed by gateway) |
| Access | 🔒 internal — order-service (cancel of a `CONFIRMED` order) |
| Idempotent | **yes, per `orderId + productId`** (unique movement key). Replays return the same response |

**Request headers**: `X-Internal-Token` (required), `X-Correlation-Id`, `X-User-Id`, `Content-Type`.

**Request body**
```json
{
  "orderId": "e4f6a8b0-2c3d-4e5f-9a1b-7c8d9e0f1a23",
  "items": [
    { "productId": "5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20", "quantity": 2 },
    { "productId": "8d4f6b0c-5e7a-4c9d-b1f3-4a6c8e0f2b53", "quantity": 1 }
  ]
}
```
| Field | Type | Required | Rules |
|---|---|---|---|
| `orderId` | UUID string | yes | must have a `COMMITTED` reservation |
| `items` | array | yes | `1..50` lines, distinct `productId`s |
| `items[].productId` | UUID string | yes | must be part of that reservation |
| `items[].quantity` | int | yes | `1..` reserved quantity of that product |

**Processing flow**
1. Validate.
2. `findByOrderId(orderId)` → empty → `404 RESERVATION_NOT_FOUND`; status `≠ COMMITTED` → `409 RESERVATION_NOT_ACTIVE` (a not‑yet‑paid order must be *released*, not returned).
3. Check each line against the reservation items: unknown product or `quantity > reserved` → `400 VALIDATION_FAILED` (field `items[i]`). Nothing is changed if any line is invalid.
4. For each line **sorted by `productId`**, in **its own transaction**:
   1. `existsByReferenceIdAndProductIdAndType(orderId, productId, RETURN)` → already returned → count it, skip.
   2. `increaseAvailable(productId, null, q, maxStock)`; `readQuantities`; insert `RETURN` movement (`reference_type ORDER`, `reference_id = orderId`, `quantity_delta +q`); `resetLowStockFlag(productId)`.
   3. A concurrent duplicate hits `uk_stock_movements_ref` → `DuplicateKeyException` → this line's transaction rolls back (the increment is undone) → count as already returned.
5. Return `{orderId, returnedItems}` where `returnedItems` = number of lines now in the returned state (newly returned **plus** previously returned). A full replay therefore returns the same number.

**Success response** — `200 OK`
```json
{ "orderId": "e4f6a8b0-2c3d-4e5f-9a1b-7c8d9e0f1a23", "returnedItems": 2 }
```

**Error responses**
| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` / `MALFORMED_REQUEST` | Invalid body; product not in the reservation; quantity above reserved |
| 401 | `INVALID_INTERNAL_TOKEN` | Bad internal token |
| 404 | `RESERVATION_NOT_FOUND` | No reservation for `orderId` |
| 409 | `RESERVATION_NOT_ACTIVE` | Reservation not `COMMITTED` |

**curl example**
```bash
curl -s -X POST http://localhost:8084/internal/v1/inventory/returns \
  -H "X-Internal-Token: $INTERNAL_TOKEN" -H "X-User-Id: 3f2b8c1e-5d4a-4e7b-9a10-6c2d8e4f1a22" \
  -H "Content-Type: application/json" \
  -d '{"orderId":"e4f6a8b0-2c3d-4e5f-9a1b-7c8d9e0f1a23","items":[{"productId":"5a1c3e7f-2b4d-4f6a-8c9e-1d3f5a7b9c20","quantity":2},{"productId":"8d4f6b0c-5e7a-4c9d-b1f3-4a6c8e0f2b53","quantity":1}]}'
```

---

## Notes on the reserve algorithm

**Why sort by `productId`?** Each conditional `UPDATE` takes an exclusive InnoDB row lock that is held until the transaction ends. Suppose order A reserves `[P1, P2]` and order B reserves `[P2, P1]` at the same time: A locks P1, B locks P2, then A waits for P2 and B waits for P1 — a **deadlock**. MySQL detects it and kills one transaction (error 1213), which shows up as a random failure. When every transaction locks rows in the same global order (ascending `productId`), B waits for P1 behind A instead of grabbing P2 first, so a cycle can never form. Commit, release, expiry and returns use the same order.

**Why a pre‑check *and* conditional updates?** The pre‑check (plain `SELECT`) is cheap, takes no locks and reports **every** short item, which order-service and the chat assistant can show to the user. It is only advice: stock can change a millisecond later. The conditional `UPDATE … WHERE available_quantity >= :q` is the real, race‑free guard.
