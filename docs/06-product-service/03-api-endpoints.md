# 06.3 — Product Service: API Endpoints

Base URL via gateway: `http://localhost:8080`. Direct (local debugging and internal calls): `http://localhost:8083`.
Legend: 🌐 public · 🏪 `store:manage` (approved vendor, i.e. shop owner) · 🔑 `perm` = the gateway requires that permission (ADMIN or any role holding it) · **(own)** = scoped by product-service to the caller's own store.

> **Access is enforced by the API gateway, not by this service.** The gateway's rule table (`shopmcp.gateway.access` in api-gateway) maps method + path to a required permission and rejects callers without it (`401` / `403`) before the request reaches product-service. product-service has no `@PreAuthorize`, no role checks and no role-specific paths (no `/api/admin/**`, no `/api/vendor/**`): there is one endpoint per resource under `/api/products`, and the data scope is decided here. The gateway is the only entry point and the only place that validates the Firebase ID token. It strips any client-sent `X-User-*` headers and, for authenticated calls, sets `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions` (comma-joined effective permissions, `ADMIN` already expanded). product-service validates nothing; it builds the caller from these headers and uses the permissions to decide scope: `products:read` widens the product view, `store:manage` gives the owner view of the caller's own store on reads, and on the status `PATCH` `products:moderate` selects moderation rules while `store:manage` selects owner rules. `/internal/**` endpoints are hidden from `/v3/api-docs` (`springdoc.paths-to-exclude: /internal/**`). See [07-roles-and-permissions.md](../01-cross-cutting/07-roles-and-permissions.md).

## Summary

| # | Method | Path | Access | Gateway rule | Description |
|---|---|---|---|---|---|
| 1 | GET | `/api/categories` | 🌐 | `catalog-public` | Active category tree (two levels) |
| 2 | GET | `/api/categories/{categoryId}` | 🌐 | `catalog-public` | One active category with children and breadcrumb |
| 3 | GET | `/api/products` | 🌐, widened by `products:read` or by `store:manage` + own `vendorId` | `catalog-public` | Search products. Public: visible products only. With `products:read`: any status, hidden products, `status` filter, managed fields. With `store:manage` and `vendorId` = own store: the same for the own store only |
| 4 | GET | `/api/products/{productId}` | 🌐, widened by `products:read` or for the owning store | `catalog-public` | Product detail. Public: visible products only (else `404`). With `products:read`, or `store:manage` on an own product: any status, plus managed fields |
| 5 | POST | `/api/products` | 🏪 (own) | `product-create` | Create a product in the caller's own store + its inventory record |
| 6 | PUT | `/api/products/{productId}` | 🏪 (own) | `product-update` | Update editable fields, replace attributes |
| 7 | PATCH | `/api/products/{productId}/status` | 🔑 `products:moderate` (any product) or 🏪 (own) | `product-status` | Activate / deactivate a product |
| 8 | POST | `/api/products/{productId}/images` | 🏪 (own) | `product-images` | Upload an image (multipart) to GitHub |
| 9 | DELETE | `/api/products/{productId}/images/{imageId}` | 🏪 (own) | `product-images` | Delete an image (GitHub + DB) |
| 10 | PATCH | `/api/products/{productId}/images/{imageId}/primary` | 🏪 (own) | `product-images` | Make an image the primary one |
| 11 | POST | `/api/categories` | 🔑 `categories:manage` | `categories-manage` | Create a category |
| 12 | PUT | `/api/categories/{categoryId}` | 🔑 `categories:manage` | `categories-manage` | Update a category |
| 13 | DELETE | `/api/categories/{categoryId}` | 🔑 `categories:manage` | `categories-manage` | Delete an empty category |
| 14 | POST | `/internal/products/batch` | Internal | not routed, not in OpenAPI | Product snapshots for cart / order |
| 15 | PATCH | `/internal/products/by-vendor/{vendorId}/visibility` | Internal | not routed, not in OpenAPI | Hide / show all products of a vendor |
| 16 | POST | `/api/products/search` | 🌐, `scope = MY_STORE` needs `store:manage` | `catalog-search` | Search products with a JSON body, including a creation date range |
| 17 | GET | `/internal/products/summary` | Internal | not routed, not in OpenAPI | Product counts, optionally of one vendor (order-service dashboards) |
| 18 | GET | `/api/products/{productId}/reviews` | 🌐 | `catalog-public` | Visible reviews, newest first |
| 19 | POST | `/api/products/{productId}/reviews` | 🔑 `reviews:write:own` | see README rule 21 | Review a delivered product |
| 20 | GET, PUT, DELETE | `/api/products/{productId}/reviews/me` | 🔑 `reviews:write:own` | see README rule 21 | Read, edit or delete my review |
| 21 | GET | `/api/reviews` | 🔑 `reviews:moderate` (all) or `store:manage` (own store) | see README rule 21 | List reviews, hidden ones included |
| 22 | PATCH | `/api/reviews/{reviewId}/status` | 🔑 `reviews:moderate` | see README rule 21 | Hide or show a review |
| 23 | GET | `/api/wishlist` | 🔑 `wishlist:manage:own` | see README rule 21 | My wishlist, newest first |
| 24 | PUT, DELETE | `/api/wishlist/{productId}` | 🔑 `wishlist:manage:own` | see README rule 21 | Save or remove a product |
| 25 | POST | `/internal/products/{productId}/back-in-stock` | Internal | not routed, not in OpenAPI | Notify the customers who saved the product |

## Conventions used on every endpoint

- **Errors** use RFC 9457 Problem Details ([01-api-conventions.md §4.2](../01-cross-cutting/01-api-conventions.md#42-error-response--rfc-9457-problem-details)). Every endpoint can also return `500 INTERNAL_ERROR`, and the gateway can return `429 RATE_LIMITED`. These two are not repeated in the tables below.
- **Auth errors** on non-public endpoints: `401 UNAUTHORIZED` / `401 TOKEN_EXPIRED` / `401 TOKEN_REVOKED` come from the gateway (no, bad, expired or revoked ID token). product-service itself returns only `401 UNAUTHORIZED`, when an endpoint needs the caller's identity and the request has no `X-User-Id`. `403 FORBIDDEN` normally comes from the gateway, when the endpoint's gateway rule (`product-create`, `product-update`, `product-status`, `product-images`, `categories-manage`) finds the required permission missing. product-service itself returns `403 FORBIDDEN` only on #7 when neither `products:moderate` nor `store:manage` is forwarded. Store-scoped writes can also return `403 VENDOR_NOT_ACTIVE` (business rule).
- **Store-scoped writes (5, 6, 8–10, and #7 without `products:moderate`)** first resolve the caller's vendor via vendor-service (cached 60 s). Not `APPROVED` → `403 VENDOR_NOT_ACTIVE`. vendor-service down (cache miss) → `503 DOWNSTREAM_UNAVAILABLE` / `504 DOWNSTREAM_TIMEOUT`. Another store's product → `404 PRODUCT_NOT_FOUND`.
- **Owner view on reads (3, 4):** with `store:manage` forwarded and an `X-User-Id`, the service resolves the caller's vendor the same way (#3 only when `vendorId` is set). Not approved → the public view.
- **Common request headers**

| Header | Required | Notes |
|---|---|---|
| `Authorization: Bearer <Firebase ID token>` | Non-public endpoints (client → gateway) | Validated by the gateway only (also on public `GET`s when present). product-service never reads it |
| `X-User-Id` | Set by the gateway | Token `sub`. Absent → anonymous caller; endpoints that need the caller return `401 UNAUTHORIZED` |
| `X-User-Email`, `X-User-Name` | Set by the gateway | URL-encoded UTF-8, omitted when the token has none. Decoded into `CurrentUser.email` / `name` |
| `X-User-Roles` | Set by the gateway | Comma-joined roles; become `ROLE_<role>` authorities |
| `X-User-Permissions` | Set by the gateway | Comma-joined effective permissions of the caller. `products:read` widens #3 and #4 (read even without `X-User-Id`), `store:manage` scopes #3–#10 to the own store (needs `X-User-Id`), `products:moderate` selects the moderation rules of #7 |
| `Content-Type: application/json` | Bodies (except #8 multipart) | |
| `X-Correlation-Id` | No | Generated by the gateway if missing, echoed on the response |

Example error body (used by all endpoints):

```json
{
  "type": "https://shopmcp.dev/errors/product-not-found",
  "title": "Product not found",
  "status": 404,
  "detail": "Product '2e7d9c1b-8a6f-4e3d-b5c2-9f0a1e2d3c4b' was not found.",
  "instance": "/api/products/2e7d9c1b-8a6f-4e3d-b5c2-9f0a1e2d3c4b",
  "code": "PRODUCT_NOT_FOUND",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "correlationId": "c0a8012e-7f3a-4c1e-9a7a-2b1d5f0c9e11",
  "timestamp": "2026-10-14T10:15:30.123Z"
}
```

---

## Public — categories

### 1. List category tree

| | |
|---|---|
| Method & path | `GET /api/categories` |
| Via gateway | `http://localhost:8080/api/categories` |
| Access | 🌐 |
| Idempotent | yes (read-only) |

**Request headers** — `X-Correlation-Id` (optional).

**Path / query parameters** — none. The tree is small (tens of rows), so it is not paginated.

**Request body** — none.

**Processing flow**
1. `CategoryRepository.findAllByActiveTrueOrderByDisplayOrderAscNameAsc()` loads all active categories in one query.
2. `CategoryMapper.toTree(...)` groups children under their parents. A child whose parent is inactive is dropped (inactive parents hide their whole subtree).
3. Return the top-level categories with nested `children`.

**Success response** — `200 OK`

```json
[
  {
    "id": "5b0e6c1a-2f4d-4a8e-9c3b-1d2e3f4a5b60",
    "name": "Electronics",
    "slug": "electronics",
    "description": "Phones, audio, wearables and accessories",
    "displayOrder": 1,
    "active": true,
    "children": [
      { "id": "8d3f2a71-6c4b-4e19-a2d5-7f0b9c1e3a42", "parentId": "5b0e6c1a-2f4d-4a8e-9c3b-1d2e3f4a5b60",
        "name": "Audio", "slug": "audio", "displayOrder": 1, "active": true, "children": [] },
      { "id": "a4c71e92-3b5d-4f60-8e1a-2c9d7b6f0e13", "parentId": "5b0e6c1a-2f4d-4a8e-9c3b-1d2e3f4a5b60",
        "name": "Wearables", "slug": "wearables", "displayOrder": 2, "active": true, "children": [] }
    ]
  },
  {
    "id": "e2b9d4c3-7a1f-4b6e-9d08-5c3a1f2e7b94",
    "name": "Fashion",
    "slug": "fashion",
    "displayOrder": 2,
    "active": true,
    "children": [
      { "id": "f7a1c3e5-9b2d-4c8f-a6e4-0d1b3c5e7f29", "parentId": "e2b9d4c3-7a1f-4b6e-9d08-5c3a1f2e7b94",
        "name": "Men's Footwear", "slug": "mens-footwear", "displayOrder": 1, "active": true, "children": [] }
    ]
  }
]
```

**Error responses**

| Status | Code | When |
|---|---|---|
| — | — | Only the common errors |

**curl example**

```bash
curl -s http://localhost:8080/api/categories
```

### 2. Get category

| | |
|---|---|
| Method & path | `GET /api/categories/{categoryId}` |
| Via gateway | `http://localhost:8080/api/categories/{categoryId}` |
| Access | 🌐 (active categories only) |
| Idempotent | yes |

**Request headers** — `X-Correlation-Id` (optional).

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `categoryId` | path, UUID | yes | — | `@UUID` |

**Request body** — none.

**Processing flow**
1. `findByIdAndActiveTrue(categoryId)`. Empty → `404 CATEGORY_NOT_FOUND`.
2. If it is a child, load its parent. If the parent is inactive → `404 CATEGORY_NOT_FOUND` (hidden subtree).
3. Load active children (`findAllByParentIdOrderByDisplayOrderAscNameAsc`, filter `active`).
4. Build `breadcrumb` = `[parent, self]` or `[self]`.

**Success response** — `200 OK`

```json
{
  "id": "8d3f2a71-6c4b-4e19-a2d5-7f0b9c1e3a42",
  "parentId": "5b0e6c1a-2f4d-4a8e-9c3b-1d2e3f4a5b60",
  "name": "Audio",
  "slug": "audio",
  "description": "Earbuds, headphones and speakers",
  "displayOrder": 1,
  "active": true,
  "children": [],
  "breadcrumb": [
    { "id": "5b0e6c1a-2f4d-4a8e-9c3b-1d2e3f4a5b60", "name": "Electronics", "slug": "electronics" },
    { "id": "8d3f2a71-6c4b-4e19-a2d5-7f0b9c1e3a42", "name": "Audio", "slug": "audio" }
  ]
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | `categoryId` is not a UUID |
| 404 | `CATEGORY_NOT_FOUND` | Unknown, inactive, or parent inactive |

**curl example**

```bash
curl -s http://localhost:8080/api/categories/8d3f2a71-6c4b-4e19-a2d5-7f0b9c1e3a42
```

---

## Catalog — products

### 3. Search products

| | |
|---|---|
| Method & path | `GET /api/products` |
| Via gateway | `http://localhost:8080/api/products` |
| Access | 🌐 gateway rule `catalog-public`. Public view: only `status = ACTIVE AND vendor_active = true`. With `products:read` forwarded: every product in any status, hidden ones included. With `store:manage` forwarded and `vendorId` = the caller's own store: every product of that store in any status (owner view). `vendorId` of another store → public view of that store |
| Idempotent | yes |

**Request headers** — `X-Correlation-Id` (optional).

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `q` | string | no | — | 2–100 chars. Matches `name` (contains) or `brand` (prefix), case-insensitive. With `products:read` it also matches the SKU. `%`, `_`, `\` are escaped |
| `status` | enum | no | all | `ACTIVE` \| `INACTIVE`. Applied with `products:read` and in the owner view; ignored in the public view (always `ACTIVE`) |
| `categoryId` | UUID | no | — | `@UUID`. A **parent** id also matches products in all its child categories. Unknown id → empty page |
| `vendorId` | UUID | no | — | `@UUID`. With `store:manage` and the caller's own vendor id → owner view |
| `minPrice` | decimal | no | — | `≥ 0`, 2 decimals |
| `maxPrice` | decimal | no | — | `≥ 0`, `≥ minPrice` |
| `page` | int | no | `0` | `≥ 0` |
| `size` | int | no | `20` | 1–100 |
| `sort` | string | no | `createdAt,desc` | `price`, `createdAt` or `name` (plus `updatedAt` with `products:read` or in the owner view), optional `,asc` / `,desc`. Anything else → `400` |

> **There is no `inStock` filter.** Stock lives in inventory-service's database, and product-service must not read it. Filtering by stock would mean fetching availability for *every* matching product before paginating, which breaks pagination and would hammer inventory-service. `inStock` is therefore **enrichment only**: one availability call for the current page. When Kafka arrives, inventory will publish stock events and product-service will keep a local `in_stock` copy that can be filtered and indexed.

**Request body** — none.

**Processing flow**
1. Bind query parameters into `ProductSearchCriteria` (`@Valid @ModelAttribute`). `ProductController` asks `CatalogViewerResolver.forSearch(vendorId)` for a `CatalogViewer`: `everything()` with `products:read`; `owner(ownVendorId)` with `store:manage`, an `X-User-Id` and `vendorId` set (vendor resolved through `VendorContextService`, not approved → public); otherwise `publicOnly()`. `ProductQueryService.search(criteria, viewer)` turns it into `CatalogView.FULL` (everything, or owner with `vendorId` = own store) or `CatalogView.PUBLIC`. Apply defaults, validate `sort` against the view's allow-list (`price → price`, `createdAt → created_at`, `name → name`, `updatedAt → updated_at` in the FULL view only, tie-breaker `id`).
2. If `categoryId` is set: `CategoryService.resolveSubtreeIds(categoryId)` → `[categoryId, child ids…]`. Unknown → return an empty page immediately.
3. Build the filter. PUBLIC: `ProductFilter(q, categoryIds, vendorId, statuses=[ACTIVE], vendorActive=true, minPrice, maxPrice)`. FULL: `ProductFilter(q (management tokens), categoryIds, vendorId, status (optional), vendorActive=any, minPrice, maxPrice)`.
4. `Mono.zip(productQueryRepository.search(filter, pageable).collectList(), productQueryRepository.count(filter))`. Example SQL:
   ```sql
   SELECT p.* FROM products p
   WHERE p.status = 'ACTIVE' AND p.vendor_active = TRUE
     AND p.category_id IN (:categoryIds)
     AND (p.name LIKE CONCAT('%', :q, '%') OR p.brand LIKE CONCAT(:q, '%'))
     AND p.price BETWEEN :minPrice AND :maxPrice
   ORDER BY p.price ASC, p.id ASC
   LIMIT :size OFFSET :offset
   ```
5. Empty page → return it (no downstream calls).
6. Enrich the page **in parallel** (`Mono.zip`):
   - Primary images: `findPrimaryByProductIdIn(ids)` (DB).
   - Categories: names for `CategoryRefResponse` (DB, one `findAllById`).
   - Vendors: **one** `POST /internal/vendors/batch {vendorIds: distinct}`. On error/timeout/open circuit → empty map and `WARN` (store names omitted).
   - Availability: **one** `POST /internal/inventory/availability {productIds}`. On error/timeout/open circuit → `null` map and `WARN` → every item gets `inStock: null`.
7. Map each product to `ProductSummaryResponse` (`ProductMapper.toSummary` in the PUBLIC view, `toFullSummary` in the FULL view) and wrap in `PageResponse`.

**Success response** — `200 OK`

```json
{
  "content": [
    {
      "id": "9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f",
      "name": "boAt Airdopes 141",
      "slug": "boat-airdopes-141-9f1c2d",
      "brand": "boAt",
      "price": 1299.00,
      "mrp": 4490.00,
      "currency": "INR",
      "discountPercent": 71,
      "primaryImageUrl": "https://raw.githubusercontent.com/koushikdama2003/shopmcp-images/main/products/7c9e6679-7425-40de-944b-e07fc1f90ae7/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f/b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b.jpg",
      "category": { "id": "8d3f2a71-6c4b-4e19-a2d5-7f0b9c1e3a42", "name": "Audio", "slug": "audio" },
      "vendor": { "id": "7c9e6679-7425-40de-944b-e07fc1f90ae7", "storeName": "Acme Audio" },
      "inStock": true
    },
    {
      "id": "2e7d9c1b-8a6f-4e3d-b5c2-9f0a1e2d3c4b",
      "name": "boAt Rockerz 450 Bluetooth Headphones",
      "slug": "boat-rockerz-450-bluetooth-headphones-2e7d9c",
      "brand": "boAt",
      "price": 1499.00,
      "mrp": 3990.00,
      "currency": "INR",
      "discountPercent": 62,
      "category": { "id": "8d3f2a71-6c4b-4e19-a2d5-7f0b9c1e3a42", "name": "Audio", "slug": "audio" },
      "vendor": { "id": "7c9e6679-7425-40de-944b-e07fc1f90ae7", "storeName": "Acme Audio" },
      "inStock": false
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 2,
  "totalPages": 1,
  "first": true,
  "last": true
}
```

Degraded (inventory-service down): same shape, but every item has `"inStock": null`. If vendor-service is down, `vendor` is `{ "id": "…" }` without `storeName`.

**Widened view** (`X-User-Permissions` contains `products:read`, or the owner view of the own `vendorId`) — same `PageResponse` and item shape, plus the managed fields `vendorId`, `sku`, `status`, `vendorActive`, `createdAt`, `updatedAt` (they are `null`, and therefore omitted, in the public view):

```json
{
  "content": [
    {
      "id": "4d3c2b1a-0f9e-4d8c-a7b6-5e4f3d2c1b0a",
      "name": "Campus North Plus Running Shoes",
      "slug": "campus-north-plus-running-shoes-4d3c2b",
      "brand": "Campus",
      "price": 1149.00,
      "mrp": 1999.00,
      "currency": "INR",
      "discountPercent": 42,
      "category": { "id": "f7a1c3e5-9b2d-4c8f-a6e4-0d1b3c5e7f29", "name": "Men's Footwear", "slug": "mens-footwear" },
      "vendor": { "id": "1b4e28ba-2fa1-41d2-883f-0016d3cca427", "storeName": "Sneaker Street" },
      "inStock": true,
      "vendorId": "1b4e28ba-2fa1-41d2-883f-0016d3cca427",
      "sku": "SS-CMP-NORTH-9",
      "status": "ACTIVE",
      "vendorActive": false,
      "createdAt": "2026-10-09T12:00:00.000Z",
      "updatedAt": "2026-10-14T08:30:00.000Z"
    }
  ],
  "page": 0, "size": 20, "totalElements": 1, "totalPages": 1, "first": true, "last": true
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Bad UUID, `q` too short/long, `size > 100`, `minPrice > maxPrice`, unknown `status`, sort field not allowed (`updatedAt` in the public view) |
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | Gateway: a bearer token is present but invalid or expired (product-service itself never rejects a public read) |

> Enrichment failures **never** fail this endpoint (degraded read). In the owner view, a vendor-service failure on the caller's own vendor lookup (cache miss) → `503` / `504`.

**curl example**

```bash
curl -s "http://localhost:8080/api/products?q=boat&categoryId=5b0e6c1a-2f4d-4a8e-9c3b-1d2e3f4a5b60&maxPrice=2000&sort=price,asc&page=0&size=20"

curl -s "http://localhost:8080/api/products?vendorId=1b4e28ba-2fa1-41d2-883f-0016d3cca427&status=INACTIVE&sort=updatedAt,desc" \
  -H "Authorization: Bearer $CATALOG_STAFF_TOKEN"

curl -s "http://localhost:8080/api/products?vendorId=7c9e6679-7425-40de-944b-e07fc1f90ae7&status=INACTIVE&sort=updatedAt,desc" \
  -H "Authorization: Bearer $VENDOR_TOKEN"
```

The second call returns the widened view when the caller's effective permissions include `products:read` (the gateway forwards them); otherwise the same request returns the public view. The third call is a shop owner listing their own store (it replaces the old `GET /api/vendor/products`): every status, the old filters `q`, `status`, `categoryId`, `page`, `size`, `sort`, and the managed fields. Another owner sending the same `vendorId` gets only that store's visible products.

#### Search with a body: `POST /api/products/search`

Takes the filters of endpoint 3 as JSON, plus:

| Field | Default | Meaning |
|---|---|---|
| `scope` | `CATALOG` | `CATALOG` is the shop. `MY_STORE` is the caller's own store in any status; it needs an `APPROVED` store and rejects another `vendorId` |
| `createdFrom`, `createdTo` | — | Creation date range, `createdTo` excluded. Sorts by `createdAt` only and cannot be combined with `minPrice` or `maxPrice` |

**Own products are hidden while shopping.** In both searches, a caller with `store:manage` who sets no `vendorId` does not see products of their own store. Callers with `products:read` see every product. If vendor-service is down, the shop stays open and own products may appear; checkout still refuses them.

```bash
curl -s -X POST http://localhost:8080/api/products/search \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"scope":"MY_STORE","createdFrom":"2026-12-01T00:00:00Z","page":0,"size":20}'
```

### 4. Get product detail

| | |
|---|---|
| Method & path | `GET /api/products/{productId}` |
| Via gateway | `http://localhost:8080/api/products/{productId}` |
| Access | 🌐 gateway rule `catalog-public`. Public view: only `ACTIVE` + `vendor_active`. With `products:read` forwarded, or `store:manage` and the product belongs to the caller's own store: any status |
| Idempotent | yes |

**Request headers** — `X-Correlation-Id` (optional).

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `productId` | path, UUID | yes | — | `@UUID` |

**Request body** — none.

**Processing flow**
1. `ProductController` asks `CatalogViewerResolver.forDetail()` for the `CatalogViewer` (everything with `products:read`; owner of the own store with `store:manage` and an `X-User-Id`; else public only) and calls `ProductQueryService.findById(productId, viewer)`. Load the product; the view is FULL when the viewer sees everything or owns `product.vendorId`, else PUBLIC. PUBLIC: unknown, `INACTIVE`, or vendor suspended → `404 PRODUCT_NOT_FOUND`. FULL: only unknown → `404`.
2. In parallel (`Mono.zip`):
   - Images ordered by `display_order`, attributes ordered by `name` (DB).
   - Category + breadcrumb (`CategoryService.breadcrumb`). Shown even if the category was later deactivated.
   - Vendor: `POST /internal/vendors/batch {vendorIds:[vendorId]}` → degraded to `{id}` on failure.
   - Availability: `POST /internal/inventory/availability {productIds:[productId]}` → degraded to `{availableQuantity:null, inStock:null}` on failure. If inventory answers but has no record for the product → `{availableQuantity:0, inStock:false}`.
3. Map to `ProductDetailResponse` (`toDetail` in the PUBLIC view; `toFullDetail` in the FULL view, which adds `vendorId`, `status` and `vendorActive`).

**Success response** — `200 OK`

```json
{
  "id": "9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f",
  "sku": "ACME-EB-141",
  "name": "boAt Airdopes 141",
  "slug": "boat-airdopes-141-9f1c2d",
  "description": "TWS earbuds with 42 hours total playback, ENx noise cancellation and BEAST mode for gaming.",
  "brand": "boAt",
  "price": 1299.00,
  "mrp": 4490.00,
  "currency": "INR",
  "discountPercent": 71,
  "category": { "id": "8d3f2a71-6c4b-4e19-a2d5-7f0b9c1e3a42", "name": "Audio", "slug": "audio" },
  "breadcrumb": [
    { "id": "5b0e6c1a-2f4d-4a8e-9c3b-1d2e3f4a5b60", "name": "Electronics", "slug": "electronics" },
    { "id": "8d3f2a71-6c4b-4e19-a2d5-7f0b9c1e3a42", "name": "Audio", "slug": "audio" }
  ],
  "vendor": { "id": "7c9e6679-7425-40de-944b-e07fc1f90ae7", "storeName": "Acme Audio" },
  "images": [
    {
      "id": "b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b",
      "url": "https://raw.githubusercontent.com/koushikdama2003/shopmcp-images/main/products/7c9e6679-7425-40de-944b-e07fc1f90ae7/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f/b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b.jpg",
      "contentType": "image/jpeg",
      "sizeBytes": 284512,
      "altText": "boAt Airdopes 141 in Bold Black",
      "primary": true,
      "displayOrder": 0,
      "createdAt": "2026-10-10T08:12:44.512Z"
    }
  ],
  "attributes": [
    { "name": "Battery Life", "value": "42 hours" },
    { "name": "Bluetooth", "value": "5.3" },
    { "name": "Color", "value": "Bold Black" }
  ],
  "availability": { "availableQuantity": 48, "inStock": true },
  "createdAt": "2026-10-10T08:05:11.204Z",
  "updatedAt": "2026-10-12T14:31:09.887Z"
}
```

Degraded: `"availability": { "availableQuantity": null, "inStock": null }`.

Widened view (`products:read`, or the owning store with `store:manage`): same body plus `"vendorId"`, `"status"` (e.g. `"INACTIVE"`) and `"vendorActive"`; a hidden product is returned with `200` instead of `404`.

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | `productId` is not a UUID |
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | Gateway: a bearer token is present but invalid or expired (product-service itself never rejects a public read) |
| 404 | `PRODUCT_NOT_FOUND` | Unknown; in the public view also `INACTIVE` or vendor suspended (also for a `store:manage` caller who does not own it) |

**curl example**

```bash
curl -s http://localhost:8080/api/products/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f
```

---

## Product writes

Writes go to the same `/api/products` resource. The gateway requires `store:manage` (an approved vendor, i.e. a shop owner) or, for the status change, `products:moderate`; product-service scopes the data to the caller's own store.

### 5. Create product

| | |
|---|---|
| Method & path | `POST /api/products` |
| Via gateway | `http://localhost:8080/api/products` |
| Access | 🏪 `store:manage`, gateway rule `product-create`. The product is created in the caller's own store; `vendorId` is never accepted from the body. Handled by `ProductManagementController` → `ProductManagementService` |
| Idempotent | no. A retry after a lost response returns `409 SKU_ALREADY_EXISTS`, which tells the client the first attempt succeeded |

**Request headers** — `Authorization` (required), `Content-Type: application/json`, `X-Correlation-Id`.

**Path / query parameters** — none.

**Request body**

```json
{
  "sku": "acme-eb-141",
  "name": "boAt Airdopes 141",
  "description": "TWS earbuds with 42 hours total playback, ENx noise cancellation and BEAST mode for gaming.",
  "brand": "boAt",
  "price": 1299.00,
  "mrp": 4490.00,
  "categoryId": "8d3f2a71-6c4b-4e19-a2d5-7f0b9c1e3a42",
  "initialStock": 50,
  "lowStockThreshold": 5,
  "attributes": [
    { "name": "Color", "value": "Bold Black" },
    { "name": "Battery Life", "value": "42 hours" },
    { "name": "Bluetooth", "value": "5.3" }
  ]
}
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `sku` | string | yes | `^[A-Za-z0-9][A-Za-z0-9_-]{1,63}$`. Trimmed and upper-cased. Unique per vendor |
| `name` | string | yes | 2–200 chars |
| `description` | string | no | ≤ 5,000 chars |
| `brand` | string | no | ≤ 100 chars |
| `price` | decimal | yes | 1.00 – 9,999,999.99, max 2 decimals |
| `mrp` | decimal | no | same range, **≥ `price`**. Defaults to `price` |
| `categoryId` | UUID | yes | Must exist, be `active`, and be a **leaf** (no children) |
| `initialStock` | int | yes | 0 – 100,000 |
| `lowStockThreshold` | int | no | 0 – 10,000, default **5** |
| `attributes` | array | no | ≤ 20 items. Each `name` 1–50, `value` 1–100, names unique (case-insensitive) |

**Processing flow**
1. Bean Validation (`@Valid`, `@ValidPricing`, `@UniqueAttributeNames`) → `400 VALIDATION_FAILED`.
2. Resolve vendor (`requireApprovedVendor`) → `vendorId`. Not `APPROVED` → `403 VENDOR_NOT_ACTIVE`.
3. `CategoryService.requireActiveLeaf(categoryId)`: unknown/inactive → `404 CATEGORY_NOT_FOUND`; has children → `400 VALIDATION_FAILED` (`field: categoryId`, "must be a leaf category").
4. Normalize SKU, then `existsByVendorIdAndSku` → `409 SKU_ALREADY_EXISTS`.
5. Build the entity: `markNew()` (UUID), slug `boat-airdopes-141-9f1c2d`, `mrp` defaulted, `currency = INR`, `status = ACTIVE`, `vendorActive = true`.
6. **Local transaction** (`TransactionalOperator`): insert `products` + insert `product_attributes`. A `DuplicateKeyException` on `uk_products_vendor_sku` (race) → `409 SKU_ALREADY_EXISTS`. The transaction **commits** before step 7.
7. `InventoryClient.createInventory({productId, vendorId, initialQuantity: initialStock, lowStockThreshold})` → `POST /internal/inventory`, 2 s timeout, up to 2 retries on transient errors. `409 INVENTORY_ALREADY_EXISTS` is treated as **success** (an earlier attempt whose response was lost already created it).
8. **If step 7 fails** (connect error, 5xx, open circuit, timeout, or an unexpected 4xx): **compensate** with `productRepository.deleteById(productId)` (attributes cascade), log `WARN` with `productId`, then return `503 DOWNSTREAM_UNAVAILABLE` (or `504 DOWNSTREAM_TIMEOUT`). If the compensation itself fails → log `ERROR` ("orphan product without inventory"). The product stays hidden from buyers in practice, because cart and checkout need an inventory record.
9. Map to `ManagedProductResponse` (with `inventory` from the `InventoryDto`) and return `201`.

> **Why compensation and not a distributed transaction?** `product_db` and `inventory_db` belong to different services. XA/2PC would need both services to share a transaction coordinator, hold locks across a network hop, and fail badly when one side is down, and R2DBC does not support XA anyway. Instead the product row is committed first, then inventory is called, and on failure the product is deleted again (a **compensating action**). The window where a product exists without inventory is a few seconds and harmless: the vendor gets an error and retries. A timeout where inventory *did* create the record leaves an orphan inventory row keyed by a product id that no longer exists, which no one can reference. This is acceptable now. A reconciliation job, or the outbox pattern when Kafka arrives, removes it later.

**Success response** — `201 Created`, `Location: /api/products/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f`

```json
{
  "id": "9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f",
  "vendorId": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
  "sku": "ACME-EB-141",
  "name": "boAt Airdopes 141",
  "slug": "boat-airdopes-141-9f1c2d",
  "description": "TWS earbuds with 42 hours total playback, ENx noise cancellation and BEAST mode for gaming.",
  "brand": "boAt",
  "price": 1299.00,
  "mrp": 4490.00,
  "currency": "INR",
  "status": "ACTIVE",
  "vendorActive": true,
  "deactivatedByAdmin": false,
  "category": { "id": "8d3f2a71-6c4b-4e19-a2d5-7f0b9c1e3a42", "name": "Audio", "slug": "audio" },
  "images": [],
  "attributes": [
    { "name": "Battery Life", "value": "42 hours" },
    { "name": "Bluetooth", "value": "5.3" },
    { "name": "Color", "value": "Bold Black" }
  ],
  "inventory": { "availableQuantity": 50, "reservedQuantity": 0, "lowStockThreshold": 5 },
  "version": 0,
  "createdAt": "2026-10-14T10:15:30.123Z",
  "updatedAt": "2026-10-14T10:15:30.123Z"
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Field rules, `mrp < price`, duplicate attribute names, > 20 attributes, category not a leaf |
| 400 | `MALFORMED_REQUEST` | Unparseable JSON |
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | Gateway: no, invalid or expired ID token. product-service: `UNAUTHORIZED` when the request has no `X-User-Id` |
| 403 | `FORBIDDEN` | Returned by the gateway: rule `product-create`, caller lacks `store:manage` |
| 403 | `VENDOR_NOT_ACTIVE` | Vendor not `APPROVED` |
| 404 | `CATEGORY_NOT_FOUND` | Unknown or inactive category |
| 409 | `SKU_ALREADY_EXISTS` | SKU already used by this vendor |
| 503 | `DOWNSTREAM_UNAVAILABLE` | vendor-service down (cache miss), **or** inventory-service down → product deleted (compensated) |
| 504 | `DOWNSTREAM_TIMEOUT` | vendor- or inventory-service timed out → product deleted (compensated) |

**curl example**

```bash
curl -s -X POST http://localhost:8080/api/products \
  -H "Authorization: Bearer $VENDOR_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{
        "sku": "acme-eb-141",
        "name": "boAt Airdopes 141",
        "brand": "boAt",
        "price": 1299.00,
        "mrp": 4490.00,
        "categoryId": "8d3f2a71-6c4b-4e19-a2d5-7f0b9c1e3a42",
        "initialStock": 50,
        "attributes": [ { "name": "Color", "value": "Bold Black" } ]
      }'
```

### 6. Update product

| | |
|---|---|
| Method & path | `PUT /api/products/{productId}` |
| Via gateway | `http://localhost:8080/api/products/{productId}` |
| Access | 🏪 `store:manage`, gateway rule `product-update`. Own store only (`findByIdAndVendorId`); another store's product → `404` |
| Idempotent | yes (full replacement of editable fields) |

**Request headers** — `Authorization` (required), `Content-Type: application/json`, `X-Correlation-Id`.

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `productId` | path, UUID | yes | — | `@UUID` |

**Request body**

```json
{
  "name": "boAt Airdopes 141 ANC",
  "description": "Now with 32 dB active noise cancellation and 42 hours total playback.",
  "brand": "boAt",
  "price": 1499.00,
  "mrp": 4990.00,
  "categoryId": "8d3f2a71-6c4b-4e19-a2d5-7f0b9c1e3a42",
  "attributes": [
    { "name": "Color", "value": "Bold Black" },
    { "name": "Battery Life", "value": "42 hours" },
    { "name": "ANC", "value": "Up to 32 dB" }
  ]
}
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `name` | string | yes | 2–200 chars. The slug does **not** change (stable URLs) |
| `description` | string | no | ≤ 5,000. `null` clears it |
| `brand` | string | no | ≤ 100. `null` clears it |
| `price` | decimal | yes | 1.00 – 9,999,999.99 |
| `mrp` | decimal | no | ≥ `price`, defaults to `price` |
| `categoryId` | UUID | yes | If changed: active leaf category |
| `attributes` | array | yes (may be `[]`) | Replaces **all** attributes. ≤ 20, unique names |

`sku`, `status`, `initialStock` are not part of this DTO (SKU is immutable, status has its own endpoint, stock belongs to inventory-service).

**Processing flow**
1. Validate body.
2. Resolve vendor → `vendorId` (403 if not approved).
3. `findByIdAndVendorId(productId, vendorId)` → empty → `404 PRODUCT_NOT_FOUND` (also when it belongs to another vendor).
4. If `categoryId` changed → `requireActiveLeaf` (404 / 400).
5. **Transaction:** apply fields → `save(product)` (`@Version` check) → `deleteAllByProductId` → insert new attributes.
6. `OptimisticLockingFailureException` (a concurrent moderation status change or visibility update) → re-run steps 3–5 once.
7. Load images and return `ManagedProductResponse` (no `inventory` block).

> Price changes take effect immediately for carts (carts read live prices) but never change existing orders (orders snapshot `unit_price`).

**Success response** — `200 OK` — `ManagedProductResponse` (same shape as #5 without `inventory`, `version` incremented).

```json
{
  "id": "9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f",
  "vendorId": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
  "sku": "ACME-EB-141",
  "name": "boAt Airdopes 141 ANC",
  "slug": "boat-airdopes-141-9f1c2d",
  "price": 1499.00,
  "mrp": 4990.00,
  "currency": "INR",
  "status": "ACTIVE",
  "vendorActive": true,
  "deactivatedByAdmin": false,
  "category": { "id": "8d3f2a71-6c4b-4e19-a2d5-7f0b9c1e3a42", "name": "Audio", "slug": "audio" },
  "images": [ { "id": "b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b", "url": "https://raw.githubusercontent.com/koushikdama2003/shopmcp-images/main/products/7c9e6679-7425-40de-944b-e07fc1f90ae7/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f/b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b.jpg", "contentType": "image/jpeg", "sizeBytes": 284512, "primary": true, "displayOrder": 0, "createdAt": "2026-10-14T10:20:02.004Z" } ],
  "attributes": [
    { "name": "ANC", "value": "Up to 32 dB" },
    { "name": "Battery Life", "value": "42 hours" },
    { "name": "Color", "value": "Bold Black" }
  ],
  "version": 1,
  "createdAt": "2026-10-14T10:15:30.123Z",
  "updatedAt": "2026-10-14T11:02:45.610Z"
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Field rules, `mrp < price`, category not a leaf |
| 400 | `MALFORMED_REQUEST` | Unparseable JSON |
| 401 / 403 | `UNAUTHORIZED` / `FORBIDDEN` | No or bad ID token (gateway) or no `X-User-Id` (service) / gateway rule `product-update` (no `store:manage`) |
| 403 | `VENDOR_NOT_ACTIVE` | Vendor not `APPROVED` |
| 404 | `PRODUCT_NOT_FOUND` | Unknown or not owned |
| 404 | `CATEGORY_NOT_FOUND` | New category unknown or inactive |
| 503 / 504 | `DOWNSTREAM_UNAVAILABLE` / `DOWNSTREAM_TIMEOUT` | vendor-service (cache miss) |

**curl example**

```bash
curl -s -X PUT http://localhost:8080/api/products/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f \
  -H "Authorization: Bearer $VENDOR_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{ "name": "boAt Airdopes 141 ANC", "brand": "boAt", "price": 1499.00, "mrp": 4990.00,
        "categoryId": "8d3f2a71-6c4b-4e19-a2d5-7f0b9c1e3a42",
        "attributes": [ { "name": "Color", "value": "Bold Black" } ] }'
```

### 7. Change product status

| | |
|---|---|
| Method & path | `PATCH /api/products/{productId}/status` |
| Via gateway | `http://localhost:8080/api/products/{productId}/status` |
| Access | 🔑 `products:moderate` **or** 🏪 `store:manage`, gateway rule `product-status`. One endpoint for both: `ProductManagementController` → `ProductManagementService.changeStatus`, which picks the rules from the forwarded permissions |
| Idempotent | yes (setting the current status is a no-op) |

**Request headers** — `Authorization` (required), `Content-Type: application/json`, `X-Correlation-Id`.

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `productId` | path, UUID | yes | — | `@UUID` |

**Request body** — `UpdateProductStatusRequest` (one record for both cases)

```json
{ "status": "INACTIVE", "reason": "Out of season" }
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `status` | enum | yes | `ACTIVE` \| `INACTIVE` |
| `reason` | string | no | ≤ 500, logged only (with the caller's `userId`) |

**Processing flow**
1. Validate. Resolve the caller from the gateway headers (`401 UNAUTHORIZED` without `X-User-Id`).
2. **`products:moderate` forwarded → moderation rules** (`ProductModerationService`): `findById(productId)` with no store filter → `404 PRODUCT_NOT_FOUND` if unknown. `INACTIVE` sets `deactivatedByAdmin = true`, also when the owner had already turned the product off; `ACTIVE` clears it. Nothing to change → no-op. Otherwise update (`@Version`). Log `INFO` "Product status moderated" with `productId`, `vendorId`, `from`, `to`, `moderatorUserId`, `reason`.
3. **Else `store:manage` forwarded → owner rules**: resolve the caller's vendor (`403 VENDOR_NOT_ACTIVE` if not approved), `findByIdAndVendorId` → `404 PRODUCT_NOT_FOUND` when unknown or another store's product. Same status → no-op. `ACTIVE` while `deactivatedByAdmin` is `true` → `409 PRODUCT_DEACTIVATED_BY_ADMIN`. Otherwise update (`@Version`, ownership re-checked inside the update). Log `INFO` "Product status changed" with `productId`, `from`, `to`, `userId`, `reason`.
4. **Neither** → `403 FORBIDDEN` (the gateway normally rejects this first).
5. Return `ManagedProductResponse`.

> `INACTIVE` removes the product from search and detail immediately, and cart/order snapshots report `purchasable: false`. Existing orders are unaffected. Setting `ACTIVE` does not override a vendor suspension: the product stays hidden while `vendorActive = false`.

**Success response** — `200 OK` — `ManagedProductResponse` with the new `status`.

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Missing/unknown `status`, `productId` not a UUID |
| 401 | `UNAUTHORIZED` / `TOKEN_EXPIRED` | Gateway: no, invalid or expired ID token. product-service: `UNAUTHORIZED` when the request has no `X-User-Id` |
| 403 | `FORBIDDEN` | Gateway rule `product-status` (neither permission), or the same check in product-service |
| 403 | `VENDOR_NOT_ACTIVE` | Owner branch: vendor not `APPROVED` |
| 404 | `PRODUCT_NOT_FOUND` | Unknown product; owner branch also another store's product |
| 409 | `PRODUCT_DEACTIVATED_BY_ADMIN` | Owner branch: activating a product an admin deactivated |
| 503 / 504 | `DOWNSTREAM_UNAVAILABLE` / `DOWNSTREAM_TIMEOUT` | Owner branch: vendor-service (cache miss) |

**curl example**

```bash
curl -s -X PATCH http://localhost:8080/api/products/6a5b4c3d-2e1f-4a0b-9c8d-7e6f5a4b3c2d/status \
  -H "Authorization: Bearer $VENDOR_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{ "status": "ACTIVE" }'

curl -s -X PATCH http://localhost:8080/api/products/2e7d9c1b-8a6f-4e3d-b5c2-9f0a1e2d3c4b/status \
  -H "Authorization: Bearer $ADMIN_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{ "status": "INACTIVE", "reason": "Listing violates image guidelines" }'
```

---

## Product images

Own store only (gateway rule `product-images`, `store:manage`). Handled by `ProductImageController` → `ProductImageService`. Another store's product → `404 PRODUCT_NOT_FOUND`, and nothing is written to GitHub.

### 8. Upload product image

| | |
|---|---|
| Method & path | `POST /api/products/{productId}/images` |
| Via gateway | `http://localhost:8080/api/products/{productId}/images` |
| Access | 🏪 (own product) |
| Idempotent | no (each call creates a new image) |

**Request headers**

| Header | Required | Notes |
|---|---|---|
| `Authorization: Bearer <Firebase ID token>` | yes (client → gateway) | The gateway validates it and forwards `X-User-*` instead (see Conventions) |
| `Content-Type: multipart/form-data; boundary=…` | yes | Set automatically by `curl -F` |
| `X-Correlation-Id` | no | |

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `productId` | path, UUID | yes | — | `@UUID` |

**Request body** — `multipart/form-data`

| Part | Type | Required | Rules |
|---|---|---|---|
| `file` | binary | yes | ≤ 2 MB (2,097,152 bytes). JPEG, PNG or WEBP, **detected by magic bytes** (the part's `Content-Type` and filename are ignored) |
| `altText` | text | no | ≤ 255 chars, trimmed |

| Format | Magic bytes (offset 0) | Stored as |
|---|---|---|
| JPEG | `FF D8 FF` | `.jpg`, `image/jpeg` |
| PNG | `89 50 4E 47` (`\x89PNG`) | `.png`, `image/png` |
| WEBP | `52 49 46 46` (`RIFF`) + 4 size bytes + `57 45 42 50` (`WEBP`) at offset 8 | `.webp`, `image/webp` |

**Processing flow**
1. WebFlux parses the multipart body. Spring's `max-disk-usage-per-part` (3 MB) stops absurdly large parts early → `413 IMAGE_TOO_LARGE`. Missing `file` part → `400 INVALID_IMAGE`.
2. Resolve vendor → `vendorId` (403). `findByIdAndVendorId(productId, vendorId)` → `404 PRODUCT_NOT_FOUND`.
3. **Fast limit check:** `countByProductId(productId) >= 8` → `409 IMAGE_LIMIT_REACHED` (before spending a GitHub call).
4. **Read with a hard cap:** `DataBufferUtils.join(filePart.content(), 2_097_152)`. Exceeding it raises `DataBufferLimitException` → `413 IMAGE_TOO_LARGE`. Copy to `byte[]` and `DataBufferUtils.release(buffer)`. Zero bytes → `400 INVALID_IMAGE`.
5. **Validate magic bytes** (`ImageValidator.detectType`) → `ImageType` or `400 INVALID_IMAGE`.
6. `imageId = UUID.randomUUID()`. Path = `products/{vendorId}/{productId}/{imageId}.{ext}`. Base64-encode (`Base64.getEncoder()`, no line breaks).
7. **GitHub PUT** through `ImageStorageClient.store(...)` (details below). Timeout 10 s. `409`/`422` → wait 1 s (+ jitter) and retry **once**. Any other failure → `502 IMAGE_STORAGE_FAILED`. Nothing has been written to the DB yet.
8. **Transaction:** `lockById(productId)` (`SELECT id FROM products WHERE id = ? FOR UPDATE`) serializes concurrent uploads for this product → re-count images. `>= 8` (lost a race) → roll back, **best-effort GitHub delete** of the file just uploaded, `409 IMAGE_LIMIT_REACHED`. Otherwise `primary = (count == 0)`, `displayOrder = max + 1` (or `0`), and insert the `product_images` row.
9. If the DB insert fails for any other reason → best-effort GitHub delete (log `ERROR` if that also fails, creating an orphan file) → propagate the error.
10. Return `201` with `ProductImageResponse`.

**GitHub request** sent by `GithubImageStorageClient`

```http
PUT https://api.github.com/repos/koushikdama2003/shopmcp-images/contents/products/7c9e6679-7425-40de-944b-e07fc1f90ae7/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f/b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b.jpg
Authorization: Bearer github_pat_****            (never logged)
Accept: application/vnd.github+json
X-GitHub-Api-Version: 2022-11-28
User-Agent: shopmcp-product-service
Content-Type: application/json
```
```json
{
  "message": "product-service: add image b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b for product 9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f",
  "content": "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/...",
  "branch": "main"
}
```

**GitHub response** — `201 Created` (fields we read in bold in the table below; unknown fields are ignored)

```json
{
  "content": {
    "name": "b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b.jpg",
    "path": "products/7c9e6679-7425-40de-944b-e07fc1f90ae7/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f/b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b.jpg",
    "sha": "95b966ae1c166bd92f8ae7d1c313e738c731dfc3",
    "size": 284512,
    "url": "https://api.github.com/repos/koushikdama2003/shopmcp-images/contents/products/7c9e6679-7425-40de-944b-e07fc1f90ae7/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f/b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b.jpg?ref=main",
    "html_url": "https://github.com/koushikdama2003/shopmcp-images/blob/main/products/7c9e6679-7425-40de-944b-e07fc1f90ae7/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f/b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b.jpg",
    "git_url": "https://api.github.com/repos/koushikdama2003/shopmcp-images/git/blobs/95b966ae1c166bd92f8ae7d1c313e738c731dfc3",
    "download_url": "https://raw.githubusercontent.com/koushikdama2003/shopmcp-images/main/products/7c9e6679-7425-40de-944b-e07fc1f90ae7/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f/b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b.jpg",
    "type": "file"
  },
  "commit": {
    "sha": "7638417db6d59f3c431d3e1f261cc637155684cd",
    "message": "product-service: add image b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b for product 9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f",
    "author": { "name": "shopmcp-bot", "date": "2026-10-14T10:20:01Z" }
  }
}
```

| GitHub field | Stored in | Notes |
|---|---|---|
| `content.sha` | `product_images.github_sha` | Needed later for `DELETE` |
| `content.path` | `product_images.github_path` | Equals the path we sent |
| — | `product_images.url` | Built by us: `https://raw.githubusercontent.com/{owner}/{repo}/{branch}/{path}` (same as `download_url` for public repos) |

**GitHub error handling**

| GitHub response | Meaning | Our action |
|---|---|---|
| `201` / `200` | Created / updated | Continue |
| `409 Conflict` | Branch head moved during the commit (concurrent commits) | Retry once after 1 s, then `502 IMAGE_STORAGE_FAILED` |
| `422 Unprocessable Entity` | Validation, e.g. `"sha" wasn't supplied` (path already exists) or a commit race | Retry once after 1 s, then `502` |
| `401` | Bad or expired token | `502`, log `ERROR` "GitHub token rejected" (token value never logged) |
| `403` / `429` with `x-ratelimit-remaining: 0` | Rate limit (5,000 req/h per token) or secondary limit | `502`, log `WARN` with `x-ratelimit-reset` |
| `404` | Wrong owner/repo/branch, or the token cannot see the repo | `502`, log `ERROR` (configuration problem) |
| `5xx`, timeout (10 s), open `github` circuit | GitHub unavailable | `502` (a timed-out PUT is **not** retried, because it may have committed) |

Example GitHub `409` body:

```json
{
  "message": "is at 3d21ec53a331a6f037a91c368710b99387d012c1 but expected 7638417db6d59f3c431d3e1f261cc637155684cd",
  "documentation_url": "https://docs.github.com/rest/repos/contents#create-or-update-file-contents",
  "status": "409"
}
```

**Success response** — `201 Created`, `Location: https://raw.githubusercontent.com/koushikdama2003/shopmcp-images/main/products/7c9e…/9f1c…/b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b.jpg` (there is no GET-image API, so `Location` points at the stored file)

```json
{
  "id": "b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b",
  "url": "https://raw.githubusercontent.com/koushikdama2003/shopmcp-images/main/products/7c9e6679-7425-40de-944b-e07fc1f90ae7/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f/b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b.jpg",
  "contentType": "image/jpeg",
  "sizeBytes": 284512,
  "altText": "boAt Airdopes 141 in Bold Black",
  "primary": true,
  "displayOrder": 0,
  "createdAt": "2026-10-14T10:20:02.004Z"
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `INVALID_IMAGE` | Missing `file` part, empty file, not JPEG/PNG/WEBP by magic bytes |
| 400 | `VALIDATION_FAILED` | `altText` > 255 chars, bad `productId` |
| 401 / 403 | `UNAUTHORIZED` / `FORBIDDEN` | No or bad ID token (gateway) or no `X-User-Id` (service) / gateway rule `product-images` (no `store:manage`) |
| 403 | `VENDOR_NOT_ACTIVE` | Vendor not `APPROVED` |
| 404 | `PRODUCT_NOT_FOUND` | Unknown or not owned |
| 409 | `IMAGE_LIMIT_REACHED` | Product already has 8 images |
| 413 | `IMAGE_TOO_LARGE` | File > 2 MB |
| 502 | `IMAGE_STORAGE_FAILED` | GitHub error, timeout, rate limit, bad token, open circuit |
| 503 / 504 | `DOWNSTREAM_UNAVAILABLE` / `DOWNSTREAM_TIMEOUT` | vendor-service (cache miss) |

**curl example**

```bash
curl -s -X POST http://localhost:8080/api/products/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f/images \
  -H "Authorization: Bearer $VENDOR_TOKEN" \
  -F "file=@./airdopes-141-black.jpg;type=image/jpeg" \
  -F "altText=boAt Airdopes 141 in Bold Black"
```

> **Gateway note:** the gateway must allow request bodies of at least ~3 MB on `/api/products/*/images` (multipart overhead on top of 2 MB).

#### GitHub storage: limitations and security

| Topic | Detail |
|---|---|
| Not a CDN | `raw.githubusercontent.com` has no image resizing, its cache headers are short, and it can throttle hot files. Fine for development, replace before production (ADR-09) |
| Rate limit | 5,000 REST requests/hour per token, plus secondary limits on content-creating requests. Each upload/delete = 1 request (+1 on conflict retry) |
| Public repo | Raw URLs must work without auth, so **every uploaded image is public**, and history keeps deleted files forever (deleting removes it from the branch, not from git history) |
| Commit serialization | Every upload/delete is a commit on one branch. Parallel commits race for the branch head → `409`/`422`. We retry once. Heavy parallel uploads will still see some `502`s |
| Repo size | GitHub recommends repos under ~1 GB. 2 MB × 8 images × N products grows fast |
| Token scope | Fine-grained PAT, **one repository**, permission **Contents: Read and write** only, with an expiry date. Set in `shopmcp.github.token` in `application.yml` (override: `SHOPMCP_GITHUB_TOKEN`); never put the value in docs, logs or a public repository |
| Token hygiene | Never logged (WebClient logging filters out the `Authorization` header, request bodies are not logged), never echoed in Problem Details, never sent to any host other than `api.github.com` (dedicated WebClient without the internal header filter) |
| Content safety | Only magic-byte-verified images are uploaded. The file name is our own UUID, never the client's file name (no path traversal) |

### 9. Delete product image

| | |
|---|---|
| Method & path | `DELETE /api/products/{productId}/images/{imageId}` |
| Via gateway | `http://localhost:8080/api/products/{productId}/images/{imageId}` |
| Access | 🏪 (own product; image must belong to that product) |
| Idempotent | effectively yes. A repeat call returns `404 IMAGE_NOT_FOUND` with no side effects |

**Request headers** — `Authorization` (required), `X-Correlation-Id`.

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `productId` | path, UUID | yes | — | `@UUID` |
| `imageId` | path, UUID | yes | — | `@UUID` |

**Request body** — none.

**Processing flow**
1. Resolve vendor (403). `findByIdAndVendorId(productId, vendorId)` → `404 PRODUCT_NOT_FOUND`.
2. `findByIdAndProductId(imageId, productId)` → `404 IMAGE_NOT_FOUND`.
3. **GitHub DELETE** `…/contents/{github_path}` with body `{message, sha: github_sha, branch}`:
   - `200` → continue.
   - `404` → the file is already gone (an earlier partial delete) → continue.
   - `409` / `422` → retry once after 1 s.
   - Anything else → `502 IMAGE_STORAGE_FAILED`, **DB untouched** (the image stays visible and consistent).
4. **Transaction:** delete the row. If it was primary → `findFirstByProductIdOrderByDisplayOrderAsc(productId)` → `markPrimary(next.id)` (if any remain).
5. If step 4 fails after GitHub succeeded → the row points to a missing file. Log `ERROR`. The vendor's retry hits GitHub `404` → treated as gone → the row is deleted (self-healing).
6. `204 No Content`.

**GitHub request**

```http
DELETE https://api.github.com/repos/koushikdama2003/shopmcp-images/contents/products/7c9e6679-7425-40de-944b-e07fc1f90ae7/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f/b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b.jpg
Authorization: Bearer github_pat_****
Accept: application/vnd.github+json
X-GitHub-Api-Version: 2022-11-28
```
```json
{
  "message": "product-service: delete image b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b of product 9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f",
  "sha": "95b966ae1c166bd92f8ae7d1c313e738c731dfc3",
  "branch": "main"
}
```

**GitHub response** — `200 OK`

```json
{
  "content": null,
  "commit": {
    "sha": "e1f2a3b4c5d6e7f8091a2b3c4d5e6f708192a3b4",
    "message": "product-service: delete image b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b of product 9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f"
  }
}
```

**Success response** — `204 No Content` (no body).

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Bad UUIDs |
| 401 / 403 | `UNAUTHORIZED` / `FORBIDDEN` | No or bad ID token (gateway) or no `X-User-Id` (service) / gateway rule `product-images` (no `store:manage`) |
| 403 | `VENDOR_NOT_ACTIVE` | Vendor not `APPROVED` |
| 404 | `PRODUCT_NOT_FOUND` | Product unknown or not owned |
| 404 | `IMAGE_NOT_FOUND` | Image unknown or belongs to another product |
| 502 | `IMAGE_STORAGE_FAILED` | GitHub error other than `404` (after one conflict retry) |
| 503 / 504 | `DOWNSTREAM_UNAVAILABLE` / `DOWNSTREAM_TIMEOUT` | vendor-service (cache miss) |

**curl example**

```bash
curl -s -X DELETE \
  http://localhost:8080/api/products/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f/images/b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b \
  -H "Authorization: Bearer $VENDOR_TOKEN" -o /dev/null -w "%{http_code}\n"
```

### 10. Set primary image

| | |
|---|---|
| Method & path | `PATCH /api/products/{productId}/images/{imageId}/primary` |
| Via gateway | `http://localhost:8080/api/products/{productId}/images/{imageId}/primary` |
| Access | 🏪 (own product; image belongs to it) |
| Idempotent | yes |

**Request headers** — `Authorization` (required), `X-Correlation-Id`.

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `productId` | path, UUID | yes | — | `@UUID` |
| `imageId` | path, UUID | yes | — | `@UUID` |

**Request body** — none.

**Processing flow**
1. Resolve vendor (403). Product ownership (`404 PRODUCT_NOT_FOUND`). Image belongs to product (`404 IMAGE_NOT_FOUND`).
2. Already primary → return it unchanged.
3. **Transaction:** `clearPrimary(productId)` **then** `markPrimary(imageId)` (this order respects `uk_product_images_one_primary`). No GitHub call.
4. Return the updated `ProductImageResponse`.

**Success response** — `200 OK`

```json
{
  "id": "c9f3d5b7-2e4a-4f6b-8c8d-3e5a7b9d1f2c",
  "url": "https://raw.githubusercontent.com/koushikdama2003/shopmcp-images/main/products/7c9e6679-7425-40de-944b-e07fc1f90ae7/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f/c9f3d5b7-2e4a-4f6b-8c8d-3e5a7b9d1f2c.webp",
  "contentType": "image/webp",
  "sizeBytes": 156230,
  "primary": true,
  "displayOrder": 1,
  "createdAt": "2026-10-14T10:24:40.019Z"
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Bad UUIDs |
| 401 / 403 | `UNAUTHORIZED` / `FORBIDDEN` | No or bad ID token (gateway) or no `X-User-Id` (service) / gateway rule `product-images` (no `store:manage`) |
| 403 | `VENDOR_NOT_ACTIVE` | Vendor not `APPROVED` |
| 404 | `PRODUCT_NOT_FOUND` | Product unknown or not owned |
| 404 | `IMAGE_NOT_FOUND` | Image not on this product |
| 503 / 504 | `DOWNSTREAM_UNAVAILABLE` / `DOWNSTREAM_TIMEOUT` | vendor-service (cache miss) |

**curl example**

```bash
curl -s -X PATCH \
  http://localhost:8080/api/products/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f/images/c9f3d5b7-2e4a-4f6b-8c8d-3e5a7b9d1f2c/primary \
  -H "Authorization: Bearer $VENDOR_TOKEN"
```

---

## Management — categories

### 11. Create category

| | |
|---|---|
| Method & path | `POST /api/categories` |
| Via gateway | `http://localhost:8080/api/categories` |
| Access | 🔑 `categories:manage`, gateway rule `categories-manage` |
| Idempotent | no (a retry returns `409 CATEGORY_ALREADY_EXISTS`) |

**Request headers** — `Authorization` (required), `Content-Type: application/json`, `X-Correlation-Id`.

**Path / query parameters** — none.

**Request body**

```json
{
  "name": "Smart Speakers",
  "slug": "smart-speakers",
  "description": "Voice assistants and Wi-Fi speakers",
  "parentId": "5b0e6c1a-2f4d-4a8e-9c3b-1d2e3f4a5b60",
  "displayOrder": 3,
  "active": true
}
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `name` | string | yes | ≤ 100 |
| `slug` | string | no | ≤ 120, `^[a-z0-9]+(?:-[a-z0-9]+)*$`. Generated from `name` if omitted. Globally unique |
| `description` | string | no | ≤ 500 |
| `parentId` | UUID | no | `null` → top-level. Parent must exist and be top-level |
| `displayOrder` | int | no | 0–9999, default 0 |
| `active` | boolean | no | default `true` |

**Processing flow**
1. Validate. Compute the slug if absent (`SlugGenerator.categorySlug`: lower-case, ASCII-fold, non-alphanumerics → `-`).
2. `existsBySlug(slug)` → `409 CATEGORY_ALREADY_EXISTS`.
3. If `parentId`: load parent → `404 CATEGORY_NOT_FOUND`. `parent.parentId != null` → `400 CATEGORY_DEPTH_EXCEEDED`. `existsByCategoryId(parentId)` (parent holds products) → `409 CATEGORY_NOT_EMPTY` (products must stay in leaf categories).
4. Insert. A `DuplicateKeyException` on `uk_categories_slug` (race) → `409 CATEGORY_ALREADY_EXISTS`.
5. Return `201`.

**Success response** — `201 Created`, `Location: /api/categories/0e4d6b8a-5c3f-4a1e-b2d9-8f7a6c5e4d31`

```json
{
  "id": "0e4d6b8a-5c3f-4a1e-b2d9-8f7a6c5e4d31",
  "parentId": "5b0e6c1a-2f4d-4a8e-9c3b-1d2e3f4a5b60",
  "name": "Smart Speakers",
  "slug": "smart-speakers",
  "description": "Voice assistants and Wi-Fi speakers",
  "displayOrder": 3,
  "active": true,
  "children": [],
  "createdAt": "2026-10-14T09:00:00.000Z",
  "updatedAt": "2026-10-14T09:00:00.000Z"
}
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Field rules |
| 400 | `CATEGORY_DEPTH_EXCEEDED` | Parent is itself a child (would create level 3) |
| 401 / 403 | `UNAUTHORIZED` / `FORBIDDEN` | No or bad ID token (gateway) or no `X-User-Id` (service) / gateway rule `categories-manage` (no `categories:manage`) |
| 404 | `CATEGORY_NOT_FOUND` | `parentId` unknown |
| 409 | `CATEGORY_ALREADY_EXISTS` | Slug taken |
| 409 | `CATEGORY_NOT_EMPTY` | Parent already holds products |

**curl example**

```bash
curl -s -X POST http://localhost:8080/api/categories \
  -H "Authorization: Bearer $ADMIN_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{ "name": "Smart Speakers", "parentId": "5b0e6c1a-2f4d-4a8e-9c3b-1d2e3f4a5b60", "displayOrder": 3 }'
```

### 12. Update category

| | |
|---|---|
| Method & path | `PUT /api/categories/{categoryId}` |
| Via gateway | `http://localhost:8080/api/categories/{categoryId}` |
| Access | 🔑 `categories:manage`, gateway rule `categories-manage` |
| Idempotent | yes |

**Request headers** — `Authorization` (required), `Content-Type: application/json`, `X-Correlation-Id`.

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `categoryId` | path, UUID | yes | — | `@UUID` |

**Request body**

```json
{
  "name": "Audio & Headphones",
  "slug": "audio",
  "description": "Earbuds, headphones, neckbands and speakers",
  "parentId": "5b0e6c1a-2f4d-4a8e-9c3b-1d2e3f4a5b60",
  "displayOrder": 1,
  "active": true
}
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `name` | string | yes | ≤ 100 |
| `slug` | string | yes | slug pattern, unique among other categories |
| `description` | string | no | ≤ 500 |
| `parentId` | UUID | no | `null` = top-level. Not self, parent top-level |
| `displayOrder` | int | yes | 0–9999 |
| `active` | boolean | yes | `false` hides it (and its children) from the public tree and blocks new products |

**Processing flow**
1. Validate. `findById(categoryId)` → `404 CATEGORY_NOT_FOUND`.
2. `existsBySlugAndIdNot(slug, categoryId)` → `409 CATEGORY_ALREADY_EXISTS`.
3. If `parentId` changes to non-null: `parentId == categoryId` → `400 CATEGORY_DEPTH_EXCEEDED`. Parent unknown → `404`. Parent not top-level → `400 CATEGORY_DEPTH_EXCEEDED`. This category has children → `400 CATEGORY_DEPTH_EXCEEDED`. Parent holds products → `409 CATEGORY_NOT_EMPTY`.
4. Save and return `200` with `children`.

**Success response** — `200 OK` — `CategoryResponse`.

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Field rules |
| 400 | `CATEGORY_DEPTH_EXCEEDED` | Self-parent, parent is a child, or category with children moved under a parent |
| 401 / 403 | `UNAUTHORIZED` / `FORBIDDEN` | No or bad ID token (gateway) or no `X-User-Id` (service) / gateway rule `categories-manage` (no `categories:manage`) |
| 404 | `CATEGORY_NOT_FOUND` | Category or new parent unknown |
| 409 | `CATEGORY_ALREADY_EXISTS` | Slug used by another category |
| 409 | `CATEGORY_NOT_EMPTY` | New parent holds products |

**curl example**

```bash
curl -s -X PUT http://localhost:8080/api/categories/8d3f2a71-6c4b-4e19-a2d5-7f0b9c1e3a42 \
  -H "Authorization: Bearer $ADMIN_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{ "name": "Audio & Headphones", "slug": "audio", "parentId": "5b0e6c1a-2f4d-4a8e-9c3b-1d2e3f4a5b60",
        "displayOrder": 1, "active": true }'
```

### 13. Delete category

| | |
|---|---|
| Method & path | `DELETE /api/categories/{categoryId}` |
| Via gateway | `http://localhost:8080/api/categories/{categoryId}` |
| Access | 🔑 `categories:manage`, gateway rule `categories-manage` |
| Idempotent | effectively yes (second call → `404`) |

**Request headers** — `Authorization` (required), `X-Correlation-Id`.

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `categoryId` | path, UUID | yes | — | `@UUID` |

**Request body** — none.

**Processing flow**
1. `findById` → `404 CATEGORY_NOT_FOUND`.
2. `Mono.zip(existsByParentId(id), existsByCategoryId(id))`. Either true → `409 CATEGORY_NOT_EMPTY` (products in **any** status count, including `INACTIVE`).
3. `deleteById` (hard delete). The FK `ON DELETE RESTRICT` is a second safety net for races.
4. `204`.

**Success response** — `204 No Content`.

**Error responses**

| Status | Code | When |
|---|---|---|
| 401 / 403 | `UNAUTHORIZED` / `FORBIDDEN` | No or bad ID token (gateway) or no `X-User-Id` (service) / gateway rule `categories-manage` (no `categories:manage`) |
| 404 | `CATEGORY_NOT_FOUND` | Unknown |
| 409 | `CATEGORY_NOT_EMPTY` | Has child categories or products |

**curl example**

```bash
curl -s -X DELETE http://localhost:8080/api/categories/0e4d6b8a-5c3f-4a1e-b2d9-8f7a6c5e4d31 \
  -H "Authorization: Bearer $ADMIN_TOKEN" -o /dev/null -w "%{http_code}\n"
```

---

## Internal — not routed by gateway, not in OpenAPI

The gateway returns `404` for `/internal/**`. Calls go service-to-service straight to `http://localhost:8083` (the callers' `shopmcp.services.product-service`). No token of any kind is needed: `/internal/**` is protected by the network. product-service binds `server.address: 127.0.0.1`, so only processes on the same machine (the gateway and the other services) can reach it; in a container or Kubernetes deployment it runs with `SERVER_ADDRESS=0.0.0.0` inside the private network and only the gateway is exposed. Callers forward `X-Correlation-Id`, and `X-User-Id` only when they are serving a real gateway user.

### 14. Product batch snapshot

| | |
|---|---|
| Method & path | `POST /internal/products/batch` |
| Via gateway | — (**Internal — not routed by gateway**). Direct: `http://localhost:8083/internal/products/batch` |
| Access | Internal (network only, no token). Callers: cart-service, order-service |
| Idempotent | yes (read-only; safe to retry) |

**Request headers**

| Header | Required | Notes |
|---|---|---|
| `Content-Type: application/json` | yes | |
| `X-Correlation-Id` | yes (propagated) | |
| `X-User-Id` | no | Forwarded by the caller when it serves a gateway user; logging only, not checked |

**Path / query parameters** — none.

**Request body**

```json
{
  "productIds": [
    "9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f",
    "6a5b4c3d-2e1f-4a0b-9c8d-7e6f5a4b3c2d",
    "4d3c2b1a-0f9e-4d8c-a7b6-5e4f3d2c1b0a",
    "00000000-0000-4000-8000-000000000000"
  ]
}
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `productIds` | array of UUID | yes | 1–100 items, each a UUID. Duplicates are de-duplicated |

**Processing flow**
1. Validate the body (no token check).
2. `findAllByIdIn(distinctIds)`: **no status filter**. Callers need inactive products too, so they can say "no longer available".
3. `findPrimaryByProductIdIn(foundIds)` for `primaryImageUrl`.
4. Map with `purchasable = status == ACTIVE && vendorActive`. Unknown ids are **omitted**. The output follows the request order.

**Success response** — `200 OK` (unknown id `00000000-…` omitted)

```json
[
  {
    "id": "9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f",
    "vendorId": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
    "sku": "ACME-EB-141",
    "name": "boAt Airdopes 141",
    "price": 1299.00,
    "currency": "INR",
    "status": "ACTIVE",
    "purchasable": true,
    "primaryImageUrl": "https://raw.githubusercontent.com/koushikdama2003/shopmcp-images/main/products/7c9e6679-7425-40de-944b-e07fc1f90ae7/9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f/b8e2c4a6-1d3f-4e5a-9b7c-2d4f6a8c0e1b.jpg"
  },
  {
    "id": "6a5b4c3d-2e1f-4a0b-9c8d-7e6f5a4b3c2d",
    "vendorId": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
    "sku": "ACME-SW-PULSE2",
    "name": "Noise ColorFit Pulse 2 Smartwatch",
    "price": 1799.00,
    "currency": "INR",
    "status": "INACTIVE",
    "purchasable": false
  },
  {
    "id": "4d3c2b1a-0f9e-4d8c-a7b6-5e4f3d2c1b0a",
    "vendorId": "1b4e28ba-2fa1-41d2-883f-0016d3cca427",
    "sku": "SS-CMP-NORTH-9",
    "name": "Campus North Plus Running Shoes",
    "price": 1149.00,
    "currency": "INR",
    "status": "ACTIVE",
    "purchasable": false
  }
]
```

(The third product is `ACTIVE` but its vendor is suspended, so `purchasable` is `false`. `primaryImageUrl` is omitted when the product has no images.)

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Empty list, > 100 ids, non-UUID |

**curl example**

```bash
curl -s -X POST http://localhost:8083/internal/products/batch \
  -H "X-Correlation-Id: 6d0b6c9a-1f2e-4b3c-8d4e-5f6a7b8c9d0e" \
  -H "Content-Type: application/json" \
  -d '{ "productIds": ["9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f", "6a5b4c3d-2e1f-4a0b-9c8d-7e6f5a4b3c2d"] }'
```

### 15. Update vendor visibility

| | |
|---|---|
| Method & path | `PATCH /internal/products/by-vendor/{vendorId}/visibility` |
| Via gateway | — (**Internal — not routed by gateway**). Direct: `http://localhost:8083/internal/products/by-vendor/{vendorId}/visibility` |
| Access | Internal (network only, no token). Caller: vendor-service on suspend / reactivate |
| Idempotent | yes (sets an absolute value; a repeat call returns `updatedCount: 0`) |

**Request headers** — `Content-Type: application/json`, `X-Correlation-Id`, `X-User-Id` (the admin who suspended, forwarded by vendor-service; logging only).

**Path / query parameters**

| Name | Type | Required | Default | Validation |
|---|---|---|---|---|
| `vendorId` | path, UUID | yes | — | `@UUID` |

**Request body**

```json
{ "vendorActive": false }
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `vendorActive` | boolean | yes | `false` = hide all of the vendor's products, `true` = show them again |

**Processing flow**
1. Validation (no token check).
2. One statement (`ProductRepository.updateVendorActive`):
   ```sql
   UPDATE products
      SET vendor_active = :vendorActive,
          version = version + 1,
          updated_at = UTC_TIMESTAMP(6)
    WHERE vendor_id = :vendorId
      AND vendor_active <> :vendorActive
   ```
   Bumping `version` makes any in-flight vendor `PUT` (which writes every column, including `vendor_active`) fail its optimistic check and re-read, so it cannot silently undo a suspension.
3. Return the affected row count. Unknown `vendorId` → `updatedCount: 0` (not an error). `status` is **not** changed, so reactivation restores each product's previous visibility.
4. Log `INFO` "Vendor visibility changed" with `vendorId`, `vendorActive`, `updatedCount`.

**Success response** — `200 OK`

```json
{ "updatedCount": 12 }
```

**Error responses**

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Missing `vendorActive`, bad UUID |

**curl example**

```bash
curl -s -X PATCH http://localhost:8083/internal/products/by-vendor/1b4e28ba-2fa1-41d2-883f-0016d3cca427/visibility \
  -H "Content-Type: application/json" \
  -d '{ "vendorActive": false }'
```

---

## Reviews

Every product response (summary, detail, managed) carries `ratingAverage` (one decimal, `0.0` without reviews) and `ratingCount`.

### 18. List product reviews

`GET /api/products/{productId}/reviews?rating=&page=&size=` — public. Visible reviews only, newest first, optional `rating` 1–5. A product that is not visible → `404 PRODUCT_NOT_FOUND`.

```json
{
  "content": [
    {
      "id": "0b9f6a52-6f0e-3a8e-9d1c-2f4b6a8c0e13",
      "productId": "2e7d9c1b-8a6f-4e3d-b5c2-9f0a1e2d3c4b",
      "authorName": "Asha",
      "rating": 4,
      "title": "Solid",
      "comment": "Good battery.",
      "createdAt": "2026-12-24T10:15:30Z",
      "updatedAt": "2026-12-24T10:15:30Z"
    }
  ],
  "page": 0, "size": 20, "totalElements": 1, "totalPages": 1
}
```

### 19. Review a product

`POST /api/products/{productId}/reviews` → `201 Created`, `Location: /api/products/{productId}/reviews/me`.

```json
{ "rating": 4, "title": "Solid", "comment": "Good battery." }
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `rating` | int | yes | 1–5 |
| `title` | string | no | ≤ 100 |
| `comment` | string | no | ≤ 2000 |

The response adds `productName`, `vendorId` and `status` to the public fields, and `hiddenReason` when the review is hidden.

| Status | Code | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Invalid body |
| 403 | `REVIEW_NOT_ALLOWED` | Not delivered to the caller, or a product of the caller's own store |
| 404 | `PRODUCT_NOT_FOUND` | Unknown or hidden product |
| 409 | `REVIEW_ALREADY_EXISTS` | The caller already reviewed the product |
| 503 / 504 | `DOWNSTREAM_UNAVAILABLE` / `DOWNSTREAM_TIMEOUT` | order-service cannot be asked |

### 20. My review

`GET`, `PUT` (same body as #19) → `200`, `DELETE` → `204` on `/api/products/{productId}/reviews/me`. No review → `404 REVIEW_NOT_FOUND`. A hidden review stays hidden after an edit; deleting it → `409 REVIEW_HIDDEN`.

### 21. List reviews

`GET /api/reviews?vendorId=&productId=&status=&rating=&page=&size=`, newest first, hidden ones included. `status` is `VISIBLE` or `HIDDEN`.

- With `reviews:moderate`: every store, and `userId` of the author.
- Otherwise: the caller's own approved store, without `userId`. `vendorId` → `400 VALIDATION_FAILED`; store not approved → `403 VENDOR_NOT_ACTIVE`.

### 22. Hide or show a review

`PATCH /api/reviews/{reviewId}/status` → `200` with the full review.

```json
{ "status": "HIDDEN", "reason": "Abusive language" }
```

`reason` (≤ 500) is required for `HIDDEN` → else `400 VALIDATION_FAILED`. Unknown review → `404 REVIEW_NOT_FOUND`. The product and store ratings follow.

## Wishlist

### 23. My wishlist

`GET /api/wishlist?page=&size=`, newest first. `product` is the product summary of #3; it is left out when the product is no longer visible, and `available` is then `false`. `inStock` is `null` when inventory-service cannot be asked.

```json
{
  "content": [
    {
      "productId": "2e7d9c1b-8a6f-4e3d-b5c2-9f0a1e2d3c4b",
      "productName": "Acme Earbuds",
      "available": false,
      "inStock": false,
      "addedAt": "2026-12-24T10:15:30Z"
    }
  ],
  "page": 0, "size": 20, "totalElements": 1, "totalPages": 1
}
```

### 24. Save or remove a product

`PUT /api/wishlist/{productId}` → `201` when added, `200` when it was already saved; the body is one item of #23. Hidden or unknown product → `404 PRODUCT_NOT_FOUND`; more than 200 products → `409 WISHLIST_FULL`. `DELETE /api/wishlist/{productId}` → `204`, also when it was not saved.

### 25. Back in stock

`POST /internal/products/{productId}/back-in-stock`, no body → `202 Accepted`. Called by inventory-service. The notifications are sent in the background; a hidden or unknown product notifies nobody.
