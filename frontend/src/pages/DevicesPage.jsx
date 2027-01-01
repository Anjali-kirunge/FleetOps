import React, { useEffect, useState } from 'react';
import { Plus, Search, Trash2, Edit2, Send, RefreshCw } from 'lucide-react';
import { api } from '../api/client';
import { Drawer, Modal, StatusPill } from '../components/UiPrimitives';
import { formatDateTime, formatRelative, prettyJson } from '../utils/format';

export function DevicesPage({ devices, onRefresh, notify, initialSelectedDevice, onClearInitialSelected }) {
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState('');
  const [modalDevice, setModalDevice] = useState(null); // null | {} (new) | device (edit)
  const [selected, setSelected] = useState(null);
  const [overview, setOverview] = useState(null);
  const [form, setForm] = useState({
    deviceKey: '',
    name: '',
    deviceType: 'TEMP_SENSOR',
    location: '',
    firmwareVersion: 'v2.5.0',
    offlineThresholdSeconds: 45,
  });

  useEffect(() => {
    if (initialSelectedDevice) {
      openDetail(initialSelectedDevice);
      onClearInitialSelected?.();
    }
  }, [initialSelectedDevice]);

  const filtered = devices.filter((d) => {
    if (statusFilter && d.status !== statusFilter) return false;
    if (!search.trim()) return true;
    const q = search.toLowerCase();
    return (
      d.deviceKey.toLowerCase().includes(q) ||
      d.name.toLowerCase().includes(q) ||
      d.deviceType.toLowerCase().includes(q) ||
      (d.location || '').toLowerCase().includes(q)
    );
  });

  async function openDetail(device) {
    setSelected(device);
    setOverview(null);
    try {
      const data = await api.getDeviceOverview(device.id);
      setOverview(data);
    } catch (err) {
      notify(err.message, 'error');
    }
  }

  function openCreate() {
    setForm({
      deviceKey: '',
      name: '',
      deviceType: 'TEMP_SENSOR',
      location: '',
      firmwareVersion: 'v2.5.0',
      offlineThresholdSeconds: 45,
    });
    setModalDevice({});
  }

  function openEdit(device, e) {
    e?.stopPropagation();
    setForm({
      deviceKey: device.deviceKey,
      name: device.name,
      deviceType: device.deviceType,
      location: device.location || '',
      firmwareVersion: device.firmwareVersion || '',
      offlineThresholdSeconds: device.offlineThresholdSeconds,
    });
    setModalDevice(device);
  }

  async function handleSave(e) {
    e.preventDefault();
    try {
      if (modalDevice?.id) {
        await api.updateDevice(modalDevice.id, {
          name: form.name,
          deviceType: form.deviceType,
          location: form.location,
          firmwareVersion: form.firmwareVersion,
          offlineThresholdSeconds: Number(form.offlineThresholdSeconds),
        });
        notify(`Updated device ${form.deviceKey}`, 'success');
      } else {
        await api.createDevice({
          ...form,
          offlineThresholdSeconds: Number(form.offlineThresholdSeconds),
        });
        notify(`Registered device ${form.deviceKey}`, 'success');
      }
      setModalDevice(null);
      onRefresh();
    } catch (err) {
      notify(err.message, 'error');
    }
  }

  async function handleDelete(device, e) {
    e?.stopPropagation();
    if (!window.confirm(`Delete device "${device.deviceKey}" and its telemetry?`)) return;
    try {
      await api.deleteDevice(device.id);
      notify(`Deleted ${device.deviceKey}`, 'success');
      if (selected?.id === device.id) setSelected(null);
      onRefresh();
    } catch (err) {
      notify(err.message, 'error');
    }
  }

  async function emitSampleEvent(device, eventType, payload) {
    try {
      const eventId = `ui-${device.deviceKey}-${Date.now()}`;
      const res = await api.ingestEvent({
        eventId,
        deviceKey: device.deviceKey,
        eventType,
        source: 'operator-ui',
        timestamp: new Date().toISOString(),
        payload,
      });
      notify(`Sent ${eventType} (${res.eventId}) -> ${res.processingStatus}`, 'success');
      if (selected?.id === device.id) {
        setTimeout(() => openDetail(device), 1400);
      }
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
              style={{ paddingLeft: 30, width: 250 }}
              placeholder="Search key, name, type, location…"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
            />
          </div>
          <select className="select" value={statusFilter} onChange={(e) => setStatusFilter(e.target.value)}>
            <option value="">All statuses</option>
            <option value="ONLINE">ONLINE</option>
            <option value="OFFLINE">OFFLINE</option>
            <option value="UNKNOWN">UNKNOWN</option>
          </select>
        </div>
        <div className="toolbar-group">
          <button className="btn" onClick={onRefresh}>
            <RefreshCw size={13} /> Refresh
          </button>
          <button className="btn btn-primary" onClick={openCreate}>
            <Plus size={14} /> Register Device
          </button>
        </div>
      </div>

      <div className="card" style={{ padding: 0 }}>
        <div className="table-wrap">
          <table className="data-table">
            <thead>
              <tr>
                <th>Device Key</th>
                <th>Name / Location</th>
                <th>Type</th>
                <th>Status</th>
                <th>Last Temp</th>
                <th>Last Seen</th>
                <th>Offline Threshold</th>
                <th style={{ textAlign: 'right' }}>Actions</th>
              </tr>
            </thead>
            <tbody>
              {filtered.map((d) => (
                <tr key={d.id} className="clickable" onClick={() => openDetail(d)}>
                  <td className="mono" style={{ fontWeight: 600 }}>{d.deviceKey}</td>
                  <td>
                    <div>{d.name}</div>
                    <div style={{ fontSize: 11.5, color: 'var(--text-muted)' }}>{d.location || 'Unassigned'} · {d.firmwareVersion || 'n/a'}</div>
                  </td>
                  <td><span className="pill">{d.deviceType}</span></td>
                  <td><StatusPill status={d.status} /></td>
                  <td className="mono">{d.lastTemperature != null ? `${d.lastTemperature.toFixed(1)}°C` : '—'}</td>
                  <td style={{ fontSize: 12, color: 'var(--text-secondary)' }}>
                    {formatRelative(d.lastSeenAt)}
                    {d.offlineSince && (
                      <div style={{ fontSize: 11, color: '#f87171' }}>offline since {formatRelative(d.offlineSince)}</div>
                    )}
                  </td>
                  <td className="mono">{d.offlineThresholdSeconds}s</td>
                  <td style={{ textAlign: 'right' }}>
                    <div style={{ display: 'inline-flex', gap: 4 }}>
                      <button className="btn btn-sm btn-ghost" title="Edit" onClick={(e) => openEdit(d, e)}>
                        <Edit2 size={13} />
                      </button>
                      <button className="btn btn-sm btn-ghost" title="Delete" onClick={(e) => handleDelete(d, e)}>
                        <Trash2 size={13} color="#f87171" />
                      </button>
                    </div>
                  </td>
                </tr>
              ))}
              {filtered.length === 0 && (
                <tr>
                  <td colSpan={8} className="empty-state">No devices match your filters.</td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
      </div>

      {modalDevice && (
        <Modal
          title={modalDevice.id ? `Edit ${modalDevice.deviceKey}` : 'Register New Device'}
          subtitle="Devices automatically transition ONLINE/OFFLINE based on telemetry heartbeats"
          onClose={() => setModalDevice(null)}
          footer={
            <>
              <button className="btn" onClick={() => setModalDevice(null)}>Cancel</button>
              <button className="btn btn-primary" form="device-form" type="submit">
                {modalDevice.id ? 'Save Changes' : 'Register Device'}
              </button>
            </>
          }
        >
          <form id="device-form" className="form-grid" onSubmit={handleSave}>
            <div className="field">
              <label>Device Key (unique)</label>
              <input
                className="input mono"
                required
                disabled={Boolean(modalDevice.id)}
                placeholder="e.g. cold-room-03"
                value={form.deviceKey}
                onChange={(e) => setForm({ ...form, deviceKey: e.target.value })}
              />
            </div>
            <div className="field">
              <label>Device Type</label>
              <select className="select" value={form.deviceType} onChange={(e) => setForm({ ...form, deviceType: e.target.value })}>
                <option value="TEMP_SENSOR">TEMP_SENSOR</option>
                <option value="HVAC_UNIT">HVAC_UNIT</option>
                <option value="EDGE_GATEWAY">EDGE_GATEWAY</option>
                <option value="EDGE_SERVER">EDGE_SERVER</option>
                <option value="IOT_SENSOR">IOT_SENSOR</option>
              </select>
            </div>
            <div className="field full">
              <label>Display Name</label>
              <input
                className="input"
                required
                placeholder="e.g. Warehouse Cold Room Sensor 3"
                value={form.name}
                onChange={(e) => setForm({ ...form, name: e.target.value })}
              />
            </div>
            <div className="field">
              <label>Location</label>
              <input className="input" value={form.location} onChange={(e) => setForm({ ...form, location: e.target.value })} />
            </div>
            <div className="field">
              <label>Firmware Version</label>
              <input className="input mono" value={form.firmwareVersion} onChange={(e) => setForm({ ...form, firmwareVersion: e.target.value })} />
            </div>
            <div className="field full">
              <label>Offline Detection Threshold (seconds)</label>
              <input
                className="input mono"
                type="number"
                min={5}
                max={86400}
                required
                value={form.offlineThresholdSeconds}
                onChange={(e) => setForm({ ...form, offlineThresholdSeconds: e.target.value })}
              />
            </div>
          </form>
        </Modal>
      )}

      {selected && (
        <Drawer
          title={selected.name}
          subtitle={`${selected.deviceKey} · ${selected.deviceType} · ${selected.location || 'Unassigned'}`}
          onClose={() => setSelected(null)}
        >
          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', marginBottom: 16 }}>
            <StatusPill status={overview?.device?.status || selected.status} />
            <button
              className="btn btn-sm"
              onClick={() => emitSampleEvent(selected, 'HEARTBEAT', { batteryPct: 92, signalRssi: -55 })}
            >
              <Send size={12} /> Send Heartbeat
            </button>
            <button
              className="btn btn-sm btn-danger"
              onClick={() => emitSampleEvent(selected, 'TEMPERATURE_READING', { temperature: 13.8, humidity: 64 })}
            >
              <Send size={12} /> Simulate 13.8°C Spike
            </button>
            <button
              className="btn btn-sm"
              onClick={() => emitSampleEvent(selected, 'ERROR_CODE', { code: 'E_SENSOR_DRIFT' })}
            >
              <Send size={12} /> Emit ERROR_CODE
            </button>
          </div>

          <div className="grid-even-2" style={{ marginBottom: 16 }}>
            <div style={{ background: 'var(--bg-elevated)', padding: 12, borderRadius: 8 }}>
              <div style={{ fontSize: 11, color: 'var(--text-muted)' }}>Last Seen</div>
              <div className="mono" style={{ fontSize: 12, marginTop: 2 }}>{formatDateTime(overview?.device?.lastSeenAt || selected.lastSeenAt)}</div>
            </div>
            <div style={{ background: 'var(--bg-elevated)', padding: 12, borderRadius: 8 }}>
              <div style={{ fontSize: 11, color: 'var(--text-muted)' }}>Last Temperature</div>
              <div className="mono" style={{ fontSize: 14, marginTop: 2 }}>
                {(overview?.device?.lastTemperature ?? selected.lastTemperature) != null
                  ? `${(overview?.device?.lastTemperature ?? selected.lastTemperature).toFixed(2)}°C`
                  : '—'}
              </div>
            </div>
          </div>

          <h4 className="card-title" style={{ marginBottom: 8 }}>Recent Events ({overview?.events?.length ?? 0})</h4>
          {overview?.events?.length ? (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 6, marginBottom: 18 }}>
              {overview.events.slice(0, 8).map((ev) => (
                <div key={ev.id} style={{ background: 'var(--bg-elevated)', border: '1px solid var(--border-subtle)', borderRadius: 8, padding: 10 }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 4 }}>
                    <span className="mono" style={{ fontSize: 11.5, fontWeight: 600 }}>{ev.eventType}</span>
                    <StatusPill status={ev.processingStatus} />
                  </div>
                  <pre className="code-block" style={{ padding: 6, fontSize: 11 }}>{prettyJson(ev.payloadJson)}</pre>
                </div>
              ))}
            </div>
          ) : (
            <div className="empty-state" style={{ padding: 16 }}>No events recorded for this device yet.</div>
          )}

          <h4 className="card-title" style={{ marginBottom: 8 }}>Recent Rule Evaluation Traces ({overview?.evaluations?.length ?? 0})</h4>
          {overview?.evaluations?.length ? (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
              {overview.evaluations.slice(0, 10).map((ev) => (
                <div key={ev.id} style={{ background: 'var(--bg-elevated)', border: '1px solid var(--border-subtle)', borderRadius: 8, padding: 10, fontSize: 12 }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 3 }}>
                    <strong>{ev.ruleName}</strong>
                    <span className={`pill ${ev.matched ? 'red' : ''}`}>{ev.actionTaken}</span>
                  </div>
                  <div style={{ color: 'var(--text-secondary)', fontSize: 11.5 }}>{ev.reason}</div>
                </div>
              ))}
            </div>
          ) : (
            <div className="empty-state" style={{ padding: 16 }}>No rule evaluations yet.</div>
          )}
        </Drawer>
      )}
    </div>
  );
}
