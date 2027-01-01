import React, { useEffect, useState } from 'react';
import {
  Activity,
  Bell,
  CheckCircle2,
  Clock,
  Eye,
  GitCommitHorizontal,
  RefreshCw,
  ShieldAlert,
  Sliders,
} from 'lucide-react';
import { api } from '../api/client';
import { Drawer, Modal, StatusPill } from '../components/UiPrimitives';
import { formatDateTime, prettyJson } from '../utils/format';

function CategoryIcon({ category }) {
  switch (category) {
    case 'EVENT':
      return <Activity size={9} />;
    case 'RULE_EVALUATION':
      return <Sliders size={9} />;
    case 'INCIDENT':
      return <ShieldAlert size={9} />;
    case 'NOTIFICATION':
      return <Bell size={9} />;
    case 'RESOLUTION':
      return <CheckCircle2 size={9} />;
    default:
      return <GitCommitHorizontal size={9} />;
  }
}

export function IncidentsPage({ incidents, onRefresh, notify, initialSelectedIncident, onClearInitialSelected }) {
  const [statusTab, setStatusTab] = useState('ALL');
  const [severityFilter, setSeverityFilter] = useState('');
  const [selected, setSelected] = useState(null);
  const [detail, setDetail] = useState(null);
  const [drawerTab, setDrawerTab] = useState('timeline');
  const [expandedPayloadId, setExpandedPayloadId] = useState(null);
  const [actionModal, setActionModal] = useState(null); // { type: 'ack'|'resolve', incident }
  const [actor, setActor] = useState('ops-engineer');
  const [note, setNote] = useState('');

  useEffect(() => {
    if (initialSelectedIncident) {
      openDetail(initialSelectedIncident);
      onClearInitialSelected?.();
    }
  }, [initialSelectedIncident]);

  const filtered = incidents.filter((i) => {
    if (statusTab !== 'ALL' && i.status !== statusTab) return false;
    if (severityFilter && i.severity !== severityFilter) return false;
    return true;
  });

  async function openDetail(incident) {
    setSelected(incident);
    setDetail(null);
    setDrawerTab('timeline');
    setExpandedPayloadId(null);
    try {
      const data = await api.getIncidentDetail(incident.id);
      setDetail(data);
    } catch (err) {
      notify(err.message, 'error');
    }
  }

  function openAction(type, incident, e) {
    e?.stopPropagation();
    setNote('');
    setActionModal({ type, incident });
  }

  async function submitAction(e) {
    e.preventDefault();
    if (!actionModal) return;
    const { type, incident } = actionModal;
    try {
      if (type === 'ack') {
        await api.acknowledgeIncident(incident.id, { actor, note });
        notify(`Acknowledged incident #${incident.id}`, 'success');
      } else {
        await api.resolveIncident(incident.id, { actor, note });
        notify(`Resolved incident #${incident.id}`, 'success');
      }
      setActionModal(null);
      onRefresh();
      if (selected?.id === incident.id) {
        const refreshed = await api.getIncidentDetail(incident.id);
        setDetail(refreshed);
        setSelected(refreshed.incident);
      }
    } catch (err) {
      notify(err.message, 'error');
    }
  }

  async function retryNotification(notifId) {
    try {
      const res = await api.retryNotification(notifId);
      notify(`Notification #${notifId} retry status: ${res.status}`, res.status === 'SENT' ? 'success' : 'warn');
      if (selected) {
        const refreshed = await api.getIncidentDetail(selected.id);
        setDetail(refreshed);
      }
    } catch (err) {
      notify(err.message, 'error');
    }
  }

  const ruleSnap = detail?.ruleSnapshot;
  const timeline = detail?.timeline || [];

  return (
    <div>
      <div className="toolbar">
        <div className="toolbar-group">
          <div className="tabs">
            {['ALL', 'OPEN', 'ACKNOWLEDGED', 'RESOLVED'].map((tab) => (
              <button
                key={tab}
                className={`tab-btn ${statusTab === tab ? 'active' : ''}`}
                onClick={() => setStatusTab(tab)}
              >
                {tab}
              </button>
            ))}
          </div>
          <select className="select" value={severityFilter} onChange={(e) => setSeverityFilter(e.target.value)}>
            <option value="">All severities</option>
            <option value="CRITICAL">CRITICAL</option>
            <option value="HIGH">HIGH</option>
            <option value="MEDIUM">MEDIUM</option>
            <option value="LOW">LOW</option>
          </select>
        </div>
        <button className="btn" onClick={onRefresh}>
          <RefreshCw size={13} /> Refresh
        </button>
      </div>

      <div className="card" style={{ padding: 0 }}>
        <div className="table-wrap">
          <table className="data-table">
            <thead>
              <tr>
                <th>ID</th>
                <th>Severity</th>
                <th>Incident Title / Rule</th>
                <th>Device</th>
                <th>Status</th>
                <th>Triggers</th>
                <th>Last Triggered</th>
                <th style={{ textAlign: 'right' }}>Actions</th>
              </tr>
            </thead>
            <tbody>
              {filtered.map((inc) => (
                <tr key={inc.id} className="clickable" onClick={() => openDetail(inc)}>
                  <td className="mono">#{inc.id}</td>
                  <td><StatusPill status={inc.severity} dot={false} /></td>
                  <td>
                    <div style={{ fontWeight: 500 }}>{inc.title}</div>
                    <div style={{ fontSize: 11.5, color: 'var(--text-muted)' }}>Rule: {inc.ruleName}</div>
                  </td>
                  <td className="mono" style={{ fontSize: 11.5 }}>{inc.deviceKey}</td>
                  <td><StatusPill status={inc.status} /></td>
                  <td className="mono">{inc.triggerCount}×</td>
                  <td className="mono" style={{ fontSize: 11.5, color: 'var(--text-secondary)' }}>{formatDateTime(inc.lastTriggeredAt)}</td>
                  <td style={{ textAlign: 'right' }}>
                    <div style={{ display: 'inline-flex', gap: 5 }}>
                      {inc.status === 'OPEN' && (
                        <button className="btn btn-sm" onClick={(e) => openAction('ack', inc, e)}>
                          <Eye size={12} /> Ack
                        </button>
                      )}
                      {inc.status !== 'RESOLVED' && (
                        <button className="btn btn-sm btn-success" onClick={(e) => openAction('resolve', inc, e)}>
                          <CheckCircle2 size={12} /> Resolve
                        </button>
                      )}
                    </div>
                  </td>
                </tr>
              ))}
              {filtered.length === 0 && (
                <tr>
                  <td colSpan={8} className="empty-state">
                    <ShieldAlert size={20} style={{ opacity: 0.45, marginBottom: 6 }} />
                    <div>No incidents in this view.</div>
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
      </div>

      {selected && (
        <Drawer
          title={`Incident #${selected.id}: ${selected.title}`}
          subtitle={`${selected.deviceKey} · Rule: ${selected.ruleName}`}
          onClose={() => setSelected(null)}
          footer={
            <>
              {(detail?.incident?.status || selected.status) === 'OPEN' && (
                <button className="btn" onClick={(e) => openAction('ack', detail?.incident || selected, e)}>
                  <Eye size={13} /> Acknowledge
                </button>
              )}
              {(detail?.incident?.status || selected.status) !== 'RESOLVED' && (
                <button className="btn btn-success" onClick={(e) => openAction('resolve', detail?.incident || selected, e)}>
                  <CheckCircle2 size={13} /> Resolve Incident
                </button>
              )}
            </>
          }
        >
          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', marginBottom: 14 }}>
            <StatusPill status={detail?.incident?.severity || selected.severity} dot={false} />
            <StatusPill status={detail?.incident?.status || selected.status} />
            <span className="pill accent">Triggers: {detail?.incident?.triggerCount ?? selected.triggerCount}×</span>
            <span className="pill">
              <Clock size={11} /> {timeline.length} timeline events
            </span>
          </div>

          <p style={{ color: 'var(--text-secondary)', fontSize: 12.5, marginTop: 0, marginBottom: 12 }}>
            {detail?.incident?.description || selected.description}
          </p>

          {/* Matched Rule Condition Snapshot */}
          {ruleSnap && (
            <div style={{ background: 'var(--bg-elevated)', border: '1px solid var(--border-subtle)', borderRadius: 9, padding: 12, marginBottom: 14, fontSize: 12 }}>
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 4 }}>
                <strong style={{ fontSize: 12 }}>Matched Rule: {ruleSnap.ruleName}</strong>
                {ruleSnap.ruleDeleted ? (
                  <span className="pill amber">Rule Deleted</span>
                ) : (
                  <span className={`pill ${ruleSnap.enabled ? 'green' : ''}`}>{ruleSnap.enabled ? 'Enabled' : 'Disabled'}</span>
                )}
              </div>
              <div className="mono" style={{ fontSize: 11.5, color: '#a5b4fc' }}>
                Condition: {ruleSnap.conditionSummary}
              </div>
              <div style={{ fontSize: 11, color: 'var(--text-muted)', marginTop: 4 }}>
                Scope: {ruleSnap.targetDeviceKey || ruleSnap.targetDeviceType || 'All devices'}
                {ruleSnap.thresholdValue != null ? ` · Threshold: ${ruleSnap.thresholdValue}` : ''}
              </div>
            </div>
          )}

          {/* Drawer Tabs */}
          <div className="tabs" style={{ marginBottom: 14 }}>
            <button className={`tab-btn ${drawerTab === 'timeline' ? 'active' : ''}`} onClick={() => setDrawerTab('timeline')}>
              Investigation Timeline ({timeline.length})
            </button>
            <button className={`tab-btn ${drawerTab === 'events' ? 'active' : ''}`} onClick={() => setDrawerTab('events')}>
              Events & Payloads ({detail?.events?.length ?? 0})
            </button>
            <button className={`tab-btn ${drawerTab === 'notifications' ? 'active' : ''}`} onClick={() => setDrawerTab('notifications')}>
              Notifications ({detail?.notifications?.length ?? 0})
            </button>
          </div>

          {!detail ? (
            <div className="empty-state" style={{ padding: 24 }}>Loading incident investigation records…</div>
          ) : drawerTab === 'timeline' ? (
            timeline.length === 0 ? (
              <div className="empty-state">No timeline entries recorded for this incident.</div>
            ) : (
              <div className="timeline">
                {timeline.map((item) => {
                  const m = item.metadata || {};
                  const hasPayload = Boolean(m.payloadJson);
                  const isExpanded = expandedPayloadId === item.id;
                  return (
                    <div key={item.id} className="timeline-item">
                      <span className={`timeline-dot ${item.category}`}>
                        <CategoryIcon category={item.category} />
                      </span>
                      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 8, marginBottom: 4 }}>
                        <div>
                          <div style={{ fontWeight: 600, fontSize: 12.5 }}>{item.title}</div>
                          <div className="mono" style={{ fontSize: 10.5, color: 'var(--text-muted)' }}>
                            {formatDateTime(item.timestamp)} · Actor: {item.actor}
                          </div>
                        </div>
                        <StatusPill status={item.status} dot={false} />
                      </div>
                      <div style={{ fontSize: 12, color: 'var(--text-secondary)', lineHeight: 1.45 }}>
                        {item.description}
                      </div>

                      <div className="timeline-meta-grid">
                        {m.eventId && <span className="meta-chip">event: {m.eventId}</span>}
                        {m.reading && <span className="meta-chip" style={{ color: '#38bdf8' }}>reading: {m.reading}</span>}
                        {m.actualValue && !m.reading && <span className="meta-chip" style={{ color: '#fbbf24' }}>actual: {m.actualValue}</span>}
                        {m.threshold != null && <span className="meta-chip">threshold: {m.threshold}</span>}
                        {m.outOfOrder && <span className="meta-chip" style={{ color: '#fbbf24' }}>OUT-OF-ORDER ({m.delaySeconds}s lag)</span>}
                        {m.retryCount > 0 && <span className="meta-chip" style={{ color: '#f87171' }}>retries: {m.retryCount}</span>}
                        {m.attemptCount != null && <span className="meta-chip">attempt: {m.attemptCount}/{m.maxAttempts}</span>}
                        {m.channel && <span className="meta-chip">{m.channel}</span>}
                        {m.resolutionNote && <span className="meta-chip" style={{ color: '#34d399' }}>note: {m.resolutionNote}</span>}
                      </div>

                      {m.lastError && (
                        <div style={{ fontSize: 11.5, color: '#fca5a5', marginTop: 6, background: 'rgba(239,68,68,0.08)', padding: '5px 8px', borderRadius: 5 }}>
                          Error: {m.lastError}
                        </div>
                      )}

                      {hasPayload && (
                        <div style={{ marginTop: 7 }}>
                          <button
                            className="btn btn-sm btn-ghost"
                            style={{ padding: '2px 6px', fontSize: 11 }}
                            onClick={() => setExpandedPayloadId(isExpanded ? null : item.id)}
                          >
                            {isExpanded ? 'Hide Payload JSON' : 'Inspect Payload JSON'}
                          </button>
                          {isExpanded && (
                            <pre className="code-block" style={{ marginTop: 5, padding: 8, fontSize: 11 }}>
                              {prettyJson(m.payloadJson)}
                            </pre>
                          )}
                        </div>
                      )}

                      {item.category === 'NOTIFICATION' && item.status !== 'SENT' && m.notificationId && (
                        <button className="btn btn-sm" style={{ marginTop: 7 }} onClick={() => retryNotification(m.notificationId)}>
                          Retry Notification
                        </button>
                      )}
                    </div>
                  );
                })}
              </div>
            )
          ) : drawerTab === 'events' ? (
            detail.events.length === 0 ? (
              <div className="empty-state" style={{ padding: 14 }}>Triggered by offline duration monitor (no direct event payload).</div>
            ) : (
              <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
                {detail.events.map((ev) => (
                  <div key={ev.eventDbId} style={{ background: 'var(--bg-elevated)', border: '1px solid var(--border-subtle)', borderRadius: 8, padding: 10 }}>
                    <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 4 }}>
                      <span className="mono" style={{ fontSize: 11.5, fontWeight: 600 }}>
                        {ev.eventId} · {ev.eventType}
                      </span>
                      <StatusPill status={ev.processingStatus} />
                    </div>
                    <div style={{ fontSize: 11, color: 'var(--text-muted)', marginBottom: 4 }}>
                      Device: {ev.deviceKey} · Source: {ev.source} · Event TS: {formatDateTime(ev.eventTimestamp)} · Retries: {ev.retryCount}
                      {ev.outOfOrder && <span className="pill amber" style={{ marginLeft: 6, padding: '0 6px', fontSize: 10 }}>OUT-OF-ORDER</span>}
                    </div>
                    <div style={{ fontSize: 11.5, color: '#fbbf24', marginBottom: 5 }}>{ev.associationReason}</div>
                    {ev.lastError && <div style={{ fontSize: 11.5, color: '#fca5a5', marginBottom: 5 }}>Last Error: {ev.lastError}</div>}
                    <pre className="code-block" style={{ padding: 6, fontSize: 11 }}>{prettyJson(ev.payloadJson)}</pre>
                  </div>
                ))}
              </div>
            )
          ) : detail.notifications.length === 0 ? (
            <div className="empty-state" style={{ padding: 12 }}>No notifications recorded.</div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
              {detail.notifications.map((n) => (
                <div key={n.id} style={{ background: 'var(--bg-elevated)', border: '1px solid var(--border-subtle)', borderRadius: 8, padding: 10, fontSize: 12 }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 4 }}>
                    <span className="mono">{n.channel} → {n.recipient}</span>
                    <StatusPill status={n.status} />
                  </div>
                  <div style={{ fontSize: 11.5, color: 'var(--text-muted)' }}>
                    Attempts: {n.attemptCount}/{n.maxAttempts}
                    {n.sentAt ? ` · Sent ${formatDateTime(n.sentAt)}` : ''}
                  </div>
                  {n.lastError && <div style={{ fontSize: 11.5, color: '#fca5a5', marginTop: 4 }}>{n.lastError}</div>}
                  {n.status !== 'SENT' && (
                    <button className="btn btn-sm" style={{ marginTop: 6 }} onClick={() => retryNotification(n.id)}>
                      Retry Notification
                    </button>
                  )}
                </div>
              ))}
            </div>
          )}
        </Drawer>
      )}

      {actionModal && (
        <Modal
          title={actionModal.type === 'ack' ? `Acknowledge Incident #${actionModal.incident.id}` : `Resolve Incident #${actionModal.incident.id}`}
          subtitle={actionModal.incident.title}
          onClose={() => setActionModal(null)}
          footer={
            <>
              <button className="btn" onClick={() => setActionModal(null)}>Cancel</button>
              <button
                className={`btn ${actionModal.type === 'ack' ? 'btn-primary' : 'btn-success'}`}
                form="incident-action-form"
                type="submit"
              >
                {actionModal.type === 'ack' ? 'Acknowledge' : 'Resolve'}
              </button>
            </>
          }
        >
          <form id="incident-action-form" className="form-grid" onSubmit={submitAction}>
            <div className="field full">
              <label>Operator Name / Handle</label>
              <input className="input" required value={actor} onChange={(e) => setActor(e.target.value)} />
            </div>
            <div className="field full">
              <label>{actionModal.type === 'ack' ? 'Acknowledgement Note (optional)' : 'Resolution Note'}</label>
              <textarea
                className="textarea"
                placeholder={actionModal.type === 'resolve' ? 'Describe root cause & remediation…' : 'Investigating issue…'}
                value={note}
                onChange={(e) => setNote(e.target.value)}
              />
            </div>
          </form>
        </Modal>
      )}
    </div>
  );
}
