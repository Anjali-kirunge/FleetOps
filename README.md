# FleetOps — Real-Time Device Operations Platform

## 1. About FleetOps

FleetOps is a real-time device monitoring and incident management platform for distributed IoT fleets. Devices continuously emit telemetry, sometimes disconnect, and may send delayed bursts when they reconnect. FleetOps helps operators track device health, detect abnormal conditions automatically, manage incidents without duplicates, and recover cleanly from common failures.

---

## 2. Live Demo

- **Frontend Dashboard:** https://fleet-ops-navy.vercel.app
- **Backend API:** https://fleetops-hzus.onrender.com *(Health check: `/api/v1/health`)*
- **GitHub Repository:** https://github.com/Anjali-kirunge/FleetOps

> **Note:** The dashboard and backend are already deployed and live. The Python device simulator runs **separately on your computer** (for example, in Windows Command Prompt) to send live events to the deployed dashboard—it cannot be started directly from the dashboard UI. On the free hosting tier, the first backend request after inactivity may take 30–60 seconds to wake up.

---

## 🎥 Application Demo

[Watch the FleetOps Live Demo](https://www.loom.com/share/6130afa3c4d6425c97548e3188c8138c)

---

## 3. Key Features

- **Device & Event Ingestion:** Register, update, search, and delete devices while tracking `ONLINE`, `OFFLINE`, and `UNKNOWN` states. Ingest single (`POST /api/v1/events`) or batch (`POST /api/v1/events/batch`) telemetry with `eventId`, source, timestamp, event type, and JSON payload—handling duplicates (`200`), invalid payloads (`400`), out-of-order arrivals, and capacity backpressure (`429` with `Retry-After: 5`).
- **Live Events & Reconnect Recovery:** Stream incoming telemetry in real time over STOMP WebSocket with pause/resume, filters, and JSON payload inspection. Reconnecting clients automatically backfill missed updates via `GET /api/v1/sync?since=...`.
- **Monitoring Rules:** Create, edit, enable/disable, and delete rules for `TEMPERATURE_THRESHOLD`, `DEVICE_OFFLINE_DURATION`, and `EVENT_TYPE_MATCH` conditions.
- **Incident Management & Deduplication:** Automatically create incidents when rules match, deduplicate active breaches (`OPEN` / `ACKNOWLEDGED`) using a database unique key (`active_dedup_key`), suppress rapid post-resolution flapping with `dedupWindowSeconds`, and transition through `OPEN`, `ACKNOWLEDGED`, and `RESOLVED`.
- **Incident Investigation Timeline:** Inspect a chronological history built from real database records—device readings, out-of-order flags, rule evaluation traces (`why` an incident was or was not created), simulated notification delivery/failures, acknowledgements, and resolutions.
- **Rule Testing (What-if Simulator):** Evaluate any rule against a sample event to preview `MATCH` or `NO MATCH`, severity, and expected action (including cooldown warnings) with zero database writes.
- **Simulated Notifications, Retries & DLQ:** Incident creation writes a simulated notification row to a transactional outbox (`notification_logs`) inside the same DB transaction. Both failed events and failed notifications retry with exponential backoff before moving to the Dead-Letter Queue (DLQ) for inspection and manual replay (no external email or webhook services required).
- **Operational Monitoring:** Structured logs with `X-Trace-Id` correlation, `/api/v1/health` checks, queue depth visibility, activity audit log, and fault-injection controls to simulate processing failures, latency, and notification outages.

---

## 4. Technology Stack

- **Backend:** Java 21, Spring Boot 3.5.3, Spring Data JPA, WebSocket (STOMP)
- **Frontend:** React 18, Vite 6, `@stomp/stompjs`, Recharts, Lucide Icons
- **Database:** MySQL 8 (local / Docker) or TiDB Cloud Starter (production, TLS 1.2/1.3); H2 (MySQL mode) for `dev-h2` & tests
- **Device Simulator:** Python 3.10+ (standard library only) with SQLite local offline buffer

**Project Structure:**
```text
FleetOps/
├── backend/       # Spring Boot modular monolith (controller, service, repository, entity, dto, scheduler, config, websocket, exception)
├── frontend/      # React + Vite dashboard (6 views, STOMP client + REST /sync backfill)
├── simulator/     # Python multi-device simulator (simulator.py, buffer_store.py, test_simulator.py)
├── docs/          # ARCHITECTURE.md, API.md, RELIABILITY.md, DEPLOYMENT.md
├── docker-compose.yml
└── render.yaml
```

---

## 5. How to Explore the Application

Open the [Live Dashboard](https://fleet-ops-navy.vercel.app) and confirm the top bar shows **`WS Live`**:

- **Overview:** Summary cards, 12-minute event throughput and severity charts, live fleet status tiles, recent events, and operational insights.
- **Devices:** Manage registered devices, inspect device details (recent events and rule traces), and send quick single test events from a device drawer.
- **Live Events:** Watch events arrive without refreshing the page, filter by device/status/out-of-order, inspect JSON payloads, view rule evaluation traces, and retry failed events.
- **Incidents:** Filter incidents by status or severity, acknowledge or resolve them with notes, and open any incident to view its **Investigation Timeline**, associated events, and notification logs.
- **Rules:** Manage monitoring rules, toggle them on/off, and click **Test** on any rule to run a safe **What-if Simulation**.
- **Operations:** Check backend/database/notification health, inspect the Dead-Letter Queue and notification outbox, trigger recovery/chaos tests, and review the activity audit log.

---

## 6. How to Run the Device Simulator

The simulator requires Python 3.10+ and runs with **no extra package installs**.

1. Open **Windows Command Prompt (`cmd`)**.
2. Clone the repository (if you have not already) and move into the `simulator` folder:
   ```cmd
   git clone https://github.com/Anjali-kirunge/FleetOps.git
   cd FleetOps\simulator
   ```
   *(If the project is already on your computer, run `cd /d C:\path\to\FleetOps\simulator`.)*

3. Run any scenario against the deployed backend while keeping the dashboard open in your browser:

   - **Normal telemetry (continuous):**
     ```cmd
     python simulator.py --url https://fleetops-hzus.onrender.com --mode normal --interval 2.5
     ```
     *Demonstrates:* Continuous readings across 5 virtual devices, live dashboard updates, and occasional threshold breaches that create incidents.

   - **Temporary disconnection and replay:**
     ```cmd
     python simulator.py --url https://fleetops-hzus.onrender.com --mode disconnect
     ```
     *Demonstrates:* Devices buffering events persistently in SQLite (`buffer_store.py`) while offline, surviving restarts, then reconnecting and replaying them in FIFO batches via `/api/v1/events/batch` with original event IDs and timestamps preserved.

   - **High-volume event burst:**
     ```cmd
     python simulator.py --url https://fleetops-hzus.onrender.com --mode burst --burst-size 60
     ```
     *Demonstrates:* Batch ingestion, out-of-order timestamp flagging, and duplicate suppression.

   - **Chaos scenario (all failure modes):**
     ```cmd
     python simulator.py --url https://fleetops-hzus.onrender.com --mode chaos
     ```
     *Demonstrates:* Overheat alert, duplicate delivery, out-of-order replay, invalid payload rejection (`400`), a failing event that retries and moves to the DLQ, and offline replay.

4. **How to stop:** Press **`Ctrl+C`** in Command Prompt to stop `normal` mode gracefully. *(The `disconnect`, `burst`, and `chaos` modes exit automatically after finishing.)*

---

## 7. Local Setup

### Prerequisites
- Java 21+ and Maven 3.9+
- Node.js 20+ and npm
- Python 3.10+
- MySQL 8 (optional—you can use the in-memory `dev-h2` profile instead)

### Option A: Docker Compose (Full Stack + MySQL 8)
```cmd
docker compose up --build -d
```
- Frontend: `http://localhost:5173` · Backend API: `http://localhost:8080/api/v1` · Health: `http://localhost:8080/api/v1/health` · MySQL: `localhost:3306`

### Option B: Run Services Manually

#### Run Backend
```cmd
cd backend
mvn spring-boot:run -Dspring-boot.run.profiles=dev-h2
```
*(For MySQL 8 or TiDB Cloud, copy `backend/.env.example` to `backend/.env`, set your own values, and run with the `mysql` or `prod` profile.)*

Backend runs at `http://localhost:8080`.

#### Run Frontend
```cmd
cd frontend
npm install
npm run dev
```
Dashboard runs at `http://localhost:5173`.

#### Run Simulator Locally
```cmd
cd simulator
python simulator.py --url http://localhost:8080 --mode normal --interval 2.5
```

---

## 8. Architecture and Reliability

```text
Python Device Simulator (5 virtual devices + SQLite buffer)
        │  HTTPS JSON: POST /api/v1/events & /events/batch
        ▼
Spring Boot Backend (Java 21 · Modular Monolith) ──► MySQL 8 / TiDB Cloud
  • Validation, idempotency (UNIQUE event_id)         8 tables: devices, device_events,
    & 429 backpressure (max pending = 2000)           monitoring_rules, incidents,
  • Async worker + retries + DLQ + stale recovery     incident_events, rule_evaluations,
  • Device health scheduler (offline detection)       notification_logs, activity_logs
  • Rule evaluation & incident dedup + cooldown
  • Simulated notification outbox + retry + DLQ
        │  WSS STOMP (/ws -> /topic/*) + REST Gap Recovery (GET /api/v1/sync?since=...)
        ▼
React 18 + Vite Dashboard (Vercel)
```

### Workflow & Failure Handling
- **Event Lifecycle:** Accepted events persist as `RECEIVED` (`202 Accepted`) before async processing: `RECEIVED → PROCESSING → PROCESSED`, or `FAILED` (exponential backoff up to 3 retries) → `DEAD_LETTER` for manual replay. On startup and every 15s, `RecoveryScheduler` resets stale `PROCESSING` locks back to `RECEIVED`.
- **Duplicates & Validation:** `UNIQUE(event_id)` guarantees idempotent ingestion—re-sent events return `200 OK` with `duplicate: true` and are never double-processed. Invalid payloads return `400 Bad Request` with structured field details.
- **Delayed / Out-of-Order Events:** Events older than `device.last_event_at` are flagged `is_out_of_order = true`, stored, and evaluated against rules without overwriting newer device readings or timestamps.
- **Disconnection, Burst & Backpressure:** When unreachable or throttled (`429 Too Many Requests` with `Retry-After: 5`), the simulator stores events in SQLite (`buffer_store.py`) and replays them in batches upon reconnection with original `eventId` and ISO-8601 `timestamp` intact.
- **Rules, Incidents & Cooldown:** Matching rules open incidents and associate repeated breaches with the active incident via `UNIQUE(active_dedup_key)`. Resolving clears the active key; `dedupWindowSeconds` suppresses rapid post-resolution flapping and logs `INCIDENT_COOLDOWN_SUPPRESSED`. Every decision is recorded in `rule_evaluations` so operators can trace why an incident was or was not created.
- **Simulated Notifications:** Incident creation enqueues a `PENDING` row in `notification_logs` in the same DB transaction. A background scheduler simulates delivery with structured logs, retries transient outages with exponential backoff (capped at 120s), and moves exhausted entries to `DEAD_LETTER`—downstream failures never drop or roll back incidents.

### Key Endpoints & Real-Time Channels
- **REST Base Path:** `/api/v1` (every response includes `X-Trace-Id` for log correlation)
  - Devices: `GET/POST /devices`, `GET /devices/{id}/overview`, `PUT/DELETE /devices/{id}`
  - Events: `POST /events`, `POST /events/batch`, `GET /events/{id}/evaluations`, `GET /events/failed`, `POST /events/{id}/retry`
  - Rules: `GET/POST /rules`, `PATCH /rules/{id}/toggle`, `POST /rules/simulate` *(read-only)*
  - Incidents: `GET /incidents`, `GET /incidents/{id}/timeline`, `POST /incidents/{id}/acknowledge`, `POST /incidents/{id}/resolve`
  - Operations: `GET /health`, `GET /dashboard/summary`, `GET /sync?since=<ISO-8601>`, `GET /notifications`, `POST /notifications/{id}/retry`, `/ops/faults/*`
- **WebSocket (STOMP):** Native endpoint `/ws` (SockJS fallback `/ws-sockjs`) broadcasting `/topic/devices`, `/topic/events`, `/topic/incidents`, `/topic/activity`, and `/topic/metrics`. On reconnect, the dashboard automatically calls `GET /api/v1/sync?since=...` to recover missed updates.

---

## 9. Testing

- **Backend unit, integration, and API tests (17/17 passing):**
  ```cmd
  cd backend
  mvn test
  ```
  *Covers:* ingestion validation, duplicate suppression, out-of-order handling, backpressure (`429`), worker retry & DLQ, stale-lock recovery, incident deduplication & post-resolution cooldown (`dedupWindowSeconds`), simulated notification outbox outage/retry/DLQ, read-only rule simulation, and incident timeline reconstruction.
- **Python simulator unit tests (3/3 passing):**
  ```cmd
  cd simulator
  python -m unittest -v test_simulator.py
  ```
  *Covers:* SQLite persistence across restarts, ID/timestamp preservation on reconnect replay, and `429` buffering.
- **Frontend production build check:**
  ```cmd
  cd frontend
  npm run build
  ```

**Deployment:** Production runs across **Vercel** (frontend, `frontend/vercel.json`), **Render** (Dockerized Spring Boot backend, `render.yaml` & `backend/Dockerfile`), and **TiDB Cloud Starter** (MySQL-compatible TLS database `fleetops_db`). See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), [docs/API.md](docs/API.md), [docs/RELIABILITY.md](docs/RELIABILITY.md), and [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md) for trade-offs, full API contracts, monitoring thresholds, and scaling notes.
