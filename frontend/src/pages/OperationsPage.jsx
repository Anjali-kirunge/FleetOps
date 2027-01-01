import React, { useEffect, useState } from 'react';
import { BellOff, BellRing, RefreshCw, RotateCcw, ServerCrash, Zap } from 'lucide-react';
import { api } from '../api/client';
import { StatusPill } from '../components/UiPrimitives';
import { formatDateTime } from '../utils/format';

export function OperationsPage({ devices, activities, onGlobalRefresh, notify }) {
  const [health, setHealth] = useState(null);
  const [faults, setFaults] = useState(null);
  const [failedEvents, setFailedEvents] = useState([]);
  const [notifications, setNotifications] = useState([]);
  const [busy, setBusy] = useState(false);

  async function loadAll() {
    try {
      const [h, f, fe, n] = await Promise.all([
        api.getHealth(),
        api.getFaults(),
        api.listFailedEvents(),
        api.listNotifications(50),
      ]);
      setHealth(h);
      setFaults(f);
      setFailedEvents(fe);
      setNotifications(n);
    } catch (err) {
      notify(err.message, 'error');
    }
  }

  useEffect(() => {
    loadAll();
    const timer = setInterval(loadAll, 6000);
    return () => clearInterval(timer);
  }, []);

  async function toggleNotificationGateway() {
    setBusy(true);
    try {
      const next = !(faults?.notificationServiceAvailable ?? true);
      await api.setNotificationAvailability(next);
      notify(next ? 'Notification gateway restored to UP' : 'Simulated 503 outage on notification gateway', next ? 'success' : 'warn');
      await loadAll();
      onGlobalRefresh();
    } catch (err) {
      notify(err.message, 'error');
    } finally {
      setBusy(false);
    }
  }

  async function injectEventFailures(count) {
    setBusy(true);
    try {
      await api.setEventFailures(count);
      notify(`Worker will fail next ${count} event processing attempt(s)`, 'warn');
      await loadAll();
    } catch (err) {
      notify(err.message, 'error');
    } finally {
      setBusy(false);
    }
  }

  async function runStaleRecovery() {
    setBusy(true);
    try {
      const res = await api.recoverStale();
      notify(`Stale-lock recovery sweep completed (${res.recovered} event(s) recovered)`, 'success');
      await loadAll();
    } catch (err) {
      notify(err.message, 'error');
    } finally {
      setBusy(false);
    }
  }

  async function runChaosScenario(kind) {
    setBusy(true);
    const deviceKey = devices[0]?.deviceKey || 'cold-room-01';
    try {
      if (kind === 'duplicate') {
        const eventId = `demo-dup-${Date.now()}`;
        const ev = {
          eventId,
          deviceKey,
          eventType: 'TEMPERATURE_READING',
          source: 'ops-chaos-panel',
          timestamp: new Date().toISOString(),
          payload: { temperature: 14.2, note: 'duplicate delivery test' },
        };
        const r1 = await api.ingestEvent(ev);
        const r2 = await api.ingestEvent(ev);
        notify(`1st: duplicate=${r1.duplicate} · 2nd: duplicate=${r2.duplicate} (same eventId ${eventId})`, 'success');
      } else if (kind === 'out_of_order') {
        const pastTs = new Date(Date.now() - 15 * 60 * 1000).toISOString();
        const r = await api.ingestEvent({
          eventId: `demo-ooo-${Date.now()}`,
          deviceKey,
          eventType: 'TEMPERATURE_READING',
          source: 'ops-chaos-panel',
          timestamp: pastTs,
          payload: { temperature: 2.0, note: 'late out-of-order replay' },
        });
        notify(`Out-of-order event accepted: outOfOrder=${r.outOfOrder}`, 'warn');
      } else if (kind === 'poison') {
        const r = await api.ingestEvent({
          eventId: `demo-poison-${Date.now()}`,
          deviceKey,
          eventType: 'ERROR_CODE',
          source: 'ops-chaos-panel',
          timestamp: new Date().toISOString(),
          payload: { simulateFailure: true, reason: 'UI poison-pill retry/DLQ test' },
        });
        notify(`Poison event accepted (${r.eventId}). Watch it retry & enter DEAD_LETTER.`, 'warn');
      } else if (kind === 'burst') {
        const events = Array.from({ length: 25 }, (_, i) => ({
          eventId: `demo-burst-${Date.now()}-${i}`,
          deviceKey: devices[i % Math.max(1, devices.length)]?.deviceKey || deviceKey,
          eventType: i % 4 === 0 ? 'TEMPERATURE_READING' : 'HEARTBEAT',
          source: 'ops-burst-panel',
          timestamp: new Date(Date.now() - (25 - i) * 1000).toISOString(),
          payload: i % 4 === 0 ? { temperature: 10.5 + (i % 6) } : { batteryPct: 80 - i },
        }));
        const res = await api.ingestBatch(events);
        notify(`Burst ingested: accepted=${res.accepted}, duplicates=${res.duplicates}, rejected=${res.rejected}`, 'success');
      } else if (kind === 'invalid') {
        await api.ingestEvent({ eventId: '', deviceKey: '', eventType: '', source: '', payload: {} });
      }
      await loadAll();
      onGlobalRefresh();
    } catch (err) {
      if (kind === 'invalid' && err.status === 400) {
        notify(`Validation rejected invalid payload as expected (HTTP 400: ${err.code})`, 'success');
      } else {
        notify(err.message, 'error');
      }
    } finally {
      setBusy(false);
    }
  }

  async function retryAllFailed() {
    try {
      const res = await api.retryAllFailedEvents();
      notify(`Re-queued ${res.requeued} failed/DLQ event(s)`, 'success');
      await loadAll();
      onGlobalRefresh();
    } catch (err) {
      notify(err.message, 'error');
    }
  }

  async function retryOneEvent(id) {
    try {
      await api.retryEvent(id);
      notify(`Re-queued event #${id}`, 'success');
      await loadAll();
    } catch (err) {
      notify(err.message, 'error');
    }
  }

  async function retryOneNotif(id) {
    try {
      const res = await api.retryNotification(id);
      notify(`Notification #${id} -> ${res.status}`, res.status === 'SENT' ? 'success' : 'warn');
      await loadAll();
    } catch (err) {
      notify(err.message, 'error');
    }
  }

  const queuePct = health ? Math.min(100, Math.round(((health.pendingQueueDepth + health.processingCount) / Math.max(1, health.maxPendingCapacity)) * 100)) : 0;

  return (
    <div>
      {/* Health Cards */}
      <div className="kpi-grid">
        <div className="card">
          <div className="kpi-label"><span>Backend Status</span><StatusPill status={health?.status || 'UNKNOWN'} /></div>
          <div className="kpi-value" style={{ fontSize: 20 }}>DB: {health?.database || '—'}</div>
          <div className="kpi-foot mono">worker: {health?.workerId || '—'}</div>
        </div>
        <div className="card">
          <div className="kpi-label"><span>Ingestion Queue Depth</span><span className="mono">{queuePct}%</span></div>
          <div className="kpi-value" style={{ fontSize: 20 }}>
            {(health?.pendingQueueDepth ?? 0) + (health?.processingCount ?? 0)}
            <span style={{ fontSize: 13, color: 'var(--text-muted)' }}> / {health?.maxPendingCapacity ?? 0}</span>
          </div>
          <div className="progress-track" style={{ marginTop: 6 }}>
            <div className="progress-fill" style={{ width: `${queuePct}%`, background: queuePct > 80 ? '#ef4444' : '#6366f1' }} />
          </div>
        </div>
        <div className="card">
          <div className="kpi-label"><span>Dead-Letter Events</span><StatusPill status={(health?.deadLetterCount ?? 0) > 0 ? 'DEAD_LETTER' : 'UP'} label={(health?.deadLetterCount ?? 0) > 0 ? 'ATTENTION' : 'CLEAN'} /></div>
          <div className="kpi-value" style={{ fontSize: 20 }}>{health?.deadLetterCount ?? 0}</div>
          <div className="kpi-foot">{failedEvents.length} failed/DLQ awaiting inspection</div>
        </div>
        <div className="card">
          <div className="kpi-label"><span>Notification Gateway</span><StatusPill status={health?.notificationServiceStatus || 'UNKNOWN'} /></div>
          <div className="kpi-value" style={{ fontSize: 20 }}>{health?.pendingNotifications ?? 0} <span style={{ fontSize: 13, color: 'var(--text-muted)' }}>pending</span></div>
          <div className="kpi-foot">{health?.failedNotifications ?? 0} retrying/dead-letter</div>
        </div>
      </div>

      {/* Fault Injection & Reliability Demo Panel */}
      <div className="card" style={{ marginBottom: 18 }}>
        <div className="card-header">
          <div>
            <h3 className="card-title">Reliability & Failure Scenario Lab</h3>
            <p className="card-subtitle">Live controls to test idempotency, retries, DLQ, out-of-order replay, notification outage recovery, and bursts</p>
          </div>
          <button className="btn btn-sm" onClick={loadAll}><RefreshCw size={12} /> Refresh</button>
        </div>

        <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8 }}>
          <button className={`btn ${faults?.notificationServiceAvailable ? 'btn-danger' : 'btn-success'}`} disabled={busy} onClick={toggleNotificationGateway}>
            {faults?.notificationServiceAvailable ? <BellOff size={13} /> : <BellRing size={13} />}
            {faults?.notificationServiceAvailable ? 'Simulate Notification 503 Outage' : 'Restore Notification Gateway'}
          </button>
          <button className="btn" disabled={busy} onClick={() => injectEventFailures(2)}>
            <ServerCrash size={13} /> Fail Next 2 Worker Attempts
            {faults?.injectNextEventFailuresRemaining > 0 && (
              <span className="pill red" style={{ padding: '0 6px' }}>{faults.injectNextEventFailuresRemaining}</span>
            )}
          </button>
          <button className="btn" disabled={busy} onClick={runStaleRecovery}>
            <RotateCcw size={13} /> Run Stale-Lock Recovery Sweep
          </button>
          <button className="btn" disabled={busy} onClick={() => runChaosScenario('duplicate')}>
            <Zap size={13} /> Test Duplicate Delivery
          </button>
          <button className="btn" disabled={busy} onClick={() => runChaosScenario('out_of_order')}>
            Test Out-of-Order Event
          </button>
          <button className="btn" disabled={busy} onClick={() => runChaosScenario('invalid')}>
            Test Invalid Payload (400)
          </button>
          <button className="btn" disabled={busy} onClick={() => runChaosScenario('poison')}>
            Test Poison Event → DLQ
          </button>
          <button className="btn btn-primary" disabled={busy} onClick={() => runChaosScenario('burst')}>
            Fire 25-Event Burst
          </button>
        </div>
      </div>

      {/* Failed / DLQ Events & Notification Outbox */}
      <div className="grid-even-2">
        <div className="card" style={{ padding: 0 }}>
          <div className="panel-header">
            <div>
              <h3 className="card-title">Event Failures & Dead-Letter Queue</h3>
              <p className="card-subtitle">Failed retries with exponential backoff & manual replay</p>
            </div>
            <button className="btn btn-sm" disabled={failedEvents.length === 0} onClick={retryAllFailed}>
              <RotateCcw size={12} /> Retry All
            </button>
          </div>
          {failedEvents.length === 0 ? (
            <div className="empty-state">Queue is clean — zero failed or dead-letter events.</div>
          ) : (
            <div className="table-wrap">
              <table className="data-table">
                <thead>
                  <tr>
                    <th>Event ID</th>
                    <th>Status</th>
                    <th>Retries</th>
                    <th>Last Error</th>
                    <th />
                  </tr>
                </thead>
                <tbody>
                  {failedEvents.map((e) => (
                    <tr key={e.id}>
                      <td className="mono" style={{ fontSize: 11 }}>{e.eventId}</td>
                      <td><StatusPill status={e.processingStatus} /></td>
                      <td className="mono">{e.retryCount}</td>
                      <td style={{ fontSize: 11.5, color: '#fca5a5', maxWidth: 200, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                        {e.lastError}
                      </td>
                      <td>
                        <button className="btn btn-sm" onClick={() => retryOneEvent(e.id)}>Retry</button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>

        <div className="card" style={{ padding: 0 }}>
          <div className="panel-header">
            <div>
              <h3 className="card-title">Notification Delivery Outbox</h3>
              <p className="card-subtitle">Transactional outbox guarantees alerts survive provider outages</p>
            </div>
          </div>
          {notifications.length === 0 ? (
            <div className="empty-state">No notifications dispatched yet.</div>
          ) : (
            <div className="table-wrap">
              <table className="data-table">
                <thead>
                  <tr>
                    <th>Incident</th>
                    <th>Status</th>
                    <th>Attempts</th>
                    <th>Updated</th>
                    <th />
                  </tr>
                </thead>
                <tbody>
                  {notifications.slice(0, 15).map((n) => (
                    <tr key={n.id}>
                      <td style={{ fontSize: 12 }}>
                        <span className="mono">#{n.incidentId}</span>
                        <div style={{ fontSize: 11, color: 'var(--text-muted)' }}>{n.recipient}</div>
                      </td>
                      <td><StatusPill status={n.status} /></td>
                      <td className="mono">{n.attemptCount}/{n.maxAttempts}</td>
                      <td className="mono" style={{ fontSize: 11, color: 'var(--text-muted)' }}>{formatDateTime(n.updatedAt)}</td>
                      <td>
                        {n.status !== 'SENT' && (
                          <button className="btn btn-sm" onClick={() => retryOneNotif(n.id)}>Retry</button>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>
      </div>

      {/* Activity Audit Feed */}
      <div className="card" style={{ padding: 0 }}>
        <div className="panel-header">
          <div>
            <h3 className="card-title">Operational Activity Audit Log</h3>
            <p className="card-subtitle">Real-time timeline of device, rule, incident, notification, and recovery events</p>
          </div>
        </div>
        <div className="table-wrap">
          <table className="data-table">
            <thead>
              <tr>
                <th>Time</th>
                <th>Entity</th>
                <th>Action</th>
                <th>Actor</th>
                <th>Summary</th>
              </tr>
            </thead>
            <tbody>
              {activities.slice(0, 40).map((a) => (
                <tr key={a.id}>
                  <td className="mono" style={{ fontSize: 11.5, color: 'var(--text-muted)', whiteSpace: 'nowrap' }}>{formatDateTime(a.createdAt)}</td>
                  <td><span className="pill">{a.entityType}</span></td>
                  <td className="mono" style={{ fontSize: 11.5 }}>{a.action}</td>
                  <td style={{ fontSize: 12, color: 'var(--text-secondary)' }}>{a.actor}</td>
                  <td style={{ fontSize: 12 }}>{a.summary}</td>
                </tr>
              ))}
              {activities.length === 0 && (
                <tr><td colSpan={5} className="empty-state">No activity logged yet.</td></tr>
              )}
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
}
