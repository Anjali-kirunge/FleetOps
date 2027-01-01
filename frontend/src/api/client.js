function resolveApiBase() {
  const configured = (import.meta.env.VITE_API_URL || import.meta.env.VITE_API_BASE || '').trim().replace(/\/+$/, '');
  if (!configured) return '/api/v1';
  if (configured.endsWith('/api/v1')) return configured;
  return `${configured}/api/v1`;
}

export const API_BASE = resolveApiBase();

async function request(path, options = {}) {
  const res = await fetch(`${API_BASE}${path}`, {
    headers: {
      'Content-Type': 'application/json',
      Accept: 'application/json',
      ...(options.headers || {}),
    },
    ...options,
  });

  if (res.status === 204) {
    return null;
  }

  const text = await res.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = { message: text };
  }

  if (!res.ok) {
    const err = new Error(data?.message || `Request failed (${res.status})`);
    err.status = res.status;
    err.code = data?.code;
    err.details = data?.details;
    err.body = data;
    throw err;
  }
  return data;
}

export const api = {
  // Dashboard & Sync & Health
  getSummary: () => request('/dashboard/summary'),
  syncSince: (sinceIso) =>
    request(`/sync${sinceIso ? `?since=${encodeURIComponent(sinceIso)}` : ''}`),
  getHealth: () => request('/health'),
  getActivity: (limit = 80, entityType = '') =>
    request(`/activity?limit=${limit}${entityType ? `&entityType=${encodeURIComponent(entityType)}` : ''}`),
  getRecentEvaluations: (limit = 50) => request(`/evaluations/recent?limit=${limit}`),

  // Devices
  listDevices: (params = {}) => {
    const qs = new URLSearchParams();
    if (params.status) qs.set('status', params.status);
    if (params.q) qs.set('q', params.q);
    return request(`/devices${qs.toString() ? `?${qs}` : ''}`);
  },
  getDeviceOverview: (id) => request(`/devices/${id}/overview`),
  createDevice: (body) => request('/devices', { method: 'POST', body: JSON.stringify(body) }),
  updateDevice: (id, body) => request(`/devices/${id}`, { method: 'PUT', body: JSON.stringify(body) }),
  deleteDevice: (id) => request(`/devices/${id}`, { method: 'DELETE' }),

  // Events
  listEvents: (params = {}) => {
    const qs = new URLSearchParams();
    if (params.deviceKey) qs.set('deviceKey', params.deviceKey);
    if (params.eventType) qs.set('eventType', params.eventType);
    if (params.status) qs.set('status', params.status);
    if (params.outOfOrder !== undefined && params.outOfOrder !== '') qs.set('outOfOrder', params.outOfOrder);
    qs.set('page', params.page ?? 0);
    qs.set('size', params.size ?? 60);
    return request(`/events?${qs}`);
  },
  ingestEvent: (body) => request('/events', { method: 'POST', body: JSON.stringify(body) }),
  ingestBatch: (events) => request('/events/batch', { method: 'POST', body: JSON.stringify({ events }) }),
  getEventEvaluations: (id) => request(`/events/${id}/evaluations`),
  listFailedEvents: () => request('/events/failed?limit=100'),
  retryEvent: (id) => request(`/events/${id}/retry`, { method: 'POST' }),
  retryAllFailedEvents: () => request('/events/retry-all-failed', { method: 'POST' }),

  // Rules
  listRules: () => request('/rules'),
  createRule: (body) => request('/rules', { method: 'POST', body: JSON.stringify(body) }),
  updateRule: (id, body) => request(`/rules/${id}`, { method: 'PUT', body: JSON.stringify(body) }),
  toggleRule: (id, enabled) => request(`/rules/${id}/toggle`, { method: 'PATCH', body: JSON.stringify({ enabled }) }),
  simulateRule: (body) => request('/rules/simulate', { method: 'POST', body: JSON.stringify(body) }),
  deleteRule: (id) => request(`/rules/${id}`, { method: 'DELETE' }),

  // Incidents
  listIncidents: (params = {}) => {
    const qs = new URLSearchParams();
    if (params.status) qs.set('status', params.status);
    if (params.severity) qs.set('severity', params.severity);
    if (params.deviceKey) qs.set('deviceKey', params.deviceKey);
    qs.set('page', params.page ?? 0);
    qs.set('size', params.size ?? 60);
    return request(`/incidents?${qs}`);
  },
  getIncidentDetail: (id) => request(`/incidents/${id}`),
  getIncidentTimeline: (id) => request(`/incidents/${id}/timeline`),
  acknowledgeIncident: (id, body) => request(`/incidents/${id}/acknowledge`, { method: 'POST', body: JSON.stringify(body || {}) }),
  resolveIncident: (id, body) => request(`/incidents/${id}/resolve`, { method: 'POST', body: JSON.stringify(body || {}) }),

  // Notifications & Ops Fault Injection
  listNotifications: (limit = 60) => request(`/notifications?limit=${limit}`),
  retryNotification: (id) => request(`/notifications/${id}/retry`, { method: 'POST' }),
  getFaults: () => request('/ops/faults'),
  setNotificationAvailability: (available) =>
    request('/ops/faults/notification', { method: 'POST', body: JSON.stringify({ available }) }),
  setEventFailures: (count) =>
    request('/ops/faults/event-failures', { method: 'POST', body: JSON.stringify({ count }) }),
  setProcessingDelay: (delayMs) =>
    request('/ops/faults/delay', { method: 'POST', body: JSON.stringify({ delayMs }) }),
  recoverStale: () => request('/ops/recover-stale', { method: 'POST' }),
};
