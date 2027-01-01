import { useCallback, useEffect, useRef, useState } from 'react';
import { Client } from '@stomp/stompjs';
import { api } from '../api/client';

/**
 * Manages live STOMP WebSocket connection and automatic missed-update recovery
 * via GET /api/v1/sync?since=... on reconnect.
 */
export function useRealtimeSync({ onDevice, onEvent, onIncident, onActivity, onMetrics, onRecovered }) {
  const [wsStatus, setWsStatus] = useState('connecting'); // connecting | connected | reconnecting | offline
  const [lastSyncAt, setLastSyncAt] = useState(null);
  const [syncing, setSyncing] = useState(false);

  const lastSyncRef = useRef(null);
  const callbacksRef = useRef({ onDevice, onEvent, onIncident, onActivity, onMetrics, onRecovered });
  callbacksRef.current = { onDevice, onEvent, onIncident, onActivity, onMetrics, onRecovered };

  const recoverMissedUpdates = useCallback(async (forceFull = false) => {
    setSyncing(true);
    try {
      const since = forceFull ? null : lastSyncRef.current;
      const syncData = await api.syncSince(since);
      if (syncData?.serverTime) {
        lastSyncRef.current = syncData.serverTime;
        setLastSyncAt(syncData.serverTime);
      }
      callbacksRef.current.onRecovered?.(syncData);
      return syncData;
    } catch (err) {
      console.warn('REST sync failed:', err.message);
      return null;
    } finally {
      setSyncing(false);
    }
  }, []);

  useEffect(() => {
    const resolveWsUrl = () => {
      const explicitWs = (import.meta.env.VITE_WS_URL || '').trim();
      if (explicitWs) return explicitWs;
      const apiUrl = (import.meta.env.VITE_API_URL || '').trim().replace(/\/+$/, '');
      if (apiUrl && /^https?:\/\//i.test(apiUrl)) {
        const origin = apiUrl.replace(/\/api\/v1$/i, '');
        return `${origin.replace(/^http/i, 'ws')}/ws`;
      }
      const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
      return `${protocol}//${window.location.host}/ws`;
    };
    const brokerURL = resolveWsUrl();
    let hasConnectedOnce = false;

    const client = new Client({
      brokerURL,
      reconnectDelay: 3000,
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000,
      onConnect: () => {
        setWsStatus('connected');
        const isReconnect = hasConnectedOnce;
        hasConnectedOnce = true;

        client.subscribe('/topic/devices', (msg) => {
          const data = JSON.parse(msg.body);
          lastSyncRef.current = new Date().toISOString();
          callbacksRef.current.onDevice?.(data);
        });
        client.subscribe('/topic/events', (msg) => {
          const data = JSON.parse(msg.body);
          lastSyncRef.current = new Date().toISOString();
          callbacksRef.current.onEvent?.(data);
        });
        client.subscribe('/topic/incidents', (msg) => {
          const data = JSON.parse(msg.body);
          lastSyncRef.current = new Date().toISOString();
          callbacksRef.current.onIncident?.(data);
        });
        client.subscribe('/topic/activity', (msg) => {
          const data = JSON.parse(msg.body);
          callbacksRef.current.onActivity?.(data);
        });
        client.subscribe('/topic/metrics', (msg) => {
          const data = JSON.parse(msg.body);
          callbacksRef.current.onMetrics?.(data);
        });

        // Recover any updates missed while disconnected
        if (isReconnect) {
          recoverMissedUpdates(false);
        } else {
          lastSyncRef.current = new Date().toISOString();
          setLastSyncAt(lastSyncRef.current);
        }
      },
      onWebSocketClose: () => {
        setWsStatus(hasConnectedOnce ? 'reconnecting' : 'offline');
      },
      onStompError: () => {
        setWsStatus('reconnecting');
      },
    });

    client.activate();
    return () => {
      client.deactivate();
    };
  }, [recoverMissedUpdates]);

  return { wsStatus, lastSyncAt, syncing, recoverMissedUpdates };
}
