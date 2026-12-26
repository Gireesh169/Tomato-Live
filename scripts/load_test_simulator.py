#!/usr/bin/env python3
"""
Reproducible Tomato Live Load Test Simulator (100 moving riders, 300 orders over 2 minutes,
5-second realistic GPS pings, signed payment webhooks, and live Actuator/Evaluation scraping).

Uses only Python stdlib so it runs with zero extra dependencies.

Example:
    python3 scripts/load_test_simulator.py \
        --base-url http://127.0.0.1:8080 \
        --webhook-secret "$PAYMENT_WEBHOOK_SECRET" \
        --riders-file riders.json \
        --orders-file orders.json \
        --admin-token "$ADMIN_JWT" \
        --duration-seconds 120 \
        --output load-test-report.json
"""

import argparse
import concurrent.futures
import hashlib
import hmac
import json
import math
import threading
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional


def percentile(values: List[float], pct: float) -> Optional[float]:
    if not values:
        return None
    ordered = sorted(values)
    idx = min(len(ordered) - 1, max(0, math.ceil((pct / 100.0) * len(ordered)) - 1))
    return round(ordered[idx], 2)


def http_json(
    method: str,
    url: str,
    body: Optional[bytes] = None,
    headers: Optional[Dict[str, str]] = None,
    timeout: float = 10.0,
) -> tuple[int, str, float]:
    req_headers = {"Content-Type": "application/json"}
    if headers:
        req_headers.update(headers)
    req = urllib.request.Request(url, data=body, headers=req_headers, method=method)
    start = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            elapsed_ms = (time.perf_counter() - start) * 1000.0
            return resp.status, raw, elapsed_ms
    except urllib.error.HTTPError as err:
        raw = err.read().decode("utf-8", errors="replace")
        elapsed_ms = (time.perf_counter() - start) * 1000.0
        return err.code, raw, elapsed_ms
    except Exception as exc:
        elapsed_ms = (time.perf_counter() - start) * 1000.0
        return 0, str(exc), elapsed_ms


def sign_webhook(secret: str, timestamp: int, raw_body: bytes) -> str:
    signed = f"{timestamp}.".encode("utf-8") + raw_body
    digest = hmac.new(secret.encode("utf-8"), signed, hashlib.sha256).hexdigest()
    return f"t={timestamp},v1={digest}"


class Stats:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self.total = 0
        self.success = 0
        self.failed = 0
        self.latencies_ms: List[float] = []
        self.location_latencies_ms: List[float] = []
        self.webhook_latencies_ms: List[float] = []

    def record(self, kind: str, ok: bool, latency_ms: float) -> None:
        with self._lock:
            self.total += 1
            if ok:
                self.success += 1
            else:
                self.failed += 1
            self.latencies_ms.append(latency_ms)
            if kind == "location":
                self.location_latencies_ms.append(latency_ms)
            elif kind == "webhook":
                self.webhook_latencies_ms.append(latency_ms)


def run_rider_loop(
    base_url: str,
    rider: Dict[str, Any],
    stop_at: float,
    ping_interval_s: float,
    stats: Stats,
) -> None:
    rider_id = rider["id"]
    token = rider["token"]
    lat = float(rider["lat"])
    lon = float(rider["lon"])
    seq = 1
    while time.monotonic() < stop_at:
        # Advance along deterministic route vector (no random coordinates).
        lat += float(rider.get("delta_lat", 0.0002))
        lon += float(rider.get("delta_lon", 0.0002))
        payload = json.dumps(
            {
                "latitude": round(lat, 6),
                "longitude": round(lon, 6),
                "timestamp": datetime.now(timezone.utc).isoformat(),
                "sequenceNumber": seq,
                "speedMps": float(rider.get("speed_mps", 7.5)),
            }
        ).encode("utf-8")
        code, _, elapsed = http_json(
            "POST",
            f"{base_url}/api/riders/{rider_id}/location",
            body=payload,
            headers={"Authorization": f"Bearer {token}"},
        )
        stats.record("location", 200 <= code < 300, elapsed)
        seq += 1
        time.sleep(ping_interval_s)


def run_order_webhooks(
    base_url: str,
    orders: List[Dict[str, Any]],
    webhook_secret: str,
    duration_seconds: float,
    stats: Stats,
) -> None:
    if not orders:
        return
    spacing = duration_seconds / len(orders)
    for idx, order in enumerate(orders):
        body = json.dumps(
            {
                "id": f"load-evt-{order['id']}-{idx}",
                "type": "payment.succeeded",
                "data": {"order_id": order["id"], "amount": order["amount"]},
            }
        ).encode("utf-8")
        sig = sign_webhook(webhook_secret, int(time.time()), body)
        code, _, elapsed = http_json(
            "POST",
            f"{base_url}/api/payments/webhook",
            body=body,
            headers={"X-Signature": sig},
        )
        stats.record("webhook", 200 <= code < 300, elapsed)
        time.sleep(spacing)


def scrape_evaluation_metrics(base_url: str, admin_token: Optional[str]) -> Dict[str, Any]:
    if not admin_token:
        return {"status": "skipped", "reason": "No --admin-token supplied"}
    code, raw, _ = http_json(
        "GET",
        f"{base_url}/api/evaluation/metrics",
        headers={"Authorization": f"Bearer {admin_token}"},
    )
    if code == 200:
        return json.loads(raw)
    return {"status": "error", "http_status": code, "body": raw[:500]}


def main() -> None:
    parser = argparse.ArgumentParser(description="Tomato Live reproducible load-test simulator")
    parser.add_argument("--base-url", required=True)
    parser.add_argument("--riders-file", required=True, help="JSON list of {id, token, lat, lon}")
    parser.add_argument("--orders-file", required=True, help="JSON list of {id, amount}")
    parser.add_argument("--webhook-secret", required=True)
    parser.add_argument("--admin-token", default=None)
    parser.add_argument("--duration-seconds", type=float, default=120.0)
    parser.add_argument("--ping-interval-seconds", type=float, default=5.0)
    parser.add_argument("--output", default="load-test-report.json")
    args = parser.parse_args()

    riders = json.loads(open(args.riders_file, "r", encoding="utf-8").read())
    orders = json.loads(open(args.orders_file, "r", encoding="utf-8").read())

    stats = Stats()
    stop_at = time.monotonic() + args.duration_seconds
    base_url = args.base_url.rstrip("/")

    with concurrent.futures.ThreadPoolExecutor(max_workers=len(riders) + 2) as executor:
        futures = [
            executor.submit(run_rider_loop, base_url, rider, stop_at, args.ping_interval_seconds, stats)
            for rider in riders
        ]
        futures.append(
            executor.submit(run_order_webhooks, base_url, orders, args.webhook_secret, args.duration_seconds, stats)
        )
        concurrent.futures.wait(futures)

    eval_metrics = scrape_evaluation_metrics(base_url, args.admin_token)
    report = {
        "executedAt": datetime.now(timezone.utc).isoformat(),
        "riderCount": len(riders),
        "orderCount": len(orders),
        "durationSeconds": args.duration_seconds,
        "pingIntervalSeconds": args.ping_interval_seconds,
        "requests": {
            "total": stats.total,
            "success": stats.success,
            "failed": stats.failed,
            "p50LatencyMs": percentile(stats.latencies_ms, 50),
            "p95LatencyMs": percentile(stats.latencies_ms, 95),
            "p99LatencyMs": percentile(stats.latencies_ms, 99),
            "locationP95Ms": percentile(stats.location_latencies_ms, 95),
            "webhookP95Ms": percentile(stats.webhook_latencies_ms, 95),
        },
        "evaluationMetrics": eval_metrics,
    }

    with open(args.output, "w", encoding="utf-8") as fh:
        json.dump(report, fh, indent=2)
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
