# 06 — Logging & Observability

## 1. Correlation ID
- The gateway generates `X-Correlation-Id` (UUID) if the client didn't send one and returns it on the response.
- Every service puts it in the Reactor Context and the MDC (`correlationId`), and forwards it on every WebClient call.
- Error responses include `correlationId` and `traceId`, so a user can quote one ID and you find every log line.

## 2. Log format
- `local` profile: human‑readable console.
- Other profiles: **JSON** (Spring Boot structured logging `logging.structured.format.console=ecs`, or logstash encoder).

Every line carries: `timestamp, level, service, correlationId, traceId, spanId, userId (if known), logger, message` plus key‑value fields.

```java
log.atInfo().setMessage("Order placed")
   .addKeyValue("orderId", order.getId())
   .addKeyValue("itemCount", items.size())
   .addKeyValue("total", order.getTotalAmount())
   .log();
```

## 3. Levels
| Level | Use |
|---|---|
| ERROR | Unexpected failures needing a human (5xx, compensation failed) |
| WARN | Expected but notable (downstream timeout with fallback, payment declined, account locked, reuse of refresh token) |
| INFO | Business events (user signed up, order confirmed, vendor approved, stock reserved) |
| DEBUG | Flow details (local only) |

## 4. Never log
Passwords, password hashes, JWTs, refresh tokens, GitHub token, Firebase Web API key, Google client secret, email‑link signing key, card tokens, full addresses or phone numbers (mask: `+91******3210`), full LLM prompts in production.

## 5. Health, metrics, tracing
| Concern | Setup |
|---|---|
| Health | Actuator `/actuator/health/liveness` and `/readiness`; readiness includes the DB (`r2dbc`) |
| Metrics | `micrometer-registry-prometheus` → `/actuator/prometheus`. Watch request rate/errors/latency per endpoint, WebClient latency per downstream, circuit breaker state, R2DBC pool usage |
| Business metrics | `orders_placed_total`, `payments_failed_total`, `stock_reservation_failures_total`, `chat_tool_calls_total{tool,outcome}`, `chat_llm_latency` |
| Tracing | Micrometer Tracing + OpenTelemetry → Zipkin/Jaeger (optional locally). Traces cross gateway → services automatically through WebClient instrumentation |
