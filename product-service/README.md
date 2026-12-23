# product-service

product-service keeps the product catalog of ShopMCP: categories, products, product attributes and product images. Shoppers use it to browse and search products. Vendors use it to add and edit products in their own store. It runs on port **8083**.

## What it does

- **Category tree.** Keeps categories in two levels: top-level categories and their child categories. Only active categories are shown to the public.
- **Product search.** Lets anyone search products by keyword, category, store and price range, with paging and sorting.
- **Product detail.** Shows one product with its images, attributes, category breadcrumb (the path, for example "Electronics > Phones"), store name and current stock.
- **Product management for vendors.** An approved vendor can create and update products in their own store. A new product also gets a stock record in inventory-service.
- **Activate and deactivate products.** A vendor can switch their own product between `ACTIVE` and `INACTIVE`. An admin with `products:moderate` can do this for any product.
- **Product images.** A vendor can upload up to 8 images per product (JPEG, PNG or WEBP, at most 2 MB each), delete them, and choose the primary image (the main picture shown in lists).
- **Image storage on GitHub.** Image files are saved in a public GitHub repository through the GitHub Contents API. The product keeps the public download URL of each file.
- **Hide a suspended store.** When an admin suspends a vendor, vendor-service tells product-service to hide all products of that store. When the vendor is reactivated, the products are shown again.
- **Product data for other services.** cart-service and order-service ask product-service for the current name, price and status of products.

A product is **visible to the public** only when its status is `ACTIVE` and its store is not suspended.

## Who can call it

- All requests come through the api-gateway at `http://localhost:8080`. Do not call port 8083 from a client.
- The gateway checks the Firebase ID token (the login token from Firebase Authentication), checks the session, and applies the access rules. Then it tells product-service who the caller is with `X-User-*` headers (user id, email, name, roles and permissions). product-service trusts these headers and does not check the token again.
- Permissions that matter here:
  - No login: can read categories and visible products.
  - `store:manage` (an approved vendor): can create, update, activate and deactivate products of **their own store**, and manage its images. With this permission the vendor also sees all of their own products in search and detail, including inactive ones.
  - `categories:manage` (admin by default): can create, update and delete categories.
  - `products:read` (admin by default): sees every product in any status, including hidden ones, plus extra fields such as SKU and status.
  - `products:moderate` (admin by default): can activate or deactivate any product.
- Vendor actions also need the vendor account to be `APPROVED` in vendor-service. If not, the answer is `403 VENDOR_NOT_ACTIVE`.
- A vendor who touches a product of another store gets `404`, not `403`. This way nobody learns which product ids exist in other stores.

## Endpoints

All paths below are called through the gateway, for example `http://localhost:8080/api/products`.

### Categories

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| GET | `/api/categories` | Anyone | Returns the active category tree: top-level categories with their active children. |
| GET | `/api/categories/{categoryId}` | Anyone | Returns one active category with its active children and its breadcrumb. |
| POST | `/api/categories` | `categories:manage` | Creates a top-level category, or a child category when `parentId` is set. Returns `201`. |
| PUT | `/api/categories/{categoryId}` | `categories:manage` | Replaces all fields of a category (name, slug, description, parent, display order, active). |
| DELETE | `/api/categories/{categoryId}` | `categories:manage` | Deletes a category. Returns `204`. |

Things to know:

- Only two levels are allowed. A parent must be a top-level category. Breaking this rule gives `400 CATEGORY_DEPTH_EXCEEDED`.
- A category that already holds products cannot get child categories (`409 CATEGORY_NOT_EMPTY`).
- The slug (the short name used in URLs, like `mobile-phones`) must be unique. On create it is made from the name if you leave it out. A taken slug gives `409 CATEGORY_ALREADY_EXISTS`.
- You can delete a category only when it has no child categories and no products. Otherwise you get `409 CATEGORY_NOT_EMPTY`.
- An unknown or inactive category gives `404 CATEGORY_NOT_FOUND` on the public reads.

### Products (browse and search)

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| GET | `/api/products` | Anyone (more results with `products:read`, or with `store:manage` for the own store) | Searches products. Each result has price, primary image, category, store name and an in-stock flag. |
| GET | `/api/products/{productId}` | Anyone (more with `products:read`, or with `store:manage` for an own product) | Returns one product with images, attributes, breadcrumb, store and stock. |

Things to know:

- Query parameters for search:
  - `q`: keyword, 2 to 100 characters. The search uses the longest word you type and matches the start of words. The public search looks in name, brand and description. With `products:read` or in the owner view, it looks in name, brand and SKU.
  - `categoryId`: a top-level category also finds products in all its child categories.
  - `vendorId`: products of one store. With `store:manage` and your own store id, you see all your products in any status (the owner view).
  - `status`: `ACTIVE` or `INACTIVE`. Used only with `products:read` or in the owner view.
  - `minPrice`, `maxPrice`: price range. When you use a price range, the results must be sorted by price. The default is then `price,asc`; any other sort field gives `400`.
  - `page` (default `0`), `size` (default `20`, max `100`).
  - `sort`: `createdAt`, `name` or `price`, with optional `,asc` or `,desc`. `updatedAt` is also allowed with `products:read` or in the owner view. Default is `createdAt,desc` (newest first).
- The public sees only visible products. A product that is inactive or whose store is suspended gives `404 PRODUCT_NOT_FOUND` on the detail page.
- If inventory-service is down, the product is still shown, but stock is unknown (`inStock` and `availableQuantity` are `null`). If vendor-service is down, the store name is missing.

### Products (vendor management)

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| POST | `/api/products` | `store:manage` (own store) | Creates a product in the caller's store and creates its stock record in inventory-service. Returns `201`. |
| PUT | `/api/products/{productId}` | `store:manage` (own store) | Replaces the editable fields: name, description, brand, price, MRP, category and the full list of attributes. |
| PATCH | `/api/products/{productId}/status` | `products:moderate` (any product) or `store:manage` (own store) | Sets the status to `ACTIVE` or `INACTIVE`, with an optional reason. |

Things to know:

- The store comes from the logged-in vendor. You never send a `vendorId` in the body.
- `sku` (the stock keeping unit, your own product code) is trimmed and changed to upper case. It must be unique inside your store (`409 SKU_ALREADY_EXISTS`). The SKU cannot be changed later.
- Prices are in INR. `price` is 1.00 to 9,999,999.99. `mrp` (the maximum retail price, the "was" price) is optional, must not be lower than `price`, and defaults to `price`.
- The category must be active and must be a leaf (a category with no children). Otherwise you get `400` or `404 CATEGORY_NOT_FOUND`.
- `initialStock` (0 to 100,000) and `lowStockThreshold` (0 to 10,000, default 5) are sent to inventory-service. To change stock later, use the inventory endpoints, not `PUT`.
- Up to 20 attributes (name and value pairs, like "Colour: Red"). Attribute names must be unique.
- If inventory-service fails while creating the stock record, the new product is deleted again and you get `503` or `504`. Try again later.
- A new product starts as `ACTIVE`.

### Product images

| Method | Path | Who can use it | What it does |
|---|---|---|---|
| POST | `/api/products/{productId}/images` | `store:manage` (own store) | Uploads one image as `multipart/form-data`. Part `file` is required; part `altText` (a short description of the picture, max 255 characters) is optional. Returns `201`. |
| DELETE | `/api/products/{productId}/images/{imageId}` | `store:manage` (own store) | Deletes the file from GitHub, then removes the image from the product. Returns `204`. |
| PATCH | `/api/products/{productId}/images/{imageId}/primary` | `store:manage` (own store) | Makes this image the primary image of the product. |

Things to know:

- Only JPEG, PNG and WEBP are accepted. The type is checked from the file content, not from the file name. A wrong or empty file gives `400 INVALID_IMAGE`.
- A file larger than 2 MB gives `413 IMAGE_TOO_LARGE`.
- A product can have at most 8 images. One more gives `409 IMAGE_LIMIT_REACHED`.
- The first image of a product becomes the primary image. If you delete the primary image, the next image becomes primary.
- Files are stored in the GitHub repository under `<path-prefix>/<vendorId>/<productId>/<imageId>.<ext>`. The image `url` is the public raw GitHub URL of that file.
- If GitHub cannot store or delete the file (for example, the token is missing or wrong, or a rate limit is hit), you get `502 IMAGE_STORAGE_FAILED`.

## Internal endpoints

These endpoints are for other services only. They are not reachable through the gateway (the gateway answers `404` for every `/internal/**` path) and they are not in Swagger.

| Method | Path | Called by | What it does |
|---|---|---|---|
| POST | `/internal/products/batch` | cart-service, order-service | Takes up to 100 product ids and returns a short snapshot of each: id, store, SKU, name, price, currency, status, `purchasable` and primary image URL. Unknown ids are left out. `purchasable` is true only for visible products. |
| PATCH | `/internal/products/by-vendor/{vendorId}/visibility` | vendor-service | Body `{"vendorActive": false}` hides all products of a store (vendor suspended); `true` shows them again (vendor reactivated). Returns how many products changed. |

## Scheduled jobs

None.

## Data it stores

Firestore, in product-service's own Firebase project.

| Collection | What it holds |
|---|---|
| `products` | One document per product: store, category, SKU, name, prices, status, the `vendorActive` flag, attributes, images (GitHub path, file SHA, URL, primary flag) and search words. |
| `categories` | One document per category: name, slug, parent, display order, active flag. |
| `uniq_product_skus` | One small document per "store + SKU" pair, so the same SKU cannot be used twice in one store. |
| `uniq_product_slugs` | Keeps product slugs unique. |
| `uniq_category_slugs` | Keeps category slugs unique. |

Firestore indexes for the search queries are in `src/main/resources/firestore.indexes.json`.

## Other services it talks to

- **vendor-service** (`/internal/vendors/by-user/{userId}` and `/internal/vendors/batch`): finds the caller's store and checks that it is `APPROVED`, and gets store names for search results. The store lookup is cached for 60 seconds. If vendor-service is down, vendor actions fail with `503`/`504`, but browsing still works without store names.
- **inventory-service** (`/internal/inventory` and `/internal/inventory/availability`): creates the stock record of a new product and reads stock for search and detail. If it is down, browsing still works with unknown stock, but creating a product fails (and the product is removed again).
- **GitHub Contents API**: stores and deletes image files. If GitHub is not reachable, image upload and delete fail with `502`; everything else keeps working.

## Configuration

- The config file is `src/main/resources/application.yml`. It holds literal values (no `${...}` placeholders).
- You can override any property with an environment variable, using Spring relaxed binding: upper case, dots become `_`, dashes are removed. Example: `shopmcp.firebase.emulator-host` becomes `SHOPMCP_FIREBASE_EMULATORHOST`.
- The service binds to `127.0.0.1`, so only the gateway and other services on the same machine can reach it. When you deploy in containers, set `SERVER_ADDRESS=0.0.0.0` inside a private network, and never expose port 8083 to the outside. Only the gateway port (8080) should be public.

| Setting | Env variable | What it is |
|---|---|---|
| `server.port` | `SERVER_PORT` | HTTP port, `8083`. |
| `server.address` | `SERVER_ADDRESS` | Bind address, `127.0.0.1` by default. |
| `shopmcp.firebase.project-id` | `SHOPMCP_FIREBASE_PROJECTID` | The Firebase project of product-service. |
| `shopmcp.firebase.credentials-path` | `SHOPMCP_FIREBASE_CREDENTIALSPATH` | Path to the Firebase service account key file. |
| `shopmcp.firebase.emulator-host` | `SHOPMCP_FIREBASE_EMULATORHOST` | Not set by default. Set it (for example `127.0.0.1:9180`) to use the Firestore emulator instead of real Firestore. |
| `shopmcp.services.vendor-service` | `SHOPMCP_SERVICES_VENDORSERVICE` | Base URL of vendor-service, `http://localhost:8082`. |
| `shopmcp.services.inventory-service` | `SHOPMCP_SERVICES_INVENTORYSERVICE` | Base URL of inventory-service, `http://localhost:8084`. |
| `shopmcp.product.vendor-cache-ttl` | `SHOPMCP_PRODUCT_VENDORCACHETTL` | How long the vendor lookup is cached, `60s`. |
| `shopmcp.product.default-low-stock-threshold` | `SHOPMCP_PRODUCT_DEFAULTLOWSTOCKTHRESHOLD` | Low-stock threshold used when a new product does not send one, `5`. |
| `shopmcp.product.images.max-per-product` | `SHOPMCP_PRODUCT_IMAGES_MAXPERPRODUCT` | Maximum images per product, `8`. |
| `shopmcp.product.images.max-size-bytes` | `SHOPMCP_PRODUCT_IMAGES_MAXSIZEBYTES` | Maximum image size, `2097152` (2 MB). |
| `shopmcp.github.token` | `SHOPMCP_GITHUB_TOKEN` | GitHub access token with write access to the image repository. Without it, image upload and delete fail. |
| `shopmcp.github.owner` | `SHOPMCP_GITHUB_OWNER` | GitHub user or organisation that owns the image repository. |
| `shopmcp.github.repo` | `SHOPMCP_GITHUB_REPO` | Name of the public image repository. |
| `shopmcp.github.branch` | `SHOPMCP_GITHUB_BRANCH` | Branch for image files, `main`. |
| `shopmcp.github.path-prefix` | `SHOPMCP_GITHUB_PATHPREFIX` | Folder for image files in the repository, `products`. |
| `shopmcp.github.timeout` | `SHOPMCP_GITHUB_TIMEOUT` | Timeout for one GitHub call, `10s`. |

Warning: `application.yml` contains real secrets (Firebase settings and the GitHub token). Do not commit it, and do not paste its values into issues or chats.

## Run and test

From the repository root:

```bash
./mvnw -pl product-service -am package
cd product-service && java -jar target/product-service-0.1.0-SNAPSHOT.jar
```

Tests need the Firestore emulator running:

```bash
FIRESTORE_EMULATOR_HOST=127.0.0.1:9180 ./mvnw -pl product-service test
```

The API docs are in Swagger UI at the gateway: `http://localhost:8080/swagger-ui.html` (choose `product-service` in the list).

## More detail

- [Service overview](../docs/06-product-service/README.md)
- [Entities and ER diagram](../docs/06-product-service/01-entities-and-er-diagram.md)
- [Class diagram](../docs/06-product-service/02-class-diagram.md)
- [API endpoints (full reference)](../docs/06-product-service/03-api-endpoints.md)
- [Sequence flows](../docs/06-product-service/04-sequence-flows.md)
- [Roles and permissions](../docs/01-cross-cutting/07-roles-and-permissions.md)
- [Gateway trust model](../docs/01-cross-cutting/02-authentication-authorization.md#54-gateway-trust-model)
