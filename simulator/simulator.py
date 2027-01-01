"""FleetOps Python Device Simulator.

Simulates multiple IoT devices sending telemetry to the FleetOps Spring Boot backend.
Supports:
  - Normal multi-device telemetry streams
  - Temporary disconnection with durable SQLite disk buffering
  - Automatic reconnection and batch replay preserving original eventId & timestamp
  - High-volume event bursts with duplicates & out-of-order timestamps
  - Chaos mode (invalid payloads, duplicates, out-of-order, poison pill failure test)
"""

from __future__ import annotations

import argparse
import json
import logging
import random
import signal
import sys
import time
import urllib.error
import urllib.request
import uuid
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any

from buffer_store import DurableEventBuffer

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)sZ %(levelname)-5s [simulator] %(message)s",
    datefmt="%Y-%m-%dT%H:%M:%S",
)
log = logging.getLogger("fleetops-simulator")


@dataclass
class VirtualDevice:
    device_key: str
    device_type: str
    source: str
    base_temp: float
    temp_variance: float


DEFAULT_DEVICES = [
    VirtualDevice("cold-room-01", "TEMP_SENSOR", "bay1-sensor-fw2.4", 3.5, 2.2),
    VirtualDevice("cold-room-02", "TEMP_SENSOR", "pharma-freezer-fw2.4", -18.0, 2.5),
    VirtualDevice("hvac-unit-01", "HVAC_UNIT", "rooftop-hvac-fw3.1", 42.0, 8.0),
    VirtualDevice("edge-gw-01", "EDGE_GATEWAY", "plant3-gw-fw4.0", 48.0, 7.0),
    VirtualDevice("rack-srv-01", "EDGE_SERVER", "dc-south-node-fw5.2", 58.0, 9.0),
]


def utc_iso(dt: datetime | None = None) -> str:
    value = dt or datetime.now(timezone.utc)
    return value.astimezone(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")


class FleetOpsClient:
    def __init__(self, base_url: str, timeout: float = 5.0) -> None:
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout

    def post_json(self, path: str, body: dict[str, Any]) -> tuple[int, dict[str, Any]]:
        url = f"{self.base_url}{path}"
        data = json.dumps(body).encode("utf-8")
        req = urllib.request.Request(
            url,
            data=data,
            headers={"Content-Type": "application/json", "Accept": "application/json"},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=self.timeout) as resp:
                raw = resp.read().decode("utf-8") or "{}"
                return resp.status, json.loads(raw)
        except urllib.error.HTTPError as err:
            raw = err.read().decode("utf-8") or "{}"
            try:
                parsed = json.loads(raw)
            except json.JSONDecodeError:
                parsed = {"raw": raw}
            return err.code, parsed


class DeviceSimulator:
    def __init__(self, client: FleetOpsClient, buffer_store: DurableEventBuffer, devices: list[VirtualDevice]) -> None:
        self.client = client
        self.buffer = buffer_store
        self.devices = devices
        self._running = True

    def stop(self) -> None:
        self._running = False

    def build_event(
        self,
        device: VirtualDevice,
        event_type: str | None = None,
        timestamp: datetime | None = None,
        force_temp: float | None = None,
        extra_payload: dict[str, Any] | None = None,
        event_id: str | None = None,
    ) -> dict[str, Any]:
        chosen_type = event_type or random.choices(
            ["TEMPERATURE_READING", "HEARTBEAT", "DOOR_OPEN", "BATTERY_LOW", "ERROR_CODE"],
            weights=[58, 22, 7, 7, 6],
            k=1,
        )[0]
        payload: dict[str, Any] = {"unit": "celsius", "firmware": device.source}
        if chosen_type == "TEMPERATURE_READING":
            if force_temp is not None:
                temp = force_temp
            else:
                spike = random.random() < 0.22
                delta = random.uniform(7.0, 26.0) if spike else random.uniform(-device.temp_variance, device.temp_variance)
                temp = round(device.base_temp + delta, 2)
            payload["temperature"] = temp
            payload["humidity"] = round(random.uniform(35.0, 78.0), 1)
        elif chosen_type == "HEARTBEAT":
            payload["batteryPct"] = random.randint(40, 100)
            payload["signalRssi"] = random.randint(-85, -42)
            payload["uptimeSec"] = random.randint(120, 90000)
        elif chosen_type == "DOOR_OPEN":
            payload["door"] = random.choice(["main_hatch", "service_panel"])
            payload["durationSec"] = random.randint(10, 180)
        elif chosen_type == "BATTERY_LOW":
            payload["batteryPct"] = random.randint(5, 18)
            payload["temperature"] = round(device.base_temp + 1.0, 2)
        elif chosen_type == "ERROR_CODE":
            payload["code"] = random.choice(["E_COMPRESSOR_STALL", "E_SENSOR_DRIFT", "E_BUS_TIMEOUT"])
            payload["severity"] = "critical"

        if extra_payload:
            payload.update(extra_payload)

        return {
            "eventId": event_id or f"evt-{device.device_key}-{uuid.uuid4().hex[:12]}",
            "deviceKey": device.device_key,
            "eventType": chosen_type,
            "source": device.source,
            "timestamp": utc_iso(timestamp),
            "payload": payload,
        }

    def send_or_buffer(self, event: dict[str, Any], simulate_disconnected: bool = False) -> str:
        if simulate_disconnected:
            self.buffer.enqueue(event)
            log.warning(
                "DISCONNECTED: buffered eventId=%s device=%s ts=%s (pending=%d)",
                event["eventId"],
                event["deviceKey"],
                event["timestamp"],
                self.buffer.count(),
            )
            return "BUFFERED"
        try:
            status, body = self.client.post_json("/api/v1/events", event)
            if status in (200, 202):
                tag = "DUPLICATE" if body.get("duplicate") else ("OUT_OF_ORDER" if body.get("outOfOrder") else "ACCEPTED")
                log.info("%s (%d) eventId=%s device=%s type=%s", tag, status, event["eventId"], event["deviceKey"], event["eventType"])
                return tag
            if status == 429:
                self.buffer.enqueue(event)
                log.warning("BACKPRESSURE (429): buffered eventId=%s for retry (pending=%d)", event["eventId"], self.buffer.count())
                return "BUFFERED_429"
            log.error("REJECTED (%d) eventId=%s body=%s", status, event["eventId"], body)
            return f"REJECTED_{status}"
        except Exception as exc:
            self.buffer.enqueue(event)
            log.warning("NETWORK ERROR (%s): buffered eventId=%s (pending=%d)", exc, event["eventId"], self.buffer.count())
            return "BUFFERED_ERR"

    def replay_buffered(self, batch_size: int = 50) -> dict[str, int]:
        stats = {"replayed": 0, "accepted": 0, "duplicates": 0, "failed": 0}
        while self.buffer.count() > 0:
            rows = self.buffer.peek_batch(batch_size)
            if not rows:
                break
            clean_events = [{k: v for k, v in row.items() if k != "_seq"} for row in rows]
            try:
                status, body = self.client.post_json("/api/v1/events/batch", {"events": clean_events})
                if status in (200, 202):
                    ids_to_drop = [e["eventId"] for e in clean_events]
                    self.buffer.remove_by_event_ids(ids_to_drop)
                    stats["replayed"] += len(clean_events)
                    stats["accepted"] += int(body.get("accepted", 0))
                    stats["duplicates"] += int(body.get("duplicates", 0))
                    log.info(
                        "REPLAYED batch=%d accepted=%s duplicates=%s remaining_buffer=%d",
                        len(clean_events),
                        body.get("accepted"),
                        body.get("duplicates"),
                        self.buffer.count(),
                    )
                else:
                    stats["failed"] += len(clean_events)
                    log.warning("Replay batch deferred (HTTP %d): %s", status, body)
                    break
            except Exception as exc:
                stats["failed"] += len(clean_events)
                log.warning("Replay deferred (network unavailable): %s", exc)
                break
        return stats

    def run_normal(self, interval: float = 2.5, max_cycles: int = 0) -> None:
        log.info("Starting NORMAL mode against %s (%d devices)", self.client.base_url, len(self.devices))
        cycle = 0
        while self._running:
            cycle += 1
            if self.buffer.count() > 0:
                self.replay_buffered()
            device = random.choice(self.devices)
            event = self.build_event(device)
            self.send_or_buffer(event)
            if max_cycles and cycle >= max_cycles:
                break
            time.sleep(interval)

    def run_disconnect_demo(self, buffer_count: int = 12, offline_seconds: float = 4.0) -> None:
        log.info("Starting DISCONNECT mode: buffering %d events offline with original IDs & timestamps", buffer_count)
        start_time = datetime.now(timezone.utc) - timedelta(seconds=buffer_count * 2)
        for i in range(buffer_count):
            device = self.devices[i % len(self.devices)]
            ts = start_time + timedelta(seconds=i * 2)
            force_temp = 12.8 if (device.device_key == "cold-room-01" and i in (3, 7)) else None
            ev = self.build_event(device, event_type="TEMPERATURE_READING" if force_temp else None, timestamp=ts, force_temp=force_temp)
            self.send_or_buffer(ev, simulate_disconnected=True)

        log.info("Simulating %.1fs outage before reconnect...", offline_seconds)
        time.sleep(offline_seconds)
        log.info("Reconnecting! Replaying %d locally buffered events...", self.buffer.count())
        stats = self.replay_buffered(batch_size=50)
        log.info("Reconnect replay complete: %s", stats)

    def run_burst(self, burst_size: int = 60) -> None:
        log.info("Starting BURST mode: queueing %d events (with duplicates & out-of-order timestamps)", burst_size)
        now = datetime.now(timezone.utc)
        generated: list[dict[str, Any]] = []
        for i in range(burst_size):
            device = self.devices[i % len(self.devices)]
            # Inject 20% out-of-order timestamps (5-15 min in the past)
            ts = now - timedelta(minutes=random.randint(5, 15)) if (i % 5 == 0) else now - timedelta(seconds=(burst_size - i))
            ev = self.build_event(device, timestamp=ts)
            generated.append(ev)
            self.buffer.enqueue(ev)

        stats = self.replay_buffered(batch_size=30)
        # Replay first 5 events again to prove idempotency on duplicate replay
        dup_slice = generated[:5]
        status, body = self.client.post_json("/api/v1/events/batch", {"events": dup_slice})
        log.info("Burst replay stats=%s | Duplicate re-send HTTP=%d body=%s", stats, status, body)

    def run_chaos(self) -> None:
        log.info("Starting CHAOS mode: duplicates, invalid payload, out-of-order, overheat, poison event, disconnect replay")
        # 1. Valid overheat event (triggers CRITICAL rule)
        overheat = self.build_event(self.devices[0], event_type="TEMPERATURE_READING", force_temp=14.6)
        self.send_or_buffer(overheat)

        # 2. Exact duplicate delivery (same eventId)
        self.send_or_buffer(overheat)

        # 3. Out-of-order older event (must NOT regress latest temperature!)
        older = self.build_event(
            self.devices[0],
            event_type="TEMPERATURE_READING",
            timestamp=datetime.now(timezone.utc) - timedelta(minutes=20),
            force_temp=2.1,
        )
        self.send_or_buffer(older)

        # 4. Invalid payload test (expects 400 validation failure)
        status, body = self.client.post_json("/api/v1/events", {"deviceKey": "", "payload": {}})
        log.info("Invalid payload probe -> HTTP %d code=%s", status, body.get("code"))

        # 5. Poison payload (accepted 202, fails async processing -> retry -> DEAD_LETTER)
        poison = self.build_event(
            self.devices[3],
            event_type="ERROR_CODE",
            extra_payload={"simulateFailure": True, "reason": "chaos-dlq-test"},
        )
        self.send_or_buffer(poison)

        # 6. Disconnect, buffer & reconnect replay
        self.run_disconnect_demo(buffer_count=6, offline_seconds=1.5)


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="FleetOps Real-Time Python Device Simulator")
    parser.add_argument("--url", default="http://localhost:8080", help="FleetOps backend base URL")
    parser.add_argument(
        "--mode",
        choices=["normal", "disconnect", "burst", "chaos", "once"],
        default="normal",
        help="Simulation mode",
    )
    parser.add_argument("--interval", type=float, default=2.5, help="Seconds between events in normal mode")
    parser.add_argument("--burst-size", type=int, default=60, help="Number of events in burst mode")
    parser.add_argument("--buffer-db", default=str(Path(__file__).parent / "simulator_buffer.db"), help="Path to SQLite offline buffer")
    parser.add_argument("--cycles", type=int, default=0, help="Max cycles in normal mode (0 = infinite)")
    return parser.parse_args()


def main() -> int:
    args = parse_args()
    buffer_store = DurableEventBuffer(args.buffer_db)
    client = FleetOpsClient(args.url)
    simulator = DeviceSimulator(client, buffer_store, DEFAULT_DEVICES)

    def _handle_sig(_sig: int, _frame: Any) -> None:
        log.info("Shutting down simulator gracefully...")
        simulator.stop()

    signal.signal(signal.SIGINT, _handle_sig)
    signal.signal(signal.SIGTERM, _handle_sig)

    try:
        if args.mode == "normal":
            simulator.run_normal(interval=args.interval, max_cycles=args.cycles)
        elif args.mode == "disconnect":
            simulator.run_disconnect_demo()
        elif args.mode == "burst":
            simulator.run_burst(burst_size=args.burst_size)
        elif args.mode == "chaos":
            simulator.run_chaos()
        elif args.mode == "once":
            simulator.run_chaos()
            simulator.run_burst(burst_size=15)
    finally:
        buffer_store.close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
