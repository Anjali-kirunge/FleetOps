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

- **Device Monitoring:** Register, update, search, and delete devices while tracking `ONLINE`, `OFFLINE`, and `UNKNOWN` states.
- **Live Events:** Stream incoming telemetry in real time over WebSocket with pause/resume, filters, and JSON payload inspection.
- **Monitoring Rules:** Create, edit, enable/disable, and delete rules for temperature thresholds, offline duration, and specific event types.
- **Incident Management:** Automatically create incidents when rules match, prevent duplicate active incidents, and transition through `OPEN`, `ACKNOWLEDGED`, and `RESOLVED`.
- **Incident Investigation Timeline:** Inspect a chronological history built from real database records—device readings, delayed arrivals, rule evaluations, notification delivery/failures, acknowledgements, and resolutions.
- **Rule Testing (What-if Simulator):** Test any rule against a sample event to preview `MATCH` or `NO MATCH`, severity, and expected action with zero database changes.
- **Retries & Dead-Letter Queue (DLQ):** Failed events retry with exponential backoff before moving to the DLQ for inspection and manual replay.
- **Operational Monitoring:** View system health, queue depth, notification delivery outbox, activity audit log, and built-in failure scenario controls.

---

## 4. Technology Stack

- **Backend:** Java 21, Spring Boot 3.5, Spring Data JPA, WebSocket (STOMP)
- **Frontend:** React 18, Vite, Recharts
- **Database:** MySQL 8 / TiDB Cloud (TLS)
- **Device Simulator:** Python 3.10+ (standard library) and SQLite (local offline buffer)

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
     *Demonstrates:* Devices buffering events locally in SQLite while offline, then reconnecting and replaying them with their original event IDs and timestamps.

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

### Run Backend
```cmd
cd backend
mvn spring-boot:run -Dspring-boot.run.profiles=dev-h2
```
*(For MySQL 8 or TiDB Cloud, copy `backend/.env.example` to `backend/.env`, set your own values, and run with the `mysql` or `prod` profile.)*

Backend runs at `http://localhost:8080`.

### Run Frontend
```cmd
cd frontend
npm install
npm run dev
```
Dashboard runs at `http://localhost:5173`.

### Run Simulator Locally
```cmd
cd simulator
python simulator.py --url http://localhost:8080 --mode normal --interval 2.5
```

---

## 8. Architecture and Reliability

```text
Python Simulator (SQLite buffer)
        │  REST / Batch API
        ▼
Spring Boot Backend (Java 21) ──► MySQL 8 / TiDB Cloud
  • Idempotent ingestion          (devices, events, rules, incidents,
  • Async worker + retries + DLQ   incident_events, rule_evaluations,
  • Offline health monitor         notification_logs, activity_logs)
  • Rule evaluation & dedup
  • Transactional notification outbox
        │  STOMP WebSocket + REST /sync
        ▼
React + Vite Dashboard
```

- **Event Processing:** Incoming events are saved with status `RECEIVED` and processed asynchronously (`RECEIVED` → `PROCESSING` → `PROCESSED`, or `FAILED` → `DEAD_LETTER`). Stuck `PROCESSING` records are recovered automatically on startup and periodically.
- **Duplicate Handling:** Each event has a unique `event_id`. Re-sent events return `200 OK` with `duplicate: true` and are never double-processed.
- **Delayed / Out-of-Order Events:** Events older than a device's latest timestamp are flagged as `out-of-order` and evaluated without overwriting newer device readings.
- **Offline Buffering, Reconnection & Replay:** When disconnected (or throttled with `429`), the Python simulator saves events to a local SQLite database and replays them in batches upon reconnection with their original IDs and timestamps intact.
- **Incident Detection & Deduplication:** Rules automatically open incidents when matched and associate repeated matching events with the same active incident instead of creating duplicates. Resolving an incident clears the active deduplication key so future breaches open a new incident.

---

## 9. Testing

- **Backend unit, integration, and API tests:**
  ```cmd
  cd backend
  mvn test
  ```
- **Python simulator unit tests:**
  ```cmd
  cd simulator
  python -m unittest -v test_simulator.py
  ```
- **Frontend production build check:**
  ```cmd
  cd frontend
  npm run build
  ```

For deeper reference, see [docs/API.md](docs/API.md), [docs/RELIABILITY.md](docs/RELIABILITY.md), and [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md).
