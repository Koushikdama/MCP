# 06.4 — Product Service: Sequence Flows

Participants used below: **GW** = api-gateway (`:8080`), **PS** = product-service (`:8083`), **PDB** = `product_db`, **VS** = vendor-service, **IS** = inventory-service, **GH** = GitHub Contents API, **CS / OS** = cart / order service. Where the internal layering matters, product-service is split into its controller (`Ctrl`), service (`Svc`) and client classes.

**Identity in every flow.** The gateway validates the Firebase ID token, runs the logout/disable session check and the access-rule table, strips client-sent `X-User-*` headers and, for a signed-in caller, sets `X-User-Id`, `X-User-Email`, `X-User-Name`, `X-User-Roles` and `X-User-Permissions`. product-service validates no token: `GatewayUserFilter` turns those headers into a `CurrentUser` (no `X-User-Id` → anonymous) and puts `X-User-Permissions` into the Reactor context. Internal calls (`/internal/**`) carry no token; they are reachable only from the same machine or private network (`server.address: 127.0.0.1`).

| # | Flow |
|---|---|
| 1 | [Public search with enrichment](#1-public-search-with-enrichment) |
| 2 | [Product detail](#2-product-detail) |
| 3 | [Owner creates a product](#3-owner-creates-a-product) |
| 4 | [Upload a product image to GitHub](#4-upload-a-product-image-to-github) |
| 5 | [Delete a product image](#5-delete-a-product-image) |
| 6 | [Category management: create and delete](#6-category-management-create-and-delete) |
| 7 | [Internal batch called by cart / order](#7-internal-batch-called-by-cart--order) |
| 8 | [Vendor suspension changes visibility](#8-vendor-suspension-changes-visibility) |
| 9 | [Vendor context resolution (cache)](#9-vendor-context-resolution-cache) |
| 10 | [State diagrams](#10-state-diagrams) |
| 11 | [One status endpoint: moderation or owner rules](#11-one-status-endpoint-moderation-or-owner-rules) |

---

## 1. Public search with enrichment

```mermaid
sequenceDiagram
    autonumber
    actor C as Customer or MCP tool
    participant GW as api-gateway
    participant Ctrl as ProductController
    participant Svc as ProductQueryService
    participant PDB as product_db
    participant VS as vendor-service
    participant IS as inventory-service

    C->>GW: GET /api/products?q=boat&categoryId=Electronics&maxPrice=2000&sort=price,asc
    GW->>Ctrl: forward (gateway rule catalog-public; X-User-Id, X-User-Roles, X-User-Permissions when signed in)
    Ctrl->>Ctrl: bind + validate ProductSearchCriteria
    Ctrl->>Ctrl: viewer = everything (products:read), owner(own vendorId) (store:manage + X-User-Id + vendorId set, see flow 9), else public only
    Ctrl->>Svc: search(criteria, viewer)
    Svc->>Svc: view = FULL if viewer sees everything or owns criteria.vendorId, else PUBLIC
    Svc->>PDB: SELECT id FROM categories WHERE id = ? OR parent_id = ?
    PDB-->>Svc: [Electronics, Audio, Wearables]
    par page query
        Svc->>PDB: SELECT ... WHERE status='ACTIVE' AND vendor_active (PUBLIC only) AND category_id IN (...) AND name LIKE ... ORDER BY price LIMIT 20
    and count query
        Svc->>PDB: SELECT COUNT(*) ... same WHERE
    end
    PDB-->>Svc: 2 products, total 2

    par primary images
        Svc->>PDB: SELECT ... FROM product_images WHERE product_id IN (...) AND is_primary
    and store names (one call per page)
        Svc->>VS: POST /internal/vendors/batch {vendorIds}
    and stock (one call per page)
        Svc->>IS: POST /internal/inventory/availability {productIds}
    end

    alt all downstreams OK
        VS-->>Svc: [{id, storeName "Acme Audio", status}]
        IS-->>Svc: [{productId, availableQuantity 48, inStock true}, ...]
        Svc-->>Ctrl: PageResponse with inStock true/false and storeName
    else inventory-service down, slow or circuit open
        IS--xSvc: timeout (2s) or 503 after 2 retries
        Svc->>Svc: WARN "availability degraded", use null map
        Svc-->>Ctrl: PageResponse with inStock null on every item
    else vendor-service down
        VS--xSvc: error
        Svc->>Svc: WARN "store names degraded"
        Svc-->>Ctrl: PageResponse with vendor {id} only
    end
    Ctrl-->>C: 200 PageResponse of ProductSummaryResponse
```

**Notes**
- **One endpoint, two views.** In the public view the filter is pinned to `status = ACTIVE AND vendor_active = true` and the `status` parameter is ignored. With `products:read` (forwarded by the gateway in `X-User-Permissions`; read from the Reactor context, so it widens the view even without `X-User-Id`), or with `store:manage` and `vendorId` equal to the caller's own store (the owner view that replaced `GET /api/vendor/products`), the filter drops both conditions, honours `status`, allows `sort=updatedAt`, and each item carries the managed fields (`vendorId`, `sku`, `status`, `vendorActive`, `createdAt`, `updatedAt`). The response stays `PageResponse<ProductSummaryResponse>`. A `store:manage` caller passing another store's `vendorId` gets the public view of that store; without `vendorId` no vendor lookup is made.
- Exactly **one** vendor call and **one** inventory call per page, no matter the page size (≤ 100 ids, matching the batch limits). An empty page makes no downstream calls.
- The enrichment calls run in parallel (`Mono.zip`), so latency ≈ the slowest of the three, capped by the 2 s timeout.
- Fallbacks use `onErrorResume` on each enrichment `Mono` **separately**, so one failing dependency never hides the other's data. Degraded responses are still `200`.
- No stock filter: see [03-api-endpoints.md #3](03-api-endpoints.md#3-search-products). A future Kafka consumer will keep a local `in_stock` column that can be filtered.
- `inStock` is serialized as an explicit `null` (`@JsonInclude(ALWAYS)`) despite the global `non_null` setting, so clients can tell "unknown" apart from "missing".

## 2. Product detail

```mermaid
sequenceDiagram
    autonumber
    actor C as Customer
    participant GW as api-gateway
    participant PS as product-service
    participant PDB as product_db
    participant VS as vendor-service
    participant IS as inventory-service

    C->>GW: GET /api/products/9f1c2d3e-...
    GW->>PS: forward (gateway rule catalog-public)
    PS->>PS: viewer = everything (products:read), owner(own vendorId) (store:manage + X-User-Id, see flow 9), else public only
    PS->>PDB: SELECT * FROM products WHERE id = ?
    PS->>PS: view = FULL if viewer sees everything or owns product.vendorId, else PUBLIC (then status = ACTIVE and vendor_active required)
    alt not found (PUBLIC: also INACTIVE or vendor suspended)
        PDB-->>PS: empty
        PS-->>C: 404 PRODUCT_NOT_FOUND
    else visible
        PDB-->>PS: product
        par
            PS->>PDB: images ORDER BY display_order
        and
            PS->>PDB: attributes ORDER BY name
        and
            PS->>PDB: category + parent (breadcrumb)
        and
            PS->>VS: POST /internal/vendors/batch {vendorIds [vendorId]}
        and
            PS->>IS: POST /internal/inventory/availability {productIds [id]}
        end
        alt inventory OK
            IS-->>PS: [{availableQuantity 48, inStock true}]
            PS-->>C: 200 detail with availability {48, true}
        else inventory has no record for this product
            IS-->>PS: []
            PS-->>C: 200 detail with availability {0, false}
        else inventory down
            IS--xPS: timeout or 5xx
            PS-->>C: 200 detail with availability {null, null}
        end
    end
```

**Notes**
- In the public view an `INACTIVE` or suspended product is `404`. With `products:read`, or for the owning store with `store:manage`, the product is returned in any status, and the body adds `vendorId`, `status` and `vendorActive`. A bearer token, when sent, is validated on this public `GET` too, so the owner is known; an invalid token is `401`.
- The breadcrumb is built from at most two category rows (child + parent). The category tree is small enough to cache in memory later if needed (not required now).
- Vendor-service failure degrades to `vendor: {id}`, the same as in search.

## 3. Owner creates a product

```mermaid
sequenceDiagram
    autonumber
    actor V as Vendor
    participant GW as api-gateway
    participant Ctrl as ProductManagementController
    participant Svc as ProductManagementService
    participant VCS as VendorContextService
    participant VS as vendor-service
    participant PDB as product_db
    participant IC as InventoryClient
    participant IS as inventory-service

    V->>GW: POST /api/products {sku, name, price, mrp, categoryId, initialStock 50, attributes}
    GW->>Ctrl: forward (gateway rule product-create passed: caller holds store:manage) + X-User-* headers
    Ctrl->>Ctrl: currentUser from GatewayUserFilter (no X-User-Id → 401 UNAUTHORIZED), @Valid body
    Ctrl->>Svc: create(currentUser, request)
    Svc->>VCS: requireApprovedVendor(userId)
    alt cache hit (under 60s old)
        VCS-->>Svc: VendorSummaryDto
    else cache miss
        VCS->>VS: GET /internal/vendors/by-user/{userId}
        VS-->>VCS: {id, storeName, status}
        VCS->>VCS: cache for 60s
    end

    alt vendor not APPROVED (PENDING, REJECTED, SUSPENDED or 404)
        Svc-->>V: 403 VENDOR_NOT_ACTIVE
    else approved
        Svc->>PDB: category by id (active?) + EXISTS child categories
        alt unknown or inactive
            Svc-->>V: 404 CATEGORY_NOT_FOUND
        else has children (not a leaf)
            Svc-->>V: 400 VALIDATION_FAILED (categoryId must be a leaf)
        else leaf OK
            Svc->>PDB: EXISTS products WHERE vendor_id = ? AND sku = ?
            alt duplicate SKU
                Svc-->>V: 409 SKU_ALREADY_EXISTS
            else new SKU
                rect rgb(235, 245, 255)
                    Note over Svc,PDB: local transaction (TransactionalOperator)
                    Svc->>PDB: INSERT products (id generated, status ACTIVE)
                    Svc->>PDB: INSERT product_attributes x N
                    PDB-->>Svc: COMMIT
                end
                Svc->>IC: createInventory(productId, vendorId, 50, 5)
                IC->>IS: POST /internal/inventory
                alt 201 created (or 409 INVENTORY_ALREADY_EXISTS from an earlier attempt)
                    IS-->>IC: InventoryDto
                    IC-->>Svc: InventoryDto
                    Svc-->>Ctrl: ManagedProductResponse with inventory
                    Ctrl-->>V: 201 Created + Location /api/products/{id}
                else 5xx, connect error, circuit open or timeout (after 2 retries)
                    IS--xIC: failure
                    IC-->>Svc: DownstreamUnavailable or DownstreamTimeout
                    rect rgb(255, 238, 238)
                        Note over Svc,PDB: compensation
                        Svc->>PDB: DELETE FROM products WHERE id = ? (attributes cascade)
                    end
                    Svc->>Svc: WARN "product creation compensated"
                    Svc-->>V: 503 DOWNSTREAM_UNAVAILABLE (or 504 DOWNSTREAM_TIMEOUT)
                end
            end
        end
    end
```

**Notes**
- **Why not one distributed transaction:** the two rows live in two databases owned by two services. XA/2PC is not supported by R2DBC, would couple the services' availability, and holds locks across a network call. Instead: commit locally, call inventory, and **compensate** (delete the product) on failure. This is the same orchestration-with-compensation idea order-service uses at checkout.
- The product transaction **commits before** the inventory call. Holding a DB transaction open during a remote call would pin a pool connection and row locks for up to the call timeout.
- The inventory create is retried on transient errors because it is **idempotent by `productId`**: a `409 INVENTORY_ALREADY_EXISTS` means an earlier attempt succeeded, so it counts as success.
- Known gap: a timeout where inventory actually committed, followed by compensation, leaves an orphan inventory row. It is harmless (no product references it) and logged at `WARN`. It can be cleaned up later with a reconciliation job or an outbox.
- If the compensation delete fails, log `ERROR` with `productId`. That product has no inventory, so it cannot be added to a cart or ordered.
- The `VendorContextService` cache means a suspension takes up to 60 s to block vendor writes. Public visibility is cut off immediately by flow 8.

## 4. Upload a product image to GitHub

```mermaid
sequenceDiagram
    autonumber
    actor V as Vendor
    participant Ctrl as ProductImageController
    participant Svc as ProductImageService
    participant Val as ImageValidator
    participant PDB as product_db
    participant GC as GithubImageStorageClient
    participant GH as GitHub API

    V->>Ctrl: POST .../products/{productId}/images multipart file + altText
    Ctrl->>Svc: upload(user, productId, filePart, altText)
    Svc->>Svc: requireApprovedVendor (see flow 9)
    Svc->>PDB: SELECT product WHERE id = ? AND vendor_id = ?
    alt not owned or unknown
        Svc-->>V: 404 PRODUCT_NOT_FOUND
    else owned
        Svc->>PDB: SELECT COUNT(*) FROM product_images WHERE product_id = ?
        alt already 8 images
            Svc-->>V: 409 IMAGE_LIMIT_REACHED
        else room left
            Svc->>Val: readAndValidate(filePart)
            Val->>Val: DataBufferUtils.join(content, 2097152)
            alt over 2 MB
                Val-->>V: 413 IMAGE_TOO_LARGE
            else empty or magic bytes not JPEG, PNG or WEBP
                Val-->>V: 400 INVALID_IMAGE
            else valid
                Val-->>Svc: ValidatedImage(JPEG, bytes)
                Svc->>Svc: imageId = UUID, path = products/vendorId/productId/imageId.jpg, base64
                Svc->>GC: store(path, bytes, message)
                GC->>GH: PUT /repos/owner/repo/contents/path {message, content, branch}
                alt 201 Created
                    GH-->>GC: {content: {sha, path}, commit: {sha}}
                else 409 or 422 (branch moved by a concurrent commit)
                    GH-->>GC: 409 Conflict
                    GC->>GC: wait 1s plus jitter
                    GC->>GH: PUT same path and body (single retry)
                    alt retry succeeds
                        GH-->>GC: 201 {content: {sha}}
                    else retry fails
                        GH-->>GC: 409 again
                        GC-->>V: 502 IMAGE_STORAGE_FAILED
                    end
                else 401, 403 rate limit, 404, 5xx or 10s timeout
                    GH--xGC: failure
                    GC-->>V: 502 IMAGE_STORAGE_FAILED (DB untouched)
                end
                GC-->>Svc: StoredImage(path, sha, rawUrl)
                rect rgb(235, 245, 255)
                    Note over Svc,PDB: transaction
                    Svc->>PDB: SELECT id FROM products WHERE id = ? FOR UPDATE
                    Svc->>PDB: SELECT COUNT(*), MAX(display_order) FROM product_images WHERE product_id = ?
                    alt lost a race and now 8 images
                        Svc->>PDB: ROLLBACK
                        Svc->>GC: delete(path, sha) best effort
                        GC->>GH: DELETE contents/path {sha}
                        Svc-->>V: 409 IMAGE_LIMIT_REACHED
                    else ok
                        Svc->>PDB: INSERT product_images (is_primary = count is 0, display_order = max + 1)
                        PDB-->>Svc: COMMIT
                        Svc-->>Ctrl: ProductImageResponse
                        Ctrl-->>V: 201 Created + Location raw URL
                    end
                end
            end
        end
    end
```

**Notes**
- **Order of operations:** cheap checks (ownership, count) → read and validate bytes → GitHub → DB. GitHub is called only for requests that would otherwise succeed.
- **No DB transaction is open during the GitHub call** (it can take up to 10 s). The row lock (`FOR UPDATE` on the product) is taken only around the short insert, which serializes concurrent uploads to the same product so the 8-image limit and the "first image is primary" rule hold under races.
- **Retry policy:** only `409`/`422` (commit races on the branch) are retried, once, with a 1 s backoff. A timed-out `PUT` is **not** retried because GitHub may already have committed it. That would leave an orphan file at worst, never a duplicate row.
- **Compensation:** if the DB step fails after a successful `PUT`, a best-effort `DELETE` removes the file. If that also fails → `ERROR` log with the path (future orphan sweeper, README §8).
- **Memory:** at most 2 MB raw + ~2.7 MB base64 per request. The `DataBuffer` is released right after copying. Base64 of 2 MB takes about a millisecond, so it is fine on the event loop.
- **Secrets:** the `Authorization` header is never logged. On error, `detail` says "Image storage failed" and never includes GitHub's response body.

## 5. Delete a product image

```mermaid
sequenceDiagram
    autonumber
    actor V as Vendor
    participant PS as product-service
    participant PDB as product_db
    participant GH as GitHub API

    V->>PS: DELETE /api/products/{productId}/images/{imageId}
    PS->>PS: requireApprovedVendor
    PS->>PDB: product WHERE id = ? AND vendor_id = ?
    alt product not owned
        PS-->>V: 404 PRODUCT_NOT_FOUND
    else owned
        PS->>PDB: image WHERE id = ? AND product_id = ?
        alt image not on this product
            PS-->>V: 404 IMAGE_NOT_FOUND
        else found (github_path, github_sha, is_primary)
            PS->>GH: DELETE /repos/owner/repo/contents/github_path {message, sha, branch}
            alt 200 OK
                GH-->>PS: {content: null, commit}
            else 404 Not Found
                GH-->>PS: 404
                PS->>PS: treat as already deleted
            else 409 or 422
                GH-->>PS: conflict
                PS->>GH: retry once after 1s
            else other error or timeout
                GH--xPS: failure
                PS-->>V: 502 IMAGE_STORAGE_FAILED (row kept)
            end
            rect rgb(235, 245, 255)
                Note over PS,PDB: transaction
                PS->>PDB: DELETE FROM product_images WHERE id = ?
                opt deleted image was primary
                    PS->>PDB: SELECT next image ORDER BY display_order LIMIT 1
                    PS->>PDB: UPDATE product_images SET is_primary = 1 WHERE id = next
                end
            end
            PS-->>V: 204 No Content
        end
    end
```

**Notes**
- GitHub `DELETE` **requires the blob `sha`**, which is why `github_sha` is stored at upload time.
- GitHub first, DB second: if GitHub fails, nothing changes and the image stays consistent. If the DB fails after GitHub succeeded, the retry hits GitHub `404` (treated as gone) and then deletes the row. The flow heals itself.
- Promoting the next primary happens in the same transaction as the delete, so readers never see a product with images but no primary.
- Deleting removes the file from the branch only. It stays in git history (public repo, see the limitations table in 03-api-endpoints.md #9).

## 6. Category management: create and delete

```mermaid
sequenceDiagram
    autonumber
    actor A as Catalog manager
    participant GW as api-gateway
    participant PS as product-service
    participant PDB as product_db

    A->>GW: POST /api/categories {name "Smart Speakers", parentId Electronics}
    GW->>GW: gateway rule categories-manage (no categories:manage → 403 FORBIDDEN, request never reaches PS)
    GW->>PS: forward (X-User-Id, X-User-Roles, X-User-Permissions)
    PS->>PS: CategoryManagementController: validate, slug = smart-speakers
    PS->>PDB: EXISTS categories WHERE slug = ?
    alt slug taken
        PS-->>A: 409 CATEGORY_ALREADY_EXISTS
    else free
        PS->>PDB: SELECT parent
        alt parent unknown
            PS-->>A: 404 CATEGORY_NOT_FOUND
        else parent is itself a child
            PS-->>A: 400 CATEGORY_DEPTH_EXCEEDED
        else parent already holds products
            PS-->>A: 409 CATEGORY_NOT_EMPTY
        else ok
            PS->>PDB: INSERT categories
            alt unique key race on slug
                PDB-->>PS: DuplicateKeyException
                PS-->>A: 409 CATEGORY_ALREADY_EXISTS
            else inserted
                PS-->>A: 201 CategoryResponse + Location
            end
        end
    end

    A->>GW: DELETE /api/categories/{Audio}
    GW->>GW: gateway rule categories-manage
    GW->>PS: forward
    PS->>PDB: SELECT category
    alt unknown
        PS-->>A: 404 CATEGORY_NOT_FOUND
    else exists
        par
            PS->>PDB: EXISTS categories WHERE parent_id = ?
        and
            PS->>PDB: EXISTS products WHERE category_id = ? (any status)
        end
        alt has children or products
            PS-->>A: 409 CATEGORY_NOT_EMPTY
        else empty
            PS->>PDB: DELETE FROM categories WHERE id = ?
            PS-->>A: 204 No Content
        end
    end
```

**Notes**
- "Catalog manager" here is any caller holding `categories:manage`: system `ADMIN` or a custom role that was granted it ([07-roles-and-permissions.md](../01-cross-cutting/07-roles-and-permissions.md)). The check is gateway rule `categories-manage` for `POST`, `PUT` and `DELETE`; product-service itself has no permission check on these endpoints.
- Depth is checked in code (parent must be top-level), and **leaf-only products** are protected by refusing a child under a parent that holds products.
- `ON DELETE RESTRICT` FKs (`fk_categories_parent`, `fk_products_category`) back up the emptiness check if a product is inserted between the check and the delete. The FK violation is mapped to `409 CATEGORY_NOT_EMPTY`.
- Categories are not soft-deleted: deactivate with `PUT … active:false` to hide one that still has products.

## 7. Internal batch called by cart / order

```mermaid
sequenceDiagram
    autonumber
    participant CS as cart-service or order-service
    participant PS as InternalProductController
    participant Svc as InternalProductService
    participant PDB as product_db

    CS->>PS: POST http://localhost:8083/internal/products/batch {productIds x3} + X-Correlation-Id (X-User-Id if serving a gateway user)
    Note over PS: no token check, reachable only on 127.0.0.1 / the private network
    PS->>PS: @Valid 1 to 100 UUIDs
    PS->>Svc: findSnapshots(request)
    Svc->>PDB: SELECT * FROM products WHERE id IN (...) (no status filter)
    Svc->>PDB: SELECT * FROM product_images WHERE product_id IN (...) AND is_primary = 1
    Svc->>Svc: purchasable = status ACTIVE and vendorActive, omit unknown ids
    Svc-->>PS: Flux of ProductSnapshotResponse
    PS-->>CS: 200 [snapshot, snapshot] (unknown id omitted)
    Note over CS: cart shows "no longer available" when purchasable is false or id missing
    Note over CS: order-service rejects checkout with 409 PRODUCT_NOT_PURCHASABLE
```

**Notes**
- Two indexed queries (`PRIMARY` and `idx_product_images_product`) regardless of the batch size (≤ 100).
- Read-only and safe to retry: callers use 2 s timeout, 2 retries, circuit breaker `product` ([03-inter-service-communication.md §2](../01-cross-cutting/03-inter-service-communication.md#2-webclient-setup-clientinternalwebclientfactory-in-each-service)).
- Inactive and hidden products **are** returned (with `purchasable: false`) so callers can explain why a line cannot be bought. Only unknown ids are omitted.
- product-service makes no downstream calls here, so there is no risk of a call cycle.

## 8. Vendor suspension changes visibility

```mermaid
sequenceDiagram
    autonumber
    actor A as Admin
    participant VS as vendor-service
    participant PS as product-service
    participant PDB as product_db
    actor C as Customer
    participant CS as cart-service

    A->>VS: POST /api/vendors/{vendorId}/suspend
    VS->>VS: status SUSPENDED
    VS->>PS: PATCH /internal/products/by-vendor/{vendorId}/visibility {vendorActive false}
    PS->>PDB: UPDATE products SET vendor_active = 0, version = version + 1 WHERE vendor_id = ? AND vendor_active = 1
    PDB-->>PS: 12 rows
    PS-->>VS: 200 {updatedCount 12}
    VS-->>A: 200 vendor SUSPENDED

    C->>PS: GET /api/products?vendorId={vendorId}
    PS-->>C: 200 empty page (vendor_active filter)
    C->>PS: GET /api/products/{oneOfThem}
    PS-->>C: 404 PRODUCT_NOT_FOUND
    CS->>PS: POST /internal/products/batch
    PS-->>CS: snapshots with purchasable false

    Note over A,PS: Later, the admin reactivates the vendor
    A->>VS: POST /api/vendors/{vendorId}/reactivate
    VS->>PS: PATCH .../visibility {vendorActive true}
    PS->>PDB: UPDATE products SET vendor_active = 1 ... WHERE vendor_id = ? AND vendor_active = 0
    PS-->>VS: 200 {updatedCount 12}
    Note over PS: each product returns to the visibility its own status gives it
```

**Notes**
- One `UPDATE` statement, idempotent (the `vendor_active <> :value` predicate makes a repeat call return `updatedCount: 0`). vendor-service may safely retry it.
- `status` is untouched: a product the vendor had set `INACTIVE` stays hidden after reactivation.
- `version` is bumped so a concurrent vendor `PUT` (which writes all columns) fails its optimistic check, re-reads the row, and cannot overwrite `vendor_active`.
- Vendor **write** endpoints are blocked by `VENDOR_NOT_ACTIVE` once the 60 s vendor cache entry expires. Public visibility changes immediately.
- If product-service is down when vendor-service suspends, vendor-service owns the retry or failure policy (see the vendor-service docs). product-service just needs to be idempotent.

## 9. Vendor context resolution (cache)

```mermaid
sequenceDiagram
    autonumber
    participant Svc as ProductManagementService, ProductImageService or CatalogViewerResolver
    participant VCS as VendorContextService
    participant Cache as Caffeine AsyncCache (60s TTL)
    participant VC as VendorClient
    participant VS as vendor-service

    Svc->>VCS: requireApprovedVendor(currentUser)
    VCS->>Cache: get(userId)
    alt hit
        Cache-->>VCS: VendorSummaryDto
    else miss (single in-flight load per userId)
        VCS->>VC: findByUserId(userId)
        VC->>VS: GET /internal/vendors/by-user/{userId} (2s, 2 retries, circuit vendor)
        alt 200
            VS-->>VC: {id, userId, storeName, status}
            VC-->>VCS: dto, cached for 60s
        else 404 VENDOR_NOT_FOUND
            VS-->>VC: 404
            VC-->>VCS: empty, not cached
        else down or timeout
            VS--xVC: error
            VC-->>Svc: 503 DOWNSTREAM_UNAVAILABLE or 504 DOWNSTREAM_TIMEOUT
        end
    end
    alt status APPROVED
        VCS-->>Svc: vendor (vendorId used in every query)
    else PENDING, REJECTED, SUSPENDED or no profile
        VCS-->>Svc: 403 VENDOR_NOT_ACTIVE
    end
```

**Notes**
- The cache stores the whole `VendorSummaryDto` (including non-approved statuses), so a pending vendor hammering the API doesn't hit vendor-service on every call. Errors and 404s are **not** cached.
- `AsyncCache.get(key, loader)` returns a shared `CompletableFuture`, bridged with `Mono.fromFuture`. Concurrent requests for the same user trigger one remote call.
- `CatalogViewerResolver` (owner view on `GET /api/products` with `vendorId`, and on `GET /api/products/{productId}`) uses the same lookup, but turns `403 VENDOR_NOT_ACTIVE` into the public view instead of failing the read.
- The ID token, and so the gateway's `X-User-*` headers, carry no `vendorId` by design ([02-authentication-authorization.md §2](../01-cross-cutting/02-authentication-authorization.md#2-jwt-design)), so this lookup (keyed by `X-User-Id`) is the only source of the vendor's id. `VendorClient` forwards that `X-User-Id` and `X-Correlation-Id`, no token.

## 10. State diagrams

### 10.1 Product visibility

`status` (vendor or moderator controlled) and `vendor_active` (vendor-service controlled) are independent. A product is publicly visible and purchasable only in `ACTIVE + vendor active`.

```mermaid
stateDiagram-v2
    [*] --> Visible : owner creates (ACTIVE, vendor_active true)
    state "ACTIVE + vendor active (visible, purchasable)" as Visible
    state "INACTIVE + vendor active (hidden)" as Inactive
    state "ACTIVE + vendor suspended (hidden)" as SuspendedActive
    state "INACTIVE + vendor suspended (hidden)" as SuspendedInactive

    Visible --> Inactive : PATCH status INACTIVE (owner or moderator)
    Inactive --> Visible : PATCH status ACTIVE
    Visible --> SuspendedActive : visibility vendorActive false
    SuspendedActive --> Visible : visibility vendorActive true
    Inactive --> SuspendedInactive : visibility vendorActive false
    SuspendedInactive --> Inactive : visibility vendorActive true
    SuspendedActive --> SuspendedInactive : moderator PATCH status INACTIVE
    SuspendedInactive --> SuspendedActive : moderator PATCH status ACTIVE
```

> Owner status changes are blocked while the vendor is suspended (`VENDOR_NOT_ACTIVE`), so only a moderator (`PATCH /api/products/{productId}/status` with `products:moderate`, gateway rule `product-status`) can move between the two "suspended" states. There is no terminal state: products are never hard-deleted through the API.

### 10.2 Product image lifecycle

```mermaid
stateDiagram-v2
    [*] --> Validating : multipart received
    Validating --> Rejected : over 2 MB, bad magic bytes or 8 images
    Validating --> Uploading : valid
    Uploading --> Rejected : GitHub error after one conflict retry (502)
    Uploading --> Stored : GitHub 201, row inserted
    Uploading --> OrphanFile : GitHub 201 but DB insert and cleanup both fail
    Stored --> Primary : first image, or PATCH primary
    Primary --> Stored : another image made primary
    Stored --> Deleted : DELETE (GitHub then DB)
    Primary --> Deleted : DELETE, next image by display_order promoted
    Rejected --> [*]
    Deleted --> [*]
    OrphanFile --> [*] : future sweeper
```

## 11. One status endpoint: moderation or owner rules

```mermaid
sequenceDiagram
    autonumber
    actor U as Moderator or shop owner
    participant GW as api-gateway
    participant Ctrl as ProductManagementController
    participant Svc as ProductManagementService
    participant Mod as ProductModerationService
    participant VCS as VendorContextService
    participant PDB as product_db

    U->>GW: PATCH /api/products/{productId}/status {status, reason}
    GW->>GW: rule product-status: products:moderate or store:manage, else 403
    GW->>Ctrl: forward with X-User-Id + X-User-Permissions
    Ctrl->>Ctrl: currentUser from GatewayUserFilter (no X-User-Id → 401 UNAUTHORIZED)
    Ctrl->>Svc: changeStatus(currentUser, productId, request)
    alt permissions contain products:moderate
        Svc->>Mod: changeStatus(moderator, productId, request)
        Mod->>PDB: findById (any store)
        Mod-->>U: 200 ManagedProductResponse, or 404 if unknown
    else permissions contain store:manage
        Svc->>VCS: requireApprovedVendor (flow 9)
        Svc->>PDB: findByIdAndVendorId(productId, ownVendorId)
        alt own product
            Svc->>PDB: update status (ownership re-checked)
            Svc-->>U: 200 ManagedProductResponse
        else another store or unknown
            Svc-->>U: 404 PRODUCT_NOT_FOUND
        end
    else neither
        Svc-->>U: 403 FORBIDDEN
    end
```

**Notes**
- Both branches share `UpdateProductStatusRequest` (`status` required, `reason` ≤ 500 and logged only) and return `ManagedProductResponse`.
- A caller holding both permissions gets the moderation rules.

## 12. Review a product

```mermaid
sequenceDiagram
    participant C as Customer (via gateway)
    participant P as product-service
    participant O as order-service
    participant F as Firestore
    participant V as vendor-service
    participant N as notification-service
    C->>P: POST /api/products/{id}/reviews
    P->>O: GET /internal/orders/deliveries
    alt not delivered
        P-->>C: 403 REVIEW_NOT_ALLOWED
    else delivered
        P->>F: transaction: create review, add rating to product
        P-->>C: 201
        P-)F: sum and count of the store's visible reviews
        P-)V: PUT /internal/vendors/{id}/rating
        P-)N: REVIEW_RECEIVED to the vendor
    end
```

## 13. Back in stock

```mermaid
sequenceDiagram
    participant I as inventory-service
    participant P as product-service
    participant F as Firestore
    participant N as notification-service
    I-)P: POST /internal/products/{id}/back-in-stock
    P-->>I: 202
    loop pages of 100 wishlist items, 4 at a time
        P->>F: transaction: claim lastNotifiedAt (skip if within 24 h)
        P->>N: BACK_IN_STOCK to the customer
        opt sending failed
            P->>F: release the claim
        end
    end
```
