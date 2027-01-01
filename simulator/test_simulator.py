"""Unit tests for FleetOps Python device simulator buffering and replay guarantees."""

from __future__ import annotations

import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path
from unittest.mock import MagicMock

from buffer_store import DurableEventBuffer
from simulator import DEFAULT_DEVICES, DeviceSimulator, utc_iso


class SimulatorReliabilityTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp_dir = tempfile.TemporaryDirectory()
        self.db_path = Path(self.tmp_dir.name) / "test_buffer.db"
        self.buffer = DurableEventBuffer(self.db_path)
        self.client = MagicMock()
        self.client.base_url = "http://localhost:8080"
        self.sim = DeviceSimulator(self.client, self.buffer, DEFAULT_DEVICES)

    def tearDown(self) -> None:
        self.buffer.close()
        self.tmp_dir.cleanup()

    def test_buffer_persists_across_restart_and_preserves_id_and_timestamp(self) -> None:
        original_ts = datetime(2026, 12, 31, 23, 55, 10, 123000, tzinfo=timezone.utc)
        ev = self.sim.build_event(
            DEFAULT_DEVICES[0],
            event_type="TEMPERATURE_READING",
            timestamp=original_ts,
            force_temp=11.4,
            event_id="evt-persist-001",
        )
        self.assertTrue(self.buffer.enqueue(ev))
        # Duplicate enqueue is safely ignored
        self.assertFalse(self.buffer.enqueue(ev))
        self.buffer.close()

        # Re-open from disk simulating simulator restart
        reopened = DurableEventBuffer(self.db_path)
        try:
            self.assertEqual(reopened.count(), 1)
            items = reopened.peek_batch(10)
            self.assertEqual(items[0]["eventId"], "evt-persist-001")
            self.assertEqual(items[0]["timestamp"], utc_iso(original_ts))
            self.assertEqual(items[0]["payload"]["temperature"], 11.4)
        finally:
            reopened.close()
            self.buffer = DurableEventBuffer(self.db_path)

    def test_network_error_buffers_and_reconnect_replays_preserving_metadata(self) -> None:
        ev = self.sim.build_event(DEFAULT_DEVICES[1], event_type="HEARTBEAT", event_id="evt-net-fail-1")
        self.client.post_json.side_effect = ConnectionRefusedError("backend down")

        outcome = self.sim.send_or_buffer(ev)
        self.assertEqual(outcome, "BUFFERED_ERR")
        self.assertEqual(self.buffer.count(), 1)

        # Now backend recovers -> replay buffered events via /api/v1/events/batch
        self.client.post_json.side_effect = None
        self.client.post_json.return_value = (202, {"accepted": 1, "duplicates": 0, "rejected": 0})

        stats = self.sim.replay_buffered(batch_size=10)
        self.assertEqual(stats["replayed"], 1)
        self.assertEqual(stats["accepted"], 1)
        self.assertEqual(self.buffer.count(), 0)

        sent_path, sent_body = self.client.post_json.call_args[0]
        self.assertEqual(sent_path, "/api/v1/events/batch")
        self.assertEqual(sent_body["events"][0]["eventId"], "evt-net-fail-1")
        self.assertEqual(sent_body["events"][0]["timestamp"], ev["timestamp"])

    def test_backpressure_429_buffers_for_retry(self) -> None:
        ev = self.sim.build_event(DEFAULT_DEVICES[2], event_type="TEMPERATURE_READING", event_id="evt-429-1")
        self.client.post_json.return_value = (429, {"code": "BACKPRESSURE_LIMIT_REACHED"})

        outcome = self.sim.send_or_buffer(ev)
        self.assertEqual(outcome, "BUFFERED_429")
        self.assertEqual(self.buffer.count(), 1)


if __name__ == "__main__":
    unittest.main()
