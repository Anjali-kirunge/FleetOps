import React, { useState } from 'react';
import { Pause, Play, RefreshCw, RotateCcw, Search } from 'lucide-react';
import { api } from '../api/client';
import { Drawer, StatusPill } from '../components/UiPrimitives';
import { formatDateTime, prettyJson } from '../utils/format';

export function LiveEventsPage({ events, paused, onTogglePause, onRefresh, notify }) {
  const [deviceFilter, setDeviceFilter] = useState('');
  const [statusFilter, setStatusFilter] = useState('');
  const [oooOnly, setOooOnly] = useState(false);
  const [selectedEvent, setSelectedEvent] = useState(null);
  const [traces, setTraces] = useState([]);
  const [loadingTraces, setLoadingTraces] = useState(false);

  const filtered = events.filter((e) => {
    if (statusFilter && e.processingStatus !== statusFilter) return false;
    if (oooOnly && !e.outOfOrder) return false;
    if (deviceFilter.trim()) {
      const q = deviceFilter.toLowerCase();
      return (
        e.deviceKey.toLowerCase().includes(q) ||
        e.eventId.toLowerCase().includes(q) ||
        e.eventType.toLowerCase().includes(q)
      );
    }
    return true;
  });

  async function inspectEvent(event) {
    setSelectedEvent(event);
    setLoadingTraces(true);
    try {
      const data = await api.getEventEvaluations(event.id);
      setTraces(data);
    } catch (err) {
      notify(err.message, 'error');
    } finally {
      setLoadingTraces(false);
    }
  }

  async function handleRetry(eventId, e) {
    e?.stopPropagation();
    try {
      await api.retryEvent(eventId);
      notify('Event queued for reprocessing', 'success');
      onRefresh();
    } catch (err) {
      notify(err.message, 'error');
    }
  }

  return (
    <div>
      <div className="toolbar">
        <div className="toolbar-group">
          <div style={{ position: 'relative' }}>
            <Search size={14} style={{ position: 'absolute', left: 9, top: 8, color: 'var(--text-muted)' }} />
            <input
              className="input"
              style={{ paddingLeft: 30, width: 240 }}
              placeholder="Filter event ID, device, type…"
              value={deviceFilter}
              onChange={(e) => setDeviceFilter(e.target.value)}
            />
          </div>
          <select className="select" value={statusFilter} onChange={(e) => setStatusFilter(e.target.value)}>
            <option value="">All statuses</option>
            <option value="RECEIVED">RECEIVED</option>
            <option value="PROCESSING">PROCESSING</option>
            <option value="PROCESSED">PROCESSED</option>
            <option value="FAILED">FAILED</option>
            <option value="DEAD_LETTER">DEAD_LETTER</option>
          </select>
          <label className="pill" style={{ cursor: 'pointer' }}>
            <input type="checkbox" checked={oooOnly} onChange={(e) => setOooOnly(e.target.checked)} />
            Out-of-order only
          </label>
        </div>

        <div className="toolbar-group">
          <button className={`btn ${paused ? 'btn-success' : ''}`} onClick={onTogglePause}>
            {paused ? <Play size={13} /> : <Pause size={13} />}
            {paused ? 'Resume Stream' : 'Pause Stream'}
          </button>
          <button className="btn" onClick={onRefresh}>
            <RefreshCw size={13} /> Reload
          </button>
        </div>
      </div>

      <div className="card" style={{ padding: 0 }}>
        <div className="table-wrap">
          <table className="data-table">
            <thead>
              <tr>
                <th>Event ID</th>
                <th>Device</th>
                <th>Type</th>
                <th>Status</th>
                <th>Retries</th>
                <th>Event Timestamp</th>
                <th>Received At</th>
                <th style={{ textAlign: 'right' }}>Actions</th>
              </tr>
            </thead>
            <tbody>
              {filtered.map((ev) => (
                <tr key={ev.id} className="clickable" onClick={() => inspectEvent(ev)}>
                  <td className="mono" style={{ fontSize: 11.5 }}>{ev.eventId}</td>
                  <td className="mono">{ev.deviceKey}</td>
                  <td>
                    <span className="mono" style={{ fontSize: 11.5 }}>{ev.eventType}</span>
                    {ev.outOfOrder && (
                      <span className="pill amber" style={{ marginLeft: 6, padding: '1px 6px', fontSize: 10 }}>
                        OUT-OF-ORDER
                      </span>
                    )}
                  </td>
                  <td><StatusPill status={ev.processingStatus} /></td>
                  <td className="mono">{ev.retryCount}</td>
                  <td className="mono" style={{ fontSize: 11.5, color: 'var(--text-secondary)' }}>{formatDateTime(ev.eventTimestamp)}</td>
                  <td className="mono" style={{ fontSize: 11.5, color: 'var(--text-muted)' }}>{formatDateTime(ev.receivedAt)}</td>
                  <td style={{ textAlign: 'right' }}>
                    {(ev.processingStatus === 'FAILED' || ev.processingStatus === 'DEAD_LETTER') ? (
                      <button className="btn btn-sm" onClick={(e) => handleRetry(ev.id, e)}>
                        <RotateCcw size={12} /> Retry
                      </button>
                    ) : (
                      <button className="btn btn-sm btn-ghost" onClick={(e) => { e.stopPropagation(); inspectEvent(ev); }}>
                        Trace
                      </button>
                    )}
                  </td>
                </tr>
              ))}
              {filtered.length === 0 && (
                <tr>
                  <td colSpan={8} className="empty-state">No events match your current filters.</td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
      </div>

      {selectedEvent && (
        <Drawer
          title={`Event ${selectedEvent.eventId}`}
          subtitle={`${selectedEvent.deviceKey} · ${selectedEvent.eventType} · source: ${selectedEvent.source}`}
          onClose={() => setSelectedEvent(null)}
        >
          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', marginBottom: 14 }}>
            <StatusPill status={selectedEvent.processingStatus} />
            {selectedEvent.outOfOrder && <span className="pill amber">OUT-OF-ORDER REPLAY</span>}
            {selectedEvent.workerId && <span className="pill">worker: {selectedEvent.workerId}</span>}
            <span className="pill">retries: {selectedEvent.retryCount}</span>
          </div>

          {selectedEvent.lastError && (
            <div className="banner danger" style={{ marginBottom: 14 }}>
              <span><strong>Last Error:</strong> {selectedEvent.lastError}</span>
              <button className="btn btn-sm" onClick={(e) => handleRetry(selectedEvent.id, e)}>Retry Now</button>
            </div>
          )}

          <h4 className="card-title" style={{ marginBottom: 6 }}>Payload JSON</h4>
          <pre className="code-block" style={{ marginBottom: 18 }}>{prettyJson(selectedEvent.payloadJson)}</pre>

          <h4 className="card-title" style={{ marginBottom: 8 }}>Rule Evaluation Trace (Why incident was / was not created)</h4>
          {loadingTraces ? (
            <div className="empty-state" style={{ padding: 16 }}>Loading evaluation trace…</div>
          ) : traces.length === 0 ? (
            <div className="empty-state" style={{ padding: 16 }}>
              Event has not completed rule evaluation yet (status: {selectedEvent.processingStatus}).
            </div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
              {traces.map((t) => (
                <div key={t.id} style={{ background: 'var(--bg-elevated)', border: '1px solid var(--border-subtle)', borderRadius: 8, padding: 12 }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 4 }}>
                    <strong style={{ fontSize: 12.5 }}>{t.ruleName}</strong>
                    <span className={`pill ${t.actionTaken === 'INCIDENT_CREATED' ? 'red' : t.actionTaken === 'INCIDENT_DEDUPLICATED' ? 'amber' : ''}`}>
                      {t.actionTaken}
                    </span>
                  </div>
                  <div style={{ fontSize: 12, color: 'var(--text-secondary)' }}>{t.reason}</div>
                  {t.incidentId && (
                    <div className="mono" style={{ fontSize: 11, color: '#a5b4fc', marginTop: 4 }}>
                      Linked Incident: #{t.incidentId}
                    </div>
                  )}
                </div>
              ))}
            </div>
          )}
        </Drawer>
      )}
    </div>
  );
}
