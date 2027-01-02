# Reliability, Delivery Guarantees & Failure Recovery

## 1. Delivery Guarantees

| Stage | Guarantee | Mechanism |
|---|---|---|
| **Event Ingestion** | At-least-once safe (idempotent) | `UNIQUE(event_id)` on `device_events`. Retries and duplicate replays return `200 OK` with `duplicate: true` and are never double-processed. |
| **Event Processing** | At-least-once durable processing | Events persist as `RECEIVED` before returning `202 Accepted`. Workers claim rows transactionally (`RECEIVED`/`FAILED` → `PROCESSING`), retry with exponential backoff on failure, and move exhausted events to `DEAD_LETTER`. |
| **Incident Creation** | Effectively-once active incident per `(device, rule)` + post-resolution cooldown | `UNIQUE(active_dedup_key)` set to `deviceKey:ruleId` while `OPEN`/`ACKNOWLEDGED`, cleared to `NULL` on `RESOLVED`. After resolution, `dedupWindowSeconds` suppresses re-creation during cooldown and logs `INCIDENT_COOLDOWN_SUPPRESSED`. |
| **Notifications** | At-least-once via transactional outbox | `notification_logs` row (`PENDING`) is written inside the **same DB transaction** as the incident. Downstream outages (`503`) never roll back or drop incidents. |
| **WebSocket Updates** | Best-effort live push + guaranteed REST backfill | Clients record last server sync timestamp and automatically call `GET /api/v1/sync?since=...` upon WebSocket reconnection. |

---

## 2. Failure & Recovery Scenarios Handled

1. **Duplicate Event Delivery:** Both single and batch ingestion check `event_id` and guard concurrent inserts with a MySQL `UNIQUE` constraint.
2. **Invalid Payloads:** Bean Validation (`@Valid`) and semantic guards reject malformed requests with `400 Bad Request` and structured field details before touching the DB.
3. **Out-of-Order Events:** When `event_timestamp < device.last_event_at`, events are flagged `is_out_of_order = true`, still persisted and evaluated against rules, but never overwrite newer `device.last_temperature` or `device.last_event_at`.
4. **Accepted Event Fails Processing:** Transactional claiming records `retry_count`, `last_error`, and exponential `next_retry_at`. After `max-retries`, events move to `DEAD_LETTER` and can be inspected and manually replayed from `/api/v1/events/failed` or the Operations UI.
5. **Backend / Worker Crash or Restart:** On startup (`ApplicationReadyEvent`) and every 15s, `RecoveryScheduler` resets any event stuck in `PROCESSING` longer than `stale-lock-seconds` back to `RECEIVED`.
6. **Notification Service Outage:** Simulated via `POST /api/v1/ops/faults/notification`. Incidents are committed normally; notifications retry asynchronously with backoff and transition to `DEAD_LETTER` if permanently unreachable.
7. **Large Buffered Burst on Reconnect:** Python simulator writes unsent events to a durable SQLite database (`buffer_store.py`), preserving original `eventId` and ISO-8601 `timestamp`, and drains via `/api/v1/events/batch` on reconnect.
8. **Ingestion Exceeding Capacity (Backpressure):** When pending (`RECEIVED` + `PROCESSING`) events exceed `fleetops.ingestion.max-pending-events`, new ingestion returns `429 Too Many Requests` with `Retry-After: 5`. The simulator buffers `429` events locally instead of dropping them.

---

## 3. Assumptions & Known Limitations

- **Single-node STOMP Broker:** Spring's in-memory simple broker (`/topic`) is used for simplicity in a modular monolith. For multi-instance horizontal scaling, replace it with a RabbitMQ/ActiveMQ STOMP relay or Redis pub/sub fan-out.
- **No Built-in Authentication / RBAC:** Focused on operational telemetry workflows per assignment scope. Production deployments should add Spring Security (JWT/OIDC) and device API keys / mTLS on `/api/v1/events`.
- **Simulated Outbound Notification Transport:** Notification delivery is modeled with a real transactional outbox, exponential backoff retry scheduler, DLQ, fault injection, and structured delivery logs (no external SMTP, webhook, or third-party integrations).
- **Polling Worker vs. Kafka/SQS:** Event processing uses a durable MySQL-backed inbox polled by `EventProcessingWorker`. This eliminates external broker operational overhead and ensures atomic DB consistency, though very high sustained throughput (>5k events/sec) would benefit from partitioning or Kafka + consumer groups.
- **MySQL Validation Mode vs. Test Profile:** Automated tests use H2 in `MODE=MySQL` so `mvn test` runs deterministically without requiring a running MySQL daemon. The default production/local profile targets MySQL 8 / TiDB Cloud with `ddl-auto: validate` against `schema.sql`.

For full design decisions, alternatives considered, and diagrams, see [ARCHITECTURE.md](ARCHITECTURE.md).
