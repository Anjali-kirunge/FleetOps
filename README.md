# FleetOps — Real-Time Device Operations Platform

## 1. About FleetOps

FleetOps is a real-time device monitoring and incident management platform for distributed IoT fleets. Devices send telemetry continuously, occasionally go offline, and replay buffered bursts when they come back. FleetOps tracks device health, catches abnormal readings with configurable rules, groups repeat alerts into a single incident, and recovers cleanly when events or background jobs fail.

---

## 2. Live Demo

- **Frontend Dashboard:** https://fleet-ops-navy.vercel.app
- **Backend API:** https://fleetops-hzus.onrender.com *(Health check: `/api/v1/health`)*
- **GitHub Repository:** https://github.com/Anjali-kirunge/FleetOps

> The dashboard and backend are already deployed. The Python device simulator runs locally on your machine (for example, in Windows Command Prompt) and sends live events to the deployed backend — it isn't launched from the dashboard UI. Because Render's free tier sleeps when idle, the first API request can take 30–60 seconds to wake up.

---

## 🎥 Application Demo

[Watch the FleetOps Live Demo](https://www.loom.com/share/6130afa3c4d6425c97548e3188c8138c)

---

## 3. Key Features

- **Device & Event Ingestion:** Register, edit, search, and delete devices while tracking `ONLINE`, `OFFLINE`, and `UNKNOWN` status. Single (`POST /api/v1/events`) and batch (`POST /api/v1/events/batch`) endpoints accept `eventId`, source, timestamp, event type, and JSON payload. Duplicates return `200`, bad payloads return `400`, out-of-order arrivals are flagged safely, and overload triggers `429` backpressure (`Retry-After: 5`).
- **Real-Time Updates & Reconnect Sync:** Events, device states, and incidents push live over STOMP WebSocket. If the socket drops and reconnects, the dashboard calls `GET /api/v1/sync?since=...` to pull anything it missed.
- **Monitoring Rules:** Create, edit, toggle, and delete rules for `TEMPERATURE_THRESHOLD`, `DEVICE_OFFLINE_DURATION`, and `EVENT_TYPE_MATCH`.
- **Incidents, Deduplication & Cooldown:** Matching rules open incidents and transition through `OPEN`, `ACKNOWLEDGED`, and `RESOLVED`. A database unique key (`active_dedup_key`) folds repeat triggers into the active incident, and `dedupWindowSeconds` prevents rapid re-creation right after resolution.
- **Incident Investigation Timeline:** Each incident shows a chronological timeline built from database records: device events, out-of-order flags, rule evaluation traces, notification attempts/failures, acknowledgements, and resolution notes.
- **Rule Testing (What-if Simulator):** Run a rule against a sample event to see `MATCH` or `NO MATCH`, expected severity, and action (including cooldown checks) without writing anything to the database.
- **Simulated Notifications, Retries & DLQ:** Production uses **simulated delivery** through a transactional outbox (`notification_logs`) written in the same transaction as the incident. Failed events and failed notifications retry with exponential backoff and land in the Dead-Letter Queue (DLQ) for inspection and manual replay. No external email or webhook services are configured in this branch.
- **Operations & Observability:** Every API response returns an `X-Trace-Id` header for log correlation. Includes `/api/v1/health`, queue depth stats, activity audit logs, and fault-injection endpoints to test failure recovery directly.

---

## 4. Technology Stack

- **Backend:** Java 21, Spring Boot 3.5.3, Spring Data JPA, WebSocket (STOMP)
- **Frontend:** React 18, Vite 6, `@stomp/stompjs`, Recharts, Lucide Icons
- **Database:** MySQL 8 (local/Docker) or TiDB Cloud Starter (production over TLS 1.2/1.3); H2 in MySQL mode for `dev-h2` and tests
- **Simulator:** Python 3.10+ (standard library only) with SQLite for offline buffering

```text
FleetOps/
├── backend/       # Spring Boot modular monolith (controller, service, repository, entity, dto, scheduler, config, websocket, exception)
├── frontend/      # React + Vite dashboard (6 pages, STOMP client + REST /sync recovery)
├── simulator/     # Python device simulator (simulator.py, buffer_store.py, test_simulator.py)
├── docs/          # ARCHITECTURE.md, API.md, RELIABILITY.md, DEPLOYMENT.md
├── docker-compose.yml
└── render.yaml
```

---

## 5. How to Explore the Application

Open the [Live Dashboard](https://fleet-ops-navy.vercel.app) and check that the top bar shows **`WS Live`**:

- **Overview:** Summary counts, 12-minute throughput and severity charts, live fleet status cards, recent events, and activity insights.
- **Devices:** Manage devices, inspect recent events and rule traces per device, and send quick single test events from the device drawer.
- **Live Events:** Watch events stream in without refreshing, filter by device/status/out-of-order, inspect raw JSON payloads, check rule traces, and retry failed events.
- **Incidents:** Filter by status or severity, acknowledge or resolve incidents with notes, and open any incident to inspect its **Investigation Timeline**, linked events, and notification logs.
- **Rules:** Create, edit, and toggle rules, or click **Test** on any rule to run a read-only **What-if Simulation**.
- **Operations:** Check backend, DB, and notification health, inspect the DLQ and notification outbox, trigger recovery or fault-injection tests, and view the audit log.

---

## 6. How to Run the Device Simulator

You only need Python 3.10+ (no `pip install` required).

1. Open **Windows Command Prompt (`cmd`)**.
2. Clone the repo if you haven't already and enter the `simulator` folder:
   ```cmd
   git clone https://github.com/Anjali-kirunge/FleetOps.git
   cd FleetOps\simulator
   ```
   *(If you already have it locally, run `cd /d C:\path\to\FleetOps\simulator`.)*

3. Run any scenario against the live backend while keeping the dashboard open:

   - **Normal telemetry (continuous):**
     ```cmd
     python simulator.py --url https://fleetops-hzus.onrender.com --mode normal --interval 2.5
     ```
     *Sends continuous readings from 5 virtual devices, including occasional threshold breaches that trigger incidents.*

   - **Temporary disconnect and replay:**
     ```cmd
     python simulator.py --url https://fleetops-hzus.onrender.com --mode disconnect
     ```
     *Buffers events to SQLite (`buffer_store.py`) while offline, survives restarts, then reconnects and replays FIFO batches through `/api/v1/events/batch` with the original event IDs and timestamps intact.*

   - **Event burst:**
     ```cmd
     python simulator.py --url https://fleetops-hzus.onrender.com --mode burst --burst-size 60
     ```
     *Sends a high-volume batch containing out-of-order timestamps and duplicate IDs.*

   - **Chaos scenario (failure handling):**
     ```cmd
     python simulator.py --url https://fleetops-hzus.onrender.com --mode chaos
     ```
     *Runs overheat alerts, duplicate delivery, out-of-order replay, an invalid payload (`400`), a poison event that retries into the DLQ, and offline replay.*

4. Press **`Ctrl+C`** to stop `normal` mode cleanly. The `disconnect`, `burst`, and `chaos` modes exit automatically when finished.

---

## 7. Local Setup

### Prerequisites
- Java 21+ and Maven 3.9+
- Node.js 20+ and npm
- Python 3.10+
- MySQL 8 (optional — use Docker Compose or the in-memory `dev-h2` profile)

### Option A: Docker Compose (Backend + Frontend + MySQL 8)
```cmd
docker compose up --build -d
```
- Frontend: `http://localhost:5173`
- Backend API: `http://localhost:8080/api/v1` *(Health: `/api/v1/health`)*
- MySQL 8: `localhost:3306`

### Option B: Run Services Manually

#### Backend
```cmd
cd backend
mvn spring-boot:run -Dspring-boot.run.profiles=dev-h2
```
For MySQL 8 or TiDB Cloud, copy `backend/.env.example` to `backend/.env`, fill in your own values, and run with the `mysql` or `prod` profile.

#### Frontend
```cmd
cd frontend
npm install
npm run dev
```
Runs at `http://localhost:5173`.

#### Simulator
```cmd
cd simulator
python simulator.py --url http://localhost:8080 --mode normal --interval 2.5
```

---

## 8. Architecture and Reliability

```mermaid
flowchart LR
    subgraph Sim["Python Device Simulator"]
        DEV["5 Virtual Devices"]
        SQLITE[("SQLite Offline Buffer")]
        DEV -->|"offline or 429"| SQLITE
    end

    subgraph Backend["Spring Boot Backend (Java 21)"]
        API["REST API (/api/v1/events, /batch)"]
        WORKER["Event Worker (Retries, DLQ, Recovery)"]
        HEALTH["Device Health Monitor"]
        RULES["Rule Evaluation Service"]
        INC["Incident Service (Dedup and Cooldown)"]
        NOTIF["Notification Outbox (Simulated, Retry, DLQ)"]
        WS["STOMP WebSocket (/ws)"]
        SYNC["Sync and Ops APIs (/sync, /health)"]
    end

    DB[("MySQL 8 / TiDB Cloud (8 Tables)")]

    subgraph UI["React + Vite Dashboard"]
        WEB["6 Views (STOMP + REST)"]
    end

    DEV -->|"HTTPS POST"| API
    SQLITE -->|"Reconnect Batch Replay"| API
    API -->|"202 RECEIVED"| DB
    WORKER <--> DB
    WORKER --> RULES
    HEALTH <--> DB
    HEALTH --> INC
    RULES --> DB
    RULES --> INC
    INC --> DB
    INC -->|"same transaction"| NOTIF
    NOTIF <--> DB
    WORKER --> WS
    INC --> WS
    HEALTH --> WS
    WS -->|"WSS /topic/*"| WEB
    WEB -->|"GET /sync on reconnect"| SYNC
    SYNC <--> DB
    WEB <-->|"REST APIs"| API
```

### How Events & Failures Are Handled
- **Event lifecycle:** New events are saved as `RECEIVED` (`202 Accepted`) before async processing: `RECEIVED -> PROCESSING -> PROCESSED`. Failures retry with exponential backoff (up to 3 retries) before moving to `DEAD_LETTER` for manual replay. `RecoveryScheduler` sweeps stuck `PROCESSING` locks back to `RECEIVED` on startup and every 15 seconds.
- **Duplicates & validation:** `UNIQUE(event_id)` makes ingestion idempotent. Resent IDs return `200 OK` with `duplicate: true` and are skipped. Malformed payloads are rejected with `400 Bad Request`.
- **Out-of-order events:** Events older than `device.last_event_at` are flagged `is_out_of_order = true` and still evaluated against rules, without overwriting newer device readings.
- **Offline buffering & backpressure:** If the backend is unreachable or pending events hit `max-pending-events` (`2000`, returning `429` with `Retry-After: 5`), the simulator stores events in SQLite and replays them in batches after reconnecting while keeping the original `eventId` and timestamp.
- **Rules, incidents & cooldown:** Matching rules open incidents and fold repeat triggers into the active incident through `UNIQUE(active_dedup_key)`. Resolving clears that key, while `dedupWindowSeconds` suppresses rapid re-creation (`INCIDENT_COOLDOWN_SUPPRESSED`). Every rule check is saved in `rule_evaluations` so operators can trace why an incident did or did not open.
- **Notifications:** Production uses **simulated delivery** via the transactional outbox (`notification_logs`), written inside the same transaction as the incident. A scheduler simulates delivery in logs, retries outages with exponential backoff (capped at 120s), and moves exhausted entries to `DEAD_LETTER`. *(Note: SMTP email delivery is not included in this branch.)*

### Key API & WebSocket Endpoints
- **REST (`/api/v1`, includes `X-Trace-Id` header):**
  - Devices: `GET/POST /devices`, `GET /devices/{id}/overview`, `PUT/DELETE /devices/{id}`
  - Events: `POST /events`, `POST /events/batch`, `GET /events/{id}/evaluations`, `GET /events/failed`, `POST /events/{id}/retry`
  - Rules: `GET/POST /rules`, `PATCH /rules/{id}/toggle`, `POST /rules/simulate`
  - Incidents: `GET /incidents`, `GET /incidents/{id}/timeline`, `POST /incidents/{id}/acknowledge`, `POST /incidents/{id}/resolve`
  - Operations: `GET /health`, `GET /dashboard/summary`, `GET /sync?since=<ISO-8601>`, `GET /notifications`, `POST /notifications/{id}/retry`, `/ops/faults/*`
- **WebSocket (STOMP):** `/ws` (SockJS fallback: `/ws-sockjs`) publishing to `/topic/devices`, `/topic/events`, `/topic/incidents`, `/topic/activity`, and `/topic/metrics`.

---

## 9. Testing

- **Backend tests (`17/17` passing):**
  ```cmd
  cd backend
  mvn test
  ```
  Covers validation, duplicate handling, out-of-order events, `429` backpressure, retries/DLQ, stale-lock recovery, incident dedup and `dedupWindowSeconds` cooldown, simulated notification outbox/retry/DLQ, read-only rule simulation, and incident timelines.

- **Simulator tests (`3/3` passing):**
  ```cmd
  cd simulator
  python -m unittest -v test_simulator.py
  ```
  Covers SQLite persistence across restarts, ID/timestamp preservation on replay, and `429` buffering.

- **Frontend production build:**
  ```cmd
  cd frontend
  npm run build
  ```

**Deployment:** Hosted on **Vercel** (`frontend/vercel.json`), **Render** (`render.yaml`, `backend/Dockerfile`), and **TiDB Cloud Starter** (`fleetops_db` over TLS). For design trade-offs, full API schemas, monitoring thresholds, and scaling steps, see [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), [docs/API.md](docs/API.md), [docs/RELIABILITY.md](docs/RELIABILITY.md), and [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md).
