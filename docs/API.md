# FleetOps API Reference

Base URL: `http://localhost:8080/api/v1`

Every HTTP response includes an `X-Trace-Id` header for log correlation. Validation and runtime errors follow a unified JSON structure:

```json
{
  "timestamp": "2027-01-01T07:30:00.123Z",
  "status": 400,
  "code": "VALIDATION_FAILED",
  "message": "Request validation failed",
  "path": "/api/v1/events",
  "traceId": "a1b2c3d4",
  "details": {
    "eventId": "eventId is required for idempotency"
  }
}
```

---

## Devices

| Method | Endpoint | Description |
|---|---|---|
| `GET` | `/devices?status=&q=` | List devices with optional status (`ONLINE`, `OFFLINE`, `UNKNOWN`) and search query |
| `GET` | `/devices/{id}` | Get device by ID |
| `GET` | `/devices/key/{deviceKey}` | Get device by unique key |
| `GET` | `/devices/{id}/overview` | Device metadata + recent events, incidents, and rule evaluation traces |
| `POST` | `/devices` | Register a new device (`201 Created`) |
| `PUT` | `/devices/{id}` | Update device details, status, or offline threshold |
| `DELETE` | `/devices/{id}` | Delete device and cascading telemetry |

## Event Ingestion & Monitoring

| Method | Endpoint | Description |
|---|---|---|
| `POST` | `/events` | Ingest a single event (`202 Accepted` new, `200 OK` duplicate, `400` invalid, `429` backpressure + `Retry-After`) |
| `POST` | `/events/batch` | High-volume burst ingestion returning `{total, accepted, duplicates, rejected, results, errors}` |
| `GET` | `/events?deviceKey=&eventType=&status=&outOfOrder=&page=&size=` | Search paginated event stream |
| `GET` | `/events/{id}` | Get single event record |
| `GET` | `/events/{id}/evaluations` | **Rule Evaluation Trace** explaining why an incident was or was not created |
| `GET` | `/events/failed` | List `FAILED` and `DEAD_LETTER` events |
| `POST` | `/events/{id}/retry` | Manually re-queue a single event to `RECEIVED` |
| `POST` | `/events/retry-all-failed` | Bulk re-queue all failed/DLQ events |

Sample `POST /api/v1/events`:
```json
{
  "eventId": "evt-cold-room-01-9f2a1c",
  "deviceKey": "cold-room-01",
  "eventType": "TEMPERATURE_READING",
  "source": "bay1-sensor-fw2.4",
  "timestamp": "2027-01-01T07:20:00.000Z",
  "payload": {
    "temperature": 12.8,
    "humidity": 61.5
  }
}
```

## Monitoring Rules

| Method | Endpoint | Description |
|---|---|---|
| `GET` | `/rules` | List all rules |
| `GET` | `/rules/{id}` | Get single rule |
| `POST` | `/rules` | Create rule (`TEMPERATURE_THRESHOLD`, `DEVICE_OFFLINE_DURATION`, `EVENT_TYPE_MATCH`) |
| `PUT` | `/rules/{id}` | Update rule |
| `PATCH` | `/rules/{id}/toggle` | Enable/disable rule (`{"enabled": true\|false}`) |
| `POST` | `/rules/simulate` | **Read-only What-if Simulator:** test a sample event against a rule (`MATCH`/`NO MATCH`, condition, actual value, expected severity & action, zero DB writes) |
| `DELETE` | `/rules/{id}` | Delete rule (detaches FK from historical incidents & evaluations so timelines remain intact) |

## Incidents

| Method | Endpoint | Description |
|---|---|---|
| `GET` | `/incidents?status=&severity=&deviceKey=&page=&size=` | Paginated incident list ordered by status, severity, last triggered |
| `GET` | `/incidents/{id}` | Full incident detail: metadata, `ruleSnapshot`, associated events, evaluation traces, notification logs, and chronological `timeline` |
| `GET` | `/incidents/{id}/timeline` | Chronological Incident Investigation Timeline built from real DB records |
| `POST` | `/incidents/{id}/acknowledge` | Transition `OPEN → ACKNOWLEDGED` (`{"actor":"...", "note":"..."}`) |
| `POST` | `/incidents/{id}/resolve` | Transition to `RESOLVED` and clear `active_dedup_key` |

## Dashboard, Sync, Health & Operations

| Method | Endpoint | Description |
|---|---|---|
| `GET` | `/dashboard/summary` | Real-time KPIs, severity breakdown, throughput buckets, top devices & rules |
| `GET` | `/sync?since=<ISO-8601>` | Recover missed devices, events, incidents, and activity after WebSocket disconnect |
| `GET` | `/health` | Backend health check (DB, worker, queue depth, DLQ, notification gateway) |
| `GET` | `/activity?limit=&entityType=` | Operational audit feed |
| `GET` | `/evaluations/recent?limit=` | Recent rule evaluation traces |
| `GET` | `/notifications?limit=` | Transactional notification outbox logs |
| `POST` | `/notifications/{id}/retry` | Retry a failed or dead-letter notification immediately |
| `GET` | `/ops/faults` | Inspect active fault-injection configuration |
| `POST` | `/ops/faults/notification` | Toggle simulated notification gateway availability (`{"available": false}`) |
| `POST` | `/ops/faults/event-failures` | Fail next N worker event processing attempts (`{"count": 2}`) |
| `POST` | `/ops/faults/delay` | Set artificial worker processing delay in ms |
| `POST` | `/ops/recover-stale` | Manually trigger stale `PROCESSING` lock recovery sweep |

---

## WebSocket (STOMP) Topics

- **Native STOMP endpoint:** `ws://localhost:8080/ws`
- **SockJS fallback endpoint:** `http://localhost:8080/ws-sockjs`

Subscribed topics:
- `/topic/devices` — device registration, status (`ONLINE`/`OFFLINE`), and telemetry updates
- `/topic/events` — event accepted, retried, processed, failed, and dead-lettered transitions
- `/topic/incidents` — incident created, deduplicated (triggerCount incremented), acknowledged, resolved
- `/topic/activity` — operational audit log entries
- `/topic/metrics` — live dashboard summary snapshots
