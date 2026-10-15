# Discovery Server (Eureka)

## 1. Purpose
A **service registry**. Every service registers its host and port on startup and sends heartbeats. The gateway and WebClient calls (`lb://product-service`) look services up here instead of hard‑coding URLs. That lets you run 2+ instances of a service and spread load across them.

> This is a pure infrastructure app: no database, no business endpoints, no class/ER/sequence docs beyond this file.

## 2. At a glance
| Item | Value |
|---|---|
| Port | 8761 |
| Dashboard | http://localhost:8761 |
| Package | `com.shopmcp.discovery` |
| Dependency | `spring-cloud-starter-netflix-eureka-server` |
| Start order | **First**, before every other service |

## 3. Code
```java
@SpringBootApplication
@EnableEurekaServer
public class DiscoveryServerApplication {
    public static void main(String[] args) { SpringApplication.run(DiscoveryServerApplication.class, args); }
}
```

```yaml
server:
  port: 8761
spring:
  application:
    name: discovery-server
eureka:
  client:
    register-with-eureka: false   # the server does not register itself
    fetch-registry: false
  server:
    enable-self-preservation: false   # local dev only: drop dead instances quickly
    eviction-interval-timer-in-ms: 5000
```

## 4. Client configuration (every other service)
```yaml
eureka:
  client:
    service-url:
      defaultZone: ${EUREKA_URL:http://localhost:8761/eureka}
  instance:
    prefer-ip-address: true
    lease-renewal-interval-in-seconds: 10
    lease-expiration-duration-in-seconds: 30
```
`spring.application.name` **must** equal the service name used in `lb://` URIs and gateway routes (`user-service`, `vendor-service`, `product-service`, `inventory-service`, `cart-service`, `order-service`, `payment-service`, `notification-service`, `mcp-server`, `mcp-chat-client`, `api-gateway`).

## 5. Registration flow

```mermaid
sequenceDiagram
    autonumber
    participant S as product-service
    participant E as discovery-server
    participant C as cart-service
    S->>E: POST /eureka/apps/PRODUCT-SERVICE (register host:port)
    loop every 10 s
        S->>E: PUT heartbeat
    end
    C->>E: GET /eureka/apps (registry, cached, refreshed every 30 s)
    C->>S: POST /internal/v1/products/batch (LoadBalancer picked an instance)
    Note over S,E: No heartbeat for 30 s means the instance is evicted
```

## 6. Security
Local: open. Shared environments: protect the dashboard with HTTP Basic (`spring-boot-starter-security`) and put the credentials in `defaultZone` (`http://user:pass@host:8761/eureka`). In Kubernetes you can drop Eureka and use Kubernetes Services + `spring-cloud-kubernetes`.
