export function formatTime(iso) {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '—';
  return d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' });
}

export function formatDateTime(iso) {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '—';
  return `${d.toLocaleDateString([], { month: 'short', day: '2-digit' })} ${d.toLocaleTimeString([], {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  })}`;
}

export function formatRelative(iso) {
  if (!iso) return 'Never';
  const diffSec = Math.max(0, Math.floor((Date.now() - new Date(iso).getTime()) / 1000));
  if (diffSec < 5) return 'Just now';
  if (diffSec < 60) return `${diffSec}s ago`;
  const min = Math.floor(diffSec / 60);
  if (min < 60) return `${min}m ago`;
  const hr = Math.floor(min / 60);
  if (hr < 24) return `${hr}h ago`;
  return `${Math.floor(hr / 24)}d ago`;
}

export function prettyJson(str) {
  if (!str) return '{}';
  try {
    return JSON.stringify(typeof str === 'string' ? JSON.parse(str) : str, null, 2);
  } catch {
    return String(str);
  }
}

export function statusPillClass(status) {
  switch (status) {
    case 'ONLINE':
    case 'PROCESSED':
    case 'SENT':
    case 'RESOLVED':
    case 'UP':
      return 'green';
    case 'OFFLINE':
    case 'DEAD_LETTER':
    case 'CRITICAL':
    case 'OPEN':
    case 'DOWN':
    case 'UNAVAILABLE':
      return 'red';
    case 'FAILED':
    case 'HIGH':
    case 'MEDIUM':
    case 'DEGRADED':
    case 'RECEIVED':
    case 'PENDING':
      return 'amber';
    case 'PROCESSING':
    case 'ACKNOWLEDGED':
      return 'cyan';
    case 'LOW':
      return 'accent';
    default:
      return '';
  }
}

export function mergeById(list, incoming, maxItems = 120, prepend = true) {
  const idx = list.findIndex((item) => item.id === incoming.id);
  if (idx >= 0) {
    const next = [...list];
    next[idx] = incoming;
    return next;
  }
  const combined = prepend ? [incoming, ...list] : [...list, incoming];
  return combined.slice(0, maxItems);
}
