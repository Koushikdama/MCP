# 04 — Database Strategy

## 1. Database per service (on one MySQL server for now)

| Service | Database | DB user (only granted on its own DB) |
|---|---|---|
| user-service | `user_db` | `user_svc` |
| vendor-service | `vendor_db` | `vendor_svc` |
| product-service | `product_db` | `product_svc` |
| inventory-service | `inventory_db` | `inventory_svc` |
| cart-service | `cart_db` | `cart_svc` |
| order-service | `order_db` | `order_svc` |
| payment-service | `payment_db` | `payment_svc` |
| notification-service | `notification_db` | `notification_svc` |
| mcp-chat-client | `chat_db` | `chat_svc` |

Separate DB users make "never read another service's tables" a **permission** instead of a convention. Script: `docker/mysql/init/01-create-databases.sql` (see [local setup](../14-deployment/01-local-setup.md)).

## 2. Reactive access: R2DBC

```yaml
spring:
  r2dbc:
    url: r2dbc:mysql://${DB_HOST:localhost}:3306/order_db?serverZoneId=UTC
    username: ${DB_USER:order_svc}
    password: ${DB_PASSWORD:order_pwd}
    pool:
      initial-size: 5
      max-size: 20
      max-idle-time: 30m
      validation-query: SELECT 1
  flyway:                         # Flyway is JDBC-only → separate JDBC URL, used once at startup
    url: jdbc:mysql://${DB_HOST:localhost}:3306/order_db
    user: ${DB_USER:order_svc}
    password: ${DB_PASSWORD:order_pwd}
    locations: classpath:db/migration
```

### 2.1 R2DBC is not JPA

| JPA habit | R2DBC reality | What we do |
|---|---|---|
| `@OneToMany` / `@ManyToOne` | **No relationships** | Store foreign key IDs (`orderId`). Load children with a second query and assemble in the service: `Mono.zip(orderRepo.findById(id), itemRepo.findByOrderId(id).collectList())` |
| Lazy loading | None | Explicit queries only |
| `Page<T>` from repository | Not supported | `Flux<T> findAllBy…(Pageable)` + `Mono<Long> countBy…()` |
| Auto‑generated UUID IDs | Not built in | App generates UUIDs; entity implements `Persistable<String>` |
| `@Transactional` | Works with `R2dbcTransactionManager` | Annotate service methods that write several rows |
| `@Version` | Works (optimistic locking) | Use on rows that are updated concurrently (inventory, orders) |
| Auditing | `@CreatedDate`, `@LastModifiedDate` | `@EnableR2dbcAuditing` |
| Complex SQL | `@Query` or `DatabaseClient` | Conditional updates (stock) use `DatabaseClient` and check the affected row count |

### 2.2 Base entity pattern

```java
public abstract class BaseEntity implements Persistable<String> {
    @Id private String id;
    @CreatedDate private Instant createdAt;
    @LastModifiedDate private Instant updatedAt;
    @Transient private boolean isNew;

    protected void markNew() { this.id = UUID.randomUUID().toString(); this.isNew = true; }
    @Override public String getId() { return id; }
    @Override public boolean isNew() { return isNew; }
    // getters/setters
}
```

## 3. Schema conventions

- Table names snake_case plural. PK `id CHAR(36)`.
- Every table has `created_at DATETIME(6) NOT NULL` and `updated_at DATETIME(6) NOT NULL`. Concurrently updated tables add `version BIGINT NOT NULL DEFAULT 0`.
- Foreign keys **only within the same database**. References to other services (`user_id`, `product_id`, `vendor_id`) are plain indexed `CHAR(36)` columns with no FK constraint.
- Enums are `VARCHAR(30)`, validated in Java (no MySQL `ENUM`, which needs an `ALTER TABLE` to add a value).
- Money `DECIMAL(12,2)`. Never `FLOAT`/`DOUBLE`.
- Engine InnoDB, charset `utf8mb4`, collation `utf8mb4_0900_ai_ci`.
- Soft delete with a `status` column where history matters (products, users). Hard delete for cart lines, addresses and notifications.
- Snapshot data that must not change later: order items copy `product_name`, `unit_price` and `vendor_id`; orders copy the shipping address.

## 4. Flyway

- `src/main/resources/db/migration/V1__create_tables.sql`, `V2__add_indexes.sql`, …
- Never edit an applied migration. Add a new one.
- Seed data for local only: `src/main/resources/db/local/R__seed.sql`, enabled with `spring.flyway.locations=classpath:db/migration,classpath:db/local` in `application-local.yml`.

## 5. Concurrency patterns used

| Problem | Pattern | Where |
|---|---|---|
| Overselling stock | Conditional atomic update: `UPDATE inventory_items SET available_quantity = available_quantity - :q, reserved_quantity = reserved_quantity + :q WHERE product_id = :p AND available_quantity >= :q` → 0 rows = insufficient | inventory |
| Lost update on order status | `@Version` optimistic lock + state‑machine check | order |
| Duplicate checkout | Unique `(user_id, idempotency_key)` | order |
| Duplicate payment | Unique `idempotency_key` | payment |
| Duplicate cart line | Unique `(cart_id, product_id)`. Adding again increments quantity | cart |
| One application per user | Unique `vendors.user_id` | vendor |

## 6. Migrating away from MySQL later

Because all DB access lives in `repository/` + `entity/`:

| Target | What changes |
|---|---|
| PostgreSQL | Driver `org.postgresql:r2dbc-postgresql`, URLs, a few SQL dialect differences in `@Query`/migrations (`UUID` type, `TIMESTAMPTZ`). Controllers and services unchanged |
| MongoDB (e.g. product catalog) | `spring-boot-starter-data-mongodb-reactive`, entities become `@Document`, repositories extend `ReactiveMongoRepository`; Flyway is replaced (Mongock). Services change only where they used SQL‑specific behaviour |

Data move: dual‑write or export/import per service. Each service migrates independently.
