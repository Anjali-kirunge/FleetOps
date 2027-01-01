"""Durable local SQLite buffer for disconnected IoT devices.

Stores unsent events on disk preserving original event_id and ISO-8601 timestamp
so buffered telemetry survives temporary outages and simulator restarts.
"""

from __future__ import annotations

import json
import sqlite3
import threading
from pathlib import Path
from typing import Any


class DurableEventBuffer:
    def __init__(self, db_path: str | Path = "simulator_buffer.db") -> None:
        self.db_path = Path(db_path)
        self._lock = threading.Lock()
        self._conn = sqlite3.connect(str(self.db_path), check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        self._init_schema()

    def _init_schema(self) -> None:
        with self._lock:
            self._conn.execute(
                """
                CREATE TABLE IF NOT EXISTS buffered_events (
                    seq INTEGER PRIMARY KEY AUTOINCREMENT,
                    event_id TEXT NOT NULL UNIQUE,
                    device_key TEXT NOT NULL,
                    event_type TEXT NOT NULL,
                    source TEXT NOT NULL,
                    event_timestamp TEXT NOT NULL,
                    payload_json TEXT NOT NULL,
                    created_at TEXT DEFAULT CURRENT_TIMESTAMP
                )
                """
            )
            self._conn.commit()

    def enqueue(self, event: dict[str, Any]) -> bool:
        """Persist event locally. Returns False if event_id is already buffered."""
        with self._lock:
            try:
                self._conn.execute(
                    """
                    INSERT INTO buffered_events
                        (event_id, device_key, event_type, source, event_timestamp, payload_json)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """,
                    (
                        event["eventId"],
                        event["deviceKey"],
                        event["eventType"],
                        event["source"],
                        event["timestamp"],
                        json.dumps(event["payload"]),
                    ),
                )
                self._conn.commit()
                return True
            except sqlite3.IntegrityError:
                return False

    def peek_batch(self, limit: int = 100) -> list[dict[str, Any]]:
        """Return oldest buffered events preserving original eventId and timestamp."""
        with self._lock:
            rows = self._conn.execute(
                """
                SELECT seq, event_id, device_key, event_type, source, event_timestamp, payload_json
                FROM buffered_events
                ORDER BY seq ASC
                LIMIT ?
                """,
                (limit,),
            ).fetchall()
        return [
            {
                "_seq": row["seq"],
                "eventId": row["event_id"],
                "deviceKey": row["device_key"],
                "eventType": row["event_type"],
                "source": row["source"],
                "timestamp": row["event_timestamp"],
                "payload": json.loads(row["payload_json"]),
            }
            for row in rows
        ]

    def remove_by_event_ids(self, event_ids: list[str]) -> int:
        if not event_ids:
            return 0
        placeholders = ",".join("?" for _ in event_ids)
        with self._lock:
            cur = self._conn.execute(
                f"DELETE FROM buffered_events WHERE event_id IN ({placeholders})",
                event_ids,
            )
            self._conn.commit()
            return cur.rowcount

    def count(self) -> int:
        with self._lock:
            row = self._conn.execute("SELECT COUNT(*) AS cnt FROM buffered_events").fetchone()
            return int(row["cnt"])

    def close(self) -> None:
        with self._lock:
            self._conn.close()
