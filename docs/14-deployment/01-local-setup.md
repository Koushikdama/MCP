# 01 — Local Setup

## 1. Prerequisites
| Tool | Version |
|---|---|
| JDK | 21 (Temurin) |
| Maven | wrapper `./mvnw` in each project |
| Docker Desktop | latest (MySQL container) |
| OpenSSL | for JWT keys |
| GitHub account | public repo for images + fine‑grained PAT |
| Anthropic API key | for mcp-chat-client |
| Postman / curl | testing |

## 2. MySQL with Docker Compose

`docker-compose.yml` (repo root):
```yaml
services:
  mysql:
    image: mysql:8.4
    container_name: shopmcp-mysql
    environment:
      MYSQL_ROOT_PASSWORD: root
      TZ: UTC
    ports: [ "3306:3306" ]
    volumes:
      - mysql-data:/var/lib/mysql
      - ./docker/mysql/init:/docker-entrypoint-initdb.d:ro
    command: [ "--default-time-zone=+00:00", "--character-set-server=utf8mb4", "--collation-server=utf8mb4_0900_ai_ci" ]
    healthcheck:
      test: [ "CMD", "mysqladmin", "ping", "-h", "localhost", "-proot" ]
      interval: 5s
      retries: 20

  zipkin:                      # optional: distributed tracing UI at http://localhost:9411
    image: openzipkin/zipkin:latest
    ports: [ "9411:9411" ]

volumes:
  mysql-data:
```

`docker/mysql/init/01-create-databases.sql`:
```sql
-- One database + one least-privilege user per service
CREATE DATABASE IF NOT EXISTS user_db;          CREATE USER IF NOT EXISTS 'user_svc'@'%'         IDENTIFIED BY 'user_pwd';         GRANT ALL ON user_db.*         TO 'user_svc'@'%';
CREATE DATABASE IF NOT EXISTS vendor_db;        CREATE USER IF NOT EXISTS 'vendor_svc'@'%'       IDENTIFIED BY 'vendor_pwd';       GRANT ALL ON vendor_db.*       TO 'vendor_svc'@'%';
CREATE DATABASE IF NOT EXISTS product_db;       CREATE USER IF NOT EXISTS 'product_svc'@'%'      IDENTIFIED BY 'product_pwd';      GRANT ALL ON product_db.*      TO 'product_svc'@'%';
CREATE DATABASE IF NOT EXISTS inventory_db;     CREATE USER IF NOT EXISTS 'inventory_svc'@'%'    IDENTIFIED BY 'inventory_pwd';    GRANT ALL ON inventory_db.*    TO 'inventory_svc'@'%';
CREATE DATABASE IF NOT EXISTS cart_db;          CREATE USER IF NOT EXISTS 'cart_svc'@'%'         IDENTIFIED BY 'cart_pwd';         GRANT ALL ON cart_db.*         TO 'cart_svc'@'%';
CREATE DATABASE IF NOT EXISTS order_db;         CREATE USER IF NOT EXISTS 'order_svc'@'%'        IDENTIFIED BY 'order_pwd';        GRANT ALL ON order_db.*        TO 'order_svc'@'%';
CREATE DATABASE IF NOT EXISTS payment_db;       CREATE USER IF NOT EXISTS 'payment_svc'@'%'      IDENTIFIED BY 'payment_pwd';      GRANT ALL ON payment_db.*      TO 'payment_svc'@'%';
CREATE DATABASE IF NOT EXISTS notification_db;  CREATE USER IF NOT EXISTS 'notification_svc'@'%' IDENTIFIED BY 'notification_pwd'; GRANT ALL ON notification_db.* TO 'notification_svc'@'%';
CREATE DATABASE IF NOT EXISTS chat_db;          CREATE USER IF NOT EXISTS 'chat_svc'@'%'         IDENTIFIED BY 'chat_pwd';         GRANT ALL ON chat_db.*         TO 'chat_svc'@'%';
FLUSH PRIVILEGES;
```
> Init scripts run **only on the first start** of an empty volume. To re‑run: `docker compose down -v`.

```bash
docker compose up -d mysql
docker compose ps        # wait for "healthy"
```

## 3. JWT signing keys (user-service)

```bash
mkdir -p user-service/keys
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out user-service/keys/private.pem
openssl rsa -in user-service/keys/private.pem -pubout -out user-service/keys/public.pem
echo "keys/" >> user-service/.gitignore
```

## 4. GitHub image storage
1. Create a **public** repo, e.g. `shopmcp-images`, with a `main` branch (add a README so the branch exists).
2. GitHub → Settings → Developer settings → **Fine‑grained tokens** → access to **only** that repo → *Repository permissions → Contents: Read and write*.
3. Put the token in `.env` (never commit it).

## 5. Environment variables

Create `.env` at the repo root (git‑ignored) and load it in your IDE run configs (IntelliJ: *EnvFile* plugin):

| Variable | Used by | Example |
|---|---|---|
| `EUREKA_URL` | all | `http://localhost:8761/eureka` |
| `AUTH_JWKS_URI` | all except user-service | `http://localhost:8081/.well-known/jwks.json` |
| `INTERNAL_TOKEN` | all business services | `local-internal-9f2c…` (32+ random chars) |
| `DB_HOST` | services with DB | `localhost` |
| `JWT_PRIVATE_KEY_PATH` / `JWT_PUBLIC_KEY_PATH` | user-service | `keys/private.pem` / `keys/public.pem` |
| `ADMIN_EMAIL` / `ADMIN_PASSWORD` | user-service | `admin@shopmcp.dev` / `Admin@12345` |
| `GITHUB_TOKEN` / `GITHUB_OWNER` / `GITHUB_REPO` / `GITHUB_BRANCH` | product-service | `github_pat_…` / `your-user` / `shopmcp-images` / `main` |
| `ANTHROPIC_API_KEY` | mcp-chat-client | `sk-ant-…` |
| `CHAT_MODEL` | mcp-chat-client | `claude-opus-5-5` |
| `MCP_SERVER_URL` | mcp-chat-client | `http://localhost:8090` |
| `GATEWAY_URL` | mcp-server | `http://localhost:8080` |

Each service defines its own DB credentials in `application-local.yml` (`user_svc` / `user_pwd`, …) matching the init script.

## 6. Startup order

```mermaid
flowchart LR
    A[MySQL] --> B[discovery-server 8761]
    B --> C[user-service 8081]
    C --> D[vendor · product · inventory · cart · payment · notification]
    D --> E[order-service 8086]
    E --> F[api-gateway 8080]
    F --> G[mcp-server 8090]
    G --> H[mcp-chat-client 8091]
```
- `user-service` before the others, because they fetch its JWKS (lazily, but early start avoids first‑request errors).
- Run each with `./mvnw spring-boot:run -Dspring-boot.run.profiles=local` or from the IDE.
- Check http://localhost:8761. All services should be listed as UP.

## 7. Smoke test (end to end)

```bash
GW=http://localhost:8080

# 1. Admin signs in (admin is bootstrapped from ADMIN_EMAIL/ADMIN_PASSWORD)
ADMIN=$(curl -s -X POST $GW/api/v1/auth/signin -H 'Content-Type: application/json' \
  -d '{"email":"admin@shopmcp.dev","password":"Admin@12345"}' | jq -r .accessToken)

# 2. Vendor user signs up, signs in, applies
curl -s -X POST $GW/api/v1/auth/signup -H 'Content-Type: application/json' \
  -d '{"firstName":"Ravi","lastName":"Kumar","email":"ravi@acme.in","password":"Ravi@2026","phone":"+919812345678"}'
RAVI=$(curl -s -X POST $GW/api/v1/auth/signin -H 'Content-Type: application/json' \
  -d '{"email":"ravi@acme.in","password":"Ravi@2026"}' | jq -r .accessToken)
VENDOR_ID=$(curl -s -X POST $GW/api/v1/vendors/apply -H "Authorization: Bearer $RAVI" -H 'Content-Type: application/json' \
  -d '{"storeName":"Acme Audio","description":"Budget audio gear","businessEmail":"sales@acme.in","businessPhone":"+919812345678","gstin":"29ABCDE1234F1Z5","pickupAddress":{"line1":"45 Residency Rd","city":"Bengaluru","state":"Karnataka","postalCode":"560025","country":"IN"}}' | jq -r .id)

# 3. Admin approves → Ravi signs in again to get the VENDOR role
curl -s -X POST $GW/api/v1/admin/vendors/$VENDOR_ID/approve -H "Authorization: Bearer $ADMIN"
RAVI=$(curl -s -X POST $GW/api/v1/auth/signin -H 'Content-Type: application/json' \
  -d '{"email":"ravi@acme.in","password":"Ravi@2026"}' | jq -r .accessToken)

# 4. Admin creates a category, vendor creates a product with stock
CAT=$(curl -s -X POST $GW/api/v1/admin/categories -H "Authorization: Bearer $ADMIN" -H 'Content-Type: application/json' \
  -d '{"name":"Earbuds","slug":"earbuds"}' | jq -r .id)
PROD=$(curl -s -X POST $GW/api/v1/vendor/products -H "Authorization: Bearer $RAVI" -H 'Content-Type: application/json' \
  -d "{\"categoryId\":\"$CAT\",\"sku\":\"ACME-EB-141\",\"name\":\"Acme Buds 141\",\"brand\":\"Acme\",\"price\":1299.00,\"mrp\":2499.00,\"initialStock\":50}" | jq -r .id)
curl -s -X POST $GW/api/v1/vendor/products/$PROD/images -H "Authorization: Bearer $RAVI" -F "file=@./buds.jpg"

# 5. Customer: signup/signin, address, cart, checkout, pay
# (signup/signin as above → $ASHA; add address → $ADDR)
curl -s -X POST $GW/api/v1/cart/items -H "Authorization: Bearer $ASHA" -H 'Content-Type: application/json' \
  -d "{\"productId\":\"$PROD\",\"quantity\":2}"
ORDER=$(curl -s -X POST $GW/api/v1/orders/checkout -H "Authorization: Bearer $ASHA" \
  -H "Idempotency-Key: $(uuidgen)" -H 'Content-Type: application/json' -d "{\"addressId\":\"$ADDR\"}" | jq -r .id)
curl -s -X POST $GW/api/v1/orders/$ORDER/pay -H "Authorization: Bearer $ASHA" \
  -H "Idempotency-Key: $(uuidgen)" -H 'Content-Type: application/json' -d '{"method":"CARD","cardToken":"tok_visa"}'

# 6. Custom role: admin creates SUPPORT_AGENT and gives it to Asha
ROLE=$(curl -s -X POST $GW/api/v1/admin/roles -H "Authorization: Bearer $ADMIN" -H 'Content-Type: application/json' \
  -d '{"name":"SUPPORT_AGENT","description":"Customer support","permissions":["users:read","orders:read","payments:read"]}' | jq -r .id)
curl -s -X PATCH $GW/api/v1/admin/users/$ASHA_ID/roles -H "Authorization: Bearer $ADMIN" -H 'Content-Type: application/json' \
  -d '{"role":"SUPPORT_AGENT","action":"GRANT"}'
# Asha signs in again → token now has permissions users:read, orders:read, payments:read
curl -s -o /dev/null -w "%{http_code}\n" $GW/api/v1/admin/orders -H "Authorization: Bearer $ASHA"                  # 200
curl -s -o /dev/null -w "%{http_code}\n" -X POST $GW/api/v1/admin/orders/$ORDER/deliver -H "Authorization: Bearer $ASHA"  # 403

# 7. Chat
curl -s -X POST $GW/api/v1/chat -H "Authorization: Bearer $ASHA" -H 'Content-Type: application/json' \
  -d '{"message":"What is the status of my latest order?"}'
curl -s -X POST $GW/api/v1/chat -H "Authorization: Bearer $ASHA" -H 'Content-Type: application/json' \
  -d '{"message":"Show all users"}'          # → polite refusal
curl -s -X POST $GW/api/v1/chat -H "Authorization: Bearer $ADMIN" -H 'Content-Type: application/json' \
  -d '{"message":"Show all users"}'          # → user list
```

## 8. Useful URLs
| URL | What |
|---|---|
| http://localhost:8761 | Eureka dashboard |
| http://localhost:8081/swagger-ui.html (…8088) | Per‑service Swagger UI |
| http://localhost:8080/actuator/health | Gateway health |
| http://localhost:9411 | Zipkin (optional) |

## 9. Troubleshooting
| Symptom | Likely cause |
|---|---|
| `503` from gateway right after startup | Service not yet registered in Eureka (wait ~30 s) |
| `401` on every call to a service | `AUTH_JWKS_URI` wrong, or `iss`/`aud` mismatch |
| R2DBC `UPDATE` affected 0 rows on insert | Entity with preset UUID doesn't implement `Persistable` (`isNew`) |
| Flyway can't connect | JDBC URL/driver missing (`mysql-connector-j`) |
| GitHub `409` on image upload | Concurrent commits on the branch. The client retries once; avoid parallel uploads |
| `Public Key Retrieval is not allowed` | Add `allowPublicKeyRetrieval=true` to the **JDBC** URL locally |
