import React from 'react';
import {
  ResponsiveContainer,
  AreaChart,
  Area,
  BarChart,
  Bar,
  XAxis,
  YAxis,
  CartesianGrid,
  Tooltip,
  Cell,
} from 'recharts';
import { Activity, AlertTriangle, Cpu, ShieldAlert, ArrowRight, Radio } from 'lucide-react';
import { StatusPill } from '../components/UiPrimitives';
import { formatRelative, formatTime } from '../utils/format';

const SEVERITY_COLORS = {
  CRITICAL: '#ef4444',
  HIGH: '#f59e0b',
  MEDIUM: '#06b6d4',
  LOW: '#6366f1',
};

const tooltipStyle = {
  backgroundColor: '#111319',
  border: '1px solid #2b3242',
  borderRadius: '8px',
  fontSize: '12px',
  color: '#eef0f4',
};

export function OverviewPage({ summary, devices, events, incidents, activities, onNavigate, onSelectDevice, onSelectIncident }) {
  const s = summary || {};
  const severityData = Object.entries(s.activeIncidentsBySeverity || {}).map(([name, value]) => ({
    name,
    value,
    color: SEVERITY_COLORS[name] || '#6366f1',
  }));
  const throughputData = s.recentThroughput || [];

  return (
    <div>
      {!s.notificationServiceAvailable && summary && (
        <div className="banner danger">
          <span>
            <strong>Notification Gateway Unavailable:</strong> Outbound notifications are queued in the transactional outbox and retrying with exponential backoff. Incidents remain unaffected.
          </span>
          <button className="btn btn-sm" onClick={() => onNavigate('operations')}>
            Inspect Outbox
          </button>
        </div>
      )}

      {(s.deadLetterEvents > 0 || s.failedEvents > 0) && (
        <div className="banner warn">
          <span>
            <strong>Event Processing Failures Detected:</strong> {s.failedEvents} retrying · {s.deadLetterEvents} in Dead-Letter Queue.
          </span>
          <button className="btn btn-sm" onClick={() => onNavigate('operations')}>
            Inspect & Replay
          </button>
        </div>
      )}

      {/* KPI Row */}
      <div className="kpi-grid">
        <div className="card">
          <div className="kpi-label">
            <span>Devices Online</span>
            <Cpu size={15} color="#10b981" />
          </div>
          <div className="kpi-value">
            {s.onlineDevices ?? 0}
            <span style={{ fontSize: 15, color: 'var(--text-muted)', fontWeight: 500 }}> / {s.totalDevices ?? 0}</span>
          </div>
          <div className="kpi-foot">
            <span style={{ color: s.offlineDevices > 0 ? '#f87171' : 'var(--text-muted)' }}>
              {s.offlineDevices ?? 0} offline
            </span>
            <span>·</span>
            <span>{s.unknownDevices ?? 0} awaiting heartbeat</span>
          </div>
        </div>

        <div className="card">
          <div className="kpi-label">
            <span>Active Incidents</span>
            <ShieldAlert size={15} color={s.criticalActiveIncidents > 0 ? '#ef4444' : '#f59e0b'} />
          </div>
          <div className="kpi-value">{s.activeIncidents ?? 0}</div>
          <div className="kpi-foot">
            <span style={{ color: s.openIncidents > 0 ? '#f87171' : 'var(--text-muted)' }}>
              {s.openIncidents ?? 0} open
            </span>
            <span>·</span>
            <span>{s.acknowledgedIncidents ?? 0} ack</span>
            <span>·</span>
            <span>{s.resolvedIncidents ?? 0} resolved</span>
          </div>
        </div>

        <div className="card">
          <div className="kpi-label">
            <span>Events Processed</span>
            <Activity size={15} color="#6366f1" />
          </div>
          <div className="kpi-value">{s.processedEvents ?? 0}</div>
          <div className="kpi-foot">
            <span>{(s.pendingEvents ?? 0) + (s.processingEvents ?? 0)} pending</span>
            <span>·</span>
            <span style={{ color: s.outOfOrderEvents > 0 ? '#fbbf24' : 'var(--text-muted)' }}>
              {s.outOfOrderEvents ?? 0} out-of-order
            </span>
          </div>
        </div>

        <div className="card">
          <div className="kpi-label">
            <span>Reliability & Alerts</span>
            <AlertTriangle size={15} color={s.deadLetterEvents > 0 ? '#ef4444' : '#06b6d4'} />
          </div>
          <div className="kpi-value">{s.enabledRules ?? 0}<span style={{ fontSize: 13, color: 'var(--text-muted)', fontWeight: 500 }}> rules active</span></div>
          <div className="kpi-foot">
            <span>{s.sentNotifications ?? 0} sent</span>
            <span>·</span>
            <span style={{ color: s.failedNotifications > 0 ? '#f87171' : 'var(--text-muted)' }}>
              {s.failedNotifications ?? 0} failed notif
            </span>
          </div>
        </div>
      </div>

      {/* Charts */}
      <div className="grid-2">
        <div className="card">
          <div className="card-header">
            <div>
              <h3 className="card-title">Event Throughput (Last 12m UTC)</h3>
              <p className="card-subtitle">Live processed, pending, and failed ingestion counts</p>
            </div>
            <span className="pill green"><span className="dot" />Real-time</span>
          </div>
          <div style={{ width: '100%', height: 220 }}>
            <ResponsiveContainer>
              <AreaChart data={throughputData} margin={{ top: 6, right: 8, left: -20, bottom: 0 }}>
                <defs>
                  <linearGradient id="gradProc" x1="0" y1="0" x2="0" y2="1">
                    <stop offset="5%" stopColor="#6366f1" stopOpacity={0.35} />
                    <stop offset="95%" stopColor="#6366f1" stopOpacity={0} />
                  </linearGradient>
                  <linearGradient id="gradFail" x1="0" y1="0" x2="0" y2="1">
                    <stop offset="5%" stopColor="#ef4444" stopOpacity={0.35} />
                    <stop offset="95%" stopColor="#ef4444" stopOpacity={0} />
                  </linearGradient>
                </defs>
                <CartesianGrid stroke="#1f2430" strokeDasharray="3 3" vertical={false} />
                <XAxis dataKey="label" stroke="#667085" fontSize={11} tickLine={false} />
                <YAxis stroke="#667085" fontSize={11} tickLine={false} allowDecimals={false} />
                <Tooltip contentStyle={tooltipStyle} />
                <Area type="monotone" dataKey="processed" name="Processed" stroke="#6366f1" strokeWidth={2} fill="url(#gradProc)" isAnimationActive={false} />
                <Area type="monotone" dataKey="pending" name="Pending" stroke="#f59e0b" strokeWidth={1.5} fill="none" isAnimationActive={false} />
                <Area type="monotone" dataKey="failed" name="Failed/DLQ" stroke="#ef4444" strokeWidth={1.5} fill="url(#gradFail)" isAnimationActive={false} />
              </AreaChart>
            </ResponsiveContainer>
          </div>
        </div>

        <div className="card">
          <div className="card-header">
            <div>
              <h3 className="card-title">Active Incidents by Severity</h3>
              <p className="card-subtitle">OPEN + ACKNOWLEDGED breakdown</p>
            </div>
            <button className="btn btn-ghost btn-sm" onClick={() => onNavigate('incidents')}>
              View all <ArrowRight size={13} />
            </button>
          </div>
          <div style={{ width: '100%', height: 220 }}>
            <ResponsiveContainer>
              <BarChart data={severityData} margin={{ top: 6, right: 8, left: -20, bottom: 0 }}>
                <CartesianGrid stroke="#1f2430" strokeDasharray="3 3" vertical={false} />
                <XAxis dataKey="name" stroke="#667085" fontSize={11} tickLine={false} />
                <YAxis stroke="#667085" fontSize={11} tickLine={false} allowDecimals={false} />
                <Tooltip contentStyle={tooltipStyle} cursor={{ fill: 'rgba(255,255,255,0.03)' }} />
                <Bar dataKey="value" name="Active Incidents" radius={[5, 5, 0, 0]} maxBarSize={44} isAnimationActive={false}>
                  {severityData.map((entry) => (
                    <Cell key={entry.name} fill={entry.color} />
                  ))}
                </Bar>
              </BarChart>
            </ResponsiveContainer>
          </div>
        </div>
      </div>

      {/* Device Fleet Matrix */}
      <div className="card" style={{ marginBottom: 18 }}>
        <div className="card-header">
          <div>
            <h3 className="card-title">Live Fleet Status</h3>
            <p className="card-subtitle">Click any device to inspect telemetry, incidents, and rule traces</p>
          </div>
          <button className="btn btn-ghost btn-sm" onClick={() => onNavigate('devices')}>
            Manage devices <ArrowRight size={13} />
          </button>
        </div>
        {devices.length === 0 ? (
          <div className="empty-state">No devices registered yet.</div>
        ) : (
          <div className="device-grid">
            {devices.map((d) => (
              <div key={d.id} className="device-tile" onClick={() => onSelectDevice(d)}>
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 6 }}>
                  <span className="mono" style={{ fontSize: 12, fontWeight: 600 }}>{d.deviceKey}</span>
                  <StatusPill status={d.status} />
                </div>
                <div style={{ fontSize: 12.5, color: 'var(--text-primary)', marginBottom: 4 }}>{d.name}</div>
                <div style={{ fontSize: 11.5, color: 'var(--text-muted)', display: 'flex', justifyContent: 'space-between' }}>
                  <span>{d.lastTemperature != null ? `${d.lastTemperature.toFixed(1)}°C` : d.deviceType}</span>
                  <span>{formatRelative(d.lastSeenAt)}</span>
                </div>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Operational Insights & Recent Feeds */}
      <div className="grid-even-2">
        <div className="card">
          <div className="card-header">
            <div>
              <h3 className="card-title">Recent Live Events</h3>
              <p className="card-subtitle">Streaming directly via STOMP /topic/events</p>
            </div>
            <button className="btn btn-ghost btn-sm" onClick={() => onNavigate('events')}>
              Open stream <ArrowRight size={13} />
            </button>
          </div>
          {events.length === 0 ? (
            <div className="empty-state">
              <Radio size={20} style={{ marginBottom: 6, opacity: 0.5 }} />
              <div>No events ingested yet. Start the Python simulator or click “Send Test Event”.</div>
            </div>
          ) : (
            <div className="table-wrap">
              <table className="data-table">
                <thead>
                  <tr>
                    <th>Device</th>
                    <th>Type</th>
                    <th>Status</th>
                    <th>Received</th>
                  </tr>
                </thead>
                <tbody>
                  {events.slice(0, 7).map((e) => (
                    <tr key={e.id}>
                      <td className="mono" style={{ fontSize: 11.5 }}>{e.deviceKey}</td>
                      <td>
                        <span className="mono" style={{ fontSize: 11 }}>{e.eventType}</span>
                        {e.outOfOrder && <span className="pill amber" style={{ marginLeft: 6, padding: '1px 6px', fontSize: 10 }}>OOO</span>}
                      </td>
                      <td><StatusPill status={e.processingStatus} /></td>
                      <td className="mono" style={{ fontSize: 11, color: 'var(--text-muted)' }}>{formatTime(e.receivedAt)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>

        <div className="card">
          <div className="card-header">
            <div>
              <h3 className="card-title">Operational Insights & Activity</h3>
              <p className="card-subtitle">Most active devices, top rules, and recent system actions</p>
            </div>
          </div>

          <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 12, marginBottom: 14 }}>
            <div style={{ background: 'var(--bg-elevated)', padding: 10, borderRadius: 8, border: '1px solid var(--border-subtle)' }}>
              <div style={{ fontSize: 11, color: 'var(--text-muted)', marginBottom: 6, textTransform: 'uppercase', letterSpacing: '0.05em' }}>
                Top Event Sources
              </div>
              {(s.topDevices || []).length === 0 ? (
                <div style={{ fontSize: 12, color: 'var(--text-muted)' }}>No traffic yet</div>
              ) : (
                s.topDevices.slice(0, 4).map((d) => (
                  <div key={d.name} style={{ display: 'flex', justifyContent: 'space-between', fontSize: 11.5, padding: '2px 0' }}>
                    <span className="mono">{d.name}</span>
                    <span className="mono" style={{ color: '#a5b4fc' }}>{d.count}</span>
                  </div>
                ))
              )}
            </div>

            <div style={{ background: 'var(--bg-elevated)', padding: 10, borderRadius: 8, border: '1px solid var(--border-subtle)' }}>
              <div style={{ fontSize: 11, color: 'var(--text-muted)', marginBottom: 6, textTransform: 'uppercase', letterSpacing: '0.05em' }}>
                Top Triggered Rules
              </div>
              {(s.topTriggeredRules || []).length === 0 ? (
                <div style={{ fontSize: 12, color: 'var(--text-muted)' }}>No incidents yet</div>
              ) : (
                s.topTriggeredRules.slice(0, 4).map((r) => (
                  <div key={r.name} style={{ display: 'flex', justifyContent: 'space-between', gap: 8, fontSize: 11.5, padding: '2px 0' }}>
                    <span style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{r.name}</span>
                    <span className="mono" style={{ color: '#fbbf24' }}>{r.count}</span>
                  </div>
                ))
              )}
            </div>
          </div>

          <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
            {activities.slice(0, 5).map((a) => (
              <div key={a.id} style={{ display: 'flex', gap: 10, fontSize: 12, borderBottom: '1px solid rgba(31,36,48,0.6)', paddingBottom: 6 }}>
                <span className="mono" style={{ color: 'var(--text-muted)', fontSize: 11, flexShrink: 0 }}>{formatTime(a.createdAt)}</span>
                <span style={{ color: 'var(--text-secondary)', flex: 1 }}>{a.summary}</span>
              </div>
            ))}
            {activities.length === 0 && <div className="empty-state" style={{ padding: 16 }}>No recent activity.</div>}
          </div>
        </div>
      </div>

      {/* Active Incidents Snapshot */}
      {incidents.some((i) => i.status !== 'RESOLVED') && (
        <div className="card">
          <div className="card-header">
            <h3 className="card-title">Open & Acknowledged Incidents</h3>
            <button className="btn btn-ghost btn-sm" onClick={() => onNavigate('incidents')}>
              Manage <ArrowRight size={13} />
            </button>
          </div>
          <div className="table-wrap">
            <table className="data-table">
              <thead>
                <tr>
                  <th>ID</th>
                  <th>Severity</th>
                  <th>Title</th>
                  <th>Device</th>
                  <th>Triggers</th>
                  <th>Status</th>
                </tr>
              </thead>
              <tbody>
                {incidents.filter((i) => i.status !== 'RESOLVED').slice(0, 5).map((inc) => (
                  <tr key={inc.id} className="clickable" onClick={() => onSelectIncident(inc)}>
                    <td className="mono">#{inc.id}</td>
                    <td><StatusPill status={inc.severity} dot={false} /></td>
                    <td>{inc.title}</td>
                    <td className="mono" style={{ fontSize: 11.5 }}>{inc.deviceKey}</td>
                    <td className="mono">{inc.triggerCount}×</td>
                    <td><StatusPill status={inc.status} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}
    </div>
  );
}
