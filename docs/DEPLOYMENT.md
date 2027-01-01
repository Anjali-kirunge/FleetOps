# FleetOps Deployment Guide

FleetOps is organized for independent cloud deployment across **Aiven (MySQL 8)**, **Render (Spring Boot backend)**, and **Vercel (React + Vite frontend)**, plus local Docker Compose.

---

## 1. Aiven MySQL Setup (`fleetops_db`)

1. Open your existing **Aiven MySQL 8** service in the Aiven Console.
2. Under **Databases**, create a separate database named **`fleetops_db`** (do **not** reuse `defaultdb` or another app's schema).
3. Copy the connection details (do not commit them to Git):
   - **Host** → `DB_HOST`
   - **Port** → `DB_PORT`
   - **User** → `DB_USER` (e.g., `avnadmin`)
   - **Password** → `DB_PASSWORD`
4. Keep **SSL required** (`DB_SSL_MODE=REQUIRED`). The backend `prod` profile connects using:
   ```text
   jdbc:mysql://${DB_HOST}:${DB_PORT}/${DB_NAME:fleetops_db}?sslMode=REQUIRED&useSSL=true&requireSSL=true&serverTimezone=UTC&connectTimeout=15000&socketTimeout=30000
   ```
5. On first boot, Spring Boot applies `backend/src/main/resources/schema.sql` automatically (`CREATE TABLE IF NOT EXISTS ...`) and validates every JPA mapping with `hibernate.ddl-auto: validate`.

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
| `DB_HOST` | `<your-aiven-host>` |
| `DB_PORT` | `<your-aiven-port>` |
| `DB_NAME` | `fleetops_db` |
| `DB_USER` | `<your-aiven-user>` |
| `DB_PASSWORD` | `<your-aiven-password>` |
| `DB_SSL_MODE` | `REQUIRED` |
| `CORS_ALLOWED_ORIGINS` | `https://<your-vercel-app>.vercel.app` (comma-separated for multiple) |
| `SEED_ENABLED` | `true` |
| `WORKER_ID` | `render-worker-1` |
| `DB_POOL_MAX` | `10` (optional; keeps connections low on hobby DB plans) |
| `DB_POOL_MIN` | `2` (optional) |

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

## Production Hardening Checklist
1. Never commit `.env` files, passwords, API keys, or SSL certificates.
2. Enforce TLS (`https://` / `wss://`) — provided by default on Render and Vercel.
3. Add device authentication (API keys / mTLS) and operator RBAC (JWT/OIDC) before exposing to untrusted public traffic.
4. Monitor `GET /api/v1/health`, `deadLetterCount`, and `pendingQueueDepth`.
5. Replace the in-memory STOMP broker with an external STOMP relay (RabbitMQ/ActiveMQ/Redis) before scaling Render to multiple replicas.
