# 06 — cart-service Prompt

```text
Build cart-service (phase P5). Add it to the root pom.

Read fully: docs/08-cart-service/* and cart rows of docs/01-cross-cutting/03-inter-service-communication.md.

Implement exactly:
- Flyway from the ER doc (carts, cart_items with unique(cart_id, product_id)).
- Cart stores only productId + quantity; created lazily on first add.
- GET /api/v1/cart enriches live: product batch (prices, names, images, purchasable) + inventory availability,
  computes line totals, subtotal over valid lines, per-line issues, hasIssues. Product-service down → 503;
  inventory down → availability null (degraded).
- Add / update / remove / clear with all documented limits and errors (MAX_QUANTITY_EXCEEDED, CART_LIMIT_REACHED,
  PRODUCT_NOT_PURCHASABLE, INSUFFICIENT_STOCK) and the documented response style.
- Internal GET raw cart and DELETE cart.

Tests: adding the same product twice increments quantity; quantity 11 → 400; inventory down still returns the cart;
user A never sees user B's cart; WireMock for product and inventory clients.
```
