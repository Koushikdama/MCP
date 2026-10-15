# 04 — product-service Prompt

```text
Build product-service (phase P3). Add it to the root pom.

Read fully: docs/06-product-service/* and product rows of docs/01-cross-cutting/03-inter-service-communication.md.

Implement exactly:
- Flyway from the ER doc (categories, products, product_images, product_attributes).
- Public search + detail (only ACTIVE and vendor_active), enriched with inventory availability (one batch call per page,
  degrade to inStock=null on failure) and vendor store names (vendor batch).
- Vendor endpoints: resolve vendor via vendor-service by-user (60 s cache), require APPROVED (403 VENDOR_NOT_ACTIVE),
  every query filtered by vendor_id (404 PRODUCT_NOT_FOUND when not owned).
- Create product: transaction insert, then inventory-service internal create. On failure compensate by deleting the
  product and return 503 DOWNSTREAM_UNAVAILABLE.
- Images: multipart FilePart → join with a 2 MB guard → magic-byte validation (JPEG/PNG/WEBP) → GitHub Contents API PUT
  through the ImageStorageClient interface + GithubImageStorageClient (headers, base64, path pattern, store sha + raw URL,
  retry once on 409/422, 10 s timeout, 502 IMAGE_STORAGE_FAILED). Delete with sha. Max 8 images, primary-image rules.
  GITHUB_TOKEN must never be logged.
- Admin categories (2 levels, CATEGORY_NOT_EMPTY, CATEGORY_DEPTH_EXCEEDED) and admin product status.
- Internal batch (purchasable flag) and visibility-by-vendor endpoints.

Tests: vendor B cannot update vendor A's product (404); WireMock GitHub success / 409-retry / 500 → 502; invalid image
bytes → 400 INVALID_IMAGE; inventory failure triggers compensation; inactive product hidden from public search.
```
