# FleetOps — Real-Time Device Operations Platform

FleetOps is a production-minded, fault-tolerant real-time IoT device monitoring, rule evaluation, and incident operations platform built for the Appscrip Forward Deployed Engineer assignment.

- **Frontend:** React 18 + Vite + Recharts + STOMP WebSocket (`@stomp/stompjs`)
- **Backend:** Java 21 + Spring Boot 3.5.3 (modular monolith)
- **Database:** MySQL 8 (strict relational DDL, unique constraints, composite indexes, transactions)
- **Real-Time:** STOMP WebSocket (`/ws` + SockJS fallback `/ws-sockjs`) with automatic REST gap recovery (`/api/v1/sync`)
- **Device Simulator:** Python 3.10+ (stdlib only) with durable SQLite offline buffering and reconnect replay

---

## Architecture Diagram

```mermaid
flowchart LR
    subgraph Devices["Python Device Simulator"]
        S1["5 Virtual Devices"]
        BUF["Durable SQLite Buffer\n(preserves eventId & timestamp)"]
        S1 -->|"Offline / 429"| BUF
        BUF -->|"Reconnect Batch Replay"| ING
    end

    subgraph Backend["Spring Boot Modular Monolith (Java 21)"]
        ING["EventController\nValidate + Idempotency + Backpressure"]
        DB[("MySQL 8\ndevices, device_events, monitoring_rules,\nincidents, incident_events, rule_evaluations,\nnotification_logs, activity_logs")]
        WK["EventProcessingWorker\nClaim + Retry + Backoff + DLQ"]
        REC["RecoveryScheduler\nStale PROCESSING Lock Recovery"]
        DHS["DeviceHealthScheduler\nOffline Detection + Offline Rules"]
        RULE["RuleEvaluationService\nTraceable Rule Decisions"]
        INC["IncidentService\nDB UNIQUE active_dedup_key"]
        NOTIF["NotificationRetryScheduler\nTransactional Outbox + Retry"]
        WS["STOMP Broker\n(/ws -> /topic/*)"]
        SYNC["Sync & Ops Controllers\n(/api/v1/sync, /health, /ops)"]

        ING -->|"202 Accepted (RECEIVED)"| DB
        WK --> DB
        WK --> RULE
        REC --> DB
        DHS --> DB
        DHS --> INC
        RULE --> DB
        RULE --> INC
        INC --> DB
        NOTIF --> DB
        WK --> WS
        INC --> WS
        DHS --> WS
        SYNC --> DB
    end

    subgraph Frontend["React + Vite Dashboard"]
        UI["Overview · Devices · Live Events\nIncidents · Rules · Operations"]
        STOMP["STOMP Client\nAuto-reconnect + REST Gap Sync"]
        UI <--> STOMP
    end

    S1 -->|"POST /api/v1/events"| ING
    WS -->|"Live Push"| STOMP
    STOMP -->|"Missed Updates"| SYNC
    UI -->|"REST CRUD / Actions"| SYNC
```

---

## Quick Start (Local Development)

### Prerequisites
- Java 21+ (compiled with `--release 21`, tested on JDK 25)
- Maven 3.9+
- MySQL 8.0 (or use Docker Compose, or `--spring.profiles.active=dev-h2` for instant zero-MySQL local evaluation)
- Node.js 20+ & npm 10+
- Python 3.10+

### 1. Start Database (MySQL 8)
Create a database or let Spring Boot auto-create it via `createDatabaseIfNotExist=true`:
```bash
# Default MySQL credentials (override via DB_HOST, DB_PORT, DB_NAME, DB_USER, DB_PASSWORD)
# Schema is automatically applied from backend/src/main/resources/schema.sql
```

### 2. Start Backend (Spring Boot)
```bash
cd backend
# Default MySQL 8 profile:
mvn spring-boot:run

# Optional instant H2 (MySQL compatibility mode) profile if MySQL isn't running locally:
mvn spring-boot:run -Dspring-boot.run.profiles=dev-h2
```
Backend runs at `http://localhost:8080`. Health check: `GET http://localhost:8080/api/v1/health`.

### 3. Start Frontend (React + Vite)
```bash
cd frontend
npm install
npm run dev
```
Dashboard opens at `http://localhost:5173` (proxies `/api` and `/ws` to `http://localhost:8080`).

### 4. Run Python Device Simulator
```bash
cd simulator

# Continuous multi-device telemetry:
python simulator.py --mode normal --interval 2

# Simulate temporary disconnection, local SQLite buffering & reconnect replay:
python simulator.py --mode disconnect

# High-volume event burst with duplicates & out-of-order timestamps:
python simulator.py --mode burst --burst-size 60

# Full chaos demo (duplicate, out-of-order, invalid 400, poison DLQ event, disconnect replay):
python simulator.py --mode chaos
```

---

## Running Automated Tests

### Backend (Unit + Integration + MockMvc)
```bash
cd backend
mvn test
```
Tests run against H2 in MySQL compatibility mode (`application-test.yml`) and verify:
- Full end-to-end flow: device registration → event ingestion → rule evaluation → incident → notification outbox → acknowledge → resolve
- Duplicate event idempotency (`200 OK`, zero double-processing)
- Incident deduplication & multi-event association
- Out-of-order replay detection (never regresses latest device telemetry)
- Processing failure retry, exponential backoff, `DEAD_LETTER` transition, and manual replay
- Stale `PROCESSING` lock recovery after simulated worker/backend restart
- Notification gateway 503 outage, retry recovery, and zero incident loss
- Bounded ingestion backpressure (`429 Too Many Requests` + `Retry-After`)
- Offline duration detection & automatic reconnection
- Rule evaluation trace explaining why an incident was or was not created
- HTTP validation (`400 Bad Request` with structured field errors)

### Python Simulator Tests
```bash
cd simulator
python -m unittest -v test_simulator.py
```

### Frontend Production Build
```bash
cd frontend
npm run build
```

---

## Documentation
- [API Reference](docs/API.md) — All REST endpoints, WebSocket STOMP topics, and sample payloads.
- [Reliability, Guarantees & Limitations](docs/RELIABILITY.md) — Delivery guarantees, failure-recovery strategies, assumptions, and known limitations.
- [Deployment Guide](docs/DEPLOYMENT.md) — Docker Compose, environment variables, and production hardening notes.
