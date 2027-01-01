import React, { useCallback, useEffect, useRef, useState } from 'react';
import {
  LayoutDashboard,
  Cpu,
  Radio,
  ShieldAlert,
  Sliders,
  Activity,
  RefreshCw,
  Send,
  Menu,
  BellOff,
} from 'lucide-react';
import { api } from './api/client';
import { useRealtimeSync } from './hooks/useRealtimeSync';
import { formatTime, mergeById } from './utils/format';
import { ToastStack } from './components/UiPrimitives';
import { OverviewPage } from './pages/OverviewPage';
import { DevicesPage } from './pages/DevicesPage';
import { LiveEventsPage } from './pages/LiveEventsPage';
import { IncidentsPage } from './pages/IncidentsPage';
import { RulesPage } from './pages/RulesPage';
import { OperationsPage } from './pages/OperationsPage';

const NAV_ITEMS = [
  { id: 'overview', label: 'Overview', icon: LayoutDashboard },
  { id: 'devices', label: 'Devices', icon: Cpu },
  { id: 'events', label: 'Live Events', icon: Radio },
  { id: 'incidents', label: 'Incidents', icon: ShieldAlert },
  { id: 'rules', label: 'Rules', icon: Sliders },
  { id: 'operations', label: 'Operations', icon: Activity },
];

export default function App() {
  const [page, setPage] = useState('overview');
  const [sidebarOpen, setSidebarOpen] = useState(false);
  const [summary, setSummary] = useState(null);
  const [devices, setDevices] = useState([]);
  const [events, setEvents] = useState([]);
  const [incidents, setIncidents] = useState([]);
  const [rules, setRules] = useState([]);
  const [activities, setActivities] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [eventsPaused, setEventsPaused] = useState(false);
  const [toasts, setToasts] = useState([]);
  const [selectedDevice, setSelectedDevice] = useState(null);
  const [selectedIncident, setSelectedIncident] = useState(null);

  const pausedRef = useRef(false);
  pausedRef.current = eventsPaused;

  const notify = useCallback((message, type = 'info') => {
    const id = `${Date.now()}-${Math.random()}`;
    setToasts((prev) => [...prev.slice(-3), { id, message, type }]);
    setTimeout(() => {
      setToasts((prev) => prev.filter((t) => t.id !== id));
    }, 4200);
  }, []);

  const loadAllData = useCallback(async () => {
    try {
      const [sum, devList, evPage, incPage, ruleList, actList] = await Promise.all([
        api.getSummary(),
        api.listDevices(),
        api.listEvents({ size: 80 }),
        api.listIncidents({ size: 80 }),
        api.listRules(),
        api.getActivity(80),
      ]);
      setSummary(sum);
      setDevices(devList);
      setEvents(evPage.items || []);
      setIncidents(incPage.items || []);
      setRules(ruleList);
      setActivities(actList);
      setError(null);
    } catch (err) {
      setError(err.message || 'Unable to connect to FleetOps backend');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    loadAllData();
    const timer = setInterval(async () => {
      try {
        const sum = await api.getSummary();
        setSummary(sum);
      } catch {
        // Keep last state while WS reconnect banner shows status
      }
    }, 10000);
    return () => clearInterval(timer);
  }, [loadAllData]);

  const { wsStatus, lastSyncAt, syncing, recoverMissedUpdates } = useRealtimeSync({
    onDevice: (d) => setDevices((prev) => mergeById(prev, d, 200, false)),
    onEvent: (e) => {
      if (!pausedRef.current) {
        setEvents((prev) => mergeById(prev, e, 150, true));
      }
    },
    onIncident: (inc) => {
      setIncidents((prev) => mergeById(prev, inc, 150, true));
    },
    onActivity: (act) => {
      setActivities((prev) => mergeById(prev, act, 120, true));
    },
    onMetrics: (sum) => setSummary(sum),
    onRecovered: (syncData) => {
      if (!syncData) return;
      if (syncData.summary) setSummary(syncData.summary);
      if (syncData.devices?.length) {
        setDevices((prev) => syncData.devices.reduce((acc, d) => mergeById(acc, d, 200, false), prev));
      }
      if (syncData.events?.length && !pausedRef.current) {
        setEvents((prev) => syncData.events.reduce((acc, e) => mergeById(acc, e, 150, true), prev));
      }
      if (syncData.incidents?.length) {
        setIncidents((prev) => syncData.incidents.reduce((acc, i) => mergeById(acc, i, 150, true), prev));
      }
      if (syncData.activities?.length) {
        setActivities((prev) => syncData.activities.reduce((acc, a) => mergeById(acc, a, 120, true), prev));
      }
      notify('Recovered missed updates via REST sync API', 'success');
    },
  });

  async function sendQuickTestEvent() {
    const dev = devices[0]?.deviceKey || 'cold-room-01';
    const isSpike = Math.random() > 0.4;
    const temp = isSpike ? Number((11.5 + Math.random() * 5).toFixed(1)) : Number((2.5 + Math.random() * 3).toFixed(1));
    try {
      const res = await api.ingestEvent({
        eventId: `quick-${Date.now()}`,
        deviceKey: dev,
        eventType: 'TEMPERATURE_READING',
        source: 'dashboard-topbar',
        timestamp: new Date().toISOString(),
        payload: { temperature: temp, humidity: 58 },
      });
      notify(`Sent ${temp}°C reading to ${dev} (${res.eventId})`, isSpike ? 'warn' : 'success');
    } catch (err) {
      notify(err.message, 'error');
    }
  }

  const activeIncidentCount = summary?.activeIncidents ?? incidents.filter((i) => i.status !== 'RESOLVED').length;
  const failedCount = (summary?.failedEvents ?? 0) + (summary?.deadLetterEvents ?? 0);
  const currentTitle = NAV_ITEMS.find((n) => n.id === page)?.label || 'Overview';

  const wsPillClass = wsStatus === 'connected' ? 'green' : wsStatus === 'reconnecting' ? 'amber' : 'red';
  const wsLabel =
    wsStatus === 'connected'
      ? 'WS Live'
      : wsStatus === 'reconnecting'
      ? 'Reconnecting'
      : wsStatus === 'connecting'
      ? 'Connecting'
      : 'WS Offline';

  return (
    <div className="app-shell">
      <aside className={`sidebar ${sidebarOpen ? 'open' : ''}`}>
        <div className="brand">
          <div className="brand-mark">FO</div>
          <div>
            <span className="brand-name">FleetOps</span>
            <span className="brand-sub">Device Operations</span>
          </div>
        </div>

        <nav className="nav-section">
          <div className="nav-label">Platform</div>
          {NAV_ITEMS.map((item) => {
            const Icon = item.icon;
            return (
              <button
                key={item.id}
                className={`nav-item ${page === item.id ? 'active' : ''}`}
                onClick={() => {
                  setPage(item.id);
                  setSidebarOpen(false);
                  window.scrollTo({ top: 0 });
                }}
              >
                <Icon size={15} />
                <span>{item.label}</span>
                {item.id === 'incidents' && activeIncidentCount > 0 && (
                  <span className="nav-badge red">{activeIncidentCount}</span>
                )}
                {item.id === 'operations' && failedCount > 0 && (
                  <span className="nav-badge amber">{failedCount}</span>
                )}
              </button>
            );
          })}
        </nav>

        <div className="sidebar-footer">
          <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 4 }}>
            <span style={{ color: 'var(--text-muted)' }}>Devices</span>
            <span className="mono">{summary?.onlineDevices ?? 0}/{summary?.totalDevices ?? 0} online</span>
          </div>
          <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 4 }}>
            <span style={{ color: 'var(--text-muted)' }}>Rules Active</span>
            <span className="mono">{summary?.enabledRules ?? 0}</span>
          </div>
          <div style={{ display: 'flex', justifyContent: 'space-between' }}>
            <span style={{ color: 'var(--text-muted)' }}>Last Sync</span>
            <span className="mono">{formatTime(lastSyncAt)}</span>
          </div>
        </div>
      </aside>

      <div className="main-area">
        <header className="topbar">
          <div className="topbar-left">
            <button
              className="btn btn-ghost btn-sm mobile-menu-btn"
              onClick={() => setSidebarOpen((v) => !v)}
            >
              <Menu size={16} />
            </button>
            <h1 className="page-title">{currentTitle}</h1>
            <span className={`pill ${wsPillClass}`}>
              <span className="dot" />
              {wsLabel}
            </span>
            {summary && !summary.notificationServiceAvailable && (
              <span className="pill red">
                <BellOff size={11} /> Notif Outage
              </span>
            )}
          </div>

          <div className="topbar-right">
            <button
              className="btn btn-sm"
              disabled={syncing}
              title="Recover missed updates via REST /api/v1/sync"
              onClick={() => recoverMissedUpdates(true)}
            >
              <RefreshCw size={12} /> {syncing ? 'Syncing…' : 'Resync'}
            </button>
            <button className="btn btn-sm btn-primary" onClick={sendQuickTestEvent}>
              <Send size={12} /> Send Test Event
            </button>
          </div>
        </header>

        <main className="content">
          {error && (
            <div className="banner danger">
              <span><strong>Backend connection error:</strong> {error}. Make sure Spring Boot is running on port 8080.</span>
              <button className="btn btn-sm" onClick={loadAllData}>Retry</button>
            </div>
          )}

          {loading ? (
            <div className="empty-state">Loading live FleetOps telemetry…</div>
          ) : page === 'overview' ? (
            <OverviewPage
              summary={summary}
              devices={devices}
              events={events}
              incidents={incidents}
              activities={activities}
              onNavigate={setPage}
              onSelectDevice={(d) => {
                setSelectedDevice(d);
                setPage('devices');
              }}
              onSelectIncident={(inc) => {
                setSelectedIncident(inc);
                setPage('incidents');
              }}
            />
          ) : page === 'devices' ? (
            <DevicesPage
              devices={devices}
              onRefresh={loadAllData}
              notify={notify}
              initialSelectedDevice={selectedDevice}
              onClearInitialSelected={() => setSelectedDevice(null)}
            />
          ) : page === 'events' ? (
            <LiveEventsPage
              events={events}
              paused={eventsPaused}
              onTogglePause={() => setEventsPaused((v) => !v)}
              onRefresh={loadAllData}
              notify={notify}
            />
          ) : page === 'incidents' ? (
            <IncidentsPage
              incidents={incidents}
              onRefresh={loadAllData}
              notify={notify}
              initialSelectedIncident={selectedIncident}
              onClearInitialSelected={() => setSelectedIncident(null)}
            />
          ) : page === 'rules' ? (
            <RulesPage rules={rules} devices={devices} onRefresh={loadAllData} notify={notify} />
          ) : (
            <OperationsPage
              devices={devices}
              activities={activities}
              onGlobalRefresh={loadAllData}
              notify={notify}
            />
          )}
        </main>
      </div>

      <ToastStack toasts={toasts} />
    </div>
  );
}
