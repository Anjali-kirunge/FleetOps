# FleetOps Deployment Guide

FleetOps is organized for independent cloud deployment across **TiDB Cloud Starter (MySQL-compatible v8.5.3)**, **Render (Spring Boot backend)**, and **Vercel (React + Vite frontend)**, plus local Docker Compose.

---

## 1. TiDB Cloud Starter Setup (`fleetops-db` / `fleetops_db`)

1. Open your **TiDB Cloud Starter** instance **`fleetops-db`** (`v8.5.3`, AWS Singapore `ap-southeast-1`) in the TiDB Cloud Console.
2. Click **Connect** → choose **General / MySQL / JDBC** to view your connection details (do **not** commit them to Git):
   - **Host** → `DB_HOST` (e.g., `gateway01.<region>.prod.aws.tidbcloud.com`)
   - **Port** → `DB_PORT` (`4000`)
   - **Database** → `DB_NAME` (`fleetops_db` — auto-created on first boot via `createDatabaseIfNotExist=true`, or create it in the TiDB SQL Editor)
   - **Username** → `DB_USER` (format: `<prefix>.root`)
   - **Password** → `DB_PASSWORD` (generated in the Connect modal)
3. TLS 1.2/1.3 is required on TiDB Cloud Starter (`DB_SSL_MODE=VERIFY_IDENTITY`). The backend `prod` profile validates the TiDB certificate against the JVM's default CA truststore (`eclipse-temurin:21-jre-alpine` includes the root CAs):
   ```text
   jdbc:mysql://${DB_HOST}:${DB_PORT:4000}/${DB_NAME:fleetops_db}?createDatabaseIfNotExist=${DB_CREATE_IF_NOT_EXISTS:true}&sslMode=${DB_SSL_MODE:VERIFY_IDENTITY}&enabledTLSProtocols=TLSv1.2,TLSv1.3&serverTimezone=UTC&connectTimeout=15000&socketTimeout=30000
   ```
4. On first boot, Spring Boot runs `backend/src/main/resources/schema.sql` (`CREATE TABLE IF NOT EXISTS ...`) and validates every JPA mapping with `hibernate.ddl-auto: validate`.

---

## 2. Render Backend Deployment (`backend/`)

You can either use the root Blueprint [`render.yaml`](../render.yaml) or create a Web Service manually in Render:

- **Repository:** `https://github.com/Anjali-kirunge/FleetOps.git`
- **Branch:** `main`
- **Root Directory:** `backend`
- **Runtime:** `Docker` (uses `backend/Dockerfile` with Java 21 multi-stage build + non-root user + `HEALTHCHECK`)
- **Health Check Path:** `/api/v1/health`

### Required Render Environment Variables

| Variable | Value |
|---|---|
| `SPRING_PROFILES_ACTIVE` | `prod` |
| `DB_HOST` | `<host from TiDB Connect modal>` |
| `DB_PORT` | `4000` |
| `DB_NAME` | `fleetops_db` |
| `DB_USER` | `<username from TiDB Connect modal>` |
| `DB_PASSWORD` | `<password from TiDB Connect modal>` |
| `DB_SSL_MODE` | `VERIFY_IDENTITY` |
| `DB_CREATE_IF_NOT_EXISTS` | `true` |
| `CORS_ALLOWED_ORIGINS` | `https://<your-vercel-app>.vercel.app` (comma-separated for multiple) |
| `SEED_ENABLED` | `true` |
| `WORKER_ID` | `render-worker-1` |
| `DB_POOL_MAX` | `10` (optional) |
| `DB_POOL_MIN` | `2` (optional) |
| `NOTIFICATION_MODE` | `simulated` (keeps simulated transactional outbox, retry/backoff, and DLQ — no SMTP/webhook credentials required) |

---

## 3. Vercel Frontend Deployment (`frontend/`)

1. Import `https://github.com/Anjali-kirunge/FleetOps.git` in Vercel.
2. **Root Directory:** `frontend`
3. **Framework Preset:** `Vite`
4. **Build Command:** `npm run build`
5. **Output Directory:** `dist`
6. SPA routing and caching headers are pre-configured in [`frontend/vercel.json`](../frontend/vercel.json).

### Required Vercel Environment Variables

| Variable | Value |
|---|---|
| `VITE_API_URL` | `https://<your-render-service>.onrender.com` (without trailing `/api/v1`; client appends it automatically) |
| `VITE_WS_URL` | *(Optional)* `wss://<your-render-service>.onrender.com/ws` (derived automatically from `VITE_API_URL` if omitted) |

> After Vercel assigns your production URL, update `CORS_ALLOWED_ORIGINS` on Render to include that exact `https://...vercel.app` origin (and redeploy Render if needed).

---

## 4. Python Device Simulator (Local / External Client)

Point the simulator at your deployed Render backend (no external pip dependencies required):

```bash
cd simulator
python simulator.py --url https://<your-render-service>.onrender.com --mode normal --interval 2.5
```

---

## 5. Local Development & Docker Compose

```bash
docker compose up --build -d
```

- Frontend: `http://localhost:5173`
- Backend API: `http://localhost:8080/api/v1`
- Health Check: `http://localhost:8080/api/v1/health`
- MySQL 8: `localhost:3306` (`fleetops` database)

For local non-Docker MySQL runs, copy `backend/.env.example` to set `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD`, and `DB_SSL_MODE=DISABLED` (or pass `--spring.profiles.active=dev-h2` for in-memory H2).

---

## 6. Monitoring, Alerting & Observability

### Key Signals to Monitor
- **Service & DB Health:** Poll `GET /api/v1/health` every 30s (expects HTTP `200`, `status: UP`, `database: UP`).
- **Queue Saturation:** Track `pendingQueueDepth / maxPendingCapacity` and `processingCount` from `/api/v1/health` (and the Operations dashboard).
- **Failure Queues:** Track `deadLetterCount` (event DLQ) and `failedNotifications` (notification outbox failures).
- **Structured Logs:** Correlate requests across services via the `X-Trace-Id` response header and MDC `[req=<traceId>]` log field; forward stdout/stderr from Render to a log aggregator (Better Stack, Datadog, or Grafana Loki).

### Recommended Alerting Thresholds

| Condition | Severity | Action |
|---|---|---|
| `/api/v1/health` returns non-200 or `database: DOWN` for > 2 min | **Critical** | Page on-call; check TiDB Cloud status & Hikari pool connectivity |
| `pendingQueueDepth` > 75% of `maxPendingCapacity` for > 5 min | **High** | Scale workers / increase processing batch size or investigate slow rule evaluations |
| `deadLetterCount` > 0 (increasing) | **High** | Inspect `GET /api/v1/events/failed` for poison payloads or schema regressions; replay after fix |
| `failedNotifications` > 0 or `notificationServiceStatus: UNAVAILABLE` | **Medium** | Inspect notification outbox logs and fault-injection state; outbox keeps retrying with exponential backoff |
| `HTTP 429` ingestion spike | **High** | Backpressure is active; ensure devices buffer locally and scale ingestion/worker capacity |

---

## 7. Horizontal Scaling Roadmap (Real Client Production)

1. **Stage 1 — Current Production (up to ~1k devices / ~100–300 evt/s):**
   - Single Spring Boot Docker service on Render (paid always-on plan to eliminate free-tier cold starts) + TiDB Cloud Starter + Vercel CDN.
   - Add a `retention` job to archive or purge `device_events` and `rule_evaluations` older than 30–90 days.
2. **Stage 2 — Multi-Replica Backend (~1k–10k devices):**
   - Run **2+ stateless API/worker replicas** behind Render's load balancer with unique `WORKER_ID` per instance.
   - Update `EventProcessingWorker` row claiming to `SELECT ... FOR UPDATE SKIP LOCKED` (supported by MySQL 8 and TiDB) to avoid lock contention across workers.
   - Replace Spring's in-memory STOMP broker with an external **RabbitMQ/ActiveMQ STOMP relay** or **Redis pub/sub fan-out** so WebSocket clients on any replica receive every event.
   - Pin HikariCP pool size per replica (`max_pool * replicas < DB connection limit`).
3. **Stage 3 — High-Throughput Streaming (>10k devices / >5k evt/s):**
   - Introduce **Apache Kafka** (or Redpanda / AWS Kinesis) between the ingestion API and worker fleet, partitioned by `deviceKey` to preserve per-device ordering while scaling consumers independently.
   - Consider MQTT broker ingestion (EMQX/AWS IoT Core) bridging into Kafka for constrained edge devices.
   - Add **TiDB Dedicated** (or MySQL read replicas) to offload dashboard/analytics queries from the hot ingestion path.

---

## Production Hardening Checklist
1. Never commit `.env` files, passwords, API keys, or SSL certificates.
2. Enforce TLS (`https://` / `wss://`) — provided by default on Render and Vercel.
3. Add device authentication (API keys / mTLS) and operator RBAC (JWT/OIDC) before exposing to untrusted public traffic.
4. Keep `NOTIFICATION_MODE=simulated` unless a production notification transport is explicitly introduced later, and monitor outbox/DLQ counters.
5. Upgrade from Render Free tier to an always-on instance before SLA-backed client traffic to avoid cold starts.
