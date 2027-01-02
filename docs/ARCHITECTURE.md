# FleetOps Architecture Notes

This document explains FleetOps' architecture, protocol and communication model, key design decisions, alternatives considered, and engineering trade-offs.

---

## 1. High-Level Architecture Diagram

```mermaid
flowchart LR
    subgraph Devices["Python Device Simulator"]
        SIM["Multi-Device Generator"]
        BUF["SQLite Local Buffer\n(preserves eventId & timestamp)"]
        SIM -->|"Offline / 429"| BUF
        BUF -->|"Reconnect Batch Replay"| ING
    end

    subgraph Backend["Spring Boot Modular Monolith (Java 21)"]
        ING["EventController\nValidate + Idempotency + Backpressure"]
        DB[("MySQL 8 / TiDB Cloud\n8 Relational Tables")]
        WK["EventProcessingWorker\nClaim + Backoff + DLQ"]
        REC["RecoveryScheduler\nStale Lock Sweeper"]
        DHS["DeviceHealthScheduler\nOffline Detection"]
        RULE["RuleEvaluationService\nLive + Read-only Simulation"]
        INC["IncidentService\nActive Dedup + Cooldown"]
        OUT["NotificationService\nTransactional Outbox\n(Simulated + Retry + DLQ)"]
        WS["STOMP Broker (/ws)"]
        SYNC["Sync & Ops API\n(/sync, /health, /ops)"]

        ING -->|"202 RECEIVED"| DB
        WK --> DB
        WK --> RULE
        REC --> DB
        DHS --> DB
        DHS --> INC
        RULE --> DB
        RULE --> INC
        INC --> DB
        OUT --> DB
        WK --> WS
        INC --> WS
        DHS --> WS
        SYNC --> DB
    end

    subgraph Frontend["React 18 + Vite Dashboard (Vercel)"]
        UI["Overview · Devices · Live Events\nIncidents · Rules · Operations"]
        STOMP["STOMP Client\nAuto-reconnect + REST /sync Backfill"]
        UI <--> STOMP
    end

    SIM -->|"HTTPS POST /events\n/events/batch"| ING
    WS -->|"WSS STOMP /topic/*"| STOMP
    STOMP -->|"Missed Updates\nGET /api/v1/sync?since=..."| SYNC
```

---

## 2. Event Lifecycle & Processing State Machine

```mermaid
stateDiagram-v2
    [*] --> RECEIVED: POST /events (202 Accepted)
    RECEIVED --> PROCESSING: Worker transactional claim
    PROCESSING --> PROCESSED: Rules evaluated & state updated
    PROCESSING --> FAILED: Transient error (retryCount < maxRetries)
    FAILED --> PROCESSING: Exponential backoff elapsed
    FAILED --> DEAD_LETTER: maxRetries exhausted
    PROCESSING --> RECEIVED: RecoveryScheduler stale-lock reset
    DEAD_LETTER --> RECEIVED: Operator manual retry
    PROCESSED --> [*]
```

---

## 3. Protocol & Communication Model

- **Device → Backend (HTTPS REST JSON):**
  - `POST /api/v1/events` (single telemetry event) and `POST /api/v1/events/batch` (reconnect replay bursts up to 500 events).
  - Every event includes `eventId` (client-generated idempotency key), `deviceKey`, `eventType`, `source`, ISO-8601 UTC `timestamp`, and JSON `payload`.
  - Responses clearly communicate ingestion outcome: `202 Accepted` (new durable event), `200 OK` with `duplicate: true` (idempotent repeat), `400 Bad Request` (validation failure), or `429 Too Many Requests` with `Retry-After: 5` (backpressure).
- **Delayed / Out-of-Order Delivery:**
  - When `event_timestamp < device.last_event_at`, the event is flagged `is_out_of_order = true`. It is still persisted and evaluated against rules (so genuine historical breaches are not lost), but it **never overwrites** newer `device.last_temperature` or `device.last_event_at`.
- **Disconnect, Buffering & Replay:**
  - On network errors or `429` responses, the Python simulator persists events in a local SQLite database (`buffer_store.py`) and replays them in FIFO batches upon reconnection while preserving the exact original `eventId` and `timestamp`.
- **Backend → Dashboard (STOMP over WebSocket + REST Gap Recovery):**
  - Live updates push over `wss://<backend>/ws` to `/topic/devices`, `/topic/events`, `/topic/incidents`, `/topic/activity`, and `/topic/metrics`.
  - Clients track the latest server timestamp (`lastSyncRef`) and automatically call `GET /api/v1/sync?since=<ISO-8601>` after reconnection to backfill missed updates idempotently.

---

## 4. Key Design Decisions & Alternatives Considered

| Decision | Chosen Approach | Alternatives Considered | Why Chosen & Trade-Offs |
|---|---|---|---|
| **Service Architecture** | Modular monolith (`controller`, `service`, `repository`, `entity`, `dto`, `scheduler`, `config`, `websocket`, `exception`) | Microservices (separate ingestion, rules, alerting services) | Simpler deployment, atomic DB transactions, zero cross-service RPC latency. Trade-off: all modules scale together until split. |
| **Ingestion Protocol** | HTTPS REST + JSON (`POST /events`, `/events/batch`) | MQTT broker (EMQX/Mosquitto), gRPC | Zero extra broker infrastructure, universally debuggable with `curl`/HTTP tools, works cleanly behind Render/Cloudflare HTTPS. Trade-off: higher framing overhead than binary MQTT at massive IoT scale (>10k devices). |
| **Database** | MySQL 8 / TiDB Cloud (MySQL-compatible v8.5.3) | PostgreSQL / TimescaleDB, MongoDB | Strong relational constraints (`UNIQUE(event_id)`, `UNIQUE(active_dedup_key)`, FKs), transactional inbox/outbox consistency, and TiDB Cloud's serverless horizontal MySQL compatibility. Trade-off: time-series rollups require indexing/retention instead of native Timescale hypertables. |
| **Async Event Queue** | Durable DB-backed inbox polled by `EventProcessingWorker` | Apache Kafka, RabbitMQ, AWS SQS | Eliminates separate broker ops and lets ingestion + idempotency commit in one ACID transaction. Trade-off: polling adds ~1s processing latency and caps practical throughput below Kafka (~5k evt/s). |
| **Incident Deduplication & Anti-Flapping** | Two-layer protection: DB `UNIQUE(active_dedup_key)` while `OPEN`/`ACKNOWLEDGED` **plus** `dedupWindowSeconds` post-resolution cooldown | In-memory cache/Redis TTL only | Survives restarts and concurrent workers with zero lost dedup state; prevents flapping immediately after an incident is resolved while logging `INCIDENT_COOLDOWN_SUPPRESSED` traces. |
| **Notifications** | Transactional outbox (`notification_logs`) with simulated delivery, retry/backoff, and DLQ | Synchronous inline dispatch inside rule engine | Guarantees downstream outages (`503`) never roll back or delay incident creation while keeping deployments free of external notification credentials. Trade-off: eventual notification delivery (async retry latency). |
| **Real-Time Transport** | Spring STOMP in-memory broker + REST `/sync` backfill | Server-Sent Events (SSE), dedicated Redis/RabbitMQ STOMP relay | Bi-directional standard STOMP supported natively by `@stomp/stompjs` with minimal setup. Trade-off: single-node in-memory broker requires an external relay for multi-replica horizontal fan-out. |
| **Simulator Offline Buffer** | Local SQLite DB (`buffer_store.py`) | In-memory Python list, flat JSON file | Survives simulator crashes/restarts with atomic commits and `UNIQUE(event_id)` dedup on enqueue. |

---

## 5. Known Limitations & Evolution Path

- **Simulated Outbound Notifications:** Notification delivery uses the transactional outbox, exponential backoff retry scheduler, DLQ, and fault-injection toggle with structured delivery logs (no external SMTP, webhook, or third-party integrations configured).
- **No Built-in Auth / RBAC:** Intentionally omitted for the single-operator prototype. Production deployments should add Spring Security (JWT/OIDC) for operators and API keys / mTLS for device ingestion.
- **Single-Node WebSocket Broker:** Replace Spring's simple broker with RabbitMQ/ActiveMQ STOMP relay or Redis pub/sub before running multiple backend replicas.
- **Single-Row Polling Query:** For multi-worker fleets, switch `EventProcessingWorker` claiming to `SELECT ... FOR UPDATE SKIP LOCKED` (supported by MySQL 8 / TiDB) to eliminate claim contention.
