import React, { useState } from 'react';
import { CheckCircle2, Edit2, FlaskConical, Play, Plus, ShieldAlert, Trash2 } from 'lucide-react';
import { api } from '../api/client';
import { Modal, StatusPill } from '../components/UiPrimitives';

const EMPTY_FORM = {
  name: '',
  description: '',
  ruleType: 'TEMPERATURE_THRESHOLD',
  severity: 'HIGH',
  enabled: true,
  targetDeviceKey: '',
  targetDeviceType: '',
  thresholdValue: 10,
  comparisonOperator: 'GT',
  eventTypeMatch: 'ERROR_CODE',
  payloadField: '',
  payloadExpectedValue: '',
  dedupWindowSeconds: 300,
};

export function RulesPage({ rules, devices, onRefresh, notify }) {
  const [activeTab, setActiveTab] = useState('rules'); // rules | simulator
  const [modalRule, setModalRule] = useState(null);
  const [form, setForm] = useState(EMPTY_FORM);

  // What-if Simulator state
  const [simRuleId, setSimRuleId] = useState('');
  const [simDeviceKey, setSimDeviceKey] = useState('');
  const [simDeviceType, setSimDeviceType] = useState('');
  const [simEventType, setSimEventType] = useState('TEMPERATURE_READING');
  const [simTimestamp, setSimTimestamp] = useState(() => new Date().toISOString().slice(0, 19) + 'Z');
  const [simOfflineSeconds, setSimOfflineSeconds] = useState('45');
  const [simPayloadText, setSimPayloadText] = useState('{\n  "temperature": 95.0,\n  "humidity": 52\n}');
  const [simResult, setSimResult] = useState(null);
  const [simLoading, setSimLoading] = useState(false);

  const selectedSimRule = rules.find((r) => String(r.id) === String(simRuleId)) || rules[0] || null;

  function openCreate() {
    setForm(EMPTY_FORM);
    setModalRule({});
  }

  function openEdit(rule) {
    setForm({
      name: rule.name,
      description: rule.description || '',
      ruleType: rule.ruleType,
      severity: rule.severity,
      enabled: rule.enabled,
      targetDeviceKey: rule.targetDeviceKey || '',
      targetDeviceType: rule.targetDeviceType || '',
      thresholdValue: rule.thresholdValue ?? 10,
      comparisonOperator: rule.comparisonOperator || 'GT',
      eventTypeMatch: rule.eventTypeMatch || '',
      payloadField: rule.payloadField || '',
      payloadExpectedValue: rule.payloadExpectedValue || '',
      dedupWindowSeconds: rule.dedupWindowSeconds ?? 300,
    });
    setModalRule(rule);
  }

  function openSimulatorForRule(rule) {
    setSimRuleId(String(rule.id));
    setSimResult(null);
    const defaultDev = rule.targetDeviceKey
      ? devices.find((d) => d.deviceKey === rule.targetDeviceKey)
      : devices[0];
    setSimDeviceKey(rule.targetDeviceKey || defaultDev?.deviceKey || 'DEVICE101');
    setSimDeviceType(rule.targetDeviceType || defaultDev?.deviceType || '');
    setSimTimestamp(new Date().toISOString().slice(0, 19) + 'Z');
    if (rule.ruleType === 'TEMPERATURE_THRESHOLD') {
      setSimEventType('TEMPERATURE_READING');
      const breachVal = Number(((rule.thresholdValue ?? 80) + 10).toFixed(1));
      setSimPayloadText(JSON.stringify({ temperature: breachVal, humidity: 55 }, null, 2));
    } else if (rule.ruleType === 'DEVICE_OFFLINE_DURATION') {
      setSimEventType('HEARTBEAT');
      setSimOfflineSeconds(String(Math.max(1, Math.ceil((rule.thresholdValue ?? 15) + 10))));
      setSimPayloadText(JSON.stringify({ status: 'OFFLINE' }, null, 2));
    } else {
      setSimEventType(rule.eventTypeMatch || 'ERROR_CODE');
      const sample = rule.payloadField
        ? { [rule.payloadField]: rule.payloadExpectedValue || 'E_COMPRESSOR_STALL' }
        : { code: 'E_COMPRESSOR_STALL' };
      setSimPayloadText(JSON.stringify(sample, null, 2));
    }
    setActiveTab('simulator');
  }

  function applyPreset(kind) {
    if (!selectedSimRule) return;
    setSimResult(null);
    if (selectedSimRule.ruleType === 'TEMPERATURE_THRESHOLD') {
      const th = selectedSimRule.thresholdValue ?? 80;
      const val = kind === 'breach' ? Number((th + 15).toFixed(1)) : Number((th - 20).toFixed(1));
      setSimEventType('TEMPERATURE_READING');
      setSimPayloadText(JSON.stringify({ temperature: val, humidity: 50 }, null, 2));
    } else if (selectedSimRule.ruleType === 'DEVICE_OFFLINE_DURATION') {
      const th = selectedSimRule.thresholdValue ?? 15;
      setSimOfflineSeconds(String(kind === 'breach' ? th + 20 : Math.max(0, th - 10)));
      setSimEventType('HEARTBEAT');
    } else {
      setSimEventType(kind === 'breach' ? (selectedSimRule.eventTypeMatch || 'ERROR_CODE') : 'HEARTBEAT');
      const sample = selectedSimRule.payloadField
        ? { [selectedSimRule.payloadField]: kind === 'breach' ? (selectedSimRule.payloadExpectedValue || 'E_TEST') : 'NOMINAL' }
        : { note: kind === 'breach' ? 'simulated alert' : 'normal heartbeat' };
      setSimPayloadText(JSON.stringify(sample, null, 2));
    }
  }

  async function runSimulation(e) {
    e?.preventDefault();
    if (!selectedSimRule) {
      notify('Select a monitoring rule first', 'warn');
      return;
    }
    let parsedPayload;
    try {
      parsedPayload = JSON.parse(simPayloadText || '{}');
      if (typeof parsedPayload !== 'object' || parsedPayload === null || Array.isArray(parsedPayload)) {
        throw new Error('Payload must be a JSON object');
      }
    } catch (err) {
      notify(`Invalid payload JSON: ${err.message}`, 'error');
      return;
    }

    setSimLoading(true);
    try {
      const res = await api.simulateRule({
        ruleId: selectedSimRule.id,
        deviceKey: (simDeviceKey || 'DEVICE101').trim(),
        deviceType: simDeviceType.trim() || undefined,
        eventType: simEventType.trim(),
        timestamp: simTimestamp ? new Date(simTimestamp).toISOString() : undefined,
        offlineDurationSeconds:
          selectedSimRule.ruleType === 'DEVICE_OFFLINE_DURATION' ? Number(simOfflineSeconds || 0) : undefined,
        payload: parsedPayload,
      });
      setSimResult(res);
    } catch (err) {
      notify(err.message, 'error');
    } finally {
      setSimLoading(false);
    }
  }

  async function handleSave(e) {
    e.preventDefault();
    const payload = {
      ...form,
      thresholdValue: form.ruleType === 'EVENT_TYPE_MATCH' ? null : Number(form.thresholdValue),
      comparisonOperator: form.ruleType === 'EVENT_TYPE_MATCH' ? null : form.comparisonOperator,
      eventTypeMatch: form.ruleType === 'EVENT_TYPE_MATCH' ? form.eventTypeMatch : null,
      dedupWindowSeconds: Number(form.dedupWindowSeconds),
    };
    try {
      if (modalRule?.id) {
        await api.updateRule(modalRule.id, payload);
        notify(`Updated rule "${form.name}"`, 'success');
      } else {
        await api.createRule(payload);
        notify(`Created rule "${form.name}"`, 'success');
      }
      setModalRule(null);
      onRefresh();
    } catch (err) {
      notify(err.message, 'error');
    }
  }

  async function handleToggle(rule) {
    try {
      await api.toggleRule(rule.id, !rule.enabled);
      notify(`${!rule.enabled ? 'Enabled' : 'Disabled'} rule "${rule.name}"`, 'success');
      onRefresh();
    } catch (err) {
      notify(err.message, 'error');
    }
  }

  async function handleDelete(rule) {
    if (!window.confirm(`Delete rule "${rule.name}"?`)) return;
    try {
      await api.deleteRule(rule.id);
      notify(`Deleted rule "${rule.name}"`, 'success');
      onRefresh();
    } catch (err) {
      notify(err.message, 'error');
    }
  }

  function describeCondition(r) {
    if (r.ruleType === 'TEMPERATURE_THRESHOLD') {
      return `temperature ${r.comparisonOperator || 'GT'} ${r.thresholdValue}°C`;
    }
    if (r.ruleType === 'DEVICE_OFFLINE_DURATION') {
      return `offline duration ${r.comparisonOperator || 'GTE'} ${r.thresholdValue}s`;
    }
    let text = `eventType == ${r.eventTypeMatch}`;
    if (r.payloadField) {
      text += ` && payload.${r.payloadField} == "${r.payloadExpectedValue}"`;
    }
    return text;
  }

  return (
    <div>
      <div className="toolbar">
        <div className="toolbar-group">
          <div className="tabs">
            <button className={`tab-btn ${activeTab === 'rules' ? 'active' : ''}`} onClick={() => setActiveTab('rules')}>
              Monitoring Rules ({rules.length})
            </button>
            <button
              className={`tab-btn ${activeTab === 'simulator' ? 'active' : ''}`}
              onClick={() => {
                if (!simRuleId && rules[0]) openSimulatorForRule(rules[0]);
                else setActiveTab('simulator');
              }}
            >
              <FlaskConical size={12} style={{ marginRight: 5, verticalAlign: '-1px' }} />
              Rule Testing / What-if Simulator
            </button>
          </div>
          {activeTab === 'rules' && (
            <span className="card-subtitle">
              {rules.filter((r) => r.enabled).length} of {rules.length} active
            </span>
          )}
        </div>
        <button className="btn btn-primary" onClick={openCreate}>
          <Plus size={14} /> Create Rule
        </button>
      </div>

      {activeTab === 'rules' ? (
        <div className="card" style={{ padding: 0 }}>
          <div className="table-wrap">
            <table className="data-table">
              <thead>
                <tr>
                  <th>Enabled</th>
                  <th>Rule Name</th>
                  <th>Type</th>
                  <th>Condition</th>
                  <th>Scope</th>
                  <th>Severity</th>
                  <th style={{ textAlign: 'right' }}>Actions</th>
                </tr>
              </thead>
              <tbody>
                {rules.map((r) => (
                  <tr key={r.id}>
                    <td>
                      <button
                        className={`toggle ${r.enabled ? 'on' : ''}`}
                        aria-label="Toggle rule"
                        onClick={() => handleToggle(r)}
                      />
                    </td>
                    <td>
                      <div style={{ fontWeight: 500, opacity: r.enabled ? 1 : 0.55 }}>{r.name}</div>
                      {r.description && <div style={{ fontSize: 11.5, color: 'var(--text-muted)' }}>{r.description}</div>}
                    </td>
                    <td><span className="pill">{r.ruleType}</span></td>
                    <td className="mono" style={{ fontSize: 11.5, color: '#cbd5e1' }}>{describeCondition(r)}</td>
                    <td style={{ fontSize: 12, color: 'var(--text-secondary)' }}>
                      {r.targetDeviceKey ? <span className="mono">{r.targetDeviceKey}</span> : r.targetDeviceType || 'All devices'}
                    </td>
                    <td><StatusPill status={r.severity} dot={false} /></td>
                    <td style={{ textAlign: 'right' }}>
                      <div style={{ display: 'inline-flex', gap: 4 }}>
                        <button className="btn btn-sm" title="Test rule in What-if Simulator" onClick={() => openSimulatorForRule(r)}>
                          <FlaskConical size={12} /> Test
                        </button>
                        <button className="btn btn-sm btn-ghost" title="Edit" onClick={() => openEdit(r)}>
                          <Edit2 size={13} />
                        </button>
                        <button className="btn btn-sm btn-ghost" title="Delete" onClick={() => handleDelete(r)}>
                          <Trash2 size={13} color="#f87171" />
                        </button>
                      </div>
                    </td>
                  </tr>
                ))}
                {rules.length === 0 && (
                  <tr>
                    <td colSpan={7} className="empty-state">No monitoring rules configured.</td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>
        </div>
      ) : (
        <div className="grid-even-2">
          <div className="card">
            <div className="card-header">
              <div>
                <h3 className="card-title">What-if Sample Event Builder</h3>
                <p className="card-subtitle">Evaluates live backend rule logic in read-only mode — zero database writes</p>
              </div>
              <span className="pill cyan">SIMULATION ONLY</span>
            </div>

            <form className="form-grid" onSubmit={runSimulation}>
              <div className="field full">
                <label>Select Monitoring Rule</label>
                <select
                  className="select"
                  value={selectedSimRule?.id || ''}
                  onChange={(e) => {
                    const found = rules.find((r) => String(r.id) === e.target.value);
                    if (found) openSimulatorForRule(found);
                  }}
                >
                  {rules.map((r) => (
                    <option key={r.id} value={r.id}>
                      {r.name} ({r.ruleType} · {r.severity}{r.enabled ? '' : ' · DISABLED'})
                    </option>
                  ))}
                </select>
              </div>

              <div className="field">
                <label>Device ID / Key</label>
                <input
                  className="input mono"
                  list="fleet-devices-list"
                  required
                  value={simDeviceKey}
                  onChange={(e) => {
                    const key = e.target.value;
                    setSimDeviceKey(key);
                    const match = devices.find((d) => d.deviceKey === key);
                    if (match) setSimDeviceType(match.deviceType);
                  }}
                />
                <datalist id="fleet-devices-list">
                  {devices.map((d) => (
                    <option key={d.id} value={d.deviceKey} />
                  ))}
                </datalist>
              </div>

              <div className="field">
                <label>Device Type (optional override)</label>
                <input
                  className="input mono"
                  placeholder="auto-detected if registered"
                  value={simDeviceType}
                  onChange={(e) => setSimDeviceType(e.target.value)}
                />
              </div>

              <div className="field">
                <label>Event Type</label>
                <input
                  className="input mono"
                  required
                  value={simEventType}
                  onChange={(e) => setSimEventType(e.target.value)}
                />
              </div>

              <div className="field">
                <label>Sample Timestamp (ISO-8601 UTC)</label>
                <input
                  className="input mono"
                  value={simTimestamp}
                  onChange={(e) => setSimTimestamp(e.target.value)}
                />
              </div>

              {selectedSimRule?.ruleType === 'DEVICE_OFFLINE_DURATION' && (
                <div className="field full">
                  <label>Simulated Offline Duration (seconds)</label>
                  <input
                    className="input mono"
                    type="number"
                    min={0}
                    value={simOfflineSeconds}
                    onChange={(e) => setSimOfflineSeconds(e.target.value)}
                  />
                </div>
              )}

              <div className="field full">
                <label>Sample Payload (JSON)</label>
                <textarea
                  className="textarea"
                  style={{ minHeight: 110 }}
                  value={simPayloadText}
                  onChange={(e) => setSimPayloadText(e.target.value)}
                />
              </div>

              <div className="field full" style={{ flexDirection: 'row', flexWrap: 'wrap', gap: 8, justifyContent: 'space-between', alignItems: 'center' }}>
                <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
                  <button type="button" className="btn btn-sm" onClick={() => applyPreset('normal')}>
                    Preset: Normal
                  </button>
                  <button type="button" className="btn btn-sm" onClick={() => applyPreset('breach')}>
                    Preset: Breach Threshold
                  </button>
                </div>
                <button type="submit" className="btn btn-primary" disabled={simLoading || !selectedSimRule}>
                  <Play size={13} /> {simLoading ? 'Evaluating…' : 'Evaluate Sample Event'}
                </button>
              </div>
            </form>
          </div>

          <div className="card">
            <div className="card-header">
              <div>
                <h3 className="card-title">Simulation Result</h3>
                <p className="card-subtitle">Real rule evaluation verdict with zero side effects</p>
              </div>
            </div>

            {!simResult ? (
              <div className="empty-state" style={{ padding: 40 }}>
                <FlaskConical size={26} style={{ opacity: 0.4, marginBottom: 8 }} />
                <div>Select a rule, enter sample event details, and click <strong>Evaluate Sample Event</strong> to preview whether it would match.</div>
              </div>
            ) : (
              <div className={`verdict-card ${simResult.matched ? 'match' : 'nomatch'}`}>
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 12, gap: 8 }}>
                  <span className={`verdict-badge ${simResult.matched ? 'match' : 'nomatch'}`}>
                    {simResult.matched ? <ShieldAlert size={14} /> : <CheckCircle2 size={14} />}
                    {simResult.verdict}
                  </span>
                  <span className="pill">{simResult.ruleEnabled ? 'Rule Enabled' : 'Rule Disabled'}</span>
                </div>

                <div style={{ fontSize: 13.5, fontWeight: 500, marginBottom: 10 }}>{simResult.ruleName}</div>
                <p style={{ fontSize: 12.5, color: 'var(--text-secondary)', marginTop: 0, marginBottom: 14 }}>
                  {simResult.reason}
                </p>

                <div className="form-grid" style={{ gap: 10, marginBottom: 12 }}>
                  <div style={{ background: 'rgba(0,0,0,0.28)', padding: 10, borderRadius: 7 }}>
                    <div style={{ fontSize: 10.5, color: 'var(--text-muted)', textTransform: 'uppercase' }}>Configured Condition</div>
                    <div className="mono" style={{ fontSize: 12, color: '#a5b4fc', marginTop: 2 }}>{simResult.conditionSummary}</div>
                  </div>
                  <div style={{ background: 'rgba(0,0,0,0.28)', padding: 10, borderRadius: 7 }}>
                    <div style={{ fontSize: 10.5, color: 'var(--text-muted)', textTransform: 'uppercase' }}>Actual Sample Value</div>
                    <div className="mono" style={{ fontSize: 12, marginTop: 2 }}>{simResult.actualValue}</div>
                  </div>
                  <div style={{ background: 'rgba(0,0,0,0.28)', padding: 10, borderRadius: 7 }}>
                    <div style={{ fontSize: 10.5, color: 'var(--text-muted)', textTransform: 'uppercase' }}>Expected Severity</div>
                    <div style={{ marginTop: 4 }}><StatusPill status={simResult.expectedSeverity} dot={false} /></div>
                  </div>
                  <div style={{ background: 'rgba(0,0,0,0.28)', padding: 10, borderRadius: 7 }}>
                    <div style={{ fontSize: 10.5, color: 'var(--text-muted)', textTransform: 'uppercase' }}>Expected Action</div>
                    <div className="mono" style={{ fontSize: 11.5, marginTop: 4, color: simResult.matched ? '#fbbf24' : '#34d399' }}>
                      {simResult.expectedAction}
                    </div>
                  </div>
                </div>

                {simResult.existingActiveIncidentId && (
                  <div className="banner warn" style={{ marginBottom: 10, padding: '7px 10px', fontSize: 11.5 }}>
                    Active incident <strong>#{simResult.existingActiveIncidentId}</strong> already exists for this (device, rule) pair. A live match would deduplicate into it.
                  </div>
                )}

                <div style={{ fontSize: 11, color: 'var(--text-muted)' }}>
                  Verified simulation-only: no device events, incidents, notifications, or activity records were created.
                </div>
              </div>
            )}
          </div>
        </div>
      )}

      {modalRule && (
        <Modal
          title={modalRule.id ? 'Edit Monitoring Rule' : 'Create Monitoring Rule'}
          subtitle="Rules automatically generate deduplicated incidents with full evaluation traces"
          onClose={() => setModalRule(null)}
          footer={
            <>
              <button className="btn" onClick={() => setModalRule(null)}>Cancel</button>
              <button className="btn btn-primary" form="rule-form" type="submit">
                {modalRule.id ? 'Save Rule' : 'Create Rule'}
              </button>
            </>
          }
        >
          <form id="rule-form" className="form-grid" onSubmit={handleSave}>
            <div className="field full">
              <label>Rule Name</label>
              <input className="input" required value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} />
            </div>
            <div className="field full">
              <label>Description</label>
              <input className="input" value={form.description} onChange={(e) => setForm({ ...form, description: e.target.value })} />
            </div>
            <div className="field">
              <label>Rule Type</label>
              <select className="select" value={form.ruleType} onChange={(e) => setForm({ ...form, ruleType: e.target.value })}>
                <option value="TEMPERATURE_THRESHOLD">TEMPERATURE_THRESHOLD</option>
                <option value="DEVICE_OFFLINE_DURATION">DEVICE_OFFLINE_DURATION</option>
                <option value="EVENT_TYPE_MATCH">EVENT_TYPE_MATCH</option>
              </select>
            </div>
            <div className="field">
              <label>Severity</label>
              <select className="select" value={form.severity} onChange={(e) => setForm({ ...form, severity: e.target.value })}>
                <option value="CRITICAL">CRITICAL</option>
                <option value="HIGH">HIGH</option>
                <option value="MEDIUM">MEDIUM</option>
                <option value="LOW">LOW</option>
              </select>
            </div>

            {form.ruleType !== 'EVENT_TYPE_MATCH' ? (
              <>
                <div className="field">
                  <label>Operator</label>
                  <select
                    className="select mono"
                    value={form.comparisonOperator}
                    onChange={(e) => setForm({ ...form, comparisonOperator: e.target.value })}
                  >
                    <option value="GT">&gt; (GT)</option>
                    <option value="GTE">&gt;= (GTE)</option>
                    <option value="LT">&lt; (LT)</option>
                    <option value="LTE">&lt;= (LTE)</option>
                    <option value="EQ">== (EQ)</option>
                  </select>
                </div>
                <div className="field">
                  <label>{form.ruleType === 'TEMPERATURE_THRESHOLD' ? 'Temperature (°C)' : 'Offline Duration (seconds)'}</label>
                  <input
                    className="input mono"
                    type="number"
                    step="any"
                    required
                    value={form.thresholdValue}
                    onChange={(e) => setForm({ ...form, thresholdValue: e.target.value })}
                  />
                </div>
              </>
            ) : (
              <>
                <div className="field full">
                  <label>Event Type Match</label>
                  <input
                    className="input mono"
                    required
                    placeholder="ERROR_CODE, BATTERY_LOW, DOOR_OPEN"
                    value={form.eventTypeMatch}
                    onChange={(e) => setForm({ ...form, eventTypeMatch: e.target.value })}
                  />
                </div>
                <div className="field">
                  <label>Payload Field (optional)</label>
                  <input
                    className="input mono"
                    placeholder="e.g. code"
                    value={form.payloadField}
                    onChange={(e) => setForm({ ...form, payloadField: e.target.value })}
                  />
                </div>
                <div className="field">
                  <label>Expected Value (optional)</label>
                  <input
                    className="input mono"
                    placeholder="e.g. E_COMPRESSOR_STALL"
                    value={form.payloadExpectedValue}
                    onChange={(e) => setForm({ ...form, payloadExpectedValue: e.target.value })}
                  />
                </div>
              </>
            )}

            <div className="field">
              <label>Target Device Key (optional)</label>
              <select className="select mono" value={form.targetDeviceKey} onChange={(e) => setForm({ ...form, targetDeviceKey: e.target.value })}>
                <option value="">All devices</option>
                {devices.map((d) => (
                  <option key={d.id} value={d.deviceKey}>{d.deviceKey}</option>
                ))}
              </select>
            </div>
            <div className="field">
              <label>Target Device Type (optional)</label>
              <select className="select" value={form.targetDeviceType} onChange={(e) => setForm({ ...form, targetDeviceType: e.target.value })}>
                <option value="">All types</option>
                <option value="TEMP_SENSOR">TEMP_SENSOR</option>
                <option value="HVAC_UNIT">HVAC_UNIT</option>
                <option value="EDGE_GATEWAY">EDGE_GATEWAY</option>
                <option value="EDGE_SERVER">EDGE_SERVER</option>
              </select>
            </div>
            <div className="field full">
              <label>Dedup Window (seconds)</label>
              <input
                className="input mono"
                type="number"
                min={0}
                value={form.dedupWindowSeconds}
                onChange={(e) => setForm({ ...form, dedupWindowSeconds: e.target.value })}
              />
            </div>
          </form>
        </Modal>
      )}
    </div>
  );
}
